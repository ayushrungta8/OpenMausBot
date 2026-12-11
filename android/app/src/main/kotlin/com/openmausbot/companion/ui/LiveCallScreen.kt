package com.openmausbot.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openmausbot.companion.audio.LiveMediaView
import com.openmausbot.companion.core.APIError
import com.openmausbot.companion.core.Bot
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
    var error by remember { mutableStateOf<String?>(null) }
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
                error = "Couldn’t prepare the microphone for this Live call."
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
                            error = "This call ended."
                            break
                        }
                    }
                } else {
                    ended.await()
                }
                false -> Unit
                null -> error = "The provider didn’t establish an audio connection. Try the call again."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: APIError.Status) {
            error = e.serverMessage ?: "Couldn’t start the Live call (HTTP ${e.code})."
        } catch (e: Exception) {
            error = e.message ?: "Couldn’t start the Live call."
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
        error = null
        heard = ""
        said = ""
        muted = false
        environment.mic.ensure { granted ->
            if (granted) attempt += 1 else {
                error = "Allow microphone access in Android settings to join the call."
                starting = false
            }
        }
    }

    LaunchedEffect(Unit) { start() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Live with ${bot.name}") },
        text = {
            if (starting) {
                val dialogView = LocalView.current
                DisposableEffect(dialogView) {
                    val previous = dialogView.keepScreenOn
                    dialogView.keepScreenOn = true
                    onDispose { dialogView.keepScreenOn = previous }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        error != null -> error.orEmpty()
                        connected -> if (muted) "Microphone muted" else "Live"
                        starting -> "Connecting…"
                        else -> "Connecting…"
                    },
                )
                if (connected && heard.isNotEmpty()) {
                    Text("You: $heard", style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                }
                if (connected && said.isNotEmpty()) {
                    Text("${bot.name}: $said", style = MaterialTheme.typography.bodyMedium, maxLines = 4)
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
                                        error = when (text) {
                                            "server_ended" -> "This call ended."
                                            "microphone_denied" -> "Allow microphone access to join the call."
                                            "microphone_unavailable" -> "Android couldn’t open the microphone for this call."
                                            "offer_failed" -> "Couldn’t prepare the Live audio connection."
                                            else -> "The Live audio connection ended. Try the call again."
                                        }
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
        },
        confirmButton = {
            if (starting) {
                Button(onClick = onDismiss) { Text("Hang up") }
            } else {
                Button(onClick = ::start) { Text("Try again") }
            }
        },
        dismissButton = {
            if (connected) {
                TextButton(onClick = {
                    muted = !muted
                    view?.mute(muted)
                }) { Text(if (muted) "Unmute" else "Mute") }
            } else if (!starting) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}
