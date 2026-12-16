import { describe, expect, it, vi } from "vitest";

import type { MessageQuote } from "../../shared/wire.ts";
import type { Message, Store } from "../store.ts";
import { acceptTurnQuote, landTurnQuote, parkTurnQuote, parseTurnQuoteRequest, takeTurnQuote } from "./turn-quotes.ts";

const quote: MessageQuote = { threadId: "thread-a", messageId: "u1", kind: "choice" };

describe("parseTurnQuoteRequest", () => {
  it("accepts only trimmed ids and one of the three kinds", () => {
    expect(parseTurnQuoteRequest({ threadId: " thread-a ", messageId: " message-1 ", kind: "shortlist" }))
      .toEqual({ threadId: "thread-a", messageId: "message-1", kind: "shortlist" });
    expect(parseTurnQuoteRequest({ threadId: "thread-a", messageId: "message-1", kind: "recommendation" }))
      .toEqual({ threadId: "thread-a", messageId: "message-1", kind: "recommendation" });
  });

  it("rejects unknown kinds, blank ids, missing fields, model text and forged sender fields", () => {
    for (const raw of [
      null,
      [],
      "text",
      {},
      { threadId: "thread-a", messageId: "message-1" },
      { threadId: "thread-a", messageId: "message-1", kind: "suggestion" },
      { threadId: "   ", messageId: "message-1", kind: "choice" },
      { threadId: "thread-a", messageId: "", kind: "choice" },
      { threadId: "thread-a", messageId: "message-1", kind: "choice", text: "forged model words" },
      { threadId: "thread-a", messageId: "message-1", kind: "choice", fromBotId: "bot-other" },
      { threadId: "thread-a", messageId: "message-1", kind: "choice", quote: { text: "forged" } },
      { threadId: "thread-a", messageId: "message-1", kind: "choice", author: "Ada" },
    ]) {
      expect(parseTurnQuoteRequest(raw)).toBeNull();
    }
  });
});

describe("parked turn quotes", () => {
  it("keeps the latest quote per thread and turn and drops every quote left on that thread", () => {
    const parked = new Map<string, MessageQuote>();
    const first: MessageQuote = { threadId: "thread-a", messageId: "u1", kind: "shortlist" };
    const second: MessageQuote = { threadId: "thread-a", messageId: "u2", kind: "choice" };
    parkTurnQuote(parked, "thread-a", "turn-1", first);
    parkTurnQuote(parked, "thread-a", "turn-1", second);
    parkTurnQuote(parked, "thread-a", "turn-2", first);
    parkTurnQuote(parked, "thread-b", "turn-1", first);

    expect(takeTurnQuote(parked, "thread-a", "turn-1")).toEqual(second);
    expect([...parked.keys()]).toEqual(["thread-b:turn-1"]);
    expect(takeTurnQuote(parked, "thread-a", "turn-1")).toBeUndefined();
  });

  it("drops another turn's quote on the same thread instead of returning it", () => {
    const parked = new Map<string, MessageQuote>();
    parkTurnQuote(parked, "thread-a", "turn-2", quote);
    expect(takeTurnQuote(parked, "thread-a", "turn-1")).toBeUndefined();
    expect(parked.size).toBe(0);
  });
});

function threadStore(messages: Message[]) {
  const path = [...messages];
  const patchMessage = vi.fn((_threadId: string, messageId: string, patch: Partial<Message>) => {
    const at = path.findIndex((message) => message.id === messageId);
    if (at === -1) return null;
    path[at] = { ...path[at]!, ...patch };
    return path[at]!;
  });
  const activePath = vi.fn((_threadId: string) => path);
  const store = { activePath, patchMessage } as unknown as Pick<Store, "activePath" | "patchMessage">;
  return { path, activePath, patchMessage, store };
}

const line = (input: Partial<Message> & Pick<Message, "id" | "role" | "kind" | "text">): Message =>
  ({ at: 1_700_000_000_000, ...input }) as Message;

