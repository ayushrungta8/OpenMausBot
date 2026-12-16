package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.QuotePreviewState

@Composable
fun QuotePreview(
    preview: QuotePreviewState,
    contextLabel: String,
    onLoadEarlier: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    val palette = studioPalette()
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvas)
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onClose()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        key(preview.quote.threadId, preview.quote.messageId) {
            QuotePreviewCard(
                preview = preview,
                contextLabel = contextLabel,
                onLoadEarlier = onLoadEarlier,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun QuotePreviewCard(
    preview: QuotePreviewState,
    contextLabel: String,
    onLoadEarlier: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = quotePreviewColors()
    val shape = RoundedCornerShape(30.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.divider, shape),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(colors.accent.copy(alpha = 0.18f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(colors.accent, CircleShape),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = contextLabel,
                        color = colors.headerText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = QuoteFormatting.kindLabel(preview.source?.kind ?: preview.quote.kind) + " · Quoted message",
                        color = colors.time,
                        fontSize = 12.sp,
                    )
                }
                TouchTarget(onClick = onClose, contentDescription = "Close quoted message") {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = colors.headerText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            HorizontalDivider(color = colors.divider)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    preview.loading -> Column(
                        modifier = Modifier.align(Alignment.Center).semantics {
                            contentDescription = "Loading quoted message"
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = colors.accent,
                            strokeWidth = 2.dp,
                        )
                        Text("Loading quoted message", color = colors.time, fontSize = 13.sp)
                    }

                    preview.source == null -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Source unavailable",
                            color = colors.headerText,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "This message is no longer available.",
                            color = colors.time,
                            fontSize = 13.sp,
                        )
                    }

                    else -> QuotePreviewMessages(
                        preview = preview,
                        colors = colors,
                        contextLabel = contextLabel,
                        onLoadEarlier = onLoadEarlier,
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .clip(RoundedCornerShape(40.dp))
                        .background(colors.returnBackground)
                        .clickable(role = Role.Button, onClick = onClose)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Back to today",
                        color = colors.returnText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.returnText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuotePreviewMessages(
    preview: QuotePreviewState,
    colors: QuotePreviewColors,
    contextLabel: String,
    onLoadEarlier: () -> Unit,
) {
    val available = preview.source ?: return
    val listState = rememberLazyListState()
    val highlighted = preview.highlightedMessage
    val messages = if (preview.messages.isEmpty() && highlighted != null) {
        listOf(highlighted)
    } else {
        preview.messages.filter { message ->
            message.id == preview.quote.messageId || !message.text.isNullOrBlank()
        }
    }
    var initialScrollDone by remember { mutableStateOf(false) }
    var pendingAnchorId by remember { mutableStateOf<String?>(null) }
    val headerCount = if (preview.hasMore) 1 else 0

    LaunchedEffect(preview.loading, messages.size) {
        if (initialScrollDone || preview.loading) return@LaunchedEffect
        val sourceIndex = messages.indexOfFirst { it.id == preview.quote.messageId }
        if (sourceIndex >= 0) {
            listState.scrollToItem(sourceIndex + headerCount)
        }
        initialScrollDone = true
    }
    LaunchedEffect(messages.size, pendingAnchorId, preview.loadingOlder) {
        val anchor = pendingAnchorId ?: return@LaunchedEffect
        if (preview.loadingOlder) return@LaunchedEffect
        val index = messages.indexOfFirst { it.id == anchor }
        if (index >= 0) {
            listState.scrollToItem(index + headerCount)
        }
        pendingAnchorId = null
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        if (preview.hasMore) {
            item(key = "preview-load-earlier") {
                TextButton(
                    onClick = {
                        if (!preview.loadingOlder) {
                            val index = (listState.firstVisibleItemIndex - headerCount).coerceAtLeast(0)
                            pendingAnchorId = messages.getOrNull(index)?.id
                            onLoadEarlier()
                        }
                    },
                    enabled = !preview.loadingOlder,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (preview.loadingOlder) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = colors.accent,
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text("Load earlier messages", color = colors.accentText, fontSize = 13.sp)
                    }
                }
            }
        }
        items(messages, key = { it.id }) { message ->
            val isSource = message.id == preview.quote.messageId
            val authorName = if (isSource) {
                QuoteFormatting.author(available)
            } else if (message.role == Message.Role.USER) {
                QuoteFormatting.author(Message.Role.USER, message.from?.name ?: "")
            } else {
                message.from?.name?.takeIf { it.isNotBlank() }
                    ?: contextLabel.substringBefore(" · ").ifBlank { "Bot" }
            }
            PreviewMessageRow(
                message = message,
                text = if (isSource) available.text else message.text.orEmpty(),
                authorName = authorName,
                highlighted = isSource,
                colors = colors,
            )
        }
    }
}

@Composable
private fun PreviewMessageRow(
    message: Message,
    text: String,
    authorName: String,
    highlighted: Boolean,
    colors: QuotePreviewColors,
) {
    val mine = message.role == Message.Role.USER
    val shape = if (mine) {
        RoundedCornerShape(topStart = 21.dp, topEnd = 21.dp, bottomEnd = 6.dp, bottomStart = 21.dp)
    } else {
        RoundedCornerShape(topStart = 6.dp, topEnd = 21.dp, bottomEnd = 21.dp, bottomStart = 21.dp)
    }
    val fill = when {
        highlighted && mine -> colors.markMine
        highlighted -> colors.markReply
        mine -> colors.mine
        else -> colors.reply
    }
    val textColor = if (mine) colors.mineText else colors.replyText
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (!mine) {
            Text(
                text = authorName,
                color = colors.accentText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        Box(
            modifier = Modifier
                .then(
                    if (highlighted) {
                        Modifier
                            .clip(RoundedCornerShape(26.dp))
                            .background(colors.markHalo)
                            .padding(5.dp)
                    } else {
                        Modifier
                    },
                )
                .widthIn(max = 340.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(fill)
                    .then(
                        if (highlighted) {
                            Modifier
                                .border(3.dp, colors.mark, shape)
                                .semantics { stateDescription = "Quoted source" }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 15.dp, vertical = 12.dp),
            ) {
                Text(
                    text = text,
                    color = textColor,
                    fontSize = 15.5.sp,
                    lineHeight = 22.5.sp,
                    letterSpacing = (-0.4).sp,
                )
            }
        }
    }
}

private data class QuotePreviewColors(
    val dark: Boolean,
    val card: Color,
    val headerText: Color,
    val divider: Color,
    val reply: Color,
    val replyText: Color,
    val mine: Color,
    val mineText: Color,
    val time: Color,
    val accentText: Color,
    val accent: Color,
    val mark: Color,
    val markHalo: Color,
    val markMine: Color,
    val markReply: Color,
    val returnBackground: Color,
    val returnText: Color,
)

@Composable
private fun quotePreviewColors(): QuotePreviewColors {
    val palette = studioPalette()
    val dark = palette.canvas.luminance() < 0.5f
    return QuotePreviewColors(
        dark = dark,
        card = palette.canvas,
        headerText = palette.ink,
        divider = palette.line.copy(alpha = 0.65f),
        reply = palette.wash,
        replyText = palette.ink,
        mine = palette.ink,
        mineText = palette.canvas,
        time = palette.sub,
        accentText = palette.violet,
        accent = palette.violet,
        mark = palette.violet,
        markHalo = palette.violet.copy(alpha = 0.16f),
        markMine = if (dark) {
            lerp(palette.ink, palette.violet, 0.22f)
        } else {
            lerp(palette.ink, palette.violet, 0.42f)
        },
        markReply = if (dark) lerp(palette.wash, palette.violet, 0.16f) else palette.lilac,
        returnBackground = palette.lilac,
        returnText = palette.violet,
    )
}
