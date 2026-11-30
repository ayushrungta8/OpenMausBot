import { spawn, type ChildProcess } from "node:child_process";
import { chmodSync, mkdirSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { afterAll, beforeAll, expect, it } from "vitest";

import { removeTempDir, waitForExit } from "./testing/cleanup.ts";
import { workerPort } from "./testing/worker-port.ts";

const root = dirname(dirname(fileURLToPath(import.meta.url)));
const fake = join(root, "server", "testing", "fake-codex-app-server.ts");
const port = workerPort(18800, 10_000);
const base = `http://127.0.0.1:${port}`;
let home: string;
let child: ChildProcess;
let stderr = "";

const api = async (method: string, path: string, body?: unknown) => {
  const response = await fetch(`${base}${path}`, {
    method, headers: body ? { "content-type": "application/json" } : undefined,
    body: body ? JSON.stringify(body) : undefined,
  });
  return { status: response.status, body: await response.json() as any };
};
const start = async () => {
  child = spawn(process.execPath, [join(root, "server", "index.ts")], {
    cwd: root, env: { ...process.env, HOME: home, USERPROFILE: home, OMB_PORT: String(port) },
    stdio: ["ignore", "pipe", "pipe"],
  });
  stderr = "";
  child.stderr!.on("data", (data) => { stderr += data; });
  const deadline = Date.now() + 20_000;
  for (;;) {
    try { if ((await fetch(`${base}/api/health`)).ok) return; } catch {}
    if (Date.now() > deadline || child.exitCode !== null) throw new Error(`server failed: ${stderr.slice(-2000)}`);
    await new Promise((resolve) => setTimeout(resolve, 150));
  }
};

const configure = (events: unknown[], env: Record<string, string> = {}) => {
  writeFileSync(join(home, ".openmausbot", "config.json"), JSON.stringify({ instances: {
    codex: { driver: "codex", environment: {
      FAKE_CODEX_MODE: "review-events",
      FAKE_CODEX_DUMP: join(home, "codex-dump.json"),
      FAKE_CODEX_DUMP_TURNS_ONLY: "1",
      FAKE_CODEX_REVIEW_EVENTS: JSON.stringify(events),
      ...env,
    }, config: { cli: fake, fullAuto: false } },
  } }));
};

beforeAll(async () => {
  chmodSync(fake, 0o755);
  home = mkdtempSync(join(tmpdir(), "omb-codex-review-"));
  mkdirSync(join(home, ".openmausbot"));
  configure([
      { method: "guardianWarning", params: { threadId: "codex-thread-1", message: "Automatic approval review timed out." } },
      { method: "item/autoApprovalReview/completed", params: {
        threadId: "codex-thread-1", turnId: "turn-1", reviewId: "review-1", review: { status: "timedOut" },
        action: { type: "command", command: "git status --short" },
      } },
  ], { FAKE_CODEX_REVIEW_ONCE_FILE: join(home, "review-once") });
  await start();
}, 30_000);

afterAll(async () => {
  if (child) await waitForExit(child, { signal: "SIGTERM" });
  if (home) await removeTempDir(home);
});

it("persists one visible review timeout while reply completes", async () => {
  const created = (await api("POST", "/api/bots")).body.bot;
  expect((await api("PATCH", `/api/bots/${created.id}`, { modelSelection: { instanceId: "codex", model: "fake-model" } })).status).toBe(200);
  expect((await api("PATCH", `/api/bots/${created.id}/tasks/${created.threadId}`, { approvalMode: "auto" })).status).toBe(200);
  expect((await api("POST", `/api/bots/${created.id}/messages`, { text: "check status" })).status).toBe(202);
  const read = async () => (await api("GET", "/api/bots")).body.bots.find((bot: any) => bot.id === created.id);
  const deadline = Date.now() + 20_000;
  let bot: any;
  while (Date.now() <= deadline) {
    bot = await read();
    if (!bot.busy && bot.messages.some((message: any) => message.kind === "text" && message.role === "bot")) break;
    await new Promise((resolve) => setTimeout(resolve, 150));
  }
  if (bot.busy) throw new Error(`turn did not settle: ${stderr.slice(-2000)}`);
  const notices = bot.messages.filter((message: any) => message.tool?.name?.startsWith("error: Codex automatic review"));
  expect(notices).toHaveLength(1);
  expect(notices[0].tool.name).toContain("git status --short");
  expect(notices[0].tool.name).toContain("Retry stays Auto");
  expect(bot.messages.some((message: any) => message.kind === "text" && message.text === "done from fake codex")).toBe(true);
  const nativeTurn = () => JSON.parse(readFileSync(join(home, "codex-dump.json"), "utf8")).calls.find((call: any) => call.method === "turn/start");
  expect(nativeTurn().params.approvalsReviewer).toBe("auto_review");
  await waitForExit(child, { signal: "SIGTERM" });
  await start();
  expect((await read()).messages.filter((message: any) => message.tool?.name?.startsWith("error: Codex automatic review"))).toHaveLength(1);
  expect((await api("PATCH", `/api/bots/${created.id}/tasks/${created.threadId}`, { approvalMode: "ask" })).status).toBe(200);
  expect((await api("POST", `/api/bots/${created.id}/messages`, { text: "try with Ask" })).status).toBe(202);
  const retryDeadline = Date.now() + 20_000;
  while (Date.now() <= retryDeadline) {
    bot = await read();
    if (!bot.busy && bot.messages.filter((message: any) => message.kind === "text" && message.text === "done from fake codex").length === 2) break;
    await new Promise((resolve) => setTimeout(resolve, 150));
  }
  expect(bot.messages.filter((message: any) => message.kind === "text" && message.text === "done from fake codex")).toHaveLength(2);
  expect(bot.messages.filter((message: any) => message.tool?.name?.startsWith("error: Codex automatic review"))).toHaveLength(1);
  expect(nativeTurn().params.approvalsReviewer).toBe("user");
}, 40_000);

it("asks in chat for a denied connector action, then retries only after Allow", async () => {
  await waitForExit(child, { signal: "SIGTERM" });
  const denial = (turn: number) => ({
    method: "item/autoApprovalReview/completed",
    params: { threadId: "codex-thread-1", turnId: `turn-${turn}`, reviewId: `denied-${turn}`,
      targetItemId: `tool-${turn}`, decisionSource: "agent",
      review: { status: "denied", rationale: "Reading this message may disclose a private link (https://mail.test/private-token)." },
      action: { type: "mcpToolCall", server: "gmail", toolName: "read_message" },
    },
  });
  configure([denial(1), denial(1), denial(2)], { FAKE_CODEX_USER_AGENT: "codex_cli_rs/0.170.0" });
  await start();

  const calls = () => JSON.parse(readFileSync(join(home, "codex-dump.json"), "utf8")).calls as any[];
  for (const behavior of ["deny", "allow"] as const) {
    const created = (await api("POST", "/api/bots")).body.bot;
    expect((await api("PATCH", `/api/bots/${created.id}`, { modelSelection: { instanceId: "codex", model: "fake-model" } })).status).toBe(200);
    expect((await api("PATCH", `/api/bots/${created.id}/tasks/${created.threadId}`, { approvalMode: "auto" })).status).toBe(200);
    expect((await api("POST", `/api/bots/${created.id}/messages`, { text: "Read my Gmail message" })).status).toBe(202);
    const read = async () => (await api("GET", "/api/bots")).body.bots.find((bot: any) => bot.id === created.id);
    const approvalCards = (bot: any) => bot.messages.filter((message: any) => message.card?.tool === "codex_review");
    await expect.poll(async () => approvalCards(await read()).length, { timeout: 8000 }).toBe(1);
    const [message] = approvalCards(await read());
    expect(message.card.subtitle).toContain("gmail · read_message");
    expect(message.card.subtitle).toContain("may disclose a private link");
    expect(message.card.subtitle).not.toContain("private-token");
    expect(calls().filter(call => call.method === "turn/start")).toHaveLength(1);
    expect(calls().some(call => call.method === "thread/approveGuardianDeniedAction")).toBe(false);

    const response = await api("POST", `/api/threads/${created.threadId}/respond`, { requestId: message.card.requestId, behavior });
    expect(response.status).toBe(200);
    await expect.poll(async () => (await read()).busy, { timeout: 8000 }).toBe(false);
    const approvals = calls().filter(call => call.method === "thread/approveGuardianDeniedAction");
    const turns = calls().filter(call => call.method === "turn/start");
    expect(approvals).toHaveLength(behavior === "allow" ? 1 : 0);
    expect(turns).toHaveLength(behavior === "allow" ? 2 : 1);
    expect(turns.every(call => call.params.approvalsReviewer === "auto_review")).toBe(true);
    expect(approvalCards(await read())).toHaveLength(1);
    if (behavior === "allow") {
      expect(approvals[0].params.event).toMatchObject({
        id: "denied-1", target_item_id: "tool-1", turn_id: "turn-1", status: "denied",
        action: { type: "mcp_tool_call", server: "gmail", tool_name: "read_message" },
      });
      expect(turns[1].params.input[0].text).toContain("Retry only the specific denied action");
      expect(turns[1].params.input[0].text).not.toContain("Read my Gmail message");
    }
  }
}, 35_000);
