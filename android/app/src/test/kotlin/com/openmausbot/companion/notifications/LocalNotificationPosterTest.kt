package com.openmausbot.companion.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import com.openmausbot.companion.core.NotificationFrame
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalNotificationPosterTest {
    @Test
    fun `same bot notifications replace in place across kinds while other bots stay separate`() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val poster = LocalNotificationPoster(context)
        val first = NotificationFrame("done", "scout", "Scout", "thread-1", "Scout finished", "First reply")
        val question = first.copy(kind = "question", threadId = "thread-2", title = "Scout has a question", body = "Which one?")
        val approval = first.copy(kind = "approval", threadId = "thread-3", title = "Scout needs approval", body = "Allow deploy?")
        val latest = first.copy(threadId = "thread-4", body = "Latest reply")
        val other = first.copy(botId = "atlas", botName = "Atlas", title = "Atlas finished")

        poster.deliver(first, 10)
        assertEquals(1, shadowOf(manager).allNotifications.size)

        poster.deliver(question, 11)
        val afterQuestion = shadowOf(manager).allNotifications.single()
        assertEquals(question.title, afterQuestion.extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        poster.deliver(approval, 12)
        val afterApproval = shadowOf(manager).allNotifications.single()
        assertEquals(approval.title, afterApproval.extras.getCharSequence(Notification.EXTRA_TITLE).toString())

        poster.deliver(other, 13)
        poster.deliver(latest, 14)

        val notifications = shadowOf(manager).allNotifications.associateBy {
            it.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        }
        assertEquals(2, shadowOf(manager).allNotifications.size)
        assertEquals(setOf(latest.title, other.title), notifications.keys)
        val updated = notifications.getValue(latest.title)
        assertEquals(latest.body, updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val target = shadowOf(updated.contentIntent).savedIntent.notificationTarget()
        assertEquals(latest.botId, target?.botId)
        assertEquals(latest.threadId, target?.threadId)
    }
}
