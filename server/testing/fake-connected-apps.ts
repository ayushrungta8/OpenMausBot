// A loopback stand-in for the managed connected-apps service (cloudflare/composio-broker): the connected list, and an MCP
// endpoint that answers the Google tools the way Composio's multi-execute tool does, as the default connected account.
import { createServer } from "node:http";

import { CALENDAR_LIST_TOOL, CALENDARS_TOOL, GMAIL_FETCH_TOOL, GMAIL_MESSAGE_TOOL, GMAIL_PROFILE_TOOL, GMAIL_THREAD_TOOL, OUTLOOK_LIST_TOOL, OUTLOOK_MESSAGE_TOOL } from "../connected-reads.ts";

export interface FakeConnectedApps {
  url: string;
  token: string;
  connected: Record<string, boolean>;
  /** The connected accounts the list names per app. */
  accounts: Record<string, Array<{ id: string; status: string }>>;
  /** While set, the connected list answers this many more times, then HTTP 503 until cleared. */
  inventoryFailsAfter?: number;
  address: string;
  /** Google Calendar event resources of the primary calendar. */
  events: unknown[];
  /** Google Tasks task lists and tasks, as Google Tasks API resources (`listId` is kept on each task). */
  taskLists: Array<Record<string, unknown>>;
  tasks: Array<Record<string, unknown>>;
  /** Composio GMAIL_FETCH_EMAILS messages. */
  emails: unknown[];
  calendars: unknown[];
  /** Synthetic page sizes for Google Calendar/Tasks list tools; unset returns every item at once. */
  pageSize?: Partial<Record<"calendars" | "events" | "taskLists" | "tasks", number>>;
  /** Where synthetic list pages put `nextPageToken`: at the top level (default) or inside `response_data`. */
  pageEnvelope?: "top" | "response_data";
  /** Microsoft Graph message resources, as Composio's Outlook tools pass them on. */
  outlook: unknown[];
  /** A thread's messages by thread id; unset, the inbox entries with that thread id. */
  threads: Record<string, unknown[]>;
  /** While set, every Gmail tool answers with this error, as Composio passes Google's on. */
  gmailError?: string;
  /** While set, every Google Calendar or Google Tasks tool answers with this error. */
  calendarError?: string;
  tasksError?: string;
  /** Every tool call that reached the service, with its arguments and the whole multi-execute item. */
  calls: Array<{ tool: string; arguments: unknown; item: Record<string, unknown> }>;
  /** Each file a tool call was to read: the upload request, then the bytes put to its link. */
  uploads: Array<{ request: unknown; key: string; bytes?: Buffer; contentType?: string }>;
  close(): Promise<void>;
}

type Frame = { id?: unknown; method?: string; params?: { name?: string; arguments?: { tools?: Array<Record<string, unknown>> } } };

class ToolFailure extends Error {}
// Google's own answer for a message that is gone, as Composio passes it on.
const NOT_FOUND = "Requested entity was not found.";
const field = (value: unknown, name: string): unknown => (value && typeof value === "object" ? (value as Record<string, unknown>)[name] : undefined);

function timeZoneOffsetMs(ms: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", second: "2-digit",
  }).formatToParts(new Date(ms));
  const read = (type: string) => Number(parts.find((part) => part.type === type)?.value);
  const asUtc = Date.UTC(read("year"), read("month") - 1, read("day"), read("hour"), read("minute"), read("second"));
  return asUtc - Math.floor(ms / 1000) * 1000;
}

function zonedDateTime(local: string, timeZone: string | undefined): string {
  if (!local || /(?:[zZ]|[+-]\d{2}:\d{2})$/.test(local)) return local;
  const normalized = local.length === 16 ? `${local}:00` : local;
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?$/.exec(normalized);
  if (!match) return normalized;
  const [year, month, day, hour, minute, second] = [
    Number(match[1]), Number(match[2]), Number(match[3]), Number(match[4]), Number(match[5]), Number(match[6] ?? 0),
  ] as [number, number, number, number, number, number];
  const zone = timeZone || "UTC";
  const naive = Date.UTC(year, month - 1, day, hour, minute, second);
  try {
    let ms = naive;
    for (let round = 0; round < 3; round++) ms = naive - timeZoneOffsetMs(ms, zone);
    const offsetMs = timeZoneOffsetMs(ms, zone);
    if (offsetMs === 0) return `${normalized}Z`;
    const totalMinutes = Math.round(offsetMs / 60_000);
    const sign = totalMinutes >= 0 ? "+" : "-";
    const abs = Math.abs(totalMinutes);
    const hh = String(Math.floor(abs / 60)).padStart(2, "0");
    const mm = String(abs % 60).padStart(2, "0");
    return `${normalized}${sign}${hh}:${mm}`;
  } catch {
    return `${normalized}Z`;
  }
}

