package com.openmausbot.companion.ui

import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatMode
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.Sender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ChatThreadControlsTest {
    private val botChat = Chat.BotChat(bot())
    private val groupChat = Chat.RoomChat(
        room().copy(dm = false, tasks = listOf(BotTask("thread-group", "Group thread", 0.0))),
    )

    @Test
    fun `multiple threads mode keeps bot thread actions`() {
        assertTrue(ChatThreadControls.showsThreadActions(botChat, ChatMode.MULTIPLE))
    }

    @Test
    fun `main chat hides thread actions`() {
        assertFalse(ChatThreadControls.showsThreadActions(botChat, ChatMode.MAIN))
    }

    @Test
    fun `groups never expose thread actions`() {
        assertTrue(groupChat.supportsTasks)
        assertFalse(ChatThreadControls.showsThreadActions(groupChat, ChatMode.MULTIPLE))
        assertFalse(ChatThreadControls.showsThreadActions(groupChat, ChatMode.MAIN))
    }

    @Test
    fun `sheet without thread actions keeps attachments, settings and share`() {
        val actions = ChatActions.sheet(
            botChat,
            hasPendingApproval = false,
            canAddAttachment = true,
            threadActions = false,
        )
        assertTrue(actions.none { it.id == ChatActionId.NEW_TASK || it.id == ChatActionId.TASKS })
        assertTrue(actions.any { it.id == ChatActionId.PHOTOS })
        assertTrue(actions.any { it.id == ChatActionId.SETTINGS })
        assertTrue(actions.any { it.id == ChatActionId.SHARE_MARKDOWN })
        assertTrue(actions.any { it.id == ChatActionId.SHARE_JSON })
    }

    @Test
    fun `group sheet can omit thread actions while keeping its share choices`() {
        val actions = ChatActions.sheet(
            groupChat,
            hasPendingApproval = false,
            canAddAttachment = true,
            threadActions = false,
        )
        assertEquals(
            listOf(ChatActionId.PHOTOS, ChatActionId.FILES, ChatActionId.SHARE_MARKDOWN, ChatActionId.SHARE_JSON),
            actions.map { it.id },
        )
    }
}

class ApprovalDetailsTest {
    private val routine = """
        Action: Run routine now
        Name: Voice Inbox to Tasks and Calendar
        Schedule: Now
        Next run: Dec 15, 2026, 8:41 PM
        Runs on: Bot’s current model, where it usually works
        Model: opencodeGo / openrouter/deepseek/deepseek-v4.1-flash-1017
        Run limit: 45 minutes
        Continuity: Each run continues the previous run's conversation
        While busy: Skip overlapping scheduled occurrences
        On startup: Also runs once each time OpenMausBot starts

        Instructions:
        Process the voice recordings in Ayush's Google Drive Voice Inbox and turn each one into Google Tasks entries.
    """.trimIndent()

    @Test
    fun `routine approvals show a compact decision summary and hide instructions`() {
        val presentation = ApprovalDetails.of(routine)
        assertTrue(presentation.compact)
        assertTrue(presentation.summary.contains("Action: Run routine now"))
        assertTrue(presentation.summary.contains("Name: Voice Inbox to Tasks and Calendar"))
        assertTrue(presentation.summary.contains("Schedule: Now"))
        assertTrue(presentation.summary.contains("Next run: Dec 15, 2026, 8:41 PM"))
        assertTrue(presentation.summary.contains("Run limit: 45 minutes"))
        assertFalse(presentation.summary.contains("Instructions:"))
        assertFalse(presentation.summary.contains("Process the voice recordings"))
        assertTrue(presentation.showLabel.isNotBlank())
        assertTrue(presentation.hideLabel.isNotBlank())
    }

    @Test
    fun `the complete routine detail including instructions stays available on demand`() {
        val presentation = ApprovalDetails.of(routine)
        assertEquals(routine, presentation.detail)
        assertTrue(presentation.detail.contains("Instructions:\nProcess the voice recordings"))
        assertTrue(presentation.detail.contains("Model: opencodeGo"))
        assertTrue(presentation.detail.contains("Continuity:"))
    }

    @Test
    fun `other approval cards keep their own full subtitle`() {
        val subtitle = "Run this shell command?\nrm -rf ./build"
        val presentation = ApprovalDetails.of(subtitle)
        assertFalse(presentation.compact)
        assertEquals(subtitle, presentation.summary)
        assertEquals(subtitle, presentation.detail)
    }

