package com.openmausbot.companion.storage

import android.content.Context
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.ui.bot
import com.openmausbot.companion.ui.room
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.QuickReply
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Local chat choices survive the Activity/process boundary and stay non-secret. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatPreferencesTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun store(name: String): ChatPreferences = ChatPreferences(
        context.getSharedPreferences(name, Context.MODE_PRIVATE),
    )

    @Test
    fun `haptics default to on and can be turned off persistently`() {
        val name = "haptic-feedback"
        val preferences = store(name)
        assertEquals(true, preferences.hapticsEnabled.value)
        preferences.setHapticsEnabled(false)
        assertEquals(false, preferences.hapticsEnabled.value)
        val reopened = store(name)
        assertEquals(false, reopened.hapticsEnabled.value)
        reopened.setHapticsEnabled(true)
        assertEquals(true, store(name).hapticsEnabled.value)
    }

    @Test
    fun `push reply previews default to on and can be turned off persistently`() {
        val name = "push-reply-previews"
        val preferences = store(name)
        assertEquals(true, preferences.pushReplyPreviews.value)
        preferences.setPushReplyPreviews(false)
        assertEquals(false, preferences.pushReplyPreviews.value)
        assertEquals(false, store(name).pushReplyPreviews.value)
    }

    @Test
    fun `message color and list density preserve defaults and explicit preferences`() {
        val name = "chat-presentation"
        val preferences = store(name)
        assertEquals(true, preferences.colorMyMessages.value)
        assertEquals(ListDensity.STANDARD, preferences.listDensity.value)
        preferences.setColorMyMessages(false)
        preferences.setListDensity(ListDensity.COMPACT)
        val reopened = store(name)
        assertEquals(false, reopened.colorMyMessages.value)
        assertEquals(ListDensity.COMPACT, reopened.listDensity.value)
    }

    @Test
    fun `theme follows the system by default and persists explicit choices`() {
        val name = "appearance-theme"
        val preferences = store(name)
        assertEquals(ThemePreference.SYSTEM, preferences.theme.value)

        preferences.setTheme(ThemePreference.DARK)
        assertEquals(ThemePreference.DARK, preferences.theme.value)
        val reopened = store(name)
        assertEquals(ThemePreference.DARK, reopened.theme.value)

        reopened.setTheme(ThemePreference.SYSTEM)
        assertEquals(ThemePreference.SYSTEM, store(name).theme.value)
    }

    @Test
    fun `activity detail survives a new preferences instance`() {
        val name = "chat-activity-detail"
        store(name).setActivityDetail(ActivityDetail.HIDDEN)

        assertEquals(ActivityDetail.HIDDEN, store(name).activityDetail.value)
    }

    @Test
    fun `an intentionally empty quick reply list stays empty after relaunch`() {
        val name = "chat-empty-quick-replies"
        store(name).setQuickReplies(emptyList())

        assertEquals(emptyList(), store(name).quickReplies.value)
    }

    @Test
    fun `custom quick replies persist in their selected order`() {
        val name = "chat-custom-quick-replies"
        val replies = listOf(
            QuickReply(id = "deploy", title = "Deploy", prompt = "Deploy staging", icon = "send"),
            QuickReply(id = "logs", title = "Logs", prompt = "Show logs", icon = "document"),
        )
        store(name).setQuickReplies(replies)

        assertEquals(replies, store(name).quickReplies.value)
    }

    @Test
    fun `last share destination is remembered per computer`() {
        val name = "chat-share-destination"
        val prefs = store(name)
        assertEquals(null, prefs.lastShareDestination("air"))
        prefs.setLastShareDestination("air", "bot:vision")
        prefs.setLastShareDestination("pro", "channel:team")
        assertEquals("bot:vision", store(name).lastShareDestination("air"))
        assertEquals("channel:team", store(name).lastShareDestination("pro"))
    }
    @Test
    fun `last bot thread survives relaunch and is isolated per computer and bot`() {
        val name = "chat-last-thread"
        val bot = bot().copy(tasks = listOf(BotTask(threadId = "chosen", title = "Chosen", createdAt = 0.0)))
        val chat = Chat.BotChat(bot)
        store(name).rememberThread(Chat.BotChat(bot.forTask("chosen")!!), "computer-one")
        val restored = store(name)
        assertEquals("chosen", restored.restoringThread(chat, "computer-one").threadId)
        assertEquals(chat.threadId, restored.restoringThread(chat, "computer-two").threadId)
        assertEquals(chat.threadId, restored.restoringThread(Chat.BotChat(bot.copy(id = "other")), "computer-one").threadId)
        assertEquals(chat.threadId, restored.restoringThread(chat, null).threadId)
    }

    @Test
    fun `deleted threads fall back and room navigation remains shared`() {
        val prefs = store("chat-deleted-thread")
        val bot = bot().copy(tasks = listOf(BotTask(threadId = "deleted", title = "Deleted", createdAt = 0.0)))
        prefs.rememberThread(Chat.BotChat(bot.forTask("deleted")!!), "computer")
        assertEquals(bot.threadId, prefs.restoringThread(Chat.BotChat(bot.copy(tasks = listOf(BotTask(threadId = bot.threadId, title = "Default", createdAt = 0.0)))), "computer").threadId)
        val room = Chat.RoomChat(room())
        prefs.rememberThread(room, "computer")
        assertEquals(room, prefs.restoringThread(room, "computer"))
    }

}
