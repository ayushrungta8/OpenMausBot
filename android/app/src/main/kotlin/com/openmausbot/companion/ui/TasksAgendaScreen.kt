package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaEventInput
import com.openmausbot.companion.core.AgendaResponse
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaTask
import com.openmausbot.companion.core.AgendaTaskInput
import com.openmausbot.companion.core.CompanionJson
import com.openmausbot.companion.core.Session
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

private data class EventEditorTarget(
    val eventId: String?,
    val date: String,
    val seed: AgendaEvent?,
) {
    val stateKey: String get() = "agenda-event:${eventId ?: "new"}:$date"

    companion object {
        fun new(date: String): EventEditorTarget = EventEditorTarget(eventId = null, date = date, seed = null)

        fun edit(date: String, event: AgendaEvent): EventEditorTarget =
            EventEditorTarget(eventId = event.id, date = date, seed = event)

        val Saver = listSaver<EventEditorTarget?, Any>(
            save = { target ->
                if (target == null) emptyList()
                else listOf(
                    target.eventId ?: "",
                    target.date,
                    target.seed?.let { CompanionJson.encodeToString(AgendaEvent.serializer(), it) } ?: "",
                )
            },
            restore = { saved ->
                if (saved.size < 3) return@listSaver null
                val eventId = (saved[0] as String).ifEmpty { null }
                val date = saved[1] as String
                val seed = (saved[2] as String).takeIf { it.isNotEmpty() }?.let {
                    runCatching { CompanionJson.decodeFromString<AgendaEvent>(it) }.getOrNull()
                }
                if (eventId == null && date.isEmpty()) null
                else EventEditorTarget(eventId = eventId, date = date, seed = seed)
            },
        )
    }
}

private data class TaskEditorTarget(
    val taskId: String?,
    val date: String,
    val listId: String,
    val seed: AgendaTask?,
) {
    val stateKey: String get() = "agenda-task:${taskId ?: "new"}:$date"

    companion object {
        fun new(date: String, listId: String): TaskEditorTarget =
            TaskEditorTarget(taskId = null, date = date, listId = listId, seed = null)

        fun edit(date: String, task: AgendaTask): TaskEditorTarget =
            TaskEditorTarget(taskId = task.id, date = date, listId = task.listId, seed = task)

        val Saver = listSaver<TaskEditorTarget?, Any>(
            save = { target ->
                if (target == null) emptyList()
                else listOf(
                    target.taskId ?: "",
                    target.date,
                    target.listId,
                    target.seed?.let { CompanionJson.encodeToString(AgendaTask.serializer(), it) } ?: "",
                )
            },
            restore = { saved ->
                if (saved.size < 4) return@listSaver null
                val taskId = (saved[0] as String).ifEmpty { null }
                val date = saved[1] as String
                val listId = saved[2] as String
                val seed = (saved[3] as String).takeIf { it.isNotEmpty() }?.let {
                    runCatching { CompanionJson.decodeFromString<AgendaTask>(it) }.getOrNull()
                }
                if (taskId == null && date.isEmpty()) null
                else TaskEditorTarget(taskId = taskId, date = date, listId = listId, seed = seed)
            },
        )
    }
}

