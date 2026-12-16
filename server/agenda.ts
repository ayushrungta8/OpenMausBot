// The narrow Google Calendar and Google Tasks adapter behind the phone's Tasks agenda. It reads and writes only the
// listed events and tasks through the connected-apps relay, keeping all-day dates as YYYY-MM-DD strings and timed
// events' original timezone alongside their instant, so a device in another zone never shifts either.
import { parseMcpResponse } from "./connector-tools-list.ts";
import { READ_TIMEOUT_MS, toolData } from "./connected-reads.ts";

export const AGENDA_APPS = ["googlecalendar", "googletasks"] as const;
export type AgendaApp = (typeof AGENDA_APPS)[number];

export const AGENDA_TOOLS = {
  googlecalendar: {
    listCalendars: "GOOGLECALENDAR_LIST_CALENDARS",
    listEvents: "GOOGLECALENDAR_EVENTS_LIST",
    createEvent: "GOOGLECALENDAR_CREATE_EVENT",
    patchEvent: "GOOGLECALENDAR_PATCH_EVENT",
  },
  googletasks: {
    listTaskLists: "GOOGLETASKS_LIST_TASK_LISTS",
    listTasks: "GOOGLETASKS_LIST_TASKS",
    insertTask: "GOOGLETASKS_INSERT_TASK",
    patchTask: "GOOGLETASKS_PATCH_TASK",
  },
} as const;

export const AGENDA_READ_SLUG: Record<AgendaApp, string> = {
  googlecalendar: AGENDA_TOOLS.googlecalendar.listEvents,
  googletasks: AGENDA_TOOLS.googletasks.listTasks,
};

export const AGENDA_WRITE_SLUG: Record<AgendaApp, string> = {
  googlecalendar: AGENDA_TOOLS.googlecalendar.createEvent,
  googletasks: AGENDA_TOOLS.googletasks.insertTask,
};

export const AGENDA_WRITE_SLUGS: Record<AgendaApp, readonly string[]> = {
  googlecalendar: [AGENDA_TOOLS.googlecalendar.createEvent, AGENDA_TOOLS.googlecalendar.patchEvent],
  googletasks: [AGENDA_TOOLS.googletasks.insertTask, AGENDA_TOOLS.googletasks.patchTask],
};

const MULTI_EXECUTE = "COMPOSIO_MULTI_EXECUTE_TOOL";
const CALL_ID = "omb-agenda-call";
const SIGNED_OUT = /\b(?:unauthori[sz]ed|unauthenticated|not authenticated|authentication required|invalid[_ ]grant|invalid[_ ]token|token (?:is )?(?:expired|revoked|invalid|missing)|(?:expired|revoked) token|re-?connect|not connected|no connected account|account is not (?:active|connected)|401)\b/i;
const DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const TIME = /^([01]\d|2[0-3]):([0-5]\d)$/;
const MAX_LIST_PAGES = 10;

export type AgendaSourceState = "ready" | "not_configured" | "needs_connection" | "read_only" | "unavailable" | "error";

export interface AgendaSourceStatus {
  state: AgendaSourceState;
  canRead: boolean;
  canWrite: boolean;
  retryable: boolean;
  message?: string;
}

export interface AgendaCalendar {
  id: string;
  name: string;
  primary: boolean;
  owned: boolean;
  readable: boolean;
  writable: boolean;
}

export interface AgendaEvent {
  id: string;
  title: string;
  allDay: boolean;
  /** `YYYY-MM-DD` for an all-day event; RFC 3339 with its original offset for a timed one. */
  start: string;
  /** Exclusive `YYYY-MM-DD` end date for an all-day event, else RFC 3339 with its original offset. */
  end: string;
  /** The IANA timezone Google stored as the event's original timezone, when it named one. */
  timeZone?: string;
  startMs: number;
  endMs: number;
  location?: string;
  calendarId: string;
  calendarName?: string;
  status: "confirmed" | "tentative";
}

export interface AgendaTaskList {
  id: string;
  title: string;
}

export interface AgendaTask {
  id: string;
  listId: string;
  title: string;
  notes?: string;
  /** Google's RFC 3339 due value, as returned; the date portion is the task's date. */
  due?: string;
  /** The due date's `YYYY-MM-DD` portion, never shifted into another zone. */
  dueDate?: string;
  status: "needsAction" | "completed";
  completed?: string;
}

