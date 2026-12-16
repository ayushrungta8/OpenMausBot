// The bot-scoped Tasks agenda: one narrow read of a day's or week's Google Calendar events and Google Tasks, and the
// mutations the phone's add/edit sheets perform. Every request checks the bot is visible to the viewer, that writes
// come from someone who may edit it, and that the bot's own connected-app switch, account limit, scopes and tool grants
// allow the exact read or write. Each app reports its own state so one unavailable app never hides the other.
import type { AppConfig } from "../config.ts";
import type { RequestAuth } from "../request-auth.ts";
import type { Store } from "../store.ts";
import { accountLimit, connectorAccessDecision } from "../../shared/connector-scopes.ts";
import { canUseMcpServer } from "../../shared/tool-scope.ts";
import { evaluateConnectorTools } from "../connector-verdict.ts";
import {
  addDays, AGENDA_APPS, AGENDA_TOOLS, AGENDA_WRITE_SLUGS, createAgendaCalls, isDateText, isSignedOutAgendaError,
  isTimeZone, startOfDayMs, todayIn, validateEventInput, validateTaskInput, type AgendaApp, type AgendaCalendar, type AgendaEvent,
  type AgendaSourceState, type AgendaSourceStatus, type AgendaTask, type AgendaTaskList,
} from "../agenda.ts";
import { decodeAgendaId as decodeAgendaSourceId, encodeAgendaId as encodeAgendaSourceId } from "../agenda-ids.ts";
import type { BrokerAccess, PersonAppsAccess } from "../team-connections.ts";
import { sessionPerson } from "./team-connections.ts";
import { PASS, type RouteContext, type RouteHandler } from "./table.ts";

const APP_LABEL: Record<AgendaApp, string> = { googlecalendar: "Google Calendar", googletasks: "Google Tasks" };
const READ_TOOLS: Record<AgendaApp, readonly string[]> = {
  googlecalendar: [AGENDA_TOOLS.googlecalendar.listCalendars, AGENDA_TOOLS.googlecalendar.listEvents],
  googletasks: [AGENDA_TOOLS.googletasks.listTaskLists, AGENDA_TOOLS.googletasks.listTasks],
};
const MAX_RANGE_DAYS = 42;

interface AgendaServiceState {
  connected: boolean;
  pending?: boolean;
  accounts?: ReadonlyArray<{ id: string; status: string; alias?: string }>;
}

export interface AgendaTeamConnections {
  /** A Team Cloud host carries its team, including null off a team; used to keep personal-owner access off a team. */
  team?: unknown | null;
  personApps(): readonly string[];
  settingsScope(app: string): Promise<"team" | "person" | null>;
  people: { appsAccess(person: string): PersonAppsAccess | null };
  via(access: PersonAppsAccess): [AppConfig, BrokerAccess | undefined];
  tierRefusal?(person: string, slugs: readonly string[]): string | null;
  tierAllows?(person: string, slug: string): boolean;
}

export interface AgendaRouteDeps {
  store: Pick<Store, "bot">;
  visibleFor(auth: RequestAuth): { bot(id: string): boolean };
  levelOf(auth: RequestAuth, botId: string): string;
  composio: {
    configured(cfg: AppConfig): boolean;
    connectedServices(cfg: AppConfig, as?: BrokerAccess): Promise<Record<string, AgendaServiceState>>;
    relayMcp(
      cfg: AppConfig, payload: never, transportSessionId?: string, beforeSend?: undefined, signal?: AbortSignal, as?: BrokerAccess,
    ): Promise<{ status: number; bytes: Uint8Array; transportSessionId?: string }>;
  };
  cfg(): AppConfig;
  timeZone(): string;
  appRefusal?(slug: string): string | null;
  teamConnections?: AgendaTeamConnections;
  /** Whether this request is from the one owner of a personal server: the owner's desktop, a paired admin phone or, on a
   * personal Cloud, its owner session. Must never be true for a team Cloud, shared workspace, guest or client-only device. */
  personalOwner?(auth: RequestAuth): boolean;
}

type AccessOk = { ok: true; account?: string };
type AccessFail = { ok: false; state: AgendaSourceState; message: string };
type Access = AccessOk | AccessFail;

interface SourcePlan {
  status: AgendaSourceStatus;
  read: Access;
  write: Access;
  connection?: ConnectionSource;
}

interface ConnectionSource {
  kind: "team" | "person";
  cfg: AppConfig;
  as?: BrokerAccess;
  sourceKey: string;
}

type ResolvedConnection = { ok: true; connection: ConnectionSource } | { ok: false; plan: SourcePlan };

type PersonalActor = { kind: "owner"; key: "owner" } | { kind: "person"; person: string; email: string; key: string };

interface PersonalConnection {
  kind: "owner" | "person";
  cfg: AppConfig;
  as?: BrokerAccess;
}

interface PersonalPlan {
  status: AgendaSourceStatus;
  connection?: PersonalConnection;
  accounts: Array<string | null>;
}

const statusOf = (state: AgendaSourceState, message?: string, extra: Partial<AgendaSourceStatus> = {}): AgendaSourceStatus => ({
  state,
  canRead: state === "ready" || state === "read_only",
  canWrite: state === "ready",
  retryable: state === "error" || state === "needs_connection",
  ...(message ? { message } : {}),
  ...extra,
});

function failureStatus(state: AgendaSourceState, message: string): AgendaSourceStatus {
  return { state, canRead: false, canWrite: false, retryable: state === "error" || state === "needs_connection", message };
}

