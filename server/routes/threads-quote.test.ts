import { rmSync } from "node:fs";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, beforeEach, describe, expect, it } from "vitest";

import type { MessageQuote, QuoteKind } from "../../shared/wire.ts";
import { SEES_EVERYTHING, VisibleSet, type Viewer } from "../bot-visibility.ts";
import { DATA_DIR } from "../config.ts";
import type { ModelSelection } from "../contracts.ts";
import { json, readBody } from "../harness/http.ts";
import { messagePages, pageSize } from "../host/message-pages.ts";
import * as mdb from "../message-db.ts";
import type { PersonName } from "../replies.ts";
import type { RequestAuth } from "../request-auth.ts";
import { Store, type Message } from "../store.ts";
import { dispatchRoutes } from "./table.ts";
import { createThreadRoutes, type ThreadRouteDeps } from "./threads.ts";

const sonnet: ModelSelection = { instanceId: "claude", model: "claude-sonnet-5" };
const servers: Server[] = [];

beforeEach(() => {
  mdb.closeMessageDb();
  rmSync(DATA_DIR, { recursive: true, force: true });
});
afterEach(async () => {
  mdb.closeMessageDb();
  await Promise.all(servers.splice(0).map((server) => new Promise((done) => server.close(done))));
});

type ServeOptions = {
  visible?: VisibleSet;
  senderFor?: (auth: RequestAuth) => string | null;
  userName?: (threadId: string) => PersonName;
};

async function serve(store: Store, options: ServeOptions = {}) {
  const visible = options.visible ?? new VisibleSet(store.bots, store.groups, SEES_EVERYTHING);
  const deps = {
    store, defaultPage: 50, pageSize, ...messagePages(store), viewerFor: () => ({}), visibleTo: () => visible,
    userName: options.userName ?? (() => "the person"),
    ...(options.senderFor ? { senderFor: options.senderFor } : {}),
    workspaceAccess: () => null, desktopMutationToken: () => undefined, companionMutationToken: () => undefined, cliOwnerToken: () => undefined,
    groupUsageReader: { refresh: () => {} }, messageFileRootsForThread: () => [],
    wireBot: (bot: { id: string; threadId: string; name: string }) => ({ id: bot.id, threadId: bot.threadId, name: bot.name }),
    publicBotQueuedMessages: () => ({}), publicGroupState: (group: unknown) => group,
    botComputerControlSnapshot: () => ({ held: false, helpReason: null }),
  } as unknown as ThreadRouteDeps;
  const routes = [createThreadRoutes(deps)];
  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? "/", "http://localhost");
    const auth = { kind: "loopback", scopes: ["admin"] } as RequestAuth;
    const handled = await dispatchRoutes(routes, { req, res, url, path: url.pathname, method: req.method ?? "GET", auth, json, readBody });
    if (!handled) json(res, 404, { from: "inline routes" });
  });
  servers.push(server);
  await new Promise<void>((ready) => server.listen(0, "127.0.0.1", ready));
  const base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  return async (path: string) => {
    const res = await fetch(`${base}${path}`);
    return { status: res.status, headers: res.headers, body: await res.json() as Record<string, unknown> };
  };
}

const append = (store: Store, threadId: string, extra: Partial<Message> & Pick<Message, "role" | "kind" | "text">): Message =>
  store.appendMessage(threadId, extra);

const withQuote = (store: Store, threadId: string, quote: MessageQuote, extra: Partial<Message> = {}): Message => {
  const reply = append(store, threadId, {
    role: "bot", kind: "text", text: "reply", from: { botId: "bot", name: "Bot", color: "purple" }, ...extra,
  });
  return store.patchMessage(threadId, reply.id, { quote })!;
};