/** Workspace → Tasks: the day's Google Calendar events and Google Tasks agenda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TasksAgendaScreen(
    onBack: (() -> Unit)?,
    onOpenConnectedApps: (String) -> Unit = {},
    onHome: (() -> Unit)? = null,
) {
    val session = LocalCompanion.current.session
    val connection by session.connection.collectAsState()
    val connectionStatus by session.status.collectAsState()
    val scope = rememberCoroutineScope()
    val connectionId = connection?.id
    val canShowAgenda = connectionId != null &&
        connectionStatus != Session.Status.Unauthorized && connectionStatus != Session.Status.Unpaired
    var confirmed by remember(session, connectionId) { mutableStateOf(false) }
    val canWriteAgenda = connectionId != null && connectionStatus == Session.Status.Live && confirmed
    val loadMutex = remember(session, connectionId) { Mutex() }

    var selection by remember(session, connection?.id) {
        mutableStateOf(AgendaSelectionStore.get(session))
    }
    fun updateSelection(next: AgendaSelection) {
        selection = next
        AgendaSelectionStore.set(session, next)
    }

    var selectedDate by rememberSaveable(connectionId) { mutableStateOf<String?>(null) }
    var timeZone by rememberSaveable(connectionId) { mutableStateOf("UTC") }
    var snapshot by remember(session, connectionId) { mutableStateOf<AgendaResponse?>(null) }
    var loading by remember(session, connectionId) { mutableStateOf(true) }
    var refreshing by remember(session, connectionId) { mutableStateOf(false) }
    var loadFailed by remember(session, connectionId) { mutableStateOf(false) }
    var loadNotice by remember(session, connectionId) { mutableStateOf<String?>(null) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var choicesOpen by rememberSaveable { mutableStateOf(false) }
    var taskScopeName by rememberSaveable { mutableStateOf(AgendaTaskScope.BY_DATE.name) }
    var eventEditor by rememberSaveable(stateSaver = EventEditorTarget.Saver) {
        mutableStateOf<EventEditorTarget?>(null)
    }
    var taskEditor by rememberSaveable(stateSaver = TaskEditorTarget.Saver) {
        mutableStateOf<TaskEditorTarget?>(null)
    }
    var detailTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailEventId by rememberSaveable { mutableStateOf<String?>(null) }
    var taskPending by remember { mutableStateOf<Set<Pair<String, String>>>(emptySet()) }
    var taskErrors by remember { mutableStateOf<Map<Pair<String, String>, Triple<String, String, Boolean>>>(emptyMap()) }

    val taskScope = AgendaTaskScope.entries.firstOrNull { it.name == taskScopeName } ?: AgendaTaskScope.BY_DATE
    val today = AgendaRules.today(timeZone)
    val activeDate = selectedDate?.let(AgendaRules::parseDate)
        ?: AgendaRules.parseDate(today)
        ?: LocalDate.now()
    val activeAgenda = snapshot?.takeIf {
        canShowAgenda && activeDate.toString() in it.from..it.to
    }
    var createOpen by remember(activeDate) { mutableStateOf(false) }
    val calendarStatus = activeAgenda?.sources?.googlecalendar ?: AgendaSourceStatus()
    val tasksStatus = activeAgenda?.sources?.googletasks ?: AgendaSourceStatus()
    val calendarReadable = activeAgenda != null && AgendaRules.sourceReadable(calendarStatus)
    val tasksReadable = activeAgenda != null && AgendaRules.sourceReadable(tasksStatus)
    val calendarCanWrite = canWriteAgenda && activeAgenda != null && activeAgenda.calendars.any { it.writable } && calendarStatus.run {
        canRead && canWrite && state == AgendaSourceState.READY
    }
    val tasksCanWrite = canWriteAgenda && activeAgenda != null && tasksStatus.run {
        canRead && canWrite && state == AgendaSourceState.READY
    }
    fun newTask() {
        createOpen = false
        val lists = activeAgenda?.taskLists.orEmpty()
        val visibleLists = lists.filter { selection.isTaskListSelected(it.id) }
        val defaultList = visibleLists.firstOrNull { it.id == "@default" }?.id
            ?: visibleLists.firstOrNull()?.id
            ?: lists.firstOrNull { it.id == "@default" }?.id
            ?: lists.firstOrNull()?.id
            ?: "@default"
        taskEditor = TaskEditorTarget.new(activeDate.toString(), defaultList)
    }
    fun newEvent() {
        createOpen = false
        eventEditor = EventEditorTarget.new(activeDate.toString())
    }
    val activeWeekStart = AgendaRules.weekStart(activeDate).toString()
    val requestedWeek = if (selectedDate == null) null else activeWeekStart
    val offlineNote = when (connectionStatus) {
        is Session.Status.Offline -> (connectionStatus as Session.Status.Offline).message
        Session.Status.Connecting -> "Connecting…"
        else -> null
    }

    fun showAgenda(response: AgendaResponse) {
        timeZone = response.timeZone
        snapshot = response
    }

    suspend fun fetchAgenda(weekStart: String?, showRefresh: Boolean = false, automatic: Boolean = false) {
        loadMutex.withLock {
            if (session.connection.value?.id != connectionId || !canShowAgenda) return@withLock
            val weekEnd = weekStart?.let { AgendaRules.addDays(it, 6) ?: it }
            if (showRefresh) refreshing = true else loading = true
            try {
                if (automatic) {
                    val current = snapshot
                    val covered = current != null && weekStart != null &&
                        current.from <= weekStart && current.to >= (weekEnd ?: weekStart)
                    if (!covered) {
                        session.cachedAgenda(weekStart, weekEnd)?.let {
                            confirmed = false
                            showAgenda(it)
                        }
                    }
                }
                if (automatic && session.status.value != Session.Status.Live &&
                    (session.status.value !is Session.Status.Offline || snapshot != null)) return@withLock
                loadNotice = null
                val loaded = session.loadAgenda(null, weekStart, weekEnd, reuseFresh = automatic) { code ->
                    loadNotice = when (code) {
                        404 -> "Update MausBot on your computer to see your personal calendar and tasks."
                        403 -> "This phone doesn’t have access to your personal calendar and tasks. Check your pairing on the computer."
                        else -> null
                    }
                    if (code == 401 || code == 403 || code == 404) {
                        snapshot = null
                        eventEditor = null
                        taskEditor = null
                    }
                }
                loadFailed = loaded == null
                if (loaded != null) {
                    confirmed = session.status.value == Session.Status.Live
                    showAgenda(loaded)
                }
            } finally {
                loading = false
                refreshing = false
            }
        }
    }

    LaunchedEffect(session, connectionId, requestedWeek, connectionStatus) {
        if (connectionStatus != Session.Status.Live) confirmed = false
        if (!canShowAgenda) {
            snapshot = null
            eventEditor = null
            taskEditor = null
            loading = false
            return@LaunchedEffect
        }
        fetchAgenda(requestedWeek, automatic = true)
    }

    val retry: () -> Unit = {
        scope.launch {
            fetchAgenda(requestedWeek, showRefresh = activeAgenda != null)
        }
    }

    fun rememberChanges() {
        val current = snapshot ?: return
        session.rememberAgenda(connectionId, requestedWeek, requestedWeek?.let { AgendaRules.addDays(it, 6) }, current)
    }

    fun applyEvent(saved: AgendaEvent) {
        snapshot = snapshot?.let { response ->
            val exists = response.events.any { it.id == saved.id }
            val events = if (exists) {
                response.events.map { if (it.id == saved.id) saved else it }
            } else {
                response.events + saved
            }
            response.copy(events = events.sortedBy { it.startMs })
        }
        rememberChanges()
    }

    fun applyTask(saved: AgendaTask) {
        snapshot = snapshot?.let { response ->
            val exists = response.tasks.any { it.id == saved.id }
            val tasks = if (exists) {
                response.tasks.map { if (it.id == saved.id) saved else it }
            } else {
                response.tasks + saved
            }
            val lists = if (response.taskLists.any { it.id == saved.listId }) {
                response.taskLists
            } else {
                response.taskLists + com.openmausbot.companion.core.AgendaTaskList(saved.listId, "Tasks")
            }
            response.copy(tasks = tasks, taskLists = lists)
        }
        rememberChanges()
    }

    fun toggleTask(task: AgendaTask, completed: Boolean = !task.isCompleted) {
        val key = task.listId to task.id
        if (key in taskPending || session.connection.value?.id != connectionId ||
            session.status.value != Session.Status.Live) return
        taskPending = taskPending + key
        taskErrors = taskErrors - key
        scope.launch {
            try {
                var failure: Throwable? = null
                val updated = session.updateAgendaTask(
                    botId = null,
                    taskId = task.id,
                    status = if (completed) "completed" else "needsAction",
                    listId = task.listId,
                    onFailure = { failure = it },
                )
                if (updated != null) {
                    applyTask(updated)
                } else {
                    val message = failure?.let {
                        writeFailureText(it, "Couldn’t update the task. Try again.")
                    } ?: "Couldn’t update the task. Try again."
                    taskErrors = taskErrors + (key to Triple(task.id, message, completed))
                }
            } finally {
                taskPending = taskPending - key
            }
        }
    }

    val palette = studioPalette()
    Column(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (onBack == null) PlannerGutter else 4.dp,
                    end = 6.dp,
                    top = 10.dp,
                    bottom = 4.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onBack?.let {
                TouchTarget(onClick = it, contentDescription = "Back") {
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_arrow_left),
                        contentDescription = null,
                        tint = palette.ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Text(
                text = "Tasks",
                fontSize = 28.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                color = palette.ink,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else 2.dp),
            )
            if (selectedDate != null && selectedDate != today) {
                Text(
                    text = "Today",
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.violet,
                    modifier = Modifier
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button) { selectedDate = null }
                        .padding(horizontal = 9.dp, vertical = 14.dp),
                )
            }
            PlannerIconAction(
                icon = Icons.Filled.Refresh,
                contentDescription = "Refresh tasks",
                enabled = !loading && !refreshing,
                onClick = retry,
            )
            PlannerIconAction(
                painter = R.drawable.ic_planner_filter,
                contentDescription = AgendaRules.SHEET_TITLE,
                enabled = activeAgenda != null,
                onClick = { choicesOpen = true },
            )
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch { fetchAgenda(requestedWeek, showRefresh = true) }
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
            ) {
                item(key = "planner-top") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = PlannerGutter, end = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = MIN_TOUCH_TARGET)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable(
                                        role = Role.Button,
                                        onClickLabel = "Choose date",
                                    ) { pickingDate = true }
                                    .padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = plannerDateHeading(activeDate, today),
                                    fontSize = 17.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = palette.sub,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            PlannerIconAction(
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous week",
                                onClick = {
                                    AgendaRules.addDays(activeDate.toString(), -7)?.let { selectedDate = it }
                                },
                                glyph = 19.dp,
                            )
                            PlannerIconAction(
                                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next week",
                                onClick = {
                                    AgendaRules.addDays(activeDate.toString(), 7)?.let { selectedDate = it }
                                },
                                glyph = 19.dp,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .selectableGroup(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AgendaRules.weekDates(activeDate).forEach { date ->
                                val isSelected = date == activeDate
                                val isToday = date.toString() == today
                                val shape = RoundedCornerShape(20.dp)
                                val tileModifier = when {
                                    isSelected -> Modifier.background(palette.ink)
                                    isToday -> Modifier.border(1.dp, palette.sub.copy(alpha = 0.45f), shape)
                                    else -> Modifier
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 62.dp)
                                        .clip(shape)
                                        .then(tileModifier)
                                        .selectable(
                                            selected = isSelected,
                                            role = Role.Tab,
                                            onClick = { selectedDate = date.toString().takeUnless { it == today } },
                                        )
                                        .semantics {
                                            contentDescription = AgendaRules.accessibleDate(date) +
                                                if (isToday) ", today" else ""
                                        }
                                        .padding(horizontal = 2.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = plannerWeekDayLabel(date),
                                            fontSize = 12.sp,
                                            lineHeight = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (isSelected) {
                                                palette.canvas.copy(alpha = 0.78f)
                                            } else {
                                                palette.sub
                                            },
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = AgendaRules.dayNumber(date),
                                            fontSize = 16.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isSelected) palette.canvas else palette.ink,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (activeAgenda == null) {
                    item(key = "initial-state") {
                        if (loading) {
                            Row(
                                modifier = Modifier.padding(horizontal = PlannerGutter, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.violet,
                                )
                                Text(
                                    text = "Loading tasks…",
                                    fontSize = 14.sp,
                                    color = palette.sub,
                                )
                            }
                        } else {
                            AgendaLoadNotice(stale = false, offline = loadNotice ?: offlineNote, onRetry = retry)
                        }
                    }
                    return@LazyColumn
                }

                if (offlineNote != null || (loadFailed && !loading)) {
                    item(key = "refresh-error") {
                        AgendaLoadNotice(stale = true, offline = offlineNote ?: loadNotice, onRetry = retry)
                    }
                }

                val visibleCalendars = activeAgenda.calendars.filter { selection.isCalendarSelected(it.id) }
                val visibleTaskLists = activeAgenda.taskLists.filter { selection.isTaskListSelected(it.id) }
                val hiddenCalendarIds = activeAgenda.calendars
                    .filter { !selection.isCalendarSelected(it.id) }
                    .map { it.id }
                    .toSet()
                val hiddenTaskListIds = activeAgenda.taskLists
                    .filter { !selection.isTaskListSelected(it.id) }
                    .map { it.id }
                    .toSet()

                if (calendarReadable) item(key = "calendar-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = PlannerGutter, end = PlannerGutter, top = 18.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Google Calendar",
                            fontSize = 17.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                        if (AgendaRules.sourceReadOnly(calendarStatus)) {
                            Text(
                                text = AgendaRules.READ_ONLY_LABEL,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = palette.sub,
                            )
                        }
                        Text(
                            text = AgendaRules.shortTimeZone(activeAgenda.timeZone),
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            color = palette.sub,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (!calendarReadable) {
                    item(key = "calendar-state") {
                        AgendaServicePrompt(
                            appName = "Google Calendar",
                            status = calendarStatus,
                            description = "See your events here.",
                            onRetry = retry,
                            onConnect = { onOpenConnectedApps("Google Calendar") },
                        )
                    }
                } else {
                    val dayEvents = if (activeAgenda.calendars.isNotEmpty() && visibleCalendars.isEmpty()) {
                        emptyList()
                    } else {
                        AgendaRules.eventsForDay(
                            activeAgenda.events,
                            activeDate.toString(),
                            activeAgenda.timeZone,
                            hiddenCalendarIds,
                        )
                    }
                    if (dayEvents.isEmpty()) {
                        item(key = "calendar-empty") {
                            val (title, description) = when {
                                activeAgenda.calendars.isNotEmpty() && visibleCalendars.isEmpty() ->
                                    AgendaRules.NO_CALENDARS_SELECTED_TITLE to
                                        AgendaRules.NO_CALENDARS_SELECTED_DESCRIPTION
                                activeAgenda.calendars.isEmpty() ->
                                    AgendaRules.NO_CALENDARS_TITLE to AgendaRules.NO_CALENDARS_DESCRIPTION
                                else ->
                                    AgendaRules.NO_EVENTS_TITLE to AgendaRules.NO_EVENTS_DESCRIPTION
                            }
                            AgendaNote(title = title, description = description)
                        }
                    }
                    val calendarIds = activeAgenda.calendars.map { it.id }
                    items(dayEvents, key = { "event-${it.id}" }) { event ->
                        val calendar = activeAgenda.calendars.firstOrNull { it.id == event.calendarId }
                        val editable = calendarCanWrite && calendar?.writable == true
                        AgendaEventRow(
                            event = event,
                            calendar = calendar,
                            serverTimeZone = activeAgenda.timeZone,
                            tone = agendaToneFor(event.calendarId, calendarIds),
                            canEdit = editable,
                            onClick = {
                                if (editable) {
                                    eventEditor = EventEditorTarget.edit(activeDate.toString(), event)
                                } else {
                                    detailEventId = event.id
                                }
                            },
                        )
                    }
                    if (calendarCanWrite && onHome == null) {
                        item(key = "add-event") {
                            Box(modifier = Modifier.padding(horizontal = 11.dp)) {
                                PlannerLinkAction(
                                    text = "Add event",
                                    onClick = ::newEvent,
                                )
                            }
                        }
                    }
                }

                item(key = "agenda-section-gap") { Spacer(Modifier.height(20.dp)) }
                val dayTasks = if (tasksReadable && visibleTaskLists.isNotEmpty()) {
                    AgendaRules.tasksForScope(
                        AgendaRules.visibleTasks(activeAgenda.tasks, hiddenTaskListIds),
                        activeDate.toString(),
                        listId = null,
                        scope = taskScope,
                    )
                } else {
                    emptyList()
                }
                val pendingCount = AgendaRules.pendingCount(dayTasks)
                if (tasksReadable) item(key = "tasks-header") {
                    AgendaTasksHeader(
                        pendingCount = pendingCount,
                        showCount = tasksReadable && dayTasks.isNotEmpty(),
                        readOnly = tasksReadable && AgendaRules.sourceReadOnly(tasksStatus),
                    )
                }
                if (!tasksReadable) {
                    item(key = "tasks-state") {
                        AgendaServicePrompt(
                            appName = "Google Tasks",
                            status = tasksStatus,
                            description = "See your tasks here.",
                            onRetry = retry,
                            onConnect = { onOpenConnectedApps("Google Tasks") },
                        )
                    }
                } else {
                    item(key = "tasks-scope") {
                        AgendaTaskScopeSelector(
                            selected = taskScope,
                            onSelect = { taskScopeName = it.name },
                        )
                    }
                    if (dayTasks.isEmpty()) {
                        item(key = "tasks-empty") {
                            val (title, description) = when {
                                activeAgenda.taskLists.isNotEmpty() && visibleTaskLists.isEmpty() ->
                                    AgendaRules.NO_TASK_LISTS_SELECTED_TITLE to
                                        AgendaRules.NO_TASK_LISTS_SELECTED_DESCRIPTION
                                activeAgenda.taskLists.isEmpty() ->
                                    AgendaRules.NO_TASK_LISTS_TITLE to AgendaRules.NO_TASK_LISTS_DESCRIPTION
                                else -> {
                                    val singleListLabel = if (visibleTaskLists.size == 1) {
                                        AgendaRules.taskListDisplayName(visibleTaskLists.single())
                                    } else {
                                        ""
                                    }
                                    AgendaRules.NO_TASKS_TITLE to
                                        AgendaRules.emptyTasksDescription(taskScope, singleListLabel)
                                }
                            }
                            AgendaNote(title = title, description = description)
                        }
                    }
                    val listIds = activeAgenda.taskLists.map { it.id }
                    items(dayTasks, key = { "task-${it.id}" }) { task ->
                        val key = task.listId to task.id
                        AgendaTaskRow(
                            task = task,
                            taskScope = taskScope,
                            tone = agendaToneFor(task.listId, listIds, StudioTone.MINT),
                            listName = activeAgenda.taskLists
                                .firstOrNull { it.id == task.listId }
                                ?.let(AgendaRules::taskListDisplayName),
                            pending = key in taskPending,
                            error = taskErrors[key]?.second,
                            canWrite = tasksCanWrite,
                            onToggle = { toggleTask(task) },
                            onRetry = {
                                val retryState = taskErrors[key]
                                if (retryState != null) toggleTask(task, completed = retryState.third)
                            },
                            onOpen = { detailTaskId = task.id },
                        )
                    }
                    if (tasksCanWrite && onHome == null) {
                        item(key = "add-task") {
                            Box(modifier = Modifier.padding(horizontal = 11.dp)) {
                                PlannerLinkAction(
                                    text = "Add task",
                                    onClick = ::newTask,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (onHome != null) {
            WorkspaceTabs(
                tasksSelected = true,
                onHome = onHome,
                onTasks = {},
                modifier = Modifier.align(Alignment.CenterHorizontally),
                createExpanded = createOpen,
                onCreateClick = if (calendarCanWrite || tasksCanWrite) ({ createOpen = true }) else null,
                onCreateMenuChange = { createOpen = it },
                createMenu = {
                    if (tasksCanWrite) DropdownMenuItem(text = { Text("Add task") }, onClick = ::newTask)
                    if (calendarCanWrite) DropdownMenuItem(text = { Text("Add event") }, onClick = ::newEvent)
                },
            )
        }
    }

    if (choicesOpen) {
        AgendaListsSheet(
            sources = activeAgenda?.sources,
            calendars = activeAgenda?.calendars.orEmpty(),
            taskLists = activeAgenda?.taskLists.orEmpty(),
            selection = selection,
            onToggleCalendar = { id -> updateSelection(selection.toggleCalendar(id)) },
            onToggleTaskList = { id -> updateSelection(selection.toggleTaskList(id)) },
            onConnect = { service -> choicesOpen = false; onOpenConnectedApps(service) },
            onDismiss = { choicesOpen = false },
        )
    }

    if (pickingDate) {
        val initial = activeDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { picked ->
                            selectedDate = Instant.ofEpochMilli(picked)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                        }
                        pickingDate = false
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    eventEditor?.takeIf { canShowAgenda }?.let { target ->
        key(target.stateKey) {
            EventEditorSheet(
                target = target,
                timeZone = timeZone,
                calendars = activeAgenda?.calendars.orEmpty().sortedByDescending { selection.isCalendarSelected(it.id) },
                canWrite = calendarCanWrite,
                onSaved = { saved ->
                    applyEvent(saved)
                    eventEditor = null
                },
                onDismiss = { eventEditor = null },
            )
        }
    }

    taskEditor?.takeIf { canShowAgenda }?.let { target ->
        key(target.stateKey) {
            TaskEditorSheet(
                target = target,
                timeZone = timeZone,
                taskLists = activeAgenda?.taskLists.orEmpty(),
                canWrite = tasksCanWrite,
                onSaved = { saved ->
                    applyTask(saved)
                    taskEditor = null
                },
                onDismiss = { taskEditor = null },
            )
        }
    }

    val detailEvent = detailEventId?.let { id -> activeAgenda?.events?.firstOrNull { it.id == id } }
    if (detailEvent != null) {
        key("agenda-event-detail:${detailEvent.id}") {
            EventDetailSheet(
                event = detailEvent,
                source = activeAgenda?.calendars?.firstOrNull { it.id == detailEvent.calendarId },
                tone = agendaToneFor(detailEvent.calendarId, activeAgenda?.calendars.orEmpty().map { it.id }),
                timeZone = timeZone,
                onDismiss = { detailEventId = null },
            )
        }
    }

    val detailTask = detailTaskId?.let { id -> activeAgenda?.tasks?.firstOrNull { it.id == id } }
    val detailListName = detailTask?.let { task ->
        activeAgenda?.taskLists
            ?.firstOrNull { it.id == task.listId }
            ?.let(AgendaRules::taskListDisplayName)
    }
    if (detailTask != null) {
        val key = detailTask.listId to detailTask.id
        TaskDetailSheet(
            task = detailTask,
            listName = detailListName,
            timeZone = timeZone,
            canWrite = tasksCanWrite,
            pending = key in taskPending,
            error = taskErrors[key]?.second,
            onToggle = { toggleTask(detailTask) },
            onRetry = {
                val retryState = taskErrors[key]
                if (retryState != null) toggleTask(detailTask, completed = retryState.third)
            },
            onEdit = {
                detailTaskId = null
                taskEditor = TaskEditorTarget.edit(activeDate.toString(), detailTask)
            },
            onDismiss = { detailTaskId = null },
        )
    }
}

@Composable
private fun AgendaTasksHeader(
    pendingCount: Int,
    showCount: Boolean,
    readOnly: Boolean,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PlannerGutter, end = PlannerGutter, top = 4.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Google Tasks",
            fontSize = 17.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        if (showCount) {
            Text(
                text = AgendaRules.tasksCountLabel(pendingCount),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                color = palette.sub,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (readOnly) {
            Text(
                text = AgendaRules.READ_ONLY_LABEL,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = palette.sub,
            )
        }
    }
}

@Composable
private fun AgendaTaskScopeSelector(
    selected: AgendaTaskScope,
    onSelect: (AgendaTaskScope) -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PlannerGutter, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.wash)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgendaTaskScope.entries.forEach { option ->
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (isSelected) palette.ink else Color.Transparent)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) },
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.label,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) palette.canvas else palette.sub,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AgendaNote(title: String, description: String) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PlannerGutter, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = title,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Text(
            text = description,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            color = palette.sub,
        )
    }
}

@Composable
private fun AgendaLoadNotice(stale: Boolean, offline: String?, onRetry: () -> Unit) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.padding(horizontal = PlannerGutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = when {
                stale && offline != null -> "Saved calendar and tasks"
                stale -> "Couldn’t refresh tasks"
                else -> "Couldn’t load tasks"
            },
            fontSize = 17.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Text(
            text = offline ?: if (stale) {
                "Showing the last loaded calendar and tasks."
            } else {
                "Check the connection to your computer and try again."
            },
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = palette.sub,
        )
        TextButton(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
        ) {
            Text("Retry", color = palette.violet, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun AgendaServicePrompt(
    appName: String,
    status: AgendaSourceStatus,
    description: String,
    onRetry: () -> Unit,
    onConnect: () -> Unit,
) {
    val palette = studioPalette()
    val failed = status.state == AgendaSourceState.ERROR
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = PlannerGutter, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(palette.surface)
            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = if (failed) "Couldn’t load $appName" else appName,
                fontSize = 16.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
            Text(
                text = if (failed) "Try again in a moment." else description,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = palette.sub,
            )
        }
        TextButton(
            onClick = if (failed) onRetry else onConnect,
            modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET)
                .semantics { if (!failed) contentDescription = "Connect $appName" },
        ) {
            Text(if (failed) "Retry" else "Connect", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.violet)
        }
    }
}

@Composable
private fun AgendaEventRow(
    event: AgendaEvent,
    calendar: AgendaCalendar?,
    serverTimeZone: String,
    tone: StudioTone,
    canEdit: Boolean,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val title = event.title.ifBlank { "Untitled event" }
    val time = plannerEventTime(event, serverTimeZone)
    val subtitle = plannerEventSubtitle(event, calendar)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PlannerGutter, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.widthIn(min = 56.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = time.start,
                fontSize = if (event.allDay) 12.sp else 14.sp,
                lineHeight = 17.sp,
                fontWeight = if (event.allDay) FontWeight.Medium else FontWeight.SemiBold,
                color = palette.ink,
                textAlign = TextAlign.End,
                maxLines = 1,
                softWrap = false,
            )
            time.end?.let { endText ->
                Text(
                    text = endText,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = palette.sub,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 62.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(palette.surface)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (canEdit) "Edit event" else "View event details",
                    onClick = onClick,
                )
                .padding(horizontal = 13.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AgendaSourceMark(tone, plannerEventIcon(event))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    color = palette.sub,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AgendaTaskRow(
    tone: StudioTone,
    task: AgendaTask,
    taskScope: AgendaTaskScope,
    listName: String?,
    pending: Boolean,
    error: String?,
    canWrite: Boolean,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 9.dp, end = PlannerGutter),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canWrite) {
                if (pending) {
                    Box(
                        modifier = Modifier.size(MIN_TOUCH_TARGET),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.violet,
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(MIN_TOUCH_TARGET)
                            .clip(CircleShape)
                            .toggleable(
                                value = task.isCompleted,
                                role = Role.Checkbox,
                                onValueChange = { onToggle() },
                            )
                            .semantics {
                                contentDescription = if (task.isCompleted) {
                                    "Reopen ${task.title}"
                                } else {
                                    "Complete ${task.title}"
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (task.isCompleted) {
                                    R.drawable.ic_planner_check_circle
                                } else {
                                    R.drawable.ic_planner_circle
                                },
                            ),
                            contentDescription = null,
                            tint = if (task.isCompleted) palette.aqua else palette.sub,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier.size(MIN_TOUCH_TARGET),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(
                            if (task.isCompleted) {
                                R.drawable.ic_planner_check_circle
                            } else {
                                R.drawable.ic_planner_circle
                            },
                        ),
                        contentDescription = null,
                        tint = if (task.isCompleted) {
                            palette.aqua.copy(alpha = 0.62f)
                        } else {
                            palette.sub.copy(alpha = 0.55f)
                        },
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClick = onOpen)
                    .padding(
                        start = 2.dp,
                        end = 8.dp,
                        top = 5.dp,
                        bottom = 5.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = task.title.ifBlank { "Untitled task" },
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (task.isCompleted) palette.sub else palette.ink,
                    textDecoration = if (task.isCompleted) {
                        TextDecoration.LineThrough
                    } else {
                        null
                    },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = AgendaRules.taskRowMeta(task, taskScope, listName)
                if (subtitle.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AgendaSourceMark(tone)
                        Text(
                            text = subtitle,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            color = palette.sub,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (error != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 48.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = error,
                    fontSize = 13.sp,
                    color = palette.danger,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(onClick = onRetry) {
                    Text("Retry", color = palette.violet, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (pending) {
            Text(
                text = "Saving…",
                fontSize = 12.sp,
                color = palette.sub,
                modifier = Modifier.padding(start = 48.dp, bottom = 2.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskDetailSheet(
    task: AgendaTask,
    listName: String?,
    timeZone: String,
    canWrite: Boolean,
    pending: Boolean,
    error: String?,
    onToggle: () -> Unit,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = studioPalette()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    StudioBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = PlannerGutter, end = PlannerGutter, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Task details",
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Bold,
                color = palette.ink,
            )
            Text(
                text = task.title.ifBlank { "Untitled task" },
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
            HorizontalDivider(color = palette.line)
            TaskDetailField("Task list", listName?.takeIf { it.isNotBlank() } ?: "Tasks")
            TaskDetailField("Due", AgendaRules.taskDate(task) ?: "No due date")
            TaskDetailField("Status", if (task.isCompleted) "Completed" else "Pending")
            task.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                TaskDetailField("Notes", notes)
            }
            Text("Dates use $timeZone", fontSize = 13.sp, lineHeight = 18.sp, color = palette.sub)
            if (!canWrite) {
                Text(
                    text = "Google Tasks is read-only.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = palette.sub,
                )
            }
            error?.let {
                Text(
                    text = it,
                    color = palette.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (error != null) {
                    TextButton(
                        onClick = onRetry,
                        enabled = !pending,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) {
                        Text("Retry", color = palette.violet)
                    }
                }
                if (canWrite) {
                    TextButton(
                        onClick = onEdit,
                        enabled = !pending,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) {
                        Text("Edit", color = palette.violet)
                    }
                    Button(
                        onClick = onToggle,
                        enabled = !pending,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.ink,
                            contentColor = palette.canvas,
                            disabledContainerColor = palette.wash,
                            disabledContentColor = palette.sub,
                        ),
                    ) {
                        if (pending) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.canvas,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Saving…")
                        } else {
                            Text(if (task.isCompleted) "Reopen" else "Complete")
                        }
                    }
                } else {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) {
                        Text("Close", color = palette.violet)
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskDetailField(label: String, value: String) {
    val palette = studioPalette()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.sub,
        )
        Text(value, fontSize = 16.sp, lineHeight = 22.sp, color = palette.ink)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventDetailSheet(
    event: AgendaEvent,
    source: AgendaCalendar?,
    tone: StudioTone,
    timeZone: String,
    onDismiss: () -> Unit,
) {
    val palette = studioPalette()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = event.title.trim().ifEmpty { "Untitled event" }
    val whenText = AgendaRules.eventDetailWhen(event, timeZone)
    val location = AgendaRules.eventLocation(event)
    val calendar = source?.let(AgendaRules::calendarDisplayName) ?: AgendaRules.eventCalendarLabel(event)
    StudioBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgendaSourceMark(tone, plannerEventIcon(event))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(calendar ?: "Google Calendar", fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Read-only", fontSize = 13.sp, lineHeight = 18.sp, color = palette.sub)
                }
                TouchTarget(onClick = onDismiss, contentDescription = "Close") {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(palette.wash),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(19.dp))
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(title, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.45).sp, color = palette.ink)
            Spacer(Modifier.height(8.dp))
            Text(whenText, fontSize = 16.sp, lineHeight = 23.sp, color = palette.ink)
            if (!event.allDay) {
                val zone = AgendaRules.eventZone(event, timeZone)
                Text(AgendaRules.shortTimeZone(zone) + " time", fontSize = 14.sp, lineHeight = 21.sp, color = palette.sub)
            }
            if (location != null) {
                Spacer(Modifier.height(18.dp))
                HorizontalDivider(color = palette.line)
                Spacer(Modifier.height(14.dp))
                EventDetailMeta("Location", location)
            }
        }
    }
}

@Composable
private fun EventDetailMeta(label: String, value: String) {
    val palette = studioPalette()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.sub,
        )
        Text(
            text = value,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            color = palette.ink,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventEditorSheet(
    target: EventEditorTarget,
    timeZone: String,
    calendars: List<AgendaCalendar>,
    canWrite: Boolean,
    onSaved: (AgendaEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val opened = remember { target }
    val seed = opened.seed
    val writableCalendars = remember(calendars, seed) {
        val writable = calendars.filter { it.writable }
        val list = writable.toMutableList()
        if (seed != null && seed.calendarId.isNotBlank() && list.none { it.id == seed.calendarId }) {
            val known = calendars.firstOrNull { it.id == seed.calendarId }
            list.add(
                AgendaCalendar(
                    id = seed.calendarId,
                    name = known?.name ?: seed.calendarName ?: seed.calendarId,
                    primary = known?.primary ?: (seed.calendarId == "primary"),
                    writable = true,
                    owned = known?.owned ?: true,
                ),
            )
        }
        list
    }

    var title by rememberSaveable { mutableStateOf(seed?.title.orEmpty()) }
    var allDay by rememberSaveable { mutableStateOf(seed?.allDay ?: false) }
    var date by rememberSaveable {
        mutableStateOf(seed?.let { AgendaRules.eventEditDate(it, timeZone) } ?: opened.date)
    }
    var start by rememberSaveable {
        mutableStateOf(seed?.let { AgendaRules.eventEditTime(it, timeZone, "09:00") } ?: "09:00")
    }
    var end by rememberSaveable {
        mutableStateOf(seed?.let { AgendaRules.eventEditTime(it, timeZone, "10:00", end = true) } ?: "10:00")
    }
    var endDate by rememberSaveable {
        mutableStateOf(
            seed?.let { AgendaRules.eventEditEndDate(it, timeZone) }
                ?: if (seed?.allDay == true) AgendaRules.addDays(opened.date, 1) ?: opened.date else opened.date,
        )
    }
    var location by rememberSaveable { mutableStateOf(seed?.location.orEmpty()) }
    var calendarId by rememberSaveable {
        mutableStateOf(
            seed?.calendarId
                ?: writableCalendars.firstOrNull { it.primary }?.id
                ?: writableCalendars.firstOrNull()?.id
                ?: "primary",
        )
    }
    var saving by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    val editable = !saving

    val dismiss = { if (!saving) onDismiss() }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { value: SheetValue -> value != SheetValue.Hidden || !saving } },
    )
    val fallback = if (opened.eventId == null) {
        "Couldn’t add the event. Try again."
    } else {
        "Couldn’t save the event. Try again."
    }

    val palette = studioPalette()
    StudioBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
    ) {
        Text(
            text = if (opened.eventId == null) "New event" else "Edit event",
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
            modifier = Modifier.padding(start = PlannerGutter, end = PlannerGutter, bottom = 14.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PlannerFormSection(header = "Event") {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; error = null; saveFailed = false },
                    label = { Text("Title") },
                    enabled = editable,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .toggleable(
                            value = allDay,
                            enabled = editable,
                            role = Role.Switch,
                            onValueChange = { checked ->
                                allDay = checked
                                val startDate = AgendaRules.parseDate(date)
                                val chosenEnd = AgendaRules.parseDate(endDate)
                                if (checked && startDate != null && (chosenEnd == null || !chosenEnd.isAfter(startDate))) {
                                    endDate = AgendaRules.addDays(date, 1) ?: endDate
                                }
                                error = null
                                saveFailed = false
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("All day", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = allDay, onCheckedChange = null, enabled = editable)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = date,
                        onValueChange = { date = it; error = null; saveFailed = false },
                        label = { Text("Date") },
                        enabled = editable,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { pickingDate = true },
                        enabled = editable,
                    ) { Text("Pick date") }
                }
                OutlinedTextField(
                    value = endDate,
                    onValueChange = { endDate = it; error = null; saveFailed = false },
                    label = { Text("End date") },
                    enabled = editable,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!allDay) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = start,
                            onValueChange = { start = it; error = null; saveFailed = false },
                            label = { Text("Start") },
                            enabled = editable,
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = end,
                            onValueChange = { end = it; error = null; saveFailed = false },
                            label = { Text("End") },
                            enabled = editable,
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it; error = null },
                    label = { Text("Location") },
                    enabled = editable,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (writableCalendars.size > 1) {
                    Box {
                        ChoicePicker(
                            label = "Calendar",
                            choices = writableCalendars.map { calendar ->
                                VoiceChoice(
                                    id = calendar.id,
                                    label = AgendaRules.cleanDisplayName(
                                        calendar.name,
                                        if (calendar.primary || calendar.id == "primary") "Primary" else "Calendar",
                                    ),
                                    detail = null,
                                    enabled = true,
                                )
                            },
                            selected = calendarId,
                            onSelect = { calendarId = it },
                            enabled = editable,
                            markSelection = true,
                        )
                    }
                }
                Text(
                    text = "Times use $timeZone",
                    fontSize = 13.sp,
                    color = secondaryTint,
                )
            }
            error?.let {
                Text(
                    text = it,
                    color = palette.danger,
                    modifier = Modifier.padding(horizontal = PlannerGutter).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = dismiss,
                    enabled = !saving,
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                ) { Text("Cancel") }
                Button(
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.ink,
                        contentColor = palette.canvas,
                        disabledContainerColor = palette.wash,
                        disabledContentColor = palette.sub,
                    ),
                    onClick = {
                        val validation = AgendaRules.validateEvent(
                            title = title,
                            date = date.trim(),
                            allDay = allDay,
                            start = start.trim(),
                            end = end.trim(),
                            endDate = endDate.trim(),
                        )
                        if (validation != null) {
                            error = validation
                            saveFailed = false
                            return@Button
                        }
                        val input: AgendaEventInput = AgendaRules.buildEventInput(
                            title = title,
                            date = date.trim(),
                            allDay = allDay,
                            start = start.trim(),
                            end = end.trim(),
                            timeZone = timeZone,
                            location = location,
                            calendarId = calendarId,
                            seed = seed,
                            endDate = endDate.trim(),
                        )
                        saving = true
                        error = null
                        saveFailed = false
                        scope.launch {
                            try {
                                var failure: Throwable? = null
                                val saved = session.saveAgendaEvent(
                                    botId = null,
                                    eventId = opened.eventId,
                                    input = input,
                                    onFailure = { failure = it },
                                )
                                if (saved != null) {
                                    onSaved(saved)
                                    onDismiss()
                                } else {
                                    error = failure?.let { writeFailureText(it, fallback) } ?: fallback
                                    saveFailed = true
                                }
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = !saving && canWrite,
                ) {
                    Text(
                        when {
                            saving -> "Saving…"
                            saveFailed -> "Retry"
                            else -> "Save"
                        },
                    )
                }
            }
        }
    }

    if (pickingDate) {
        val current = AgendaRules.parseDate(date) ?: activeDateSafe(opened.date)
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = current.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { picked ->
                            date = Instant.ofEpochMilli(picked)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                            saveFailed = false
                            error = null
                        }
                        pickingDate = false
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskEditorSheet(
    target: TaskEditorTarget,
    timeZone: String,
    taskLists: List<com.openmausbot.companion.core.AgendaTaskList>,
    canWrite: Boolean,
    onSaved: (AgendaTask) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val opened = remember { target }
    val seed = opened.seed
    val choices = remember(taskLists, opened.listId, seed) {
        val list = taskLists.map { taskList ->
            VoiceChoice(
                id = taskList.id,
                label = AgendaRules.taskListDisplayName(taskList),
                detail = null,
                enabled = true,
            )
        }.toMutableList()
        if (opened.listId.isNotBlank() && list.none { it.id == opened.listId }) {
            list.add(
                VoiceChoice(
                    id = opened.listId,
                    label = if (opened.listId == "@default") "Tasks" else AgendaRules.cleanDisplayName(opened.listId, "Tasks"),
                    detail = null,
                    enabled = true,
                ),
            )
        }
        list
    }

    var title by rememberSaveable { mutableStateOf(seed?.title.orEmpty()) }
    var date by rememberSaveable {
        mutableStateOf(if (seed != null) AgendaRules.taskDate(seed).orEmpty() else opened.date)
    }
    var listId by rememberSaveable { mutableStateOf(opened.listId.ifBlank { "@default" }) }
    var notes by rememberSaveable { mutableStateOf(seed?.notes.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }

    val fallback = if (opened.taskId == null) {
        "Couldn’t add the task. Try again."
    } else {
        "Couldn’t save the task. Try again."
    }
    val dismiss = { if (!saving) onDismiss() }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { value: SheetValue -> value != SheetValue.Hidden || !saving } },
    )

    val palette = studioPalette()
    StudioBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
    ) {
        Text(
            text = if (opened.taskId == null) "New task" else "Edit task",
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
            modifier = Modifier.padding(start = PlannerGutter, end = PlannerGutter, bottom = 14.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            PlannerFormSection(header = "Task") {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; error = null; saveFailed = false },
                    label = { Text("Title") },
                    enabled = !saving,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = date,
                        onValueChange = { date = it; error = null; saveFailed = false },
                        label = { Text("Due date") },
                        enabled = !saving,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { pickingDate = true },
                        enabled = !saving,
                    ) { Text("Pick date") }
                }
                if (choices.isNotEmpty()) {
                    ChoicePicker(
                        label = "Task list",
                        choices = choices,
                        selected = listId,
                        onSelect = { listId = it },
                        enabled = !saving && opened.taskId == null,
                        markSelection = true,
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it; error = null; saveFailed = false },
                    label = { Text("Notes") },
                    enabled = !saving,
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Due dates use $timeZone",
                    fontSize = 13.sp,
                    color = secondaryTint,
                )
            }
            error?.let {
                Text(
                    text = it,
                    color = palette.danger,
                    modifier = Modifier.padding(horizontal = PlannerGutter).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = dismiss,
                    enabled = !saving,
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                ) { Text("Cancel") }
                Button(
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.ink,
                        contentColor = palette.canvas,
                        disabledContainerColor = palette.wash,
                        disabledContentColor = palette.sub,
                    ),
                    onClick = {
                        val validation = AgendaRules.validateTask(title, date.trim())
                        if (validation != null) {
                            error = validation
                            saveFailed = false
                            return@Button
                        }
                        val trimmedTitle = title.trim()
                        val trimmedNotes = notes.trim()
                        val trimmedDate = date.trim()
                        val targetList = if (opened.taskId != null) opened.listId.ifBlank { "@default" } else listId.ifBlank { "@default" }
                        val hadDueDate = seed?.let { AgendaRules.taskDate(it) } != null
                        saving = true
                        error = null
                        saveFailed = false
                        scope.launch {
                            try {
                                var failure: Throwable? = null
                                val saved = if (opened.taskId == null) {
                                    session.createAgendaTask(
                                        botId = null,
                                        input = AgendaTaskInput(
                                            title = trimmedTitle,
                                            dueDate = trimmedDate.takeIf { it.isNotEmpty() },
                                            notes = trimmedNotes.takeIf { it.isNotEmpty() },
                                            listId = targetList,
                                        ),
                                        onFailure = { failure = it },
                                    )
                                } else {
                                    session.updateAgendaTask(
                                        botId = null,
                                        taskId = opened.taskId,
                                        title = trimmedTitle,
                                        dueDate = trimmedDate.takeIf { it.isNotEmpty() },
                                        clearDue = trimmedDate.isEmpty() && hadDueDate,
                                        notes = trimmedNotes,
                                        listId = targetList,
                                        onFailure = { failure = it },
                                    )
                                }
                                if (saved != null) {
                                    onSaved(saved)
                                    onDismiss()
                                } else {
                                    error = failure?.let { writeFailureText(it, fallback) } ?: fallback
                                    saveFailed = true
                                }
                            } finally {
                                saving = false
                            }
                        }
                    },
                    enabled = !saving && canWrite,
                ) {
                    Text(
                        when {
                            saving -> "Saving…"
                            saveFailed -> "Retry"
                            else -> "Save"
                        },
                    )
                }
            }
        }
    }

    if (pickingDate) {
        val current = AgendaRules.parseDate(date) ?: activeDateSafe(opened.date)
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = current.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { picked ->
                            date = Instant.ofEpochMilli(picked)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                            saveFailed = false
                            error = null
                        }
                        pickingDate = false
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

private fun activeDateSafe(date: String): LocalDate =
    AgendaRules.parseDate(date) ?: LocalDate.now()
