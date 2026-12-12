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
    fun `bot replies replace the visible text and tap destination across threads`() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val poster = LocalNotificationPoster(context)
        val first = NotificationFrame("done", "scout", "Scout", "thread-1", "Scout finished", "First reply")
        val latest = first.copy(threadId = "thread-2", body = "Latest reply")
        val other = first.copy(botId = "atlas", botName = "Atlas", title = "Atlas finished")
        val approval = first.copy(kind = "approval", title = "Scout needs approval")

        poster.deliver(first, 10)
        poster.deliver(other, 11)
        poster.deliver(approval, 12)
        poster.deliver(latest, 13)

        val notifications = shadowOf(manager).allNotifications.associateBy {
            it.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        }
        assertEquals(3, shadowOf(manager).allNotifications.size)
        assertEquals(setOf(first.title, other.title, approval.title), notifications.keys)
        val updated = notifications.getValue(latest.title)
        assertEquals(latest.body, updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        val target = shadowOf(updated.contentIntent).savedIntent.notificationTarget()
        assertEquals(latest.botId, target?.botId)
        assertEquals(latest.threadId, target?.threadId)
    }
}
