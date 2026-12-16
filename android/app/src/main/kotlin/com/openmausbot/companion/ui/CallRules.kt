package com.openmausbot.companion.ui

import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Message

/** Where a call is — `CallView.Phase` on iOS. */
enum class CallPhase { LISTENING, SENDING, WORKING, SPEAKING }

/** What the call does next, decided from what just changed. */
sealed class CallAction {
    /** A pending approval or question: announce it, then listen. */
    data class Announce(val text: String) : CallAction()

    /** A reply landed: read it, then listen. */
    data class SayReply(val text: String) : CallAction()

    /** An activity chip the harness phrased for a voice: read it, then keep working. */
    data class SayChip(val text: String) : CallAction()

    /** The bot went busy while the mic was open: close it and wait. */
    data object StopListeningAndWork : CallAction()

    /** The bot went idle with nothing to say: open the mic. */
    data object Listen : CallAction()

    data object None : CallAction()
}

internal data class CallFailure(
    val title: String,
    val message: String,
    val nextStep: String?,
    val canRetry: Boolean,
)

/**
 * The call loop's decisions, with no audio in them — the rules half of
 * `ios/App/CallView.swift`.
 *
 * Half-duplex on purpose: the microphone is live only while the bot is not
 * speaking. A recognizer that hears even a little of the bot's own voice
 * sends it back as a message, and the two of them talk forever.
 */
internal object CallRules {
    /** The turn ends this long after the transcript last changed — the desktop's endpointer. */
    const val ENDPOINT_GAP_MILLIS: Long = 850L

    fun phaseText(phase: CallPhase, name: String): String = when (phase) {
        CallPhase.LISTENING -> "Listening…"
        CallPhase.SENDING -> "Sending…"
        CallPhase.WORKING -> "$name is working…"
        CallPhase.SPEAKING -> "Speaking"
    }

    /**
     * Approvals and questions are announced, not answered by voice: saying
     * "yes" to a permission is not the kind of thing to infer from a sentence
     * that happened to contain the word.
     */
    fun announcement(name: String, isPermission: Boolean): String =
        "$name ${if (isPermission) "is asking for permission" else "has a question"}. Open the chat to answer it."

    /**
     * `react()` in the Swift. [fresh] are the messages that arrived since the
     * last look; [pendingCard] the newest unanswered card; [announced] the
     * request ids already spoken.
     */
    fun react(
        name: String,
        fresh: List<Message>,
        pendingCard: Message?,
        announced: Set<String>,
        phase: CallPhase,
        busy: Boolean,
        speakerSpeaking: Boolean,
    ): CallAction {
        val request = pendingCard?.card?.requestId
        if (pendingCard != null && request != null && request !in announced && phase != CallPhase.SPEAKING) {
            return CallAction.Announce(announcement(name, pendingCard.card?.tool != null))
        }
        val reply = fresh.lastOrNull {
            it.role == Message.Role.BOT && it.kind == Message.Kind.TEXT && !it.text.isNullOrBlank()
        }
        if (reply != null) return CallAction.SayReply(reply.text.orEmpty())
        val chip = fresh.lastOrNull { it.kind == Message.Kind.ACTIVITY && it.tool?.spoken != null }
        if (chip != null && phase == CallPhase.WORKING) return CallAction.SayChip(chip.tool?.spoken.orEmpty())
        if (busy) {
            return if (phase == CallPhase.LISTENING || phase == CallPhase.SENDING) {
                CallAction.StopListeningAndWork
            } else {
                CallAction.None
            }
        }
        if ((phase == CallPhase.WORKING || phase == CallPhase.SENDING) && !speakerSpeaking) return CallAction.Listen
        return CallAction.None
    }

    fun failure(error: Throwable): CallFailure {
        val status = error as? APIError.Status
        return failure(status?.code, status?.serverMessage ?: error.message)
    }

