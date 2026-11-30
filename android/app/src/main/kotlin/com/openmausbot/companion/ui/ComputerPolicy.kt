package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Session

internal enum class ComputerPreview { IDLE, CONNECTING, WAITING, LIVE, LAST_FRAME, UNAVAILABLE, INVALID_FRAME }

/**
 * A bot's computer, watch-only — the rules behind `ios/App/ComputerView.swift`.
 *
 * The harness screenshots a working bot every few seconds and pushes the frame to
 * any client that asked for it. This is that and nothing more: no clicking, no
 * typing, no control. Watching is the useful half on a phone — you want to know
 * what it is doing, not to do it yourself on a screen the size of a playing card.
 */
object ComputerPolicy {
    const val CONFIRM_TITLE = "Open live cloud desktop?"
    const val CONFIRM_MESSAGE =
        "This gives this phone full control of the cloud computer, including anything " +
            "signed in inside it."
    const val VNC_NOTE =
        "Allow this phone in the computer’s Phone settings."
    const val OPEN_DESKTOP = "Open live cloud desktop"

    /**
     * A VPS-backed bot is `"cloud"` too, but the server refuses to mint an
     * interactive desktop for it — no button beats a dead one. An older harness
     * never sends `cloudBackend`, so null keeps the button.
     *
     * Local VM and "this Mac" show the preview and no join button at all (§10).
     */
    fun showsCloudDesktop(bot: Bot): Boolean =
        bot.computer == "cloud" && bot.cloudBackend != "vps"

    internal fun preview(
        bot: Bot,
        status: Session.Status,
        hasImage: Boolean,
        invalidFrame: Boolean = false,
    ): ComputerPreview = when {
        hasImage && (status != Session.Status.Live || isIdle(bot)) -> ComputerPreview.LAST_FRAME
        hasImage -> ComputerPreview.LIVE
        status == Session.Status.Connecting -> ComputerPreview.CONNECTING
        status != Session.Status.Live -> ComputerPreview.UNAVAILABLE
        invalidFrame -> ComputerPreview.INVALID_FRAME
        isIdle(bot) -> ComputerPreview.IDLE
        else -> ComputerPreview.WAITING
    }

    fun isIdle(bot: Bot): Boolean = bot.busy != true
}

/**
 * One screen watcher, acquired and released exactly once.
 *
 * Frames are hundreds of kilobytes of base64 each, so `Session` only asks for
 * them while something is watching, and it counts watchers to decide. A count
 * that drifts is the failure mode: one leaked increment leaves the stream pulling
 * screenshots forever, and one extra decrement turns them off under a screen that
 * is still open. Backgrounding does not touch the count — `Session.disconnect`
 * stops the stream and the reconnect resumes with screens still on, which is what
 * iOS does too, since `onDisappear` does not fire on a phone going to sleep.
 */
internal class ScreenWatch(
    private val start: (String) -> Unit,
    private val stop: (String) -> Unit,
) {
    private var watching: String? = null

    /** Watch [botId], releasing any bot already being watched. */
    fun watch(botId: String) {
        if (watching == botId) return
        release()
        watching = botId
        start(botId)
    }

    /** Idempotent: a second call releases nothing a second time. */
    fun release() {
        val current = watching ?: return
        watching = null
        stop(current)
    }
}
