package com.openmausbot.companion.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.NotificationTarget
import com.openmausbot.companion.core.Routine
import com.openmausbot.companion.core.RoutineRun
import com.openmausbot.companion.core.RoutinesResponse
import com.openmausbot.companion.core.Session
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A bot's routines — the schedule and run-history half of
 * `ios/App/TasksRoutinesView.swift`, opened from Bot settings or Settings.
 *
 * A routine runs with fresh context and collects results in one thread. Cron
 * schedules are summarized for display, not edited. Webhook management and the
 * cancel/seen operations on a run are not on the paired allowlist and have no control
 * here — only the receipts a webhook run leaves behind.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutinesScreen(
    botId: String?,
    onBack: (() -> Unit)?,
    onOpenChat: (Chat) -> Unit,
) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val connectionStatus by session.status.collectAsState()
    val scope = rememberCoroutineScope()

    val loadMutex = remember { Mutex() }
    var snapshot by remember { mutableStateOf<RoutinesResponse?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var tab by rememberSaveable(botId) { mutableIntStateOf(0) }
    var filterRoutineId by rememberSaveable(botId) { mutableStateOf<String?>(null) }
    var showingHelp by rememberSaveable { mutableStateOf(false) }
    var editor by rememberSaveable(stateSaver = RoutineEditorTarget.Saver) {
        mutableStateOf<RoutineEditorTarget?>(null)
    }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    var pending by remember { mutableStateOf<PendingRoutineAction?>(null) }
    var rowError by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteError by remember { mutableStateOf<String?>(null) }

    suspend fun loadSnapshot() {
        loading = true
        try {
            val loaded = session.loadRoutines()
            loadFailed = loaded == null
            if (loaded != null) snapshot = loaded
        } finally {
            loading = false
        }
    }

    suspend fun reload() = loadMutex.withLock { loadSnapshot() }

    fun request(routine: Routine, action: RoutineAction) {
        if (pending != null) return
        if (action == RoutineAction.TOGGLE && !routine.canToggle()) return
        pending = PendingRoutineAction(routine.id, action, action.progress(routine))
        rowError = null
        deleteError = null
        scope.launch {
            try {
                // Keep a refresh from overwriting a completed write with an older snapshot.
                loadMutex.withLock {
                    val current = snapshot ?: return@withLock
                    val currentRoutine = current.routines.firstOrNull { it.id == routine.id } ?: return@withLock
                    var failure: String? = null
                    val onFailure: (String?) -> Unit = { failure = it }
                    val updated = when (action) {
                        RoutineAction.RUN -> session.runRoutine(currentRoutine, onFailure)?.let { run ->
                            current.copy(runs = listOf(run) + current.runs.filterNot { it.id == run.id })
                        }
                        RoutineAction.TOGGLE -> session.setRoutineEnabled(
                            currentRoutine, !routine.enabled, onFailure,
                        )?.let { updatedRoutine ->
                            current.copy(
                                routines = current.routines.map { if (it.id == routine.id) updatedRoutine else it },
                            )
                        }
                        RoutineAction.DELETE -> if (session.deleteRoutine(currentRoutine, onFailure)) {
                            current.copy(routines = current.routines.filterNot { it.id == routine.id })
                        } else null
                    }
                    if (updated != null) {
                        // A failed follow-up load must leave the accepted change visible.
                        snapshot = updated
                        if (action == RoutineAction.DELETE) deleting = null
                        if (action == RoutineAction.RUN) {
                            tab = 1
                            filterRoutineId = null
                        }
                        loadSnapshot()
                    } else {
                        val message = failure ?: "Check the connection to your computer and try again."
                        when (action) {
                            RoutineAction.RUN -> rowError = routine.id to "Couldn’t confirm the run. Refresh Tasks before trying again."
                            RoutineAction.TOGGLE -> rowError = routine.id to message
                            RoutineAction.DELETE -> deleteError = message
                        }
                    }
                }
            } finally {
                pending = null
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val displayedSnapshot = snapshot
    val routines = remember(displayedSnapshot, botId) {
        RoutineRules.sorted(
            displayedSnapshot?.routines.orEmpty().filter { routine ->
                botId == null || routine.botId == botId || routine.botIds?.contains(botId) == true
            },
        )
    }
    val scopedRuns = remember(displayedSnapshot, botId) {
        displayedSnapshot?.runs.orEmpty().filter { run -> botId == null || run.botId == botId }
    }
    val filterOptions = remember(routines, scopedRuns) {
        val names = LinkedHashMap<String, String>()
        routines.forEach { names[it.id] = it.name }
        scopedRuns.forEach { run -> if (run.routineId !in names) names[run.routineId] = run.routineName }
        names.toList()
    }
    val activeFilterId = filterRoutineId?.takeIf { id -> filterOptions.any { it.first == id } }
    val receipts = remember(scopedRuns, activeFilterId) {
        RoutineRules.receipts(
            if (activeFilterId == null) {
                scopedRuns
            } else {
                scopedRuns.filter { it.routineId == activeFilterId }
            },
        )
    }
    val offlineNote = (connectionStatus as? Session.Status.Offline)?.message
    val retry: () -> Unit = { scope.launch { reload() } }
    val selectedBotName = botId?.let { state.bot(it)?.name }
    val palette = studioPalette()
    val listState = rememberLazyListState()
    LaunchedEffect(tab) { listState.scrollToItem(0) }

    Column(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (onBack == null) PlannerGutter else 4.dp,
                    end = 4.dp,
                    top = 10.dp,
                    bottom = 4.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onBack?.let { back ->
                PlannerIconAction(
                    painter = R.drawable.ic_studio_arrow_left,
                    contentDescription = "Back",
                    onClick = back,
                    glyph = 22.dp,
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else 2.dp),
            ) {
                Text(
                    text = if (selectedBotName != null) "$selectedBotName routines" else "Routines",
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (selectedBotName != null) {
                        "Bot settings · Schedules and run history"
                    } else {
                        "All bots · Schedules and run history"
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = palette.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            PlannerIconAction(
                painter = R.drawable.ic_studio_overview,
                contentDescription = "How routines work",
                onClick = { showingHelp = true },
                glyph = 20.dp,
            )
            PlannerIconAction(
                icon = Icons.Filled.Add,
                contentDescription = "New routine",
                onClick = { editor = RoutineEditorTarget.new(botId) },
                glyph = 22.dp,
            )
        }

        SettingsStudioSegment(
            options = listOf("Schedule", "History"),
            selectedIndex = tab,
            onSelect = { tab = it },
            modifier = Modifier.padding(start = PlannerGutter, end = PlannerGutter, top = 4.dp, bottom = 8.dp),
        )

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    reload()
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = 88.dp),
            ) {
                if (displayedSnapshot == null) {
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
                                    text = "Loading routines…",
                                    fontSize = 14.sp,
                                    color = palette.sub,
                                )
                            }
                        } else {
                            RoutinesLoadNotice(stale = false, offline = offlineNote, onRetry = retry)
                        }
                    }
                    return@LazyColumn
                }

                if (tab == 0) {
                    if (routines.isEmpty()) {
                        item(key = "routines-empty") {
                            SectionNote(
                                title = RoutineRules.NO_ROUTINES_TITLE,
                                description = RoutineRules.NO_ROUTINES_DESCRIPTION,
                            )
                        }
                    } else {
                        item(key = "routines-header") { RoutineScheduleHead() }
                        itemsIndexed(routines, key = { _, routine -> routine.id }) { index, routine ->
                            Column {
                                if (index > 0) {
                                    HorizontalDivider(
                                        color = palette.line,
                                        modifier = Modifier.padding(
                                            start = PlannerGutter + 52.dp,
                                            end = PlannerGutter,
                                        ),
                                    )
                                }
                                RoutineRow(
                                    routine = routine,
                                    bot = state.bot(routine.botId),
                                    showBot = botId == null,
                                    actionsEnabled = pending == null,
                                    progress = pending?.takeIf {
                                        it.routineId == routine.id && it.action != RoutineAction.DELETE
                                    }?.label,
                                    error = rowError?.takeIf { it.first == routine.id }?.second,
                                    onEdit = { editor = RoutineEditorTarget.edit(routine) },
                                    onRunNow = { request(routine, RoutineAction.RUN) },
                                    onToggle = { request(routine, RoutineAction.TOGGLE) },
                                    onDelete = {
                                        deleteError = null
                                        deleting = routine
                                    },
                                )
                            }
                        }
                    }
                } else {
                    item(key = "history-filter") {
                        RoutineHistoryFilter(
                            options = filterOptions,
                            selectedId = activeFilterId,
                            onSelect = { filterRoutineId = it },
                        )
                    }
                    if (receipts.isEmpty()) {
                        item(key = "receipts-empty") {
                            SectionNote(
                                title = "No recent runs",
                                description = if (scopedRuns.isEmpty()) {
                                    RoutineRules.NO_RECEIPTS
                                } else {
                                    "This routine has no runs in the loaded history."
                                },
                            )
                        }
                    }
                    items(receipts, key = { it.id }) { run ->
                        RoutineRunRow(
                            run = run,
                            bot = state.bot(run.botId),
                            onOpenTask = { target ->
                                scope.launch {
                                    // The same resolver a notification tap uses: it
                                    // hydrates when needed and switches the bot to
                                    // the task the run created.
                                    session.openNotification(target)?.let(onOpenChat)
                                }
                            },
                        )
                    }
                }

                if (loadFailed && !loading) {
                    item(key = "refresh-error") {
                        RoutinesLoadNotice(stale = true, offline = offlineNote, onRetry = retry)
                    }
                }
            }
        }
    }

    if (showingHelp) {
        AlertDialog(
            onDismissRequest = { showingHelp = false },
            containerColor = palette.canvas,
            titleContentColor = palette.ink,
            textContentColor = palette.sub,
            title = { Text("About routines", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(RoutineRules.HEADER_TASK)
                    Text(RoutineRules.HEADER_ROUTINE)
                    Text(RoutineRules.HEADER_FOOTER)
                    Text("Webhooks", color = palette.ink, fontWeight = FontWeight.SemiBold)
                    Text(RoutineRules.WEBHOOKS_FOOTER)
                }
            },
            confirmButton = {
                TextButton(onClick = { showingHelp = false }) {
                    Text("Done", color = palette.violet, fontWeight = FontWeight.Medium)
                }
            },
        )
    }

    editor?.let { target ->
        // Positional scoping, per routine: `rememberSaveable` inside the sheet is
        // keyed by where it sits in the composition, and this is what makes
        // "where" differ between one routine and the next at the same call site.
        key(target.stateKey) {
            RoutineEditorSheet(
                target = target,
                onSaved = { saved ->
                    scope.launch {
                        loadMutex.withLock {
                            val current = snapshot ?: RoutinesResponse(emptyList(), emptyList())
                            val routines = current.routines.toMutableList()
                            val index = routines.indexOfFirst { it.id == saved.id }
                            if (index < 0) routines.add(saved) else routines[index] = saved
                            snapshot = current.copy(routines = routines)
                            loadSnapshot()
                        }
                    }
                },
                onDismiss = { editor = null },
            )
        }
    }

    deleting?.let { routine ->
        val deletingNow = pending?.action == RoutineAction.DELETE
        val dismiss = {
            if (pending?.action != RoutineAction.DELETE) {
                deleting = null
                deleteError = null
            }
        }
        AlertDialog(
            onDismissRequest = dismiss,
            containerColor = palette.canvas,
            titleContentColor = palette.ink,
            textContentColor = palette.sub,
            title = { Text("Delete routine?", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(routine.name, color = palette.ink, fontWeight = FontWeight.SemiBold)
                    Text(RoutineRules.DELETE_MESSAGE)
                    deleteError?.let {
                        Text(
                            it,
                            color = palette.danger,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !deletingNow,
                    onClick = { request(routine, RoutineAction.DELETE) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.error,
                        contentColor = palette.danger,
                        disabledContainerColor = palette.wash,
                        disabledContentColor = palette.sub,
                    ),
                ) { Text(if (deletingNow) "Deleting…" else "Delete routine") }
            },
            dismissButton = {
                TextButton(enabled = !deletingNow, onClick = dismiss) {
                    Text("Cancel", color = if (deletingNow) palette.sub else palette.violet)
                }
            },
        )
    }
}

private data class PendingRoutineAction(val routineId: String, val action: RoutineAction, val label: String)

private enum class RoutineAction {
    RUN, TOGGLE, DELETE;

    fun progress(routine: Routine): String = when (this) {
        RUN -> "Starting run…"
        TOGGLE -> if (routine.enabled) "Pausing…" else "Resuming…"
        DELETE -> "Deleting…"
    }
}

@Composable
private fun RoutinesLoadNotice(stale: Boolean, offline: String?, onRetry: () -> Unit) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.padding(horizontal = PlannerGutter, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = if (stale) "Couldn’t refresh routines" else "Couldn’t load routines",
            fontSize = 17.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Text(
            text = offline ?: if (stale) "Showing the last loaded routines and receipts." else "Check the connection to your computer and try again.",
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

/**
 * What the editor is editing — `RoutineEditorTarget` in the Swift, which is
 * `@State` and so survives an orientation change without closing the sheet or
 * forgetting what was typed into it.
 *
 * Only [routineId], [enabled] and [initialBotId] are written to saved state. [seed] is the live
 * record and deliberately is not: the form's fields are themselves
 * `rememberSaveable` and keyed to [stateKey], so after a recreation they carry
 * the user's draft, and re-seeding would overwrite it with a stale copy. The key
 * is also what stops one routine's saved draft from being handed to another
 * routine opened later at the same call site.
 */
internal data class RoutineEditorTarget(
    val routineId: String?,
    /** An edit must send the flag back unchanged; a new routine sends none. */
    val enabled: Boolean?,
    val seed: Routine?,
    /** The bot whose settings opened this new routine, preselected in the editor. */
    val initialBotId: String? = null,
) {
    val stateKey: String
        get() = "routine-editor:${routineId ?: "new"}:${initialBotId.orEmpty()}"

    companion object {
        fun new(botId: String? = null): RoutineEditorTarget =
            RoutineEditorTarget(routineId = null, enabled = null, seed = null, initialBotId = botId)

        fun edit(routine: Routine): RoutineEditorTarget =
            RoutineEditorTarget(
                routineId = routine.id,
                enabled = routine.enabled,
                seed = routine,
                initialBotId = routine.botId,
            )

        /**
         * Empty save is the closed sheet; restoring it runs the init instead.
         * [initialBotId] survives so a recreated new-routine sheet keeps its
         * state key and still preselects the bot it came from.
         */
        val Saver: Saver<RoutineEditorTarget?, Any> = listSaver(
            save = { target ->
                if (target == null) {
                    emptyList()
                } else {
                    listOf(
                        target.routineId ?: "",
                        target.enabled?.toString() ?: "",
                        target.initialBotId ?: "",
                    )
                }
            },
            restore = { saved ->
                if (saved.size < 3) {
                    null
                } else {
                    RoutineEditorTarget(
                        routineId = saved[0].ifEmpty { null },
                        enabled = saved[1].toBooleanStrictOrNull(),
                        seed = null,
                        initialBotId = saved[2].ifEmpty { null },
                    )
                }
            },
        )
    }
}

@Composable
private fun RoutineScheduleHead() {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PlannerGutter, end = PlannerGutter, top = 10.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Daily schedule",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.sub,
        )
        Text(
            text = "Next run",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.sub,
        )
    }
}

@Composable
private fun RoutineHistoryFilter(
    options: List<Pair<String, String>>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    val palette = studioPalette()
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selectedId }?.second ?: "All routines"
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = PlannerGutter)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MIN_TOUCH_TARGET)
                .clip(RoundedCornerShape(999.dp))
                .clickable(role = Role.Button) { open = true }
                .semantics { contentDescription = "Filter history by routine: $label" }
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = palette.violet,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = palette.violet,
                modifier = Modifier.size(18.dp),
            )
        }
        CompanionDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = "All routines",
                        fontWeight = if (selectedId == null) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selectedId == null) palette.violet else palette.ink,
                    )
                },
                modifier = Modifier.semantics { contentDescription = "Filter by all routines" },
                onClick = {
                    open = false
                    onSelect(null)
                },
            )
            options.forEach { (id, name) ->
                val selected = id == selectedId
                DropdownMenuItem(
                    text = {
                        Text(
                            text = name,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) palette.violet else palette.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.semantics { contentDescription = "Filter by $name" },
                    onClick = {
                        open = false
                        onSelect(id)
                    },
                )
            }
        }
    }
}