describe("landTurnQuote", () => {
  it("lands on the final non-empty active-path bot text reply of the turn", () => {
    const { path, activePath, patchMessage, store } = threadStore([
      line({ id: "u1", role: "user", kind: "text", text: "Go", turnId: "turn-1" }),
      line({ id: "b1", role: "bot", kind: "text", text: "early", turnId: "turn-1" }),
      line({ id: "a1", role: "bot", kind: "activity", text: "tool", turnId: "turn-1" }),
      line({ id: "b2", role: "bot", kind: "text", text: "final", turnId: "turn-1" }),
      line({ id: "b3", role: "bot", kind: "text", text: "   ", turnId: "turn-1" }),
      line({ id: "b4", role: "bot", kind: "text", text: "another turn", turnId: "turn-2" }),
    ]);

    expect(landTurnQuote(store, "thread-a", "turn-1", quote, true)).toBe(true);
    expect(activePath).toHaveBeenCalledWith("thread-a");
    expect(patchMessage).toHaveBeenCalledWith("thread-a", "b2", { quote });
    expect(path.find((message) => message.id === "b1")!.quote).toBeUndefined();
    expect(path.find((message) => message.id === "b2")!.quote).toEqual(quote);
    expect(path.find((message) => message.id === "b4")!.quote).toBeUndefined();
  });

  it("drops a failed, cancelled, unreplied or other-turn quote without patching anything", () => {
    for (const [messages, succeeded, turnId] of [
      [[line({ id: "b1", role: "bot", kind: "text", text: "reply", turnId: "turn-1" })], false, "turn-1"],
      [[line({ id: "b1", role: "bot", kind: "text", text: "reply", turnId: "turn-1" })], true, "turn-2"],
      [[line({ id: "u1", role: "user", kind: "text", text: "prompt", turnId: "turn-1" })], true, "turn-1"],
      [[line({ id: "a1", role: "bot", kind: "activity", text: "tool", turnId: "turn-1" })], true, "turn-1"],
      [[line({ id: "b1", role: "bot", kind: "text", text: "  ", turnId: "turn-1" })], true, "turn-1"],
      [[line({ id: "b1", role: "bot", kind: "text", text: "reply", turnId: "turn-1" })], true, undefined],
    ] as const) {
      const { patchMessage, store } = threadStore([...messages]);
      expect(landTurnQuote(store, "thread-a", turnId, quote, succeeded)).toBe(false);
      expect(patchMessage).not.toHaveBeenCalled();
    }
    const { patchMessage, store } = threadStore([line({ id: "b1", role: "bot", kind: "text", text: "reply", turnId: "turn-1" })]);
    expect(landTurnQuote(store, "thread-a", "turn-1", undefined, true)).toBe(false);
    expect(patchMessage).not.toHaveBeenCalled();
  });
});

const bot = { id: "bot-a", name: "Scout", threadId: "thread-a" };
const quoteStore = {
  bot: (id: string) => id === bot.id ? bot : undefined,
  botByThread: (threadId: string) => threadId === bot.threadId ? bot : undefined,
} as unknown as Parameters<typeof acceptTurnQuote>[0]["store"];

const sources: Record<string, Message> = {
  "thread-a:u1": line({ id: "u1", role: "user", kind: "text", text: "I choose the blue option", at: 101, sender: { id: "p_ada", name: "Ada" } }),
  "thread-a:u2": line({ id: "u2", role: "user", kind: "text", text: "The options are blue and green", at: 202 }),
  "thread-a:b1": line({ id: "b1", role: "bot", kind: "text", text: "I recommend the green plan", at: 303, from: { botId: "bot-a", name: "Scout", color: "#fff" } }),
  "thread-a:a1": line({ id: "a1", role: "bot", kind: "activity", text: "called a tool", at: 404 }),
  "thread-a:e1": line({ id: "e1", role: "user", kind: "text", text: "   ", at: 505 }),
  "thread-b:u-b": line({ id: "u-b", role: "user", kind: "text", text: "From another conversation", at: 606 }),
  "room-1:u-room": line({ id: "u-room", role: "user", kind: "text", text: "Ada picks blue", at: 707, sender: { id: "p_ada", name: "Ada Lovelace" } }),
  "room-1:u-guest": line({ id: "u-guest", role: "user", kind: "text", text: "Either works", at: 808, sender: { id: "p_guest", name: "" } }),
};

