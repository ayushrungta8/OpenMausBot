package com.openmausbot.companion.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BrowserPreview
import com.openmausbot.companion.core.ScreenFrame
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ComputerScreen(botId: String, onBack: () -> Unit, threadId: String? = null) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsStateWithLifecycle()
    val status by session.status.collectAsStateWithLifecycle()
    val connection by session.connection.collectAsStateWithLifecycle()
    val bot = state.bot(botId)
    if (bot == null) {
        LaunchedEffect(botId) { onBack() }
        return
    }
    key(session, connection?.id, botId, threadId) {
        ComputerContent(bot, threadId, status, state.screens[botId], onBack)
    }
}

private class BrowserDisplay(val preview: BrowserPreview, val image: ImageBitmap? = null)

@Composable
private fun ComputerContent(
    bot: Bot,
    threadId: String?,
    status: Session.Status,
    frame: ScreenFrame?,
    onBack: () -> Unit,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val scope = rememberCoroutineScope()

    if (ComputerPolicy.watchesDesktop(bot)) {
        LifecycleStartEffect(session, bot.id) {
            val watch = ScreenWatch(start = session::watchScreen, stop = session::stopWatchingScreen)
            watch.watch(bot.id)
            onStopOrDispose { watch.release() }
        }
    }
    val browser = if (ComputerPolicy.isOff(bot)) null else browserDisplay(session, bot.id, threadId)
    val desktopImage = remember(frame) { frame?.data?.decodePreview() }
    val preview = ComputerPolicy.preview(
        bot,
        status,
        hasImage = desktopImage != null,
        invalidFrame = ComputerPolicy.watchesDesktop(bot) && frame != null && desktopImage == null,
        browser = browser?.preview,
        hasBrowserImage = browser?.image != null,
    )
    var confirming by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<ComputerFailure?>(null) }

    val errorColor = MaterialTheme.colorScheme.error

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        SettingsHeader(bot.name, onBack)
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val image = when (preview) {
                ComputerPreview.BROWSER_LIVE -> browser?.image
                ComputerPreview.LIVE, ComputerPreview.LAST_FRAME -> desktopImage
                else -> null
            }
            if (image == null) {
                ComputerPlaceholder(preview = preview, status = status)
            } else {
                val live = preview != ComputerPreview.LAST_FRAME
                Column(Modifier.fillMaxSize()) {
                    Text(
                        when {
                            live -> "Live preview"
                            status != Session.Status.Live -> "Last preview · Connection unavailable"
                            else -> "Last preview"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (live) successTint else secondaryTint,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                    Box(
                        Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Color.Black),
                    ) {
                        key(preview == ComputerPreview.BROWSER_LIVE) {
                            ZoomableImage(image, "${bot.name}'s computer", preserveZoom = true)
                        }
                    }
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
        } else if (preview != ComputerPreview.BROWSER_LIVE) {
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
private fun browserDisplay(session: Session, botId: String, threadId: String?): BrowserDisplay {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val display by produceState(BrowserDisplay(BrowserPreview.Loading), lifecycle, session, botId, threadId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                session.browserPreview(botId, threadId).collect { preview ->
                    val image = (preview as? BrowserPreview.Frame)?.let { frame ->
                        withContext(Dispatchers.Default) { frame.bytes.decodePreview() }
                    }
                    value = BrowserDisplay(preview, image)
                }
            } finally {
                value = BrowserDisplay(BrowserPreview.Loading)
            }
        }
    }
    return display
}

private fun ByteArray.decodePreview(): ImageBitmap? =
    BitmapFactory.decodeByteArray(this, 0, size)?.asImageBitmap()

@Composable
private fun ComputerPlaceholder(preview: ComputerPreview, status: Session.Status) {
    val content = ComputerPolicy.placeholder(preview, status) ?: return
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (preview in setOf(ComputerPreview.CONNECTING, ComputerPreview.WAITING, ComputerPreview.BROWSER_LOADING)) {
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
        content.message?.let { message ->
            Text(message, style = MaterialTheme.typography.bodyMedium, color = secondaryTint, textAlign = TextAlign.Center)
        }
        content.nextStep?.let { step ->
            Text(step, style = MaterialTheme.typography.bodySmall, color = secondaryTint, textAlign = TextAlign.Center)
        }
    }
}