internal data class RoutineNextRun(val time: String, val day: String?, val full: String)

internal fun routineNextRun(
    nextRunAt: Double,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): RoutineNextRun {
    val at = Instant.ofEpochMilli(nextRunAt.toLong()).atZone(zone)
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val day = when {
        at.toLocalDate() == now.toLocalDate() -> null
        at.toLocalDate() == now.toLocalDate().plusDays(1) -> "Tomorrow"
        at.year == now.year -> DateTimeFormatter.ofPattern("MMM d", locale).format(at)
        else -> DateTimeFormatter.ofPattern("MMM d, yyyy", locale).format(at)
    }
    return RoutineNextRun(
        time = DateTimeFormatter.ofPattern("HH:mm", locale).format(at),
        day = day,
        full = RelativeStamp.dateAndTime(nextRunAt, zone, locale, keepTimeTogether = true),
    )
}

@Composable
private fun RoutineNextRunColumn(next: RoutineNextRun) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.semantics { contentDescription = "Next run ${next.full}" },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            text = next.time,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        next.day?.let { day ->
            Text(
                text = day,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                color = palette.sub,
                textAlign = TextAlign.End,
                maxLines = 1,
            )
        }
    }
}

/**
 * One routine.
 *
 * iOS puts Run now / Pause / Resume / Edit / Delete on swipes and repeats every
 * one of them in a context menu. Android has no swipe idiom in a Material list,
 * so the row's overflow carries that same menu, in the same order — the row
 * itself still opens the editor.
 */
