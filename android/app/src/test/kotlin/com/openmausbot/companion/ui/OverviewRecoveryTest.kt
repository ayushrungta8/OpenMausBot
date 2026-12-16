package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotOverview
import com.openmausbot.companion.core.BotOverviewRecent
import com.openmausbot.companion.core.BotOverviewWho
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OverviewRecoveryTest {
    private fun fixtureBot(computer: String? = null, cloudBackend: String? = null) = Bot(
        id = "bot-1",
        threadId = "thread-1",
        name = "Ryan",
        title = "Operations lead",
        description = "Keeps operations moving.",
        notifications = true,
        color = "purple",
        unread = false,
        modelSelection = ModelSelection("instance-1", "model-1"),
        createdAt = 1.0,
        computer = computer,
        cloudBackend = cloudBackend,
    )

    private fun overview(reaches: List<String>) = BotOverview(
        who = BotOverviewWho("Ryan", "Operations lead", "Keeps operations moving.", ""),
        does = emptyList(),
        reaches = reaches,
        wont = emptyList(),
        recent = emptyList<BotOverviewRecent>(),
    )

    @Test
    fun `admin scope refusal explains the chat-only pairing and gives a next step`() {
        val failure = OverviewRules.loadFailure(
            Session.Status.Live,
            APIError.Status(403, "forbidden: this session lacks the admin scope"),
        )
        assertFalse(failure.canRetry)
        assertTrue(failure.title.contains("pairing"))
        assertTrue(failure.nextStep.orEmpty().contains("Settings → Connection"))
        assertTrue(failure.nextStep.orEmpty().contains("Open the bot’s overview"))
    }

    @Test
    fun `offline overview failure keeps the connection message and allows retry`() {
        val failure = OverviewRules.loadFailure(Session.Status.Offline("Connection lost."), null)
        assertTrue(failure.canRetry)
        assertEquals("Can’t reach your computer", failure.title)
        assertEquals("Connection lost.", failure.message)
        assertTrue(failure.nextStep.orEmpty().contains("try again", ignoreCase = true))
    }

    @Test
    fun `a server reason is shown verbatim instead of a generic warning`() {
        val failure = OverviewRules.loadFailure(Session.Status.Live, APIError.Status(500, "old computer failed"))
        assertEquals("Couldn’t load the overview", failure.title)
        assertEquals("old computer failed", failure.message)
        assertTrue(failure.canRetry)
    }

    @Test
    fun `removed bot and missing endpoint offer different next steps`() {
        val removedBot = OverviewRules.loadFailure(Session.Status.Live, APIError.Status(404, "no such bot"))
        val missingEndpoint = OverviewRules.loadFailure(Session.Status.Live, APIError.Status(404))
        assertFalse(removedBot.canRetry)
        assertFalse(missingEndpoint.canRetry)
        assertTrue(removedBot.nextStep.orEmpty().contains("choose another bot"))
        assertTrue(missingEndpoint.nextStep.orEmpty().contains("Update OpenMausBot"))
    }

    @Test
    fun `browser capability is parsed only when the overview says the bot has it`() {
        assertEquals(BrowserCapabilityState.AVAILABLE, OverviewRules.browserCapability(overview(listOf("Has the built-in browser."))).state)
        assertEquals(BrowserCapabilityState.UNAVAILABLE, OverviewRules.browserCapability(overview(listOf("Works in its private workspace."))).state)
        assertEquals(BrowserCapabilityState.UNKNOWN, OverviewRules.browserCapability(null).state)
    }

    @Test
    fun `computer capability parses every server preference line`() {
        val bot = fixtureBot()
        assertEquals(ComputerPreference.CLOUD, OverviewRules.computerCapability(overview(listOf("Computer preference: cloud computer.")), bot).preference)
        assertEquals(ComputerPreference.CLOUD_VPS, OverviewRules.computerCapability(overview(listOf("Computer preference: cloud computer.")), fixtureBot("cloud", "vps")).preference)
        val localVm = OverviewRules.computerCapability(overview(listOf("Computer preference: Local VM, which isn't available on My Cloud.")), bot)
        assertEquals(ComputerPreference.LOCAL_VM, localVm.preference)
        assertEquals("Not available on My Cloud.", localVm.detail)
        assertEquals(ComputerPreference.THIS_COMPUTER, OverviewRules.computerCapability(overview(listOf("Computer preference: this computer.")), bot).preference)
        assertEquals(ComputerPreference.BROWSER_ONLY, OverviewRules.computerCapability(overview(listOf("Computer preference: browser only.")), bot).preference)
        assertEquals(ComputerPreference.AUTO, OverviewRules.computerCapability(overview(listOf("Computer preference: Auto; availability is checked when a task starts.")), bot).preference)
        assertEquals(ComputerPreference.OFF, OverviewRules.computerCapability(overview(emptyList()), bot).preference)
    }

    @Test
    fun `without an overview the bot wire still gives the configured computer truthfully`() {
        assertEquals(ComputerPreference.OFF, OverviewRules.computerCapability(null, fixtureBot("off")).preference)
        assertEquals(ComputerPreference.BROWSER_ONLY, OverviewRules.computerCapability(null, fixtureBot("browser")).preference)
        assertEquals(ComputerPreference.CLOUD, OverviewRules.computerCapability(null, fixtureBot("cloud")).preference)
        assertEquals(ComputerPreference.CLOUD_VPS, OverviewRules.computerCapability(null, fixtureBot("cloud", "vps")).preference)
        assertTrue(OverviewRules.computerCapability(null, null).detail.isNotBlank())
    }

    @Test
    fun `capability rows are removed from the general reach list`() {
        val rest = OverviewRules.otherReaches(
            listOf(
                "Computer preference: cloud computer.",
                "Has the built-in browser.",
                "Works in its private workspace.",
            ),
        )
        assertEquals(listOf("Works in its private workspace."), rest)
    }
}
