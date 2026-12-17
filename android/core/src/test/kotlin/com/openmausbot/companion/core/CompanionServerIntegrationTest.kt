package com.openmausbot.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue

class CompanionServerIntegrationTest {
    @Test
    fun pairsAndReceivesEventsFromTheServerInThisCheckout() = runBlocking {
        val address = System.getenv("OPENMAUS_TEST_SERVER_URL")
        assumeTrue(address != null, "Run scripts/verify-android-server.ts to provide a local server")
        val url = assertNotNull(address)
        assertTrue(Regex("""http://127\.0\.0\.1:[1-9][0-9]{0,4}""").matches(url))
        val connection = assertNotNull(Connection.parse(url))
        val credential = assertNotNull(System.getenv("OPENMAUS_TEST_PAIRING_CREDENTIAL"))
        val botId = assertNotNull(System.getenv("OPENMAUS_TEST_BOT_ID"))
        val pairing = CompanionClient.pair(connection, credential, "Android integration test")
        val client = CompanionClient(connection, pairing.token)

        val fleet = client.fleet(messages = 1)
        val bot = assertNotNull(fleet.bots.firstOrNull { it.id == botId })
        assertTrue(client.homeWidgets().widgets.isEmpty())
        assertTrue(client.suggestedReplySetting().on)
        assertTrue(client.suggestedReplies(botId, bot.threadId, "missing-reply").texts.isEmpty())
        val hello = withTimeout(10_000) { client.events(since = null).first().frame }
        assertIs<Frame.Hello>(hello)
        try {
            client.engineUsageLimits()
        } catch (error: APIError.Status) {
            throw AssertionError("The paired usage limits request returned HTTP ${error.code}", error)
        }
        val pushStatus = client.pushDeviceStatus()["push"]?.jsonPrimitive?.content
        assertTrue(pushStatus in setOf("off", "no-account"), "Unexpected fixture push status: $pushStatus")

        val draft = RoutineInput(
            name = "Fixture routine",
            prompt = "Check the test fixture",
            botId = botId,
            enabled = false,
            schedule = RoutineSchedule.daily("08:00", listOf(1)),
            pushLine = "Fixture report ready",
        )
        val routine = client.createRoutine(draft)
        try {
            assertTrue(routine.sameConversation)
            assertEquals("Fixture report ready", routine.pushLine)
            val updated = client.updateRoutine(routine.id, draft.copy(sameConversation = false, pushLine = ""))
            assertFalse(updated.sameConversation)
            assertEquals(null, updated.pushLine)
        } finally {
            client.deleteRoutine(routine.id)
        }
    }
}
