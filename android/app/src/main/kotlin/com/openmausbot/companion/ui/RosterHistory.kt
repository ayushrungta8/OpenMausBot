package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.CompanionState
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

private const val COLLAPSED_HISTORY_SIZE = 3
private val HistoryOverlap = 25.dp

internal fun LazyListScope.rosterHistory(
    threads: List<HistoryThread>,
    expanded: Boolean,
    onExpand: () -> Unit,
    preview: (ChatTarget.Bot) -> String,
    onOpen: (ChatTarget.Bot) -> Unit,
) {
    if (threads.isEmpty()) return
    item(key = "history-heading") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 14.dp, top = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "History",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (threads.size > COLLAPSED_HISTORY_SIZE || expanded) {
                TextButton(onClick = onExpand) { Text(if (expanded) "Show less" else "View all") }
            }
        }
    }
    if (expanded) {
        items(threads, key = { "history-${it.target.botId}-${it.target.threadId}" }) { thread ->
            HistoryCard(thread, preview(thread.target), onOpen = { onOpen(thread.target) })
        }
    } else {
        item(key = "history-stack") {
            val visible = threads.take(COLLAPSED_HISTORY_SIZE)
            Column(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(-HistoryOverlap),
            ) {
                visible.forEachIndexed { index, thread ->
                    val depth = visible.lastIndex - index
                    HistoryCard(
                        thread = thread,
                        preview = if (depth == 0) preview(thread.target) else "",
                        stackDepth = depth,
                        onOpen = { onOpen(thread.target) },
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
    stackDepth: Int? = null,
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
    val depth = stackDepth ?: 0
    val tucked = depth > 0
    val sideInset = 20.dp + 4.dp * depth
    val base = when (depth) {
        0 -> colors.surfaceContainer
        1 -> colors.surfaceContainerLow
        else -> colors.surfaceContainerLowest
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(
                horizontal = sideInset,
                vertical = if (stackDepth == null) 4.dp else 0.dp,
            )
            .shadow(if (stackDepth == null) 0.dp else 5.dp, shape, clip = false)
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
            .padding(
                start = 17.dp,
                end = 17.dp,
                top = 13.dp,
                bottom = if (tucked) HistoryOverlap + 9.dp else 15.dp,
            ),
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
            maxLines = when {
                largeText -> 3
                tucked -> 1
                else -> 2
            },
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