describe("stored message quotes", () => {
  it("persists a patched quote, broadcasts message.patch, and returns it on pages and windows", () => {
    const store = new Store(() => sonnet);
    const bot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const source = append(store, bot.threadId, { role: "user", kind: "text", text: "Use the blue plan", at: 111 });
    const reply = append(store, bot.threadId, { role: "bot", kind: "text", text: "Done", from: { botId: bot.id, name: "Scout", color: "purple" }, at: 222 });
    const later = append(store, bot.threadId, { role: "user", kind: "text", text: "Thanks", at: 333 });
    const quote: MessageQuote = { threadId: bot.threadId, messageId: source.id, kind: "choice" };
    const changes: Array<{ type: string; threadId?: string; message?: Message }> = [];
    store.onChange((change) => { if (change.type === "message.patch") changes.push(change as { type: string; threadId?: string; message?: Message }); });

    const patched = store.patchMessage(bot.threadId, reply.id, { quote });
    expect(patched!.quote).toEqual(quote);
    expect(changes).toHaveLength(1);
    expect(changes[0]).toMatchObject({ type: "message.patch", threadId: bot.threadId, message: { id: reply.id, quote } });

    mdb.closeMessageDb();
    const reloaded = new Store(() => sonnet);
    expect(reloaded.messagesFor(bot.threadId).find((message) => message.id === reply.id)?.quote).toEqual(quote);
    expect(mdb.readMessage(bot.threadId, reply.id)?.quote).toEqual(quote);

    const { messagePage, messagePageBefore, messageWindow } = messagePages(reloaded);
    expect((messagePage(bot.threadId, 50).messages.find((message) => message.id === reply.id) as Message).quote).toEqual(quote);
    expect((messagePageBefore(bot.threadId, later.id, 50)!.messages.find((message) => message.id === reply.id) as Message).quote).toEqual(quote);
    expect((messageWindow(bot.threadId, reply.id, 2)!.messages.find((message) => message.id === reply.id) as Message).quote).toEqual(quote);
  });
});

