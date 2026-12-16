package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.R
import com.openmausbot.companion.audio.CallSpeaker
import com.openmausbot.companion.audio.DeviceCallVoice
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.dictation.SpeechDictation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Call mode — the bot on the line, on the phone. The port of
 * `ios/App/CallView.swift`, and deliberately HALF-DUPLEX for the same reason:
 * the microphone is live only while the bot is not speaking. Interrupting is
 * a tap instead.
 *
 * Turn-taking is the silence endpointer in [com.openmausbot.companion.dictation.SpeechDictation.listenForTurn]:
 * the turn ends [CallRules.ENDPOINT_GAP_MILLIS] after the transcript last
 * changed. Waiting is narrated — every activity chip the harness phrases for
 * a voice is read as it lands — so an agent turn of tool calls sounds like
 * someone working rather than a dropped call. Approvals and questions are
 * announced, not answered by voice; answering them happens in the chat.
 */
@Composable
internal fun CallScreen(
    bot: Bot,
    onDismiss: () -> Unit,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val microphone = environment.dictation
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val speaker = remember { CallSpeaker(context) }
    val deviceVoice = remember { DeviceCallVoice(context) }
    val state by session.state.collectAsState()
    val current = state.botForThread(bot.threadId) ?: bot
    val messages = remember(state, bot.threadId) { state.visibleTranscript(bot.threadId) }
    val transcript by microphone.transcript.collectAsState()
    val microphoneError by microphone.error.collectAsState()
    val micStarting by microphone.isStarting.collectAsState()
    val micListening by microphone.isListening.collectAsState()
    val speaking by speaker.isSpeaking.collectAsState()

    var phase by remember { mutableStateOf(if (current.busy == true) CallPhase.WORKING else CallPhase.LISTENING) }
    var note by remember { mutableStateOf<String?>(null) }
    // Everything already on screen when the call starts has been read or
    // ignored — a call must not open by reciting the backlog.
    val spokenIds = remember { messages.mapTo(mutableSetOf()) { it.id } }
    val announcedRequests = remember { mutableSetOf<String>() }
    var speechJob by remember { mutableStateOf<Job?>(null) }

    fun listen() {
        phase = CallPhase.LISTENING
        microphone.listenForTurn(CallRules.ENDPOINT_GAP_MILLIS) { heard ->
            val said = heard.trim()
            if (said.isEmpty()) {
                listen()
            } else {
                phase = CallPhase.SENDING
                note = null
                scope.launch {
                    if (!session.send(said, emptyList(), Chat.BotChat(current))) {
                        note = session.actionError ?: "Couldn’t send what you said."
                        session.actionError = null
                        if (phase == CallPhase.SENDING) listen()
                    }
                }
            }
        }
    }

    fun say(text: String, whileWorking: Boolean = false) {
        val previous = speechJob
        previous?.cancel()
        microphone.stop()
        phase = CallPhase.SPEAKING
        note = null
        speechJob = scope.launch {
            previous?.join()
            try {
                val prepared = session.prepareSpeech(text, current.voice)
                if (prepared.utterances.isNotEmpty()) {
                    val clips = if (prepared.ready) {
                        try {
                            prepared.utterances.map { session.speak(it, current.voice) }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    } else null
                    val played = if (clips != null) speaker.speak(clips) else deviceVoice.speak(prepared.utterances)
                    if (!played) note = if (clips != null) {
                        "Couldn’t play the reply."
                    } else {
                        "Couldn’t play the reply. Check Android’s text-to-speech settings."
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                note = error.message ?: "Couldn’t speak that."
            }
            if (whileWorking && session.state.value.botForThread(bot.threadId)?.busy == true) {
                phase = CallPhase.WORKING
            } else {
                listen()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (phase == CallPhase.LISTENING) listen()
    }

    LaunchedEffect(messages, current.busy) {
        val fresh = messages.filter { it.id !in spokenIds }
        spokenIds += fresh.map { it.id }
        val pendingCard = messages.lastOrNull { it.card?.isPending == true }
        when (val action = CallRules.react(
            name = current.name,
            fresh = fresh,
            pendingCard = pendingCard,
            announced = announcedRequests,
            phase = phase,
            busy = current.busy == true,
            speakerSpeaking = speaking,
        )) {
            is CallAction.Announce -> {
                pendingCard?.card?.requestId?.let { announcedRequests += it }
                say(action.text)
            }
            is CallAction.SayReply -> say(action.text)
            is CallAction.SayChip -> say(action.text, whileWorking = true)
            CallAction.StopListeningAndWork -> {
                microphone.stop()
                phase = CallPhase.WORKING
            }
            CallAction.Listen -> listen()
            CallAction.None -> Unit
        }
    }

    fun hangUp() {
        speechJob?.cancel()
        microphone.stop()
        speaker.stop()
        deviceVoice.stop()
        onDismiss()
    }

    fun interrupt() {
        if (phase != CallPhase.SPEAKING) return
        val previous = speechJob
        previous?.cancel()
        speaker.stop()
        deviceVoice.stop()
        speechJob = scope.launch {
            previous?.join()
            if (phase == CallPhase.SPEAKING) listen()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            speechJob?.cancel()
            microphone.stop()
            speaker.stop()
            deviceVoice.close()
        }
    }

    Dialog(
        onDismissRequest = ::hangUp,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        StudioDialogBars()
        BackHandler { hangUp() }
        val palette = studioPalette()
        val pulse = rememberInfiniteTransition(label = "speaking")
        val breathe by pulse.animateFloat(
            initialValue = 1f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
            label = "breathe",
        )
        val permissionDenied = microphoneError == SpeechDictation.MIC_DENIED_MESSAGE
        val phaseLabel = when {
            phase == CallPhase.LISTENING && permissionDenied -> "Microphone access needed"
            phase == CallPhase.LISTENING && microphoneError != null -> "Microphone unavailable"
            phase == CallPhase.LISTENING && micStarting -> "Starting microphone…"
            phase == CallPhase.LISTENING && !micListening -> "Microphone paused"
            else -> CallRules.phaseText(phase, current.name)
        }
        val avatarSize = if (LocalDensity.current.fontScale >= 1.5f) 112.dp else 138.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.canvas)
                .systemBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                BotAvatar(
                    bot = current,
                    size = avatarSize,
                    state = if (phase == CallPhase.SPEAKING) MausState.HAPPY else MausState.forChat(Chat.BotChat(current), messages.lastOrNull()),
                    contentDescription = "${current.name} avatar",
                    modifier = Modifier.graphicsLayer {
                        val scale = if (phase == CallPhase.SPEAKING) breathe else 1f
                        scaleX = scale
                        scaleY = scale
                    },
                )
                Text(
                    text = current.name,
                    color = palette.ink,
                    fontSize = 31.sp,
                    lineHeight = 37.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.9).sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = phaseLabel,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                )
                if (phase == CallPhase.LISTENING && !micListening && !micStarting) {
                    if (permissionDenied) {
                        CallHint("Allow microphone access in Android settings to speak.")
                        CallPillButton(
                            label = "Open app settings",
                            onClick = environment.openAppSettings,
                        )
                    } else {
                        microphoneError?.let { CallHint(it) }
                    }
                    CallPillButton(
                        label = "Try microphone again",
                        onClick = ::listen,
                    )
                }
                if (transcript.isNotEmpty() && phase == CallPhase.LISTENING && micListening) {
                    Text(
                        text = transcript,
                        color = palette.ink,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                    )
                }
                note?.let { CallHint(it) }
            }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (microphoneError == null || phase == CallPhase.SPEAKING) {
                    CallPillButton(
                        label = "Interrupt",
                        icon = R.drawable.ic_pan_tool,
                        onClick = ::interrupt,
                        enabled = phase == CallPhase.SPEAKING,
                        contentDescription = "Interrupt and speak",
                        modifier = Modifier.weight(1f),
                    )
                }
                CallPillButton(
                    label = "End",
                    icon = R.drawable.ic_call_end,
                    onClick = ::hangUp,
                    negative = true,
                    contentDescription = "End call",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CallHint(text: String) {
    val palette = studioPalette()
    Text(
        text = text,
        color = palette.sub,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        textAlign = TextAlign.Center,
    )
}

@Composable
internal fun CallPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    enabled: Boolean = true,
    negative: Boolean = false,
    solid: Boolean = false,
    contentDescription: String? = null,
) {
    val palette = studioPalette()
    val container = when {
        negative -> palette.error
        solid -> palette.ink
        else -> palette.wash
    }
    val content = when {
        !enabled -> palette.sub
        negative -> palette.danger
        solid -> palette.canvas
        else -> palette.ink
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(
                if (contentDescription == null) {
                    Modifier
                } else {
                    Modifier.semantics { this.contentDescription = contentDescription }
                },
            )
            .padding(horizontal = 17.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            color = content,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = if (contentDescription == null) Modifier else Modifier.clearAndSetSemantics { },
        )
    }
}
