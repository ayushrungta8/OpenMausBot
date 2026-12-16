// Android location jobs are bound to the phone's own direct chat turn, checked again before delivery and completion.
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { BotRecord } from "../store.ts";
import { flushDecisionLog } from "../decision-log.ts";
import { removeTempDir } from "../testing/cleanup.ts";
import { createPhoneHost } from "./host.ts";
import { PhoneJobs, type PhoneLocationChatBinding } from "./jobs.ts";
import { PhoneRegistry, type PhoneRegistration } from "./registry.ts";
import type { PhoneToolResult } from "./tools.ts";

const OWNER = "owner";
const PIXEL = "session:pixel";
const IPHONE = "companion:iphone";
const TURN = { botId: "chief", threadId: "thread-1", generation: "gen-1" };
const ORIGIN: PhoneLocationChatBinding = { phoneKey: PIXEL, threadId: TURN.threadId, messageId: "message-1", sendId: "send-1" };
const dirs: string[] = [];
afterEach(async () => {
  vi.restoreAllMocks();
  for (const dir of dirs.splice(0)) { await flushDecisionLog(dir); await removeTempDir(dir); }
});

const bot = { id: "chief", name: "MausBot", color: "teal", chiefOfStaff: true } as BotRecord;
const android = (locationChats: boolean): PhoneRegistration => ({
  installId: "install-android", name: "Galaxy", platform: "android", appVersion: "1", timeZone: "Asia/Bangkok",
  capabilities: { location: "when_in_use" }, supportedTools: ["PHONE_GET_LOCATION"], ...(locationChats ? { locationChats: true } : {}),
});
const call = (name: string, args: Record<string, unknown> = {}) => ({ method: "tools/call", params: { name, arguments: args } });

function harness(origin: () => PhoneLocationChatBinding | null = () => ORIGIN) {
  const dir = mkdtempSync(join(tmpdir(), "omb-phone-location-"));
  dirs.push(dir);
  const registry = new PhoneRegistry(join(dir, "phones.json"));
  const jobs = new PhoneJobs();
  const host = createPhoneHost({
    registry, jobs, dataDir: dir, bot: () => bot, turnOwner: () => OWNER, owner: () => OWNER,
    phoneChatOrigin: () => origin(), inRoom: () => false, appendMessage: () => {}, active: () => true,
  });
  const handle = (body: unknown) => host.handle(body, TURN, () => {});
  return { dir, registry, jobs, handle };
}

describe("chat-bound Android location", () => {
  it("binds an allowed job to the same phone, thread and request, and delivers that binding", async () => {
    const h = harness();
    h.registry.register(PIXEL, OWNER, android(true));
    const pending = h.handle(call("PHONE_GET_LOCATION"));
    const job = await h.jobs.poll(PIXEL);
    expect(job).toMatchObject({ tool: "PHONE_GET_LOCATION", locationChat: ORIGIN });
    expect(h.jobs.lease(PIXEL, job!.id)).toBe(true);
    h.jobs.complete(PIXEL, job!.id, { ok: true, result: { latitude: 10, longitude: 20 } });
    const result = await pending as PhoneToolResult;
    expect(result.isError).toBeUndefined();
    expect(result.structuredContent).toEqual({ latitude: 10, longitude: 20, phone: { name: "Galaxy", platform: "android" } });
  });

  it("refuses Android location when the phone did not register active-chat binding", async () => {
    const h = harness();
    h.registry.register(PIXEL, OWNER, android(false));
    const request = vi.spyOn(h.jobs, "request");
    const result = await h.handle(call("PHONE_GET_LOCATION")) as PhoneToolResult;
    expect(result).toMatchObject({ isError: true, structuredContent: { code: "unsupported" } });
    expect(request).not.toHaveBeenCalled();
  });

  it("fails closed when the origin is missing, another phone or another chat", async () => {
    for (const origin of [null, { ...ORIGIN, phoneKey: "session:other" }, { ...ORIGIN, threadId: "thread-2" }]) {
      const h = harness(() => origin);
      h.registry.register(PIXEL, OWNER, android(true));
      const request = vi.spyOn(h.jobs, "request");
      const result = await h.handle(call("PHONE_GET_LOCATION")) as PhoneToolResult;
      expect(result).toMatchObject({ isError: true, structuredContent: { code: "denied" } });
      expect(request).not.toHaveBeenCalled();
    }
  });

  it("cancels a waiting location job if the turn stops being the same direct phone chat", async () => {
    let origin: PhoneLocationChatBinding | null = ORIGIN;
    const h = harness(() => origin);
    h.registry.register(PIXEL, OWNER, android(true));
    const pending = h.handle(call("PHONE_GET_LOCATION"));
    const job = await h.jobs.poll(PIXEL);
    expect(job?.locationChat).toEqual(ORIGIN);
    origin = null;
    expect(h.jobs.lease(PIXEL, job!.id)).toBe(false);
    expect(await pending).toMatchObject({ isError: true, structuredContent: { code: "turn_ended" } });
  });

  it("keeps other platforms and Android non-location tools unchanged", async () => {
    const ios = harness(() => null);
    ios.registry.register(IPHONE, OWNER, {
      installId: "install-iphone", name: "Omkar's iPhone", platform: "ios", appVersion: "1.9.0", timeZone: "Asia/Kolkata",
      capabilities: { location: "when_in_use" },
    });
    const iosPending = ios.handle(call("PHONE_GET_LOCATION"));
    const iosJob = await ios.jobs.poll(IPHONE);
    expect(iosJob).toMatchObject({ tool: "PHONE_GET_LOCATION" });
    expect(iosJob).not.toHaveProperty("locationChat");
    expect(ios.jobs.lease(IPHONE, iosJob!.id)).toBe(true);
    ios.jobs.complete(IPHONE, iosJob!.id, { ok: true, result: { latitude: 10, longitude: 20 } });
    expect((await iosPending as PhoneToolResult).isError).toBeUndefined();

    const androidCalendar = harness(() => null);
    androidCalendar.registry.register(PIXEL, OWNER, {
      installId: "install-android-cal", name: "Galaxy", platform: "android", appVersion: "1", timeZone: "Asia/Bangkok",
      capabilities: { calendar: "full" },
    });
    const calendarPending = androidCalendar.handle(call("PHONE_LIST_EVENTS", {
      from: "2026-10-24T00:00:00+05:30", to: "2026-10-25T00:00:00+05:30",
    }));
    const calendarJob = await androidCalendar.jobs.poll(PIXEL);
    expect(calendarJob).toMatchObject({ tool: "PHONE_LIST_EVENTS" });
    expect(calendarJob).not.toHaveProperty("locationChat");
    expect(androidCalendar.jobs.lease(PIXEL, calendarJob!.id)).toBe(true);
    androidCalendar.jobs.complete(PIXEL, calendarJob!.id, { ok: true, result: { events: [] } });
    expect((await calendarPending as PhoneToolResult).isError).toBeUndefined();
  });
});
