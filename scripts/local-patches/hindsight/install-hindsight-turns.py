"""Apply the OpenMaus turn memory bridge to the installed 0.1.186 server."""
from pathlib import Path
import json
import shutil
import sys

target, module, backup = map(Path, sys.argv[1:4])
version = json.loads((target.parents[2] / "package.json").read_text())["version"]
if version != "0.1.186":
    raise SystemExit("Review the OpenMaus turn hooks for version " + version)
source = (Path(sys.argv[4]) if len(sys.argv) > 4 else target).read_text()
marker = 'import { createHindsightTurns } from "./hindsight-turns.mjs";'
if marker in source:
    raise SystemExit("Hindsight bridge already installed")
def change(old, new):
    global source
    if source.count(old) != 1:
        raise SystemExit("Turn hook anchor changed: " + old.splitlines()[0])
    source = source.replace(old, new)
change("const cfg = loadConfig();", "const cfg = loadConfig();\n"
       "const hindsightTurns = createHindsightTurns({ connector: () => cfg.mcpServers?.hindsight, dataDir: DATA_DIR, redact: redactSecretsInText });")
capture_start = source.index("const ROOM_CAPTURE_LINES =")
capture_end = source.index("const ", source.index("memory upkeep: could not queue a turn for capture", capture_start))
capture_anchor = "    try {\n        const room = store.groupByThread(event.threadId);"
part = source[capture_start:capture_end]
assert part.count(capture_anchor) == 1
part = part.replace(capture_anchor, """    try {
        const memoryReply = store.activePath(event.threadId).findLast(message =>
            message.role === "bot" && message.kind === "text" && message.turnId === event.turnId);
        const memoryBot = memoryReply?.from?.botId ?? store.botByThread(event.threadId)?.id;
        if (memoryBot && memoryReply?.text) {
            hindsightTurns.complete({botId: memoryBot, threadId: event.threadId,
                turnId: event.turnId, reply: memoryReply.text});
        }
        const room = store.groupByThread(event.threadId);""")
source = source[:capture_start] + part + source[capture_end:]
change("            const recalled = autoRecallPrompt(bot, threadId, resolvedImages.text, {",
       """            const sharedMemoryAudience = !CLOUD_TEAM && !confined && !apiFenced &&
                !opts?.sender && !userMessage.sender && !userMessage.relayed &&
                !routines?.runForThread(threadId)?.webhookId && (!CLOUD_HOME || !threadScoped(bot.id, threadId)) && (!CLOUD_PERSONAL || cloudOwnerOnlyThread(threadId));
            const sharedRecall = await hindsightTurns.recall({
                botId: bot.id, threadId, message: resolvedImages.text || setupText,
                sharedAudience: sharedMemoryAudience,
                recent: activeMessages.filter(m => m.id !== userMessage.id && m.kind === "text" &&
                    (m.role === "bot" || m.role === "user") && !m.sender && !m.peerAsk && !m.aside && !m.webhookPost).slice(-4),
            });
            const recalled = sharedRecall || autoRecallPrompt(bot, threadId, resolvedImages.text, {""")
change("        const outcome = await new Promise((resolve) => {\n",
       """        const roomSharedRecall = await hindsightTurns.recall({
            botId: readyBot.id, threadId, message: resolvedLatestImages.text,
            sharedAudience: false, recent: [],
        });
        const outcome = await new Promise((resolve) => {
""")
change('            const roomRecalled = cardContinuation ? "" : autoRecallPrompt(bot, threadId, resolvedLatestImages.text, { conversations: false, userName });',
       '            const roomRecalled = roomSharedRecall || (cardContinuation ? "" : autoRecallPrompt(bot, threadId, resolvedLatestImages.text, { conversations: false, userName }));')
backup.mkdir(mode=0o700, parents=True, exist_ok=False)
shutil.copy2(target, backup / target.name)
shutil.copy2(module, target.with_name("hindsight-turns.mjs"))
if source.startswith("#!"):
    first, source = source.split("\n", 1)
    source = first + "\n" + marker + "\n" + source
else:
    source = marker + "\n" + source
tmp = target.with_suffix(".hindsight-new")
tmp.write_text(source)
tmp.chmod(target.stat().st_mode & 0o777)
tmp.replace(target)
