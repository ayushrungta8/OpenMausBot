import { once } from "node:events";
import { readFileSync } from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { expect, it } from "vitest";
import { launchVerificationServer, runControlOmb } from "../scripts/control-omb.ts";

it("loads shared Hindsight into a direct chat and retains the completed user message", async () => {
  const received: Array<{ path?: string; query?: string; content?: string }> = [];
  const gateway = createServer(async (request, response) => {
    let body = "";
    for await (const chunk of request) body += chunk;
    if (request.headers.authorization !== "Bearer fixture-hindsight") {
      response.writeHead(401).end();
      return;
    }
    if (request.url === "/mcp/fixture/") {
      response.writeHead(404).end();
      return;
    }
    received.push({ path: request.url, ...JSON.parse(body) });
    response.writeHead(200, { "Content-Type": "application/json" });
    response.end(JSON.stringify({ memories: ["The old meeting place was Amber Hall."], accepted: true }));
  });
  gateway.listen(0, "127.0.0.1");
  await once(gateway, "listening");
  try {
    const endpoint = `http://127.0.0.1:${(gateway.address() as AddressInfo).port}/mcp/fixture/`;
    const fixture = await launchVerificationServer(process.env, undefined, undefined, undefined, undefined, undefined, [], undefined, undefined,
      { endpoint, packaged: process.env.OMB_TEST_PACKAGED_HINDSIGHT === "1" });
    try {
      const env = { OPENMAUSBOT_URL: fixture.info.url };
      const { bot } = await runControlOmb(["new-bot", "--name", "Fixture Hindsight"], { env }) as { bot: { id: string } };
      const ask = async (text: string) => {
        await runControlOmb(["send", "--bot", bot.id, "--text", text], { env });
        await runControlOmb(["wait", "--bot", bot.id, "--timeout", "30"], { env });
      };
      const text = "The current meeting place is Green Hall.";
      await ask(text);
      await expect.poll(() => received.map(item => item.path)).toEqual(["/turn-memory/recall", "/turn-memory/retain"]);
      expect(received[0]?.query).toBe(text);
      expect(received[1]?.content).toBe("User message: " + text);
      const prompt = readFileSync(fixture.fixtureDumpPath, "utf8");
      expect(prompt).toContain("Amber Hall");
      expect(prompt).toContain("latest correction and approved Team memory");
      await ask("Do not remember this private fixture message.");
      expect(received).toHaveLength(2);
    } finally {
      await fixture.close();
    }
  } finally {
    gateway.closeAllConnections();
    await new Promise<void>((resolve, reject) => gateway.close(error => error ? reject(error) : resolve()));
  }
}, 120_000);
