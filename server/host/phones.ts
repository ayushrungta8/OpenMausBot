// The owner's paired phones as bot tools, wired once by server/index.ts: the registry and the jobs a phone polls, which
// sends came from a phone, whose turn may reach the phones, what a turn mounts and is told, and the /api/phones routes.
import { randomUUID } from "node:crypto";
import { PHONE_REQUEST_WITHHELD_PROMPT } from "../phones/instructions.ts";
import { existsSync } from "node:fs";
import { join } from "node:path";

import { cloudHomeLendingRefusal, createCloudRoutineAuthors, type CloudLendingRefusal, type CloudLendingTurn } from "../cloud-lending.ts";
import { personKey } from "../person-key.ts";
import type { PhoneBot, PhonePlace } from "../phones/access.ts";
import { createPhoneHost } from "../phones/host.ts";
import { PhoneJobs } from "../phones/jobs.ts";
import { adoptExistingRoutines, desktopLendingTurn, desktopPhonesOffered } from "../phones/owner.ts";
import { PhoneRegistry } from "../phones/registry.ts";
import { createPhoneSends } from "../phones/sends.ts";
import type { LoopbackTrust, RequestAuth } from "../request-auth.ts";
import type { Routine } from "../routines.ts";
import { createPhoneRoutes, PHONE_ACCESS_CHANGED, phoneKey } from "../routes/phones.ts";
import type { SessionRegistry } from "../sessions.ts";
import type { BotRecord, Store } from "../store.ts";
import type { PromptPart } from "../system-prompt.ts";

type Turn = { botId: string; threadId: string; generation: string };

/** The owner of a desktop's phones: whoever works at this machine or holds an admin session. */
const DESKTOP_OWNER = "owner";

/** Why a turn is not the owner's own: a server several people share, a service-trust machine, or the lent-computer verdict. */
export type TurnOwnerRefusal = "shared" | "service" | CloudLendingRefusal | "memory-changed" | "memory-changed-here";

export interface PhonesDeps {
  dataDir: string;
  /** A Team Cloud or a hosted workspace: several people share it, so no phone is anyone's. */
  shared: boolean;
  cloudHome: boolean;
  /** The Cloud home owner's key; null off a Cloud home. */
  cloudOwnerKey: string | null;
  loopbackTrust: LoopbackTrust;
  sharedMembership(): boolean;
  store: Pick<Store, "appendMessage" | "bot" | "groupByThread" | "messagesFor">;
  sessions: Pick<SessionRegistry, "list" | "isLive" | "onSessionRevoked">;
  routines(): { listRoutines(): Routine[]; routineHeld?(id: string): Readonly<Routine> | undefined } | null;
  ownerOrAdmin(auth: RequestAuth): boolean;
  cloudOwnerSession(auth: RequestAuth): boolean;
  /** The lent-Mac test on a Cloud home: null when the turn may use the owner's things. */
  cloudLendingRefusal(turn: Turn): CloudLendingRefusal | "memory-changed" | "memory-changed-here" | null;
  cloudLendingTurn(turn: Turn): CloudLendingTurn;
  /** The harness's record says this turn's work came from the user. */
  originIsUser(turn: Turn): boolean;
  /** The thread's latest direct request: the line it answers, a routine's trigger, where its work came from. */
  request(threadId: string): {
    messageId?: string; automation?: unknown; origin?: { kind: string }; stopped?: boolean; generations?: ReadonlySet<string>;
  } | undefined;
  /** Nudges the owner's open apps: a job is waiting for a phone. */
  nudge(frame: { kind: "device.job"; phone: string; id: string }): void;
  /** Mints the turn's device capability. */
  mint(botId: string, turn: { threadId: string; generation: string }): string;
  harnessUrl: string;
  active(turn: Turn): boolean;
}

export type Phones = ReturnType<typeof createPhones>;

