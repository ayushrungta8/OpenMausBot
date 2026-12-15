package com.openmausbot.companion.notifications

import com.openmausbot.companion.core.NotificationFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationMappingTest {
    @Test
    fun blockingKindsUseHighImportanceChannel() {
        val approval = frame("approval")
        val question = frame("question")
        assertEquals(NotificationMapping.CHANNEL_BLOCKING, NotificationMapping.channelId(approval))
        assertEquals(NotificationMapping.CHANNEL_BLOCKING, NotificationMapping.channelId(question))
        assertTrue(NotificationMapping.isHighImportance(approval))
        assertTrue(NotificationMapping.isHighImportance(question))
    }

    @Test
    fun doneAndRoutineUseNormalChannels() {
        assertEquals(NotificationMapping.CHANNEL_DONE, NotificationMapping.channelId(frame("done")))
        assertEquals(
            NotificationMapping.CHANNEL_ROUTINE_FAILED,
            NotificationMapping.channelId(frame("routine-failed")),
        )
        assertFalse(NotificationMapping.isHighImportance(frame("done")))
    }

    @Test
    fun sameBotNotificationsShareOneTagAcrossKinds() {
        val tags = listOf("done", "question", "approval", "sign-in").map { kind ->
            NotificationMapping.notificationTag(
                frame(kind, threadId = "thread-$kind", title = "title $kind"),
                42,
            )
        }
        assertEquals(setOf("openmaus:bot:b1"), tags.toSet())
    }

    @Test
    fun blankBotIdFallsBackToThreadAndSequenceOrTitle() {
        val notification = frame("approval", threadId = "thread-9", title = "Allow?").copy(botId = " ")
        assertEquals("openmaus.thread-9.42", NotificationMapping.notificationTag(notification, 42))
        assertEquals("openmaus.thread-9.Allow?", NotificationMapping.notificationTag(notification, null))
    }

    private fun frame(
        kind: String,
        threadId: String = "t1",
        title: String = "title",
    ) = NotificationFrame(
        kind = kind,
        botId = "b1",
        botName = "Scout",
        threadId = threadId,
        title = title,
        body = "body",
    )
}
