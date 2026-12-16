package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BrowserPreview
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.Session

internal enum class ComputerPreview {
    IDLE, CONNECTING, WAITING, LIVE, LAST_FRAME, UNAVAILABLE, INVALID_FRAME, OFF,
    BROWSER_LOADING, BROWSER_LIVE, BROWSER_CLOSED, BROWSER_UNAVAILABLE, PERMISSION_DENIED,
}

internal data class ComputerPlaceholder(val title: String, val message: String?, val nextStep: String?)
internal data class ComputerFailure(val title: String, val message: String, val nextStep: String?, val canRetry: Boolean)

internal object ComputerPolicy {
    const val CONFIRM_TITLE = "Open live cloud desktop?"
    const val CONFIRM_MESSAGE =
        "This gives this phone full control of the cloud computer, including anything " +
            "signed in inside it."
    const val VNC_NOTE =
        "Open Settings → Remote access on your computer to manage this phone’s access."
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

    fun isOff(bot: Bot): Boolean = bot.computer == "off"

    fun watchesDesktop(bot: Bot): Boolean = !isOff(bot) && bot.computer != "browser"

    fun conversationThread(botId: String, previous: Destination?): String? = when (previous) {
        is Destination.Chat -> (previous.target as? ChatTarget.Bot)?.takeIf { it.botId == botId }?.threadId
        is Destination.Thread -> previous.threadId
        else -> null
    }

    fun capabilityForBot(bot: Bot?): ComputerCapability {
        if (bot == null) {
            return ComputerCapability(
                preference = ComputerPreference.UNKNOWN,
                value = "Unknown",
                detail = "This bot’s computer preference hasn’t loaded yet.",
            )
        }
        return when (bot.computer) {
            "off" -> ComputerCapability(ComputerPreference.OFF, "Off", "This bot can’t use desktop apps.")
            "browser" -> ComputerCapability(
                ComputerPreference.BROWSER_ONLY,
                "Off",
                "This bot can work on web pages only.",
            )
            "cloud" -> if (bot.cloudBackend == "vps") {
                ComputerCapability(
                    ComputerPreference.CLOUD_VPS,
                    "Cloud computer (VPS)",
                    "Preview only. This server can’t open a live desktop for a VPS-backed bot.",
                )
            } else {
                ComputerCapability(ComputerPreference.CLOUD, "Cloud computer", "The bot works on its cloud desktop.")
            }
            "vm" -> ComputerCapability(ComputerPreference.LOCAL_VM, "Local VM", "The bot works in a local virtual machine.")
            "local", "mac" -> ComputerCapability(
                ComputerPreference.THIS_COMPUTER,
                "This computer",
                "The bot works on the paired computer.",
            )
            else -> ComputerCapability(
                ComputerPreference.AUTO,
                "Auto",
                "A computer is chosen when a task starts.",
            )
        }
    }

    internal fun preview(
        bot: Bot,
        status: Session.Status,
        hasImage: Boolean,
        invalidFrame: Boolean = false,
        browser: BrowserPreview? = null,
        hasBrowserImage: Boolean = false,
    ): ComputerPreview = when {
        isOff(bot) -> ComputerPreview.OFF
        watchesDesktop(bot) && hasImage && status == Session.Status.Live && !isIdle(bot) ->
            ComputerPreview.LIVE
        status == Session.Status.Live && browser is BrowserPreview.Frame && hasBrowserImage ->
            ComputerPreview.BROWSER_LIVE
        watchesDesktop(bot) && hasImage -> ComputerPreview.LAST_FRAME
        status == Session.Status.Connecting -> ComputerPreview.CONNECTING
        status != Session.Status.Live || browser == BrowserPreview.Offline -> ComputerPreview.UNAVAILABLE
        browser == BrowserPreview.Loading -> ComputerPreview.BROWSER_LOADING
        browser == BrowserPreview.PermissionDenied -> ComputerPreview.PERMISSION_DENIED
        invalidFrame || browser is BrowserPreview.Frame -> ComputerPreview.INVALID_FRAME
        !watchesDesktop(bot) -> when (browser) {
            null -> ComputerPreview.BROWSER_LOADING
            BrowserPreview.Closed -> ComputerPreview.BROWSER_CLOSED
            else -> ComputerPreview.BROWSER_UNAVAILABLE
        }
        isIdle(bot) -> ComputerPreview.IDLE
        else -> ComputerPreview.WAITING
    }

    fun isIdle(bot: Bot): Boolean = bot.busy != true

