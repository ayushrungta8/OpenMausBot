import { afterEach, describe, expect, it } from "vitest";

import { decodeAgendaId, encodeAgendaId } from "./agenda-ids.ts";
import {
  agendaCalendarsFromData, agendaEventsFromData, agendaTasksFromData, createEventArgs, createAgendaCalls, insertTaskArgs, isDateText,
  isTimeZone, patchEventArgs, patchTaskArgs, startOfDayMs, taskListsFromData, todayIn, validateEventInput, validateTaskInput,
  type AgendaApp,
} from "./agenda.ts";
import type { AppConfig } from "./config.ts";
import { personKey } from "./person-key.ts";
import type { RequestAuth } from "./request-auth.ts";
import { createAgendaRoutes, type AgendaRouteDeps, type AgendaTeamConnections } from "./routes/agenda.ts";
import { startFakeConnectedApps, type FakeConnectedApps } from "./testing/fake-connected-apps.ts";
import type { RouteContext } from "./routes/table.ts";
import type { BrokerAccess, PersonAppsAccess } from "./team-connections.ts";

const fakes: FakeConnectedApps[] = [];
afterEach(async () => {
  await Promise.all(fakes.splice(0).map((fake) => fake.close()));
});

describe("the agenda parser and inputs", () => {
  it("keeps all-day dates as dates and timed events' original timezone", () => {
    const events = agendaEventsFromData({
      items: [
        {
          id: "timed", summary: "Standup", location: "Room 2", status: "confirmed",
          start: { dateTime: "2026-12-16T09:00:00+07:00", timeZone: "Asia/Bangkok" },
          end: { dateTime: "2026-12-16T09:30:00+07:00", timeZone: "Asia/Bangkok" },
        },
        {
          id: "allday", summary: "Holiday", status: "tentative",
          start: { date: "2026-12-17" }, end: { date: "2026-12-18" },
        },
        { id: "gone", status: "cancelled", start: { date: "2026-12-17" } },
      ],
    }, { id: "primary", name: "Primary" });
    expect(events).toHaveLength(2);
    expect(events[0]).toMatchObject({
      id: "timed", title: "Standup", allDay: false, start: "2026-12-16T09:00:00+07:00",
      timeZone: "Asia/Bangkok", location: "Room 2", startMs: Date.parse("2026-12-16T02:00:00Z"), calendarName: "Primary",
    });
    expect(events[1]).toMatchObject({ id: "allday", allDay: true, start: "2026-12-17", end: "2026-12-18", status: "tentative" });
    expect(events[1]!.timeZone).toBeUndefined();
  });

  it("reads calendars with writable access, tasks with their list and due date, and refuses another shape", () => {
    expect(agendaCalendarsFromData({ items: [
      { id: "me@example.test", primary: true, summary: "Me" },
      { id: "team@group.calendar.google.com", summary: "Team", accessRole: "writer", selected: true },
      { id: "busy@group.calendar.google.com", summary: "Busy", accessRole: "freeBusyReader", selected: true },
    ] })).toEqual([
      { id: "me@example.test", name: "Me", primary: true, owned: true, readable: true, writable: true },
      { id: "team@group.calendar.google.com", name: "Team", primary: false, owned: false, readable: true, writable: true },
      { id: "busy@group.calendar.google.com", name: "Busy", primary: false, owned: false, readable: false, writable: false },
    ]);
    expect(taskListsFromData({ items: [{ id: "@default", title: "My Tasks" }] })).toEqual([{ id: "@default", title: "My Tasks" }]);
    const tasks = agendaTasksFromData({ items: [
      { id: "t1", title: "Pay rent", status: "needsAction", due: "2026-12-18T00:00:00.000Z", notes: "by noon" },
      { id: "t2", title: "Done", status: "completed", completed: "2026-12-15T10:00:00.000Z" },
      { id: "t3", title: "Hidden", hidden: true },
    ] }, "@default");
    expect(tasks).toHaveLength(2);
    expect(tasks[0]).toMatchObject({ id: "t1", listId: "@default", dueDate: "2026-12-18", status: "needsAction", notes: "by noon" });
    expect(tasks[1]).toMatchObject({ id: "t2", status: "completed" });
    expect(() => agendaEventsFromData({ messages: [] }, { id: "primary" })).toThrow("no event list");
    expect(() => agendaTasksFromData({ messages: [] }, "@default")).toThrow("no task list");
  });

  it("validates event and task inputs, including end after start and all-day dates", () => {
    expect(isDateText("2026-02-29")).toBe(false);
    expect(isDateText("2028-02-29")).toBe(true);
    expect(isTimeZone("Asia/Bangkok")).toBe(true);
    expect(isTimeZone("Bangkok")).toBe(false);
    expect(validateEventInput({ title: "Call", date: "2026-12-16", start: "10:00", end: "09:00", timeZone: "UTC" }, "UTC")).toEqual({
      ok: false, error: "The end time must be after the start time.",
    });
    expect(validateEventInput({ title: "", date: "2026-12-16", allDay: true }, "UTC")).toEqual({
      ok: false, error: "Add a title for this event.",
    });
    const allDay = validateEventInput({ title: "Off", date: "2026-12-16", allDay: true }, "Asia/Bangkok");
    expect(allDay).toEqual({
      ok: true, input: { title: "Off", date: "2026-12-16", allDay: true, endDate: "2026-12-17", timeZone: "Asia/Bangkok", calendarId: "primary" },
    });
    const timed = validateEventInput({ title: "Call", date: "2026-12-16", start: "09:00", end: "09:45", timeZone: "Asia/Bangkok", location: "Desk" }, "UTC");
    expect(timed.ok).toBe(true);
    if (timed.ok) {
      expect(createEventArgs(timed.input, "UTC")).toMatchObject({
        calendar_id: "primary", summary: "Call", start_datetime: "2026-12-16T09:00:00", end_datetime: "2026-12-16T09:45:00",
        timezone: "Asia/Bangkok", location: "Desk", create_meeting_room: false, send_updates: "none",
      });
      expect(patchEventArgs("evt-1", timed.input, "UTC")).toMatchObject({
        calendar_id: "primary", event_id: "evt-1", start_time: "2026-12-16T09:00:00", end_time: "2026-12-16T09:45:00",
        timezone: "Asia/Bangkok", location: "Desk",
      });
    }
    expect(validateEventInput({ title: "Off", date: "2026-12-16", allDay: true }, "UTC")).toMatchObject({
      ok: true, input: { endDate: "2026-12-17" },
    });
    expect(validateEventInput({ title: "Off", date: "2026-12-16", allDay: true, endDate: "2026-12-16" }, "UTC")).toEqual({
      ok: false, error: "The end date must be after the start date.",
    });
    const multiDay = validateEventInput({ title: "Trip", date: "2026-12-16", allDay: true, endDate: "2026-12-18" }, "UTC");
    expect(multiDay).toMatchObject({ ok: true, input: { endDate: "2026-12-18" } });
    if (multiDay.ok) {
      expect(createEventArgs(multiDay.input, "UTC")).toMatchObject({ start_date: "2026-12-16", end_date: "2026-12-18" });
      expect(patchEventArgs("evt-trip", multiDay.input, "UTC")).toMatchObject({ start_time: "2026-12-16", end_time: "2026-12-18" });
    }
    const overnight = validateEventInput({
      title: "Night shift", date: "2026-12-16", start: "22:00", end: "02:00", endDate: "2026-12-17", timeZone: "Asia/Bangkok",
    }, "UTC");
    expect(overnight).toMatchObject({ ok: true, input: { endDate: "2026-12-17" } });
    if (overnight.ok) {
      expect(createEventArgs(overnight.input, "UTC")).toMatchObject({
        start_datetime: "2026-12-16T22:00:00", end_datetime: "2026-12-17T02:00:00", timezone: "Asia/Bangkok",
      });
      expect(patchEventArgs("evt-night", overnight.input, "UTC")).toMatchObject({
        start_time: "2026-12-16T22:00:00", end_time: "2026-12-17T02:00:00", timezone: "Asia/Bangkok",
      });
    }
    expect(validateEventInput({
      title: "Overnight", date: "2026-12-16", start: "22:00", end: "02:00", endDate: "2026-12-16",
    }, "UTC")).toEqual({ ok: false, error: "The end time must be after the start time." });
    expect(validateEventInput({
      title: "Overnight", date: "2026-12-16", start: "22:00", end: "02:00", endDate: "not-a-date",
    }, "UTC")).toEqual({ ok: false, error: "Choose a valid end date." });
    expect(validateEventInput({
      title: "Long", date: "2026-12-16", start: "09:00", end: "10:00", endDate: "2028-01-01",
    }, "UTC")).toEqual({ ok: false, error: "Keep the event under a year." });
    expect(validateTaskInput({ title: "", dueDate: "2026-12-18" }, false)).toEqual({ ok: false, error: "Add a title for this task." });
    expect(validateTaskInput({ title: "Pay", dueDate: "not-a-date" }, false)).toEqual({ ok: false, error: "Choose a valid due date." });
    const created = validateTaskInput({ title: "Pay rent", dueDate: "2026-12-18", listId: "@default" }, false);
    expect(created.ok).toBe(true);
    if (created.ok) expect(insertTaskArgs(created.input as never)).toEqual({ tasklist_id: "@default", title: "Pay rent", due: "2026-12-18T00:00:00.000Z" });
    const undated = validateTaskInput({ title: "Inbox sweep", listId: "@default" }, false);
    expect(undated).toMatchObject({ ok: true, input: { title: "Inbox sweep", listId: "@default" } });
    if (undated.ok) {
      expect(undated.input).not.toHaveProperty("dueDate");
      expect(insertTaskArgs(undated.input as never)).toEqual({ tasklist_id: "@default", title: "Inbox sweep" });
    }
    for (const blank of ["", "   ", null]) {
      const blankDue = validateTaskInput({ title: "Inbox sweep", dueDate: blank }, false);
      expect(blankDue.ok).toBe(true);
      if (blankDue.ok) {
        expect(blankDue.input).not.toHaveProperty("dueDate");
        expect(insertTaskArgs(blankDue.input as never)).not.toHaveProperty("due");
      }
    }
    const done = validateTaskInput({ listId: "@default", status: "completed" }, true);
    expect(done.ok).toBe(true);
    if (done.ok) expect(patchTaskArgs("t1", done.input as never)).toMatchObject({ tasklist_id: "@default", task_id: "t1", status: "completed" });
    const clear = validateTaskInput({ listId: "@default", dueDate: null }, true);
    expect(clear.ok).toBe(true);
    if (clear.ok) expect(patchTaskArgs("t1", clear.input as never)).toEqual({ tasklist_id: "@default", task_id: "t1", due: null });
    const spacedClear = validateTaskInput({ listId: "@default", dueDate: "   " }, true);
    expect(spacedClear.ok).toBe(true);
    if (spacedClear.ok) expect(patchTaskArgs("t1", spacedClear.input as never)).toEqual({ tasklist_id: "@default", task_id: "t1", due: null });
    expect(patchTaskArgs("t1", { listId: "@default", dueDate: null })).toEqual({ tasklist_id: "@default", task_id: "t1", due: null });
    expect(validateTaskInput({ listId: "@default" }, true)).toEqual({ ok: false, error: "Nothing to update." });
  });

  it("computes a day's start in a timezone without shifting the date", () => {
    expect(new Date(startOfDayMs("2026-12-16", "Asia/Bangkok")).toISOString()).toBe("2026-12-15T17:00:00.000Z");
    expect(new Date(startOfDayMs("2026-12-16", "America/Los_Angeles")).toISOString()).toBe("2026-12-16T08:00:00.000Z");
    expect(todayIn("UTC", new Date("2026-12-16T23:30:00Z"))).toBe("2026-12-16");
    expect(todayIn("Asia/Bangkok", new Date("2026-12-16T23:30:00Z"))).toBe("2026-12-17");
  });
});

function relayTo(fake: FakeConnectedApps) {
  return async (_app: AgendaApp, payload: unknown, session: string | undefined, signal: AbortSignal) => {
    const response = await fetch(`${fake.url}/v1/mcp`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        authorization: `Bearer ${fake.token}`,
        ...(session ? { "mcp-session-id": session } : {}),
      },
      body: JSON.stringify(payload),
      signal,
    });
    return {
      status: response.status,
      bytes: new Uint8Array(await response.arrayBuffer()),
      transportSessionId: response.headers.get("mcp-session-id") ?? undefined,
    };
  };
}

async function servicesFrom(fake: FakeConnectedApps) {
  const response = await fetch(`${fake.url}/v1/connectors/connected`, { headers: { authorization: `Bearer ${fake.token}` } });
  const body = await response.json() as { services: Record<string, { connected: boolean; pending?: boolean; accounts?: Array<{ id: string; status: string }> }> };
  return body.services;
}