    fun failure(code: Int?, rawMessage: String?): CallFailure {
        val message = rawMessage?.trim().orEmpty()
        val lower = message.lowercase()
        if (lower.contains("only an admin or the owner") || lower.contains("requires an owner or admin") || lower.contains("owner or admin")) {
            val service = when {
                lower.contains("custom endpoint") || lower.contains("custom calling service") -> "a custom Live call service"
                lower.contains("azure openai") -> "Azure OpenAI"
                lower.contains("fish audio") -> "Fish Audio"
                lower.contains("elevenlabs") -> "ElevenLabs"
                lower.contains("gemini") -> "Gemini"
                else -> "its current Live call service"
            }
            return CallFailure(
                title = "Live calls need the owner or an admin",
                message = "This computer uses $service for Live calls, which only its owner or an admin can use from this phone.",
                nextStep = "Start the call on your computer, or pair this phone from OpenMausBot → Settings → Remote access while signed in as the owner or an admin.",
                canRetry = false,
            )
        }
        if (lower.contains("requires the local desktop app") || lower.contains("codex live calls")) {
            return CallFailure(
                title = "Open this call on your computer",
                message = message.ifEmpty { "Codex Live calls work only in OpenMausBot on macOS or Windows." },
                nextStep = "Open this chat in OpenMausBot on your Mac or Windows computer with Codex set up in Settings → AI.",
                canRetry = false,
            )
        }
        if (lower.contains("not in the phone app yet") || lower.contains("work in the desktop app or a web browser")) {
            val provider = when {
                lower.contains("fish audio") -> "Fish Audio "
                lower.contains("elevenlabs") -> "ElevenLabs "
                lower.contains("gemini") -> "Gemini "
                else -> ""
            }
            return CallFailure(
                title = "${provider}Live calls aren’t available in the phone app yet",
                message = message.ifEmpty { "This Live call service works in the desktop app or a web browser." },
                nextStep = "Open this chat in the desktop app or a web browser.",
                canRetry = false,
            )
        }
        if (lower.contains("already running")) {
            return CallFailure(
                title = "Another Live call is already running",
                message = message.ifEmpty { "A Live call is already running." },
                nextStep = "End the call on the other device, then try again.",
                canRetry = true,
            )
        }
        if (lower.contains("sign-in that started this call has ended") || code == 401) {
            return CallFailure(
                title = "This phone needs to pair again",
                message = message.ifEmpty { "The sign-in that started this call has ended." },
                nextStep = "Open Settings → Connection on this phone and pair it again from Phone settings on your computer.",
                canRetry = false,
            )
        }
        if (lower.contains("add it in settings") || lower.contains("add them in call settings") ||
            lower.contains("use your own openai key") || lower.contains("need the resource endpoint") ||
            lower.contains("need its address and its own key") ||
            (lower.contains("live calls through") && (lower.contains("api key") || lower.contains("need"))) ||
            (lower.contains("use live calls") && lower.contains("api key")) ||
            (lower.contains("add an ") && lower.contains("api key"))) {
            return CallFailure(
                title = "Live calls aren’t set up yet",
                message = message,
                nextStep = "On your computer, open OpenMausBot → Settings → Voice (or Settings → AI → Other services) and finish this Live call setup, then try again.",
                canRetry = true,
            )
        }
        if (code == 429) {
            return CallFailure(
                title = "The Live service is busy",
                message = message.ifEmpty { "The Live service is limiting requests right now." },
                nextStep = "Wait a moment, then try again.",
                canRetry = true,
            )
        }
        if (code == 403) {
            val lacksScope = lower.contains("lacks the admin scope")
            return CallFailure(
                title = "This phone can’t start a Live call",
                message = if (lacksScope) "This pairing can send chat messages but lacks access to Live calls."
                    else message.ifEmpty { "The computer refused this Live call." },
                nextStep = if (lacksScope) {
                    "Start the call on your computer, or pair this phone from OpenMausBot → Settings → Remote access while signed in as the owner or an admin."
                } else {
                    "Open this chat on your computer to check whether you can start a call there."
                },
                canRetry = false,
            )
        }
        if (code == 404) {
            return CallFailure(
                title = "This chat is no longer available",
                message = message.ifEmpty { "That bot or chat no longer exists on your computer." },
                nextStep = "Close this call and reopen the bot’s chat.",
                canRetry = false,
            )
        }
        if (code == 400) {
            return CallFailure(
                title = "The call couldn’t start",
                message = message.ifEmpty { "The computer rejected the call request." },
                nextStep = "Close this call and try again. If it still fails, update OpenMausBot on your computer.",
                canRetry = true,
            )
        }
        if (lower.contains("offline") || lower.contains("could not reach") || lower.contains("couldn't reach") ||
            lower.contains("failed to connect") || lower.contains("timeout") || lower.contains("timed out")) {
            return CallFailure(
                title = "Can’t reach your computer",
                message = message.ifEmpty { "This phone couldn’t reach the paired computer." },
                nextStep = "Check your connection in Settings → Connection, then try again.",
                canRetry = true,
            )
        }
        if (code != null && code in 500..599) {
            return CallFailure(
                title = "The Live service answered with an error",
                message = message.ifEmpty { "The computer reported a server error ($code)." },
                nextStep = "Check the Live call setup on your computer, then try again.",
                canRetry = true,
            )
        }
        return CallFailure(
            title = "Couldn’t start the Live call",
            message = message.ifEmpty { "The call didn’t connect." },
            nextStep = "Check that this phone is connected to your computer, then try again.",
            canRetry = true,
        )
    }

    fun microphoneDenied(): CallFailure = CallFailure(
        title = "Microphone access is off",
        message = "Android blocked the microphone, so the call can’t hear you.",
        nextStep = "Open Android Settings → Apps → OpenMausBot → Permissions → Microphone, allow access, then try again.",
        canRetry = true,
    )

    fun connectionTimeout(): CallFailure = CallFailure(
        title = "The call didn’t connect",
        message = "The Live service didn’t establish audio in time.",
        nextStep = "Check your internet connection, then try again.",
        canRetry = true,
    )

    fun mediaOfferFailed(): CallFailure = CallFailure(
        title = "Couldn’t prepare the microphone",
        message = "The phone didn’t create an audio offer for this call.",
        nextStep = "Close other apps using the microphone, then try again.",
        canRetry = true,
    )

    fun mediaEnded(reason: String): CallFailure = when (reason) {
        "server_ended" -> CallFailure(
            title = "This call ended",
            message = "The call ended on your computer.",
            nextStep = "Close this call and start a new one if you still need it.",
            canRetry = true,
        )
        "microphone_denied" -> microphoneDenied()
        "microphone_unavailable" -> CallFailure(
            title = "Android couldn’t open the microphone",
            message = "Another app may be using the microphone, or Android denied access.",
            nextStep = "Close other apps that use the microphone and try again. If Android asks, allow microphone access for OpenMausBot.",
            canRetry = true,
        )
        "offer_failed" -> mediaOfferFailed()
        else -> CallFailure(
            title = "The Live audio connection ended",
            message = "The call lost its audio connection.",
            nextStep = "Check this phone’s internet connection, then try again.",
            canRetry = true,
        )
    }
}
