package com.openmausbot.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckWorkParityTest {
    @Test
    fun `splits a fix change list out of its answer`() {
        assertEquals(
            ChangeListSplit("Fixed chapter.", "- dusk -> dawn"),
            splitChangeList("Fixed chapter.\n\n<what-changed>\n- dusk -> dawn\n</what-changed>"),
        )
        assertEquals(
            ChangeListSplit("Body", "- a\n\n- b"),
            splitChangeList("<WHAT-CHANGED>- a</WHAT-CHANGED>\nBody\n<what-changed>- b</what-changed>"),
        )
    }

    @Test
    fun `hides an open change list across a fix's messages`() {
        assertEquals(ChangeListSplit("Fixed chapter.", "- dusk"), splitChangeList("Fixed chapter.\n<what-changed>\n- dusk"))
        assertEquals(ChangeListSplit("After.", "- second"), splitChangeList("- second\n</what-changed>\nAfter.", open = true))
        assertTrue(changeListOpen("Fixed.\n<what-changed>\n- a"))
        assertTrue(changeListOpen("- c</what-changed><What-Changed>- d", open = true))
        assertFalse(changeListOpen("- c\n</what-changed>", open = true))
    }

    @Test
    fun `transcript strips change lists only from fix lines`() {
        val messages = listOf(
            Message(id = "u1", role = Message.Role.USER, kind = Message.Kind.TEXT, at = 1.0, text = "Improve the scene"),
            Message(id = "answer", role = Message.Role.BOT, kind = Message.Kind.TEXT, at = 2.0, text = "She left at dusk."),
            Message(
                id = "round",
                role = Message.Role.BOT,
                kind = Message.Kind.ACTIVITY,
                at = 3.0,
                tool = ToolActivity(name = "Vera found 1 issue · fixing it, round 1 of 3"),
                checkRound = 1,
            ),
            Message(
                id = "fix",
                role = Message.Role.BOT,
                kind = Message.Kind.TEXT,
                at = 4.0,
                text = "She left at dawn.\n<what-changed>\n- dusk -> dawn\n</what-changed>",
            ),
            Message(
                id = "checked",
                role = Message.Role.BOT,
                kind = Message.Kind.ACTIVITY,
                at = 5.0,
                tool = ToolActivity(name = "Checked by Vera · passed in round 2"),
                checkChanges = "- dusk -> dawn",
            ),
            Message(
                id = "later",
                role = Message.Role.BOT,
                kind = Message.Kind.TEXT,
                at = 6.0,
                text = "Literal <what-changed>- keep</what-changed>",
            ),
        )

        val rows = transcriptRows(messages, ActivityDetail.FULL).filterIsInstance<TranscriptRow.Single>()
        val byId = rows.associateBy { it.message.id }
        assertEquals("She left at dawn.", byId.getValue("fix").message.text)
        assertEquals("- dusk -> dawn", byId.getValue("checked").message.checkChanges)
        assertEquals("Literal <what-changed>- keep</what-changed>", byId.getValue("later").message.text)
    }

    @Test
    fun `decodes the v0.1.210 phone fields`() {
        val steered = CompanionJson.decodeFromString<Message>(
            """{"id":"m1","role":"user","kind":"text","at":1,"text":"stop","steered":true,"steerUnconfirmed":true}""",
        )
        assertEquals(true, steered.steerUnconfirmed)

        val checked = CompanionJson.decodeFromString<Message>(
            """{"id":"a1","role":"bot","kind":"activity","at":2,"tool":{"name":"Checked by Vera"},"checkRound":1,"checkChanges":"- dusk -> dawn"}""",
        )
        assertEquals(1, checked.checkRound)
        assertEquals("- dusk -> dawn", checked.checkChanges)

        val run = CompanionJson.decodeFromString<RoutineRun>(
            """{"id":"run","routineId":"r1","routineName":"Daily","botId":"bot-1","laneId":"r1:bot-1","runOn":"maus","scheduledFor":1.0,"status":"completed","manual":false,"createdAt":1.0}""",
        )
        assertEquals("r1:bot-1", run.laneId)
        assertNull(run.error)
    }
}