    fun placeholder(preview: ComputerPreview, status: Session.Status): ComputerPlaceholder? = when (preview) {
        ComputerPreview.OFF -> ComputerPlaceholder(
            title = "Computer is off",
            message = "This bot is set not to use a computer.",
            nextStep = "Turn on a computer for this bot in its settings on your computer if you want previews.",
        )
        ComputerPreview.BROWSER_LOADING -> ComputerPlaceholder(
            title = "Checking for a live preview…",
            message = null,
            nextStep = null,
        )
        ComputerPreview.BROWSER_CLOSED -> ComputerPlaceholder(
            title = "Nothing open to watch",
            message = null,
            nextStep = null,
        )
        ComputerPreview.BROWSER_UNAVAILABLE -> ComputerPlaceholder(
            title = "Preview unavailable",
            message = null,
            nextStep = null,
        )
        ComputerPreview.PERMISSION_DENIED -> ComputerPlaceholder(
            title = "This phone can’t watch the computer",
            message = null,
            nextStep = "Check this phone’s access in Settings → Remote access on your computer.",
        )
        ComputerPreview.IDLE -> ComputerPlaceholder(
            title = "No live preview",
            message = null,
            nextStep = null,
        )
        ComputerPreview.CONNECTING -> ComputerPlaceholder(
            title = "Connecting to the computer…",
            message = "The preview will appear when the connection is ready.",
            nextStep = null,
        )
        ComputerPreview.WAITING -> ComputerPlaceholder(
            title = "Waiting for a preview…",
            message = "This bot is working. The first preview hasn’t arrived yet.",
            nextStep = null,
        )
        ComputerPreview.UNAVAILABLE -> when (status) {
            is Session.Status.Offline -> ComputerPlaceholder(
                title = "Preview unavailable",
                message = "This phone can’t reach your computer: ${status.message}",
                nextStep = "Reconnect in Settings → Connection, then come back to see the preview.",
            )
            Session.Status.Unauthorized -> ComputerPlaceholder(
                title = "Preview unavailable",
                message = "This phone is no longer paired, so the computer won’t send previews.",
                nextStep = "Open Settings → Connection on this phone and pair it again from Phone settings on your computer.",
            )
            Session.Status.Unpaired -> ComputerPlaceholder(
                title = "Preview unavailable",
                message = "This phone isn’t paired with a computer.",
                nextStep = "Open Settings → Connection on this phone and pair it from Phone settings on your computer.",
            )
            else -> ComputerPlaceholder(
                title = "Preview unavailable",
                message = "Check the connection to your computer.",
                nextStep = "Reconnect in Settings → Connection, then try again.",
            )
        }
        ComputerPreview.INVALID_FRAME -> ComputerPlaceholder(
            title = "Preview unavailable",
            message = "This frame couldn’t be displayed. The next preview may load.",
            nextStep = "Wait for the next preview.",
        )
        else -> null
    }

    fun desktopBlockNote(status: Session.Status): String? = when (status) {
        Session.Status.Live -> null
        Session.Status.Connecting -> "Connecting to your computer. The desktop opens once connected."
        Session.Status.Unauthorized -> "This phone is no longer paired. Pair it again in Settings → Connection."
        Session.Status.Unpaired -> "Pair this phone from Phone settings on your computer first."
        is Session.Status.Offline -> "This phone is offline. Reconnect in Settings → Connection to open the desktop."
    }

    fun previewOnlyNote(bot: Bot): String? = when {
        bot.computer == "cloud" && bot.cloudBackend == "vps" ->
            "VPS cloud computer: preview only from this phone. There is no live desktop to open here."
        bot.computer == "vm" || bot.computer == "local" || bot.computer == "mac" ->
            "Preview only from this phone. Open this computer’s desktop on the computer itself."
        else -> null
    }