function decide(overrides: Partial<Parameters<typeof acceptTurnQuote>[0]> = {}) {
  const parked = overrides.parked ?? new Map<string, MessageQuote>();
  const readCalls: string[] = [];
  const input: Parameters<typeof acceptTurnQuote>[0] = {
    owned: true,
    fromThreadId: "thread-a",
    fromInRoom: false,
    liveTurnId: "turn-1",
    request: { threadId: "thread-a", messageId: "u1", kind: "choice" },
    recall: { ownThreads: ["thread-a", "thread-b", "room-1"], roomByThread: new Set<string>() },
    store: quoteStore,
    read: (threadId, messageId) => {
      readCalls.push(`${threadId}:${messageId}`);
      return sources[`${threadId}:${messageId}`] ?? null;
    },
    userNameFor: () => "User",
    parked,
    ...overrides,
  };
  const decision = acceptTurnQuote(input);
  return { decision, parked, readCalls };
}

function expectParkedEmpty(parked: Map<string, MessageQuote>) {
  expect([...parked.keys()]).toEqual([]);
}

describe("acceptTurnQuote", () => {
  it.each([
    ["choice", "u1", "user", "Ada", 101],
    ["shortlist", "u2", "user", "User", 202],
    ["recommendation", "b1", "bot", "Scout", 303],
  ] as const)("accepts %s on a %s message and parks it for the running turn", (kind, messageId, role, author, at) => {
    const request = { threadId: "thread-a", messageId, kind };
    const { decision, parked } = decide({ request });
    expect(decision).toEqual({
      ok: true,
      accepted: { quote: { threadId: "thread-a", messageId, kind }, role, author, at, crossed: false },
    });
    expect([...parked.entries()]).toEqual([["thread-a:turn-1", { threadId: "thread-a", messageId, kind }]]);
  });

  it("keeps the latest valid quote for the same thread and turn", () => {
    const parked = new Map<string, MessageQuote>();
    decide({ parked, request: { threadId: "thread-a", messageId: "u1", kind: "choice" } });
    const latest = decide({ parked, request: { threadId: "thread-a", messageId: "u2", kind: "shortlist" } });
    expect(latest.decision.ok).toBe(true);
    expect([...parked.entries()]).toEqual([["thread-a:turn-1", { threadId: "thread-a", messageId: "u2", kind: "shortlist" }]]);
  });

  it("rejects a kind whose role does not match and parks nothing", () => {
    for (const [kind, messageId, error] of [
      ["choice", "b1", "choice quotes a user message"],
      ["shortlist", "b1", "shortlist quotes a user message"],
      ["recommendation", "u1", "recommendation quotes a bot message"],
    ] as const) {
      const parked = new Map<string, MessageQuote>([["thread-a:turn-0", quote]]);
      const { decision } = decide({ parked, request: { threadId: "thread-a", messageId, kind } });
      expect(decision).toEqual({ ok: false, status: 400, error });
      expect([...parked.entries()]).toEqual([["thread-a:turn-0", quote]]);
    }
  });

  it("rejects forged, unknown, missing, non-text and empty sources and parks nothing", () => {
    const cases: Array<[string, Partial<Parameters<typeof acceptTurnQuote>[0]>, { status: number; error: string }]> = [
      ["unowned conversation", { owned: false }, { status: 403, error: "source conversation does not belong to sender" }],
      ["other bot's private thread", { request: { threadId: "private-other", messageId: "u1", kind: "choice" } }, { status: 404, error: "no such message in your conversations" }],
      ["unknown message", { request: { threadId: "thread-a", messageId: "nope", kind: "choice" } }, { status: 404, error: "no such message in your conversations" }],
      ["message from another conversation", { request: { threadId: "thread-a", messageId: "u-b", kind: "choice" } }, { status: 404, error: "no such message in your conversations" }],
      ["activity message", { request: { threadId: "thread-a", messageId: "a1", kind: "recommendation" } }, { status: 400, error: "only non-empty text messages can be quoted" }],
      ["blank text", { request: { threadId: "thread-a", messageId: "e1", kind: "choice" } }, { status: 400, error: "only non-empty text messages can be quoted" }],
    ];
    for (const [, overrides, expected] of cases) {
      const { decision, parked } = decide(overrides);
      expect(decision).toMatchObject({ ok: false, ...expected });
      expectParkedEmpty(parked);
    }
  });

  it("returns a 4xx without reading the message when the conversation is not in its recall set", () => {
    const { decision, readCalls } = decide({ request: { threadId: "private-other", messageId: "u1", kind: "choice" } });
    expect(decision).toMatchObject({ ok: false, status: 404 });
    expect(readCalls).toEqual([]);
  });

  it("resolves a room sender's stored name and falls back to the conversation's person name", () => {
    const fromRoom = decide({
      fromThreadId: "room-1",
      fromInRoom: true,
      request: { threadId: "room-1", messageId: "u-room", kind: "shortlist" },
    });
    expect(fromRoom.decision).toMatchObject({ ok: true, accepted: { author: "Ada Lovelace", role: "user" } });

    const fallback = decide({
      request: { threadId: "thread-a", messageId: "u2", kind: "shortlist" },
      userNameFor: () => (message) => message.sender?.id ?? "The person",
    });
    expect(fallback.decision).toMatchObject({ ok: true, accepted: { author: "The person" } });

    const blankSender = decide({
      fromThreadId: "room-1",
      fromInRoom: true,
      request: { threadId: "room-1", messageId: "u-guest", kind: "shortlist" },
      userNameFor: () => "The person",
    });
    expect(blankSender.decision).toMatchObject({ ok: true, accepted: { author: "The person" } });
  });

  it("resolves a bot's name from its message, its bot id or the direct conversation", () => {
    const fromMessage = decide({ request: { threadId: "thread-a", messageId: "b1", kind: "recommendation" } });
    expect(fromMessage.decision).toMatchObject({ ok: true, accepted: { author: "Scout" } });

    const byBotId = decide({
      store: {
        bot: (id: string) => id === bot.id ? bot : undefined,
        botByThread: () => undefined,
      } as unknown as Parameters<typeof acceptTurnQuote>[0]["store"],
      request: { threadId: "thread-a", messageId: "b1", kind: "recommendation" },
      read: (threadId, messageId) => {
        const source = sources[`${threadId}:${messageId}`];
        return source && source.id === "b1" ? { ...source, from: { botId: bot.id } as Message["from"] } : (source ?? null);
      },
    });
    expect(byBotId.decision).toMatchObject({ ok: true, accepted: { author: "Scout" } });

    const byThread = decide({
      request: { threadId: "thread-a", messageId: "b1", kind: "recommendation" },
      read: (threadId, messageId) => {
        const source = sources[`${threadId}:${messageId}`];
        return source && source.id === "b1" ? { ...source, from: undefined } : (source ?? null);
      },
    });
    expect(byThread.decision).toMatchObject({ ok: true, accepted: { author: "Scout" } });
  });

  it("reports a recall crossing only from a room into a conversation outside its joined rooms", () => {
    const fromRoomToOther = decide({
      fromThreadId: "room-1",
      fromInRoom: true,
      request: { threadId: "thread-b", messageId: "u-b", kind: "choice" },
    });
    expect(fromRoomToOther.decision).toMatchObject({ ok: true, accepted: { crossed: true } });

    const intoJoinedRoom = decide({
      fromThreadId: "room-1",
      fromInRoom: true,
      recall: { ownThreads: ["room-1", "thread-b"], roomByThread: new Set(["thread-b"]) },
      request: { threadId: "thread-b", messageId: "u-b", kind: "choice" },
    });
    expect(intoJoinedRoom.decision).toMatchObject({ ok: true, accepted: { crossed: false } });

    const direct = decide({
      fromInRoom: false,
      request: { threadId: "thread-b", messageId: "u-b", kind: "choice" },
    });
    expect(direct.decision).toMatchObject({ ok: true, accepted: { crossed: false } });
  });
});
