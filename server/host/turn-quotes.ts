import { z } from "zod";

import type { MessageQuote, QuoteKind } from "../../shared/wire.ts";
import type { PersonName } from "../replies.ts";
import type { Message, Store } from "../store.ts";
import { parkedFilesKey } from "./turn-attachments.ts";

/** A quoted person's line: their non-blank sender name, else the conversation's person name. */
export function quoteAuthorOf(name: PersonName, line: Pick<Message, "sender">): string {
  if (typeof name === "function") return name(line);
  const sender = line.sender?.name;
  return sender?.trim() ? sender : name;
}

/** Parks the latest valid quote for this thread and turn until the turn settles. */
export function parkTurnQuote(parked: Map<string, MessageQuote>, threadId: string, turnId: string | undefined, quote: MessageQuote): void {
  parked.set(parkedFilesKey(threadId, turnId), quote);
}

/** Takes only this turn's parked quote and drops every other quote parked on the same thread. */
export function takeTurnQuote(parked: Map<string, MessageQuote>, threadId: string, turnId: string | undefined): MessageQuote | undefined {
  const own = parkedFilesKey(threadId, turnId);
  const quote = parked.get(own);
  forgetThreadQuotes(parked, threadId);
  return quote;
}

export function forgetThreadQuotes(parked: Map<string, MessageQuote>, threadId: string): void {
  for (const key of parked.keys()) {
    if (key.startsWith(`${threadId}:`)) parked.delete(key);
  }
}

export function forgetTurnQuotes(parked: Map<string, MessageQuote>, turnId: string): void {
  for (const key of parked.keys()) {
    if (key.endsWith(`:${turnId}`)) parked.delete(key);
  }
}

/** Lands a successful turn's quote on its final non-empty active-path bot reply. */
export function landTurnQuote(
  store: Pick<Store, "activePath" | "patchMessage">,
  threadId: string,
  turnId: string | undefined,
  quote: MessageQuote | undefined,
  succeeded: boolean,
): boolean {
  if (!succeeded || !turnId || !quote) return false;
  const reply = store.activePath(threadId).findLast((message) =>
    message.role === "bot" && message.kind === "text" && message.turnId === turnId && Boolean(message.text?.trim()));
  if (!reply) return false;
  store.patchMessage(threadId, reply.id, { quote } satisfies Partial<Message>);
  return true;
}

export interface TurnQuoteRequest {
  threadId: string;
  messageId: string;
  kind: QuoteKind;
}

const turnQuoteRequest = z.object({
  threadId: z.string().trim().min(1).max(128),
  messageId: z.string().trim().min(1).max(256),
  kind: z.enum(["choice", "shortlist", "recommendation"]),
}).strict();

/** Reads only the reference and kind a bot may send: no model text or forged sender fields pass. */
export function parseTurnQuoteRequest(raw: unknown): TurnQuoteRequest | null {
  const parsed = turnQuoteRequest.safeParse(raw);
  return parsed.success ? parsed.data : null;
}

export type TurnQuoteRejection = { status: 400 | 403 | 404; error: string };

export type TurnQuoteAcceptance = {
  quote: MessageQuote;
  role: "user" | "bot";
  author: string;
  at: number;
  crossed: boolean;
};

export type TurnQuoteDecision = { ok: true; accepted: TurnQuoteAcceptance } | ({ ok: false } & TurnQuoteRejection);

/** Validates one internal quote request against stored messages and parks only a valid quote for the running turn. */
export function acceptTurnQuote(input: {
  owned: boolean;
  fromThreadId: string;
  fromInRoom: boolean;
  liveTurnId: string | undefined;
  request: TurnQuoteRequest;
  recall: { ownThreads: readonly string[]; roomByThread: { has(threadId: string): boolean } };
  store: Pick<Store, "bot" | "botByThread">;
  read(threadId: string, messageId: string): Message | null;
  userNameFor(threadId: string): PersonName;
  parked: Map<string, MessageQuote>;
}): TurnQuoteDecision {
  const { request } = input;
  if (!input.owned) return { ok: false, status: 403, error: "source conversation does not belong to sender" };
  if (!input.recall.ownThreads.includes(request.threadId)) return { ok: false, status: 404, error: "no such message in your conversations" };
  const source = input.read(request.threadId, request.messageId);
  if (!source) return { ok: false, status: 404, error: "no such message in your conversations" };
  if (source.kind !== "text" || !source.text?.trim()) return { ok: false, status: 400, error: "only non-empty text messages can be quoted" };
  const expectedRole = request.kind === "recommendation" ? "bot" : "user";
  if ((source.role !== "user" && source.role !== "bot") || source.role !== expectedRole) {
    return { ok: false, status: 400, error: request.kind === "recommendation" ? "recommendation quotes a bot message" : `${request.kind} quotes a user message` };
  }
  const role: "user" | "bot" = source.role === "bot" ? "bot" : "user";
  const quote: MessageQuote = { threadId: request.threadId, messageId: request.messageId, kind: request.kind };
  const crossed = input.fromInRoom && request.threadId !== input.fromThreadId && !input.recall.roomByThread.has(request.threadId);
  parkTurnQuote(input.parked, input.fromThreadId, input.liveTurnId, quote);
  const author = role === "bot"
    ? source.from?.name ?? (source.from?.botId ? input.store.bot(source.from.botId)?.name : undefined) ?? input.store.botByThread(request.threadId)?.name ?? "Assistant"
    : quoteAuthorOf(input.userNameFor(request.threadId), source);
  return { ok: true, accepted: { quote, role, author, at: source.at, crossed } };
}
