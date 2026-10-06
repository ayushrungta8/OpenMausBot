package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.Chat
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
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
    val faces = remember(state, updates) {
        updates.associate { it.id to MausState.forChat(it.chat, state) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Updates", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (updates.isNotEmpty()) {
                    Spacer(Modifier.weight(1f))
                    Text(UpdatesSummary.count(updates), style = MaterialTheme.typography.bodySmall, color = secondaryTint)
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (sections.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            title = UpdatesSummary.EMPTY_TITLE,
                            description = UpdatesSummary.EMPTY_DESCRIPTION,
                            modifier = Modifier.padding(top = 24.dp),
                        )
                    }
                }

                sections.forEach { (kind, items) ->
                    item(key = "section-$kind") {
                        Text(
                            text = UpdatesSummary.sectionLabel(kind),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            // Needs you wears the colour of the chat that heads it;
                            // the other two stay quiet.
                            color = if (kind == UpdateKind.NEEDS_YOU) {
                                Color(MausPalette.argb(items.first().chat.color))
                            } else {
                                secondaryTint
                            },
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 2.dp),
                        )
                    }
                    items(items, key = { it.id }) { update ->
                        UpdateRow(
                            update = update,
                            face = faces[update.id] ?: MausState.IDLE,
                            onOpen = { onOpen(update.chat) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateRow(update: ChatUpdate, face: MausState, onOpen: () -> Unit) {
    val session = LocalCompanion.current.session
    val canAct = rememberCanAct()
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var answering by remember(update.id) { mutableStateOf(false) }
    val card = update.card
    val line = remember(update.line, update.kind) {
        if (update.kind == UpdateKind.NEEDS_YOU) update.line else plainRosterPreview(update.line)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .clickable(role = Role.Button, onClickLabel = "Open thread", onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        ChatAvatar(chat = update.chat, size = 40.dp, state = face, animated = update.chat.busy)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = update.chat.threadTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = update.chat.name,
                style = MaterialTheme.typography.labelMedium,
                color = secondaryTint,
            )
            if (line.isNotBlank()) {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = secondaryTint,
                    maxLines = if (update.kind == UpdateKind.NEEDS_YOU) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (update.kind == UpdateKind.NEEDS_YOU && card != null && card.isPending) {
                if (!canAct) {
                    ReconnectToAnswer(modifier = Modifier.padding(top = 6.dp))
                } else if (card.skillRequest != null || card.questionRequest != null) {
                    Text(
                        if (card.skillRequest != null) "Open chat to review the skill" else "Open chat to answer",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondaryTint,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                } else {
                    // The answers are the card's own options, exactly as the chat
                    // screen draws them — never a choice invented here.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        card.options.forEach { option ->
                            val refusal = ApprovalChoices.emphasis(option) == OptionEmphasis.SECONDARY
                            Button(
                                onClick = {
                                    haptics.play(TactileAction.CHOOSE_APPROVAL)
                                    answering = true
                                    scope.launch {
                                        ApprovalAnswers.choose(session, update.chat, card, option)
                                        answering = false
                                    }
                                },
                                enabled = !answering,
                                colors = if (refusal) {
                                    ButtonDefaults.filledTonalButtonColors()
                                } else {
                                    ButtonDefaults.buttonColors()
                                },
                            ) {
                                Text(option, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 8.dp),
        ) {
            when {
                update.kind == UpdateKind.WORKING && !update.queued -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
                update.kind == UpdateKind.TO_REVIEW -> Box(
                    Modifier.size(7.dp).background(Color(MausPalette.argb(update.chat.color)), CircleShape),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = secondaryTint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