function viewerReadOnlyStatus(status: AgendaSourceStatus, app: AgendaApp): AgendaSourceStatus {
  if (status.state === "ready") {
    return {
      ...status,
      state: "read_only",
      canRead: true,
      canWrite: false,
      retryable: false,
      message: `${APP_LABEL[app]} is read-only for you on this bot. Ask someone who can edit this bot to make changes.`,
    };
  }
  return status.canWrite ? { ...status, canWrite: false } : status;
}

function refusedPlan(state: AgendaSourceState, message: string): SourcePlan {
  const access: Access = { ok: false, state, message };
  return { status: failureStatus(state, message), read: access, write: access };
}

function errorStatus(error: unknown, fallback: string, personal = false): AgendaSourceStatus {
  const message = error instanceof Error ? error.message : String(error);
  const signedOut = (error as { signedOut?: unknown })?.signedOut === true || isSignedOutAgendaError(message);
  const where = personal ? "on your team's page in MausBot Cloud" : "on the computer";
  return signedOut
    ? failureStatus("needs_connection", `${fallback} needs to be reconnected ${where}. ${message}`.trim())
    : { state: "error", canRead: false, canWrite: false, retryable: true, message: message || fallback };
}

function planSource(
  deps: AgendaRouteDeps,
  bot: NonNullable<ReturnType<Store["bot"]>>,
  app: AgendaApp,
  services: Record<string, AgendaServiceState> | null,
  connection: ConnectionSource,
): SourcePlan {
  const label = APP_LABEL[app];
  const personal = connection.kind === "person";
  const refuse = (state: AgendaSourceState, message: string): SourcePlan => refusedPlan(state, message);
  if (!deps.composio.configured(connection.cfg)) {
    return refuse(
      "not_configured",
      personal ? "Connected apps are not set up for your account on this team." : "Connected apps are not set up on this computer.",
    );
  }
  const policy = deps.appRefusal?.(app);
  if (policy) return refuse("unavailable", policy);
  if (bot.composio === false || !canUseMcpServer(bot.toolScope, "composio")) {
    return refuse("unavailable", `${label} is off for this bot. Turn connected apps on for it on the computer.`);
  }
  const service = services?.[app];
  if (!service || !service.connected) {
    return refuse(
      "needs_connection",
      service?.pending
        ? (personal
          ? `Finish connecting your own ${label} on your team's page in MausBot Cloud.`
          : `Finish connecting ${label} on the computer.`)
        : (personal
          ? `Connect your own ${label} on your team's page in MausBot Cloud to see it here.`
          : `Connect ${label} on the computer to see it here.`),
    );
  }
  const accounts = service.accounts ?? [];
  const active = accounts.filter((one) => /^active$/i.test(one.status)).map((one) => one.id);
  if (accounts.length > 0 && active.length === 0) {
    return refuse(
      "needs_connection",
      personal
        ? `Reconnect your own ${label} on your team's page in MausBot Cloud to use it here.`
        : `Reconnect ${label} on the computer to use it here.`,
    );
  }
  const allowed = accountLimit(bot.connectorScopes, app);
  let account: string | undefined;
  if (allowed) {
    const match = active.find((id) => allowed.includes(id));
    if (active.length > 0 && !match) {
      return refuse(
        "needs_connection",
        personal
          ? `The ${label} account this bot may use is not connected on your own connection.`
          : `The ${label} account this bot may use is not connected on the computer.`,
      );
    }
    account = match ?? allowed[0];
  } else if (active.length > 1) {
    account = active[0];
  }

  const readScope = connectorAccessDecision(bot.connectorScopes, READ_TOOLS[app].map((slug) => ({ slug, ...(account ? { account } : {}) })), [app]);
  if (!readScope.ok) {
    const message = readScope.reason === "account"
      ? `${label} is limited to an account this bot may not use.`
      : `${label} is off for this bot. Allow it in the bot's Apps settings on the computer.`;
    return refuse("unavailable", message);
  }
  const readGrant = evaluateConnectorTools([...READ_TOOLS[app]], bot.connectorTools as never, [app]);
  if (!readGrant.allowed) {
    return refuse("unavailable", `This bot is not allowed to read ${label}. Allow its tools in the bot's Apps settings on the computer.`);
  }
  const read: Access = { ok: true, ...(account ? { account } : {}) };
  const readOnlyMessage = `${label} is read-only for this bot. Change its access in the bot's Apps settings on the computer to make changes from here.`;

  const writeSlugs = AGENDA_WRITE_SLUGS[app];
  const writeScope = connectorAccessDecision(
    bot.connectorScopes, writeSlugs.map((slug) => ({ slug, ...(account ? { account } : {}) })), [app],
  );
  if (!writeScope.ok) {
    if (writeScope.reason === "write") {
      return {
        status: statusOf("read_only", readOnlyMessage),
        read,
        write: { ok: false, state: "read_only", message: readOnlyMessage },
      };
    }
    const message = `${label} cannot be changed by this bot. Allow its tools for writing in the bot's Apps settings on the computer.`;
    return {
      status: { state: "read_only", canRead: true, canWrite: false, retryable: false, message },
      read,
      write: { ok: false, state: "unavailable", message },
    };
  }
  const writeGrant = evaluateConnectorTools([...writeSlugs], bot.connectorTools as never, [app]);
  if (!writeGrant.allowed) {
    return {
      status: statusOf("read_only", readOnlyMessage),
      read,
      write: { ok: false, state: "read_only", message: readOnlyMessage },
    };
  }
  return {
    status: statusOf("ready"),
    read,
    write: { ok: true, ...(account ? { account } : {}) },
  };
}

