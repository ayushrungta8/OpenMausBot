import type { ServerResponse } from "node:http";

import { json, readBody } from "../harness/http.ts";
import { requestOrigin } from "../request-auth.ts";
import type { Store } from "../store.ts";
import type { TurnOwner } from "../turn-resources.ts";
import { PASS, type RouteContext } from "./table.ts";

export const ANDROID_VERIFICATION_INTERNAL_PATH = "/api/internal/phone/verification";

export function createAndroidVerification(deps: {
  store: () => Pick<Store, "appendMessage" | "patchMessage">;
  directChat: (botId: string, threadId: string) => boolean;
  held: () => boolean;
  claim: (turn: TurnOwner) => boolean;
  generation: (threadId: string) => string | undefined;
}) {
  const androidVerifications = new Map<string, {
    botId: string;
    generation: string;
    messageId: string;
    expiresAt: number;
    finish: (code?: string) => void;
  }>();

  return {
    revoke(threadId: string, generation: string): void {
      const verification = androidVerifications.get(threadId);
      if (verification?.generation === generation) verification.finish();
    },

    async request(
      res: ServerResponse,
      turn: TurnOwner & { botId: string },
      readBody: () => Promise<Record<string, unknown>>,
      requireActive: () => void,
    ) {
      const body = await readBody();
      const packageName = typeof body.packageName === "string" ? body.packageName : "";
      if (packageName.length > 160 || !/^[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+$/.test(packageName)) {
        return json(res, 400, { error: "Invalid Android app package" });
      }
      const { botId, threadId, generation } = turn;
      if (!deps.directChat(botId, threadId)) return json(res, 409, { error: "Open the bot's direct chat to request a verification code" });
      requireActive();
      if (res.destroyed) return;
      if (deps.held()) return json(res, 423, { reason: "person" });
      if (androidVerifications.has(threadId) || !deps.claim(turn)) {
        return json(res, 409, { error: "The phone or an existing code request is already in use" });
      }
      const expiresAt = Date.now() + 90_000;
      const card = deps.store().appendMessage(threadId, {
        role: "bot",
        kind: "text",
        text: "Android verification needed. Open this chat in the desktop or web app to enter the SMS code.",
        androidVerification: { packageName, expiresAt, status: "waiting" },
      });
      await new Promise<void>((resolve) => {
        const finish = (code?: string) => {
          if (androidVerifications.get(threadId)?.messageId !== card.id) return;
          androidVerifications.delete(threadId);
          clearTimeout(timer);
          res.off("close", close);
          deps.store().patchMessage(threadId, card.id, {
            androidVerification: { packageName, expiresAt, status: code ? "received" : "closed" },
          });
          if (!res.destroyed) {
            res.setHeader("cache-control", "no-store");
            if (code) json(res, 200, { code });
            else json(res, 410, { error: "The verification request closed" });
          }
          resolve();
        };
        const close = () => finish();
        const timer = setTimeout(close, expiresAt - Date.now());
        androidVerifications.set(threadId, { botId, generation, messageId: card.id, expiresAt, finish });
        res.once("close", close);
      });
      return;
    },

    async route({ req, res, path, method, auth }: RouteContext): Promise<typeof PASS | void> {
      if (method !== "POST") return PASS;
      const m = path.match(/^\/api\/bots\/([\w-]+)\/android-verification\/([\w-]+)$/);
      if (!m) return PASS;
      if (!auth.scopes.includes("admin") ||
          (auth.kind !== "loopback" && requestOrigin(req)?.startsWith("https://") !== true)) {
        return json(res, 403, { error: "Open a secure owner session to submit this code" });
      }
      const body = await readBody(req, 2048);
      const threadId = typeof body.threadId === "string" ? body.threadId : "";
      const code = typeof body.code === "string" ? body.code : "";
      if (!/^[0-9]{4,8}$/.test(code)) return json(res, 400, { error: "Enter the 4–8 digit SMS code" });
      const request = androidVerifications.get(threadId);
      if (!request || request.botId !== m[1] || request.messageId !== m[2] || request.expiresAt <= Date.now() ||
          deps.generation(threadId) !== request.generation) {
        return json(res, 409, { error: "This verification request is closed" });
      }
      request.finish(code);
      res.setHeader("cache-control", "no-store");
      return json(res, 200, { received: true });
    },
  };
}