describe("GET /api/threads/:threadId/messages/:messageId/quote", () => {
  it("returns exact stored text, author, date, role and kind for choice, shortlist and recommendation", async () => {
    const store = new Store(() => sonnet);
    const bot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const choose = append(store, bot.threadId, { role: "user", kind: "text", text: "I choose the blue plan", sender: { id: "p_ada", name: "Ada Lovelace" }, at: 1001 });
    const shortlist = append(store, bot.threadId, { role: "user", kind: "text", text: "Blue or green? Both fit the budget.", at: 1002 });
    const recommendation = append(store, bot.threadId, { role: "bot", kind: "text", text: "I recommend the green plan", from: { botId: bot.id, name: "Scout", color: "purple" }, at: 1003 });
    const cases: Array<{ kind: QuoteKind; source: Message; role: "user" | "bot"; author: string }> = [
      { kind: "choice", source: choose, role: "user", author: "You" },
      { kind: "shortlist", source: shortlist, role: "user", author: "You" },
      { kind: "recommendation", source: recommendation, role: "bot", author: "Scout" },
    ];
    const get = await serve(store);
    for (const { kind, source, role, author } of cases) {
      const target = withQuote(store, bot.threadId, { threadId: bot.threadId, messageId: source.id, kind });
      const response = await get(`/api/threads/${bot.threadId}/messages/${target.id}/quote`);
      expect(response.status).toBe(200);
      expect(response.headers.get("cache-control")).toBe("private, no-store");
      expect(response.body).toEqual({
        available: true,
        threadId: bot.threadId,
        messageId: source.id,
        kind,
        role,
        author,
        at: source.at,
        text: source.text,
      });
    }
  });

  it("resolves room authors: the viewer's own line is You, another person keeps their name, and a bot uses its displayed name", async () => {
    const store = new Store(() => sonnet);
    const bot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const room = store.createGroup("Room", [bot.id]);
    const own = append(store, room.threadId, { role: "user", kind: "text", text: "I pick blue", sender: { id: "p_ada", name: "Ada" }, at: 2001 });
    const other = append(store, room.threadId, { role: "user", kind: "text", text: "I prefer green", sender: { id: "p_bob", name: "Bob" }, at: 2002 });
    const anonymousOther = append(store, room.threadId, { role: "user", kind: "text", text: "Either is fine", sender: { id: "p_guest", name: "" }, at: 2003 });
    const roomBot = append(store, room.threadId, {
      role: "bot", kind: "text", text: "I recommend blue", from: { botId: bot.id, name: "Scout in the room", color: "purple" }, at: 2004,
    });
    const targets = {
      own: withQuote(store, room.threadId, { threadId: room.threadId, messageId: own.id, kind: "choice" }),
      other: withQuote(store, room.threadId, { threadId: room.threadId, messageId: other.id, kind: "shortlist" }),
      anonymousOther: withQuote(store, room.threadId, { threadId: room.threadId, messageId: anonymousOther.id, kind: "shortlist" }),
      roomBot: withQuote(store, room.threadId, { threadId: room.threadId, messageId: roomBot.id, kind: "recommendation" }),
    };
    const get = await serve(store, { senderFor: () => "p_ada", userName: () => "The person" });
    const authorOf = async (messageId: string) => (await get(`/api/threads/${room.threadId}/messages/${messageId}/quote`)).body.author;
    expect(await authorOf(targets.own.id)).toBe("You");
    expect(await authorOf(targets.other.id)).toBe("Bob");
    expect(await authorOf(targets.anonymousOther.id)).toBe("The person");
    expect(await authorOf(targets.roomBot.id)).toBe("Scout in the room");

    const noDisplayName = append(store, room.threadId, {
      role: "bot", kind: "text", text: "I recommend green", from: { botId: bot.id, name: "", color: "purple" }, at: 2005,
    });
    const noDisplayTarget = withQuote(store, room.threadId, { threadId: room.threadId, messageId: noDisplayName.id, kind: "recommendation" });
    expect(await authorOf(noDisplayTarget.id)).toBe("Scout");

    const guestGet = await serve(store, { senderFor: () => "p_ada", userName: () => () => "Guest name" });
    expect((await guestGet(`/api/threads/${room.threadId}/messages/${targets.anonymousOther.id}/quote`)).body.author).toBe("Guest name");
  });

  it("reads the source as stored now, so a correction shows new words while an older branch keeps the words it had", async () => {
    const store = new Store(() => sonnet);
    const bot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const source = append(store, bot.threadId, { role: "user", kind: "text", text: "Original pick", at: 3001 });
    const target = withQuote(store, bot.threadId, { threadId: bot.threadId, messageId: source.id, kind: "choice" });
    const get = await serve(store);

    store.patchMessage(bot.threadId, source.id, { text: "Corrected pick" });
    expect((await get(`/api/threads/${bot.threadId}/messages/${target.id}/quote`)).body).toMatchObject({
      available: true, text: "Corrected pick", kind: "choice", author: "You", at: 3001,
    });

    const oldBranchSource = append(store, bot.threadId, { role: "user", kind: "text", text: "Old branch wording", at: 3002 });
    const oldBranchTarget = withQuote(store, bot.threadId, { threadId: bot.threadId, messageId: oldBranchSource.id, kind: "shortlist" });
    const corrected = store.branchMessage(bot.threadId, oldBranchSource.id, "Edited branch wording");
    expect(corrected).not.toBeNull();
    expect(mdb.readMessage(bot.threadId, oldBranchSource.id)?.text).toBe("Old branch wording");
    expect((await get(`/api/threads/${bot.threadId}/messages/${oldBranchTarget.id}/quote`)).body).toMatchObject({
      available: true, text: "Old branch wording", at: 3002,
    });
    const correctedTarget = withQuote(store, bot.threadId, { threadId: bot.threadId, messageId: corrected!.id, kind: "shortlist" });
    expect((await get(`/api/threads/${bot.threadId}/messages/${correctedTarget.id}/quote`)).body).toMatchObject({
      available: true, text: "Edited branch wording", at: corrected!.at,
    });
  });

  it("returns 404 when the target conversation is missing or hidden, or the message has no quote", async () => {
    const store = new Store(() => sonnet);
    const visibleBot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const privateBot = store.createBot({ name: "Private", visibility: { people: ["bob@example.test"] } }, { seedMessages: false });
    const plain = append(store, visibleBot.threadId, { role: "user", kind: "text", text: "No quote here", at: 4001 });
    const privateQuoted = withQuote(store, privateBot.threadId, { threadId: visibleBot.threadId, messageId: plain.id, kind: "choice" });
    const ada = new VisibleSet(store.bots, store.groups, { kind: "member", email: "ada@example.test" });
    const get = await serve(store, { visible: ada });
    const hidden = { status: 404, body: { error: "no such conversation" } };

    expect(await get("/api/threads/missing-thread/messages/m1/quote")).toMatchObject(hidden);
    expect(await get(`/api/threads/${privateBot.threadId}/messages/${privateQuoted.id}/quote`)).toMatchObject(hidden);
    const noQuote = await get(`/api/threads/${visibleBot.threadId}/messages/${plain.id}/quote`);
    expect(noQuote.status).toBe(404);
    expect(noQuote.body).toEqual({ error: "no quote on that message" });
    expect(noQuote.headers.get("cache-control")).toBe("private, no-store");
    expect((await get(`/api/threads/${visibleBot.threadId}/messages/missing-message/quote`)).body).toEqual({ error: "no quote on that message" });
  });

  it("hides missing, deleted, private, other-account, wrong-thread, non-text and empty sources without leaking details", async () => {
    const store = new Store(() => sonnet);
    const bot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const privateBot = store.createBot({ name: "Private", visibility: { people: ["bob@example.test"] } }, { seedMessages: false });
    const deletedBot = store.createBot({ name: "Deleted" }, { seedMessages: false });
    const secret = "the private launch code is 8844";
    const privateSource = append(store, privateBot.threadId, { role: "user", kind: "text", text: secret, at: 5001 });
    const mismatchSource = append(store, privateBot.threadId, { role: "user", kind: "text", text: "Another conversation source", at: 5007 });
    const deletedSource = append(store, deletedBot.threadId, { role: "user", kind: "text", text: "Deleted thread source", at: 5002 });
    const activity = append(store, bot.threadId, { role: "bot", kind: "activity", text: "tool step", at: 5004 });
    const blank = append(store, bot.threadId, { role: "user", kind: "text", text: "   ", at: 5005 });
    append(store, bot.threadId, { role: "user", kind: "text", text: "Present", at: 5006 });

    const makeTarget = (quote: MessageQuote) => withQuote(store, bot.threadId, quote).id;
    const missingSource = makeTarget({ threadId: bot.threadId, messageId: "missing-message", kind: "choice" });
    const missingConversation = makeTarget({ threadId: "missing-thread", messageId: "m1", kind: "choice" });
    const privateTarget = makeTarget({ threadId: privateBot.threadId, messageId: privateSource.id, kind: "shortlist" });
    const wrongConversation = makeTarget({ threadId: bot.threadId, messageId: mismatchSource.id, kind: "choice" });
    const notText = makeTarget({ threadId: bot.threadId, messageId: activity.id, kind: "recommendation" });
    const emptyText = makeTarget({ threadId: bot.threadId, messageId: blank.id, kind: "choice" });
    const deletedTarget = makeTarget({ threadId: deletedBot.threadId, messageId: deletedSource.id, kind: "shortlist" });
    expect(store.deleteBot(deletedBot.id)).toBe(true);

    const ada = new VisibleSet(store.bots, store.groups, { kind: "member", email: "ada@example.test" });
    const get = await serve(store, { visible: ada });
    for (const messageId of [missingSource, missingConversation, privateTarget, wrongConversation, notText, emptyText, deletedTarget]) {
      const response = await get(`/api/threads/${bot.threadId}/messages/${messageId}/quote`);
      expect(response.status).toBe(200);
      expect(response.body).toEqual({ available: false });
      expect(JSON.stringify(response.body)).not.toContain(secret);
      expect(response.headers.get("cache-control")).toBe("private, no-store");
    }

    const bob = new VisibleSet(store.bots, store.groups, { kind: "member", email: "bob@example.test" });
    const bobGet = await serve(store, { visible: bob });
    expect((await bobGet(`/api/threads/${bot.threadId}/messages/${privateTarget}/quote`)).body).toEqual({
      available: true, threadId: privateBot.threadId, messageId: privateSource.id, kind: "shortlist", role: "user", author: "You", at: 5001, text: secret,
    });
  });
});

