package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.chat
import com.openmausbot.companion.core.chatSummary
import com.openmausbot.companion.core.displayTitle
import com.openmausbot.companion.core.isArchived
import com.openmausbot.companion.core.listStamp
import com.openmausbot.companion.core.threadGroups

internal data class HistoryThread(
    val target: ChatTarget.Bot,
    val botName: String,
    val color: String,
    val title: String,
    val lastActivity: Double,
)

internal fun CompanionState.recentBotThreads(): List<HistoryThread> =
    bots.asSequence()
        .filter { it.hidden != true }
        .flatMap { bot ->
            bot.threadGroups(queuedThreadIds = queuedThreadIds).asSequence()
                .flatMap { it.tasks.asSequence() }
                .filter { it.routineRunId == null }
                // The thread picker keeps the active thread reachable after archive.
                .filterNot { it.isArchived }
                .mapNotNull { task ->
                    val lastMessage = transcript(task.threadId).lastOrNull()?.at ?: 0.0
                    if (task.title.isBlank() && lastMessage == 0.0) return@mapNotNull null
                    HistoryThread(
                        target = ChatTarget.Bot(bot.id, task.threadId),
                        botName = bot.name,
                        color = bot.color,
                        title = task.displayTitle,
                        lastActivity = maxOf(task.listStamp, lastMessage),
                    )
                }
        }
        .distinctBy { it.target }
        .sortedByDescending { it.lastActivity }
        .toList()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistorySheet(onOpen: (Chat) -> Unit, onDismiss: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val threads = remember(state, activityDetail) { state.recentBotThreads() }
    val previews = remember(state, activityDetail, threads) {
        threads.associate { thread ->
            thread.target to state.chatSummary(thread.target, activityDetail)?.preview.orEmpty()
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column {
            Text(
                text = "History",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                if (threads.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            title = "No history yet",
                            description = "Threads you open appear here.",
                            modifier = Modifier.padding(top = 24.dp),
                        )
                    }
                }
                items(threads, key = { "${it.target.botId}-${it.target.threadId}" }) { thread ->
                    HistoryCard(
                        thread = thread,
                        preview = previews[thread.target].orEmpty(),
                        onOpen = {
                            session.state.value.chat(thread.target)?.let(onOpen)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryCard(
    thread: HistoryThread,
    preview: String,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = Color(MausPalette.argb(thread.color))
    val dark = colors.surface.luminance() < 0.5f
    val accentInk = lerp(accent, colors.onSurface, if (dark) 0.42f else 0.57f)
    val shape = RoundedCornerShape(23.dp)
    val stamp = RelativeStamp.list(thread.lastActivity, System.currentTimeMillis())
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val snippet = remember(preview) { plainRosterPreview(preview) }
    val base = colors.surfaceContainer
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = 0.26f).compositeOver(base),
                        accent.copy(alpha = 0.12f).compositeOver(base),
                    ),
                ),
            )
            .border(1.dp, accent.copy(alpha = 0.20f).compositeOver(colors.outlineVariant), shape)
            .clickable(role = Role.Button, onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = listOf(thread.title, thread.botName, stamp, snippet)
                    .filter(String::isNotBlank)
                    .joinToString(", ")
            }
            .padding(start = 17.dp, end = 17.dp, top = 13.dp, bottom = 15.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                thread.botName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = accentInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (stamp.isNotEmpty()) {
                Text(stamp, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            thread.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = if (largeText) 3 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (snippet.isNotBlank()) {
            Text(
                snippet,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = if (largeText) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