    @Test
    fun `an instructions heading without routine fields is not treated as a routine`() {
        val subtitle = "Instructions:\nDo the thing"
        assertFalse(ApprovalDetails.of(subtitle).compact)
    }
}

class MessageBubbleStyleTest {
    private fun userMessage(sender: Sender? = null) = Message(
        id = "m1",
        role = Message.Role.USER,
        kind = Message.Kind.TEXT,
        at = 0.0,
        text = "Hello",
        from = sender,
    )

    @Test
    fun `bot chat uses the bot mascot color for outgoing bubbles`() {
        val chat = Chat.BotChat(bot().copy(color = "purple"))
        assertEquals("purple", MessageBubbleStyle.outgoingAccent(chat, userMessage()))
        for (dark in listOf(true, false)) {
            val colored = MessageBubbleStyle.outgoing(chat, userMessage(), colorMyMessages = true, dark = dark)
            assertEquals(BubbleColor.outgoing("purple", dark), colored)
        }
    }

    @Test
    fun `room messages use the sender color and otherwise the room color`() {
        val group = Chat.RoomChat(room())
        val sender = Sender(botId = "bot-1", name = "Scout", color = "coral")
        assertEquals("coral", MessageBubbleStyle.outgoingAccent(group, userMessage(sender)))
        assertEquals(group.color, MessageBubbleStyle.outgoingAccent(group, userMessage()))
    }

    @Test
    fun `disabling color my messages returns the neutral wash in both themes`() {
        val chat = Chat.BotChat(bot().copy(color = "coral"))
        for (dark in listOf(true, false)) {
            val colored = MessageBubbleStyle.outgoing(chat, userMessage(), colorMyMessages = true, dark = dark)
            val neutral = MessageBubbleStyle.outgoing(chat, userMessage(), colorMyMessages = false, dark = dark)
            assertNotEquals(colored.fill, neutral.fill)
            assertEquals(BubbleColor.outgoing("coral", dark).fill, colored.fill)
        }
    }
}

class HapticPatternTest {
    @Test
    fun `every cue has a non-empty pattern with matching amplitudes`() {
        for (cue in HapticCue.entries) {
            val pattern = CompanionHaptics.pattern(cue)
            assertTrue(pattern.timingsMs.indices.any { it % 2 == 1 && pattern.timingsMs[it] > 0L },
                "$cue has no on period on devices without amplitude control")
            assertEquals(pattern.timingsMs.size, pattern.amplitudes.size, "$cue amplitude count")
        }
    }

    @Test
    fun `select, send and success feel different`() {
        val feels = HapticCue.entries.map { cue ->
            val pattern = CompanionHaptics.pattern(cue)
            pattern.timingsMs.toList() to pattern.amplitudes.toList()
        }
        assertEquals(HapticCue.entries.size, feels.toSet().size)
    }

    @Test
    fun `a cue only plays when the preference is on and the device has a vibrator`() {
        for (cue in HapticCue.entries) {
            assertTrue(CompanionHaptics.plays(enabled = true, hasVibrator = true, cue = cue))
            assertFalse(CompanionHaptics.plays(enabled = false, hasVibrator = true, cue = cue))
            assertFalse(CompanionHaptics.plays(enabled = true, hasVibrator = false, cue = cue))
        }
    }
}

class QuickRepliesPolicyTest {
    @Test
    fun `the editor explains its shared scope and where replies appear in chat`() {
        assertTrue(QuickRepliesPolicy.SCOPE.contains("every chat on this phone"))
        assertTrue(QuickRepliesPolicy.SCOPE.contains("empty message field"))
    }

    @Test
    fun `the empty editor shows a concrete example reply`() {
        val example = QuickRepliesPolicy.emptyExample()
        assertTrue(example.contains("Show diff"))
        assertTrue(example.contains("Show latest git diff"))
    }

    @Test
    fun `reordering stops at the ends of the list`() {
        assertFalse(QuickRepliesPolicy.canMoveUp(0))
        assertTrue(QuickRepliesPolicy.canMoveUp(1))
        assertFalse(QuickRepliesPolicy.canMoveDown(0, 1))
        assertTrue(QuickRepliesPolicy.canMoveDown(0, 2))
        assertFalse(QuickRepliesPolicy.canMoveDown(1, 2))
    }
}
