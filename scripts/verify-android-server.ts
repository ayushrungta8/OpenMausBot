import { spawn } from "node:child_process";
import { once } from "node:events";
import { fileURLToPath } from "node:url";
import { launchVerificationServer } from "./control-omb.ts";

const controller = new AbortController();
const cancel = () => controller.abort();
process.once("SIGINT", cancel);
process.once("SIGTERM", cancel);

const fixture = await launchVerificationServer(process.env, controller.signal);
try {
  const { url } = fixture.info;
  async function post(path: string, body: object) {
    const response = await fetch(url + path, {
      method: "POST",
      headers: { origin: url, "content-type": "application/json" },
      body: JSON.stringify(body),
      signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10_000)]),
    });
    if (!response.ok) throw new Error(`Fixture ${path} returned HTTP ${response.status}`);
    return await response.json();
  }

  const { bot } = await post("/api/bots", {});
  const { credential } = await post("/api/auth/pairing", {
    label: "Android integration test",
    scopes: ["client"],
  });
  if (typeof bot?.id !== "string" || typeof credential !== "string") {
    throw new Error("The fixture did not provide a bot and a pairing credential");
  }

  const gradle = spawn("./gradlew", [
    "--no-daemon", "--max-workers=2", ":core:cleanTest", ":core:test",
    "--tests", "*CompanionServerIntegrationTest",
  ], {
    cwd: fileURLToPath(new URL("../android/", import.meta.url)),
    env: {
      ...process.env,
      OPENMAUS_TEST_SERVER_URL: url,
      OPENMAUS_TEST_PAIRING_CREDENTIAL: credential,
      OPENMAUS_TEST_BOT_ID: bot.id,
    },
    stdio: "inherit",
    signal: controller.signal,
  });
  const [status] = await once(gradle, "exit");
  if (status !== 0) throw new Error("Android client verification did not pass");
} finally {
  await fixture.close();
}