export function createPhones(deps: PhonesDeps) {
  const { store } = deps;
  const registry = new PhoneRegistry(join(deps.dataDir, "phones.json"));
  const sends = createPhoneSends();
  const jobs = new PhoneJobs((phone, id) => deps.nudge({ kind: "device.job", phone, id }));
  const unsubscribe = deps.sessions.onSessionRevoked((id) => {
    const key = `session:${id}`;
    try { registry.remove(key); } catch {}
    jobs.drop(key, PHONE_ACCESS_CHANGED);
  });
  const ownerRoutinesFile = join(deps.dataDir, "owner-routines.json");
  const routineRecordsExisted = existsSync(ownerRoutinesFile);
  /** Off a Cloud home: the routines the desktop owner wrote, so their runs and reports keep the owner's phones. */
  const routineAuthors = deps.cloudHome ? null : createCloudRoutineAuthors(ownerRoutinesFile);
  const desktopPhones = () => desktopPhonesOffered({ sharedMembership: deps.sharedMembership(), loopbackTrust: deps.loopbackTrust });
  /** Whose phones this server offers at all, before any turn is looked at. */
  const owner = () => (deps.shared ? null : deps.cloudHome ? deps.cloudOwnerKey : desktopPhones() ? DESKTOP_OWNER : null);

  function ownerOf(auth: RequestAuth): string | null {
    if (deps.shared) return null;
    if (deps.cloudHome) return deps.cloudOwnerSession(auth) ? deps.cloudOwnerKey : null;
    return desktopPhones() && deps.ownerOrAdmin(auth) ? DESKTOP_OWNER : null;
  }

  const held = (id: string) => {
    const manager = deps.routines();
    return manager?.routineHeld ? manager.routineHeld(id) : manager?.listRoutines().find((routine) => routine.id === id);
  };
  const owned = (id: string) => {
    const routine = held(id);
    return Boolean(routine && routineAuthors?.authored(id, routine));
  };

  /** Whose phones a turn may use: on a Cloud home the owner's, when the lent Mac would allow the turn; elsewhere the desktop owner's. */
  function turnOwner(turn: Turn): string | null {
    if (turnOwnerRefusal(turn) !== null) return null;
    return deps.cloudHome ? deps.cloudOwnerKey : DESKTOP_OWNER;
  }

  /** Null when the turn is the owner's own (turnOwner); otherwise why not. */
  function turnOwnerRefusal(turn: Turn): TurnOwnerRefusal | null {
    if (deps.shared) return "shared";
    if (deps.cloudHome) return deps.cloudLendingRefusal(turn);
    if (!desktopPhones()) return deps.sharedMembership() ? "shared" : "service";
    return desktopRefusal(turn, (session) => session.scopes.includes("admin"));
  }

  /** turnOwnerRefusal, naming the case where only devices signed in here for chat and approvals made the conversation
   * someone else's: for the refusal's words only, the turn stays refused. */
  function turnOwnerRefusalWords(turn: Turn): TurnOwnerRefusal | "chat-only-device" | null {
    const why = turnOwnerRefusal(turn);
    if (why !== "someone-else" || deps.shared || deps.cloudHome) return why;
    return desktopRefusal(turn, (session) => session.scopes.includes("admin") || mayBeOwnersDevice(session)) === null ? "chat-only-device" : why;
  }

  /** A chat-only device that may be the owner's own: never a guest's, a team member's or someone's email sign-in, so they
   * are not told to pair again with full access. */
  function mayBeOwnersDevice(session: ReturnType<PhonesDeps["sessions"]["list"]>[number]): boolean {
    return session.audience !== "guest" && session.teamRole === undefined && !session.email;
  }

  function desktopRefusal(turn: Turn, counts: (session: ReturnType<PhonesDeps["sessions"]["list"]>[number]) => boolean): TurnOwnerRefusal | null {
    const lending = desktopLendingTurn({ ...deps.cloudLendingTurn(turn), thread: store.messagesFor(turn.threadId) }, {
      adminPersons: () => new Set(deps.sessions.list().filter(counts).map((session) => personKey(session))),
      originIsUser: () => deps.originIsUser(turn),
      ownerWrote: owned,
    });
    return cloudHomeLendingRefusal(lending);
  }

  const fromPhoneKey = (auth: RequestAuth): string | null => {
    const key = phoneKey(auth);
    return key !== null && registry.get(key) !== undefined ? key : null;
  };
  const fromPhone = (auth: RequestAuth): boolean => fromPhoneKey(auth) !== null;

  /** The registered phone whose own direct user message in this thread started the turn; null on anything ambiguous. */
  function phoneChatOrigin(turn: Turn): { phoneKey: string; threadId: string; messageId: string; sendId: string } | null {
    const request = deps.request(turn.threadId);
    if (!request || request.messageId === undefined || request.automation !== undefined || request.origin?.kind !== "user") return null;
    if (request.stopped === true || (request.generations && !request.generations.has(turn.generation))) return null;
    const line = store.messagesFor(turn.threadId).find((message) => message.id === request.messageId);
    if (!line || line.role !== "user" || !line.sendId) return null;
    const source = sends.source(turn.threadId, line.sendId);
    if (!source || registry.get(source) === undefined) return null;
    return { phoneKey: source, threadId: turn.threadId, messageId: line.id, sendId: line.sendId };
  }

  const host = createPhoneHost({
    registry, jobs, dataDir: deps.dataDir, bot: (id) => store.bot(id), turnOwner, owner,
    phoneChatOrigin: (turn) => phoneChatOrigin(turn),
    inRoom: (threadId) => Boolean(store.groupByThread(threadId)),
    appendMessage: (threadId, message) => { store.appendMessage(threadId, message as Parameters<typeof store.appendMessage>[1]); },
    active: deps.active,
  });

  return {
    routineAuthors,
    fromPhone,
    noteSend: sends.note,
    noteChatSend: sends.noteChat,
    /** A fresh send id, known as the phone's when one of the owner's registered phones made the send. */
    sendIdFor(auth: RequestAuth): string {
      const sendId = randomUUID().replaceAll("-", "");
      const source = fromPhoneKey(auth);
      if (source) sends.note(sendId);
      return sendId;
    },
    turnOwner,
    turnOwnerRefusal,
    turnOwnerRefusalWords,
    /** Where the person is, from where the turn came from: the phone's send, the person at the computer, or nobody. */
    place(threadId: string, personAsked: boolean): PhonePlace {
      const request = deps.request(threadId);
      const line = request?.messageId ? store.messagesFor(threadId).find((message) => message.id === request.messageId) : undefined;
      if (sends.has(line?.sendId)) return "phone";
      return personAsked && !request?.automation && request?.origin?.kind === "user" ? "computer" : "unattended";
    },
    /** Mounted whenever the bot could use the owner's phones; each call is still decided for its own turn. */
    integration(bot: BotRecord, turn: { threadId: string; generation: string }) {
      return host.integration(bot, turnOwner({ botId: bot.id, ...turn }) ?? owner(), () => deps.mint(bot.id, turn), deps.harnessUrl);
    },
    /** A turn's phone parts: what it may use and where the person is, or why the owner's phone is not the turn's to use. */
    promptParts(bot: PhoneBot, input: { mounted: boolean; offered: boolean; turn: Turn; place: PhonePlace }): PromptPart[] {
      const ownerKey = turnOwner(input.turn);
      if (input.mounted && ownerKey !== null) return host.parts(bot, ownerKey, input.place);
      const phoneOwner = owner();
      if (!host.mounts(bot, phoneOwner)) {
        return [{ id: "device", label: "Phone", text: "" }];
      }
      const reason = !input.offered
        ? "The selected model cannot use the paired phone's apps. If asked to use the phone, explain that switching to a model with phone tools is required."
        : turnOwnerRefusal(input.turn) === "someone-else"
          ? host.withheld(bot, phoneOwner)
          : PHONE_REQUEST_WITHHELD_PROMPT;
      return [{ id: "device", label: "Phone", text: reason }];
    },
    /** The bot settings preview: the owner's phone as a turn at the computer would see it. */
    previewParts(bot: PhoneBot, offered: boolean): PromptPart[] {
      const phoneOwner = owner();
      return offered && host.mounts(bot, phoneOwner) ? host.parts(bot, phoneOwner, "computer") : [];
    },
    handle: host.handle,
    toolListing: host.toolListing,
    routes: createPhoneRoutes({ registry, jobs, owner: ownerOf, isAdmin: deps.ownerOrAdmin, live: (auth) => auth.kind !== "session" || deps.sessions.isLive(auth.session.id) }),
    /** How many phones run the phone app here. */
    paired: (): number => registry.list(null, () => false).length,
    /** Routines written before records were kept are the owner's on a single-person desktop: record them once. */
    adoptRoutines() {
      if (!routineAuthors) return;
      adoptExistingRoutines({
        recordsExisted: routineRecordsExisted, offered: desktopPhones(),
        otherPeople: deps.sessions.list().some((session) => !session.scopes.includes("admin")),
        routines: deps.routines()?.listRoutines() ?? [],
        record: (routine) => routineAuthors.record(routine.id, routine), persist: () => routineAuthors.persist(),
      });
    },
    /** Anyone else's edit makes the routine no longer the owner's; the owner's keeps or renews it. */
    routineChange(turn: Turn, id: string | undefined) {
      if (!routineAuthors) return undefined;
      const owner = deps.originIsUser(turn) && turnOwner(turn) !== null;
      const ownedBefore = id !== undefined && owned(id);
      return {
        owner, ownedBefore,
        applied(action: string, resultId: string) {
          if (action === "delete") routineAuthors.remove(resultId);
          if (action !== "create" && action !== "update") return;
          const routine = held(resultId);
          if (routine && owner && (action === "create" || ownedBefore)) routineAuthors.record(resultId, routine);
          else if (action === "update") routineAuthors.forget(resultId);
        },
      };
    },
    routineEdited(auth: RequestAuth, routine: Routine, ownersAgain: boolean) {
      if (!routineAuthors) return;
      if (!deps.ownerOrAdmin(auth)) routineAuthors.forget(routine.id);
      else if (ownersAgain) routineAuthors.record(routine.id, routine);
    },
    close: () => { unsubscribe(); jobs.close(); },
  };
}
