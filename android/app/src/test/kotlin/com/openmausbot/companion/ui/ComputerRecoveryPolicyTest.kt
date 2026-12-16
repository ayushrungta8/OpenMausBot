package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BrowserPreview
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComputerRecoveryPolicyTest {
    private fun bot(
        computer: String? = null,
        cloudBackend: String? = null,
    ) = Bot(
        id = "bot-1",
        threadId = "thread-1",
        name = "Ryan",
        title = "Operations lead",
        description = "",
        notifications = true,
        color = "purple",
        unread = false,
        modelSelection = ModelSelection("instance-1", "model-1"),
        createdAt = 1.0,
        computer = computer,
        cloudBackend = cloudBackend,
    )

    @Test
    fun `an off bot never displays frames and a browser-only bot ignores desktop frames`() {
        val off = bot(computer = "off")
        val browserOnly = bot(computer = "browser")
        val frame = BrowserPreview.Frame(byteArrayOf(1))
        assertEquals(
            ComputerPreview.OFF,
            ComputerPolicy.preview(off, Session.Status.Live, hasImage = true, browser = frame, hasBrowserImage = true),
        )
        assertEquals(
            ComputerPreview.BROWSER_CLOSED,
            ComputerPolicy.preview(browserOnly, Session.Status.Live, hasImage = true, browser = BrowserPreview.Closed),
        )
    }

    @Test
    fun `unavailable preview gives an Android next step for offline and unpaired states`() {
        val offline = assertNotNull(ComputerPolicy.placeholder(ComputerPreview.UNAVAILABLE, Session.Status.Offline("Connection lost.")))
        assertTrue(offline.message.orEmpty().contains("Connection lost."))
        assertTrue(offline.nextStep.orEmpty().contains("Settings → Connection"))

        val unpaired = assertNotNull(ComputerPolicy.placeholder(ComputerPreview.UNAVAILABLE, Session.Status.Unauthorized))
        assertTrue(unpaired.nextStep.orEmpty().contains("pair it again"))
    }

    @Test
    fun `cloud desktop admin-scope refusal explains the pairing and does not loop retries`() {
        val failure = ComputerPolicy.desktopFailure(APIError.Status(403, "forbidden: this session lacks the admin scope"))
        assertFalse(failure.canRetry)
        assertTrue(failure.title.contains("pairing"))
        assertTrue(failure.nextStep.orEmpty().contains("Settings → Connection"))
    }

    @Test
    fun `phone not allowed on the cloud desktop says where to allow it`() {
        val failure = ComputerPolicy.desktopFailure(APIError.Status(403, "computer access is off for this device — enable it in OpenMausBot → Settings → Remote access"))
        assertTrue(failure.canRetry)
        assertTrue(failure.nextStep.orEmpty().contains("Allow cloud desktop"))
    }

    @Test
    fun `cloud computer conflicts explain which setting or wait applies`() {
        val wrong = ComputerPolicy.desktopFailure(APIError.Status(409, "Choose Cloud computer before changing or opening this cloud computer."))
        assertTrue(wrong.nextStep.orEmpty().contains("choose Cloud computer"))

        val missing = ComputerPolicy.desktopFailure(APIError.Status(409, "no computer yet — provision it first"))
        assertTrue(missing.title.contains("isn’t set up yet"))

        val sleeping = ComputerPolicy.desktopFailure(APIError.Status(409, "the cloud computer is sleeping or starting — interrupt the bot before waking it"))
        assertTrue(sleeping.nextStep.orEmpty().contains("interrupt it"))
    }

    @Test
    fun `browser launch and transport failures offer working Android next steps`() {
        val noBrowser = ComputerPolicy.desktopOpenFailure("This phone has no browser available to open the cloud desktop.")
        assertEquals("No browser on this phone", noBrowser.title)
        assertTrue(noBrowser.nextStep.orEmpty().contains("web browser"))

        val transport = ComputerPolicy.desktopFailure(APIError.Transport("Could not reach the computer."))
        assertTrue(transport.nextStep.orEmpty().contains("Settings → Connection"))
    }

    @Test
    fun `the join button explains why it is disabled while the phone is not live`() {
        assertNull(ComputerPolicy.desktopBlockNote(Session.Status.Live))
        assertTrue(ComputerPolicy.desktopBlockNote(Session.Status.Offline("Connection lost.")).orEmpty().contains("offline"))
        assertTrue(ComputerPolicy.desktopBlockNote(Session.Status.Unauthorized).orEmpty().contains("pair"))
        assertEquals(
            "VPS cloud computer: preview only from this phone. There is no live desktop to open here.",
            ComputerPolicy.previewOnlyNote(bot(computer = "cloud", cloudBackend = "vps")),
        )
        assertTrue(ComputerPolicy.previewOnlyNote(bot(computer = "vm")).orEmpty().contains("Preview only"))
    }
}
