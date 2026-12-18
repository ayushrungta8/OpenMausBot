import type { IncomingMessage, ServerResponse } from "node:http";

import type { MessageQuote } from "../../shared/wire.ts";
import { claimRecallCrossings, recallCrossingLabel } from "../recall-disclosure.ts";
import type { PersonName } from "../replies.ts";
import type { BotRecord, Message, Store } from "../store.ts";
import { TURN_ENDED_REFUSAL } from "../turn-dispatch-guard.ts";
import { internalBodyRefusal } from "./internal-body-ids.ts";
import { acceptTurnQuote, parseTurnQuoteRequest } from "./turn-quotes.ts";

type Json = (res: ServerResponse, status: number, body: unknown) => unknown;
type ReadBody = (req: IncomingMessage) => Promise<unknown>;
type Recall = { roomByThread: { has(threadId: string): boolean }; ownThreads: string[] };

const SESSION_READ_MAX_CHARS = 8_000;

export function handleSessionMessageRead(res: ServerResponse, json: Json, url: URL, input: {
  capabilityThreadId: string;
  store: Pick<Store, "bot" | "groupByThread" | "taskByThread">;
  connectorThread: (botId: string, threadId: string) => unknown;
  recall: (from: BotRecord) => Recall;
  readMessageText: (threadId: string, messageId: string) => { threadId: string; messageId: string; at: number; role: string; text: string; from?: string; peer?: string } | null;
  discloseRecall: (bot: BotRecord, roomThreadId: string, sourceThreadIds: readonly string[]) => void;
}): unknown {
  const fromBotId = String(url.searchParams.get("fromBotId") ?? "");
  const from = input.store.bot(fromBotId);
  if (!from) return json(res, 403, { error: "unknown sender" });
  const fromThreadId = input.capabilityThreadId;
  if (!input.connectorThread(from.id, fromThreadId)) {
    return json(res, 403, { error: "source conversation does not belong to sender" });
  }
  const threadId = String(url.searchParams.get("threadId") ?? "").trim();
  const messageId = String(url.searchParams.get("messageId") ?? "").trim();
  if (!threadId || !messageId) return json(res, 400, { error: "threadId and messageId are required" });
  const recall = input.recall(from);
  const own = recall.ownThreads.includes(threadId);
  const message = own ? input.readMessageText(threadId, messageId) : null;
  if (!message) return json(res, 404, { error: "no such message in your conversations" });
  const readInRoom = Boolean(input.store.groupByThread(fromThreadId));
  const readCrossed = readInRoom && threadId !== fromThreadId && !recall.roomByThread.has(threadId);
  if (readCrossed) input.discloseRecall(from, fromThreadId, [threadId]);
  return json(res, 200, {
    ...message,
    crossed: readCrossed,
    text: message.text.length > SESSION_READ_MAX_CHARS ? `${message.text.slice(0, SESSION_READ_MAX_CHARS)}…` : message.text,
    task: input.store.taskByThread(from.id, threadId)?.title,
  });
}

export function discloseRecallActivity(
  store: Pick<Store, "appendMessage">,
  bot: Pick<BotRecord, "id" | "name" | "color">,
  roomThreadId: string,
  sourceThreadIds: readonly string[],
  language?: string,
): void {
  const crossing = claimRecallCrossings(roomThreadId, sourceThreadIds);
  if (!crossing.count) return;
  store.appendMessage(roomThreadId, {
    role: "bot",
    kind: "activity",
    from: { botId: bot.id, name: bot.name, color: bot.color },
    tool: { name: recallCrossingLabel(bot.name, crossing.count, language), ok: true },
  });
}

export async function handleTurnQuoteRoute(req: IncomingMessage, res: ServerResponse, json: Json, readBody: ReadBody, input: {
  active: () => boolean;
  senderId: string;
  threadId: string;
  owned: () => boolean;
  inRoom: () => boolean;
  liveTurnId: () => string | undefined;
  recall: () => Recall;
  store: Pick<Store, "bot" | "botByThread">;
  read: (threadId: string, messageId: string) => Message | null;
  userNameFor: (threadId: string) => PersonName;
  parked: Map<string, MessageQuote>;
  disclose: (threadId: string) => void;
}): Promise<unknown> {
  const raw = await readBody(req);
  if (!input.active()) return json(res, 401, { error: TURN_ENDED_REFUSAL });
  const masked = raw && typeof raw === "object" && !Array.isArray(raw) ? { ...raw, threadId: input.threadId } : raw;
  const refused = internalBodyRefusal(masked, input.senderId, input.threadId);
  if (refused) return json(res, refused.status, { error: refused.error });
  const request = parseTurnQuoteRequest(raw);
  if (!request) return json(res, 400, { error: "threadId, messageId, and kind (choice, shortlist, or recommendation) are required" });
  const fromThreadId = input.threadId;
  const recall = input.recall();
  const decision = acceptTurnQuote({
    owned: input.owned(),
    fromThreadId,
    fromInRoom: input.inRoom(),
    liveTurnId: input.liveTurnId(),
    request,
    recall,
    store: input.store,
    read: input.read,
    userNameFor: input.userNameFor,
    parked: input.parked,
  });
  if (!decision.ok) return json(res, decision.status, { error: decision.error });
  const { quote, role, author, at, crossed } = decision.accepted;
  if (crossed) input.disclose(quote.threadId);
  return json(res, 200, { ok: true, threadId: quote.threadId, messageId: quote.messageId, kind: quote.kind, role, author, at });
}
