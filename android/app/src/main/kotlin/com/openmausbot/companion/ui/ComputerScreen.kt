package com.openmausbot.companion.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.launch

/**
 * A bot's computer, live — the port of `ios/App/ComputerView.swift`.
 *
 * Watch-only: no clicking, no typing, no zoom. The frame is fit to the bounds and
 * lands as a letterbox, because the desktop is wider than the phone.
 *
 * Frames are expensive — hundreds of kilobytes of base64 each — so `Session` only
 * asks for them while this screen is on. [ScreenWatch] holds exactly one watcher
 * for the composable's lifetime.
 */
@Composable
fun ComputerScreen(botId: String, onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val scope = rememberCoroutineScope()
    val state by session.state.collectAsState()
    val status by session.status.collectAsState()
    val connection by session.connection.collectAsState()
    val connectionId = connection?.id

    val bot = remember(state, botId) { state.bot(botId) }
    if (bot == null) {
        LaunchedEffect(botId) { onBack() }
        return
    }

    // Enter asks the stream for screens, leave asks it to stop and drops the
    // frame. Backgrounding does not pass through here: the stream is torn down
    // whole and resumes with screens still on, which is what iOS does.
    DisposableEffect(botId) {
        val watch = ScreenWatch(
            start = session::watchScreen,
            stop = session::stopWatchingScreen,
        )
        watch.watch(botId)
        onDispose { watch.release() }
    }

    var confirming by remember(botId, connectionId) { mutableStateOf(false) }
    var opening by remember(botId, connectionId) { mutableStateOf(false) }
    var failure by remember(botId, connectionId) { mutableStateOf<ComputerFailure?>(null) }

    val frame = state.screens[botId]
    val image: ImageBitmap? = remember(frame) {
        frame?.data
            ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
            ?.asImageBitmap()
    }

    val preview = ComputerPolicy.preview(bot, status, hasImage = image != null, invalidFrame = frame != null && image == null)
    val errorColor = MaterialTheme.colorScheme.error

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        SettingsHeader(bot.name, onBack)
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (image == null || preview == ComputerPreview.OFF || preview == ComputerPreview.BROWSER_ONLY) {
                ComputerPlaceholder(preview = preview, status = status)
            } else {
                Column(Modifier.fillMaxSize()) {
                    Text(
                        when {
                            preview == ComputerPreview.LIVE -> "Live preview"
                            status != Session.Status.Live -> "Last preview · Connection unavailable"
                            else -> "Last preview"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (preview == ComputerPreview.LIVE) successTint else secondaryTint,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                    Image(
                        bitmap = image,
                        contentDescription = "${bot.name}'s computer",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                    )
                }
            }
        }

        if (ComputerPolicy.showsCloudDesktop(bot)) {
            HorizontalDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                failure?.let { problem ->
                    Text(
                        text = problem.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = errorColor,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = problem.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = errorColor,
                        textAlign = TextAlign.Center,
                    )
                    problem.nextStep?.let { step ->
                        Text(
                            text = step,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Button(
                    onClick = {
                        confirming = true
                        failure = null
                    },
                    enabled = !opening && status == Session.Status.Live && failure?.canRetry != false,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (opening) "Opening desktop…" else if (failure?.canRetry == true) "Try again" else ComputerPolicy.OPEN_DESKTOP,
                        textAlign = TextAlign.Center,
                    )
                }
                if (failure == null) {
                    ComputerPolicy.desktopBlockNote(status)?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = secondaryTint,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Text(
                    text = ComputerPolicy.VNC_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTint,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            ComputerPolicy.previewOnlyNote(bot)?.let { note ->
                HorizontalDivider()
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                )
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(ComputerPolicy.CONFIRM_TITLE) },
            text = { Text(ComputerPolicy.CONFIRM_MESSAGE) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        opening = true
                        failure = null
                        scope.launch {
                            try {
                                // Minted per join, handed straight to the browser
                                // and kept nowhere: no field, no saved state, no
                                // log. The next join asks the harness again.
                                val reason = environment.openCloudDesktop(session.cloudDesktop(bot))
                                failure = reason?.let { ComputerPolicy.desktopOpenFailure(it) }
                            } catch (error: Throwable) {
                                if (error is kotlinx.coroutines.CancellationException) throw error
                                failure = ComputerPolicy.desktopFailure(error)
                            } finally {
                                opening = false
                            }
                        }
                    },
                ) { Text("Open desktop") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ComputerPlaceholder(preview: ComputerPreview, status: Session.Status) {
    val content = ComputerPolicy.placeholder(preview, status) ?: return
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (preview == ComputerPreview.CONNECTING || preview == ComputerPreview.WAITING) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_display),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = secondaryTint,
            )
        }
        Text(content.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(content.message, style = MaterialTheme.typography.bodyMedium, color = secondaryTint, textAlign = TextAlign.Center)
        content.nextStep?.let { step ->
            Text(step, style = MaterialTheme.typography.bodySmall, color = secondaryTint, textAlign = TextAlign.Center)
        }
    }
}
