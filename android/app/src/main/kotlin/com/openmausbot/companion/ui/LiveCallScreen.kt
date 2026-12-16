package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openmausbot.companion.R
import com.openmausbot.companion.audio.LiveMediaView
import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.LiveCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun LiveCallScreen(bot: Bot, onDismiss: () -> Unit) {
    val environment = LocalCompanion.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableStateOf(0) }
    var provider by remember { mutableStateOf<String?>(null) }
    var call by remember { mutableStateOf<LiveCall?>(null) }
    var view by remember { mutableStateOf<LiveMediaView?>(null) }
    var starting by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var said by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<CallFailure?>(null) }
    val offer = remember(attempt) { CompletableDeferred<String>() }
    val ready = remember(attempt) { CompletableDeferred<Boolean>() }
    val ended = remember(attempt) { CompletableDeferred<Unit>() }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && attempt > 0 && starting) onDismiss()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(attempt) {
        if (attempt == 0) return@LaunchedEffect
        var active: LiveCall? = null
        try {
            val connection = environment.session.liveCallConnection()
            provider = connection.provider()
            val sdp = withTimeoutOrNull(20_000) { offer.await() }
            if (ended.isCompleted) return@LaunchedEffect
            if (sdp == null) {
                failure = CallRules.mediaOfferFailed()
                return@LaunchedEffect
            }
            // Read a successful start response even if the view is dismissed
            // during the request so the reserved line can always be released.
            withContext(NonCancellable) {
                active = connection.start(bot.id, bot.threadId, sdp.ifBlank { null })
            }
            val started = requireNotNull(active)
            call = started
            when (withTimeoutOrNull(25_000) { ready.await() }) {
                true -> if (started.transport["type"] == JsonPrimitive("webrtc")) {
                    while (withTimeoutOrNull(5_000) { ended.await() } == null) {
                        if (!started.isCurrent()) {
                            failure = CallRules.mediaEnded("server_ended")
                            break
                        }
                    }
                } else {
                    ended.await()
                }
                false -> Unit
                null -> failure = CallRules.connectionTimeout()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError.Status) {
            failure = CallRules.failure(e)
        } catch (e: Exception) {
            failure = CallRules.failure(e)
        } finally {
            provider = null
            call = null
            connected = false
            withContext(NonCancellable) {
                try {
                    active?.end()
                } catch (_: APIError) {
                    // A remote hang-up or a lost connection may already have ended it.
                }
            }
            starting = false
        }
    }

    fun start() {
        starting = true
        failure = null
        heard = ""
        said = ""
        muted = false
        environment.mic.ensure { granted ->
            if (granted) attempt += 1 else {
                failure = CallRules.microphoneDenied()
                starting = false
            }
        }
    }

    LaunchedEffect(Unit) { start() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        StudioDialogBars()
        if (starting) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView) {
                val previous = dialogView.keepScreenOn
                dialogView.keepScreenOn = true
                onDispose { dialogView.keepScreenOn = previous }
            }
        }
        val palette = studioPalette()
        val avatarSize = if (LocalDensity.current.fontScale >= 1.5f) 112.dp else 138.dp
        val statusText = when {
            connected -> if (muted) "Microphone muted" else "Live"
            else -> "Connecting…"
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.canvas)
                .systemBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                BotAvatar(
                    bot = bot,
                    size = avatarSize,
                    state = if (connected) MausState.HAPPY else MausState.forChat(Chat.BotChat(bot), null),
                    contentDescription = "${bot.name} avatar",
                )
                Text(
                    text = bot.name,
                    color = palette.ink,
                    fontSize = 31.sp,
                    lineHeight = 37.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.9).sp,
                    textAlign = TextAlign.Center,
                )
                val problem = failure
                if (problem != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = problem.title,
                            color = palette.danger,
                            fontSize = 17.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = problem.message,
                            color = palette.ink,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center,
                        )
                        problem.nextStep?.let { step ->
                            Text(
                                text = step,
                                color = palette.sub,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    Text(
                        text = statusText,
                        color = palette.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                if (connected && heard.isNotEmpty()) {
                    Text(
                        text = "You: $heard",
                        color = palette.ink,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                    )
                }
                if (connected && said.isNotEmpty()) {
                    Text(
                        text = "${bot.name}: $said",
                        color = palette.ink,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 4,
                    )
                }
                provider?.let { selected ->
                    AndroidView(
                        factory = { context ->
                            LiveMediaView(context, selected, scope) { type, text ->
                                when (type) {
                                    "offer" -> offer.complete(text)
                                    "connected" -> {
                                        connected = true
                                        ready.complete(true)
                                    }
                                    "heard" -> heard = text
                                    "said" -> said = text
                                    "ended" -> {
                                        failure = CallRules.mediaEnded(text)
                                        ready.complete(false)
                                        ended.complete(Unit)
                                        offer.complete("")
                                    }
                                }
                            }.also { view = it }
                        },
                        modifier = Modifier.size(1.dp),
                        update = { media -> call?.let(media::connect) },
                        onRelease = {
                            view = null
                            it.release()
                        },
                        onReset = null,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    connected -> {
                        CallPillButton(
                            label = if (muted) "Unmute" else "Mute",
                            icon = if (muted) R.drawable.ic_volume_off else R.drawable.ic_mic,
                            onClick = {
                                muted = !muted
                                view?.mute(muted)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        CallPillButton(
                            label = "Hang up",
                            onClick = onDismiss,
                            negative = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    starting -> CallPillButton(
                        label = "Hang up",
                        onClick = onDismiss,
                        negative = true,
                        modifier = Modifier.weight(1f),
                    )
                    failure != null && failure?.canRetry == false -> CallPillButton(
                        label = "Close",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    else -> {
                        CallPillButton(
                            label = "Close",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        )
                        CallPillButton(
                            label = "Try again",
                            onClick = ::start,
                            solid = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
