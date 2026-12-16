package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotTask
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.Session
import kotlinx.coroutines.launch
import com.openmausbot.companion.core.ChatTarget
import com.openmausbot.companion.core.target
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.core.BotThreadGroup
import com.openmausbot.companion.core.ConversationRouting
import com.openmausbot.companion.core.displayTitle
import com.openmausbot.companion.core.isClosed
import com.openmausbot.companion.core.isSnoozed
import com.openmausbot.companion.core.listStamp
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
    var query by rememberSaveable { mutableStateOf("") }
    val search = query.trim()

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

    val mainThreadId = (current as? Chat.BotChat)?.let { ConversationRouting.resolveMainThreadId(it.bot) }
    val threadCount = groups.sumOf { it.tasks.size } + archived.size
    val sheetHeight = (180 + threadCount * 49).coerceIn(300, 556).dp
    val matches: (BotTask) -> Boolean = { task ->
        search.isEmpty() ||
            task.displayTitle.contains(search, ignoreCase = true) ||
            (task.threadId == mainThreadId && "Main chat".contains(search, ignoreCase = true))
    }
    val mainTask = mainThreadId
        ?.let { id -> (groups.flatMap { it.tasks } + archived).firstOrNull { it.threadId == id } }
        ?.takeIf(matches)
    val mainIsArchived = mainTask != null && archived.any { it.threadId == mainTask.threadId }
    val visibleGroups = groups.mapNotNull { group ->
        group.copy(tasks = group.tasks.filter { it.threadId != mainTask?.threadId && matches(it) })
            .takeIf { it.tasks.isNotEmpty() }
    }
    val visibleArchived = archived.filter { it.threadId != mainTask?.threadId && matches(it) }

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
    val snoozing = pendingSnooze?.let { snoozeTarget((current as? Chat.BotChat)?.bot, it) }
    if (pendingSnooze != null && snoozing == null) {
        LaunchedEffect(pendingSnooze) {
            pendingSnooze = null
            error = null
        }
    }

    val palette = studioPalette()
    val chatDrafts = LocalCompanion.current.chatDrafts
    val surfaceColor = palette.canvas
    val createThread: () -> Unit = {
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
    }
    val switchTo: (BotTask) -> Unit = { task ->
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
    }
    val renameTask: (BotTask) -> Unit = { task ->
        title = task.title
        error = null
        renaming = task
    }
    val snoozeTask: (BotTask) -> Unit = { task ->
        error = null
        pendingSnooze = task.threadId
    }
    val deleteTask: (BotTask) -> Unit = { task ->
        error = null
        pendingDelete = task
    }

    // Keep the picker state while showing just one focusable dialog at a time.
    if (renaming == null && pendingDelete == null && snoozing == null) {
        ModalBottomSheet(
            onDismissRequest = { if (!saving) onDismiss() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            sheetGesturesEnabled = !saving,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = surfaceColor,
            contentColor = palette.ink,
            dragHandle = null,
        ) {
            StudioTextScale {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(sheetHeight)
                        .border(1.dp, palette.line, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .padding(horizontal = StudioGutter)
                        .padding(top = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Threads",
                            color = palette.ink,
                            fontSize = 20.sp,
                            lineHeight = 25.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                            modifier = Modifier.weight(1f),
                        )
                        val canCreate = !saving && TaskRules.canCreate(current)
                        Row(
                            modifier = Modifier
                                .heightIn(min = MIN_TOUCH_TARGET)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    enabled = canCreate,
                                    role = Role.Button,
                                    onClick = createThread,
                                )
                                .semantics { contentDescription = "New thread" }
                                .padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                tint = if (canCreate) palette.violet else palette.sub,
                                modifier = Modifier.size(19.dp),
                            )
                            Text(
                                text = "New",
                                color = if (canCreate) palette.violet else palette.sub,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        TouchTarget(onClick = onDismiss, enabled = !saving, contentDescription = "Close") {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = null,
                                tint = palette.sub,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.wash)
                            .padding(start = 14.dp, end = if (query.isNotEmpty()) 4.dp else 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null,
                            tint = palette.sub,
                            modifier = Modifier.size(19.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (query.isEmpty()) {
                                Text(
                                    text = "Search $threadCount ${if (threadCount == 1) "thread" else "threads"}",
                                    color = palette.sub,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                enabled = !saving,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = palette.ink,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                ),
                                cursorBrush = SolidColor(palette.violet),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics {
                                        if (query.isEmpty()) text = AnnotatedString("Search threads")
                                    },
                            )
                        }
                        if (query.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(MIN_TOUCH_TARGET)
                                    .clip(CircleShape)
                                    .clickable(enabled = !saving) { query = "" }
                                    .semantics { contentDescription = "Clear search" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = palette.sub,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }

                    error?.let {
                        Text(
                            it,
                            color = palette.danger,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = 10.dp)
                            .drawWithCache {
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
                        contentPadding = PaddingValues(bottom = 15.dp),
                    ) {
                        if (mainTask == null && visibleGroups.isEmpty() && visibleArchived.isEmpty() && search.isNotEmpty()) {
                            item(key = "no-threads") {
                                Text(
                                    "No threads found",
                                    color = palette.sub,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        mainTask?.let { task ->
                            item(key = "thread:${task.threadId}") {
                                TaskRow(
                                    task = task,
                                    chat = current,
                                    enabled = !saving,
                                    now = now,
                                    main = true,
                                    search = search,
                                    queued = task.threadId in state.queuedThreadIds,
                                    hasDraft = chatDrafts.get(task.threadId)?.text?.isNotBlank() == true,
                                    onSwitch = { switchTo(task) },
                                    onRename = { renameTask(task) },
                                    onSnooze = if (!mainIsArchived) {
                                        { snoozeTask(task) }
                                    } else {
                                        null
                                    },
                                    onDelete = { deleteTask(task) },
                                    onArchive = (current as? Chat.BotChat)?.let { archiveHandler },
                                    onPin = pinHandler,
                                )
                            }
                        }
                        visibleGroups.forEach { group ->
                            group.project?.let { project ->
                                item(key = "group:${group.id}") {
                                    TaskSectionLabel("${project.emoji ?: "📁"} ${project.name}")
                                }
                            } ?: run {
                                if (mainTask != null && group.tasks.isNotEmpty()) {
                                    item(key = "recent:${group.id}") { TaskSectionLabel("Recent") }
                                }
                            }
                            items(group.tasks, key = { "thread:${it.threadId}" }) { task ->
                                TaskRow(
                                    task = task,
                                    chat = current,
                                    enabled = !saving,
                                    now = now,
                                    main = task.threadId == mainThreadId,
                                    search = search,
                                    queued = task.threadId in state.queuedThreadIds,
                                    hasDraft = chatDrafts.get(task.threadId)?.text?.isNotBlank() == true,
                                    onSwitch = { switchTo(task) },
                                    onRename = { renameTask(task) },
                                    onSnooze = if (current is Chat.BotChat) {
                                        { snoozeTask(task) }
                                    } else {
                                        null
                                    },
                                    onDelete = { deleteTask(task) },
                                    onArchive = (current as? Chat.BotChat)?.let { archiveHandler },
                                    onPin = pinHandler,
                                )
                            }
                        }
                        if (visibleArchived.isNotEmpty()) {
                            item(key = "archived") { TaskSectionLabel("Archived") }
                            items(visibleArchived, key = { "thread:${it.threadId}" }) { task ->
                                TaskRow(
                                    task = task,
                                    chat = current,
                                    enabled = !saving,
                                    now = now,
                                    main = task.threadId == mainThreadId,
                                    search = search,
                                    queued = task.threadId in state.queuedThreadIds,
                                    hasDraft = chatDrafts.get(task.threadId)?.text?.isNotBlank() == true,
                                    onSwitch = { switchTo(task) },
                                    onRename = { renameTask(task) },
                                    onSnooze = null,
                                    onDelete = { deleteTask(task) },
                                    onArchive = (current as? Chat.BotChat)?.let { archiveHandler },
                                    onPin = pinHandler,
                                )
                            }
                        }
                    }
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
private fun TaskSectionLabel(text: String) {
    val palette = studioPalette()
    Text(
        text = text,
        color = palette.sub,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 2.dp),
    )
}

@Composable
private fun TaskRow(
    task: BotTask,
    chat: Chat,
    enabled: Boolean,
    now: Long,
    queued: Boolean,
    main: Boolean = false,
    search: String = "",
    hasDraft: Boolean = false,
    onSwitch: () -> Unit,
    onRename: () -> Unit,
    onSnooze: (() -> Unit)?,
    onDelete: () -> Unit,
    onArchive: ((BotTask) -> Unit)? = null,
    onPin: (BotTask) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val palette = studioPalette()
    val actualTitle = TaskRules.title(task)
    val title = when {
        !main -> actualTitle
        search.isNotEmpty() && actualTitle.contains(search, ignoreCase = true) -> actualTitle
        else -> "Main chat"
    }
    val selected = TaskRules.isCurrent(task, chat)
    val canDelete = enabled && TaskRules.canDelete(task, chat)
    val runtime = task.runtimeLabel(queued)
    val snoozed = task.isSnoozed(now)
    val dimmed = (task.isClosed || task.isArchived || snoozed) && runtime == null && task.unread != true
    val foldedState = when {
        task.isClosed -> "Closed"
        task.isArchived -> "Archived"
        snoozed -> "Snoozed"
        else -> null
    }
    val stamp = RelativeStamp.list(task.listStamp, now)
    fun runAction(action: () -> Unit) {
        menuOpen = false
        action()
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 49.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (selected) palette.lilac else Color.Transparent)
                .semantics {
                    this.selected = selected
                    if (dimmed) foldedState?.let { stateDescription = it }
                }
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onLongClickLabel = "Thread actions",
                    onClick = { if (TaskRules.canSwitch(task, chat)) onSwitch() },
                    onLongClick = { if (enabled) menuOpen = true },
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                text = title,
                color = when {
                    selected -> palette.violet
                    dimmed -> palette.sub
                    else -> palette.ink
                },
                fontSize = 16.sp,
                lineHeight = 21.sp,
                letterSpacing = (-0.3).sp,
                fontWeight = if (task.unread == true || selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                runtime?.let {
                    Text(
                        text = it,
                        color = when (it) {
                            "Waiting on you", "Waiting on teammate" -> palette.amber
                            "Working" -> palette.aqua
                            else -> palette.sub
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (task.unread == true) {
                    Text(
                        text = "Unread",
                        color = palette.violet,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (hasDraft) {
                    Text(
                        text = "Draft",
                        color = palette.amber,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                if (task.pinned == true && !main) {
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_pin),
                        contentDescription = "Pinned",
                        tint = palette.sub,
                        modifier = Modifier.size(15.dp),
                    )
                }
                when {
                    selected -> Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = palette.violet,
                        modifier = Modifier.size(17.dp),
                    )
                    main -> Icon(
                        painter = painterResource(R.drawable.ic_studio_pin),
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(15.dp),
                    )
                    stamp.isNotEmpty() -> Text(
                        text = stamp,
                        color = palette.sub,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                    )
                }
            }
        }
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
                text = { Text("Delete", color = if (canDelete) palette.danger else palette.sub) },
                enabled = canDelete,
                onClick = { runAction(onDelete) },
            )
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
