// Stable, reversible opaque IDs for the personal agenda. A provider's calendar, event, task-list and task IDs are only
// unique within one connected account (and tasks only within one list), so each ID the personal route returns names its
// kind, the person or owner it belongs to, the account and the container it came from. Writes decode that source and use
// the same account and container, never a default account or an ID supplied for another person.
const PREFIX = "ag1_";

export type AgendaIdKind = "calendar" | "event" | "taskList" | "task";

const KIND_TAG: Record<AgendaIdKind, string> = {
  calendar: "c",
  event: "e",
  taskList: "l",
  task: "t",
};

export interface AgendaIdSource {
  kind: AgendaIdKind;
  /** The signed-in person's stable key, or "owner" for the personal server's owner. */
  actor: string;
  /** The active connected account this item belongs to; null for the connection's default account. */
  account: string | null;
  /** Calendar ID for a calendar or event; task-list ID for a task list or task. */
  container: string;
  /** Event ID for an event; task ID for a task. */
  item?: string;
}

const encodeTuple = (parts: ReadonlyArray<string | number | null>): string =>
  Buffer.from(JSON.stringify(parts)).toString("base64url");

const nonEmpty = (value: unknown): value is string => typeof value === "string" && value.length > 0;

export function encodeAgendaId(source: AgendaIdSource): string {
  const container = source.container;
  const item = source.kind === "event" || source.kind === "task" ? source.item ?? null : null;
  return PREFIX + encodeTuple([KIND_TAG[source.kind], 1, source.actor, source.account, container, item]);
}

export function decodeAgendaId(raw: string, expected: AgendaIdKind): AgendaIdSource | null {
  if (typeof raw !== "string" || raw.length > 8192 || !raw.startsWith(PREFIX)) return null;
  const encoded = raw.slice(PREFIX.length);
  if (!/^[A-Za-z0-9_-]+$/.test(encoded)) return null;
  let parsed: unknown;
  try {
    parsed = JSON.parse(Buffer.from(encoded, "base64url").toString("utf8"));
  } catch {
    return null;
  }
  if (!Array.isArray(parsed) || parsed.length !== 6) return null;
  const [tag, version, actor, account, container, item] = parsed as unknown[];
  if (tag !== KIND_TAG[expected] || version !== 1) return null;
  if (!nonEmpty(actor) || typeof container !== "string" || !container) return null;
  if (account !== null && !nonEmpty(account)) return null;
  const itemRequired = expected === "event" || expected === "task";
  if (itemRequired ? !nonEmpty(item) : item !== null) return null;
  const source: AgendaIdSource = {
    kind: expected,
    actor,
    account: account as string | null,
    container,
    ...(itemRequired ? { item: item as string } : {}),
  };
  if (encodeAgendaId(source) !== raw) return null;
  return source;
}
