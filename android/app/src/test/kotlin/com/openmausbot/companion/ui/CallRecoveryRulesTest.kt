package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallRecoveryRulesTest {
    @Test
    fun `custom endpoint permission refusal says how to resolve it and does not invite blind retries`() {
        val refusal = CallRules.failure(
            APIError.Status(
                403,
                "Live calls here go through a custom endpoint, so only an admin or the owner of this server can start one. Ask an admin if you need a call.",
            ),
        )
        assertFalse(refusal.canRetry)
        assertEquals("Live calls need the owner or an admin", refusal.title)
        assertTrue(refusal.message.contains("custom Live call service"))
        assertTrue(refusal.nextStep.orEmpty().contains("Settings → Remote access"))
    }

    @Test
    fun `screenshot wording about a custom calling service is also recognised`() {
        val failure = CallRules.failure(null, "This custom calling service requires an owner or admin.")
        assertFalse(failure.canRetry)
        assertTrue(failure.nextStep.orEmpty().contains("Settings → Remote access"))
    }

    @Test
    fun `the generic admin restriction still requires a different pairing`() {
        val failure = CallRules.failure(403, "forbidden: this session lacks the admin scope")
        assertFalse(failure.canRetry)
        assertTrue(failure.message.contains("lacks access to Live calls"))
        assertTrue(failure.nextStep.orEmpty().contains("owner or an admin"))
    }

    @Test
    fun `desktop-only providers point to the computer instead of retrying on the phone`() {
        val codex = CallRules.failure(403, "Codex Live calls require the local desktop app on macOS or Windows with Codex set up in Settings → AI.")
        assertFalse(codex.canRetry)
        assertTrue(codex.nextStep.orEmpty().contains("Mac or Windows"))

        val fish = CallRules.failure(400, "Live calls through Fish Audio work in the desktop app or a web browser, not in the phone app yet.")
        assertFalse(fish.canRetry)
        assertTrue(fish.title.contains("Fish Audio"))
        assertTrue(fish.nextStep.orEmpty().contains("desktop app"))
    }

    @Test
    fun `missing live setup names setup rather than a network failure`() {
        val failure = CallRules.failure(409, "Live calls use your own OpenAI key. Add it in Settings → AI → Other services.")
        assertEquals("Live calls aren’t set up yet", failure.title)
        assertTrue(failure.canRetry)
        assertTrue(failure.nextStep.orEmpty().contains("Settings → Voice"))
    }

    @Test
    fun `busy call, expired pairing, microphone denial and transient errors each give one next step`() {
        val busy = CallRules.failure(409, "A Live call is already running.")
        assertTrue(busy.canRetry)
        assertTrue(busy.nextStep.orEmpty().contains("End the call on the other device"))

        val expired = CallRules.failure(401, "The sign-in that started this call has ended.")
        assertFalse(expired.canRetry)
        assertTrue(expired.nextStep.orEmpty().contains("Settings → Connection"))

        val mic = CallRules.microphoneDenied()
        assertTrue(mic.canRetry)
        assertTrue(mic.nextStep.orEmpty().contains("Android Settings"))
        assertEquals(mic, CallRules.mediaEnded("microphone_denied"))

        val offline = CallRules.failure(APIError.Transport("This computer is offline."))
        assertTrue(offline.canRetry)
        assertTrue(offline.nextStep.orEmpty().contains("Settings → Connection"))
    }

    @Test
    fun `media end reasons map to the same recovery rules`() {
        assertTrue(CallRules.mediaEnded("server_ended").canRetry)
        assertTrue(CallRules.mediaEnded("microphone_unavailable").nextStep.orEmpty().contains("microphone"))
        assertTrue(CallRules.mediaEnded("offer_failed").title.contains("prepare the microphone"))
        assertTrue(CallRules.mediaEnded("unexpected").canRetry)
        assertTrue(CallRules.connectionTimeout().canRetry)
    }
}
