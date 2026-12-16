package com.openmausbot.companion.core

import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatSnapshotTest {
    private val bot = Bot(
        id = "bot",
        threadId = "selected",
        name = "Scout",
        title = "Assistant",
        description = "Description",
        notifications = true,
        color = "blue",
        unread = true,
        modelSelection = ModelSelection("instance", "model"),
        createdAt = 0.0,
        avatarUrl = "/api/attachments/scout.png",
        avatarCrop = AvatarCrop.CIRCLE,
        mainThreadId = "main",
        tasks = listOf(BotTask("main", "Main", 1.0), BotTask("recent", "Recent", 2.0)),
    )
    private val room = Room("room", "channel", "People", listOf(bot.id), GroupResponder("all"), "", true, 0.0)

    @Test
    fun roundTripKeepsRosterAndBoundedActiveHistory() {
        val main = (0..40).map { i ->
            message("m$i", i.toDouble(), parentId = if (i == 0) null else "m${i - 1}")
        }
        val state = CompanionState(
            bots = listOf(bot),
            rooms = listOf(room),
            messages = mapOf(
                "main" to (main + message("alternate", 41.0, parentId = "m33")),
                "recent" to listOf(message("recent-reply")),
                "channel" to listOf(message("channel-reply")),
                "orphan" to listOf(message("missing-owner")),
            ),
            cursor = "live-cursor",
            hasMore = mapOf("main" to true),
            activeLeafIds = mapOf("main" to "m40"),
        )
        val restored = restore(state)

        assertEquals("main", ConversationRouting.resolveMainThreadId(restored.bots.single()))
        assertEquals(AvatarCrop.CIRCLE, restored.bots.single().avatarCrop)
        assertEquals(bot.avatarUrl, restored.bots.single().avatarUrl)
        assertEquals(listOf(bot.id), restored.rooms.single().memberIds)
        assertEquals((11..40).map { "m$it" }, restored.visibleTranscript("main").map(Message::id))
        assertNull(restored.transcript("main").first().parentId)
        assertEquals("m39", restored.transcript("main").last().parentId)
        assertEquals("m40", restored.activeLeafIds["main"])
        assertEquals(listOf("recent-reply"), restored.visibleTranscript("recent").map(Message::id))
        assertEquals(listOf("channel-reply"), restored.visibleTranscript("channel").map(Message::id))
        assertFalse("orphan" in restored.messages)
        assertFalse(restored.hasLoadedPage("main"))
        assertNull(restored.cursor)
    }

    @Test
    fun leavesOnlyReadOnlyTextAndRosterFields() {
        val text = message("text").copy(
            text = "hello\n<attached-file path=\"private-attachment\" />\n![img](data:image/png;base64,inline-image)",
            attachments = listOf(MessageImageAttachment("image", "attachment-path")),
            queueId = "drained-queue",
            widget = JsonPrimitive("widget-payload"),
            peerAsk = JsonPrimitive("peer-request"),
        )
        val approval = message("approval", parentId = "text").copy(
            kind = Message.Kind.OPTIONS,
            card = OptionCard("Title", "Tool input", listOf("Allow"), requestId = "approval-secret"),
        )
        val screen = message("screen", parentId = "approval").copy(
            kind = Message.Kind.SCREEN, png = "private-screen",
        )
        val state = CompanionState(
            bots = listOf(bot.copy(
                avatarUrl = "https://example.com/?token=avatar-token",
                busy = true, waitingOnTeammate = true, activity = "bot-activity",
                alwaysAllow = listOf("allowed-command"),
                messages = listOf(message("duplicate-roster-transcript")),
                activeLeafId = screen.id,
                tasks = listOf(BotTask("main", "Main", 1.0, busy = true, unread = true)),
            )),
            rooms = listOf(room.copy(busyBotId = bot.id)),
            messages = mapOf(bot.threadId to listOf(text, approval, screen)),
            streaming = mapOf(bot.threadId to "running-stream"),
            reasoning = mapOf(bot.threadId to "running-reasoning"),
            pendingEdits = mapOf(bot.threadId to PendingEdit("text", "unsent-edit")),
        )
        val encoded = assertNotNull(ChatSnapshot.encode(state))
        val serialized = encoded.decodeToString()
        listOf(
            "private-attachment", "inline-image", "attachment-path", "drained-queue", "widget-payload",
            "peer-request", "approval-secret", "private-screen", "avatar-token", "bot-activity",
            "allowed-command", "duplicate-roster-transcript", "running-stream", "running-reasoning", "unsent-edit",
        ).forEach { assertFalse(it in serialized, it) }

        val restored = assertNotNull(ChatSnapshot.decode(encoded))
        assertFalse(restored.bots.single().unread)
        assertFalse(restored.rooms.single().unread)
        assertNull(restored.rooms.single().busyBotId)
        assertNull(restored.bots.single().tasks.orEmpty().single().busy)
        assertEquals(listOf("text", "approval", "screen"), restored.visibleTranscript(bot.threadId).map(Message::id))
        assertTrue(restored.visibleTranscript(bot.threadId).first().text.orEmpty().startsWith("hello"))
        assertTrue(restored.visibleTranscript(bot.threadId).all { it.card == null && it.png == null })
    }

    @Test
    fun savedPreviewKeepsTheConversationWhenTheLastRowsAreInternalOrAutomated() {
        val transcript = listOf(
            message("reply", text = "Our decision"),
            message("digest").copy(kind = Message.Kind.DIGEST),
            message("activity").copy(kind = Message.Kind.ACTIVITY),
            message("run", text = "A routine ran").copy(automated = true),
        )
        val saved = restore(CompanionState(bots = listOf(bot), messages = mapOf(bot.threadId to transcript)))
        assertEquals("Our decision", saved.chatSummaries().single().preview)
    }

    @Test
    fun oversizedTranscriptKeepsRecentThreadsAndMain() {
        val tasks = (1..40).map { BotTask("thread-$it", "Thread $it", it.toDouble()) }
        val longText = "🙂".repeat(40_000)
        val messages = tasks.associate { task ->
            task.threadId to (1..35).map {
                message("${task.threadId}-$it", task.createdAt, text = longText)
            }
        } + ("main" to listOf(message("main-id", 0.0)))
        val state = CompanionState(
            bots = listOf(bot.copy(tasks = tasks + BotTask("main", "Main", 0.0))),
            messages = messages,
        )

        val bytes = assertNotNull(ChatSnapshot.encode(state))
        assertTrue(bytes.size < 4 * 1024 * 1024)
        val restored = assertNotNull(ChatSnapshot.decode(bytes))
        assertEquals(32, restored.messages.size)
        assertEquals("main-id", restored.transcript("main").single().id)
        assertEquals("thread-40-35", restored.transcript("thread-40").last().id)
        assertTrue(restored.transcript("thread-40").last().text.orEmpty().length <= 8 * 1024)
        assertFalse("thread-1" in restored.messages)
    }

    @Test
    fun unreadableUnknownVersionAndOversizedSnapshotsAreRejected() {
        assertNull(ChatSnapshot.decode("{\"version\":".encodeToByteArray()))
        assertNull(ChatSnapshot.decode(byteArrayOf(0xC3.toByte(), 0x28)))
        assertNull(ChatSnapshot.decode("""{"version":2,"bots":[],"rooms":[],"threads":{}}""".encodeToByteArray()))
        assertNull(ChatSnapshot.decode(ByteArray(4 * 1024 * 1024 + 1)))
    }

    private fun restore(state: CompanionState): CompanionState =
        assertNotNull(ChatSnapshot.decode(assertNotNull(ChatSnapshot.encode(state))))

    private fun message(id: String, at: Double = 0.0, parentId: String? = null, text: String = "hello") =
        Message(id, Message.Role.BOT, Message.Kind.TEXT, at, text = text, parentId = parentId)
}
