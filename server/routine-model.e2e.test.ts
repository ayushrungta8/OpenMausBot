import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { expect, it } from "vitest";
import { launchVerificationServer, runControlOmb } from "../scripts/control-omb.ts";

it("runs scheduled and webhook automations on their selected models and lets them return to the bot default", async () => {
  const fixture = await launchVerificationServer(process.env, undefined, undefined, undefined, undefined, { scripted: true });
  const api = async (method: string, path: string, body?: unknown) => {
    const response = await fetch(`${fixture.info.url}${path}`, { method,
      headers: { "content-type": "application/json", origin: fixture.info.url },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    return { status: response.status, body: await response.json() as any };
  };
  const cli = (...args: string[]) => runControlOmb([...args, "--url", fixture.info.url]) as Promise<any>;
  try {
    const { bot } = await cli("new-bot", "--name", "Routine model fixture");
    writeFileSync(join(fixture.info.dataDir, "room-plan.json"), JSON.stringify({ [bot.id]: { steps: [], reply: "Checked." } }));
    const own = { instanceId: bot.modelSelection.instanceId, model: `${bot.modelSelection.model}-routine` };
    const created = await api("POST", "/api/routines", { name: "Inbox sweep", prompt: "Sweep the inbox", botId: bot.id,
      schedule: { type: "daily", time: "09:00", weekdays: [1] }, modelSelection: own });
    expect(created.status, JSON.stringify(created.body)).toBe(201);
    expect(created.body.routine.modelSelection).toEqual(own);
    const run = (await api("POST", `/api/routines/${created.body.routine.id}/run`)).body.run;
    await expect.poll(async () => (await api("GET", "/api/routines")).body.runs.find((item: any) => item.id === run.id)?.status,
      { timeout: 20_000 }).toBe("completed");
    const threadId = (await api("GET", "/api/routines")).body.runs.find((item: any) => item.id === run.id).threadId;
    const task = (await api("GET", "/api/bots")).body.bots.find((each: any) => each.id === bot.id).tasks.find((item: any) => item.threadId === threadId);
    expect(task.modelSelection).toEqual(own);
    await expect.poll(() => existsSync(fixture.fixtureDumpPath), { timeout: 30_000 }).toBe(true);
    const { argv } = JSON.parse(readFileSync(fixture.fixtureDumpPath, "utf8")) as { argv: string[] };
    expect(argv[argv.indexOf("--model") + 1]).toBe(own.model);
    expect((await api("GET", "/api/bots")).body.bots.find((item: any) => item.id === bot.id).modelSelection).toEqual(bot.modelSelection);

    const clear = await api("PATCH", `/api/routines/${created.body.routine.id}`, {
      modelSelection: null, schedule: { type: "once", at: Date.now() + 3000 },
    });
    expect(clear.status, JSON.stringify(clear.body)).toBe(200);
    expect(clear.body.routine).not.toHaveProperty("modelSelection");
    await expect.poll(async () => {
      const runs = (await api("GET", "/api/routines")).body.runs;
      return runs.find((item: any) => item.routineId === created.body.routine.id && item.triggerSource === "schedule")?.status;
    }, { timeout: 25_000 }).toBe("completed");
    expect(JSON.parse(readFileSync(fixture.fixtureDumpPath, "utf8")).argv).toContain(bot.modelSelection.model);

    const webhookModel = { ...own, model: `${bot.modelSelection.model}-webhook` };
    const webhook = await api("POST", "/api/webhooks", {
      name: "Incoming order", prompt: "Summarize the order", botId: bot.id, sameConversation: true, modelSelection: webhookModel,
    });
    expect(webhook.status, JSON.stringify(webhook.body)).toBe(201);
    expect(webhook.body.webhook.modelSelection).toEqual(webhookModel);
    const deliver = async (id: string) => {
      const receipt = await fetch(webhook.body.credential.url, {
        method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ order: id }),
      });
      expect(receipt.status).toBe(202);
      const { runId } = await receipt.json() as { runId: string };
      const findRun = async () => (await api("GET", "/api/routines")).body.runs.find((item: any) => item.id === runId);
      await expect.poll(async () => (await findRun())?.status, { timeout: 20_000 }).toBe("completed");
      return (await findRun()).threadId;
    };
    const argvModel = () => {
      const args: string[] = JSON.parse(readFileSync(fixture.fixtureDumpPath, "utf8")).argv;
      return args[args.indexOf("--model") + 1];
    };
    const first = await deliver("1");
    expect(argvModel()).toBe(webhookModel.model);
    expect(await deliver("2")).toBe(first);
    const clearedWebhook = await api("PATCH", `/api/webhooks/${webhook.body.webhook.id}`, { modelSelection: null });
    expect(clearedWebhook.status).toBe(200);
    expect(clearedWebhook.body.webhook).not.toHaveProperty("modelSelection");
    expect(await deliver("3")).not.toBe(first);
    expect(argvModel()).toBe(bot.modelSelection.model);
    const refused = await api("POST", "/api/routines", { name: "Inbox sweep", prompt: "Sweep the inbox", botId: bot.id,
      schedule: { type: "daily", time: "09:00", weekdays: [1] }, modelSelection: { instanceId: own.instanceId, model: own.model, effort: "galaxy" } });
    expect(refused).toMatchObject({ status: 400, body: { error: 'effort "galaxy" is not recognized' } });
  } finally {
    await fixture.close();
  }
}, 120_000);