@Composable
private fun RoutineRow(
    routine: Routine,
    bot: Bot?,
    showBot: Boolean,
    actionsEnabled: Boolean,
    progress: String?,
    error: String?,
    onEdit: () -> Unit,
    onRunNow: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = studioPalette()
    val now = remember(routine.id, routine.updatedAt) { System.currentTimeMillis().toDouble() }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val canToggle = routine.canToggle(now)
    val badge = RoutineRules.pausedBadge(routine, now)
    val next = remember(routine.id, routine.nextRunAt) {
        routine.nextRunAt
            ?.takeIf { it > 0.0 && it.isFinite() }
            ?.let { routineNextRun(it, now.toLong()) }
    }
    var menuOpen by remember { mutableStateOf(false) }
    val visual = plannerRoutineVisual(routine, missingBot = bot == null)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(enabled = actionsEnabled, role = Role.Button, onClick = onEdit)
            .padding(horizontal = PlannerGutter, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioIconTile(
            icon = visual.icon,
            tone = visual.tone,
            size = 40.dp,
            iconSize = 20.dp,
        )

        val scheduleText = RoutineRules.scheduleSummary(routine.schedule)
        val subtitle = if (showBot) {
            val extraCount = routine.botIds.orEmpty().count { it != routine.botId }
            val owner = (bot?.name ?: RoutineRules.DELETED_AGENT) +
                if (extraCount > 0) " +$extraCount" else ""
            "$owner · $scheduleText"
        } else {
            scheduleText
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = routine.name,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                maxLines = if (largeText) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                color = palette.sub,
                maxLines = if (largeText) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            val feedback = progress ?: error
            if (feedback != null) {
                Text(
                    feedback,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = if (error == null) palette.sub else palette.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }

        when (badge) {
            RoutineRules.PausedBadge.PAUSED -> Row(
                modifier = Modifier.semantics { contentDescription = "Paused" },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_pause_circle),
                    contentDescription = null,
                    tint = palette.amber,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Paused",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.amber,
                    maxLines = 1,
                )
            }
            RoutineRules.PausedBadge.COMPLETED -> Row(
                modifier = Modifier.semantics { contentDescription = "Completed" },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = palette.sub,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = "Completed",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.sub,
                    maxLines = 1,
                )
            }
            null -> next?.let { RoutineNextRunColumn(it) }
        }

        Box {
            PlannerIconAction(
                icon = Icons.Filled.MoreVert,
                contentDescription = "Actions for ${routine.name}",
                enabled = actionsEnabled,
                modifier = Modifier.alpha(if (actionsEnabled) 1f else 0.45f),
                onClick = { menuOpen = true },
                glyph = 20.dp,
                tint = palette.sub,
            )
            CompanionDropdownMenu(expanded = menuOpen && actionsEnabled, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Run now") },
                    onClick = {
                        menuOpen = false
                        onRunNow()
                    },
                )
                if (canToggle) {
                    DropdownMenuItem(
                        text = { Text(if (routine.enabled) "Pause" else "Resume") },
                        onClick = {
                            menuOpen = false
                            onToggle()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Edit") },
                    onClick = {
                        menuOpen = false
                        onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = palette.danger) },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                )
            }
        }
    }
}