interface TestBot {
  id: string;
  name: string;
  composio?: boolean;
  connectorScopes?: unknown;
  connectorTools?: unknown;
  toolScope?: unknown;
}

function makeRoute(fake: FakeConnectedApps, options: {
  bot?: TestBot;
  configured?: boolean;
  visible?: boolean;
  level?: string;
  services?: Awaited<ReturnType<typeof servicesFrom>>;
  servicesError?: string;
  calendarError?: string;
  appRefusal?: string;
  timeZone?: string;
  auth?: RequestAuth;
  teamConnections?: AgendaTeamConnections;
  personalOwner?: AgendaRouteDeps["personalOwner"];
  composio?: AgendaRouteDeps["composio"];
  cfg?: unknown;
} = {}) {
  const bot = options.bot ?? { id: "bot-1", name: "Milo" };
  fake.calendarError = options.calendarError;
  const deps: AgendaRouteDeps = {
    store: { bot: (id: string) => (id === bot.id ? bot as never : null) },
    visibleFor: () => ({ bot: () => options.visible !== false }),
    levelOf: () => options.level ?? "edit",
    composio: options.composio ?? {
      configured: () => options.configured !== false,
      connectedServices: async () => {
        if (options.servicesError) throw new Error(options.servicesError);
        return options.services ?? await servicesFrom(fake);
      },
      relayMcp: (_cfg, payload, session, _beforeSend, signal) =>
        relayTo(fake)("googlecalendar", payload, session, signal ?? AbortSignal.timeout(5000)),
    },
    cfg: () => (options.cfg ?? {}) as never,
    timeZone: () => options.timeZone ?? "Asia/Bangkok",
    appRefusal: () => options.appRefusal ?? null,
    ...(options.teamConnections ? { teamConnections: options.teamConnections } : {}),
    ...(options.personalOwner ? { personalOwner: options.personalOwner } : {}),
  };
  const handler = createAgendaRoutes(deps);
  return async (method: string, path: string, body?: unknown, level = options.level ?? "edit") => {
    let status = 0;
    let captured: unknown;
    const url = new URL(`http://test${path}`);
    const ctx = {
      req: {} as never,
      res: {} as never,
      url,
      path: url.pathname,
      method,
      auth: (options.auth ?? {}) as never,
      json: (_res: never, code: number, value: unknown) => {
        status = code;
        captured = value;
        return true;
      },
      readBody: async () => body,
    } as unknown as RouteContext;
    // Per-request level lets the same route test read and write permission.
    deps.levelOf = () => level;
    await handler(ctx);
    return { status, body: captured as Record<string, unknown> };
  };
}

