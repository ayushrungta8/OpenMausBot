package com.openmausbot.companion.storage

import android.content.Context
import android.content.SharedPreferences
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatMode
import com.openmausbot.companion.core.ConversationRouting
import com.openmausbot.companion.core.QuickReply
import com.openmausbot.companion.core.forTask
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemePreference(val key: String, val label: String) {
    SYSTEM("system", "Follow system"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
}

enum class ListDensity(val key: String, val label: String) {
    COMPACT("compact", "Compact"),
    STANDARD("standard", "Standard"),
    COMFORTABLE("comfortable", "Comfortable"),
}

/**
 * Phone-local controls for app appearance and conversation presentation.
 *
 * These are intentionally separate from pairing and from the encrypted token
 * store: they are presentation choices, not capabilities of the paired
 * computer. One instance is placed in [CompanionEnvironment], so Settings and
 * an already-open chat observe the same values immediately.
 */
class ChatPreferences(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE),
    )

    private val _activityDetail = MutableStateFlow(
        prefs.getString(ACTIVITY_DETAIL, null)?.let(ActivityDetail::fromWire) ?: ActivityDetail.REDUCED,
    )
    val activityDetail: StateFlow<ActivityDetail> = _activityDetail.asStateFlow()

    private val _theme = MutableStateFlow(
        prefs.getString(THEME, null).let { saved ->
            ThemePreference.entries.firstOrNull { it.key == saved } ?: ThemePreference.SYSTEM
        },
    )
    val theme: StateFlow<ThemePreference> = _theme.asStateFlow()

    private val _pushReplyPreviews = MutableStateFlow(prefs.getBoolean(PUSH_REPLY_PREVIEWS, true))
    val pushReplyPreviews: StateFlow<Boolean> = _pushReplyPreviews.asStateFlow()

    fun setPushReplyPreviews(enabled: Boolean) {
        if (_pushReplyPreviews.value == enabled) return
        prefs.edit().putBoolean(PUSH_REPLY_PREVIEWS, enabled).apply()
        _pushReplyPreviews.value = enabled
    }

    private val _showBotCards = MutableStateFlow(prefs.getBoolean(SHOW_BOT_CARDS, false))
    val showBotCards: StateFlow<Boolean> = _showBotCards.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.getBoolean(HAPTICS_ENABLED, true))
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    private val _colorMyMessages = MutableStateFlow(prefs.getBoolean(COLOR_MY_MESSAGES, true))
    val colorMyMessages: StateFlow<Boolean> = _colorMyMessages.asStateFlow()

    private val _listDensity = MutableStateFlow(
        ListDensity.entries.firstOrNull { it.key == prefs.getString(LIST_DENSITY, null) } ?: ListDensity.STANDARD,
    )
    val listDensity: StateFlow<ListDensity> = _listDensity.asStateFlow()

    private val _quickReplies = MutableStateFlow(
        prefs.getString(QUICK_REPLIES, null)?.let(QuickReply::decode) ?: emptyList(),
    )
    val quickReplies: StateFlow<List<QuickReply>> = _quickReplies.asStateFlow()

    private val chatModeFlows = mutableMapOf<Pair<String, String>, MutableStateFlow<ChatMode>>()
    private val defaultChatMode = MutableStateFlow(ChatMode.MAIN).asStateFlow()

    fun setActivityDetail(detail: ActivityDetail) {
        if (_activityDetail.value == detail && prefs.contains(ACTIVITY_DETAIL)) return
        // The value is small and changed only from Settings. Commit makes a
        // selection durable before a process recreation can observe it.
        prefs.edit().putString(ACTIVITY_DETAIL, detail.wireValue).commit()
        _activityDetail.value = detail
    }

    fun setTheme(theme: ThemePreference) {
        if (_theme.value == theme) return
        prefs.edit().putString(THEME, theme.key).apply()
        _theme.value = theme
    }

    fun setShowBotCards(showCards: Boolean) {
        if (_showBotCards.value == showCards) return
        prefs.edit().putBoolean(SHOW_BOT_CARDS, showCards).apply()
        _showBotCards.value = showCards
    }

    fun setHapticsEnabled(enabled: Boolean) {
        if (_hapticsEnabled.value == enabled) return
        prefs.edit().putBoolean(HAPTICS_ENABLED, enabled).apply()
        _hapticsEnabled.value = enabled
    }

    fun setColorMyMessages(enabled: Boolean) {
        if (_colorMyMessages.value == enabled) return
        prefs.edit().putBoolean(COLOR_MY_MESSAGES, enabled).apply()
        _colorMyMessages.value = enabled
    }

    fun setListDensity(density: ListDensity) {
        if (_listDensity.value == density) return
        prefs.edit().putString(LIST_DENSITY, density.key).apply()
        _listDensity.value = density
    }

    fun setQuickReplies(replies: List<QuickReply>) {
        // Save even an empty selection so it can be distinguished from a fresh install.
        val encoded = QuickReply.encode(replies)
        if (_quickReplies.value == replies && prefs.getString(QUICK_REPLIES, null) == encoded) return
        prefs.edit().putString(QUICK_REPLIES, encoded).commit()
        _quickReplies.value = replies
    }

    fun resetQuickReplies() = setQuickReplies(QuickReply.DEFAULTS)

    fun lastShareDestination(connectionId: String): String? =
        prefs.getString(destinationKey(connectionId), null)?.takeIf(String::isNotBlank)

    fun setLastShareDestination(connectionId: String, destinationId: String) {
        val key = destinationKey(connectionId)
        if (prefs.getString(key, null) == destinationId) return
        prefs.edit().putString(key, destinationId).commit()
    }

    /** Only a generic roster tap restores this preference; explicit links keep their target. */
    fun restoringThread(chat: Chat, connectionId: String?): Chat {
        if (chat !is Chat.BotChat || connectionId == null) return chat
        val threadId = prefs.getString(threadKey(connectionId, chat.id), null) ?: return chat
        return chat.bot.forTask(threadId)?.let(Chat::BotChat) ?: chat
    }

    fun rememberThread(chat: Chat, connectionId: String?) {
        if (chat !is Chat.BotChat || connectionId == null) return
        val key = threadKey(connectionId, chat.id)
        if (prefs.getString(key, null) != chat.threadId) {
            prefs.edit().putString(key, chat.threadId).commit()
        }
    }

    fun chatMode(connectionId: String?, botId: String): ChatMode {
        if (connectionId.isNullOrBlank() || botId.isBlank()) return ChatMode.MAIN
        return ChatMode.fromWire(prefs.getString(chatModeKey(connectionId, botId), null))
    }

    fun chatModeFlow(connectionId: String?, botId: String): StateFlow<ChatMode> {
        if (connectionId.isNullOrBlank() || botId.isBlank()) return defaultChatMode
        return synchronized(chatModeFlows) {
            chatModeFlows.getOrPut(connectionId to botId) {
                MutableStateFlow(chatMode(connectionId, botId))
            }.asStateFlow()
        }
    }

    fun setChatMode(connectionId: String?, botId: String, mode: ChatMode) {
        if (connectionId.isNullOrBlank() || botId.isBlank()) return
        val key = chatModeKey(connectionId, botId)
        if (prefs.getString(key, null) != mode.wireValue) {
            prefs.edit().putString(key, mode.wireValue).commit()
        }
        synchronized(chatModeFlows) {
            chatModeFlows[connectionId to botId]?.value = mode
        }
    }

    fun resolvingEntryThread(chat: Chat, connectionId: String?): Chat {
        if (chat !is Chat.BotChat) return chat
        val mode = chatMode(connectionId, chat.id)
        val rememberedThreadId = if (connectionId != null) {
            prefs.getString(threadKey(connectionId, chat.id), null)
        } else {
            null
        }
        return ConversationRouting.resolveBotEntry(
            bot = chat.bot,
            mode = mode,
            rememberedThreadId = rememberedThreadId,
        )
    }

    companion object {
        const val NAME = "openmaus.chat-preferences"
        const val FILE = "$NAME.xml"
        private const val ACTIVITY_DETAIL = "companion.prefs.activityDetail"
        private const val QUICK_REPLIES = "companion.prefs.quickReplies"
        private const val PUSH_REPLY_PREVIEWS = "companion.prefs.pushReplyPreviews"
        private const val SHOW_BOT_CARDS = "companion.prefs.showBotCards"
        private const val HAPTICS_ENABLED = "companion.prefs.hapticsEnabled"
        private const val COLOR_MY_MESSAGES = "companion.prefs.colorMyMessages"
        private const val LIST_DENSITY = "companion.prefs.listDensity"
        private const val THEME = "companion.prefs.theme"

        private fun threadKey(connectionId: String, botId: String): String =
            "thread.last-opened.${connectionId.length}:$connectionId$botId"

        private fun chatModeKey(connectionId: String, botId: String): String =
            "chat.mode.${connectionId.length}:$connectionId$botId"

        private fun destinationKey(connectionId: String): String =
            "share.last-destination.$connectionId"
    }
}
