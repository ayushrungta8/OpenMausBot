package com.openmausbot.companion.ui

import com.openmausbot.companion.core.BrowserPreview
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Who gets a join button, and what a still frame is claiming — the rules from
 * `ios/App/ComputerView.swift`.
 */
class ComputerPolicyTest {

    @Test
    fun `only a cloud bot offers the live desktop`() {
        assertTrue(ComputerPolicy.showsCloudDesktop(bot(id = "b").copy(computer = "cloud")))
        // Local VM and "this Mac" show the preview and no join button (§10).
        assertFalse(ComputerPolicy.showsCloudDesktop(bot(id = "b").copy(computer = "local")))
        assertFalse(ComputerPolicy.showsCloudDesktop(bot(id = "b").copy(computer = "mac")))
        assertFalse(ComputerPolicy.showsCloudDesktop(bot(id = "b").copy(computer = null)))
    }

    @Test
    fun `a VPS-backed cloud bot gets no button, because the server would refuse`() {
        assertFalse(
            ComputerPolicy.showsCloudDesktop(
                bot(id = "b").copy(computer = "cloud", cloudBackend = "vps"),
            ),
        )
    }

    @Test
    fun `an older harness that never sends cloudBackend keeps the button`() {
        assertTrue(
            ComputerPolicy.showsCloudDesktop(
                bot(id = "b").copy(computer = "cloud", cloudBackend = null),
            ),
        )
    }

    @Test
    fun `a non-vps backend keeps the button`() {
        assertTrue(
            ComputerPolicy.showsCloudDesktop(
                bot(id = "b").copy(computer = "cloud", cloudBackend = "fly"),
            ),
        )
    }

    /**
     * The note tells the person where to switch VNC on, so it has to name the
     * section the desktop has: Phone (`ios/App/ComputerView.swift:89`).
     */
    @Test
    fun `the VNC note names the desktop section that exists`() {
        assertEquals(
            "Open Settings → Remote access on your computer to manage this phone’s access.",
            ComputerPolicy.VNC_NOTE,
        )
    }

    @Test
    fun `the preview distinguishes missing frames from a lost connection`() {
        val working = bot(id = "b", busy = true)
        val offline = Session.Status.Offline("Connection lost.")
        assertEquals(ComputerPreview.IDLE, ComputerPolicy.preview(working.copy(busy = null), Session.Status.Live, false))
        assertEquals(ComputerPreview.CONNECTING, ComputerPolicy.preview(working, Session.Status.Connecting, false))
        assertEquals(ComputerPreview.WAITING, ComputerPolicy.preview(working, Session.Status.Live, false))
        assertEquals(ComputerPreview.UNAVAILABLE, ComputerPolicy.preview(working, offline, false))
        assertEquals(ComputerPreview.INVALID_FRAME, ComputerPolicy.preview(working, Session.Status.Live, false, invalidFrame = true))
        assertEquals(ComputerPreview.LIVE, ComputerPolicy.preview(working, Session.Status.Live, true))
        assertEquals(ComputerPreview.LAST_FRAME, ComputerPolicy.preview(working, offline, true))
    }

    @Test
    fun `an open browser stays live after work ends while the active desktop takes priority`() {
        val frame = BrowserPreview.Frame(byteArrayOf(1))
        val idle = bot(id = "b", busy = false)
        val working = idle.copy(busy = true)
        assertEquals(
            ComputerPreview.BROWSER_LIVE,
            ComputerPolicy.preview(idle, Session.Status.Live, hasImage = true, browser = frame, hasBrowserImage = true),
        )
        assertEquals(
            ComputerPreview.LIVE,
            ComputerPolicy.preview(working, Session.Status.Live, hasImage = true, browser = frame, hasBrowserImage = true),
        )
        assertEquals(
            ComputerPreview.BROWSER_LIVE,
            ComputerPolicy.preview(working, Session.Status.Live, hasImage = false, browser = frame, hasBrowserImage = true),
        )
    }