/** One run receipt — SwiftUI's `DisclosureGroup`, as a Material expanding row. */
@Composable
private fun RoutineRunRow(
    run: RoutineRun,
    bot: Bot?,
    onOpenTask: (NotificationTarget) -> Unit,
) {
    val palette = studioPalette()
    var expanded by remember(run.id) { mutableStateOf(false) }
    val status = RoutineRules.runStatus(run.status)
    val tone = runStatusTone(status)
    val tint = palette.plannerToneForeground(tone)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val statusLabel = RoutineRules.runStatusLabel(run.status)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MIN_TOUCH_TARGET)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = PlannerGutter, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.plannerToneBackground(tone)),
                contentAlignment = Alignment.Center,
            ) {
                RunStatusIcon(status = status, tint = tint)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = run.routineName,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.ink,
                )
                Text(
                    text = RoutineRules.runSubtitle(run, bot?.name),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = palette.sub,
                )
                if (largeText) {
                    Text(statusLabel, fontSize = 12.sp, color = tint)
                }
            }
            if (!largeText) {
                Text(statusLabel, fontSize = 12.sp, color = tint)
            }
            Icon(
                imageVector = if (expanded) {
                    Icons.Filled.KeyboardArrowUp
                } else {
                    Icons.Filled.KeyboardArrowDown
                },
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = PlannerGutter + 46.dp, end = PlannerGutter, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // `.textSelection(.enabled)` on both, in the Swift: a long answer
                // is meant to be selectable and an error is meant to be copyable.
                // The rows below it are controls and stay unselectable.
                run.output?.takeIf { it.isNotEmpty() }?.let {
                    SelectionContainer { Text(it, fontSize = 14.sp, color = palette.ink) }
                }
                run.error?.takeIf { it.isNotEmpty() }?.let {
                    SelectionContainer {
                        Text(it, fontSize = 14.sp, color = palette.danger)
                    }
                }
                if (run.status == "waiting") {
                    Text(
                        text = RoutineRules.WAITING_ON_YOU,
                        fontSize = 14.sp,
                        color = palette.amber,
                    )
                }
                NotificationTarget.from(run.botId, run.threadId)?.let { target ->
                    ActionRow(
                        text = "Open thread",
                        icon = Icons.AutoMirrored.Filled.ExitToApp,
                        onClick = { onOpenTask(target) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RunStatusIcon(status: RoutineRules.RunStatus, tint: Color) {
    val size = Modifier.size(18.dp)
    when (status) {
        RoutineRules.RunStatus.RUNNING -> Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
        RoutineRules.RunStatus.COMPLETED -> Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
        RoutineRules.RunStatus.WAITING -> Icon(
            painter = painterResource(R.drawable.ic_pan_tool),
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
        RoutineRules.RunStatus.FAILED -> Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
        RoutineRules.RunStatus.CANCELLED -> Icon(
            imageVector = Icons.Filled.Clear,
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
        RoutineRules.RunStatus.PENDING -> Icon(
            painter = painterResource(R.drawable.ic_schedule),
            contentDescription = null,
            tint = tint,
            modifier = size,
        )
    }
}

private fun runStatusTone(status: RoutineRules.RunStatus): StudioTone = when (status) {
    RoutineRules.RunStatus.COMPLETED -> StudioTone.MINT
    RoutineRules.RunStatus.WAITING -> StudioTone.ORANGE
    RoutineRules.RunStatus.FAILED -> StudioTone.PINK
    RoutineRules.RunStatus.RUNNING -> StudioTone.VIOLET
    RoutineRules.RunStatus.CANCELLED -> StudioTone.BLUE
    RoutineRules.RunStatus.PENDING -> StudioTone.BLUE
}

/** What "this stopped and is waiting for you" is painted with. */
internal val attentionTint: Color = Color(MausPalette.argb("orange"))

@Composable
internal fun SectionHeading(text: String, painter: Int? = null) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PlannerGutter, end = PlannerGutter, top = 14.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        painter?.let {
            Icon(
                painter = painterResource(it),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text.uppercase(),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = palette.sub,
        )
    }
}

/** `ContentUnavailableView`, inside a section rather than filling the screen. */
@Composable
private fun SectionNote(title: String, description: String) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PlannerGutter, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Text(
            description,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = palette.sub,
        )
    }
}