export interface EventInput {
  title: string;
  date: string;
  allDay: boolean;
  start?: string;
  end?: string;
  endDate?: string;
  timeZone?: string;
  location?: string;
  calendarId?: string;
}

export interface TaskInput {
  title: string;
  dueDate?: string | null;
  notes?: string;
  listId?: string;
}

export interface TaskPatch {
  title?: string;
  dueDate?: string | null;
  notes?: string;
  status?: "needsAction" | "completed";
  listId?: string;
}

const record = (value: unknown): Record<string, unknown> | undefined =>
  value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : undefined;
const flat = (value: unknown): string => (typeof value === "string" ? value.replace(/\s+/g, " ").trim() : "");
const errorText = (error: unknown): string => (error instanceof Error ? error.message : String(error));

export const isSignedOutAgendaError = (message: string): boolean => SIGNED_OUT.test(message);

function listFrom(data: unknown, keys: readonly string[]): unknown[] | null {
  if (Array.isArray(data)) return data;
  for (const body of [record(data), record(record(data)?.response_data)]) {
    for (const key of keys) if (Array.isArray(body?.[key])) return body[key] as unknown[];
  }
  return null;
}

function nextPageTokenFrom(data: unknown): string | undefined {
  for (const body of [record(data), record(record(data)?.response_data)]) {
    const token = body?.nextPageToken ?? body?.next_page_token;
    if (typeof token === "string" && token.trim()) return token.trim();
  }
  return undefined;
}

/** Whether a string is a real calendar date, so an impossible date like 2026-02-30 is refused. */
export function isDateText(value: unknown): value is string {
  if (typeof value !== "string") return false;
  const match = DATE.exec(value);
  if (!match) return false;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const check = new Date(Date.UTC(year, month - 1, day));
  return check.getUTCFullYear() === year && check.getUTCMonth() === month - 1 && check.getUTCDate() === day;
}

export function nextDate(date: string): string {
  const [year, month, day] = DATE.exec(date)!.slice(1).map(Number) as [number, number, number];
  return new Date(Date.UTC(year, month - 1, day + 1)).toISOString().slice(0, 10);
}

export function addDays(date: string, days: number): string {
  const [year, month, day] = DATE.exec(date)!.slice(1).map(Number) as [number, number, number];
  return new Date(Date.UTC(year, month - 1, day + days)).toISOString().slice(0, 10);
}

export function todayIn(timeZone: string, now = new Date()): string {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone, year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(now);
  const read = (type: string) => parts.find((part) => part.type === type)?.value ?? "";
  return `${read("year")}-${read("month")}-${read("day")}`;
}

function timeZoneOffsetMs(ms: number, timeZone: string): number {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone, hourCycle: "h23", year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", second: "2-digit",
  }).formatToParts(new Date(ms));
  const read = (type: string) => Number(parts.find((part) => part.type === type)?.value);
  const asUtc = Date.UTC(read("year"), read("month") - 1, read("day"), read("hour"), read("minute"), read("second"));
  return asUtc - Math.floor(ms / 1000) * 1000;
}

/** The instant a local date's midnight falls at in `timeZone`. */
export function startOfDayMs(date: string, timeZone: string): number {
  const [year, month, day] = DATE.exec(date)!.slice(1).map(Number) as [number, number, number];
  let ms = Date.UTC(year, month - 1, day);
  for (let round = 0; round < 3; round++) {
    ms = Date.UTC(year, month - 1, day) - timeZoneOffsetMs(ms, timeZone);
  }
  return ms;
}

/** Whether an IANA timezone name is valid in this runtime. */
export function isTimeZone(value: unknown): value is string {
  if (typeof value !== "string" || !value || value.length > 100) return false;
  try {
    new Intl.DateTimeFormat("en-US", { timeZone: value });
    return true;
  } catch {
    return false;
  }
}

