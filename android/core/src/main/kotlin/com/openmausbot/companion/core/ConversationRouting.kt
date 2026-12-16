package com.openmausbot.companion.core

enum class ChatMode(val wireValue: String) {
    MAIN("main"),
    MULTIPLE("multiple"),
    ;

    companion object {
        fun fromWire(value: String?): ChatMode =
            entries.firstOrNull { it.wireValue == value } ?: MAIN
    }
}

object ConversationRouting {
    fun resolveMainThreadId(bot: Bot): String? =
        resolveMainBot(bot)?.threadId

    fun resolveMainBot(bot: Bot): Bot? {
        val candidate = bot.mainThreadId?.takeIf { it.isNotBlank() } ?: return null
        return bot.forTask(candidate)
    }

    fun resolveMainChat(bot: Bot): Chat.BotChat? =
        resolveMainBot(bot)?.let(Chat::BotChat)

    fun resolveMainTarget(bot: Bot): ChatTarget.Bot? =
        resolveMainBot(bot)?.let { ChatTarget.Bot(it.id, it.threadId) }

    fun resolveMainChat(state: CompanionState, botId: String): Chat.BotChat? =
        state.bot(botId)?.let(::resolveMainChat)

    fun isMainThread(bot: Bot, threadId: String = bot.threadId): Boolean =
        resolveMainThreadId(bot) == threadId

    fun resolveBotEntry(
        bot: Bot,
        mode: ChatMode = ChatMode.MAIN,
        rememberedThreadId: String? = null,
    ): Chat.BotChat {
        if (mode == ChatMode.MAIN) {
            resolveMainChat(bot)?.let { return it }
        }
        val remembered = rememberedThreadId
            ?.takeIf { it.isNotBlank() }
            ?.let(bot::forTask)
        return Chat.BotChat(remembered ?: bot)
    }

    fun resolveEntry(
        chat: Chat,
        mode: ChatMode = ChatMode.MAIN,
        rememberedThreadId: String? = null,
    ): Chat = when (chat) {
        is Chat.BotChat -> resolveBotEntry(chat.bot, mode, rememberedThreadId)
        is Chat.RoomChat -> chat
    }

    fun resolveExplicitChat(bot: Bot, threadId: String): Chat.BotChat? =
        bot.forTask(threadId)?.let(Chat::BotChat)

    fun resolveExplicitTarget(bot: Bot, threadId: String): ChatTarget.Bot? =
        bot.forTask(threadId)?.let { ChatTarget.Bot(it.id, it.threadId) }
}
