package com.openmausbot.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.launch
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.target
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.core.BotThreadGroup
import com.openmausbot.companion.core.isSnoozed
import com.openmausbot.companion.core.threadGroups
import com.openmausbot.companion.core.isArchived

/**
 * Separate contexts for an agent or channel — the port of
 * `ios/App/TaskManagerView.swift`.
 *
 * A compact dialog rather than a screen, because tasks are conversation
 * navigation, not host configuration.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskSheet(
    chat: Chat,
    onDismiss: () -> Unit,
    onSelectTask: (ChatTarget) -> Unit,
    onDeletedCurrent: () -> Unit = {},
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val state by session.state.collectAsState()

    // The live record, so busy and the task list stay current as frames land.
    val current = remember(state, chat) {
        when (chat) {
            is Chat.BotChat -> state.bots.firstOrNull { it.id == chat.id }?.let {
                Chat.BotChat(it.forTask(chat.threadId) ?: it)
            }
            is Chat.RoomChat -> state.rooms.firstOrNull { it.id == chat.id }?.let(Chat::RoomChat)
        }
    }
    if (current == null) {
        // Deleted while the sheet was open.
        LaunchedEffect(chat.id) { onDismiss() }
        return
    }

    var renaming by remember { mutableStateOf<BotTask?>(null) }
    var title by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<BotTask?>(null) }
    // The thread, not the snapshot the bell was tapped on: resolved live
    // below, so a task that started working over SSE still gates the dialog.
    var pendingSnooze by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun failed() {
        error = session.actionError ?: "Couldn't update this thread. Try again."
        session.actionError = null
    }

    // The person's own filing folds to the sheet's tail, out of the folders:
    // an archived thread that starts demanding attention is back above.
    val (groups, archived) = when (current) {
        is Chat.BotChat -> {
            val all = current.bot.threadGroups(
                includingClosed = true,
                queuedThreadIds = state.queuedThreadIds,
            )
            val folded = all.flatMap { it.tasks }.filter {
                it.pinned != true &&
                    it.isArchived &&
                    !TaskRules.demandsAttention(it, queued = it.threadId in state.queuedThreadIds) &&
                    !TaskRules.isCurrent(it, current)
            }
            val foldedIds = folded.map { it.threadId }.toSet()
            all.mapNotNull { group ->
                group.copy(tasks = group.tasks.filter { it.threadId !in foldedIds })
                    .takeIf { it.tasks.isNotEmpty() }
            } to folded
        }
        is Chat.RoomChat -> listOf(BotThreadGroup(null, TaskRules.tasks(current))) to emptyList()
    }

    val pinHandler: (BotTask) -> Unit = { task ->
        saving = true
        error = null
        scope.launch {
            val ok = pinTask(session, task, current, task.pinned != true)
            saving = false
            if (!ok) failed()
        }
    }

    val archiveHandler: (BotTask) -> Unit = { task ->
        saving = true
        error = null
        scope.launch {
            // A null clears the stamp — the server treats it as unarchive.
            val stamped = if (task.isArchived) null else System.currentTimeMillis().toDouble()
            val ok = archiveTask(session, task, current, stamped)
            saving = false
            if (!ok) failed()
        }
    }

    // A timed snooze can end while the sheet is open; the rows and the Stop
    // snoozing offer must notice without waiting for the next snapshot.
    val now = rememberSnoozeNow(groups.flatMap { it.tasks })
    val listState = rememberLazyListState()
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
    val snoozing = pendingSnooze?.let { snoozeTarget((current as? Chat.BotChat)?.bot, it) }
    if (pendingSnooze != null && snoozing == null) {
        LaunchedEffect(pendingSnooze) {
            pendingSnooze = null
            error = null
        }
    }

    // Keep the picker state while showing just one focusable dialog at a time.
    if (renaming == null && pendingDelete == null && snoozing == null) BasicAlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.padding(horizontal = 20.dp).widthIn(max = 440.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = surfaceColor,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${current.name}'s threads",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    ChromeButton(
                        icon = Icons.Filled.Add,
                        contentDescription = "New thread",
                        size = 38.dp,
                        enabled = state.canAct && !saving && TaskRules.canCreate(current),
                        onClick = {
                            saving = true
                            error = null
                            scope.launch {
                                val created = createTask(session, current, null)
                                saving = false
                                if (created == null) failed() else {
                                    onSelectTask(created.target)
                                    onDismiss()
                                }
                            }
                        },
                    )
                }

                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 8.dp))
                }

                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp).drawWithCache {
                        val edge = 20.dp.toPx().coerceAtMost(size.height)
                        val top = size.height - edge
                        val fade = Brush.verticalGradient(
                            colors = listOf(surfaceColor.copy(alpha = 0f), surfaceColor),
                            startY = top,
                            endY = size.height,
                        )
                        onDrawWithContent {
                            drawContent()
                            if (listState.canScrollForward && edge > 0f) {
                                drawRect(fade, topLeft = Offset(0f, top), size = Size(size.width, edge))
                            }
                        }
                    },
                    state = listState,
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    groups.forEach { group ->
                        group.project?.let { project ->
                            item(key = group.id) {
                                Text(
                                    "${project.emoji ?: "📁"} ${project.name}", color = secondaryTint,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                                )
                            }
                        }
                        items(group.tasks, key = { it.threadId }) { task ->
                            TaskRow(
                                task = task,
                                chat = current,
                                enabled = !saving,
                                now = now,
                                queued = task.threadId in state.queuedThreadIds,
                                onSwitch = {
                                    saving = true
                                    error = null
                                    scope.launch {
                                        val selected = switchTask(session, task, current)
                                        saving = false
                                        if (selected == null) failed() else {
                                            onSelectTask(selected.target)
                                            onDismiss()
                                        }
                                    }
                                },
                                onRename = {
                                    title = task.title
                                    error = null
                                    renaming = task
                                },
                                onSnooze = if (current is Chat.BotChat) {
                                    { error = null; pendingSnooze = task.threadId }
                                } else {
                                    null
                                },
                                onDelete = { error = null; pendingDelete = task },
                                onArchive = (current as? Chat.BotChat)?.let { archiveHandler },
                                onPin = pinHandler,
                                writable = state.canAct,
                            )
                        }
                    }
                    if (archived.isNotEmpty()) {
                        item(key = "archived") {
                            Text(
                                "Archived",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = secondaryTint,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                            )
                        }
                        items(archived, key = { it.threadId }) { task ->
                            TaskRow(
                                task = task,
                                chat = current,
                                enabled = !saving,
                                now = now,
                                queued = task.threadId in state.queuedThreadIds,
                                onSwitch = {
                                    saving = true
                                    error = null
                                    scope.launch {
                                        val selected = switchTask(session, task, current)
                                        saving = false
                                        if (selected == null) failed() else {
                                            onSelectTask(selected.target)
                                            onDismiss()
                                        }
                                    }
                                },
                                onRename = {
                                    title = task.title
                                    error = null
                                    renaming = task
                                },
                                onSnooze = null,
                                onDelete = { error = null; pendingDelete = task },
                                onArchive = (current as? Chat.BotChat)?.let { archiveHandler },
                                onPin = pinHandler,
                                writable = state.canAct,
                            )
                        }
                    }
                }

                if (listState.canScrollBackward || listState.canScrollForward) {
                    HorizontalDivider()
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !saving,
                        modifier = Modifier.widthIn(min = MIN_TOUCH_TARGET),
                        contentPadding = PaddingValues(0.dp),
                    ) { Text("Done", maxLines = 1) }
                }
            }
        }
    }

    renaming?.let { task ->
        TaskTitleDialog(
            heading = "Rename thread",
            label = "Title",
            title = title,
            onTitleChange = { title = it },
            confirmText = "Save",
            // An empty rename is allowed: the server labels it the untitled task,
            // and iOS submits the field as typed.
            confirmEnabled = !saving && TaskDialogRules.renameEnabled(current, title),
            editingEnabled = !saving,
            error = error,
            onConfirm = {
                val requested = TaskDialogRules.renameTitle(title)
                saving = true
                error = null
                scope.launch {
                    val renamed = renameTask(session, task, current, requested)
                    saving = false
                    if (renamed) renaming = null else failed()
                }
            },
            onCancel = { if (!saving) { renaming = null; error = null } },
        )
    }
    pendingDelete?.let { task ->
        val cancel = { if (!saving) { pendingDelete = null; error = null } }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("Delete thread?") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(TaskRules.title(task), style = MaterialTheme.typography.titleMedium)
                    Text("This conversation will be deleted. Generated files are kept.")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(enabled = !saving && TaskRules.canDelete(task, current), onClick = {
                    if (!TaskRules.canDelete(task, current)) return@Button
                    saving = true
                    error = null
                    scope.launch {
                        val updated = deleteTask(session, task, current)
                        saving = false
                        if (updated == null) failed() else {
                            pendingDelete = null
                            if (task.threadId == chat.threadId) {
                                onDismiss()
                                if (chat is Chat.BotChat) onDeletedCurrent() else onSelectTask(updated.target)
                            }
                        }
                    }
                }, colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )) { Text(if (saving) "Deleting…" else "Delete") }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = cancel) { Text("Cancel") } },
        )
    }

    snoozing?.let { task ->
        val threadId = task.threadId
        // Resolved from the live record, never the tapped snapshot: a task
        // that started working over SSE disables the actions, and one deleted
        // underneath closes the dialog.
        val working = TaskRules.isWorking(task)
        val cancel = { if (!saving) { pendingSnooze = null; error = null } }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("Snooze thread") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        TaskRules.title(task),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    if (working) {
                        Text("Stop this thread before snoozing it.", color = secondaryTint)
                    } else {
                        SnoozeRules.presets.forEach { preset ->
                            TextButton(
                                enabled = !saving,
                                onClick = {
                                    val bot = (current as? Chat.BotChat)?.bot ?: return@TextButton
                                    // Re-resolved at click time — the composition can be a frame
                                    // behind the update that started this thread working, and the
                                    // PATCH has no server-side working check to catch it.
                                    val live = snoozeTarget(bot, threadId) ?: return@TextButton
                                    if (TaskRules.isWorking(live)) return@TextButton
                                    saving = true
                                    error = null
                                    val until = preset.until(nowMillis())
                                    scope.launch {
                                        val snoozed = session.snoozeTask(live, bot, until)
                                        saving = false
                                        if (snoozed) pendingSnooze = null else failed()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET),
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
                            ) { Text(preset.label, modifier = Modifier.fillMaxWidth()) }
                        }
                        if (task.isSnoozed(now)) {
                            TextButton(
                                enabled = !saving,
                                onClick = {
                                    val bot = (current as? Chat.BotChat)?.bot ?: return@TextButton
                                    val live = snoozeTarget(bot, threadId) ?: return@TextButton
                                    if (TaskRules.isWorking(live)) return@TextButton
                                    saving = true
                                    error = null
                                    scope.launch {
                                        val woken = session.snoozeTask(live, bot, null)
                                        saving = false
                                        if (woken) pendingSnooze = null else failed()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET),
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
                            ) { Text(SnoozeRules.STOP_SNOOZING, modifier = Modifier.fillMaxWidth()) }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(enabled = !saving, onClick = cancel) {
                    Text("Cancel")
                }
            },
        )
    }
}

/**
 * The live task behind an open snooze dialog, resolved from the bot's current
 * task list rather than the snapshot the bell was tapped on. A deleted thread
 * resolves to nothing and closes the dialog; a routine run was never a row.
 */