function eventFromResource(raw: unknown, calendar: { id: string; name?: string }): AgendaEvent | null {
  const item = record(raw);
  if (!item || typeof item.id !== "string" || !item.id) return null;
  const start = record(item.start);
  const end = record(item.end);
  const allDay = typeof start?.date === "string" && typeof start?.dateTime !== "string";
  const location = typeof item.location === "string" && item.location.trim() ? item.location.trim() : undefined;
  const status = item.status === "tentative" ? "tentative" : "confirmed";
  if (allDay) {
    const startDate = start!.date as string;
    if (!isDateText(startDate)) return null;
    const endRaw = typeof end?.date === "string" ? end.date : startDate;
    const endDate = isDateText(endRaw) && endRaw > startDate ? endRaw : nextDate(startDate);
    const startMs = Date.parse(`${startDate}T00:00:00Z`);
    const endMs = Date.parse(`${endDate}T00:00:00Z`);
    return {
      id: item.id,
      title: flat(item.summary) || "Untitled event",
      allDay: true,
      start: startDate,
      end: endDate,
      startMs,
      endMs,
      ...(location ? { location } : {}),
      calendarId: calendar.id,
      ...(calendar.name ? { calendarName: calendar.name } : {}),
      status,
    };
  }
  const startRaw = typeof start?.dateTime === "string" ? start.dateTime : "";
  const endRaw = typeof end?.dateTime === "string" ? end.dateTime : startRaw;
  const startMs = Date.parse(startRaw);
  const endMs = Date.parse(endRaw);
  if (!Number.isFinite(startMs)) return null;
  const timeZone = [start?.timeZone, end?.timeZone].find((value): value is string => typeof value === "string" && Boolean(value.trim()));
  return {
    id: item.id,
    title: flat(item.summary) || "Untitled event",
    allDay: false,
    start: startRaw,
    end: Number.isFinite(endMs) ? endRaw : startRaw,
    ...(timeZone ? { timeZone: timeZone.trim() } : {}),
    startMs,
    endMs: Number.isFinite(endMs) ? endMs : startMs,
    ...(location ? { location } : {}),
    calendarId: calendar.id,
    ...(calendar.name ? { calendarName: calendar.name } : {}),
    status,
  };
}

export function agendaCalendarsFromData(data: unknown): AgendaCalendar[] {
  const list = listFrom(data, ["items", "calendars"]);
  if (!list) throw new Error("the calendar answer had no calendar list");
  const calendars = list.flatMap((raw): AgendaCalendar[] => {
    const item = record(raw);
    if (!item || typeof item.id !== "string" || !item.id) return [];
    const primary = item.primary === true;
    const role = typeof item.accessRole === "string" ? item.accessRole : "";
    return [{
      id: item.id,
      name: flat(item.summary) || item.id,
      primary,
      owned: primary || role === "owner",
      readable: primary || (item.selected === true && item.hidden !== true && role !== "freeBusyReader"),
      writable: primary || role === "owner" || role === "writer",
    }];
  });
  if (list.length > 0 && calendars.length === 0) throw new Error("none of the calendars could be read");
  return calendars;
}

export function agendaEventsFromData(data: unknown, calendar: { id: string; name?: string }): AgendaEvent[] {
  const list = listFrom(data, ["items", "events"]);
  if (!list) throw new Error("the calendar answer had no event list");
  let dropped = 0;
  const events = list.flatMap((raw) => {
    const item = record(raw);
    if (item?.status === "cancelled") {
      dropped += 1;
      return [];
    }
    const event = eventFromResource(raw, calendar);
    if (!event) dropped += 1;
    return event ? [event] : [];
  });
  if (list.length > dropped && events.length === 0) throw new Error("none of the calendar events could be read");
  return events.sort((a, b) => a.startMs - b.startMs || a.title.localeCompare(b.title));
}

export function taskListsFromData(data: unknown): AgendaTaskList[] {
  const list = listFrom(data, ["items", "taskLists", "task_lists"]);
  if (!list) throw new Error("the Google Tasks answer had no task list");
  const lists = list.flatMap((raw): AgendaTaskList[] => {
    const item = record(raw);
    if (!item || typeof item.id !== "string" || !item.id) return [];
    return [{ id: item.id, title: flat(item.title) || "Tasks" }];
  });
  if (list.length > 0 && lists.length === 0) throw new Error("none of the task lists could be read");
  return lists;
}

