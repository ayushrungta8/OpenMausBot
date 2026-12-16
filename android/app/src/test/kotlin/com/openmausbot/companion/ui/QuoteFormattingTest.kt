package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.GroupResponder
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.QuoteKind
import com.openmausbot.companion.core.ResolvedQuote
import com.openmausbot.companion.core.Room
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class QuoteFormattingTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val locale = Locale.US

    /** Friday 2026-10-16, 12:00 UTC. */
    private val oct16 = LocalDateTime.of(2026, 10, 16, 12, 0)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()
        .toDouble()

    @Test
    fun `chip labels name the author and short date`() {
        assertEquals("You · Oct 16", QuoteFormatting.chipLabel(Message.Role.USER, "", oct16, zone, locale))
        assertEquals("Ada · Oct 16", QuoteFormatting.chipLabel(Message.Role.USER, " Ada ", oct16, zone, locale))
        assertEquals("Scout · Oct 16", QuoteFormatting.chipLabel(Message.Role.BOT, "Scout", oct16, zone, locale))
        assertEquals("Assistant · Oct 16", QuoteFormatting.chipLabel(Message.Role.BOT, "  ", oct16, zone, locale))
    }

    @Test
    fun `available quotes format their stored author and role`() {
        val quote = ResolvedQuote.Available(
            threadId = "source-thread",
            messageId = "source-1",
            kind = QuoteKind.CHOICE,
            role = Message.Role.USER,
            author = "",
            at = oct16,
            text = "Exact source text",
        )
        assertEquals("You · Oct 16", QuoteFormatting.chipLabel(quote, zone, locale))
        assertEquals("You", QuoteFormatting.author(quote))
        assertEquals("Ada", QuoteFormatting.author(Message.Role.BOT, "Ada"))
        assertEquals("Assistant", QuoteFormatting.author(Message.Role.BOT, ""))
    }

    @Test
    fun `kind labels name each quote kind`() {
        assertEquals("Confirmed choice", QuoteFormatting.kindLabel(QuoteKind.CHOICE))
        assertEquals("Shortlist", QuoteFormatting.kindLabel(QuoteKind.SHORTLIST))
        assertEquals("Recommendation", QuoteFormatting.kindLabel(QuoteKind.RECOMMENDATION))
    }

    @Test
    fun `missing timestamps format as blank without a dangling separator`() {
        assertEquals("", QuoteFormatting.date(0.0, zone, locale))
        assertEquals("", QuoteFormatting.date(-1.0, zone, locale))
        assertEquals("", QuoteFormatting.date(Double.NaN, zone, locale))
        assertEquals("You", QuoteFormatting.chipLabel(Message.Role.USER, "", 0.0, zone, locale))
    }

    @Test
    fun `source context names the bot or room and task title`() {
        val bot = Bot(
            id = "bot-scout",
            threadId = "task-1",
            name = "Scout",
            title = "",
            description = "",
            notifications = true,
            color = "green",
            unread = false,
            modelSelection = ModelSelection("instance", "model"),
            createdAt = 1.0,
            tasks = listOf(
                BotTask("task-1", "Current task", 1.0),
                BotTask("task-2", "Build fix", 2.0),
            ),
        )
        val room = Room(
            id = "room-1",
            threadId = "room-task-1",
            name = "Standup",
            memberIds = listOf("bot-scout"),
            defaultResponder = GroupResponder("mentions"),
            bulletin = "",
            unread = false,
            createdAt = 1.0,
            tasks = listOf(
                BotTask("room-task-1", "Planning", 1.0),
                BotTask("room-task-2", "Release", 2.0),
            ),
        )
        val state = CompanionState(bots = listOf(bot), rooms = listOf(room))
        val current = Chat.BotChat(bot)

        assertEquals("Scout · Build fix", QuoteFormatting.sourceContext(state, "task-2", current))
        assertEquals("Scout · Current task", QuoteFormatting.sourceContext(state, "task-1", current))
        assertEquals("Standup · Release", QuoteFormatting.sourceContext(state, "room-task-2", current))
        assertEquals("Quoted conversation", QuoteFormatting.sourceContext(state, "unknown-thread", current))
        assertEquals("Scout", QuoteFormatting.sourceContext(CompanionState(), "task-1", current))
    }
}
