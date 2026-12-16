package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AutomationLine
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.InboxOrigin
import com.openmausbot.companion.core.InboxRow
import com.openmausbot.companion.core.InboxSender
import com.openmausbot.companion.core.InboxView
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.OptionCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaitingInboxTest {
    private val now = System.currentTimeMillis().toDouble()
    private val question = "Should I move the dentist appointment?"
    private val ask = Message(
        "ask:1", Message.Role.BOT, Message.Kind.TEXT, now - 5_000,
        text = "Calendar summary.\n\n$question",
        automation = AutomationLine(routineId = "calendar", name = "Morning calendar", needsYou = true, question = question),
    )
    private val report = ask.copy(
        id = "later", at = now - 1_000,
        automation = AutomationLine(routineId = "unrelated", name = "Daily documents"),
    )
    private val answer = Message("answer", Message.Role.USER, Message.Kind.TEXT, now, text = "Yes, please.")
    private val inboxRow = InboxRow(
        id = "inbox-ask", kind = "ask", tab = "needs-you", from = InboxSender("Ryan"),
        origin = InboxOrigin("ryan", "thread:calendar", "Calendar", messageId = ask.id),
        text = question, at = ask.at,
    )

    @Test
    fun `the server can point at an older question outside the Android page`() {
        val state = state(listOf(report))
        val update = state.updates(emptyList(), InboxView(listOf(inboxRow))).single()
        assertEquals(question, update.line)
        assertEquals("Ryan · Calendar", update.attentionSource)
        assertEquals(ask.id, update.messageId)
        assertEquals("thread:calendar", update.chat.threadId)
        assertEquals("inbox-ask", update.inboxId)
        assertNull(update.card)

        val navigator = CompanionNavigator()
        navigator.openUpdate(update.chat, update.messageId)
        assertEquals(Destination.Chat(ChatTarget.Bot("ryan", "thread:calendar"), ask.id), navigator.current)
        assertEquals(navigator.stack, CompanionNavigator.decode(CompanionNavigator.encode(navigator.stack)))
    }

    @Test
    fun `the local fallback reads the original automation question and its source`() {
        val update = state(listOf(ask, report)).updates.single()
        assertEquals(question, update.line)
        assertEquals("Ryan · Morning calendar", update.attentionSource)
        assertEquals(ask.id, update.messageId)
        assertNull(update.card)
        assertNull(update.inboxId)
    }

    @Test
    fun `reports without a question and copies never become routine asks`() {
        assertNull(listOf(report).routineQuestion())
        assertNull(listOf(ask.copy(automation = ask.automation!!.copy(copyOf = "original"))).routineQuestion())
        assertTrue(state(listOf(report), waiting = false).updates.isEmpty())
    }

    @Test
    fun `an answer or a later unblocked report removes the question immediately`() {
        val freshInbox = InboxView(listOf(inboxRow))
        assertTrue(state(listOf(ask, answer)).updates(emptyList(), freshInbox).isEmpty())
        val unblocked = report.copy(automation = report.automation!!.copy(routineId = "calendar"))
        assertTrue(state(listOf(ask, unblocked)).updates(emptyList(), freshInbox).isEmpty())
        assertTrue(state(listOf(ask)).updates(emptyList(), InboxView(emptyList())).isEmpty())
        assertTrue(state(listOf(report, answer)).updates(emptyList(), freshInbox).none { it.routineQuestion })
    }

    @Test
    fun `only the addressed approval gets its explicit choices`() {
        val approval = OptionCard("Allow command?", "Read the calendar", listOf("Allow", "Deny"), requestId = "request", tool = "Bash")
        val row = inboxRow.copy(id = "inbox-approval", card = approval, text = approval.subtitle)
        val state = state(listOf(report))
        val update = state.updates(emptyList(), InboxView(listOf(row))).single()
        assertEquals("Approval", update.waitLabel)
        assertEquals(approval.options, update.card?.options)
        assertEquals(false, update.routineQuestion)

        val resolved = ask.copy(kind = Message.Kind.OPTIONS, automation = null, card = approval.copy(answered = "deny"))
        assertTrue(state(listOf(resolved), waiting = false).updates(emptyList(), InboxView(listOf(row))).isEmpty())
    }

    @Test
    fun `a live permission can still be answered when only the transcript carries it`() {
        val approval = OptionCard("Allow command?", "Read calendar", listOf("Allow", "Deny"), requestId = "r", tool = "Bash")
        val message = ask.copy(kind = Message.Kind.OPTIONS, automation = null, card = approval)
        val base = state(listOf(message))
        val bot = base.bots.single()
        val busy = base.copy(bots = listOf(bot.copy(tasks = bot.tasks!!.map {
            it.copy(busy = it.threadId == "thread:calendar")
        })))
        val update = busy.updates(busy.pendingApprovals, InboxView(emptyList())).single()
        assertEquals(approval, update.card)
        assertEquals(message.id, update.messageId)
    }

    @Test
    fun `an older server report falls back to the closing paragraph`() {
        val legacy = ask.copy(automation = ask.automation!!.copy(question = null))
        assertEquals(question, state(listOf(legacy)).updates.single().line)
    }

    @Test
    fun `news and asks from the wrong bot or thread do not surface as questions`() {
        val rows = listOf(
            inboxRow.copy(kind = "result"),
            inboxRow.copy(tab = "done"),
            inboxRow.copy(origin = inboxRow.origin!!.copy(botId = "different")),
            inboxRow.copy(origin = inboxRow.origin!!.copy(threadId = "different")),
        )
        assertTrue(state(emptyList(), waiting = false).updates(emptyList(), InboxView(rows)).isEmpty())
    }

    private fun state(messages: List<Message>, waiting: Boolean = true): CompanionState =
        CompanionState(
            bots = listOf(Bot(
                id = "ryan", name = "Ryan", threadId = "main", createdAt = 0.0, unread = false,
                title = "Assistant", description = "", notifications = true, color = "blue",
                modelSelection = ModelSelection("default", "default"),
                tasks = listOf(
                    BotTask("main", "Main chat", 0.0),
                    BotTask("thread:calendar", "Calendar", 1.0, activity = "waiting-on-you".takeIf { waiting }),
                ),
            )),
            messages = mapOf("thread:calendar" to messages),
        )
}