function taskFromResource(raw: unknown, listId: string): AgendaTask | null {
  const item = record(raw);
  if (!item || typeof item.id !== "string" || !item.id) return null;
  const dueRaw = typeof item.due === "string" && item.due.trim() ? item.due.trim() : undefined;
  const dateMatch = dueRaw ? DATE.exec(dueRaw.slice(0, 10)) : null;
  const dueDate = dateMatch?.[0];
  const notes = typeof item.notes === "string" && item.notes.trim() ? item.notes : undefined;
  const status = item.status === "completed" ? "completed" : "needsAction";
  return {
    id: item.id,
    listId,
    title: flat(item.title) || "Untitled task",
    ...(notes ? { notes } : {}),
    ...(dueRaw ? { due: dueRaw } : {}),
    ...(dueDate ? { dueDate } : {}),
    status,
    ...(typeof item.completed === "string" && item.completed ? { completed: item.completed } : {}),
  };
}

export function agendaTasksFromData(data: unknown, listId: string): AgendaTask[] {
  const list = listFrom(data, ["items", "tasks"]);
  if (!list) throw new Error("the Google Tasks answer had no task list");
  const tasks = list.flatMap((raw) => {
    const task = taskFromResource(raw, listId);
    if (!task || record(raw)?.deleted === true || record(raw)?.hidden === true) return [];
    return [task];
  });
  if (list.length > 0 && tasks.length === 0) throw new Error("none of the tasks could be read");
  return tasks;
}

function resourceFrom(data: unknown, keys: readonly string[]): unknown {
  const top = record(data);
  for (const container of [top, record(top?.response_data)]) {
    if (!container) continue;
    for (const key of keys) {
      const inner = record(container[key]);
      if (inner) return inner;
    }
  }
  return top?.response_data ?? data;
}

export function eventFromData(data: unknown, calendar: { id: string; name?: string }): AgendaEvent {
  const event = eventFromResource(resourceFrom(data, ["event", "response_data"]), calendar);
  if (!event) throw new Error("the calendar event could not be read");
  return event;
}

export function taskFromData(data: unknown, listId: string): AgendaTask {
  const task = taskFromResource(resourceFrom(data, ["task", "response_data"]), listId);
  if (!task) throw new Error("the task could not be read");
  return task;
}

export function cleanText(value: unknown): string {
  if (typeof value !== "string") return "";
  let cleaned = "";
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index);
    if (code > 0x1f && code !== 0x7f) cleaned += value[index];
  }
  return cleaned.trim();
}

export function validateEventInput(body: unknown, defaultTimeZone: string): { ok: true; input: EventInput } | { ok: false; error: string } {
  const item = record(body);
  if (!item) return { ok: false, error: "Expected an event." };
  const title = cleanText(item.title);
  if (!title) return { ok: false, error: "Add a title for this event." };
  if (title.length > 500) return { ok: false, error: "Keep the title under 500 characters." };
  if (!isDateText(item.date)) return { ok: false, error: "Choose a valid date." };
  const allDay = item.allDay === true;
  const location = cleanText(item.location);
  if (location.length > 1000) return { ok: false, error: "Keep the location under 1000 characters." };
  const calendarId = cleanText(item.calendarId) || "primary";
  if (calendarId.length > 500) return { ok: false, error: "That calendar is not valid." };
  if (allDay) {
    if (item.endDate !== undefined && item.endDate !== null && item.endDate !== "" && !isDateText(item.endDate)) {
      return { ok: false, error: "Choose a valid end date." };
    }
    const endDate = isDateText(item.endDate) ? item.endDate : nextDate(item.date);
    if (endDate <= item.date) return { ok: false, error: "The end date must be after the start date." };
    if (endDate > addDays(item.date, 366)) return { ok: false, error: "Keep the event under a year." };
    const timeZone = item.timeZone === undefined || item.timeZone === "" ? defaultTimeZone : item.timeZone;
    if (!isTimeZone(timeZone)) return { ok: false, error: "Choose a valid timezone." };
    return { ok: true, input: { title, date: item.date, allDay: true, endDate, timeZone, ...(location ? { location } : {}), calendarId } };
  }
  const start = typeof item.start === "string" ? item.start.trim() : "";
  const end = typeof item.end === "string" ? item.end.trim() : "";
  if (!TIME.test(start) || !TIME.test(end)) return { ok: false, error: "Choose a start and end time." };
  if (item.endDate !== undefined && item.endDate !== null && item.endDate !== "" && !isDateText(item.endDate)) {
    return { ok: false, error: "Choose a valid end date." };
  }
  const endDate = isDateText(item.endDate) ? item.endDate : item.date;
  if (`${endDate}T${end}` <= `${item.date}T${start}`) {
    return { ok: false, error: "The end time must be after the start time." };
  }
  if (endDate > addDays(item.date, 366)) return { ok: false, error: "Keep the event under a year." };
  const timeZone = item.timeZone === undefined || item.timeZone === "" ? defaultTimeZone : item.timeZone;
  if (!isTimeZone(timeZone)) return { ok: false, error: "Choose a valid timezone." };
  return { ok: true, input: { title, date: item.date, allDay: false, start, end, endDate, timeZone, ...(location ? { location } : {}), calendarId } };
}

