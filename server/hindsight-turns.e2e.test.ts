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
    const fixture = await launchVerificationServer(process.env, undefined, undefined, undefined, undefined, undefined, [], undefined, undefined, undefined,
      { endpoint, packaged: process.env.OMB_TEST_PACKAGED_HINDSIGHT === "1" });
    try {
      const env = { OPENMAUSBOT_URL: fixture.info.url };
      const { bot } = await runControlOmb(["new-bot", "--name", "Fixture Hindsight"], { env }) as { bot: { id: string; threadId: string } };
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

      const post = async <T>(path: string, data: unknown, token?: string) => {
        const response = await fetch(fixture.info.url + path, {
          method: "POST",
          headers: { "Content-Type": "application/json", ...(token ? { Authorization: `Bearer ${token}` } : {}) },
          body: JSON.stringify(data),
        });
        expect(response.ok, path).toBe(true);
        return await response.json() as T;
      };
      const pair = async (label: string, scopes: string[]) => {
        const { code } = await post<{ code: string }>("/api/auth/pairing", { label, scopes });
        const { token } = await post<{ token: string }>("/api/auth/pair", { code, label });
        return token;
      };
      const typed = async (text: string, sendId: string, token: string) => {
        const { message } = await post<{ message: { sender?: { id: string } } }>(`/api/bots/${bot.id}/messages`, { threadId: bot.threadId, text, sendId }, token);
        expect(message.sender?.id).toBeTruthy();
        await runControlOmb(["wait", "--bot", bot.id, "--timeout", "30"], { env });
      };
      const owner = await pair("Owner's phone", ["admin", "client"]);
      await typed("The owner moved the meeting to the library.", "memory-fixture-owner-001", owner);
      await expect.poll(() => received.map(item => item.path)).toEqual([
        "/turn-memory/recall", "/turn-memory/retain", "/turn-memory/recall", "/turn-memory/retain",
      ]);
      expect(received[3]?.content).toBe("User message: The owner moved the meeting to the library.");

      const guest = await pair("Guest's phone", ["client"]);
      await typed("A guest's private message.", "memory-fixture-guest-001", guest);
      expect(received).toHaveLength(4);
    } finally {
      await fixture.close();
    }
  } finally {
    gateway.closeAllConnections();
    await new Promise<void>((resolve, reject) => gateway.close(error => error ? reject(error) : resolve()));
  }
}, 120_000);
