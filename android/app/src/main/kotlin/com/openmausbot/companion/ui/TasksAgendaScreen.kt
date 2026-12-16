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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.semantics.selected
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
import com.openmausbot.companion.core.Bot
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

private enum class AgendaSourceFilter(val label: String) {
    ALL("All"),
    CALENDAR("Calendar"),
    TASKS("Tasks"),
}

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

internal object AgendaBotSelection {
    private val remembered = java.util.WeakHashMap<Session, Pair<String?, String>>()

    fun get(session: Session): String? = synchronized(remembered) {
        remembered[session]?.takeIf { it.first == session.connection.value?.id }?.second
    }

    fun set(session: Session, botId: String?) {
        synchronized(remembered) {
            if (botId.isNullOrBlank()) remembered.remove(session)
            else remembered[session] = session.connection.value?.id to botId
        }
    }
}

/** Workspace → Tasks: the day's Google Calendar events and Google Tasks agenda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TasksAgendaScreen(
    onBack: (() -> Unit)?,
    onOpenConnectedApps: () -> Unit = {},
    homeAgenda: HomeAgenda? = null,
    onHome: (() -> Unit)? = null,
) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val connectionStatus by session.status.collectAsState()
    val scope = rememberCoroutineScope()
    val loadMutex = remember { Mutex() }

    val bots = remember(state.bots) { state.bots.filter { it.hidden != true } }
    val rememberedBotId = remember(session) { AgendaBotSelection.get(session) }
    var selectedBotId by rememberSaveable(session) {
        mutableStateOf(rememberedBotId)
    }
    val activeBot = bots.firstOrNull { it.id == selectedBotId } ?: bots.firstOrNull()
    var botsMenu by remember { mutableStateOf(false) }

    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    val seed = remember(session, homeAgenda) {
        val bot = activeBot
        if (bot != null && selectedDate == null && connectionStatus == Session.Status.Live) {
            homeAgenda?.take(bot.id)?.let { bot.id to it }
        } else null
    }
    var timeZone by rememberSaveable { mutableStateOf(seed?.second?.timeZone ?: "UTC") }
    var snapshot by remember { mutableStateOf(seed) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var readOnlyExpanded by rememberSaveable { mutableStateOf(false) }
    var sourceFilterName by rememberSaveable { mutableStateOf(AgendaSourceFilter.ALL.name) }
    var taskListFilter by rememberSaveable { mutableStateOf("") }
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

    val sourceFilter = AgendaSourceFilter.entries.firstOrNull { it.name == sourceFilterName } ?: AgendaSourceFilter.ALL
    val taskScope = AgendaTaskScope.entries.firstOrNull { it.name == taskScopeName } ?: AgendaTaskScope.BY_DATE
    val activeAgenda = snapshot?.takeIf { it.first == activeBot?.id }?.second
    val today = AgendaRules.today(timeZone)
    val activeDate = selectedDate?.let(AgendaRules::parseDate)
        ?: AgendaRules.parseDate(today)
        ?: LocalDate.now()
    var createOpen by remember(activeBot?.id, activeDate, sourceFilter) { mutableStateOf(false) }
    val selectedListId = taskListFilter.takeIf { value ->
        value.isNotBlank() && activeAgenda?.taskLists?.any { it.id == value } == true
    }
    val calendarCanWrite = activeAgenda?.sources?.googlecalendar?.run {
        canRead && canWrite && this.state == AgendaSourceState.READY
    } == true
    val tasksCanWrite = activeAgenda?.sources?.googletasks?.run {
        canRead && canWrite && this.state == AgendaSourceState.READY
    } == true
    fun newTask() {
        createOpen = false
        val lists = activeAgenda?.taskLists.orEmpty()
        val defaultList = selectedListId ?: lists.firstOrNull { it.id == "@default" }?.id
            ?: lists.firstOrNull()?.id ?: "@default"
        taskEditor = TaskEditorTarget.new(activeDate.toString(), defaultList)
    }
    fun newEvent() {
        createOpen = false
        eventEditor = EventEditorTarget.new(activeDate.toString())
    }
    val activeWeekStart = AgendaRules.weekStart(activeDate).toString()
    val activeWeekEnd = AgendaRules.addDays(activeWeekStart, 6)
    val requestedWeek = if (selectedDate == null) null else activeWeekStart
    val offlineNote = (connectionStatus as? Session.Status.Offline)?.message

    suspend fun fetchAgenda(botId: String, weekStart: String?, showRefresh: Boolean = false) {
        loadMutex.withLock {
            if (showRefresh) refreshing = true else loading = true
            try {
                val loaded = if (weekStart == null) {
                    session.loadAgenda(botId)
                } else {
                    session.loadAgenda(botId, weekStart, AgendaRules.addDays(weekStart, 6) ?: weekStart)
                }
                if (loaded == null) {
                    loadFailed = true
                } else {
                    loadFailed = false
                    timeZone = loaded.timeZone
                    snapshot = botId to loaded
                    if (selectedDate == null) selectedDate = loaded.from.takeIf(AgendaRules::isDateText)
                }
            } finally {
                loading = false
                refreshing = false
            }
        }
    }

    LaunchedEffect(session, activeBot?.id) {
        activeBot?.let { AgendaBotSelection.set(session, it.id) }
    }

    LaunchedEffect(activeBot?.id, requestedWeek) {
        val bot = activeBot ?: return@LaunchedEffect
        if (requestedWeek == null) {
            fetchAgenda(bot.id, null)
            return@LaunchedEffect
        }
        val current = snapshot?.takeIf { it.first == bot.id }?.second
        val covered = current != null &&
            current.timeZone == timeZone &&
            current.from <= requestedWeek &&
            current.to >= (activeWeekEnd ?: requestedWeek)
        if (covered) return@LaunchedEffect
        fetchAgenda(bot.id, requestedWeek)
    }

    val retry: () -> Unit = {
        activeBot?.let { bot ->
            scope.launch {
                fetchAgenda(bot.id, requestedWeek, showRefresh = activeAgenda != null)
            }
        }
    }

    fun applyEvent(saved: AgendaEvent, botId: String) {
        homeAgenda?.store(botId, null)
        snapshot = snapshot?.let { (id, response) ->
            if (id != botId) return@let id to response
            val exists = response.events.any { it.id == saved.id }
            val events = if (exists) {
                response.events.map { if (it.id == saved.id) saved else it }
            } else {
                response.events + saved
            }
            id to response.copy(events = events.sortedBy { it.startMs })
        }
    }

    fun applyTask(saved: AgendaTask, botId: String) {
        snapshot = snapshot?.let { (id, response) ->
            if (id != botId) return@let id to response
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
            id to response.copy(tasks = tasks, taskLists = lists)
        }
    }

    fun toggleTask(task: AgendaTask, completed: Boolean = !task.isCompleted) {
        val botId = activeBot?.id ?: return
        val key = botId to task.id
        if (key in taskPending) return
        taskPending = taskPending + key
        taskErrors = taskErrors - key
        scope.launch {
            try {
                var failure: Throwable? = null
                val updated = session.updateAgendaTask(
                    botId = botId,
                    taskId = task.id,
                    status = if (completed) "completed" else "needsAction",
                    listId = task.listId,
                    onFailure = { failure = it },
                )
                if (updated != null) {
                    applyTask(updated, botId)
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
                        .clickable(role = Role.Button) { selectedDate = today }
                        .padding(horizontal = 9.dp, vertical = 14.dp),
                )
            }
            PlannerIconAction(
                painter = R.drawable.ic_planner_calendar,
                contentDescription = "Choose date",
                onClick = { pickingDate = true },
            )
            PlannerIconAction(
                painter = R.drawable.ic_planner_filter,
                contentDescription = "Calendar and task sources",
                onClick = { filtersOpen = true },
            )
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                activeBot?.let { bot ->
                    scope.launch { fetchAgenda(bot.id, requestedWeek, showRefresh = true) }
                }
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
                            Text(
                                text = plannerDateHeading(activeDate, today),
                                fontSize = 17.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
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
                                            onClick = { selectedDate = date.toString() },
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

                if (activeBot == null) {
                    item(key = "no-bots") {
                        AgendaNote(
                            title = "No bots yet",
                            description = "Add a bot on the computer to see its calendar and tasks here.",
                        )
                    }
                    return@LazyColumn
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
                            AgendaLoadNotice(stale = false, offline = offlineNote, onRetry = retry)
                        }
                    }
                    return@LazyColumn
                }

                if (loadFailed && !loading) {
                    item(key = "refresh-error") {
                        AgendaLoadNotice(stale = true, offline = offlineNote, onRetry = retry)
                    }
                }

                val calendarStatus = activeAgenda.sources.googlecalendar
                val tasksStatus = activeAgenda.sources.googletasks
                val showCalendar = sourceFilter != AgendaSourceFilter.TASKS
                val showTasks = sourceFilter != AgendaSourceFilter.CALENDAR
                val readOnlyEntries = buildList {
                    if (showCalendar && calendarStatus.state == AgendaSourceState.READ_ONLY) {
                        add("Google Calendar" to calendarStatus)
                    }
                    if (showTasks && tasksStatus.state == AgendaSourceState.READ_ONLY) {
                        add("Google Tasks" to tasksStatus)
                    }
                }
                if (readOnlyEntries.isNotEmpty()) {
                    item(key = "readonly-indicator") {
                        AgendaReadOnlyIndicator(
                            entries = readOnlyEntries,
                            expanded = readOnlyExpanded,
                            onToggle = { readOnlyExpanded = !readOnlyExpanded },
                            onOpenConnectedApps = onOpenConnectedApps,
                        )
                    }
                }

                if (activeAgenda.truncatedSources.isNotEmpty()) {
                    item(key = "truncated-notice") {
                        Text(
                            text = AgendaRules.TRUNCATED_NOTICE,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = palette.sub,
                            modifier = Modifier.padding(horizontal = PlannerGutter, vertical = 4.dp),
                        )
                    }
                }

                if (showCalendar) {
                    val calendarReadable = calendarStatus.canRead &&
                        (calendarStatus.state == AgendaSourceState.READY ||
                            calendarStatus.state == AgendaSourceState.READ_ONLY)
                    val dayEvents = if (calendarReadable) {
                        AgendaRules.eventsForDay(
                            activeAgenda.events,
                            activeDate.toString(),
                            activeAgenda.timeZone,
                        )
                    } else {
                        emptyList()
                    }
                    item(key = "calendar-header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = PlannerGutter, end = PlannerGutter, top = 6.dp, bottom = 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Google Calendar",
                                    fontSize = 14.sp,
                                    lineHeight = 18.sp,
                                    color = palette.sub,
                                )
                                if (bots.size > 1) {
                                    Text(
                                        text = "Bot: ${activeBot?.name.orEmpty()}",
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        color = palette.sub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 92.dp),
                                    )
                                }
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
                    if (calendarStatus.state != AgendaSourceState.READ_ONLY && !calendarReadable) {
                        item(key = "calendar-state") {
                            AgendaSourceNotice(
                                appName = "Google Calendar",
                                status = calendarStatus,
                                onRetry = retry,
                                onOpenConnectedApps = onOpenConnectedApps,
                            )
                        }
                    } else if (calendarReadable) {
                        if (dayEvents.isEmpty()) {
                            item(key = "calendar-empty") {
                                AgendaNote(
                                    title = AgendaRules.NO_EVENTS_TITLE,
                                    description = AgendaRules.NO_EVENTS_DESCRIPTION,
                                )
                            }
                        }
                        val eventTones = listOf(
                            StudioTone.VIOLET,
                            StudioTone.ORANGE,
                            StudioTone.MINT,
                            StudioTone.BLUE,
                            StudioTone.PINK,
                        )
                        itemsIndexed(dayEvents, key = { _, event -> "event-${event.id}" }) { index, event ->
                            AgendaEventRow(
                                event = event,
                                serverTimeZone = activeAgenda.timeZone,
                                tone = eventTones[index % eventTones.size],
                                canEdit = calendarCanWrite,
                                onClick = {
                                    if (calendarCanWrite) {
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
                }

                if (showTasks) {
                    val tasksReadable = tasksStatus.canRead &&
                        (tasksStatus.state == AgendaSourceState.READY ||
                            tasksStatus.state == AgendaSourceState.READ_ONLY)
                    val selectedListLabel = selectedListId?.let { id ->
                        activeAgenda.taskLists.firstOrNull { it.id == id }?.title?.trim().orEmpty()
                            .ifEmpty { "Tasks" }
                    } ?: AgendaRules.ALL_LISTS_LABEL
                    val dayTasks = if (tasksReadable) {
                        AgendaRules.tasksForScope(
                            activeAgenda.tasks,
                            activeDate.toString(),
                            selectedListId,
                            taskScope,
                        )
                    } else {
                        emptyList()
                    }
                    val pendingCount = AgendaRules.pendingCount(dayTasks)
                    item(key = "tasks-header") {
                        val listChoices = if (tasksReadable && activeAgenda.taskLists.isNotEmpty()) {
                            listOf(
                                VoiceChoice(
                                    id = "",
                                    label = AgendaRules.ALL_LISTS_LABEL,
                                    detail = null,
                                    enabled = true,
                                ),
                            ) + activeAgenda.taskLists.map { list ->
                                VoiceChoice(
                                    id = list.id,
                                    label = list.title.ifBlank { "Tasks" },
                                    detail = null,
                                    enabled = true,
                                )
                            }
                        } else {
                            emptyList()
                        }
                        AgendaTasksHeader(
                            pendingCount = pendingCount,
                            showCount = tasksReadable && dayTasks.isNotEmpty(),
                            listChoices = listChoices,
                            selectedListId = selectedListId ?: "",
                            onSelectList = { taskListFilter = it },
                        )
                    }
                    if (tasksStatus.state != AgendaSourceState.READ_ONLY && !tasksReadable) {
                        item(key = "tasks-state") {
                            AgendaSourceNotice(
                                appName = "Google Tasks",
                                status = tasksStatus,
                                onRetry = retry,
                                onOpenConnectedApps = onOpenConnectedApps,
                            )
                        }
                    } else if (tasksReadable) {
                        item(key = "tasks-scope") {
                            AgendaTaskScopeSelector(
                                selected = taskScope,
                                onSelect = { taskScopeName = it.name },
                            )
                        }
                        if (dayTasks.isEmpty()) {
                            item(key = "tasks-empty") {
                                AgendaNote(
                                    title = AgendaRules.NO_TASKS_TITLE,
                                    description = AgendaRules.emptyTasksDescription(taskScope, selectedListLabel),
                                )
                            }
                        }
                        items(dayTasks, key = { "task-${it.id}" }) { task ->
                            AgendaTaskRow(
                                task = task,
                                taskScope = taskScope,
                                listName = activeAgenda.taskLists.firstOrNull { it.id == task.listId }?.title,
                                pending = activeBot?.id?.let { (it to task.id) in taskPending } == true,
                                error = activeBot?.id?.let { taskErrors[it to task.id] }?.second,
                                canWrite = tasksCanWrite,
                                onToggle = { toggleTask(task) },
                                onRetry = {
                                    val retryState = activeBot?.id?.let { taskErrors[it to task.id] }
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
        }
        if (onHome != null) {
            val addEvent = calendarCanWrite && sourceFilter != AgendaSourceFilter.TASKS
            val addTask = tasksCanWrite && sourceFilter != AgendaSourceFilter.CALENDAR
            WorkspaceTabs(
                tasksSelected = true,
                onHome = onHome,
                onTasks = {},
                modifier = Modifier.align(Alignment.CenterHorizontally),
                createExpanded = createOpen,
                onCreateClick = if (addEvent || addTask) ({ createOpen = true }) else null,
                onCreateMenuChange = { createOpen = it },
                createMenu = {
                    if (addTask) DropdownMenuItem(text = { Text("Add task") }, onClick = ::newTask)
                    if (addEvent) DropdownMenuItem(text = { Text("Add event") }, onClick = ::newEvent)
                },
            )
        }
    }

    if (filtersOpen) {
        AgendaFiltersSheet(
            bots = bots,
            activeBotId = activeBot?.id,
            onSelectBot = { botId ->
                filtersOpen = false
                selectedBotId = botId
                AgendaBotSelection.set(session, botId)
                taskListFilter = ""
                detailTaskId = null
                detailEventId = null
            },
            sourceFilter = sourceFilter,
            onSelectSource = { filter ->
                filtersOpen = false
                sourceFilterName = filter.name
            },
            canRefresh = !loading && !refreshing && activeBot != null,
            onRefresh = {
                filtersOpen = false
                retry()
            },
            onDismiss = { filtersOpen = false },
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

    eventEditor?.let { target ->
        key(target.stateKey) {
            EventEditorSheet(
                botId = activeBot?.id.orEmpty(),
                target = target,
                timeZone = timeZone,
                calendars = activeAgenda?.calendars.orEmpty(),
                canWrite = activeAgenda?.sources?.googlecalendar?.let {
                    it.canWrite && it.state != AgendaSourceState.READ_ONLY
                } ?: false,
                onSaved = { savedBotId, saved ->
                    applyEvent(saved, savedBotId)
                    eventEditor = null
                },
                onDismiss = { eventEditor = null },
            )
        }
    }

    taskEditor?.let { target ->
        key(target.stateKey) {
            TaskEditorSheet(
                botId = activeBot?.id.orEmpty(),
                target = target,
                timeZone = timeZone,
                taskLists = activeAgenda?.taskLists.orEmpty(),
                canWrite = activeAgenda?.sources?.googletasks?.let {
                    it.canWrite && it.state != AgendaSourceState.READ_ONLY
                } ?: false,
                onSaved = { savedBotId, saved ->
                    applyTask(saved, savedBotId)
                    taskEditor = null
                },
                onDismiss = { taskEditor = null },
            )
        }
    }

    val detailEvent = detailEventId?.let { id -> activeAgenda?.events?.firstOrNull { it.id == id } }
    if (detailEvent != null) {
        key("agenda-event-detail:${detailEvent.id}") {
            EventEditorSheet(
                botId = activeBot?.id.orEmpty(),
                target = EventEditorTarget.edit(activeDate.toString(), detailEvent),
                timeZone = timeZone,
                calendars = activeAgenda?.calendars.orEmpty(),
                canWrite = false,
                readOnly = true,
                onSaved = { _, _ -> },
                onDismiss = { detailEventId = null },
            )
        }
    }

    val detailTask = detailTaskId?.let { id -> activeAgenda?.tasks?.firstOrNull { it.id == id } }
    val detailListName = detailTask?.let { task ->
        activeAgenda?.taskLists?.firstOrNull { it.id == task.listId }?.title
    }
    if (detailTask != null) {
        TaskDetailSheet(
            task = detailTask,
            listName = detailListName,
            timeZone = timeZone,
            canWrite = activeAgenda?.sources?.googletasks?.let {
                it.canWrite && it.state != AgendaSourceState.READ_ONLY
            } ?: false,
            pending = activeBot?.id?.let { (it to detailTask.id) in taskPending } == true,
            error = activeBot?.id?.let { taskErrors[it to detailTask.id] }?.second,
            onToggle = { toggleTask(detailTask) },
            onRetry = {
                val retryState = activeBot?.id?.let { taskErrors[it to detailTask.id] }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgendaFiltersSheet(
    bots: List<Bot>,
    activeBotId: String?,
    onSelectBot: (String) -> Unit,
    sourceFilter: AgendaSourceFilter,
    onSelectSource: (AgendaSourceFilter) -> Unit,
    canRefresh: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = studioPalette()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.canvas,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = PlannerGutter, end = PlannerGutter, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "Filters",
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Bold,
                color = palette.ink,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            if (bots.size > 1) {
                Text(
                    text = "BOT",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.4.sp,
                    color = palette.sub,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                bots.forEach { bot ->
                    AgendaFilterChoice(
                        label = "Bot: ${bot.name}",
                        selected = bot.id == activeBotId,
                        onClick = { onSelectBot(bot.id) },
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                text = "SHOW",
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                color = palette.sub,
                modifier = Modifier.padding(bottom = 2.dp),
            )
            AgendaSourceFilter.entries.forEach { filter ->
                val label = when (filter) {
                    AgendaSourceFilter.ALL -> "All sources"
                    AgendaSourceFilter.CALENDAR -> "Calendar only"
                    AgendaSourceFilter.TASKS -> "Tasks only"
                }
                AgendaFilterChoice(
                    label = label,
                    selected = filter == sourceFilter,
                    onClick = { onSelectSource(filter) },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = canRefresh, role = Role.Button, onClick = onRefresh)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = if (canRefresh) palette.sub else palette.sub.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "Refresh tasks",
                    fontSize = 14.sp,
                    color = if (canRefresh) palette.ink else palette.sub.copy(alpha = 0.5f),
                )
            }
        }
    }
}

@Composable
private fun AgendaFilterChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) palette.wash else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = palette.ink,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = palette.violet,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AgendaReadOnlyIndicator(
    entries: List<Pair<String, AgendaSourceStatus>>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenConnectedApps: () -> Unit,
) {
    val palette = studioPalette()
    val names = entries.map { it.first }
    val label = if (names.size == 1) {
        "Read-only · ${names.first()}"
    } else {
        "Read-only · ${names.size} sources"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PlannerGutter, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.wash),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MIN_TOUCH_TARGET)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_planner_lock),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = palette.sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                entries.forEach { (name, status) ->
                    Text(
                        text = "$name is read-only",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.ink,
                    )
                    Text(
                        text = status.message ?: "$name is read-only for this bot.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = palette.sub,
                    )
                }
                Text(
                    text = AgendaRules.READ_ONLY_FOOTER,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = palette.sub,
                )
                TextButton(
                    onClick = onOpenConnectedApps,
                    modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                ) {
                    Text(
                        text = AgendaRules.CONNECTED_APPS_ACTION,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.violet,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgendaTasksHeader(
    pendingCount: Int,
    showCount: Boolean,
    listChoices: List<VoiceChoice>,
    selectedListId: String,
    onSelectList: (String) -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PlannerGutter, end = 11.dp, top = 4.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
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
        }
        if (listChoices.isNotEmpty()) {
            var menuOpen by remember { mutableStateOf(false) }
            val selectedLabel = listChoices.firstOrNull { it.id == selectedListId }?.label.orEmpty()
            Box {
                Row(
                    modifier = Modifier
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClickLabel = "Filter by task list") { menuOpen = true }
                        .padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = selectedLabel,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        color = palette.sub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 140.dp),
                    )
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(17.dp),
                    )
                }
                CompanionDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    listChoices.forEach { choice ->
                        val checked = choice.id == selectedListId
                        DropdownMenuItem(
                            text = { Text(choice.label) },
                            modifier = Modifier.semantics { this.selected = checked },
                            trailingIcon = if (checked) {
                                { Icon(Icons.Filled.Check, contentDescription = null) }
                            } else {
                                null
                            },
                            onClick = {
                                menuOpen = false
                                onSelectList(choice.id)
                            },
                        )
                    }
                }
            }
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
            text = if (stale) "Couldn’t refresh tasks" else "Couldn’t load tasks",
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
private fun AgendaSourceNotice(
    appName: String,
    status: AgendaSourceStatus,
    onRetry: () -> Unit,
    onOpenConnectedApps: () -> Unit,
) {
    val palette = studioPalette()
    val title = when (status.state) {
        AgendaSourceState.READ_ONLY -> "$appName is read-only"
        AgendaSourceState.NEEDS_CONNECTION -> "$appName needs connection"
        AgendaSourceState.NOT_CONFIGURED -> "$appName is not configured"
        AgendaSourceState.UNAVAILABLE -> "$appName is unavailable"
        AgendaSourceState.ERROR, AgendaSourceState.UNKNOWN, AgendaSourceState.READY ->
            "Couldn’t load $appName"
    }
    val description = when (status.state) {
        AgendaSourceState.READ_ONLY ->
            listOfNotNull(status.message ?: "$appName is read-only for this bot.", AgendaRules.READ_ONLY_FOOTER).joinToString(" ")
        AgendaSourceState.NEEDS_CONNECTION ->
            status.message ?: "Connect $appName on the computer to use it here."
        AgendaSourceState.NOT_CONFIGURED ->
            status.message ?: "Connected apps are not set up on this computer."
        AgendaSourceState.UNAVAILABLE ->
            status.message ?: "$appName is off for this bot."
        else -> status.message ?: "Try again, or check the connection to your computer."
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PlannerGutter, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.wash)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = palette.amber,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = title,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
        }
        Text(
            text = description,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = palette.sub,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (AgendaRules.sourceRetryable(status) && status.state != AgendaSourceState.READ_ONLY) {
                TextButton(onClick = onRetry) {
                    Text("Retry", color = palette.violet, fontWeight = FontWeight.Medium)
                }
            }
            TextButton(onClick = onOpenConnectedApps) {
                Text(AgendaRules.CONNECTED_APPS_ACTION, color = palette.violet, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun AgendaEventRow(
    event: AgendaEvent,
    serverTimeZone: String,
    tone: StudioTone,
    canEdit: Boolean,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val title = event.title.ifBlank { "Untitled event" }
    val time = plannerEventTime(event, serverTimeZone)
    val subtitle = plannerEventSubtitle(event)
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
                .background(palette.plannerToneBackground(tone))
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (canEdit) "Edit event" else "View event details",
                    onClick = onClick,
                )
                .padding(horizontal = 13.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(plannerEventIcon(event)),
                contentDescription = null,
                tint = palette.plannerToneForeground(tone),
                modifier = Modifier.size(20.dp),
            )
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
                    color = palette.plannerToneForeground(tone),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AgendaTaskRow(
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.canvas,
        contentColor = palette.ink,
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
            TaskDetailField("Task list", listName?.ifBlank { "Tasks" } ?: task.listId)
            TaskDetailField("Due", AgendaRules.taskDate(task) ?: "No due date")
            TaskDetailField("Status", if (task.isCompleted) "Completed" else "Pending")
            task.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                TaskDetailField("Notes", notes)
            }
            Text("Dates use $timeZone", fontSize = 12.sp, color = palette.sub)
            if (!canWrite) {
                Text(
                    text = "Google Tasks is read-only for this bot. Change its access on the computer to edit or complete tasks here.",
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
                    TextButton(onClick = onRetry, enabled = !pending) {
                        Text("Retry", color = palette.violet)
                    }
                }
                if (canWrite) {
                    TextButton(onClick = onEdit, enabled = !pending) {
                        Text("Edit", color = palette.violet)
                    }
                    Button(
                        onClick = onToggle,
                        enabled = !pending,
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
                    TextButton(onClick = onDismiss) { Text("Close", color = palette.violet) }
                }
            }
        }
    }
}

@Composable
private fun TaskDetailField(label: String, value: String) {
    val palette = studioPalette()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.sub)
        Text(value, fontSize = 15.sp, color = palette.ink)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventEditorSheet(
    botId: String,
    target: EventEditorTarget,
    timeZone: String,
    calendars: List<AgendaCalendar>,
    canWrite: Boolean,
    readOnly: Boolean = false,
    onSaved: (String, AgendaEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val opened = remember { target }
    val editorBotId = remember { botId }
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
    val editable = !saving && !readOnly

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
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
        containerColor = palette.canvas,
        contentColor = palette.ink,
    ) {
        Text(
            text = when {
                readOnly -> "Event details"
                opened.eventId == null -> "New event"
                else -> "Edit event"
            },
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
                                    label = calendar.name.ifBlank { calendar.id },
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
            if (readOnly) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = dismiss, enabled = !saving) { Text("Cancel") }
                    Button(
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
                                        botId = editorBotId,
                                        eventId = opened.eventId,
                                        input = input,
                                        onFailure = { failure = it },
                                    )
                                    if (saved != null) {
                                        onSaved(editorBotId, saved)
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
    botId: String,
    target: TaskEditorTarget,
    timeZone: String,
    taskLists: List<com.openmausbot.companion.core.AgendaTaskList>,
    canWrite: Boolean,
    onSaved: (String, AgendaTask) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val opened = remember { target }
    val editorBotId = remember { botId }
    val seed = opened.seed
    val choices = remember(taskLists, opened.listId, seed) {
        val list = taskLists.map { taskList ->
            VoiceChoice(
                id = taskList.id,
                label = taskList.title.ifBlank { "Tasks" },
                detail = null,
                enabled = true,
            )
        }.toMutableList()
        if (opened.listId.isNotBlank() && list.none { it.id == opened.listId }) {
            list.add(
                VoiceChoice(
                    id = opened.listId,
                    label = if (opened.listId == "@default") "Tasks" else opened.listId,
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
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
        containerColor = palette.canvas,
        contentColor = palette.ink,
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
                TextButton(onClick = dismiss, enabled = !saving) { Text("Cancel") }
                Button(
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
                                        botId = editorBotId,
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
                                        botId = editorBotId,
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
                                    onSaved(editorBotId, saved)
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
