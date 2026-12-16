package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.QuoteKind
import com.openmausbot.companion.core.ResolvedQuote
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object QuoteFormatting {
    fun author(role: Message.Role, author: String): String {
        val named = author.trim()
        if (named.isNotEmpty()) return named
        return if (role == Message.Role.USER) "You" else "Assistant"
    }

    fun author(quote: ResolvedQuote.Available): String = author(quote.role, quote.author)

    fun date(
        atMillis: Double,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        if (!atMillis.isFinite() || atMillis <= 0.0) return ""
        val at = Instant.ofEpochMilli(atMillis.toLong()).atZone(zone)
        return DateTimeFormatter.ofPattern("MMM d", locale).format(at)
    }

    fun chipLabel(
        role: Message.Role,
        author: String,
        atMillis: Double,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = listOf(
        author(role, author),
        date(atMillis, zone, locale),
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    fun chipLabel(
        quote: ResolvedQuote.Available,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = chipLabel(quote.role, quote.author, quote.at, zone, locale)

    fun kindLabel(kind: QuoteKind): String = when (kind) {
        QuoteKind.CHOICE -> "Confirmed choice"
        QuoteKind.SHORTLIST -> "Shortlist"
        QuoteKind.RECOMMENDATION -> "Recommendation"
    }

    fun sourceContext(state: CompanionState, threadId: String, currentChat: Chat): String {
        state.botForThread(threadId)?.let { bot ->
            val title = bot.tasks?.firstOrNull { it.threadId == threadId }?.title?.trim().orEmpty()
            return if (title.isEmpty() || title == bot.name) bot.name else "${bot.name} · $title"
        }
        state.roomOwningTask(threadId)?.let { room ->
            val title = room.tasks?.firstOrNull { it.threadId == threadId }?.title?.trim().orEmpty()
            return if (title.isEmpty() || title == room.name) room.name else "${room.name} · $title"
        }
        return if (threadId == currentChat.threadId) {
            currentChat.name.ifBlank { currentChat.threadTitle }
        } else {
            "Quoted conversation"
        }
    }
}