describe("the bot-scoped agenda route", () => {
  it("reads both apps, preserving dates and timezone, and writes the narrow tools Composio documents", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.events.push({
      id: "standup", summary: "Standup", status: "confirmed",
      start: { dateTime: "2026-12-16T09:00:00+07:00", timeZone: "Asia/Bangkok" },
      end: { dateTime: "2026-12-16T09:30:00+07:00", timeZone: "Asia/Bangkok" },
    }, {
      id: "holiday", summary: "Holiday", status: "confirmed",
      start: { date: "2026-12-17" }, end: { date: "2026-12-18" },
    });
    fake.tasks.push({ id: "t1", listId: "@default", title: "Pay rent", due: "2026-12-18T00:00:00.000Z", status: "needsAction" });
    const call = makeRoute(fake);

    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body).toMatchObject({
      timeZone: "Asia/Bangkok",
      from: "2026-12-16",
      to: "2026-12-22",
      sources: {
        googlecalendar: { state: "ready", canRead: true, canWrite: true },
        googletasks: { state: "ready", canRead: true, canWrite: true },
      },
      calendars: [{ id: "me@example.test", primary: true, writable: true }],
      taskLists: [{ id: "@default", title: "My Tasks" }],
    });
    const events = read.body.events as Array<Record<string, unknown>>;
    expect(events.map((event) => [event.id, event.allDay, event.start, event.end, event.timeZone])).toEqual([
      ["standup", false, "2026-12-16T09:00:00+07:00", "2026-12-16T09:30:00+07:00", "Asia/Bangkok"],
      ["holiday", true, "2026-12-17", "2026-12-18", undefined],
    ]);
    expect(read.body.tasks).toEqual([{ id: "t1", listId: "@default", title: "Pay rent", due: "2026-12-18T00:00:00.000Z", dueDate: "2026-12-18", status: "needsAction" }]);

    const addAllDay = await call("POST", "/api/bots/bot-1/agenda/events", {
      title: "Day off", date: "2026-12-19", allDay: true, timeZone: "Asia/Bangkok",
    });
    expect(addAllDay.status).toBe(201);
    expect(addAllDay.body.event).toMatchObject({ title: "Day off", allDay: true, start: "2026-12-19", end: "2026-12-20" });
    const createCall = fake.calls.find((one) => one.tool === "GOOGLECALENDAR_CREATE_EVENT");
    expect(createCall?.arguments).toMatchObject({
      calendar_id: "primary", summary: "Day off", start_date: "2026-12-19", end_date: "2026-12-20", create_meeting_room: false, send_updates: "none",
    });

    const addTimed = await call("POST", "/api/bots/bot-1/agenda/events", {
      title: "Dentist", date: "2026-12-21", start: "14:00", end: "15:00", timeZone: "Asia/Bangkok", location: "Clinic",
    });
    expect(addTimed.status).toBe(201);
    expect(addTimed.body.event).toMatchObject({
      title: "Dentist", allDay: false, timeZone: "Asia/Bangkok", location: "Clinic",
      start: "2026-12-21T14:00:00+07:00", end: "2026-12-21T15:00:00+07:00",
    });
    const threadId = (addTimed.body.event as { id: string }).id;
    const edit = await call("PATCH", `/api/bots/bot-1/agenda/events/${threadId}`, {
      title: "Dentist moved", date: "2026-12-21", start: "15:00", end: "16:00", timeZone: "Asia/Bangkok", location: "Clinic",
    });
    expect(edit.status).toBe(200);
    expect(edit.body.event).toMatchObject({
      id: threadId, title: "Dentist moved", start: "2026-12-21T15:00:00+07:00", end: "2026-12-21T16:00:00+07:00",
    });
    expect(fake.calls.find((one) => one.tool === "GOOGLECALENDAR_PATCH_EVENT")?.arguments).toMatchObject({
      calendar_id: "primary", event_id: threadId, summary: "Dentist moved", start_time: "2026-12-21T15:00:00", end_time: "2026-12-21T16:00:00", timezone: "Asia/Bangkok",
    });

    const addOvernight = await call("POST", "/api/bots/bot-1/agenda/events", {
      title: "Night shift", date: "2026-12-22", start: "22:00", end: "02:00", endDate: "2026-12-23", timeZone: "Asia/Bangkok",
    });
    expect(addOvernight.status).toBe(201);
    expect(addOvernight.body.event).toMatchObject({
      title: "Night shift", allDay: false, start: "2026-12-22T22:00:00+07:00", end: "2026-12-23T02:00:00+07:00",
    });
    const overnightId = (addOvernight.body.event as { id: string }).id;
    expect(fake.calls.find((one) => one.tool === "GOOGLECALENDAR_CREATE_EVENT" && one.arguments && (one.arguments as Record<string, unknown>).summary === "Night shift")?.arguments).toMatchObject({
      start_datetime: "2026-12-22T22:00:00", end_datetime: "2026-12-23T02:00:00",
    });
    const editOvernight = await call("PATCH", `/api/bots/bot-1/agenda/events/${overnightId}`, {
      title: "Night shift", date: "2026-12-22", start: "23:00", end: "03:00", endDate: "2026-12-23", timeZone: "Asia/Bangkok",
    });
    expect(editOvernight.status).toBe(200);
    expect(editOvernight.body.event).toMatchObject({
      start: "2026-12-22T23:00:00+07:00", end: "2026-12-23T03:00:00+07:00",
    });
    expect(fake.calls.find((one) => one.tool === "GOOGLECALENDAR_PATCH_EVENT" && one.arguments && (one.arguments as Record<string, unknown>).event_id === overnightId)?.arguments).toMatchObject({
      start_time: "2026-12-22T23:00:00", end_time: "2026-12-23T03:00:00",
    });

    const addTask = await call("POST", "/api/bots/bot-1/agenda/tasks", {
      title: "Order coffee", dueDate: "2026-12-20", listId: "@default",
    });
    expect(addTask.status).toBe(201);
    expect(addTask.body.task).toMatchObject({ title: "Order coffee", dueDate: "2026-12-20", status: "needsAction" });
    const taskId = (addTask.body.task as { id: string }).id;
    const addUndated = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Inbox sweep", listId: "@default" });
    expect(addUndated.status).toBe(201);
    expect(addUndated.body.task).toMatchObject({ title: "Inbox sweep", status: "needsAction" });
    expect(addUndated.body.task).not.toHaveProperty("dueDate");
    const complete = await call("PATCH", `/api/bots/bot-1/agenda/tasks/${taskId}`, { listId: "@default", status: "completed" });
    expect(complete.status).toBe(200);
    expect(complete.body.task).toMatchObject({ id: taskId, status: "completed" });
    const reopen = await call("PATCH", `/api/bots/bot-1/agenda/tasks/${taskId}`, { listId: "@default", status: "needsAction" });
    expect(reopen.status).toBe(200);
    expect(reopen.body.task).toMatchObject({ id: taskId, status: "needsAction" });
    const editTask = await call("PATCH", `/api/bots/bot-1/agenda/tasks/${taskId}`, { listId: "@default", title: "Order tea", dueDate: "2026-12-21" });
    expect(editTask.status).toBe(200);
    expect(editTask.body.task).toMatchObject({ title: "Order tea", dueDate: "2026-12-21" });
    const clearDue = await call("PATCH", `/api/bots/bot-1/agenda/tasks/${taskId}`, { listId: "@default", dueDate: null });
    expect(clearDue.status).toBe(200);
    expect(clearDue.body.task).toMatchObject({ id: taskId, title: "Order tea" });
    expect(clearDue.body.task).not.toHaveProperty("dueDate");
    expect(fake.calls.find((one) => one.tool === "GOOGLETASKS_INSERT_TASK" && one.arguments && (one.arguments as Record<string, unknown>).title === "Order coffee")?.arguments).toEqual({
      tasklist_id: "@default", title: "Order coffee", due: "2026-12-20T00:00:00.000Z",
    });
    expect(fake.calls.find((one) => one.tool === "GOOGLETASKS_INSERT_TASK" && one.arguments && (one.arguments as Record<string, unknown>).title === "Inbox sweep")?.arguments).toEqual({
      tasklist_id: "@default", title: "Inbox sweep",
    });
    expect(fake.calls.filter((one) => one.tool === "GOOGLETASKS_PATCH_TASK" && one.arguments && (one.arguments as Record<string, unknown>).task_id === taskId).map((one) => one.arguments)).toMatchObject([
      { tasklist_id: "@default", task_id: taskId, status: "completed" },
      { tasklist_id: "@default", task_id: taskId, status: "needsAction" },
      { tasklist_id: "@default", task_id: taskId, title: "Order tea", due: "2026-12-21T00:00:00.000Z" },
      { tasklist_id: "@default", task_id: taskId, due: null },
    ]);
  });

  it("keeps GET data readable but advertises read-only sources and calendars to non-editors, whose writes stay refused", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.calendars = [
      { id: "me@example.test", summary: "Me", primary: true, accessRole: "owner", selected: true },
      { id: "team@group.calendar.google.com", summary: "Team", accessRole: "writer", selected: false },
    ];
    fake.events.push({
      id: "standup", summary: "Standup", start: { date: "2026-12-16" }, end: { date: "2026-12-17" },
    });
    fake.tasks.push({ id: "t1", listId: "@default", title: "Pay rent", status: "needsAction" });

    for (const level of ["view", "chat"]) {
      const viewer = makeRoute(fake, { level });
      const read = await viewer("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
      expect(read.status).toBe(200);
      expect(read.body.sources).toMatchObject({
        googlecalendar: { state: "read_only", canRead: true, canWrite: false, retryable: false },
        googletasks: { state: "read_only", canRead: true, canWrite: false, retryable: false },
      });
      const sources = read.body.sources as Record<string, { message?: string }>;
      expect(sources.googlecalendar?.message).toMatch(/read-only for you/i);
      expect(sources.googletasks?.message).toMatch(/read-only for you/i);
      expect(read.body.calendars).toEqual([
        { id: "me@example.test", name: "Me", primary: true, writable: false, owned: true },
        { id: "team@group.calendar.google.com", name: "Team", primary: false, writable: false, owned: false },
      ]);
      expect((read.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["standup"]);
      expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["t1"]);

      const callsBefore = fake.calls.length;
      const mutations: Array<[string, string, unknown]> = [
        ["POST", "/api/bots/bot-1/agenda/events", { title: "Nope", date: "2026-12-16", allDay: true }],
        ["PATCH", "/api/bots/bot-1/agenda/events/standup", { title: "Nope", date: "2026-12-16", allDay: true }],
        ["POST", "/api/bots/bot-1/agenda/tasks", { title: "Nope" }],
        ["PATCH", "/api/bots/bot-1/agenda/tasks/t1", { listId: "@default", status: "completed" }],
      ];
      for (const [method, path, body] of mutations) {
        expect(await viewer(method, path, body)).toEqual({
          status: 403, body: { error: "You do not have permission to change this bot's calendar or tasks." },
        });
      }
      expect(fake.calls.length).toBe(callsBefore);
    }

    const editor = makeRoute(fake, { level: "edit" });
    const editorRead = await editor("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(editorRead.status).toBe(200);
    expect(editorRead.body.sources).toMatchObject({
      googlecalendar: { state: "ready", canRead: true, canWrite: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect(editorRead.body.calendars).toEqual([
      { id: "me@example.test", name: "Me", primary: true, writable: true, owned: true },
      { id: "team@group.calendar.google.com", name: "Team", primary: false, writable: true, owned: false },
    ]);
    const addedTask = await editor("POST", "/api/bots/bot-1/agenda/tasks", { title: "Editor task", listId: "@default" });
    expect(addedTask.status).toBe(201);
    const addedEvent = await editor("POST", "/api/bots/bot-1/agenda/events", {
      title: "Editor event", date: "2026-12-16", allDay: true,
    });
    expect(addedEvent.status).toBe(201);
  });

  it("reports each app's own state: not configured, needs connection, read-only and recoverable failure", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);

    const unconfigured = makeRoute(fake, { configured: false });
    const off = await unconfigured("GET", "/api/bots/bot-1/agenda");
    expect(off.status).toBe(200);
    expect(off.body.sources).toEqual({
      googlecalendar: { state: "not_configured", canRead: false, canWrite: false, retryable: false, message: "Connected apps are not set up on this computer." },
      googletasks: { state: "not_configured", canRead: false, canWrite: false, retryable: false, message: "Connected apps are not set up on this computer." },
    });
    expect(fake.calls).toHaveLength(0);
    const refusedOff = await unconfigured("POST", "/api/bots/bot-1/agenda/tasks", { title: "Task", dueDate: "2026-12-18" });
    expect(refusedOff).toMatchObject({ status: 503, body: { code: "not_configured", source: "googletasks" } });

    const disconnected = makeRoute(fake, {
      services: {
        googlecalendar: { connected: false },
        googletasks: { connected: true, accounts: [{ id: "acc-1", status: "ACTIVE" }] },
      },
    });
    const partial = await disconnected("GET", "/api/bots/bot-1/agenda");
    expect((partial.body.sources as Record<string, unknown>)).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false, canWrite: false, retryable: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect((partial.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toHaveProperty("message");
    expect((partial.body.tasks as unknown[])).toEqual([]);
    const refusedDisconnected = await disconnected("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", start: "10:00", end: "11:00" });
    expect(refusedDisconnected).toMatchObject({ status: 409, body: { code: "needs_connection", source: "googlecalendar", retryable: true } });

    const readOnly = makeRoute(fake, {
      bot: { id: "bot-1", name: "Milo", connectorScopes: { apps: { googlecalendar: "read", googletasks: "write" } } },
    });
    const reading = await readOnly("GET", "/api/bots/bot-1/agenda");
    expect(reading.body.sources).toMatchObject({
      googlecalendar: { state: "read_only", canRead: true, canWrite: false },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    const callsBefore = fake.calls.length;
    const refusedWrite = await readOnly("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", start: "10:00", end: "11:00" });
    expect(refusedWrite).toMatchObject({ status: 403, body: { code: "read_only", source: "googlecalendar" } });
    expect(fake.calls.length).toBe(callsBefore);
    const allowedTask = await readOnly("POST", "/api/bots/bot-1/agenda/tasks", { title: "Write me", dueDate: "2026-12-18" });
    expect(allowedTask.status).toBe(201);

    const grantLimited = makeRoute(fake, {
      bot: { id: "bot-1", name: "Milo", connectorTools: { googlecalendar: { tools: ["GOOGLECALENDAR_LIST_CALENDARS", "GOOGLECALENDAR_EVENTS_LIST"] } } },
    });
    const limited = await grantLimited("GET", "/api/bots/bot-1/agenda");
    expect((limited.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({ state: "read_only", canRead: true, canWrite: false });

    const broken = makeRoute(fake, { calendarError: "Backend error 500" });
    const failed = await broken("GET", "/api/bots/bot-1/agenda");
    expect((failed.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({ state: "error", canRead: false, canWrite: false, retryable: true, message: "Backend error 500" });
    expect((failed.body.sources as Record<string, Record<string, unknown>>).googletasks).toMatchObject({ state: "ready" });
    expect(failed.body.events).toEqual([]);
    const refusedBroken = await broken("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", allDay: true });
    expect(refusedBroken.status).toBe(502);

    const signedOut = makeRoute(fake, { calendarError: "Connected account is not ACTIVE: token expired" });
    const expired = await signedOut("GET", "/api/bots/bot-1/agenda");
    expect((expired.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({ state: "needs_connection", canRead: false, canWrite: false });

    const quota = makeRoute(fake, { calendarError: "Google Calendar API error 403: quota exceeded" });
    const quotaRead = await quota("GET", "/api/bots/bot-1/agenda");
    expect((quotaRead.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({
      state: "error", canRead: false, canWrite: false, retryable: true, message: "Google Calendar API error 403: quota exceeded",
    });
    expect(await quota("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 502, body: { code: "error", source: "googlecalendar", retryable: true },
    });

    const permission = makeRoute(fake, { calendarError: "Permission denied for calendar primary" });
    const permissionRead = await permission("GET", "/api/bots/bot-1/agenda");
    expect((permissionRead.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({ state: "error", retryable: true });

    const auth = makeRoute(fake, { calendarError: "invalid_grant: token revoked" });
    const authRead = await auth("GET", "/api/bots/bot-1/agenda");
    expect((authRead.body.sources as Record<string, Record<string, unknown>>).googlecalendar).toMatchObject({ state: "needs_connection", canRead: false, canWrite: false });
    expect(await auth("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 409, body: { code: "needs_connection", source: "googlecalendar", retryable: true },
    });
  });

  it("names the bot's allowed account and refuses invisible bots, viewers and invalid input", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const scoped = makeRoute(fake, {
      bot: {
        id: "bot-1", name: "Milo",
        connectorScopes: { apps: { googlecalendar: "write" }, accounts: { googlecalendar: ["acc-2"] } },
      },
      services: {
        googlecalendar: { connected: true, accounts: [{ id: "acc-1", status: "ACTIVE" }, { id: "acc-2", status: "ACTIVE" }] },
        googletasks: { connected: true },
      },
    });
    const ok = await scoped("GET", "/api/bots/bot-1/agenda");
    expect(ok.status).toBe(200);
    expect(fake.calls.filter((one) => one.tool.startsWith("GOOGLECALENDAR_")).every((one) => one.item.account === "acc-2")).toBe(true);
    expect(fake.calls.filter((one) => one.tool.startsWith("GOOGLETASKS_")).every((one) => !("account" in one.item))).toBe(true);

    const hidden = makeRoute(fake, { visible: false });
    expect(await hidden("GET", "/api/bots/bot-1/agenda")).toEqual({ status: 404, body: { error: "no such bot" } });
    const viewer = makeRoute(fake, { level: "view" });
    expect((await viewer("GET", "/api/bots/bot-1/agenda")).status).toBe(200);
    expect(await viewer("POST", "/api/bots/bot-1/agenda/tasks", { title: "Task", dueDate: "2026-12-18" })).toMatchObject({ status: 403 });
    const none = makeRoute(fake, { level: "none" });
    expect((await none("GET", "/api/bots/bot-1/agenda")).status).toBe(403);

    const valid = makeRoute(fake);
    expect(await valid("GET", "/api/bots/bot-1/agenda?from=nope")).toMatchObject({ status: 400 });
    expect(await valid("GET", "/api/bots/bot-1/agenda?from=2026-12-20&to=2026-12-19")).toMatchObject({ status: 400 });
    expect(await valid("POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", start: "10:00", end: "09:00" })).toEqual({
      status: 400, body: { error: "The end time must be after the start time." },
    });
    expect(await valid("POST", "/api/bots/bot-1/agenda/tasks", { title: "Task", dueDate: "not-a-date" })).toEqual({
      status: 400, body: { error: "Choose a valid due date." },
    });
    expect((await valid("POST", "/api/bots/bot-1/agenda/tasks", { title: "Task" })).status).toBe(201);
    expect(await valid("PATCH", "/api/bots/bot-1/agenda/tasks/t1", { listId: "@default" })).toEqual({
      status: 400, body: { error: "Nothing to update." },
    });
    expect(await valid("DELETE", "/api/bots/bot-1/agenda/tasks/t1")).toBeDefined();
  });

  it("accepts at most 42 inclusive days in the queried range", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const route = makeRoute(fake);
    expect((await route("GET", "/api/bots/bot-1/agenda?from=2026-12-01&to=2027-01-11")).status).toBe(200);
    expect(await route("GET", "/api/bots/bot-1/agenda?from=2026-12-01&to=2027-01-12")).toEqual({
      status: 400,
      body: { error: "Choose a range of at most 42 days." },
    });
  });

  it("follows nextPageToken across pages and reports truncation at the page cap", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.pageSize = { events: 1, tasks: 1 };
    fake.pageEnvelope = "response_data";
    fake.events = [
      { id: "ev-1", summary: "One", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
      { id: "ev-2", summary: "Two", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    fake.tasks = [
      { id: "t-1", listId: "@default", title: "Task 1", status: "needsAction" },
      { id: "t-2", listId: "@default", title: "Task 2", status: "needsAction" },
    ];
    const call = makeRoute(fake);
    const paged = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(paged.status).toBe(200);
    expect((paged.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["ev-1", "ev-2"]);
    expect((paged.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["t-1", "t-2"]);
    expect(paged.body.truncatedSources).toEqual([]);
    const eventCalls = fake.calls.filter((one) => one.tool === "GOOGLECALENDAR_EVENTS_LIST");
    expect(eventCalls).toHaveLength(2);
    expect((eventCalls[0]!.arguments as Record<string, unknown>).pageToken).toBeUndefined();
    expect((eventCalls[1]!.arguments as Record<string, unknown>).pageToken).toBe("1");
    const taskCalls = fake.calls.filter((one) => one.tool === "GOOGLETASKS_LIST_TASKS");
    expect(taskCalls).toHaveLength(2);
    expect((taskCalls[1]!.arguments as Record<string, unknown>).pageToken).toBe("1");

    fake.calls.length = 0;
    fake.pageEnvelope = "top";
    fake.events = Array.from({ length: 11 }, (_, index) => ({
      id: `ev-${index + 1}`, summary: `Event ${index + 1}`, start: { date: "2026-12-16" }, end: { date: "2026-12-17" },
    }));
    fake.tasks = Array.from({ length: 11 }, (_, index) => ({
      id: `t-${index + 1}`, listId: "@default", title: `Task ${index + 1}`, status: "needsAction",
    }));
    const capped = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(capped.status).toBe(200);
    expect(capped.body.events).toHaveLength(10);
    expect(capped.body.tasks).toHaveLength(10);
    expect(capped.body.truncatedSources).toEqual(["googlecalendar", "googletasks"]);
    expect(fake.calls.filter((one) => one.tool === "GOOGLECALENDAR_EVENTS_LIST")).toHaveLength(10);
    expect(fake.calls.filter((one) => one.tool === "GOOGLETASKS_LIST_TASKS")).toHaveLength(10);
  });

  it("follows nextPageToken for calendars and task lists", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.pageSize = { calendars: 1, taskLists: 1 };
    fake.calendars = [
      { id: "primary", summary: "Primary", primary: true, accessRole: "owner", selected: true },
      { id: "work", summary: "Work", accessRole: "owner", selected: true },
    ];
    fake.taskLists = [{ id: "@default", title: "My Tasks" }, { id: "work", title: "Work" }];
    const call = makeRoute(fake);
    const page = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(page.status).toBe(200);
    expect((page.body.calendars as Array<Record<string, unknown>>).map((calendar) => calendar.id)).toEqual(["primary", "work"]);
    expect((page.body.taskLists as Array<Record<string, unknown>>).map((list) => list.id)).toEqual(["@default", "work"]);
    expect(page.body.truncatedSources).toEqual([]);
    const calendarCalls = fake.calls.filter((one) => one.tool === "GOOGLECALENDAR_LIST_CALENDARS");
    expect(calendarCalls).toHaveLength(2);
    expect((calendarCalls[0]!.arguments as Record<string, unknown>).page_token).toBeUndefined();
    expect((calendarCalls[1]!.arguments as Record<string, unknown>).page_token).toBe("1");
    const listCalls = fake.calls.filter((one) => one.tool === "GOOGLETASKS_LIST_TASK_LISTS");
    expect(listCalls).toHaveLength(2);
    expect((listCalls[0]!.arguments as Record<string, unknown>).pageToken).toBeUndefined();
    expect((listCalls[1]!.arguments as Record<string, unknown>).pageToken).toBe("1");
  });

  it("turns connected-app inventory failures into retryable 502 errors for reads and mutations", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const down = makeRoute(fake, { servicesError: "inventory down" });
    const read = await down("GET", "/api/bots/bot-1/agenda");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "error", canRead: false, canWrite: false, retryable: true, message: "Couldn't check connected apps. Try again." },
      googletasks: { state: "error", canRead: false, canWrite: false, retryable: true, message: "Couldn't check connected apps. Try again." },
    });
    const cases: Array<[string, string, unknown, string]> = [
      ["POST", "/api/bots/bot-1/agenda/events", { title: "Call", date: "2026-12-16", allDay: true }, "googlecalendar"],
      ["PATCH", "/api/bots/bot-1/agenda/events/e-1", { title: "Call", date: "2026-12-16", allDay: true }, "googlecalendar"],
      ["POST", "/api/bots/bot-1/agenda/tasks", { title: "Task" }, "googletasks"],
      ["PATCH", "/api/bots/bot-1/agenda/tasks/t-1", { listId: "@default", title: "Task" }, "googletasks"],
    ];
    for (const [method, path, body, source] of cases) {
      expect(await down(method, path, body)).toMatchObject({
        status: 502,
        body: { error: "Couldn't check connected apps. Try again.", code: "error", source, retryable: true },
      });
    }
    expect(fake.calls).toHaveLength(0);
  });

  it("rejects malformed percent-encoded and slash ids with 400 validation errors", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const call = makeRoute(fake);
    for (const bad of ["%E0%A4%A", "a%2Fb"]) {
      expect(await call("PATCH", `/api/bots/bot-1/agenda/events/${bad}`, { title: "Call", date: "2026-12-16", allDay: true })).toEqual({
        status: 400, body: { error: "That event id is not valid." },
      });
      expect(await call("PATCH", `/api/bots/bot-1/agenda/tasks/${bad}`, { listId: "@default", title: "Task" })).toEqual({
        status: 400, body: { error: "That task id is not valid." },
      });
    }
    expect(fake.calls).toHaveLength(0);
  });

  it("returns real timezone offsets for non-UTC timed create and patch round-trips", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const call = makeRoute(fake, { timeZone: "America/Los_Angeles" });
    const created = await call("POST", "/api/bots/bot-1/agenda/events", {
      title: "Morning", date: "2026-12-16", start: "09:00", end: "10:30", timeZone: "America/Los_Angeles",
    });
    expect(created.status).toBe(201);
    expect(created.body.event).toMatchObject({
      title: "Morning", start: "2026-12-16T09:00:00-08:00", end: "2026-12-16T10:30:00-08:00", timeZone: "America/Los_Angeles",
    });
    const id = (created.body.event as { id: string }).id;
    const patched = await call("PATCH", `/api/bots/bot-1/agenda/events/${id}`, {
      title: "Late", date: "2026-12-16", start: "23:30", end: "01:00", endDate: "2026-12-17", timeZone: "America/Los_Angeles",
    });
    expect(patched.status).toBe(200);
    expect(patched.body.event).toMatchObject({
      title: "Late", start: "2026-12-16T23:30:00-08:00", end: "2026-12-17T01:00:00-08:00", timeZone: "America/Los_Angeles",
    });
    expect(fake.calls.find((one) => one.tool === "GOOGLECALENDAR_PATCH_EVENT")?.arguments).toMatchObject({
      start_time: "2026-12-16T23:30:00", end_time: "2026-12-17T01:00:00", timezone: "America/Los_Angeles",
    });
  });

  it("adapter calls the same MCP endpoint with the chosen account", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.taskLists = [{ id: "list-a", title: "Work" }];
    const calls = createAgendaCalls({ relay: relayTo(fake), accounts: { googletasks: "acc-t" } });
    expect(await calls.taskLists()).toEqual([{ id: "list-a", title: "Work" }]);
    expect(await calls.tasks("list-a")).toEqual([]);
    const inserted = await calls.createTask({ title: "Follow up", dueDate: "2026-12-18", listId: "list-a" });
    expect(inserted).toMatchObject({ title: "Follow up", listId: "list-a", dueDate: "2026-12-18" });
    expect(fake.calls.find((one) => one.tool === "GOOGLETASKS_INSERT_TASK")?.item.account).toBe("acc-t");
  });
});

type ServicesMap = Record<string, {
  connected: boolean;
  pending?: boolean;
  accounts?: ReadonlyArray<{ id: string; status: string; alias?: string }>;
}>;

type RelayResult = { status: number; bytes: Uint8Array; transportSessionId?: string };

interface RecordingComposio {
  composio: AgendaRouteDeps["composio"];
  configured: AppConfig[];
  connected: Array<{ cfg: AppConfig; as: BrokerAccess | undefined }>;
  relayed: Array<{ cfg: AppConfig; as: BrokerAccess | undefined; session: string | undefined; payload: unknown }>;
}

function recordingComposio(input: {
  services: (cfg: AppConfig, as?: BrokerAccess) => ServicesMap;
  relay?: (cfg: AppConfig, payload: unknown, session: string | undefined, signal: AbortSignal | undefined, as?: BrokerAccess) => Promise<RelayResult>;
}): RecordingComposio {
  const configured: AppConfig[] = [];
  const connected: Array<{ cfg: AppConfig; as: BrokerAccess | undefined }> = [];
  const relayed: Array<{ cfg: AppConfig; as: BrokerAccess | undefined; session: string | undefined; payload: unknown }> = [];
  const composio: AgendaRouteDeps["composio"] = {
    configured: (cfg) => {
      configured.push(cfg);
      return true;
    },
    connectedServices: async (cfg, as) => {
      connected.push({ cfg, as });
      return input.services(cfg, as);
    },
    relayMcp: async (cfg, payload, session, _beforeSend, signal, as) => {
      relayed.push({ cfg, as, session, payload });
      if (!input.relay) throw new Error("unexpected connected-apps relay call");
      return input.relay(cfg, payload, session, signal, as);
    },
  };
  return { composio, configured, connected, relayed };
}

function relayInto(fake: FakeConnectedApps) {
  return (payload: unknown, session: string | undefined, signal?: AbortSignal) =>
    relayTo(fake)("googlecalendar", payload, session, signal ?? AbortSignal.timeout(5000));
}

function teamConnectionsDouble(options: {
  team?: unknown;
  personApps?: readonly string[];
  settingsScope?: (app: string) => Promise<"team" | "person" | null>;
  appsAccess?: (person: string) => PersonAppsAccess | null;
  via?: (access: PersonAppsAccess) => [AppConfig, BrokerAccess | undefined];
  tierRefusal?: (person: string, slugs: readonly string[]) => string | null;
  tierAllows?: (person: string, slug: string) => boolean;
}): AgendaTeamConnections {
  const defaultVia = (): [AppConfig, BrokerAccess | undefined] => [{} as AppConfig, undefined];
  return {
    ...("team" in options ? { team: options.team } : {}),
    personApps: () => [...(options.personApps ?? [])],
    settingsScope: options.settingsScope ?? (async () => "team"),
    people: { appsAccess: options.appsAccess ?? (() => null) },
    via: (access) => (options.via ? options.via(access) : defaultVia()),
    ...(options.tierRefusal ? { tierRefusal: options.tierRefusal } : {}),
    ...(options.tierAllows ? { tierAllows: options.tierAllows } : {}),
  };
}

function sessionAuth(email: string): RequestAuth {
  return {
    kind: "session",
    via: "bearer",
    scopes: ["client"],
    session: {
      id: `s-${email}`,
      label: "phone",
      createdAt: 1_700_000_000_000,
      expiresAt: 1_800_000_000_000,
      scopes: ["client"],
      membershipAuthority: "team",
      email,
      teamRole: "member",
    } as never,
  };
}

function pairedDeviceAuth(): RequestAuth {
  return {
    kind: "session",
    via: "bearer",
    scopes: ["client"],
    session: {
      id: "paired-device",
      label: "phone",
      createdAt: 1_700_000_000_000,
      expiresAt: 1_800_000_000_000,
      scopes: ["client"],
    } as never,
  };
}

function loopbackAuth(): RequestAuth {
  return { kind: "loopback", scopes: ["admin", "client"] };
}

function frameInfo(payload: unknown) {
  const frame = payload as {
    method?: string;
    params?: { name?: string; arguments?: { tools?: Array<{ tool_slug?: string }> } };
  };
  return {
    method: frame.method,
    slug: frame.params?.arguments?.tools?.[0]?.tool_slug,
  };
}

describe("agenda connected-app scope isolation", () => {
  it("serves a person-scoped member's own project connection for both apps and every read and mutation, never the server cfg", async () => {
    const memberFake = await startFakeConnectedApps();
    fakes.push(memberFake);
    memberFake.events = [
      { id: "member-event", summary: "Member A meeting", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberFake.tasks = [
      { id: "member-task", listId: "@default", title: "Member A task", status: "needsAction" },
    ];
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const projectCfg = { name: "member-a-project" } as unknown as AppConfig;
    const projectAccess: PersonAppsAccess = { composio: { apiKey: "member-a-key", userId: "member-a-user" } };
    const member = personKey({ id: "", email: "member-a@example.test" });
    let scopeCalls = 0;
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
      googletasks: { connected: true },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== projectCfg || as !== undefined) throw new Error("person read used a different connection");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== projectCfg || as !== undefined) throw new Error("person relay used a different connection");
        return relayInto(memberFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      settingsScope: async () => {
        scopeCalls += 1;
        return "team";
      },
      appsAccess: (person) => (person === member ? projectAccess : null),
      via: (access) => {
        if (access !== projectAccess) throw new Error("unexpected access");
        return [projectCfg, undefined];
      },
      tierRefusal: () => null,
    });
    const call = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });

    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready", canRead: true, canWrite: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect((read.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["member-event"]);
    expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["member-task"]);

    const addEvent = await call("POST", "/api/bots/bot-1/agenda/events", {
      title: "Member event", date: "2026-12-18", start: "09:00", end: "10:00", timeZone: "UTC",
    });
    expect(addEvent.status).toBe(201);
    const eventId = (addEvent.body.event as { id: string }).id;
    const editEvent = await call("PATCH", `/api/bots/bot-1/agenda/events/${eventId}`, {
      title: "Member event moved", date: "2026-12-18", start: "10:00", end: "11:00", timeZone: "UTC",
    });
    expect(editEvent.status).toBe(200);
    const addTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Member new task", listId: "@default" });
    expect(addTask.status).toBe(201);
    const taskId = (addTask.body.task as { id: string }).id;
    const editTask = await call("PATCH", `/api/bots/bot-1/agenda/tasks/${taskId}`, { listId: "@default", status: "completed" });
    expect(editTask.status).toBe(200);
    expect(editTask.body.task).toMatchObject({ id: taskId, status: "completed" });

    expect(scopeCalls).toBe(0);
    expect(recording.configured.length).toBeGreaterThan(0);
    expect(recording.configured.every((cfg) => cfg === projectCfg)).toBe(true);
    expect(recording.connected.length).toBeGreaterThan(0);
    expect(recording.connected.every((one) => one.cfg === projectCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === projectCfg && one.as === undefined)).toBe(true);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("passes a person-scoped broker installation as the relay identity, never the server account", async () => {
    const memberFake = await startFakeConnectedApps();
    fakes.push(memberFake);
    memberFake.events = [
      { id: "broker-event", summary: "Broker meeting", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberFake.tasks = [
      { id: "broker-task", listId: "@default", title: "Broker task", status: "needsAction" },
    ];
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-canary-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-canary-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const broker: BrokerAccess = { url: "http://member-a.invalid", token: "member-a-token" };
    const access: PersonAppsAccess = broker;
    const member = personKey({ id: "", email: "member-a@example.test" });
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
      googletasks: { connected: true },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== serverCfg || as !== broker) throw new Error("broker read used the wrong identity");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== serverCfg || as !== broker) throw new Error("broker relay used the wrong identity");
        return relayInto(memberFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      appsAccess: (person) => (person === member ? access : null),
      via: () => [serverCfg, broker],
    });
    const call = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });

    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect((read.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["broker-event"]);
    expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["broker-task"]);
    const addEvent = await call("POST", "/api/bots/bot-1/agenda/events", { title: "Broker event", date: "2026-12-18", allDay: true });
    expect(addEvent.status).toBe(201);
    const addTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Broker task" });
    expect(addTask.status).toBe(201);

    expect(recording.connected.length).toBeGreaterThan(0);
    expect(recording.connected.every((one) => one.cfg === serverCfg && one.as === broker)).toBe(true);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === serverCfg && one.as === broker)).toBe(true);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("fails closed without a member's own connection, never showing another member's or the server's canaries", async () => {
    const memberAFake = await startFakeConnectedApps();
    fakes.push(memberAFake);
    memberAFake.events = [
      { id: "member-a-event", summary: "Member A canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberAFake.tasks = [
      { id: "member-a-task", listId: "@default", title: "Member A canary task", status: "needsAction" },
    ];
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    let askedPerson: string | null = null;
    const recording = recordingComposio({
      services: () => ({
        googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
        googletasks: { connected: true },
      }),
      relay: (cfg, payload, session, signal) => {
        const target = cfg === serverCfg ? serverFake : memberAFake;
        return relayInto(target)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      appsAccess: (person) => {
        askedPerson = person;
        return null;
      },
    });
    const call = makeRoute(serverFake, {
      auth: sessionAuth("member-b@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false, canWrite: false, retryable: true },
      googletasks: { state: "needs_connection", canRead: false, canWrite: false, retryable: true },
    });
    expect(read.body.events).toEqual([]);
    expect(read.body.tasks).toEqual([]);
    expect(JSON.stringify(read.body)).not.toContain("canary");
    expect(JSON.stringify(read.body)).not.toContain("member-a");
    const refusedTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Should not happen" });
    expect(refusedTask).toMatchObject({ status: 409, body: { code: "needs_connection", source: "googletasks" } });
    expect(askedPerson).toBe(personKey({ id: "", email: "member-b@example.test" }));
    expect(recording.configured).toHaveLength(0);
    expect(recording.connected).toHaveLength(0);
    expect(recording.relayed).toHaveLength(0);
    expect(memberAFake.calls).toHaveLength(0);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("refuses a member's own account that the bot is not allowed and never reads another member's or the server's data", async () => {
    const memberAFake = await startFakeConnectedApps();
    fakes.push(memberAFake);
    memberAFake.events = [
      { id: "member-a-event", summary: "Member A canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberAFake.tasks = [
      { id: "member-a-task", listId: "@default", title: "Member A canary task", status: "needsAction" },
    ];
    const memberBFake = await startFakeConnectedApps();
    fakes.push(memberBFake);
    memberBFake.events = [
      { id: "member-b-event", summary: "Member B event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberBFake.tasks = [
      { id: "member-b-task", listId: "@default", title: "Member B task", status: "needsAction" },
    ];
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const memberBCfg = { name: "member-b-project" } as unknown as AppConfig;
    const memberBAccess: PersonAppsAccess = { composio: { apiKey: "member-b-key", userId: "member-b-user" } };
    const memberB = personKey({ id: "", email: "member-b@example.test" });
    const memberBServices: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-b", status: "ACTIVE" }] },
      googletasks: { connected: true },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== memberBCfg || as !== undefined) throw new Error("member B used another connection");
        return memberBServices;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== memberBCfg || as !== undefined) throw new Error("member B relayed with another connection");
        return relayInto(memberBFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      appsAccess: (person) => (person === memberB ? memberBAccess : null),
      via: (access) => {
        if (access !== memberBAccess) throw new Error("unexpected access");
        return [memberBCfg, undefined];
      },
    });
    const call = makeRoute(memberBFake, {
      bot: {
        id: "bot-1", name: "Shared bot",
        connectorScopes: { apps: { googlecalendar: "write", googletasks: "write" }, accounts: { googlecalendar: ["acc-a"] } },
      },
      auth: sessionAuth("member-b@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false, canWrite: false },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect(read.body.events).toEqual([]);
    expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["member-b-task"]);
    expect(JSON.stringify(read.body)).not.toContain("canary");
    expect(JSON.stringify(read.body)).not.toContain("member-a");
    expect(JSON.stringify(read.body)).not.toContain("member-b-event");
    const refusedEvent = await call("POST", "/api/bots/bot-1/agenda/events", { title: "Nope", date: "2026-12-16", allDay: true });
    expect(refusedEvent).toMatchObject({ status: 409, body: { code: "needs_connection", source: "googlecalendar" } });
    const addedTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Member B new task" });
    expect(addedTask.status).toBe(201);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === memberBCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLECALENDAR_"))).toBe(false);
    expect(memberAFake.calls).toHaveLength(0);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("fails a person-scoped app closed for loopback and paired-device requests without a team member", async () => {
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];
    const serverCfg = { name: "server" } as unknown as AppConfig;
    for (const auth of [loopbackAuth(), pairedDeviceAuth()]) {
      let accessCalls = 0;
      let viaCalls = 0;
      let tierCalls = 0;
      const recording = recordingComposio({
        services: () => ({ googlecalendar: { connected: true }, googletasks: { connected: true } }),
        relay: (_cfg, payload, session, signal) => relayInto(serverFake)(payload, session, signal),
      });
      const teamConnections = teamConnectionsDouble({
        personApps: ["googlecalendar", "googletasks"],
        appsAccess: () => {
          accessCalls += 1;
          return null;
        },
        via: () => {
          viaCalls += 1;
          return [serverCfg, undefined];
        },
        tierRefusal: () => {
          tierCalls += 1;
          return null;
        },
      });
      const call = makeRoute(serverFake, {
        auth,
        teamConnections,
        composio: recording.composio,
        cfg: serverCfg,
      });
      const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
      expect(read.status).toBe(200);
      expect(read.body.sources).toMatchObject({
        googlecalendar: { state: "unavailable", canRead: false, canWrite: false },
        googletasks: { state: "unavailable", canRead: false, canWrite: false },
      });
      expect((read.body.sources as Record<string, { message?: string }>).googlecalendar?.message).toMatch(/Sign in as a team member/);
      expect(read.body.events).toEqual([]);
      expect(read.body.tasks).toEqual([]);
      const refusedEvent = await call("POST", "/api/bots/bot-1/agenda/events", { title: "Nope", date: "2026-12-16", allDay: true });
      expect(refusedEvent).toMatchObject({ status: 403, body: { code: "unavailable", source: "googlecalendar" } });
      expect(accessCalls).toBe(0);
      expect(viaCalls).toBe(0);
      expect(tierCalls).toBe(0);
      expect(recording.configured).toHaveLength(0);
      expect(recording.connected).toHaveLength(0);
      expect(recording.relayed).toHaveLength(0);
      expect(serverFake.calls).toHaveLength(0);
    }
  });

  it("keeps mixed team and person scopes on separate connections, identities and MCP sessions", async () => {
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server calendar", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server task", status: "needsAction" },
    ];
    const memberFake = await startFakeConnectedApps();
    fakes.push(memberFake);
    memberFake.events = [
      { id: "member-event", summary: "Member calendar", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    memberFake.tasks = [
      { id: "member-task", listId: "@default", title: "Member task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const broker: BrokerAccess = { url: "http://member-a.invalid", token: "member-a-token" };
    const access: PersonAppsAccess = broker;
    const member = personKey({ id: "", email: "member-a@example.test" });
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-team", status: "ACTIVE" }] },
      googletasks: { connected: true },
    };
    const scopesAsked: string[] = [];
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== serverCfg || (as !== undefined && as !== broker)) throw new Error("unexpected connection for inventory");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        const serverTarget = cfg === serverCfg && as === undefined;
        const memberTarget = cfg === serverCfg && as === broker;
        if (!serverTarget && !memberTarget) throw new Error("unexpected connection for relay");
        const frame = frameInfo(payload);
        const name = serverTarget ? "server-session" : "member-session";
        if (frame.method === "initialize") {
          return Promise.resolve({ status: 200, bytes: new TextEncoder().encode("{}"), transportSessionId: name });
        }
        if (frame.method === "notifications/initialized") {
          return Promise.resolve({ status: 202, bytes: new Uint8Array(), transportSessionId: name });
        }
        const fake = serverTarget ? serverFake : memberFake;
        return relayInto(fake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: [],
      settingsScope: async (app) => {
        scopesAsked.push(app);
        return app === "googletasks" ? "person" : "team";
      },
      appsAccess: (person) => (person === member ? access : null),
      via: (asked) => {
        if (asked !== access) throw new Error("unexpected access");
        return [serverCfg, broker];
      },
    });
    const call = makeRoute(serverFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready" },
      googletasks: { state: "ready" },
    });
    expect((read.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["server-event"]);
    expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["member-task"]);
    expect(scopesAsked).toEqual(["googlecalendar", "googletasks"]);

    const calendarCalls = recording.relayed
      .map((one) => ({ ...one, frame: frameInfo(one.payload) }))
      .filter((one) => one.frame.slug?.startsWith("GOOGLECALENDAR_"));
    const taskCalls = recording.relayed
      .map((one) => ({ ...one, frame: frameInfo(one.payload) }))
      .filter((one) => one.frame.slug?.startsWith("GOOGLETASKS_"));
    expect(calendarCalls.length).toBeGreaterThan(0);
    expect(calendarCalls.every((one) => one.cfg === serverCfg && one.as === undefined && one.session === "server-session")).toBe(true);
    expect(taskCalls.length).toBeGreaterThan(0);
    expect(taskCalls.every((one) => one.cfg === serverCfg && one.as === broker && one.session === "member-session")).toBe(true);
    const initializes = recording.relayed
      .map((one) => ({ ...one, frame: frameInfo(one.payload) }))
      .filter((one) => one.frame.method === "initialize");
    expect(initializes.filter((one) => one.cfg === serverCfg && one.as === undefined)).toHaveLength(1);
    expect(initializes.filter((one) => one.as === broker)).toHaveLength(1);
    expect(recording.connected.some((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
    expect(recording.connected.some((one) => one.cfg === serverCfg && one.as === broker)).toBe(true);
    expect(recording.connected.every((one) => one.cfg === serverCfg && (one.as === undefined || one.as === broker))).toBe(true);

    recording.connected.length = 0;
    recording.relayed.length = 0;
    const addEvent = await call("POST", "/api/bots/bot-1/agenda/events", { title: "Server new event", date: "2026-12-18", allDay: true });
    expect(addEvent.status).toBe(201);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLETASKS_"))).toBe(false);

    recording.connected.length = 0;
    recording.relayed.length = 0;
    const addTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Member new task" });
    expect(addTask.status).toBe(201);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === serverCfg && one.as === broker)).toBe(true);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLECALENDAR_"))).toBe(false);
  });

  it("fails a scope closed when the server cannot tell who connects an app, without using any connection", async () => {
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" },
    ];
    const serverCfg = { name: "server" } as unknown as AppConfig;
    const recording = recordingComposio({
      services: () => ({ googlecalendar: { connected: true }, googletasks: { connected: true } }),
      relay: (_cfg, payload, session, signal) => relayInto(serverFake)(payload, session, signal),
    });
    const unknownScope = teamConnectionsDouble({
      personApps: [],
      settingsScope: async () => null,
    });
    const call = makeRoute(serverFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections: unknownScope,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "error", canRead: false, canWrite: false, retryable: true },
      googletasks: { state: "error", canRead: false, canWrite: false, retryable: true },
    });
    expect((read.body.sources as Record<string, { message?: string }>).googlecalendar?.message).toMatch(/Couldn't check who connects Google Calendar/);
    expect(read.body.events).toEqual([]);
    expect(read.body.tasks).toEqual([]);
    const refusedEvent = await call("POST", "/api/bots/bot-1/agenda/events", { title: "Nope", date: "2026-12-16", allDay: true });
    expect(refusedEvent).toMatchObject({ status: 502, body: { code: "error", source: "googlecalendar" } });
    expect(recording.configured).toHaveLength(0);
    expect(recording.connected).toHaveLength(0);
    expect(recording.relayed).toHaveLength(0);
    expect(serverFake.calls).toHaveLength(0);

    recording.configured.length = 0;
    recording.connected.length = 0;
    recording.relayed.length = 0;
    const mixed = teamConnectionsDouble({
      personApps: [],
      settingsScope: async (app) => (app === "googlecalendar" ? null : "team"),
    });
    const mixedCall = makeRoute(serverFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections: mixed,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const partial = await mixedCall("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(partial.status).toBe(200);
    expect(partial.body.sources).toMatchObject({
      googlecalendar: { state: "error", canRead: false, canWrite: false },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect(partial.body.events).toEqual([]);
    expect((partial.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["server-task"]);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLECALENDAR_"))).toBe(false);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLETASKS_"))).toBe(true);
    expect(recording.connected.every((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
  });

  it("keeps a team-scoped app on the server's own cfg and identity", async () => {
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-team-event", summary: "Team event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    serverFake.tasks = [
      { id: "server-team-task", listId: "@default", title: "Team task", status: "needsAction" },
    ];
    const serverCfg = { name: "server" } as unknown as AppConfig;
    let accessCalls = 0;
    let viaCalls = 0;
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-team", status: "ACTIVE" }] },
      googletasks: { connected: true },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== serverCfg || as !== undefined) throw new Error("team inventory used another connection");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== serverCfg || as !== undefined) throw new Error("team relay used another connection");
        return relayInto(serverFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: [],
      settingsScope: async () => "team",
      appsAccess: () => {
        accessCalls += 1;
        return { composio: { apiKey: "member-key", userId: "member-user" } };
      },
      via: () => {
        viaCalls += 1;
        return [serverCfg, { url: "http://member.invalid", token: "member-token" }];
      },
    });
    const call = makeRoute(serverFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready" },
      googletasks: { state: "ready" },
    });
    expect((read.body.events as Array<Record<string, unknown>>).map((event) => event.id)).toEqual(["server-team-event"]);
    expect((read.body.tasks as Array<Record<string, unknown>>).map((task) => task.id)).toEqual(["server-team-task"]);
    const addTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Team task" });
    expect(addTask.status).toBe(201);
    expect(accessCalls).toBe(0);
    expect(viaCalls).toBe(0);
    expect(recording.configured.length).toBeGreaterThan(0);
    expect(recording.configured.every((cfg) => cfg === serverCfg)).toBe(true);
    expect(recording.connected.length).toBeGreaterThan(0);
    expect(recording.connected.every((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.every((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
  });

  it("refuses a person-scoped app for a role tier that does not allow it, before reading access or connections", async () => {
    const memberFake = await startFakeConnectedApps();
    fakes.push(memberFake);
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    serverFake.events = [
      { id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    const serverCfg = { name: "server" } as unknown as AppConfig;
    const projectCfg = { name: "member-a-project" } as unknown as AppConfig;
    const access: PersonAppsAccess = { composio: { apiKey: "member-a-key", userId: "member-a-user" } };
    const member = personKey({ id: "", email: "member-a@example.test" });
    let accessCalls = 0;
    let viaCalls = 0;
    const services: ServicesMap = {
      googlecalendar: { connected: true },
      googletasks: { connected: true },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== projectCfg || as !== undefined) throw new Error("unexpected connection for inventory");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== projectCfg || as !== undefined) throw new Error("unexpected connection for relay");
        return relayInto(memberFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      appsAccess: (person) => {
        accessCalls += 1;
        return person === member ? access : null;
      },
      via: () => {
        viaCalls += 1;
        return [projectCfg, undefined];
      },
      tierRefusal: (_person, slugs) => slugs.includes("googletasks") ? "Google Tasks isn't available to your role at this team." : null,
    });
    const call = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready" },
      googletasks: {
        state: "unavailable", canRead: false, canWrite: false, message: "Google Tasks isn't available to your role at this team.",
      },
    });
    expect(JSON.stringify(read.body)).not.toContain("canary");
    expect(accessCalls).toBe(1);
    expect(viaCalls).toBe(1);
    expect(recording.connected).toHaveLength(1);
    expect(recording.connected.every((one) => one.cfg === projectCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.length).toBeGreaterThan(0);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLETASKS_"))).toBe(false);
    const refusedTask = await call("POST", "/api/bots/bot-1/agenda/tasks", { title: "Nope" });
    expect(refusedTask).toMatchObject({ status: 403, body: { code: "unavailable", source: "googletasks" } });
    expect(accessCalls).toBe(2);
    expect(viaCalls).toBe(2);
    expect(recording.connected).toHaveLength(2);
    expect(recording.connected.every((one) => one.cfg === projectCfg && one.as === undefined)).toBe(true);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLETASKS_"))).toBe(false);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("uses tierAllows when the host exposes only that check for a person-scoped app", async () => {
    const serverFake = await startFakeConnectedApps();
    fakes.push(serverFake);
    const serverCfg = { name: "server" } as unknown as AppConfig;
    const member = personKey({ id: "", email: "member-a@example.test" });
    const access: PersonAppsAccess = { composio: { apiKey: "k", userId: "u" } };
    let accessCalls = 0;
    const recording = recordingComposio({
      services: () => ({ googlecalendar: { connected: true }, googletasks: { connected: true } }),
      relay: (_cfg, payload, session, signal) => relayInto(serverFake)(payload, session, signal),
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googletasks"],
      settingsScope: async () => "team",
      appsAccess: () => {
        accessCalls += 1;
        return access;
      },
      via: () => [serverCfg, undefined],
      tierAllows: (person, slug) => person === member && slug === "googlecalendar",
    });
    const call = makeRoute(serverFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections,
      composio: recording.composio,
      cfg: serverCfg,
    });
    const read = await call("GET", "/api/bots/bot-1/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready" },
      googletasks: { state: "unavailable", canRead: false, canWrite: false },
    });
    expect((read.body.sources as Record<string, { message?: string }>).googletasks?.message).toMatch(/isn't available to your role/);
    expect(accessCalls).toBe(0);
    expect(recording.relayed.some((one) => frameInfo(one.payload).slug?.startsWith("GOOGLETASKS_"))).toBe(false);
  });
});

function wireItem(payload: unknown): Record<string, unknown> {
  const frame = payload as { params?: { arguments?: { tools?: Array<Record<string, unknown>> } } };
  return frame.params?.arguments?.tools?.[0] ?? {};
}

describe("personal agenda ids", () => {
  it("round-trips every kind, separates actors, accounts, containers and items, and rejects malformed ids", () => {
    const event = { kind: "event" as const, actor: "owner", account: "acc-a", container: "primary", item: "e-1" };
    const id = encodeAgendaId(event);
    expect(id).toMatch(/^ag1_[A-Za-z0-9_-]+$/);
    expect(decodeAgendaId(id, "event")).toEqual(event);
    expect(decodeAgendaId(id, "calendar")).toBeNull();
    expect(decodeAgendaId(id, "task")).toBeNull();
    const variants = [
      { ...event, actor: "person:p_other" },
      { ...event, account: "acc-b" },
      { ...event, account: null },
      { ...event, container: "work" },
      { ...event, item: "e-2" },
    ];
    expect(new Set([id, ...variants.map((one) => encodeAgendaId(one))]).size).toBe(6);

    const calendar = { kind: "calendar" as const, actor: "person:p_a", account: null, container: "@default" };
    expect(decodeAgendaId(encodeAgendaId(calendar), "calendar")).toEqual(calendar);
    const taskList = { kind: "taskList" as const, actor: "owner", account: "acc-b", container: "work-b" };
    expect(decodeAgendaId(encodeAgendaId(taskList), "taskList")).toEqual(taskList);
    const task = { kind: "task" as const, actor: "person:p_a", account: "acc-a", container: "@default", item: "t-1" };
    expect(decodeAgendaId(encodeAgendaId(task), "task")).toEqual(task);

    const tuple = (parts: unknown[]) => "ag1_" + Buffer.from(JSON.stringify(parts)).toString("base64url");
    expect(decodeAgendaId(id + "x", "event")).toBeNull();
    expect(decodeAgendaId(id.replace(/^ag1_/, "ag2_"), "event")).toBeNull();
    expect(decodeAgendaId("ag1_!!!", "event")).toBeNull();
    expect(decodeAgendaId(tuple(["e", 2, "owner", "acc-a", "primary", "e-1"]), "event")).toBeNull();
    expect(decodeAgendaId(tuple(["e", 1, "", "acc-a", "primary", "e-1"]), "event")).toBeNull();
    expect(decodeAgendaId(tuple(["e", 1, "owner", "acc-a", "", "e-1"]), "event")).toBeNull();
    expect(decodeAgendaId(tuple(["e", 1, "owner", "acc-a", "primary", null]), "event")).toBeNull();
    expect(decodeAgendaId(tuple(["c", 1, "owner", null, "primary", "unexpected"]), "calendar")).toBeNull();
    expect(decodeAgendaId(tuple(["c", 1, "owner", "", "primary", null]), "calendar")).toBeNull();
  });
});

describe("the personal agenda route", () => {
  it("reads every calendar and task list across connected accounts with collision-free ids, and routes writes to their account and container", async () => {
    const fakeA = await startFakeConnectedApps();
    const fakeB = await startFakeConnectedApps();
    fakes.push(fakeA, fakeB);
    fakeA.calendars = [
      { id: "primary", summary: "A primary", primary: true, accessRole: "owner", selected: true },
      { id: "work-a", summary: "A work", accessRole: "writer", selected: true },
    ];
    fakeA.events = [
      { id: "e-same", summary: "A event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    fakeA.taskLists = [{ id: "@default", title: "A tasks" }, { id: "work-a", title: "A work" }];
    fakeA.tasks = [
      { id: "t-same", listId: "@default", title: "A default task", status: "needsAction" },
      { id: "t-same", listId: "work-a", title: "A work task", status: "needsAction" },
    ];
    fakeB.calendars = [
      { id: "primary", summary: "B primary", primary: true, accessRole: "owner", selected: true },
    ];
    fakeB.events = [
      { id: "e-same", summary: "B event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } },
    ];
    fakeB.taskLists = [{ id: "@default", title: "B tasks" }, { id: "work-b", title: "B work" }];
    fakeB.tasks = [
      { id: "t-same", listId: "@default", title: "B default task", status: "needsAction" },
      { id: "t-same", listId: "work-b", title: "B work task", status: "needsAction" },
    ];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }, { id: "acc-b", status: "ACTIVE" }] },
      googletasks: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }, { id: "acc-b", status: "ACTIVE" }] },
    };
    let brokenAccount = false;
    const byAccount = new Map<string, FakeConnectedApps>([["acc-a", fakeA], ["acc-b", fakeB]]);
    const recording = recordingComposio({
      services: (cfg) => {
        if (cfg !== serverCfg) throw new Error("personal owner used another cfg");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== serverCfg || as !== undefined) throw new Error("personal owner used another identity");
        const account = wireItem(payload).account;
        if (brokenAccount && account === "acc-a") throw new Error("account unavailable");
        const target = typeof account === "string" ? byAccount.get(account) ?? fakeA : fakeA;
        return relayInto(target)(payload, session, signal);
      },
    });
    const call = makeRoute(fakeA, { auth: loopbackAuth(), composio: recording.composio, cfg: serverCfg });

    const read = await call("GET", "/api/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body).toMatchObject({
      timeZone: "Asia/Bangkok", from: "2026-12-16", to: "2026-12-22",
      sources: {
        googlecalendar: { state: "ready", canRead: true, canWrite: true },
        googletasks: { state: "ready", canRead: true, canWrite: true },
      },
    });
    const calendars = read.body.calendars as Array<{ id: string; name: string; primary: boolean; writable: boolean; owned: boolean }>;
    expect(calendars).toHaveLength(3);
    expect(new Set(calendars.map((calendar) => calendar.id)).size).toBe(3);
    const calAPrimary = calendars.find((calendar) => calendar.name === "A primary")!;
    const calAWork = calendars.find((calendar) => calendar.name === "A work")!;
    const calB = calendars.find((calendar) => calendar.name === "B primary")!;
    expect(decodeAgendaId(calAPrimary.id, "calendar")).toEqual({ kind: "calendar", actor: "owner", account: "acc-a", container: "primary" });
    expect(decodeAgendaId(calAWork.id, "calendar")).toEqual({ kind: "calendar", actor: "owner", account: "acc-a", container: "work-a" });
    expect(decodeAgendaId(calB.id, "calendar")).toEqual({ kind: "calendar", actor: "owner", account: "acc-b", container: "primary" });
    expect(calAPrimary).toMatchObject({ primary: true, writable: true, owned: true });
    expect(calAWork).toMatchObject({ primary: false, writable: true, owned: false });
    expect(calB).toMatchObject({ primary: true, writable: true, owned: true });

    const events = read.body.events as Array<{ id: string; title: string; calendarId: string }>;
    expect(events).toHaveLength(3);
    expect(new Set(events.map((event) => event.id)).size).toBe(3);
    const eventAPrimary = events.find((event) => event.calendarId === calAPrimary.id)!;
    const eventAWork = events.find((event) => event.calendarId === calAWork.id)!;
    const eventB = events.find((event) => event.calendarId === calB.id)!;
    expect(decodeAgendaId(eventAPrimary.id, "event")).toEqual({ kind: "event", actor: "owner", account: "acc-a", container: "primary", item: "e-same" });
    expect(decodeAgendaId(eventAWork.id, "event")).toEqual({ kind: "event", actor: "owner", account: "acc-a", container: "work-a", item: "e-same" });
    expect(decodeAgendaId(eventB.id, "event")).toEqual({ kind: "event", actor: "owner", account: "acc-b", container: "primary", item: "e-same" });
    expect([eventAPrimary.title, eventAWork.title, eventB.title]).toEqual(["A event", "A event", "B event"]);

    const taskLists = read.body.taskLists as Array<{ id: string; title: string }>;
    expect(taskLists).toHaveLength(4);
    expect(new Set(taskLists.map((list) => list.id)).size).toBe(4);
    const listByTitle = new Map(taskLists.map((list) => [list.title, list.id]));
    expect(decodeAgendaId(listByTitle.get("A tasks")!, "taskList")).toEqual({ kind: "taskList", actor: "owner", account: "acc-a", container: "@default" });
    expect(decodeAgendaId(listByTitle.get("A work")!, "taskList")).toEqual({ kind: "taskList", actor: "owner", account: "acc-a", container: "work-a" });
    expect(decodeAgendaId(listByTitle.get("B tasks")!, "taskList")).toEqual({ kind: "taskList", actor: "owner", account: "acc-b", container: "@default" });
    expect(decodeAgendaId(listByTitle.get("B work")!, "taskList")).toEqual({ kind: "taskList", actor: "owner", account: "acc-b", container: "work-b" });

    const tasks = read.body.tasks as Array<{ id: string; listId: string; title: string }>;
    expect(tasks).toHaveLength(4);
    expect(new Set(tasks.map((task) => task.id)).size).toBe(4);
    const taskByTitle = new Map(tasks.map((task) => [task.title, task]));
    for (const [title, account, container, listTitle] of [
      ["A default task", "acc-a", "@default", "A tasks"],
      ["A work task", "acc-a", "work-a", "A work"],
      ["B default task", "acc-b", "@default", "B tasks"],
      ["B work task", "acc-b", "work-b", "B work"],
    ] as const) {
      const task = taskByTitle.get(title)!;
      expect(decodeAgendaId(task.id, "task")).toEqual({ kind: "task", actor: "owner", account, container, item: "t-same" });
      expect(task.listId).toBe(listByTitle.get(listTitle));
    }

    for (const callRecord of recording.relayed) {
      const item = wireItem(callRecord.payload);
      if (!item.tool_slug) continue;
      expect(["acc-a", "acc-b"]).toContain(item.account);
    }
    expect(recording.relayed.some((one) => wireItem(one.payload).tool_slug === "GOOGLECALENDAR_LIST_CALENDARS" && wireItem(one.payload).account === "acc-a")).toBe(true);
    expect(recording.relayed.some((one) => wireItem(one.payload).tool_slug === "GOOGLECALENDAR_LIST_CALENDARS" && wireItem(one.payload).account === "acc-b")).toBe(true);

    brokenAccount = true;
    const remaining = await call("GET", "/api/agenda?from=2026-12-16&to=2026-12-22");
    expect(remaining.status).toBe(200);
    expect(remaining.body).toMatchObject({
      sources: { googlecalendar: { state: "ready" }, googletasks: { state: "ready" } },
      events: [{ title: "B event" }],
      truncatedSources: ["googlecalendar", "googletasks"],
    });
    expect((remaining.body.tasks as Array<{ title: string }>).map((task) => task.title)).toEqual(["B default task", "B work task"]);
    brokenAccount = false;

    const bCreatesBefore = fakeB.calls.length;
    const aCreatesBefore = fakeA.calls.length;
    const addedEvent = await call("POST", "/api/agenda/events", {
      title: "B new", date: "2026-12-18", allDay: true, calendarId: calB.id,
    });
    expect(addedEvent.status).toBe(201);
    expect((addedEvent.body.event as { calendarId: string }).calendarId).toBe(calB.id);
    expect(decodeAgendaId((addedEvent.body.event as { id: string }).id, "event")).toMatchObject({
      actor: "owner", account: "acc-b", container: "primary",
    });
    const bCreate = fakeB.calls.slice(bCreatesBefore).find((one) => one.tool === "GOOGLECALENDAR_CREATE_EVENT");
    expect(bCreate?.item.account).toBe("acc-b");
    expect(bCreate?.arguments).toMatchObject({ calendar_id: "primary", summary: "B new", start_date: "2026-12-18" });
    expect(fakeA.calls.slice(aCreatesBefore).some((one) => one.tool === "GOOGLECALENDAR_CREATE_EVENT")).toBe(false);

    const aEditsBefore = fakeA.calls.length;
    const editedEvent = await call("PATCH", `/api/agenda/events/${eventAPrimary.id}`, {
      title: "A edited", date: "2026-12-16", allDay: true,
    });
    expect(editedEvent.status).toBe(200);
    expect(editedEvent.body.event).toMatchObject({ id: eventAPrimary.id, calendarId: calAPrimary.id, title: "A edited" });
    const aEdit = fakeA.calls.slice(aEditsBefore).find((one) => one.tool === "GOOGLECALENDAR_PATCH_EVENT");
    expect(aEdit?.item.account).toBe("acc-a");
    expect(aEdit?.arguments).toMatchObject({ calendar_id: "primary", event_id: "e-same", summary: "A edited" });

    const relayedBeforeMismatch = recording.relayed.length;
    expect(await call("PATCH", `/api/agenda/events/${eventAPrimary.id}`, {
      title: "Wrong calendar", date: "2026-12-16", allDay: true, calendarId: calAWork.id,
    })).toEqual({ status: 400, body: { error: "That event belongs to another calendar." } });
    expect(await call("PATCH", `/api/agenda/events/${encodeAgendaId({
      kind: "event", actor: "person:p_other", account: "acc-a", container: "primary", item: "e-same",
    })}`, { title: "Other person", date: "2026-12-16", allDay: true })).toEqual({
      status: 400, body: { error: "That event id is not valid." },
    });
    expect(await call("POST", "/api/agenda/events", {
      title: "Raw calendar", date: "2026-12-18", allDay: true, calendarId: "primary",
    })).toEqual({ status: 400, body: { error: "That calendar is not valid." } });
    expect(recording.relayed.length).toBe(relayedBeforeMismatch);

    const addedTask = await call("POST", "/api/agenda/tasks", {
      title: "B task new", listId: listByTitle.get("B work")!, dueDate: "2026-12-19",
    });
    expect(addedTask.status).toBe(201);
    expect((addedTask.body.task as { listId: string }).listId).toBe(listByTitle.get("B work"));
    expect(decodeAgendaId((addedTask.body.task as { id: string }).id, "task")).toMatchObject({
      actor: "owner", account: "acc-b", container: "work-b",
    });
    const bTaskInsert = fakeB.calls.find((one) => one.tool === "GOOGLETASKS_INSERT_TASK" && (one.arguments as { title?: string })?.title === "B task new");
    expect(bTaskInsert?.item.account).toBe("acc-b");
    expect(bTaskInsert?.arguments).toMatchObject({ tasklist_id: "work-b", title: "B task new" });
    expect(fakeA.calls.some((one) => one.tool === "GOOGLETASKS_INSERT_TASK" && (one.arguments as { title?: string })?.title === "B task new")).toBe(false);

    const taskA = taskByTitle.get("A default task")!;
    const completed = await call("PATCH", `/api/agenda/tasks/${taskA.id}`, { listId: taskA.listId, status: "completed" });
    expect(completed.status).toBe(200);
    expect(completed.body.task).toMatchObject({ id: taskA.id, listId: taskA.listId, status: "completed" });
    const aTaskPatch = fakeA.calls.find((one) => one.tool === "GOOGLETASKS_PATCH_TASK" && (one.arguments as { task_id?: string })?.task_id === "t-same");
    expect(aTaskPatch?.item.account).toBe("acc-a");
    expect(aTaskPatch?.arguments).toMatchObject({ tasklist_id: "@default", task_id: "t-same", status: "completed" });

    const relayedBeforeTaskMismatch = recording.relayed.length;
    expect(await call("PATCH", `/api/agenda/tasks/${taskA.id}`, { listId: listByTitle.get("A work")!, status: "completed" })).toEqual({
      status: 400, body: { error: "That task belongs to another list." },
    });
    expect(await call("PATCH", `/api/agenda/tasks/${encodeAgendaId({
      kind: "task", actor: "person:p_other", account: "acc-a", container: "@default", item: "t-same",
    })}`, { listId: listByTitle.get("A tasks")!, status: "completed" })).toEqual({
      status: 400, body: { error: "That task id is not valid." },
    });
    expect(recording.relayed.length).toBe(relayedBeforeTaskMismatch);

    const defaulted = await call("POST", "/api/agenda/events", { title: "Default calendar", date: "2026-12-18", allDay: true });
    expect(defaulted.status).toBe(201);
    expect((defaulted.body.event as { calendarId: string }).calendarId).toBe(calAPrimary.id);
    const defaultCreate = fakeA.calls.find((one) => one.tool === "GOOGLECALENDAR_CREATE_EVENT" && (one.arguments as { summary?: string })?.summary === "Default calendar");
    expect(defaultCreate?.item.account).toBe("acc-a");
    expect(defaultCreate?.arguments).toMatchObject({ calendar_id: "primary" });

    const partialServices: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
      googletasks: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
    };
    const disconnected = recordingComposio({
      services: () => partialServices,
      relay: () => { throw new Error("disconnected account must not be relayed"); },
    });
    const disconnectedCall = makeRoute(fakeA, { auth: loopbackAuth(), composio: disconnected.composio, cfg: serverCfg });
    expect(await disconnectedCall("POST", "/api/agenda/events", {
      title: "Gone account", date: "2026-12-18", allDay: true, calendarId: calB.id,
    })).toEqual({ status: 400, body: { error: "That calendar is not valid." } });
    expect(disconnected.relayed).toHaveLength(0);
  });

  it("admits only the owner's desktop or a securely paired owner phone, never a service, guest or team-only session", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    fake.events = [{ id: "owner-event", summary: "Owner event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } }];
    fake.tasks = [{ id: "owner-task", listId: "@default", title: "Owner task", status: "needsAction" }];
    const serverCfg = { name: "server" } as unknown as AppConfig;
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
      googletasks: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
    };
    const recording = recordingComposio({
      services: () => services,
      relay: (_cfg, payload, session, signal) => relayInto(fake)(payload, session, signal),
    });
    const denied = { status: 403, body: { error: "You do not have permission to use this agenda." } };
    const pairedOwnerRead: RequestAuth = {
      kind: "session",
      via: "bearer",
      scopes: ["admin", "client"],
      session: {
        id: "paired-owner", label: "phone", createdAt: 1_700_000_000_000, expiresAt: 1_800_000_000_000,
        scopes: ["admin", "client"],
      } as never,
    };
    const pairedClientRead = pairedDeviceAuth();
    const isAdminPairedPhone = (auth: RequestAuth) => auth.kind === "session" && auth.session.scopes.includes("admin");

    const service = makeRoute(fake, {
      auth: { kind: "loopback", scopes: ["admin", "client"], trust: "service" }, personalOwner: () => true,
      composio: recording.composio, cfg: serverCfg,
    });
    expect(await service("GET", "/api/agenda")).toEqual(denied);

    const noHook = makeRoute(fake, { auth: pairedOwnerRead, composio: recording.composio, cfg: serverCfg });
    expect(await noHook("GET", "/api/agenda")).toEqual(denied);

    const limitedPhone = makeRoute(fake, {
      auth: pairedClientRead, personalOwner: isAdminPairedPhone, composio: recording.composio, cfg: serverCfg,
    });
    expect(await limitedPhone("GET", "/api/agenda")).toEqual(denied);

    const extension = makeRoute(fake, {
      auth: { ...pairedOwnerRead, scopes: ["client"] }, personalOwner: isAdminPairedPhone,
      composio: recording.composio, cfg: serverCfg,
    });
    expect(await extension("GET", "/api/agenda")).toEqual(denied);

    const script = makeRoute(fake, {
      auth: { ...pairedOwnerRead, session: { ...pairedOwnerRead.session, token: true } }, personalOwner: isAdminPairedPhone,
      composio: recording.composio, cfg: serverCfg,
    });
    expect(await script("GET", "/api/agenda")).toEqual(denied);

    const guest: RequestAuth = {
      kind: "session", via: "bearer", scopes: ["admin", "client"],
      session: {
        id: "guest", label: "guest", createdAt: 1_700_000_000_000, expiresAt: 1_800_000_000_000,
        scopes: ["admin", "client"], audience: "guest",
      } as never,
    };
    const guestCall = makeRoute(fake, {
      auth: guest, personalOwner: () => true, composio: recording.composio, cfg: serverCfg,
    });
    expect(await guestCall("GET", "/api/agenda")).toEqual(denied);

    const unaddressedTeam: RequestAuth = {
      kind: "session", via: "bearer", scopes: ["admin", "client"],
      session: {
        id: "team-device", label: "team phone", createdAt: 1_700_000_000_000, expiresAt: 1_800_000_000_000,
        scopes: ["admin", "client"], membershipAuthority: "team",
      } as never,
    };
    const teamDevice = makeRoute(fake, {
      auth: unaddressedTeam, personalOwner: () => true, composio: recording.composio, cfg: serverCfg,
    });
    expect(await teamDevice("GET", "/api/agenda")).toEqual(denied);

    const teamHost = teamConnectionsDouble({ team: { id: "team-1" }, settingsScope: async () => "team" });
    const loopbackOnTeam = makeRoute(fake, {
      auth: loopbackAuth(), teamConnections: teamHost, personalOwner: () => true,
      composio: recording.composio, cfg: serverCfg,
    });
    expect(await loopbackOnTeam("GET", "/api/agenda")).toEqual(denied);
    expect(recording.relayed).toHaveLength(0);

    const ownerPhone = makeRoute(fake, {
      auth: pairedOwnerRead, personalOwner: isAdminPairedPhone, composio: recording.composio, cfg: serverCfg,
    });
    const read = await ownerPhone("GET", "/api/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    const event = (read.body.events as Array<{ id: string }>)[0]!;
    expect(decodeAgendaId(event.id, "event")).toEqual({ kind: "event", actor: "owner", account: "acc-a", container: "me@example.test", item: "owner-event" });
    expect((read.body.tasks as Array<{ title: string }>).map((task) => task.title)).toEqual(["Owner task"]);
    const added = await ownerPhone("POST", "/api/agenda/tasks", { title: "From phone", listId: (read.body.taskLists as Array<{ id: string }>)[0]!.id });
    expect(added.status).toBe(201);
    expect(recording.relayed.every((one) => one.cfg === serverCfg && one.as === undefined)).toBe(true);
  });

  it("gives a team member only their own connection on the personal route and refuses team, tier and unknown scopes", async () => {
    const serverFake = await startFakeConnectedApps();
    const memberFake = await startFakeConnectedApps();
    fakes.push(serverFake, memberFake);
    serverFake.events = [{ id: "server-event", summary: "Server canary", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } }];
    serverFake.tasks = [{ id: "server-task", listId: "@default", title: "Server canary task", status: "needsAction" }];
    memberFake.events = [{ id: "member-event", summary: "Member event", start: { date: "2026-12-16" }, end: { date: "2026-12-17" } }];
    memberFake.taskLists = [{ id: "@default", title: "Member tasks" }];
    memberFake.tasks = [{ id: "member-task", listId: "@default", title: "Member task", status: "needsAction" }];

    const serverCfg = { name: "server" } as unknown as AppConfig;
    const memberCfg = { name: "member-project" } as unknown as AppConfig;
    const member = personKey({ id: "", email: "member-a@example.test" });
    const access: PersonAppsAccess = { composio: { apiKey: "member-key", userId: "member-user" } };
    const services: ServicesMap = {
      googlecalendar: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
      googletasks: { connected: true, accounts: [{ id: "acc-a", status: "ACTIVE" }] },
    };
    const recording = recordingComposio({
      services: (cfg, as) => {
        if (cfg !== memberCfg || as !== undefined) throw new Error("member personal read used another connection");
        return services;
      },
      relay: (cfg, payload, session, signal, as) => {
        if (cfg !== memberCfg || as !== undefined) throw new Error("member personal relay used another connection");
        return relayInto(memberFake)(payload, session, signal);
      },
    });
    const teamConnections = teamConnectionsDouble({
      personApps: ["googlecalendar", "googletasks"],
      appsAccess: (person) => (person === member ? access : null),
      via: () => [memberCfg, undefined],
    });
    const call = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"), teamConnections, composio: recording.composio, cfg: serverCfg,
    });
    const read = await call("GET", "/api/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "ready", canRead: true, canWrite: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    const actor = `person:${member}`;
    const event = (read.body.events as Array<{ id: string; title: string }>)[0]!;
    expect(event.title).toBe("Member event");
    expect(decodeAgendaId(event.id, "event")).toEqual({ kind: "event", actor, account: "acc-a", container: "me@example.test", item: "member-event" });
    expect((read.body.tasks as Array<{ title: string }>).map((task) => task.title)).toEqual(["Member task"]);
    expect(JSON.stringify(read.body)).not.toContain("canary");
    expect(serverFake.calls).toHaveLength(0);
    expect(recording.relayed.every((one) => one.cfg === memberCfg && one.as === undefined)).toBe(true);

    const calendarId = (read.body.calendars as Array<{ id: string }>)[0]!.id;
    const addedEvent = await call("POST", "/api/agenda/events", { title: "Member new", date: "2026-12-18", allDay: true, calendarId });
    expect(addedEvent.status).toBe(201);
    const editedEvent = await call("PATCH", `/api/agenda/events/${event.id}`, { title: "Member edited", date: "2026-12-16", allDay: true });
    expect(editedEvent.status).toBe(200);
    const taskId = (read.body.tasks as Array<{ id: string }>)[0]!.id;
    const completed = await call("PATCH", `/api/agenda/tasks/${taskId}`, { listId: (read.body.taskLists as Array<{ id: string }>)[0]!.id, status: "completed" });
    expect(completed.status).toBe(200);
    expect(serverFake.calls).toHaveLength(0);

    const relayedBefore = recording.relayed.length;
    const otherActor = `person:${personKey({ id: "", email: "member-b@example.test" })}`;
    expect(await call("PATCH", `/api/agenda/events/${encodeAgendaId({
      kind: "event", actor: otherActor, account: "acc-a", container: "primary", item: "member-event",
    })}`, { title: "Not yours", date: "2026-12-16", allDay: true })).toEqual({
      status: 400, body: { error: "That event id is not valid." },
    });
    expect(await call("POST", "/api/agenda/events", {
      title: "Not yours", date: "2026-12-18", allDay: true,
      calendarId: encodeAgendaId({ kind: "calendar", actor: otherActor, account: "acc-a", container: "primary" }),
    })).toEqual({ status: 400, body: { error: "That calendar is not valid." } });
    expect(recording.relayed.length).toBe(relayedBefore);

    let configuredCalls = 0;
    let relayCalls = 0;
    const nothing = recordingComposio({
      services: () => { throw new Error("no inventory expected"); },
      relay: () => { relayCalls += 1; throw new Error("no relay expected"); },
    });
    nothing.composio.configured = () => { configuredCalls += 1; return true; };
    const teamScoped = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections: teamConnectionsDouble({ settingsScope: async () => "team" }),
      composio: nothing.composio, cfg: serverCfg,
    });
    const teamRead = await teamScoped("GET", "/api/agenda");
    expect(teamRead.status).toBe(200);
    expect(teamRead.body.sources).toMatchObject({
      googlecalendar: { state: "unavailable", canRead: false, canWrite: false },
      googletasks: { state: "unavailable", canRead: false, canWrite: false },
    });
    expect((teamRead.body.sources as Record<string, { message?: string }>).googlecalendar?.message).toMatch(/connected for the whole team/);
    expect(await teamScoped("POST", "/api/agenda/events", { title: "Nope", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 403, body: { code: "unavailable", source: "googlecalendar" },
    });
    expect(configuredCalls).toBe(0);

    const tiered = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections: teamConnectionsDouble({
        personApps: ["googlecalendar", "googletasks"],
        appsAccess: () => access, via: () => [memberCfg, undefined],
        tierRefusal: () => "Google Calendar isn't available to your role at this team.",
      }),
      composio: nothing.composio, cfg: serverCfg,
    });
    const tierRead = await tiered("GET", "/api/agenda");
    expect(tierRead.body.sources).toMatchObject({
      googlecalendar: { state: "unavailable", canWrite: false },
      googletasks: { state: "unavailable", canWrite: false },
    });
    expect(await tiered("POST", "/api/agenda/tasks", { title: "Nope" })).toMatchObject({
      status: 403, body: { code: "unavailable", source: "googletasks" },
    });
    expect(configuredCalls).toBe(0);

    const missingAccess = makeRoute(memberFake, {
      auth: sessionAuth("member-b@example.test"),
      teamConnections: teamConnectionsDouble({ personApps: ["googlecalendar", "googletasks"], appsAccess: () => null }),
      composio: nothing.composio, cfg: serverCfg,
    });
    const missingRead = await missingAccess("GET", "/api/agenda");
    expect(missingRead.body.sources).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false },
      googletasks: { state: "needs_connection", canRead: false },
    });
    expect(configuredCalls).toBe(0);

    const unknownScope = makeRoute(memberFake, {
      auth: sessionAuth("member-a@example.test"),
      teamConnections: teamConnectionsDouble({ settingsScope: async () => null }),
      composio: nothing.composio, cfg: serverCfg,
    });
    expect((await unknownScope("GET", "/api/agenda")).body.sources).toMatchObject({
      googlecalendar: { state: "error", retryable: true },
      googletasks: { state: "error", retryable: true },
    });
    expect(await unknownScope("POST", "/api/agenda/tasks", { title: "Nope" })).toMatchObject({
      status: 502, body: { code: "error", source: "googletasks" },
    });
    expect(configuredCalls).toBe(0);
    expect(relayCalls).toBe(0);
    expect(serverFake.calls).toHaveLength(0);
  });

  it("reports each app's own state for the personal route and preserves provider and app guards", async () => {
    const fake = await startFakeConnectedApps();
    fakes.push(fake);
    const unconfigured = makeRoute(fake, {
      auth: loopbackAuth(),
      composio: {
        configured: () => false,
        connectedServices: async () => { throw new Error("no inventory expected"); },
        relayMcp: async () => { throw new Error("no relay expected"); },
      },
    });
    const off = await unconfigured("GET", "/api/agenda");
    expect(off.status).toBe(200);
    expect(off.body.sources).toEqual({
      googlecalendar: { state: "not_configured", canRead: false, canWrite: false, retryable: false, message: "Connected apps are not set up on this computer." },
      googletasks: { state: "not_configured", canRead: false, canWrite: false, retryable: false, message: "Connected apps are not set up on this computer." },
    });
    expect(await unconfigured("POST", "/api/agenda/events", { title: "No", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 503, body: { code: "not_configured", source: "googlecalendar" },
    });

    fake.tasks = [{ id: "t1", listId: "@default", title: "Still here", status: "needsAction" }];
    const partial = makeRoute(fake, {
      auth: loopbackAuth(),
      composio: {
        configured: () => true,
        connectedServices: async () => ({
          googlecalendar: { connected: false, pending: true },
          googletasks: { connected: true, accounts: [{ id: "acc-t", status: "ACTIVE" }] },
        }),
        relayMcp: (_cfg, payload, session, _beforeSend, signal) =>
          relayTo(fake)("googletasks", payload, session, signal ?? AbortSignal.timeout(5000)),
      },
    });
    const read = await partial("GET", "/api/agenda?from=2026-12-16&to=2026-12-22");
    expect(read.status).toBe(200);
    expect(read.body.sources).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false, canWrite: false, retryable: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
    expect((read.body.sources as Record<string, { message?: string }>).googlecalendar?.message).toMatch(/Finish connecting Google Calendar on the computer/);
    expect((read.body.tasks as Array<{ title: string }>).map((task) => task.title)).toEqual(["Still here"]);
    expect(await partial("POST", "/api/agenda/events", { title: "No", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 409, body: { code: "needs_connection", source: "googlecalendar" },
    });

    const failed = makeRoute(fake, {
      auth: loopbackAuth(),
      composio: {
        configured: () => true,
        connectedServices: async () => { throw new Error("inventory down"); },
        relayMcp: async () => { throw new Error("no relay expected"); },
      },
    });
    const down = await failed("GET", "/api/agenda");
    expect(down.body.sources).toMatchObject({
      googlecalendar: { state: "error", retryable: true, message: "Couldn't check connected apps. Try again." },
      googletasks: { state: "error", retryable: true, message: "Couldn't check connected apps. Try again." },
    });
    expect(await failed("POST", "/api/agenda/tasks", { title: "No" })).toMatchObject({
      status: 502, body: { code: "error", source: "googletasks", retryable: true },
    });

    const refused = makeRoute(fake, { auth: loopbackAuth(), appRefusal: "Connected apps are switched off by your organization." });
    const refusedRead = await refused("GET", "/api/agenda");
    expect(refusedRead.body.sources).toMatchObject({
      googlecalendar: { state: "unavailable", canRead: false, canWrite: false, message: "Connected apps are switched off by your organization." },
      googletasks: { state: "unavailable", canRead: false, canWrite: false, message: "Connected apps are switched off by your organization." },
    });
    expect(await refused("POST", "/api/agenda/events", { title: "No", date: "2026-12-16", allDay: true })).toMatchObject({
      status: 403, body: { code: "unavailable", source: "googlecalendar" },
    });

    const noAccounts = makeRoute(fake, {
      auth: loopbackAuth(),
      composio: {
        configured: () => true,
        connectedServices: async () => ({
          googlecalendar: { connected: true, accounts: [{ id: "acc-1", status: "EXPIRED" }] },
          googletasks: { connected: true, accounts: [] },
        }),
        relayMcp: (_cfg, payload, session, _beforeSend, signal) =>
          relayTo(fake)("googletasks", payload, session, signal ?? AbortSignal.timeout(5000)),
      },
    });
    expect((await noAccounts("GET", "/api/agenda")).body.sources).toMatchObject({
      googlecalendar: { state: "needs_connection", canRead: false, retryable: true },
      googletasks: { state: "ready", canRead: true, canWrite: true },
    });
  });
});