function mutationErrorStatus(state: AgendaSourceState): number {
  switch (state) {
    case "not_configured": return 503;
    case "needs_connection": return 409;
    case "unavailable":
    case "read_only": return 403;
    case "error": return 502;
    default: return 409;
  }
}

function decodeAgendaId(raw: string, label: "event" | "task"): { ok: true; id: string } | { ok: false; error: string } {
  let id: string;
  try {
    id = decodeURIComponent(raw);
  } catch {
    return { ok: false, error: `That ${label} id is not valid.` };
  }
  if (!id.trim() || id.includes("/")) return { ok: false, error: `That ${label} id is not valid.` };
  return { ok: true, id };
}

function parseRange(url: URL, timeZone: string): { ok: true; from: string; to: string; fromMs: number; toMs: number } | { ok: false; error: string } {
  const today = todayIn(timeZone);
  const from = url.searchParams.get("from") ?? today;
  if (!isDateText(from)) return { ok: false, error: "Choose a valid date range." };
  const to = url.searchParams.get("to") ?? addDays(from, 6);
  if (!isDateText(to)) return { ok: false, error: "Choose a valid date range." };
  if (to < from) return { ok: false, error: "The end date must be on or after the start date." };
  if (to > addDays(from, MAX_RANGE_DAYS - 1)) return { ok: false, error: `Choose a range of at most ${MAX_RANGE_DAYS} days.` };
  const fromMs = startOfDayMs(from, timeZone);
  const toMs = startOfDayMs(addDays(to, 1), timeZone);
  return { ok: true, from, to, fromMs, toMs };
}

