// Part of the server's HTTP API suite; the fixture (one server per file) is server/testing/index-fixture.ts.
import { rmSync } from "node:fs";
import { afterEach, describe, expect, it } from "vitest";
import { BASE, api, drainSharedServer, fakeClaudeDump, mintTestCapability, readJsonFileWhenReady, releaseTurn, useIndexServer } from "./testing/index-fixture.ts";
useIndexServer();

afterEach(drainSharedServer);

type WireRow = { id: string; at: number; role: string; kind: string; text?: string; quote?: { threadId: string; messageId: string; kind: string } };

const claudeBot = async (name: string) => {
  const bot = (await api("POST", "/api/bots", { name })).body.bot;
  expect((await api("PATCH", `/api/bots/${bot.id}`, { modelSelection: { instanceId: "claude", model: "claude-sonnet-5" } })).status).toBe(200);
  return bot;
};

const messagesOf = async (threadId: string) =>
  (await api("GET", `/api/threads/${threadId}/messages?limit=50`)).body.messages as WireRow[];

const botIdle = async (botId: string) => expect.poll(async () => {
  const state = (await api("GET", "/api/bots?messages=0")).body;
  return state.bots.find((candidate: { id: string }) => candidate.id === botId)?.busy;
}, { timeout: 10_000, interval: 20 }).toBe(false);

describe("turn quotes", () => {
  it("lands a valid quote on the turn's final text reply and refuses bad quote requests without replacing it", async () => {
    const bot = await claudeBot("Quote Scout");
    try {
      const sourceText = "I choose the blue plan over green";
      rmSync(fakeClaudeDump, { force: true });
      expect((await api("POST", `/api/bots/${bot.id}/messages`, { text: sourceText })).status).toBe(202);
      await readJsonFileWhenReady(fakeClaudeDump, 15_000);
      const user = (await messagesOf(bot.threadId)).find((message) => message.role === "user" && message.text === sourceText);
      expect(user).toBeDefined();
      const token = await mintTestCapability(BASE, bot.id, bot.threadId);
      const quote = (body: unknown) => fetch(`${BASE}/api/internal/quote-message`, {
        method: "POST",
        headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
        body: JSON.stringify(body),
      });

      const valid = await quote({ threadId: bot.threadId, messageId: user!.id, kind: "choice" });
      expect(valid.status).toBe(200);
      expect(await valid.json()).toMatchObject({
        ok: true, threadId: bot.threadId, messageId: user!.id, kind: "choice", role: "user", at: user!.at,
      });

      for (const bad of [
        { threadId: bot.threadId, messageId: user!.id, kind: "recommendation" },
        { threadId: bot.threadId, messageId: "missing-message", kind: "choice" },
        { threadId: "missing-thread", messageId: user!.id, kind: "choice" },
        { threadId: bot.threadId, messageId: user!.id, kind: "choice", text: "forged model words" },
        { threadId: bot.threadId, messageId: user!.id, kind: "shortlist", fromBotId: "another-bot" },
        { threadId: "   ", messageId: user!.id, kind: "choice" },
        { threadId: bot.threadId, messageId: "", kind: "choice" },
        { threadId: bot.threadId, messageId: user!.id, kind: "unknown" },
      ]) {
        const refused = await quote(bad);
        expect(refused.status).toBeGreaterThanOrEqual(400);
        expect(refused.status).toBeLessThan(500);
      }

      await releaseTurn(bot.id);
      const after = await messagesOf(bot.threadId);
      const reply = after.find((message) => message.role === "bot" && message.kind === "text" && message.text === "released");
      expect(reply).toBeDefined();
      expect(reply!.quote).toEqual({ threadId: bot.threadId, messageId: user!.id, kind: "choice" });
      expect(after.filter((message) => message.quote).map((message) => message.id)).toEqual([reply!.id]);

      const viewer = await fetch(`${BASE}/api/threads/${bot.threadId}/messages/${reply!.id}/quote`);
      expect(viewer.status).toBe(200);
      expect(viewer.headers.get("cache-control")).toBe("private, no-store");
      expect(await viewer.json()).toEqual({
        available: true,
        threadId: bot.threadId,
        messageId: user!.id,
        kind: "choice",
        role: "user",
        author: "You",
        at: user!.at,
        text: sourceText,
      });
    } finally {
      await api("POST", `/api/bots/${bot.id}/interrupt`);
      await api("DELETE", `/api/bots/${bot.id}`);
    }
  });

  it("drops a parked quote when the turn is stopped before producing its reply", async () => {
    const bot = await claudeBot("Stopped Quote");
    try {
      const sourceText = "Stop before you answer";
      rmSync(fakeClaudeDump, { force: true });
      expect((await api("POST", `/api/bots/${bot.id}/messages`, { text: sourceText })).status).toBe(202);
      await readJsonFileWhenReady(fakeClaudeDump, 15_000);
      const user = (await messagesOf(bot.threadId)).find((message) => message.role === "user" && message.text === sourceText);
      expect(user).toBeDefined();
      const token = await mintTestCapability(BASE, bot.id, bot.threadId);
      const parked = await fetch(`${BASE}/api/internal/quote-message`, {
        method: "POST",
        headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
        body: JSON.stringify({ threadId: bot.threadId, messageId: user!.id, kind: "choice" }),
      });
      expect(parked.status).toBe(200);

      expect((await api("POST", `/api/bots/${bot.id}/interrupt`)).status).toBeLessThan(500);
      await botIdle(bot.id);
      const after = await messagesOf(bot.threadId);
      expect(after.filter((message) => message.quote)).toEqual([]);
    } finally {
      await api("POST", `/api/bots/${bot.id}/interrupt`);
      await api("DELETE", `/api/bots/${bot.id}`);
    }
  });
});