    fun desktopFailure(error: Throwable): ComputerFailure {
        val raw = error.message?.trim().orEmpty()
        val lower = raw.lowercase()
        if (error is APIError.Status) {
            when (error.code) {
                401 -> return ComputerFailure(
                    title = "This phone is no longer paired",
                    message = "The computer removed this phone’s pairing, so it refused to open the desktop.",
                    nextStep = "Open Settings → Connection on this phone and pair it again from Phone settings on your computer.",
                    canRetry = false,
                )
                403 -> return when {
                    lower.contains("lacks the admin scope") || lower.contains("only the owner") || lower.contains("only an admin") -> ComputerFailure(
                        title = "This pairing can’t open the desktop",
                        message = "This phone is paired for chat only, so the computer refused to open the cloud desktop.",
                        nextStep = "Open Settings → Connection on this phone and pair it again from Phone settings on your computer. On a shared server, use the owner’s or an admin’s sign-in.",
                        canRetry = false,
                    )
                    lower.contains("computer access is off for this device") || lower.contains("vnc access is disabled") -> ComputerFailure(
                        title = "This phone isn’t allowed yet",
                        message = "Computer access is turned off for this phone.",
                        nextStep = "On your computer, open OpenMausBot → Settings → Remote access and turn on Allow cloud desktop for this phone, then try again.",
                        canRetry = true,
                    )
                    else -> ComputerFailure(
                        title = "Couldn’t open the desktop",
                        message = raw.ifEmpty { "The computer refused this request." },
                        nextStep = "Check this bot’s computer access on the computer, then try again.",
                        canRetry = false,
                    )
                }
                404 -> return ComputerFailure(
                    title = "No cloud computer for this bot",
                    message = "This bot doesn’t have a cloud computer to open, or it was removed.",
                    nextStep = "On your computer, open this bot’s settings and choose Cloud computer, then try again.",
                    canRetry = true,
                )
                409 -> return when {
                    lower.contains("choose cloud computer") -> ComputerFailure(
                        title = "This bot isn’t set to use its cloud computer",
                        message = "The cloud computer refused to open because this bot’s computer setting is something else.",
                        nextStep = "On your computer, open this bot’s settings and choose Cloud computer, then try again.",
                        canRetry = true,
                    )
                    lower.contains("provision it first") || lower.contains("no computer yet") -> ComputerFailure(
                        title = "The cloud computer isn’t set up yet",
                        message = "This bot doesn’t have a cloud computer to open yet.",
                        nextStep = "On your computer, open this bot’s settings and set up its cloud computer, then try again.",
                        canRetry = true,
                    )
                    lower.contains("sleeping") || lower.contains("starting") || lower.contains("did not wake") -> ComputerFailure(
                        title = "The cloud computer isn’t ready",
                        message = raw.ifEmpty { "The cloud computer is asleep or still starting." },
                        nextStep = "Wait for the cloud computer to finish starting, then try again. If the bot is working, interrupt it on the computer first.",
                        canRetry = true,
                    )
                    lower.contains("being changed") -> ComputerFailure(
                        title = "The cloud computer is being changed",
                        message = raw,
                        nextStep = "Wait for that change to finish on your computer, then try again.",
                        canRetry = true,
                    )
                    lower.contains("take control") -> ComputerFailure(
                        title = "Take control of the shared desktop first",
                        message = raw,
                        nextStep = "Open the Team computer on your computer, take control of the shared desktop, then try again.",
                        canRetry = true,
                    )
                    else -> ComputerFailure(
                        title = "The cloud computer couldn’t open",
                        message = raw.ifEmpty { "The computer reported a conflict." },
                        nextStep = "Wait a moment and try again. If it keeps failing, check the cloud computer on your computer.",
                        canRetry = true,
                    )
                }
                429 -> return ComputerFailure(
                    title = "Too many attempts",
                    message = raw.ifEmpty { "The computer is limiting requests right now." },
                    nextStep = "Wait a moment, then try again.",
                    canRetry = true,
                )
                in 500..599 -> return ComputerFailure(
                    title = "The computer couldn’t open the desktop",
                    message = raw.ifEmpty { "The computer reported a server error (${error.code})." },
                    nextStep = "Try again in a moment. If it keeps failing, check the cloud computer on your computer.",
                    canRetry = true,
                )
            }
        }
        return when {
            lower.contains("no browser available") || lower.contains("no browser") -> ComputerFailure(
                title = "No browser on this phone",
                message = "Android has no browser available to open the cloud desktop.",
                nextStep = "Install or enable a web browser on this phone, then try again.",
                canRetry = true,
            )
            error is APIError.Transport || lower.contains("offline") || lower.contains("could not reach") || lower.contains("couldn't reach") || lower.contains("timed out") -> ComputerFailure(
                title = "Can’t reach your computer",
                message = raw.ifEmpty { "This phone couldn’t reach the paired computer." },
                nextStep = "Check your connection in Settings → Connection, then try again.",
                canRetry = true,
            )
            else -> ComputerFailure(
                title = "Couldn’t open the desktop",
                message = raw.ifEmpty { "The cloud desktop couldn’t be opened." },
                nextStep = "Try again. If it keeps failing, check the cloud computer on your computer.",
                canRetry = true,
            )
        }
    }

    fun desktopOpenFailure(reason: String): ComputerFailure {
        val lower = reason.lowercase()
        return if (lower.contains("no browser available") || lower.contains("no browser")) {
            ComputerFailure(
                title = "No browser on this phone",
                message = "Android has no browser available to open the cloud desktop.",
                nextStep = "Install or enable a web browser on this phone, then try again.",
                canRetry = true,
            )
        } else {
            ComputerFailure(
                title = "Couldn’t open the desktop",
                message = reason,
                nextStep = "Try again. If it keeps failing, check the cloud computer on your computer.",
                canRetry = true,
            )
        }
    }
}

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