export function createAgendaRoutes(deps: AgendaRouteDeps): RouteHandler {
  async function resolveConnection(auth: RequestAuth, app: AgendaApp): Promise<ResolvedConnection> {
    const label = APP_LABEL[app];
    const teamConnections = deps.teamConnections;
    if (!teamConnections) {
      return { ok: true, connection: { kind: "team", cfg: deps.cfg(), sourceKey: "team" } };
    }
    let scope: "team" | "person" | null;
    try {
      scope = teamConnections.personApps().includes(app) ? "person" : await teamConnections.settingsScope(app);
    } catch {
      scope = null;
    }
    if (scope !== "team" && scope !== "person") {
      return { ok: false, plan: refusedPlan("error", `Couldn't check who connects ${label}. Try again.`) };
    }
    if (scope === "team") {
      return { ok: true, connection: { kind: "team", cfg: deps.cfg(), sourceKey: "team" } };
    }
    const member = sessionPerson(auth);
    if (!member) {
      return {
        ok: false,
        plan: refusedPlan("unavailable", `${label} is each person's own on this team. Sign in as a team member to use your own ${label}.`),
      };
    }
    const tierRefusal = teamConnections.tierRefusal?.(member.person, [app])
      ?? (teamConnections.tierAllows && !teamConnections.tierAllows(member.person, app)
        ? `${label} isn't available to your role at this team. Ask an admin if you need it.`
        : null);
    if (tierRefusal) return { ok: false, plan: refusedPlan("unavailable", tierRefusal) };
    const access = teamConnections.people.appsAccess(member.person);
    if (!access) {
      return {
        ok: false,
        plan: refusedPlan("needs_connection", `Connect your own ${label} on your team's page in MausBot Cloud to see it here.`),
      };
    }
    const [cfg, as] = teamConnections.via(access);
    return {
      ok: true,
      connection: { kind: "person", cfg, ...(as ? { as } : {}), sourceKey: `person:${member.person}` },
    };
  }

  async function plansFor(bot: NonNullable<ReturnType<Store["bot"]>>, auth: RequestAuth): Promise<Record<AgendaApp, SourcePlan>> {
    const plans = {} as Record<AgendaApp, SourcePlan>;
    const failedMessage = "Couldn't check connected apps. Try again.";
    const loaded = new Map<string, Promise<Record<string, AgendaServiceState> | null>>();
    const servicesFor = async (connection: ConnectionSource) => {
      if (!deps.composio.configured(connection.cfg)) return { ok: true as const, services: null };
      let pending = loaded.get(connection.sourceKey);
      if (!pending) {
        pending = deps.composio.connectedServices(connection.cfg, connection.as).catch(() => null);
        loaded.set(connection.sourceKey, pending);
      }
      const services = await pending;
      return services ? { ok: true as const, services } : { ok: false as const };
    };
    for (const app of AGENDA_APPS) {
      const resolved = await resolveConnection(auth, app);
      if (!resolved.ok) {
        plans[app] = resolved.plan;
        continue;
      }
      const loadedServices = await servicesFor(resolved.connection);
      if (!loadedServices.ok) {
        plans[app] = refusedPlan("error", failedMessage);
        continue;
      }
      const plan = planSource(deps, bot, app, loadedServices.services, resolved.connection);
      plan.connection = resolved.connection;
      plans[app] = plan;
    }
    return plans;
  }

  async function authorizeBot(auth: RequestAuth, botId: string, write: boolean) {
    const bot = deps.store.bot(botId);
    if (!bot || !deps.visibleFor(auth).bot(botId)) return { ok: false as const, status: 404, body: { error: "no such bot" } };
    const level = deps.levelOf(auth, botId);
    if (level === "none" || (write && level !== "edit")) {
      return { ok: false as const, status: 403, body: { error: write ? "You do not have permission to change this bot's calendar or tasks." : "You do not have permission to view this bot's calendar or tasks." } };
    }
    return { ok: true as const, bot, level };
  }

  function callsFor(plans: Record<AgendaApp, SourcePlan>) {
    const accounts: Partial<Record<AgendaApp, string>> = {};
    for (const app of AGENDA_APPS) {
      const account = plans[app].write.ok ? plans[app].write.account : plans[app].read.ok ? plans[app].read.account : undefined;
      if (account) accounts[app] = account;
    }
    return createAgendaCalls({
      accounts,
      relay: (app, payload, session, signal) => {
        const connection = plans[app].connection;
        if (!connection) return Promise.reject(new Error(`${APP_LABEL[app]} has no connection.`));
        return deps.composio.relayMcp(connection.cfg, payload as never, session, undefined, signal, connection.as);
      },
    });
  }

  function personalActor(auth: RequestAuth): PersonalActor | null {
    const member = sessionPerson(auth);
    if (member) return { kind: "person", person: member.person, email: member.email, key: `person:${member.person}` };
    if (auth.kind === "session" && (
      !auth.scopes.includes("admin") || auth.session.token
      || auth.session.membershipAuthority === "team" || auth.session.audience === "guest"
    )) return null;
    const host = deps.teamConnections;
    const team = host && "team" in host ? host.team : undefined;
    if (team) return null;
    if (auth.kind === "loopback" && (auth.trust === "service" || !auth.scopes.includes("admin"))) return null;
    let owner = false;
    try {
      owner = deps.personalOwner
        ? deps.personalOwner(auth) === true
        : auth.kind === "loopback" && auth.trust !== "service" && auth.scopes.includes("admin");
    } catch {
      owner = false;
    }
    return owner ? { kind: "owner", key: "owner" } : null;
  }

  async function personalPlans(actor: PersonalActor): Promise<Record<AgendaApp, PersonalPlan>> {
    const plans = {} as Record<AgendaApp, PersonalPlan>;
    const failedMessage = "Couldn't check connected apps. Try again.";
    const loaded = new Map<string, Promise<Record<string, AgendaServiceState> | null>>();
    const refuse = (state: AgendaSourceState, message: string): PersonalPlan => ({ status: failureStatus(state, message), accounts: [] });
    for (const app of AGENDA_APPS) {
      const label = APP_LABEL[app];
      const personal = actor.kind === "person";
      let connection: PersonalConnection;
      if (actor.kind === "owner") {
        connection = { kind: "owner", cfg: deps.cfg() };
      } else {
        const teamConnections = deps.teamConnections;
        if (!teamConnections) {
          plans[app] = refuse("unavailable", `Sign in as a team member to use your own ${label}.`);
          continue;
        }
        let scope: "team" | "person" | null;
        try {
          scope = teamConnections.personApps().includes(app) ? "person" : await teamConnections.settingsScope(app);
        } catch {
          scope = null;
        }
        if (scope !== "team" && scope !== "person") {
          plans[app] = refuse("error", `Couldn't check who connects ${label}. Try again.`);
          continue;
        }
        if (scope === "team") {
          plans[app] = refuse("unavailable", `${label} is connected for the whole team here, not as your own.`);
          continue;
        }
        const tierRefusal = teamConnections.tierRefusal?.(actor.person, [app])
          ?? (teamConnections.tierAllows && !teamConnections.tierAllows(actor.person, app)
            ? `${label} isn't available to your role at this team. Ask an admin if you need it.`
            : null);
        if (tierRefusal) {
          plans[app] = refuse("unavailable", tierRefusal);
          continue;
        }
        const access = teamConnections.people.appsAccess(actor.person);
        if (!access) {
          plans[app] = refuse("needs_connection", `Connect your own ${label} on your team's page in MausBot Cloud to see it here.`);
          continue;
        }
        const [cfg, as] = teamConnections.via(access);
        connection = { kind: "person", cfg, ...(as ? { as } : {}) };
      }
      if (!deps.composio.configured(connection.cfg)) {
        plans[app] = refuse(
          "not_configured",
          personal ? "Connected apps are not set up for your account on this team." : "Connected apps are not set up on this computer.",
        );
        continue;
      }
      const policy = deps.appRefusal?.(app);
      if (policy) {
        plans[app] = refuse("unavailable", policy);
        continue;
      }
      let pending = loaded.get(actor.key);
      if (!pending) {
        pending = deps.composio.connectedServices(connection.cfg, connection.as).catch(() => null);
        loaded.set(actor.key, pending);
      }
      const services = await pending;
      if (!services) {
        plans[app] = refuse("error", failedMessage);
        continue;
      }
      const service = services[app];
      if (!service || !service.connected) {
        plans[app] = refuse(
          "needs_connection",
          service?.pending
            ? (personal
              ? `Finish connecting your own ${label} on your team's page in MausBot Cloud.`
              : `Finish connecting ${label} on the computer.`)
            : (personal
              ? `Connect your own ${label} on your team's page in MausBot Cloud to see it here.`
              : `Connect ${label} on the computer to see it here.`),
        );
        continue;
      }
      const accounts = service.accounts ?? [];
      const active = [...new Set(accounts.filter((one) => typeof one?.id === "string" && one.id && /^active$/i.test(one.status)).map((one) => one.id))];
      if (accounts.length > 0 && active.length === 0) {
        plans[app] = refuse(
          "needs_connection",
          personal
            ? `Reconnect your own ${label} on your team's page in MausBot Cloud to use it here.`
            : `Reconnect ${label} on the computer to use it here.`,
        );
        continue;
      }
      plans[app] = { status: statusOf("ready"), connection, accounts: active.length ? active : [null] };
    }
    return plans;
  }

  function personalCalls(app: AgendaApp, connection: PersonalConnection, account: string | null) {
    const accounts: Partial<Record<AgendaApp, string>> = account ? { [app]: account } : {};
    return createAgendaCalls({
      accounts,
      relay: (calledApp, payload, session, signal) => {
        if (calledApp !== app) return Promise.reject(new Error(`${APP_LABEL[calledApp]} has no connection.`));
        return deps.composio.relayMcp(connection.cfg, payload as never, session, undefined, signal, connection.as);
      },
    });
  }

  const personalCalendarId = (actor: PersonalActor, account: string | null, raw: string): string =>
    encodeAgendaSourceId({ kind: "calendar", actor: actor.key, account, container: raw });
  const personalTaskListId = (actor: PersonalActor, account: string | null, raw: string): string =>
    encodeAgendaSourceId({ kind: "taskList", actor: actor.key, account, container: raw });

  function personalEventWire(actor: PersonalActor, account: string | null, rawCalendarId: string, event: AgendaEvent): AgendaEvent {
    return {
      ...event,
      id: encodeAgendaSourceId({ kind: "event", actor: actor.key, account, container: rawCalendarId, item: event.id }),
      calendarId: personalCalendarId(actor, account, rawCalendarId),
    };
  }

  function personalTaskWire(actor: PersonalActor, account: string | null, rawListId: string, task: AgendaTask): AgendaTask {
    return {
      ...task,
      id: encodeAgendaSourceId({ kind: "task", actor: actor.key, account, container: rawListId, item: task.id }),
      listId: personalTaskListId(actor, account, rawListId),
    };
  }

  type PersonalChoice = { kind: "default" } | { kind: "invalid" } | { kind: "source"; account: string | null; container: string };

  function personalChoice(value: unknown, kind: "calendar" | "taskList", actor: PersonalActor): PersonalChoice {
    if (typeof value !== "string" || !value.trim()) return { kind: "default" };
    const source = decodeAgendaSourceId(value.trim(), kind);
    if (!source || source.actor !== actor.key) return { kind: "invalid" };
    return { kind: "source", account: source.account, container: source.container };
  }

  function personalPathId(
    raw: string, label: "event" | "task", kind: "event" | "task", actor: PersonalActor,
  ): { account: string | null; container: string; item: string } | null {
    const decoded = decodeAgendaId(raw, label);
    if (!decoded.ok) return null;
    const source = decodeAgendaSourceId(decoded.id, kind);
    if (!source || source.actor !== actor.key || !source.item) return null;
    return { account: source.account, container: source.container, item: source.item };
  }

  async function personalRead(
    actor: PersonalActor, url: URL, timeZone: string, res: Parameters<RouteContext["json"]>[0], json: RouteContext["json"],
  ) {
    const range = parseRange(url, timeZone);
    if (!range.ok) return json(res, 400, { error: range.error });
    const plans = await personalPlans(actor);
    const calendars: Array<{ id: string; name: string; primary: boolean; writable: boolean; owned: boolean }> = [];
    const events: AgendaEvent[] = [];
    const taskLists: AgendaTaskList[] = [];
    const tasks: AgendaTask[] = [];
    const truncated = new Set<AgendaApp>();

    async function readAccounts(app: AgendaApp, read: (account: string | null, calls: ReturnType<typeof personalCalls>) => Promise<void>) {
      const plan = plans[app];
      if (!plan.connection) return;
      let succeeded = false;
      let failure: AgendaSourceStatus | undefined;
      for (const account of plan.accounts) {
        const calls = personalCalls(app, plan.connection, account);
        try {
          await read(account, calls);
          succeeded = true;
        } catch (error) {
          failure ??= errorStatus(error, `Couldn't read ${APP_LABEL[app]}.`, actor.kind === "person");
        }
        for (const source of calls.truncatedSources()) truncated.add(source);
      }
      if (!failure) return;
      if (succeeded) truncated.add(app);
      else plan.status = failure;
    }

    await readAccounts("googlecalendar", async (account, calls) => {
      const listed = await calls.calendars();
      const list = listed.length ? listed : [{
        id: "primary", name: "Primary", primary: true, owned: true, readable: true, writable: true,
      }];
      const accountEvents: AgendaEvent[] = [];
      for (const raw of list) {
        if (!raw.readable) continue;
        const read = await calls.events(raw, range.fromMs, range.toMs);
        accountEvents.push(...read.map((event) => personalEventWire(actor, account, raw.id, event)));
      }
      calendars.push(...list.map((raw) => ({
        id: personalCalendarId(actor, account, raw.id), name: raw.name, primary: raw.primary,
        writable: raw.writable, owned: raw.owned,
      })));
      events.push(...accountEvents);
    });
    events.sort((a, b) => a.startMs - b.startMs || a.title.localeCompare(b.title));

    await readAccounts("googletasks", async (account, calls) => {
      const listed = await calls.taskLists();
      const lists = listed.length ? listed : [{ id: "@default", title: "Tasks" }];
      const accountTasks: AgendaTask[] = [];
      for (const raw of lists) {
        const read = await calls.tasks(raw.id);
        accountTasks.push(...read.map((task) => personalTaskWire(actor, account, raw.id, task)));
      }
      taskLists.push(...lists.map((raw) => ({ id: personalTaskListId(actor, account, raw.id), title: raw.title })));
      tasks.push(...accountTasks);
    });

    return json(res, 200, {
      timeZone,
      from: range.from,
      to: range.to,
      sources: {
        googlecalendar: plans.googlecalendar.status,
        googletasks: plans.googletasks.status,
      },
      calendars,
      events,
      taskLists,
      tasks,
      truncatedSources: AGENDA_APPS.filter((app) => truncated.has(app)),
    });
  }

  return async ({ req, res, url, path, method, auth, json, readBody }: RouteContext) => {
    const timeZone = isTimeZone(deps.timeZone()) ? deps.timeZone() : "UTC";
    const personalBase = path.match(/^\/api\/agenda(?:\/(.+))?$/);
    if (personalBase) {
      const rest = personalBase[1] ?? "";
      const eventMatch = rest.match(/^events(?:\/([^/]+))?$/);
      const taskMatch = rest.match(/^tasks(?:\/([^/]+))?$/);
      const supported = (rest === "" && method === "GET")
        || Boolean(eventMatch && ((method === "POST" && !eventMatch[1]) || (method === "PATCH" && eventMatch[1])))
        || Boolean(taskMatch && ((method === "POST" && !taskMatch[1]) || (method === "PATCH" && taskMatch[1])));
      if (!supported) return PASS;
      const actor = personalActor(auth);
      if (!actor) return json(res, 403, { error: "You do not have permission to use this agenda." });
      if (rest === "" && method === "GET") return personalRead(actor, url, timeZone, res, json);

      if (eventMatch && method === "POST" && !eventMatch[1]) {
        const body = await readBody(req);
        const item = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : undefined;
        const choice = personalChoice(item?.calendarId, "calendar", actor);
        if (choice.kind === "invalid") return json(res, 400, { error: "That calendar is not valid." });
        const bodyForValidation = item && choice.kind === "source" ? { ...item, calendarId: choice.container } : item;
        const validated = validateEventInput(bodyForValidation, timeZone);
        if (!validated.ok) return json(res, 400, { error: validated.error });
        const plans = await personalPlans(actor);
        const plan = plans.googlecalendar;
        if (plan.status.state !== "ready" || !plan.connection) {
          return json(res, mutationErrorStatus(plan.status.state), {
            error: plan.status.message ?? "Google Calendar is not available.",
            code: plan.status.state,
            source: "googlecalendar",
            retryable: plan.status.retryable,
          });
        }
        const account = choice.kind === "source" ? choice.account : plan.accounts[0] ?? null;
        const rawCalendarId = choice.kind === "source" ? choice.container : "primary";
        if (!plan.accounts.some((one) => one === account)) return json(res, 400, { error: "That calendar is not valid." });
        try {
          const event = await personalCalls("googlecalendar", plan.connection, account).createEvent({ ...validated.input, calendarId: rawCalendarId }, timeZone);
          return json(res, 201, { event: personalEventWire(actor, account, rawCalendarId, event) });
        } catch (error) {
          const status = errorStatus(error, "Couldn't add the event.", actor.kind === "person");
          return json(res, mutationErrorStatus(status.state), {
            error: status.message, code: status.state, source: "googlecalendar", retryable: status.retryable,
          });
        }
      }

      if (eventMatch && method === "PATCH" && eventMatch[1]) {
        const pathId = personalPathId(eventMatch[1], "event", "event", actor);
        if (!pathId) return json(res, 400, { error: "That event id is not valid." });
        const body = await readBody(req);
        const item = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : undefined;
        const choice = personalChoice(item?.calendarId, "calendar", actor);
        if (choice.kind === "invalid") return json(res, 400, { error: "That calendar is not valid." });
        if (choice.kind === "source" && (choice.account !== pathId.account || choice.container !== pathId.container)) {
          return json(res, 400, { error: "That event belongs to another calendar." });
        }
        const rawCalendarId = pathId.container;
        const bodyForValidation = item ? { ...item, calendarId: rawCalendarId } : item;
        const validated = validateEventInput(bodyForValidation, timeZone);
        if (!validated.ok) return json(res, 400, { error: validated.error });
        const plans = await personalPlans(actor);
        const plan = plans.googlecalendar;
        if (plan.status.state !== "ready" || !plan.connection) {
          return json(res, mutationErrorStatus(plan.status.state), {
            error: plan.status.message ?? "Google Calendar is not available.",
            code: plan.status.state,
            source: "googlecalendar",
            retryable: plan.status.retryable,
          });
        }
        const account = pathId.account;
        if (!plan.accounts.some((one) => one === account)) return json(res, 400, { error: "That event id is not valid." });
        try {
          const event = await personalCalls("googlecalendar", plan.connection, account).patchEvent(pathId.item, { ...validated.input, calendarId: rawCalendarId }, timeZone);
          return json(res, 200, { event: personalEventWire(actor, account, rawCalendarId, event) });
        } catch (error) {
          const status = errorStatus(error, "Couldn't update the event.", actor.kind === "person");
          return json(res, mutationErrorStatus(status.state), {
            error: status.message, code: status.state, source: "googlecalendar", retryable: status.retryable,
          });
        }
      }

      if (taskMatch && method === "POST" && !taskMatch[1]) {
        const body = await readBody(req);
        const item = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : undefined;
        const choice = personalChoice(item?.listId, "taskList", actor);
        if (choice.kind === "invalid") return json(res, 400, { error: "That task list is not valid." });
        const bodyForValidation = item && choice.kind === "source" ? { ...item, listId: choice.container } : item;
        const validated = validateTaskInput(bodyForValidation, false);
        if (!validated.ok) return json(res, 400, { error: validated.error });
        const plans = await personalPlans(actor);
        const plan = plans.googletasks;
        if (plan.status.state !== "ready" || !plan.connection) {
          return json(res, mutationErrorStatus(plan.status.state), {
            error: plan.status.message ?? "Google Tasks is not available.",
            code: plan.status.state,
            source: "googletasks",
            retryable: plan.status.retryable,
          });
        }
        const account = choice.kind === "source" ? choice.account : plan.accounts[0] ?? null;
        const rawListId = choice.kind === "source" ? choice.container : "@default";
        if (!plan.accounts.some((one) => one === account)) return json(res, 400, { error: "That task list is not valid." });
        try {
          const task = await personalCalls("googletasks", plan.connection, account).createTask({ ...validated.input, listId: rawListId });
          return json(res, 201, { task: personalTaskWire(actor, account, rawListId, task) });
        } catch (error) {
          const status = errorStatus(error, "Couldn't add the task.", actor.kind === "person");
          return json(res, mutationErrorStatus(status.state), {
            error: status.message, code: status.state, source: "googletasks", retryable: status.retryable,
          });
        }
      }

      if (taskMatch && method === "PATCH" && taskMatch[1]) {
        const pathId = personalPathId(taskMatch[1], "task", "task", actor);
        if (!pathId) return json(res, 400, { error: "That task id is not valid." });
        const body = await readBody(req);
        const item = body && typeof body === "object" && !Array.isArray(body) ? body as Record<string, unknown> : undefined;
        const choice = personalChoice(item?.listId, "taskList", actor);
        if (choice.kind === "invalid") return json(res, 400, { error: "That task list is not valid." });
        if (choice.kind === "source" && (choice.account !== pathId.account || choice.container !== pathId.container)) {
          return json(res, 400, { error: "That task belongs to another list." });
        }
        const rawListId = pathId.container;
        const bodyForValidation = item ? { ...item, listId: rawListId } : item;
        const validated = validateTaskInput(bodyForValidation, true);
        if (!validated.ok) return json(res, 400, { error: validated.error });
        const plans = await personalPlans(actor);
        const plan = plans.googletasks;
        if (plan.status.state !== "ready" || !plan.connection) {
          return json(res, mutationErrorStatus(plan.status.state), {
            error: plan.status.message ?? "Google Tasks is not available.",
            code: plan.status.state,
            source: "googletasks",
            retryable: plan.status.retryable,
          });
        }
        const account = pathId.account;
        if (!plan.accounts.some((one) => one === account)) return json(res, 400, { error: "That task id is not valid." });
        try {
          const task = await personalCalls("googletasks", plan.connection, account).patchTask(pathId.item, { ...validated.input, listId: rawListId });
          return json(res, 200, { task: personalTaskWire(actor, account, rawListId, task) });
        } catch (error) {
          const status = errorStatus(error, "Couldn't update the task.", actor.kind === "person");
          return json(res, mutationErrorStatus(status.state), {
            error: status.message, code: status.state, source: "googletasks", retryable: status.retryable,
          });
        }
      }
      return PASS;
    }

    const base = path.match(/^\/api\/bots\/([\w-]+)\/agenda(?:\/(.*))?$/);
    if (!base) return PASS;
    const botId = base[1]!;
    const rest = base[2] ?? "";
    const write = method !== "GET";
    const authorized = await authorizeBot(auth, botId, write);
    if (!authorized.ok) return json(res, authorized.status, authorized.body);
    const bot = authorized.bot;

    if (rest === "" && method === "GET") {
      const range = parseRange(url, timeZone);
      if (!range.ok) return json(res, 400, { error: range.error });
      const canEdit = authorized.level === "edit";
      const plans = await plansFor(bot, auth);

      let calendars: AgendaCalendar[] = [];
      let events: AgendaEvent[] = [];
      let taskLists: AgendaTaskList[] = [];
      let tasks: AgendaTask[] = [];
      const calls = callsFor(plans);

      if (plans.googlecalendar.read.ok) {
        try {
          const listed = await calls.calendars();
          calendars = listed;
          const readable = listed.filter((calendar) => calendar.readable);
          const targets = readable.length ? readable : [{
            id: "primary", name: "Primary", primary: true, owned: true, readable: true, writable: canEdit && plans.googlecalendar.write.ok,
          }];
          const perCalendar = await Promise.all(targets.map((calendar) => calls.events(calendar, range.fromMs, range.toMs)));
          events = perCalendar.flat().sort((a, b) => a.startMs - b.startMs || a.title.localeCompare(b.title));
        } catch (error) {
          plans.googlecalendar.status = errorStatus(
            error, "Couldn't read Google Calendar.", plans.googlecalendar.connection?.kind === "person",
          );
          calendars = [];
          events = [];
        }
      }
      if (plans.googletasks.read.ok) {
        try {
          const lists = await calls.taskLists();
          taskLists = lists;
          const ids = lists.length ? lists.map((list) => list.id) : ["@default"];
          if (lists.length === 0) taskLists = [{ id: "@default", title: "Tasks" }];
          const perList = await Promise.all(ids.map((id) => calls.tasks(id)));
          tasks = perList.flat();
        } catch (error) {
          plans.googletasks.status = errorStatus(
            error, "Couldn't read Google Tasks.", plans.googletasks.connection?.kind === "person",
          );
          taskLists = [];
          tasks = [];
        }
      }
      const truncatedSources = calls.truncatedSources().filter((app) => plans[app].read.ok && plans[app].status.state !== "error");

      return json(res, 200, {
        timeZone,
        from: range.from,
        to: range.to,
        sources: {
          googlecalendar: canEdit ? plans.googlecalendar.status : viewerReadOnlyStatus(plans.googlecalendar.status, "googlecalendar"),
          googletasks: canEdit ? plans.googletasks.status : viewerReadOnlyStatus(plans.googletasks.status, "googletasks"),
        },
        calendars: calendars.map((calendar) => ({
          id: calendar.id,
          name: calendar.name,
          primary: calendar.primary,
          writable: canEdit && calendar.writable && plans.googlecalendar.write.ok,
          owned: calendar.owned,
        })),
        events,
        taskLists,
        tasks,
        truncatedSources,
      });
    }

    const eventMatch = rest.match(/^events(?:\/([^/]+))?$/);
    const taskMatch = rest.match(/^tasks(?:\/([^/]+))?$/);
    if (!eventMatch && !taskMatch) return PASS;

    if (eventMatch && method === "POST" && !eventMatch[1]) {
      const body = await readBody(req);
      const validated = validateEventInput(body, timeZone);
      if (!validated.ok) return json(res, 400, { error: validated.error });
      const plans = await plansFor(bot, auth);
      const plan = plans.googlecalendar;
      if (!plan.write.ok) {
        return json(res, mutationErrorStatus(plan.write.state), {
          error: plan.write.message, code: plan.write.state, source: "googlecalendar",
          retryable: plan.write.state === "error" || plan.write.state === "needs_connection",
        });
      }
      try {
        const event = await callsFor(plans).createEvent(validated.input, timeZone);
        return json(res, 201, { event });
      } catch (error) {
        const status = errorStatus(error, "Couldn't add the event.", plan.connection?.kind === "person");
        return json(res, mutationErrorStatus(status.state), {
          error: status.message, code: status.state, source: "googlecalendar", retryable: status.retryable,
        });
      }
    }
    if (eventMatch && method === "PATCH" && eventMatch[1]) {
      const eventId = decodeAgendaId(eventMatch[1], "event");
      if (!eventId.ok) return json(res, 400, { error: eventId.error });
      const body = await readBody(req);
      const validated = validateEventInput(body, timeZone);
      if (!validated.ok) return json(res, 400, { error: validated.error });
      const plans = await plansFor(bot, auth);
      const plan = plans.googlecalendar;
      if (!plan.write.ok) {
        return json(res, mutationErrorStatus(plan.write.state), {
          error: plan.write.message, code: plan.write.state, source: "googlecalendar",
          retryable: plan.write.state === "error" || plan.write.state === "needs_connection",
        });
      }
      try {
        const event = await callsFor(plans).patchEvent(eventId.id, validated.input, timeZone);
        return json(res, 200, { event });
      } catch (error) {
        const status = errorStatus(error, "Couldn't update the event.", plan.connection?.kind === "person");
        return json(res, mutationErrorStatus(status.state), {
          error: status.message, code: status.state, source: "googlecalendar", retryable: status.retryable,
        });
      }
    }
    if (taskMatch && method === "POST" && !taskMatch[1]) {
      const body = await readBody(req);
      const validated = validateTaskInput(body, false);
      if (!validated.ok) return json(res, 400, { error: validated.error });
      const plans = await plansFor(bot, auth);
      const plan = plans.googletasks;
      if (!plan.write.ok) {
        return json(res, mutationErrorStatus(plan.write.state), {
          error: plan.write.message, code: plan.write.state, source: "googletasks",
          retryable: plan.write.state === "error" || plan.write.state === "needs_connection",
        });
      }
      try {
        const task = await callsFor(plans).createTask(validated.input);
        return json(res, 201, { task });
      } catch (error) {
        const status = errorStatus(error, "Couldn't add the task.", plan.connection?.kind === "person");
        return json(res, mutationErrorStatus(status.state), {
          error: status.message, code: status.state, source: "googletasks", retryable: status.retryable,
        });
      }
    }
    if (taskMatch && method === "PATCH" && taskMatch[1]) {
      const taskId = decodeAgendaId(taskMatch[1], "task");
      if (!taskId.ok) return json(res, 400, { error: taskId.error });
      const body = await readBody(req);
      const validated = validateTaskInput(body, true);
      if (!validated.ok) return json(res, 400, { error: validated.error });
      const plans = await plansFor(bot, auth);
      const plan = plans.googletasks;
      if (!plan.write.ok) {
        return json(res, mutationErrorStatus(plan.write.state), {
          error: plan.write.message, code: plan.write.state, source: "googletasks",
          retryable: plan.write.state === "error" || plan.write.state === "needs_connection",
        });
      }
      try {
        const task = await callsFor(plans).patchTask(taskId.id, validated.input);
        return json(res, 200, { task });
      } catch (error) {
        const status = errorStatus(error, "Couldn't update the task.", plan.connection?.kind === "person");
        return json(res, mutationErrorStatus(status.state), {
          error: status.message, code: status.state, source: "googletasks", retryable: status.retryable,
        });
      }
    }
    return PASS;
  };
}