export function validateTaskInput(body: unknown, partial: false): { ok: true; input: TaskInput } | { ok: false; error: string };
export function validateTaskInput(body: unknown, partial: true): { ok: true; input: TaskPatch } | { ok: false; error: string };
export function validateTaskInput(body: unknown, partial: boolean): { ok: true; input: TaskInput | TaskPatch } | { ok: false; error: string } {
  const item = record(body);
  if (!item) return { ok: false, error: "Expected a task." };
  const listId = cleanText(item.listId) || "@default";
  if (listId.length > 1024) return { ok: false, error: "That task list is not valid." };
  const title = cleanText(item.title);
  const notes = cleanText(item.notes);
  if (notes.length > 8192) return { ok: false, error: "Keep notes under 8192 characters." };
  const hasDue = item.dueDate !== undefined;
  const dueBlank = item.dueDate === null || (typeof item.dueDate === "string" && item.dueDate.trim() === "");
  if (!partial) {
    if (!title) return { ok: false, error: "Add a title for this task." };
    if (title.length > 1024) return { ok: false, error: "Keep the title under 1024 characters." };
    if (item.dueDate !== undefined && !dueBlank && !isDateText(item.dueDate)) {
      return { ok: false, error: "Choose a valid due date." };
    }
    const dueDate = isDateText(item.dueDate) ? item.dueDate : undefined;
    return { ok: true, input: { title, ...(dueDate ? { dueDate } : {}), listId, ...(notes ? { notes } : {}) } };
  }
  if (title.length > 1024) return { ok: false, error: "Keep the title under 1024 characters." };
  if (item.status !== undefined && item.status !== "needsAction" && item.status !== "completed") {
    return { ok: false, error: "Unknown task status." };
  }
  if (hasDue && !dueBlank && !isDateText(item.dueDate)) {
    return { ok: false, error: "Choose a valid due date." };
  }
  if (item.title !== undefined && !title) return { ok: false, error: "Add a title for this task." };
  if (item.title === undefined && item.dueDate === undefined && item.notes === undefined && item.status === undefined) {
    return { ok: false, error: "Nothing to update." };
  }
  const input: TaskPatch = { listId };
  if (item.title !== undefined) input.title = title;
  if (hasDue) input.dueDate = dueBlank ? null : item.dueDate as string;
  if (item.notes !== undefined) input.notes = notes;
  if (item.status === "completed" || item.status === "needsAction") input.status = item.status;
  return { ok: true, input };
}

/** The arguments Composio's create-event tool takes for this validated input. */
export function createEventArgs(input: EventInput, defaultTimeZone: string): Record<string, unknown> {
  const calendarId = input.calendarId || "primary";
  const common = {
    calendar_id: calendarId,
    summary: input.title,
    create_meeting_room: false,
    send_updates: "none",
    ...(input.location ? { location: input.location } : {}),
  };
  if (input.allDay) {
    return { ...common, start_date: input.date, end_date: input.endDate ?? nextDate(input.date) };
  }
  const endDate = input.endDate || input.date;
  return {
    ...common,
    start_datetime: `${input.date}T${input.start}:00`,
    end_datetime: `${endDate}T${input.end}:00`,
    timezone: input.timeZone || defaultTimeZone,
  };
}

/** The arguments Composio's patch-event tool takes; `calendar_id` and `event_id` are required, and an all-day event's
 * dates are sent as date strings while a timed event's times stay offset-less with its timezone. */
