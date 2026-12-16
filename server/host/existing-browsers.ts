import { readFileSync } from "node:fs";

import type { Audience } from "../audience.ts";
import { browserDaemonFile } from "../browser-engine.ts";
import { attachesToChrome, browserRuntimeEnv } from "../browser-runtime.ts";
import { audienceBrowserSuffix } from "../browser/audience.ts";
import { chromeTarget, type ChromeEngine, type RuntimeRouter } from "../browser/engines.ts";
import type { Store } from "../store.ts";
import type { TurnResources } from "../turn-resources.ts";
import { createBrowserDaemons } from "./browser-daemons.ts";

type Spec = { command: string; args?: readonly string[]; env: Record<string, string> };

interface BrowserSessions {
  store: Pick<Store, "bots" | "bot" | "botByThread">;
  enabled(): boolean;
  usesMyChrome(profile?: string): boolean;
  temporaryBrowserSessions: ReadonlyMap<string, string>;
  currentBrowserSession(botId: string, profile: string | undefined, audience: Audience): string;
  usedBrowserSessions: ReadonlyMap<string, Spec>;
  isRemote(session: string): boolean;
  browserRunning(session: string, spec: Spec): boolean;
  browserRuntime: Pick<RuntimeRouter, "heldBy" | "previewFrame">;
  turnResources: Pick<TurnResources, "holder">;
  browserSessionsOf(botId: string, profile?: string): string[];
  browserFrame(spec: Spec, session: string): Promise<{ png: string; format: "jpeg" }>;
  chromeEngine: Pick<ChromeEngine, "service">;
}

export function existingBrowsers({
  store, enabled, usesMyChrome, temporaryBrowserSessions, currentBrowserSession, usedBrowserSessions,
  isRemote, browserRunning, browserRuntime, turnResources, browserSessionsOf, browserFrame, chromeEngine,
}: BrowserSessions) {
  const botsUsing = (session: string) => store.bots.filter((bot) => browserSessionsOf(bot.id, bot.browserProfile).includes(session));
  const capturing = new Set<string>();
  async function browserPreview(botId: string, audience: Audience, current: (session: string) => boolean) {
    const bot = store.bot(botId);
    if (!bot) return { status: 404, error: "no such bot" };
    if (bot.browser === false || bot.computer === "off" || !enabled() || usesMyChrome(bot.browserProfile)) return null;
    const session = bot.browserProfile === "guest" ? temporaryBrowserSessions.get(bot.id + audienceBrowserSuffix(audience)) : currentBrowserSession(bot.id, bot.browserProfile, audience);
    if (!session) return null;
    const spec = usedBrowserSessions.get(session);
    if (!spec || !current(session)) return null;
    const running = () => usedBrowserSessions.get(session) === spec && (isRemote(session) || browserRunning(session, spec));
    const available = () => {
      if (browserRuntime.heldBy(session) || store.bot(botId)?.computer === "off") return false;
      const turn = turnResources.holder(`browser:${session}`);
      if (turn) return store.botByThread(turn.threadId)?.id === botId;
      return !botsUsing(session).some((other) => other.id !== botId);
    };
    if (!running()) return null;
    const blocked = { status: 409, error: "Browser preview unavailable." };
    if (capturing.has(session) || !available()) return blocked;
    capturing.add(session);
    try {
      const frame = await browserRuntime.previewFrame(session, () => browserFrame(spec, session), spec);
      if (!running() || !available()) return blocked;
      return { session, data: frame.png, format: frame.format };
    } catch {
      return running() ? blocked : null;
    } finally {
      capturing.delete(session);
    }
  }
  const browserDaemons = createBrowserDaemons();
  /** Each running agent-browser daemon (its session's pid file) with the bots whose browser it is: one bot's own, or a
   * profile's several bots share. For the per-bot footprint (perf/bot-footprint.ts): one small file read a session. */
  function browserOwners(): Array<{ pid: number; start?: string; session: string; botIds: string[]; kind: "browser" }> {
    return [...usedBrowserSessions].flatMap(([session, spec]) => {
      // A browser attached to the person's own Chrome is theirs, not a bot's.
      if (attachesToChrome(spec.env)) return [];
      const target = chromeTarget(session, spec);
      if (target) {
        const profile = chromeEngine.service.profiles().find((p) => p.key === target.key);
        const pid = profile?.run?.opened.surface === "pane" ? null : (profile?.run?.opened.pid ?? null);
        if (!pid || pid <= 0) return [];
        const botIds = botsUsing(session).map((bot) => bot.id);
        return [{ pid, session, botIds, kind: "browser" as const }];
      }
      let pid: number;
      try { pid = Number(readFileSync(browserDaemonFile(browserRuntimeEnv({ ...spec.env, AGENT_BROWSER_SESSION: session }), ".pid"), "utf8").trim()); } catch { return []; }
      // Only a pid checked to run this session's daemon (the file may outlive it on a Cloud's volume): browser-daemons.ts.
      const daemon = browserDaemons.owner(spec.command, session, pid);
      if (!daemon) return [];
      const botIds = botsUsing(session).map((bot) => bot.id);
      return [{ ...daemon, session, botIds, kind: "browser" as const }];
    });
  }
  return { browserPreview, browserOwners };
}
