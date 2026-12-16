package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.listStamp
import kotlinx.coroutines.launch

@Composable
internal fun UpdatesSheet(onOpen: (Chat) -> Unit, onDismiss: () -> Unit) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()

    val updates = remember(state) { state.updates }
    val sections = remember(updates) {
        UpdateKind.entries.mapNotNull { kind ->
            val items = updates.filter { it.kind == kind }
            if (items.isEmpty()) null else kind to items
        }
    }
    // One pass over the fleet rather than one per row: resolving a face walks the
    // chat's visible transcript.
    val meta = remember(state, updates) {
        val now = System.currentTimeMillis()
        updates.associate { update ->
            val chat = update.chat
            val taskStamp = when (chat) {
                is Chat.BotChat -> chat.bot.tasks?.firstOrNull { it.threadId == chat.threadId }?.listStamp ?: 0.0
                is Chat.RoomChat -> chat.room.tasks?.firstOrNull { it.threadId == chat.threadId }?.listStamp ?: 0.0
            }
            val lastStamp = state.visibleTranscript(chat.threadId).lastOrNull()?.at ?: 0.0
            val at = maxOf(taskStamp, lastStamp)
            update.id to UpdateRowMeta(
                face = MausState.forChat(chat, state),
                stamp = if (at > 0.0) RelativeStamp.list(at, now) else "",
            )
        }
    }
    val palette = studioPalette()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler { onDismiss() }
        StudioBackdrop {
            StudioHeader(title = "Updates", onBack = onDismiss)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (sections.isEmpty()) {
                    item(key = "empty") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = UpdatesSummary.EMPTY_TITLE,
                                color = palette.ink,
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = UpdatesSummary.EMPTY_DESCRIPTION,
                                color = palette.sub,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                sections.forEach { (kind, items) ->
                    item(key = "section-$kind") {
                        Text(
                            text = updateSectionTitle(kind),
                            color = palette.sub,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 19.dp, end = 19.dp, top = 18.dp, bottom = 4.dp),
                        )
                    }
                    items(items, key = { it.id }) { update ->
                        UpdateRow(
                            update = update,
                            meta = meta[update.id] ?: UpdateRowMeta(MausState.IDLE, ""),
                            onOpen = { onOpen(update.chat) },
                        )
                    }
                }
            }
        }
    }
}

private data class UpdateRowMeta(
    val face: MausState,
    val stamp: String,
)

private fun updateSectionTitle(kind: UpdateKind): String = when (kind) {
    UpdateKind.NEEDS_YOU -> "Needs you"
    UpdateKind.WORKING -> "Working"
    UpdateKind.TO_REVIEW -> "Ready"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateRow(update: ChatUpdate, meta: UpdateRowMeta, onOpen: () -> Unit) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var answering by remember(update.id) { mutableStateOf(false) }
    val palette = studioPalette()
    val card = update.card
    val line = remember(update.line, update.kind) {
        if (update.kind == UpdateKind.NEEDS_YOU) update.line else plainRosterPreview(update.line)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 74.dp)
            .clickable(role = Role.Button, onClickLabel = "Open thread", onClick = onOpen)
            .padding(horizontal = 19.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(chat = update.chat, size = 46.dp, state = meta.face, animated = update.chat.busy)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = update.chat.threadTitle,
                    color = palette.ink,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when (update.kind) {
                    UpdateKind.NEEDS_YOU -> Text(
                        text = "Needs you",
                        color = palette.amber,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    UpdateKind.WORKING -> if (!update.queued) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = palette.sub,
                        )
                    }
                    UpdateKind.TO_REVIEW -> if (meta.stamp.isNotEmpty()) {
                        Text(
                            text = meta.stamp,
                            color = palette.sub,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (line.isNotBlank() || update.kind == UpdateKind.TO_REVIEW) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = line,
                        color = palette.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        maxLines = if (update.kind == UpdateKind.NEEDS_YOU) 3 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (update.kind == UpdateKind.TO_REVIEW && update.chat.unread) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(palette.violet, CircleShape)
                                .semantics { contentDescription = "Unread" },
                        )
                    }
                }
            }

            if (update.kind == UpdateKind.NEEDS_YOU && card != null && card.isPending) {
                if (card.skillRequest != null || card.questionRequest != null) {
                    Text(
                        text = if (card.skillRequest != null) "Open chat to review the skill" else "Open chat to answer",
                        color = palette.sub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    // The answers are the card's own options, exactly as the chat
                    // screen draws them — never a choice invented here.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        card.options.forEach { option ->
                            val refusal = ApprovalChoices.emphasis(option) == OptionEmphasis.SECONDARY
                            UpdateActionButton(
                                label = option,
                                enabled = !answering,
                                tonal = refusal,
                                onClick = {
                                    haptics.play(TactileAction.CHOOSE_APPROVAL)
                                    answering = true
                                    scope.launch {
                                        ApprovalAnswers.choose(session, update.chat, card, option)
                                        answering = false
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateActionButton(
    label: String,
    enabled: Boolean,
    tonal: Boolean,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (tonal) palette.wash else palette.ink)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 17.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (tonal) palette.ink else palette.canvas,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}