    @Test
    fun `browser placeholders reflect observed states and hide a frame on lost connection`() {
        val browserOnly = bot(id = "b", busy = true).copy(computer = "browser")
        val states = listOf(
            BrowserPreview.Loading to ComputerPreview.BROWSER_LOADING,
            BrowserPreview.Closed to ComputerPreview.BROWSER_CLOSED,
            BrowserPreview.Unavailable to ComputerPreview.BROWSER_UNAVAILABLE,
            BrowserPreview.PermissionDenied to ComputerPreview.PERMISSION_DENIED,
            BrowserPreview.Offline to ComputerPreview.UNAVAILABLE,
            BrowserPreview.Frame(byteArrayOf(1)) to ComputerPreview.INVALID_FRAME,
        )
        states.forEach { (browser, expected) ->
            assertEquals(expected, ComputerPolicy.preview(browserOnly, Session.Status.Live, hasImage = false, browser = browser))
        }
        assertEquals(
            ComputerPreview.UNAVAILABLE,
            ComputerPolicy.preview(
                browserOnly, Session.Status.Offline("Lost connection."), hasImage = false,
                browser = BrowserPreview.Frame(byteArrayOf(1)), hasBrowserImage = true,
            ),
        )
    }

    @Test
    fun `the preview follows the conversation underneath it`() {
        assertEquals("thread-2", ComputerPolicy.conversationThread("b", Destination.Chat(ChatTarget.Bot("b", "thread-2"))))
        assertEquals("thread-2", ComputerPolicy.conversationThread("b", Destination.Thread("thread-2")))
        assertNull(ComputerPolicy.conversationThread("b", Destination.Chat(ChatTarget.Bot("other", "thread-2"))))
        assertNull(ComputerPolicy.conversationThread("b", Destination.Roster))
    }

    @Test
    fun `false or missing busy flag indicates an idle computer`() {
        assertTrue(ComputerPolicy.isIdle(bot(id = "b", busy = false)))
        assertTrue(ComputerPolicy.isIdle(bot(id = "b", busy = null)))
        assertFalse(ComputerPolicy.isIdle(bot(id = "b", busy = true)))
    }
}

/**
 * Frames are hundreds of kilobytes each, so the watcher count decides whether the
 * stream carries them at all. A count that drifts either pulls screenshots
 * forever or turns them off under an open screen.
 */
class ScreenWatchTest {

    @Test
    fun `watching then leaving starts and stops once`() {
        val started = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val watch = ScreenWatch(start = { started += it }, stop = { stopped += it })

        watch.watch("bot-1")
        watch.release()
        watch.release()

        assertEquals(listOf("bot-1"), started)
        assertEquals(listOf("bot-1"), stopped)
    }

    @Test
    fun `releasing without watching stops nothing`() {
        val stopped = mutableListOf<String>()
        ScreenWatch(start = {}, stop = { stopped += it }).release()
        assertEquals(emptyList(), stopped)
    }

    @Test
    fun `watching the same bot twice does not double-count`() {
        val started = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val watch = ScreenWatch(start = { started += it }, stop = { stopped += it })

        watch.watch("bot-1")
        watch.watch("bot-1")

        assertEquals(listOf("bot-1"), started)
        assertEquals(emptyList(), stopped)
    }

    @Test
    fun `switching bots releases the first before taking the second`() {
        val calls = mutableListOf<String>()
        val watch = ScreenWatch(start = { calls += "start:$it" }, stop = { calls += "stop:$it" })

        watch.watch("bot-1")
        watch.watch("bot-2")
        watch.release()

        assertEquals(
            listOf("start:bot-1", "stop:bot-1", "start:bot-2", "stop:bot-2"),
            calls,
        )
    }

    @Test
    fun `every start is matched by exactly one stop`() {
        var balance = 0
        val watch = ScreenWatch(start = { balance += 1 }, stop = { balance -= 1 })

        watch.watch("bot-1")
        watch.watch("bot-2")
        watch.watch("bot-2")
        watch.watch("bot-3")
        watch.release()
        watch.release()

        assertEquals(0, balance)
    }
}
