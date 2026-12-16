package com.openmausbot.companion.core

import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class RosterAutomationPreviewTest {
    @Test
    fun `routine status lines do not replace the personal preview`() {
        val state = CompanionState(
            bots = listOf(bot()),
            messages = mapOf(
                "t" to listOf(
                    text("personal", 10.0, "Dishwasher refill"),
                    routineRun("status", 20.0, "Routine “Voice Inbox” completed"),
                ),
            ),
        )

        val summary = state.chatSummaries().single()
        assertEquals("Dishwasher refill", summary.preview)
        assertEquals(20.0, summary.lastActivity)
    }

    @Test
    fun `automation lines, automated prompts and goal cards never become the preview`() {
        assertEquals(
            "Personal reply",
            CompanionState(
                bots = listOf(bot()),
                messages = mapOf(
                    "t" to listOf(
                        text("personal", 10.0, "Personal reply"),
                        Message(
                            id = "automation",
                            role = Message.Role.BOT,
                            kind = Message.Kind.TEXT,
                            at = 20.0,
                            text = "Routine “Inbox brief” completed",
                            automation = AutomationLine(routineId = "r", runId = "run", name = "Inbox brief"),
                        ),
                    ),
                ),
            ).chatSummaries().single().preview,
        )
        assertEquals(
            "Personal reply",
            CompanionState(
                bots = listOf(bot()),
                messages = mapOf(
                    "t" to listOf(
                        text("personal", 10.0, "Personal reply"),
                        Message(
                            id = "prompt",
                            role = Message.Role.USER,
                            kind = Message.Kind.TEXT,
                            at = 20.0,
                            text = "[Routine \"Voice Inbox\" — do this now:]",
                            automated = true,
                        ),
                    ),
                ),
            ).chatSummaries().single().preview,
        )
        assertEquals(
            "Personal reply",
            CompanionState(
                bots = listOf(bot()),
                messages = mapOf(
                    "t" to listOf(
                        text("personal", 10.0, "Personal reply"),
                        Message(
                            id = "goal",
                            role = Message.Role.BOT,
                            kind = Message.Kind.UNKNOWN,
                            at = 20.0,
                            text = "Goal completed",
                            goalRun = GoalRunCardData(runId = "g", goal = "Ship", status = "completed"),
                        ),
                    ),
                ),
            ).chatSummaries().single().preview,
        )
    }

    @Test
    fun `a thread with only routine metadata has no preview so the role can show`() {
        val state = CompanionState(
            bots = listOf(bot()),
            messages = mapOf(
                "t" to listOf(routineRun("status", 20.0, "Routine “Inbox brief” completed")),
            ),
        )

        assertEquals("", state.chatSummaries().single().preview)
    }

    @Test
    fun `routine and automation wire metadata decode on the message`() {
        val routine = CompanionJson.decodeFromString<Message>(
            """{"id":"m1","role":"bot","kind":"routine.run","at":2.0,"text":"Routine completed","routineRun":{"runId":"run-1","routineId":"routine-1","routineName":"Inbox brief","status":"completed"}}""",
        )
        assertEquals(Message.Kind.UNKNOWN, routine.kind)
        assertEquals("run-1", routine.routineRun?.runId)
        assertEquals("Inbox brief", routine.routineRun?.routineName)

        val line = CompanionJson.decodeFromString<Message>(
            """{"id":"m2","role":"bot","kind":"text","at":3.0,"text":"Report","automation":{"routineId":"routine-1","runId":"run-1","name":"Inbox brief","trigger":"schedule","executionThreadId":"run-thread","scheduledFor":1}}""",
        )
        assertNotNull(line.automation)
        assertEquals("run-1", line.automation?.runId)

        val automated = CompanionJson.decodeFromString<Message>(
            """{"id":"m3","role":"user","kind":"text","at":4.0,"text":"[Routine \"Inbox brief\" — do this now:]","automated":true}""",
        )
        assertEquals(true, automated.automated)

        val goal = CompanionJson.decodeFromString<Message>(
            """{"id":"m4","role":"bot","kind":"goal.run","at":5.0,"text":"Goal completed","goalRun":{"runId":"g1","goal":"Ship","status":"completed","coordinatorBotId":"b","coordinatorName":"Scout","turnCount":2,"maxTurns":5,"startedAt":1}}""",
        )
        assertNotNull(goal.goalRun)
        assertEquals("g1", goal.goalRun?.runId)
    }

    private fun bot() = Bot(
        id = "b",
        threadId = "t",
        name = "Ryan",
        title = "Chief of Staff",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("i", "m"),
        createdAt = 0.0,
    )

    private fun text(id: String, at: Double, body: String) = Message(
        id = id,
        role = Message.Role.USER,
        kind = Message.Kind.TEXT,
        at = at,
        text = body,
    )

    private fun routineRun(id: String, at: Double, body: String) = Message(
        id = id,
        role = Message.Role.BOT,
        kind = Message.Kind.UNKNOWN,
        at = at,
        text = body,
        routineRun = RoutineRunCardData(
            runId = "run-1",
            routineId = "routine-1",
            routineName = "Voice Inbox",
            status = "completed",
        ),
    )
}