internal fun snoozeTarget(bot: Bot?, threadId: String): BotTask? =
    bot?.tasks.orEmpty().firstOrNull { it.threadId == threadId && it.routineRunId == null }

@Composable
private fun TaskRow(
    task: BotTask,
    chat: Chat,
    enabled: Boolean,
    now: Long,
    queued: Boolean,
    onSwitch: () -> Unit,
    onRename: () -> Unit,
    onSnooze: (() -> Unit)?,
    onDelete: () -> Unit,
    onArchive: ((BotTask) -> Unit)? = null,
    onPin: (BotTask) -> Unit,
    /** False while the phone shows its saved copy: the thread can still be read, not changed. */
    writable: Boolean = true,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val title = TaskRules.title(task)
    val canDelete = enabled && writable && TaskRules.canDelete(task, chat)
    fun runAction(action: () -> Unit) {
        menuOpen = false
        action()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BotThreadRow(
            task,
            selected = TaskRules.isCurrent(task, chat),
            modifier = Modifier.weight(1f)
                .heightIn(min = MIN_TOUCH_TARGET)
                .clickable(enabled = enabled && (writable || chat is Chat.BotChat) && TaskRules.canSwitch(task, chat), onClick = onSwitch)
                .padding(vertical = 9.dp),
            now = now,
            queued = queued,
            titleMaxLines = if (LocalDensity.current.fontScale >= 1.5f) 3 else 2,
        )

        Box {
            ChromeButton(
                icon = Icons.Filled.MoreVert,
                contentDescription = "Actions for $title",
                size = 38.dp,
                tint = secondaryTint,
                enabled = enabled && writable,
                onClick = { menuOpen = true },
            )
            CompanionDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (task.pinned == true) "Unpin" else "Pin") },
                    enabled = enabled,
                    onClick = { runAction { onPin(task) } },
                )
                if (onArchive != null) {
                    DropdownMenuItem(
                        text = { Text(if (task.isArchived) "Unarchive" else "Archive") },
                        enabled = enabled && TaskRules.canArchive(task, chat),
                        onClick = { runAction { onArchive(task) } },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Rename") },
                    enabled = enabled && TaskRules.canRename(chat),
                    onClick = { runAction(onRename) },
                )
                if (onSnooze != null) {
                    DropdownMenuItem(
                        text = { Text("Snooze") },
                        enabled = enabled && !TaskRules.isWorking(task),
                        onClick = { runAction(onSnooze) },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = if (canDelete) MaterialTheme.colorScheme.error else secondaryTint) },
                    enabled = canDelete,
                    onClick = { runAction(onDelete) },
                )
            }
        }
    }
}