export function patchEventArgs(eventId: string, input: EventInput, defaultTimeZone: string): Record<string, unknown> {
  const calendarId = input.calendarId || "primary";
  const common = {
    calendar_id: calendarId,
    event_id: eventId,
    summary: input.title,
    location: input.location ?? "",
    send_updates: "none",
  };
  if (input.allDay) {
    return { ...common, start_time: input.date, end_time: input.endDate ?? nextDate(input.date) };
  }
  const endDate = input.endDate || input.date;
  return {
    ...common,
    start_time: `${input.date}T${input.start}:00`,
    end_time: `${endDate}T${input.end}:00`,
    timezone: input.timeZone || defaultTimeZone,
  };
}

export function insertTaskArgs(input: TaskInput): Record<string, unknown> {
  return {
    tasklist_id: input.listId || "@default",
    title: input.title,
    ...(input.dueDate ? { due: `${input.dueDate}T00:00:00.000Z` } : {}),
    ...(input.notes ? { notes: input.notes } : {}),
  };
}

export function patchTaskArgs(taskId: string, input: TaskPatch, now = new Date()): Record<string, unknown> {
  const args: Record<string, unknown> = {
    tasklist_id: input.listId || "@default",
    task_id: taskId,
  };
  if (input.title !== undefined) args.title = input.title;
  // Google Tasks clears a due date when PATCH sends due: null.
  if (input.dueDate !== undefined) args.due = input.dueDate ? `${input.dueDate}T00:00:00.000Z` : null;
  if (input.notes !== undefined) args.notes = input.notes;
  if (input.status !== undefined) {
    args.status = input.status;
    if (input.status === "completed") args.completed = now.toISOString();
  }
  return args;
}

export interface AgendaRelayDeps {
  /** Each app opens and uses its own MCP transport session, so one app's connection/identity never carries the other. */
  relay(app: AgendaApp, payload: unknown, transportSessionId: string | undefined, signal: AbortSignal): Promise<{ status: number; bytes: Uint8Array; transportSessionId?: string }>;
  /** The connected account to name for each app, when it has several or the bot is limited to some. */
  accounts?: Partial<Record<AgendaApp, string>>;
  readTimeoutMs?: number;
}

export interface AgendaCalls {
  calendars(): Promise<AgendaCalendar[]>;
  events(calendar: AgendaCalendar, fromMs: number, toMs: number): Promise<AgendaEvent[]>;
  taskLists(): Promise<AgendaTaskList[]>;
  tasks(listId: string): Promise<AgendaTask[]>;
  createEvent(input: EventInput, defaultTimeZone: string): Promise<AgendaEvent>;
  patchEvent(eventId: string, input: EventInput, defaultTimeZone: string): Promise<AgendaEvent>;
  createTask(input: TaskInput): Promise<AgendaTask>;
  patchTask(taskId: string, input: TaskPatch): Promise<AgendaTask>;
  /** Apps whose list reads stopped at the page cap while more pages remained. */
  truncatedSources(): AgendaApp[];
}

const appOf = (slug: string): AgendaApp => (slug.startsWith("GOOGLETASKS_") ? "googletasks" : "googlecalendar");

