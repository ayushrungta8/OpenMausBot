package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestedRepliesTest {
    private fun user(id: String, text: String, automated: Boolean? = null, aside: Boolean? = null) = Message(
        id = id, role = Message.Role.USER, kind = Message.Kind.TEXT, at = 1.0, text = text, automated = automated, aside = aside,
    )

    private fun bot(id: String, text: String, stoppedBy: String? = null) = Message(
        id = id, role = Message.Role.BOT, kind = Message.Kind.TEXT, at = 2.0, text = text, stoppedBy = stoppedBy,
    )

    @Test
    fun offersAfterAPlainBotReplyAndAfterAShortQuestion() {
        val plain = SuggestedReplies.lastExchange(
            listOf(
                user("u1", "Draft the launch email"),
                Message(id = "a1", role = Message.Role.BOT, kind = Message.Kind.ACTIVITY, at = 1.5),
                bot("b1", "I drafted the launch email and saved it in your drafts folder for review."),
            ),
        )
        assertEquals(SuggestedExchange("u1", "b1"), plain)

        val question = SuggestedReplies.lastExchange(listOf(user("u1", "Lunch?"), bot("b1", "Apples or oranges?")))
        assertEquals(SuggestedExchange("u1", "b1"), question)

        val statement = SuggestedReplies.lastExchange(listOf(user("u1", "Thanks"), bot("b1", "Done.")))
        assertNull(statement)
    }

    @Test
    fun ignoresStoppedAutomatedAndInteractiveReplies() {
        assertNull(SuggestedReplies.lastExchange(listOf(user("u1", "Do it"), bot("b1", "Finished the long task.", stoppedBy = "user"))))
        assertNull(SuggestedReplies.lastExchange(listOf(user("u1", "Routine", automated = true), bot("b1", "Finished the long task."))))
        assertNull(SuggestedReplies.lastExchange(listOf(user("u1", "Side", aside = true), bot("b1", "Finished the long task."))))

        val withCard = listOf(
            user("u1", "Do it"),
            bot("b1", "I prepared a card for you to approve the long task."),
            Message(id = "c1", role = Message.Role.BOT, kind = Message.Kind.OPTIONS, at = 3.0, text = "Approve?"),
        )
        assertNull(SuggestedReplies.lastExchange(withCard))
    }

    @Test
    fun showsOnlyForAnEmptyIdleBotComposerAndCleansThreeLines() {
        val exchange = SuggestedExchange("u1", "b1")
        assertTrue(SuggestedReplies.visible(true, true, exchange, "", false, false, false))
        assertFalse(SuggestedReplies.visible(false, true, exchange, "", false, false, false))
        assertFalse(SuggestedReplies.visible(true, false, exchange, "", false, false, false))
        assertFalse(SuggestedReplies.visible(true, true, exchange, "half", false, false, false))
        assertFalse(SuggestedReplies.visible(true, true, exchange, "", true, false, false))
        assertFalse(SuggestedReplies.visible(true, true, exchange, "", false, true, false))
        assertFalse(SuggestedReplies.visible(true, true, exchange, "", false, false, true))
        assertNull(SuggestedReplies.lastExchange(emptyList()))

        val cleaned = SuggestedReplies.clean(listOf(" Send it ", "send it", "NONE", "", "Add Priya", "Not yet", "Extra"))
        assertEquals(listOf("Send it", "Add Priya", "Not yet"), cleaned)
        assertNotNull(SuggestedReplies.lastExchange(listOf(user("u1", "Plan it"), bot("b1", "A sufficiently long and complete reply."))))
    }
}