private suspend fun createTask(session: Session, chat: Chat, title: String?): Chat? =
    when (chat) {
        is Chat.BotChat -> session.createTask(chat.bot, title)?.let(Chat::BotChat)
        is Chat.RoomChat -> session.createTask(chat.room, title)?.let(Chat::RoomChat)
    }

private suspend fun switchTask(session: Session, task: BotTask, chat: Chat): Chat? =
    when (chat) {
        is Chat.BotChat -> session.state.value.bots.firstOrNull { it.id == chat.id }
            ?.forTask(task.threadId)?.let(Chat::BotChat)
        is Chat.RoomChat -> session.switchTask(task, chat.room)?.let(Chat::RoomChat)
    }

private suspend fun renameTask(
    session: Session,
    task: BotTask,
    chat: Chat,
    title: String,
): Boolean =
    when (chat) {
        is Chat.BotChat -> session.renameTask(task, chat.bot, title)
        is Chat.RoomChat -> session.renameTask(task, chat.room, title)
    }

private suspend fun deleteTask(session: Session, task: BotTask, chat: Chat): Chat? =
    when (chat) {
        is Chat.BotChat -> session.deleteTask(task, chat.bot)?.let(Chat::BotChat)
        is Chat.RoomChat -> session.deleteTask(task, chat.room)?.let(Chat::RoomChat)
    }

private suspend fun pinTask(session: Session, task: BotTask, chat: Chat, pinned: Boolean): Boolean =
    session.pinTask(task, chat, pinned)

private suspend fun archiveTask(session: Session, task: BotTask, chat: Chat, archivedAt: Double?): Boolean =
    when (chat) {
        is Chat.BotChat -> session.archiveTask(task, chat.bot, archivedAt)
        is Chat.RoomChat -> false
    }

@Composable
private fun TaskTitleDialog(
    heading: String,
    label: String,
    title: String,
    onTitleChange: (String) -> Unit,
    confirmText: String,
    confirmEnabled: Boolean,
    editingEnabled: Boolean,
    error: String? = null,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(heading) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = onTitleChange,
                    label = { Text(label) },
                    enabled = editingEnabled,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onCancel, enabled = editingEnabled) { Text("Cancel") } },
    )
}