export function createAgendaCalls(deps: AgendaRelayDeps): AgendaCalls {
  const readTimeoutMs = deps.readTimeoutMs ?? READ_TIMEOUT_MS;
  const truncated = new Set<AgendaApp>();
  const opened = new Map<AgendaApp, Promise<string | undefined>>();

  async function open(app: AgendaApp, signal: AbortSignal): Promise<string | undefined> {
    const init = await deps.relay(app, {
      jsonrpc: "2.0", id: "omb-agenda-init", method: "initialize",
      params: { protocolVersion: "2025-03-26", capabilities: {}, clientInfo: { name: "openmausbot-agenda", version: "1" } },
    }, undefined, signal);
    if (init.status !== 200) throw new Error(`connected apps answered HTTP ${init.status}`);
    await deps.relay(app, { jsonrpc: "2.0", method: "notifications/initialized" }, init.transportSessionId, signal).catch(() => undefined);
    return init.transportSessionId;
  }

  function sessionFor(app: AgendaApp, signal: AbortSignal): Promise<string | undefined> {
    const existing = opened.get(app);
    if (existing) return existing;
    const pending = open(app, signal);
    opened.set(app, pending);
    void pending.catch(() => {
      if (opened.get(app) === pending) opened.delete(app);
    });
    return pending;
  }

  async function call(slug: string, args: Record<string, unknown>): Promise<unknown> {
    const signal = AbortSignal.timeout(readTimeoutMs);
    const app = appOf(slug);
    const account = deps.accounts?.[app];
    try {
      signal.throwIfAborted();
      const transport = await sessionFor(app, signal);
      const answer = await deps.relay(app, {
        jsonrpc: "2.0", id: CALL_ID, method: "tools/call",
        params: { name: MULTI_EXECUTE, arguments: { tools: [{ tool_slug: slug, arguments: args, ...(account ? { account } : {}) }] } },
      }, transport, signal);
      if (answer.status !== 200) throw new Error(`${slug} answered HTTP ${answer.status}`);
      return toolData(slug, parseMcpResponse(new TextDecoder().decode(answer.bytes), CALL_ID));
    } catch (error) {
      if (error instanceof AgendaError) throw error;
      const message = errorText(error);
      if (isSignedOutAgendaError(message)) throw new AgendaError(app, message, true);
      throw new AgendaError(app, signal.aborted ? `${slug} did not answer in time` : message, false);
    }
  }

  async function listPaged<R>(
    app: AgendaApp,
    slug: string,
    baseArgs: Record<string, unknown>,
    read: (data: unknown) => R[],
    pageParam: "pageToken" | "page_token" = "pageToken",
  ): Promise<R[]> {
    const items: R[] = [];
    let pageToken: string | undefined;
    for (let page = 0; page < MAX_LIST_PAGES; page++) {
      const data = await call(slug, pageToken ? { ...baseArgs, [pageParam]: pageToken } : baseArgs);
      items.push(...read(data));
      pageToken = nextPageTokenFrom(data);
      if (!pageToken) return items;
    }
    truncated.add(app);
    return items;
  }

  return {
    async calendars() {
      return listPaged(
        "googlecalendar",
        AGENDA_TOOLS.googlecalendar.listCalendars,
        {},
        agendaCalendarsFromData,
        "page_token",
      );
    },
    async events(calendar, fromMs, toMs) {
      if (!Number.isFinite(fromMs) || !Number.isFinite(toMs)) throw new AgendaError("googlecalendar", "The time window was not a finite time.");
      return listPaged("googlecalendar", AGENDA_TOOLS.googlecalendar.listEvents, {
        calendarId: calendar.id,
        timeMin: new Date(fromMs).toISOString(),
        timeMax: new Date(toMs).toISOString(),
        singleEvents: true,
        orderBy: "startTime",
        maxResults: 100,
        showDeleted: false,
      }, (data) => agendaEventsFromData(data, { id: calendar.id, name: calendar.name }));
    },
    async taskLists() {
      return listPaged("googletasks", AGENDA_TOOLS.googletasks.listTaskLists, {}, taskListsFromData);
    },
    async tasks(listId) {
      return listPaged("googletasks", AGENDA_TOOLS.googletasks.listTasks, {
        tasklist_id: listId,
        maxResults: 100,
        showCompleted: true,
        showHidden: false,
      }, (data) => agendaTasksFromData(data, listId));
    },
    async createEvent(input, defaultTimeZone) {
      const data = await call(AGENDA_TOOLS.googlecalendar.createEvent, createEventArgs(input, defaultTimeZone));
      return eventFromData(data, { id: input.calendarId || "primary" });
    },
    async patchEvent(eventId, input, defaultTimeZone) {
      const data = await call(AGENDA_TOOLS.googlecalendar.patchEvent, patchEventArgs(eventId, input, defaultTimeZone));
      return eventFromData(data, { id: input.calendarId || "primary" });
    },
    async createTask(input) {
      const listId = input.listId || "@default";
      const data = await call(AGENDA_TOOLS.googletasks.insertTask, insertTaskArgs(input));
      return taskFromData(data, listId);
    },
    async patchTask(taskId, input) {
      const listId = input.listId || "@default";
      const data = await call(AGENDA_TOOLS.googletasks.patchTask, patchTaskArgs(taskId, input));
      return taskFromData(data, listId);
    },
    truncatedSources: () => [...truncated],
  };
}

export class AgendaError extends Error {
  readonly app: AgendaApp;
  readonly signedOut: boolean;
  constructor(app: AgendaApp, message: string, signedOut = false) {
    super(message);
    this.app = app;
    this.signedOut = signedOut;
    this.name = "AgendaError";
  }
}