describe("thread message pages", () => {
  it("refuses a conversation the viewer cannot see before reading its messages or its messages around an id", async () => {
    const store = new Store(() => sonnet);
    const visibleBot = store.createBot({ name: "Scout" }, { seedMessages: false });
    const privateBot = store.createBot({ name: "Private", visibility: { people: ["bob@example.test"] } }, { seedMessages: false });
    const shown = append(store, visibleBot.threadId, { role: "user", kind: "text", text: "Public line", at: 6001 });
    const hidden = append(store, privateBot.threadId, { role: "user", kind: "text", text: "Private line", at: 6002 });
    const ada: Viewer = { kind: "member", email: "ada@example.test" };
    const adaGet = await serve(store, { visible: new VisibleSet(store.bots, store.groups, ada) });
    const hiddenAnswer = { status: 404, body: { error: "no such conversation" } };

    expect(await adaGet(`/api/threads/${privateBot.threadId}/messages?limit=10`)).toMatchObject(hiddenAnswer);
    expect(await adaGet(`/api/threads/${privateBot.threadId}/messages?around=${hidden.id}&limit=10`)).toMatchObject(hiddenAnswer);
    expect(await adaGet("/api/threads/missing-thread/messages")).toMatchObject(hiddenAnswer);
    const visible = await adaGet(`/api/threads/${visibleBot.threadId}/messages?limit=10`);
    expect(visible.status).toBe(200);
    expect((visible.body.messages as Message[]).map((message) => message.id)).toEqual([shown.id]);
    expect((visible.body.messages as Message[]).map((message) => message.text)).toEqual(["Public line"]);

    const bobGet = await serve(store, { visible: new VisibleSet(store.bots, store.groups, { kind: "member", email: "bob@example.test" }) });
    const bobPage = await bobGet(`/api/threads/${privateBot.threadId}/messages?limit=10`);
    expect(bobPage.status).toBe(200);
    expect((bobPage.body.messages as Message[]).map((message) => message.text)).toEqual(["Private line"]);
  });

  it("answers ?around on an older edited branch read-only and leaves the active leaf and active path unchanged", async () => {
    const builder = new Store(() => sonnet);
    const bot = builder.createBot({ name: "Scout" }, { seedMessages: false });
    const threadId = bot.threadId;
    append(builder, threadId, { role: "user", kind: "text", text: "first" });
    const kept = append(builder, threadId, { role: "user", kind: "text", text: "kept branch" });
    for (let i = 0; i < 6; i += 1) append(builder, threadId, { role: "user", kind: "text", text: `kept ${i}` });
    const edited = builder.branchMessage(threadId, kept.id, "edited branch")!;
    append(builder, threadId, { role: "user", kind: "text", text: "edited 0" });
    builder.setActiveLeaf(threadId, kept.id);
    const leaf = builder.activeLeaf(threadId);
    expect(leaf).not.toBe(builder.messagesFor(threadId).at(-1)!.id);
    expect(leaf).not.toBeNull();
    const snapshot = builder.messagesFor(threadId).map((message) => ({ id: message.id, text: message.text, parentId: message.parentId }));
    const activePath = builder.activePath(threadId).map((message) => message.id);
    expect(activePath).toContain(kept.id);
    expect(activePath).not.toContain(edited.id);

    const reader = new Store(() => sonnet);
    const get = await serve(reader);
    expect(reader.activeLeaf(threadId)).toBe(leaf);
    const page = await get(`/api/threads/${threadId}/messages?around=${kept.id}&limit=3`);
    expect(page.status).toBe(200);
    expect(page.body.activeLeafId).toBe(leaf);
    const messages = page.body.messages as Message[];
    expect(messages.some((message) => message.id === kept.id && message.text === "kept branch")).toBe(true);
    expect(messages.some((message) => message.id === edited.id || message.text === "edited branch")).toBe(false);
    expect(reader.activeLeaf(threadId)).toBe(leaf);
    expect(reader.activePath(threadId).map((message) => message.id)).toEqual(activePath);
    expect(reader.messagesFor(threadId).map((message) => ({ id: message.id, text: message.text, parentId: message.parentId }))).toEqual(snapshot);
    expect(new Store(() => sonnet).activeLeaf(threadId)).toBe(leaf);
    expect(new Store(() => sonnet).messagesFor(threadId).map((message) => ({ id: message.id, text: message.text, parentId: message.parentId }))).toEqual(snapshot);
  });
});