export async function startFakeConnectedApps(): Promise<FakeConnectedApps> {
  const fake: Omit<FakeConnectedApps, "url" | "token" | "close"> = {
    connected: { gmail: true, googlecalendar: true, googletasks: true }, accounts: {}, address: "me@example.test", events: [], emails: [], calls: [], threads: {}, outlook: [], uploads: [],
    calendars: [{ id: "me@example.test", primary: true, accessRole: "owner", selected: true }],
    taskLists: [{ id: "@default", title: "My Tasks" }], tasks: [],
  };
  let eventNumber = 0;
  let taskNumber = 0;

  function eventResource(args: Record<string, unknown>, existing?: Record<string, unknown>): Record<string, unknown> {
    const allDay = typeof args.start_date === "string" || typeof args.start_time === "string" && !String(args.start_time).includes("T");
    const rawStart = String(args.start_date ?? args.start_time ?? "");
    const rawEnd = String(args.end_date ?? args.end_time ?? "");
    const startTime = String(args.start_datetime ?? args.start_time ?? "");
    const endTime = String(args.end_datetime ?? args.end_time ?? "");
    const existingTimeZone = field(field(existing, "start"), "timeZone");
    const timezone = typeof args.timezone === "string" && args.timezone
      ? args.timezone
      : typeof existingTimeZone === "string" && existingTimeZone ? existingTimeZone : undefined;
    const location = args.location === undefined ? field(existing, "location") : String(args.location ?? "");
    return {
      id: typeof args.event_id === "string" ? args.event_id : existing?.id ?? `fake-event-${++eventNumber}`,
      summary: args.summary === undefined ? field(existing, "summary") ?? "" : String(args.summary),
      status: "confirmed",
      ...(location ? { location } : {}),
      start: allDay
        ? { date: rawStart }
        : { dateTime: zonedDateTime(startTime, timezone), ...(timezone ? { timeZone: timezone } : {}) },
      end: allDay
        ? { date: rawEnd }
        : { dateTime: zonedDateTime(endTime, timezone), ...(timezone ? { timeZone: timezone } : {}) },
    };
  }

  function pageOf<T>(
    kind: "calendars" | "events" | "taskLists" | "tasks",
    items: T[],
    input: Record<string, unknown>,
  ): unknown {
    const size = fake.pageSize?.[kind];
    if (!size || size < 1) return { items };
    const rawToken = input.pageToken ?? input.page_token;
    const token = typeof rawToken === "string" && rawToken ? rawToken : "";
    const parsed = token ? Number(token) : 0;
    const from = Number.isInteger(parsed) && parsed >= 0 ? parsed : 0;
    const next = from + size < items.length ? String(from + size) : undefined;
    const body = { items: items.slice(from, from + size), ...(next ? { nextPageToken: next } : {}) };
    return fake.pageEnvelope === "response_data" ? { response_data: body } : body;
  }

  function answer(slug: string, args: unknown): unknown {
    const input = (args && typeof args === "object" ? args : {}) as Record<string, unknown>;
    if (slug.startsWith("GMAIL_") && fake.gmailError) throw new ToolFailure(fake.gmailError);
    if (slug.startsWith("GOOGLECALENDAR_") && fake.calendarError) throw new ToolFailure(fake.calendarError);
    if (slug.startsWith("GOOGLETASKS_") && fake.tasksError) throw new ToolFailure(fake.tasksError);
    if (slug === CALENDAR_LIST_TOOL) return pageOf("events", fake.events, input);
    if (slug === CALENDARS_TOOL) return pageOf("calendars", fake.calendars, input);
    if (slug === "GOOGLECALENDAR_CREATE_EVENT") {
      const event = eventResource(input);
      fake.events.push(event);
      return event;
    }
    if (slug === "GOOGLECALENDAR_PATCH_EVENT") {
      const index = fake.events.findIndex((event) => field(event, "id") === input.event_id);
      if (index < 0) throw new ToolFailure(NOT_FOUND);
      const existing = fake.events[index] as Record<string, unknown>;
      const updated = eventResource(input, existing);
      fake.events[index] = updated;
      return updated;
    }
    if (slug === "GOOGLETASKS_LIST_TASK_LISTS") return pageOf("taskLists", fake.taskLists, input);
    if (slug === "GOOGLETASKS_LIST_TASKS") {
      const listId = String(input.tasklist_id ?? "@default");
      return pageOf("tasks", fake.tasks.filter((task) => String(task.listId ?? "@default") === listId), input);
    }
    if (slug === "GOOGLETASKS_INSERT_TASK") {
      const listId = String(input.tasklist_id ?? "@default");
      const task = {
        id: `fake-task-${++taskNumber}`,
        listId,
        title: String(input.title ?? ""),
        ...(typeof input.due === "string" && input.due ? { due: input.due } : {}),
        ...(typeof input.notes === "string" && input.notes ? { notes: input.notes } : {}),
        status: "needsAction",
      };
      fake.tasks.push(task);
      return task;
    }
    if (slug === "GOOGLETASKS_PATCH_TASK") {
      const listId = String(input.tasklist_id ?? "@default");
      const index = fake.tasks.findIndex((task) => task.id === input.task_id && String(task.listId ?? "@default") === listId);
      if (index < 0) throw new ToolFailure(NOT_FOUND);
      const updated = { ...fake.tasks[index] };
      if (typeof input.title === "string") updated.title = input.title;
      if (typeof input.notes === "string") {
        if (input.notes) updated.notes = input.notes;
        else delete updated.notes;
      }
      if (input.due === null || typeof input.due === "string") {
        if (typeof input.due === "string" && input.due) updated.due = input.due;
        else delete updated.due;
      }
      if (input.status === "completed") {
        updated.status = "completed";
        updated.completed = typeof input.completed === "string" ? input.completed : new Date().toISOString();
      } else if (input.status === "needsAction") {
        updated.status = "needsAction";
        delete updated.completed;
      }
      fake.tasks[index] = updated;
      return updated;
    }
    if (slug === GMAIL_FETCH_TOOL) {
      const after = Number(/after:(\d+)/.exec(String(field(args, "query")))?.[1] ?? 0) * 1000;
      return { messages: fake.emails.filter((message) => Date.parse(String(field(message, "messageTimestamp"))) >= after) };
    }
    if (slug === OUTLOOK_LIST_TOOL) {
      const after = Date.parse(String(field(args, "received_date_time_ge")));
      return { value: fake.outlook.filter((message) => Date.parse(String(field(message, "receivedDateTime"))) >= after) };
    }
    if (slug === OUTLOOK_MESSAGE_TOOL) {
      const message = fake.outlook.find((one) => field(one, "id") === field(args, "message_id"));
      if (!message) throw new ToolFailure(NOT_FOUND);
      return message;
    }
    if (slug === GMAIL_PROFILE_TOOL) return { emailAddress: fake.address };
    if (slug === GMAIL_MESSAGE_TOOL) {
      const message = fake.emails.find((one) => field(one, "messageId") === field(args, "message_id"));
      if (!message) throw new ToolFailure(NOT_FOUND);
      return message;
    }
    if (slug === GMAIL_THREAD_TOOL) {
      const threadId = field(args, "thread_id");
      return { messages: fake.threads[String(threadId)] ?? fake.emails.filter((message) => field(message, "threadId") === threadId) };
    }
    return { id: `fake-${slug.toLowerCase()}` };
  }

  const server = createServer(async (req, res) => {
    const chunks: Buffer[] = [];
    for await (const chunk of req) chunks.push(chunk as Buffer);
    const raw = Buffer.concat(chunks).toString("utf8");
    res.setHeader("content-type", "application/json");
    // Composio's upload link, then the bytes put to it (cloudflare/composio-broker/src/files.ts).
    if (req.method === "POST" && req.url === "/v1/files/upload") {
      const key = `fake-files/${fake.uploads.length + 1}`;
      fake.uploads.push({ request: JSON.parse(raw), key });
      return res.end(JSON.stringify({ key, url: `http://127.0.0.1:${(server.address() as { port: number }).port}/upload/${fake.uploads.length}` }));
    }
    const put = req.method === "PUT" ? /^\/upload\/(\d+)$/.exec(req.url ?? "") : null;
    if (put && fake.uploads[Number(put[1]) - 1]) {
      Object.assign(fake.uploads[Number(put[1]) - 1]!, { bytes: Buffer.concat(chunks), contentType: req.headers["content-type"] });
      return res.end("{}");
    }
    if (req.method === "GET" && req.url === "/v1/connectors/connected") {
      if (fake.inventoryFailsAfter !== undefined && fake.inventoryFailsAfter-- <= 0) {
        res.statusCode = 503;
        return res.end(JSON.stringify({ error: "fake connected apps: account inventory down" }));
      }
      return res.end(JSON.stringify({ services: Object.fromEntries(Object.entries(fake.connected).map(([slug, connected]) =>
        [slug, { connected, ...(fake.accounts[slug] ? { accounts: fake.accounts[slug] } : {}) }])) }));
    }
    // A connection card's status check: the services it names.
    if (req.method === "GET" && req.url?.startsWith("/v1/connectors?")) {
      const asked = (new URL(req.url, "http://fake").searchParams.get("services") ?? "").split(",").filter(Boolean);
      return res.end(JSON.stringify({ services: Object.fromEntries(asked.map((slug) => [slug, { connected: fake.connected[slug] === true }])) }));
    }
    if (req.method === "POST" && req.url === "/v1/mcp") {
      const body = (raw ? JSON.parse(raw) : {}) as Frame;
      if (body.method === "initialize") {
        res.setHeader("mcp-session-id", "fake-session");
        return res.end(JSON.stringify({ jsonrpc: "2.0", id: body.id, result: { protocolVersion: "2025-03-26", capabilities: {}, serverInfo: { name: "fake-connected-apps", version: "1" } } }));
      }
      if (body.method === "notifications/initialized") {
        res.statusCode = 202;
        return res.end();
      }
      if (body.method === "tools/list") {
        return res.end(JSON.stringify({ jsonrpc: "2.0", id: body.id, result: { tools: [{ name: "COMPOSIO_MULTI_EXECUTE_TOOL", description: "Run app tools", inputSchema: { type: "object" } }] } }));
      }
      if (body.method === "tools/call") {
        const item = body.params?.name === "COMPOSIO_MULTI_EXECUTE_TOOL" ? body.params.arguments?.tools?.[0] ?? {} : { tool_slug: body.params?.name, arguments: body.params?.arguments };
        const slug = String(item.tool_slug ?? "");
        fake.calls.push({ tool: slug, arguments: item.arguments, item });
        let response: { successful: boolean; data: unknown; error: string | null };
        try {
          response = { successful: true, data: answer(slug, item.arguments), error: null };
        } catch (error) {
          if (!(error instanceof ToolFailure)) throw error;
          response = { successful: false, data: null, error: error.message };
        }
        const text = JSON.stringify({ successful: true, data: { results: [{ tool_slug: slug, response }] }, error: null });
        return res.end(JSON.stringify({ jsonrpc: "2.0", id: body.id, result: { content: [{ type: "text", text }] } }));
      }
      return res.end(JSON.stringify({ jsonrpc: "2.0", id: body.id, result: {} }));
    }
    res.statusCode = 404;
    res.end(JSON.stringify({ error: "fake connected apps: unknown path" }));
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = (server.address() as { port: number }).port;
  return Object.assign(fake, {
    url: `http://127.0.0.1:${port}`,
    token: "c".repeat(64),
    close: () => new Promise<void>((resolve) => server.close(() => resolve())),
  });
}
