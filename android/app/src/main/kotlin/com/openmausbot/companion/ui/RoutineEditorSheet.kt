package com.openmausbot.companion.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Instance
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Routine
import com.openmausbot.companion.core.RoutineRunAvailability
import com.openmausbot.companion.core.RoutineRunLocation
import com.openmausbot.companion.core.RoutineSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.launch

private val RoutineFieldShape = RoundedCornerShape(12.dp)

/**
 * Making or editing one routine — the port of `RoutineEditorView` in
 * `ios/App/TasksRoutinesView.swift`.
 *
 * Every field is `rememberSaveable`, so an orientation change neither closes the
 * sheet nor discards the draft — the same thing SwiftUI view state gives the
 * Swift for free. The caller composes this under `key(target.stateKey)`, which
 * is what scopes those saved fields to one routine: a different routine opened
 * later at the same call site gets its own slots rather than inheriting a draft.
 *
 * The work, the agent, how long it may take, where it runs, and when. Cloud VM
 * is offered only when the paired computer reports both a Box credential and an
 * available Box agent, and an existing cloud routine keeps that choice while its
 * VM is unavailable rather than being silently moved back to the computer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutineEditorSheet(
    target: RoutineEditorTarget,
    canWrite: Boolean,
    onSaved: (Routine) -> Unit,
    onDismiss: () -> Unit,
) {
    val session = LocalCompanion.current.session
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val scope = rememberCoroutineScope()

    val opened = remember { target }
    val seed = opened.seed
    val zone = remember { ZoneId.systemDefault() }
    val palette = studioPalette()

    var name by rememberSaveable { mutableStateOf(seed?.name ?: "") }
    var prompt by rememberSaveable { mutableStateOf(seed?.prompt ?: "") }
    var pushLine by rememberSaveable { mutableStateOf(seed?.pushLine.orEmpty()) }
    var sameConversation by rememberSaveable { mutableStateOf(seed?.sameConversation ?: true) }
    var modelParts by rememberSaveable {
        mutableStateOf(seed?.modelSelection?.let { arrayListOf(it.instanceId, it.model, it.effort.orEmpty()) })
    }
    val modelSelection = modelParts?.let { ModelSelection(it[0], it[1], it[2].ifEmpty { null }) }
    val originalAdditionalBots = seed?.botIds.orEmpty().filter { it != seed?.botId }
    val seededBotId = opened.initialBotId?.takeIf { id -> state.bots.any { it.id == id && it.hidden != true } }
    var agent by rememberSaveable(stateSaver = AgentChoiceSaver) {
        mutableStateOf(
            AgentChoice(
                seed?.botId ?: seededBotId.orEmpty(),
                additionalBots = originalAdditionalBots,
            ),
        )
    }
    var runOn by rememberSaveable(stateSaver = RunLocationSaver) {
        mutableStateOf(seed?.runLocation ?: RoutineRunLocation.MAUS)
    }
    var kind by rememberSaveable(stateSaver = ScheduleKindSaver) {
        mutableStateOf(seed?.schedule?.type ?: RoutineSchedule.Kind.DAILY)
    }
    var once by rememberSaveable(stateSaver = OnceDraftSaver) {
        mutableStateOf(
            OnceDraft(
                seed?.schedule?.at?.toLong()
                    ?: (System.currentTimeMillis() + RoutineRules.ONCE_DEFAULT_OFFSET_MILLIS),
            ),
        )
    }
    var dailyMinuteOfDay by rememberSaveable {
        val start = RoutineRules.parseTime(seed?.schedule?.time, LocalTime.now(zone))
        mutableIntStateOf(start.hour * 60 + start.minute)
    }
    var weekdays by rememberSaveable(stateSaver = WeekdaysSaver) {
        mutableStateOf(seed?.schedule?.weekdays?.toSet() ?: RoutineRules.DEFAULT_WEEKDAYS)
    }
    var intervalMinutesText by rememberSaveable {
        mutableStateOf(
            (seed?.schedule?.everyMinutes ?: RoutineRules.DEFAULT_INTERVAL).toString(),
        )
    }
    var intervalUsesCustom by rememberSaveable {
        mutableStateOf(
            seed?.schedule?.everyMinutes?.let { it !in RoutineRules.INTERVAL_PRESETS } ?: false,
        )
    }
    var customIntervalEdited by rememberSaveable { mutableStateOf(false) }
    var intervalMenuExpanded by remember { mutableStateOf(false) }
    var intervalAnchor by rememberSaveable(stateSaver = OnceDraftSaver) {
        mutableStateOf(
            OnceDraft(
                seed?.schedule?.anchorAt
                    ?: RoutineRules.defaultIntervalAnchor(
                        nowMillis = System.currentTimeMillis(),
                        everyMinutes = seed?.schedule?.everyMinutes ?: RoutineRules.DEFAULT_INTERVAL,
                    ),
            ),
        )
    }
    val legacyDurationMinutes = seed?.durationMinutes ?: RoutineRules.LEGACY_DURATION_MINUTES
    var timeoutMinutes by rememberSaveable { mutableStateOf(seed?.timeoutMinutes) }
    var newIntervalTimeoutApplied by rememberSaveable { mutableStateOf(seed != null) }
    var optionalExpanded by rememberSaveable {
        mutableStateOf(
            originalAdditionalBots.isNotEmpty() ||
                seed?.runLocation == RoutineRunLocation.CLOUD ||
                !seed?.pushLine.isNullOrEmpty() ||
                seed?.timeoutMinutes != null ||
                seed?.sameConversation == false,
        )
    }
    var saving by remember { mutableStateOf(false) }
    var saveError by rememberSaveable { mutableStateOf<String?>(null) }
    var availability by remember { mutableStateOf<RoutineRunAvailability?>(null) }
    var availabilityLoaded by remember { mutableStateOf(false) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var instances by remember { mutableStateOf<List<Instance>?>(null) }

    val bots = remember(state) { state.bots.filter { it.hidden != true } }
    val computerName = connection?.name?.trim()?.takeIf { it.isNotEmpty() }

    // `onAppear`, not a subscription: the first agent is a default applied once.
    // The effect itself re-runs after an Activity recreation, so what makes it a
    // once is [AgentChoice.applied], which is saved — a later fleet frame and a
    // restored form both leave a deliberate "Choose an agent" alone.
    LaunchedEffect(Unit) {
        val botsNow = session.state.value.bots
        val seeded = opened.initialBotId?.takeIf { id -> botsNow.any { it.id == id && it.hidden != true } }
        agent = agent.withDefault(seeded ?: botsNow.firstOrNull { it.hidden != true }?.id)
    }
    LaunchedEffect(Unit) {
        availability = session.loadRoutineRunAvailability()
        availabilityLoaded = true
    }

    val cloudSelectable = RoutineRules.cloudSelectable(availability, runOn)
    val intervalMinutes = RoutineRules.intervalMinutes(intervalMinutesText)
    val canKeepConversation = (kind == RoutineSchedule.Kind.DAILY || kind == RoutineSchedule.Kind.INTERVAL) &&
        agent.additionalBots.isEmpty() && (seed == null ||
            (seed.target == "bot" && !seed.useLentComputer && seed.deliver == null))
    val canEditPushLine = seed?.deliver != "brief"
    val modelBot = bots.firstOrNull { it.id == agent.botId }
        ?.takeIf { agent.additionalBots.isEmpty() && (seed == null || seed.target == "bot") }
    LaunchedEffect(session, modelBot?.id) {
        if (modelBot != null) instances = session.modelInstances()
    }
    val canSave = canWrite && RoutineRules.canSave(
        saving = saving,
        kind = kind,
        name = name,
        prompt = prompt,
        botId = agent.botId,
        weekdays = weekdays,
        everyMinutes = intervalMinutes,
    )

    val dismiss = { if (!saving) onDismiss() }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { value: SheetValue -> value != SheetValue.Hidden || !saving } },
    )
    StudioBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !saving,
    ) {
        val focus = LocalFocusManager.current
        Text(
            text = if (opened.routineId == null) "New routine" else "Edit routine",
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            color = palette.ink,
            modifier = Modifier.padding(start = PlannerGutter, end = PlannerGutter, bottom = 14.dp),
        )
        Column(
            modifier = Modifier.weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlannerFormSection(header = null) {
                OutlinedTextField(
                    colors = plannerOutlinedFieldColors(),
                    shape = RoutineFieldShape,
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Routine name") },
                    enabled = !saving,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                AgentPicker(
                    bots = bots,
                    selected = agent.botId,
                    enabled = !saving,
                    onSelect = {
                        if (seed == null && it != agent.botId) modelParts = null
                        agent = agent.choose(it)
                    },
                )

                OutlinedTextField(
                    colors = plannerOutlinedFieldColors(),
                    shape = RoutineFieldShape,
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Instructions") },
                    placeholder = { Text("What should the bot do?") },
                    enabled = !saving,
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (modelBot != null) {
                    RoutineModelFields(
                        botDefault = modelBot.modelSelection,
                        value = modelSelection,
                        instances = instances.orEmpty(),
                        enabled = !saving,
                        botName = modelBot.name,
                    ) { selection ->
                        modelParts = selection?.let { arrayListOf(it.instanceId, it.model, it.effort.orEmpty()) }
                    }
                }
            }

            PlannerFormSection(
                header = "Schedule",
                footer = if (kind == RoutineSchedule.Kind.INTERVAL) {
                    RoutineRules.INTERVAL_SCHEDULE_FOOTER
                } else {
                    RoutineRules.SCHEDULE_FOOTER
                },
            ) {
                if (kind == RoutineSchedule.Kind.UNKNOWN || kind == RoutineSchedule.Kind.CRON) {
                    RadioRow(
                        label = if (kind == RoutineSchedule.Kind.CRON && seed != null) {
                            RoutineRules.scheduleSummary(seed.schedule, zone)
                        } else {
                            "Newer schedule"
                        },
                        selected = true,
                        enabled = false,
                        onSelect = {},
                    )
                }
                RadioRow(
                    label = "One time",
                    enabled = !saving,
                    selected = kind == RoutineSchedule.Kind.ONCE,
                    onSelect = { kind = RoutineSchedule.Kind.ONCE },
                )
                RadioRow(
                    label = "Selected days",
                    enabled = !saving,
                    selected = kind == RoutineSchedule.Kind.DAILY,
                    onSelect = { kind = RoutineSchedule.Kind.DAILY },
                )
                RadioRow(
                    label = "Every X minutes",
                    enabled = !saving,
                    selected = kind == RoutineSchedule.Kind.INTERVAL,
                    onSelect = {
                        kind = RoutineSchedule.Kind.INTERVAL
                        timeoutMinutes = RoutineRules.intervalTimeoutOnFirstSelection(
                            current = timeoutMinutes,
                            defaultAlreadyApplied = newIntervalTimeoutApplied,
                        )
                        newIntervalTimeoutApplied = true
                    },
                )

                when (kind) {
                    RoutineSchedule.Kind.ONCE -> {
                        ValueRow(
                            label = "Run",
                            enabled = !saving,
                            value = RelativeStamp.dateAndTime(once.millis.toDouble(), zone, keepTimeTogether = true),
                            onClick = { pickingDate = true },
                        )
                    }
                    RoutineSchedule.Kind.DAILY -> {
                        ValueRow(
                            label = "Time",
                            enabled = !saving,
                            value = RoutineRules.timeText(
                                dailyMinuteOfDay / 60,
                                dailyMinuteOfDay % 60,
                            ),
                            onClick = { pickingTime = true },
                        )
                        WeekdayPicker(
                            weekdays = weekdays,
                            enabled = !saving,
                            onToggle = { day, on ->
                                weekdays = if (on) weekdays + day else weekdays - day
                            },
                        )
                    }
                    RoutineSchedule.Kind.INTERVAL -> {
                        ValueRow(
                            label = "Repeat every",
                            enabled = !saving,
                            value = if (intervalUsesCustom) "Custom" else "$intervalMinutesText minutes",
                            modifier = Modifier.semantics {
                                contentDescription = if (intervalUsesCustom) {
                                    "Choose a custom repeat interval"
                                } else {
                                    "Repeat interval, $intervalMinutesText minutes"
                                }
                            },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = intervalMenuExpanded)
                            },
                            onClick = { intervalMenuExpanded = true },
                            valueMenu = {
                                CompanionDropdownMenu(
                                    expanded = intervalMenuExpanded && !saving,
                                    onDismissRequest = { intervalMenuExpanded = false },
                                    offset = DpOffset((-16).dp, 0.dp),
                                ) {
                                    RoutineRules.INTERVAL_PRESETS.forEach { minutes ->
                                        val isSelected = !intervalUsesCustom && intervalMinutes == minutes
                                        DropdownMenuItem(
                                            text = { Text("$minutes minutes") },
                                            modifier = Modifier.semantics { selected = isSelected },
                                            trailingIcon = if (isSelected) {
                                                { Icon(Icons.Filled.Check, contentDescription = null) }
                                            } else {
                                                null
                                            },
                                            onClick = {
                                                intervalMenuExpanded = false
                                                intervalUsesCustom = false
                                                intervalMinutesText = minutes.toString()
                                            },
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Custom") },
                                        modifier = Modifier.semantics { selected = intervalUsesCustom },
                                        trailingIcon = if (intervalUsesCustom) {
                                            { Icon(Icons.Filled.Check, contentDescription = null) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            intervalMenuExpanded = false
                                            if (!intervalUsesCustom) {
                                                intervalMinutesText = ""
                                                customIntervalEdited = false
                                            }
                                            intervalUsesCustom = true
                                        },
                                    )
                                }
                            },
                        )
                        if (intervalUsesCustom) {
                            val invalidCustomInterval = customIntervalEdited && intervalMinutes == null
                            OutlinedTextField(
                                colors = plannerOutlinedFieldColors(),
                                shape = RoutineFieldShape,
                                value = intervalMinutesText,
                                onValueChange = { value ->
                                    if (value.length <= 4 && value.all(Char::isDigit)) {
                                        intervalMinutesText = value
                                        customIntervalEdited = true
                                    }
                                },
                                label = { Text("Custom interval") },
                                enabled = !saving,
                                suffix = { Text("minutes") },
                                supportingText = {
                                    Text(
                                        if (invalidCustomInterval) "Enter a value from 5 to 1,440 minutes"
                                        else "From 5 minutes to 24 hours",
                                    )
                                },
                                isError = invalidCustomInterval,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ValueRow(
                            label = "Starts",
                            enabled = !saving,
                            value = RelativeStamp.dateAndTime(intervalAnchor.millis.toDouble(), zone, keepTimeTogether = true),
                            modifier = Modifier.semantics {
                                contentDescription = "Change when the interval starts"
                            },
                            onClick = { pickingDate = true },
                        )
                    }
                    RoutineSchedule.Kind.CRON -> IconNote(
                        text = RoutineRules.CRON_SCHEDULE_NOTE,
                        icon = Icons.Filled.Warning,
                    )
                    RoutineSchedule.Kind.UNKNOWN -> IconNote(
                        text = RoutineRules.UNKNOWN_SCHEDULE_NOTE,
                        icon = Icons.Filled.Warning,
                    )
                }
            }

            PlannerFormSection(
                header = null,
                footer = if (optionalExpanded) {
                    "Optional. The timeout only stops a stuck run; it does not change how often the routine starts."
                } else {
                    null
                },
            ) {
                ValueRow(
                    label = "Optional settings",
                    enabled = !saving,
                    value = if (optionalExpanded) {
                        "Hide"
                    } else {
                        buildList {
                            add(
                                if (runOn == RoutineRunLocation.CLOUD) {
                                    RoutineRules.locationLabel(RoutineRunLocation.CLOUD)
                                } else {
                                    RoutineRules.locationLabel(RoutineRunLocation.MAUS, computerName)
                                },
                            )
                            val extra = agent.additionalBots.size
                            if (extra > 0) add("+$extra ${if (extra == 1) "bot" else "bots"}")
                            timeoutMinutes?.let { add("$it min limit") }
                        }.joinToString(" · ")
                    },
                    onClick = { optionalExpanded = !optionalExpanded },
                )
                if (optionalExpanded) {
                    Text(
                        text = "Where it runs",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.sub,
                    )
                    RadioRow(
                        label = RoutineRules.locationLabel(RoutineRunLocation.MAUS, computerName),
                        painter = R.drawable.ic_display,
                        selected = runOn == RoutineRunLocation.MAUS,
                        enabled = !saving,
                        onSelect = { runOn = RoutineRunLocation.MAUS },
                    )
                    RadioRow(
                        label = RoutineRules.locationLabel(RoutineRunLocation.CLOUD),
                        painter = R.drawable.ic_cloud,
                        selected = runOn == RoutineRunLocation.CLOUD,
                        enabled = cloudSelectable && !saving,
                        onSelect = { runOn = RoutineRunLocation.CLOUD },
                    )
                    if (!availabilityLoaded) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(RoutineRules.CHECKING_CLOUD, fontSize = 13.sp, color = secondaryTint)
                        }
                    } else if (availability == null) {
                        IconNote(
                            text = RoutineRules.CLOUD_STATUS_UNAVAILABLE,
                            icon = Icons.Filled.Warning,
                        )
                    }
                    Text(
                        text = RoutineRules.locationFooter(runOn, availability),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = secondaryTint,
                    )

                    if (seed?.allowsSeveralBots != false && (bots.size > 1 || agent.additionalBots.isNotEmpty())) {
                        Text(
                            text = "Also run for other bots",
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.sub,
                        )
                        val botNames = bots.associate { it.id to it.name }
                        val choices = (botNames.keys + agent.additionalBots) - agent.botId
                        choices.forEach { id ->
                            val checked = id in agent.additionalBots
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET)
                                    .toggleable(
                                        value = checked,
                                        enabled = !saving && (checked || agent.additionalBots.size < 9),
                                        role = Role.Checkbox,
                                        onValueChange = { agent = agent.toggleAdditional(id) },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Checkbox(checked = checked, onCheckedChange = null)
                                Text(botNames[id] ?: RoutineRules.DELETED_AGENT)
                            }
                        }
                    }

                    TimeoutPicker(value = timeoutMinutes, enabled = !saving, onSelect = { timeoutMinutes = it })
                    if (canKeepConversation) {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET)
                                .toggleable(sameConversation, enabled = !saving, role = Role.Checkbox) {
                                    sameConversation = it
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = sameConversation, onCheckedChange = null)
                            Text("Keep one conversation")
                        }
                    }
                    if (canEditPushLine) {
                        OutlinedTextField(
                            colors = plannerOutlinedFieldColors(),
                            shape = RoutineFieldShape,
                            value = pushLine,
                            onValueChange = { text ->
                                val end = text.offsetByCodePoints(
                                    0, minOf(text.codePointCount(0, text.length), RoutineRules.PUSH_LINE_LIMIT),
                                )
                                pushLine = text.substring(0, end)
                            },
                            label = { Text("Words for the phone alert") },
                            supportingText = { Text("This line can appear on the lock screen.") },
                            enabled = !saving,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = palette.line)
        saveError?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = palette.danger,
                modifier = Modifier.padding(start = PlannerGutter, end = PlannerGutter, top = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = dismiss, enabled = !saving) {
                Text("Cancel", color = if (saving) palette.sub else palette.violet)
            }
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.ink,
                    contentColor = palette.canvas,
                    disabledContainerColor = palette.wash,
                    disabledContentColor = palette.sub,
                ),
                onClick = {
                    if (canSave && !saving) {
                        val schedule = RoutineRules.schedule(
                            kind = kind,
                            onceAtMillis = if (kind == RoutineSchedule.Kind.INTERVAL) {
                                intervalAnchor.millis.toDouble()
                            } else {
                                once.millis.toDouble()
                            },
                            hour = dailyMinuteOfDay / 60,
                            minute = dailyMinuteOfDay % 60,
                            weekdays = weekdays,
                            everyMinutes = intervalMinutes ?: RoutineRules.DEFAULT_INTERVAL,
                        )
                        val input = RoutineRules.input(
                            name = name,
                            prompt = prompt,
                            botId = agent.botId,
                            runOn = runOn,
                            enabled = opened.enabled,
                            schedule = schedule,
                            durationMinutes = legacyDurationMinutes,
                            timeoutMinutes = timeoutMinutes,
                            botIds = if (agent.additionalBots == originalAdditionalBots) null
                                else if (agent.additionalBots.isEmpty()) emptyList()
                                else listOf(agent.botId) + agent.additionalBots,
                            sameConversation = when {
                                canKeepConversation -> sameConversation
                                seed?.sameConversation == true &&
                                    (kind == RoutineSchedule.Kind.ONCE || agent.additionalBots.isNotEmpty()) -> false
                                else -> null
                            },
                            pushLine = pushLine.takeIf { canEditPushLine && it != seed?.pushLine.orEmpty() },
                            modelSelection = modelSelection.takeIf { modelBot != null && it != seed?.modelSelection },
                            clearModelSelection = modelBot != null && modelSelection == null && seed?.modelSelection != null,
                        )
                        saving = true
                        saveError = null
                        intervalMenuExpanded = false
                        focus.clearFocus()
                        scope.launch {
                            try {
                                val saved = session.saveRoutine(input, opened.routineId) { error ->
                                    saveError = writeFailureText(error, "Couldn’t save the routine. Try again.")
                                }
                                if (saved != null) {
                                    onSaved(saved)
                                    onDismiss()
                                } else if (saveError == null) {
                                    saveError = "Couldn’t save the routine. Check the connection and try again."
                                }
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
                enabled = canSave,
            ) {
                Text(if (saving) "Saving…" else "Save")
            }
        }
    }

    if (pickingDate) {
        val editingIntervalAnchor = kind == RoutineSchedule.Kind.INTERVAL
        val draft = if (editingIntervalAnchor) intervalAnchor else once
        val today = remember { LocalDate.now(zone) }
        val opensOn = remember(draft) { draft.date(zone) }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = opensOn
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli(),
            selectableDates = remember(today, editingIntervalAnchor) {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                        editingIntervalAnchor || !Instant.ofEpochMilli(utcTimeMillis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                            .isBefore(today)

                    override fun isSelectableYear(year: Int): Boolean =
                        editingIntervalAnchor || year >= today.year
                }
            },
        )
        DatePickerDialog(
            // Dismissing by scrim or back is a cancel: the staged half goes,
            // the committed instant does not.
            onDismissRequest = {
                pickingDate = false
                if (editingIntervalAnchor) {
                    intervalAnchor = intervalAnchor.discard()
                } else {
                    once = once.discard()
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val picked = datePickerState.selectedDateMillis
                        // Staged, not written. `Date()...` bounds the instant the
                        // user confirms, and they have not confirmed one yet.
                        if (picked != null) {
                            val date = Instant.ofEpochMilli(picked)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            if (editingIntervalAnchor) {
                                intervalAnchor = intervalAnchor.stage(date)
                            } else {
                                once = once.stage(date)
                            }
                        }
                        pickingDate = false
                        // The instant is a day and a time; Material picks them in
                        // two dialogs, so the time follows the day.
                        pickingTime = true
                    },
                ) { Text("Next") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pickingDate = false
                        if (editingIntervalAnchor) {
                            intervalAnchor = intervalAnchor.discard()
                        } else {
                            once = once.discard()
                        }
                    },
                ) { Text("Cancel") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (pickingTime) {
        val editingIntervalAnchor = kind == RoutineSchedule.Kind.INTERVAL
        val draft = if (editingIntervalAnchor) intervalAnchor else once
        val bounded = kind == RoutineSchedule.Kind.ONCE
        val day = remember(draft) { draft.date(zone) }
        val start = remember(bounded, draft, dailyMinuteOfDay) {
            if (bounded) {
                RoutineRules.onceTimeStart(
                    date = day,
                    time = draft.time(zone),
                    now = Instant.now(),
                    zone = zone,
                )
            } else if (editingIntervalAnchor) {
                draft.time(zone)
            } else {
                LocalTime.of(dailyMinuteOfDay / 60, dailyMinuteOfDay % 60)
            }
        }
        val timeState = rememberTimePickerState(
            initialHour = start.hour,
            initialMinute = start.minute,
            is24Hour = DateFormat.is24HourFormat(LocalContext.current),
        )
        val cancel = {
            pickingTime = false
            if (editingIntervalAnchor) {
                intervalAnchor = intervalAnchor.discard()
            } else {
                once = once.discard()
            }
        }
        // The Material dialog rather than an AlertDialog with a TimePicker in
        // its text slot: the clock face is wider than a platform-default alert,
        // which would clip it on a narrow phone.
        TimePickerDialog(
            onDismissRequest = cancel,
            confirmButton = {
                // The rest of `in: Date()...`. The candidate instant is compared
                // against a clock read on each move of the hands, so a minute
                // that passes while the dialog is open stops being selectable —
                // as it would on a bounded picker. Nothing gates Save.
                val selectable = !bounded || RoutineRules.onceInstantSelectable(
                    date = day,
                    hour = timeState.hour,
                    minute = timeState.minute,
                    now = Instant.now(),
                    zone = zone,
                )
                TextButton(
                    enabled = selectable,
                    onClick = {
                        pickingTime = false
                        if (editingIntervalAnchor) {
                            intervalAnchor = intervalAnchor.confirm(
                                timeState.hour,
                                timeState.minute,
                                zone,
                            )
                        } else if (bounded) {
                            once = once.confirm(timeState.hour, timeState.minute, zone)
                        } else {
                            // "Selected days" never opens the date dialog, so
                            // there is no staged day; dropping one is only
                            // insurance against leaving a half-choice behind.
                            once = once.discard()
                            dailyMinuteOfDay = timeState.hour * 60 + timeState.minute
                        }
                    },
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = cancel) { Text("Cancel") }
            },
            title = {
                Text(
                    when (kind) {
                        RoutineSchedule.Kind.INTERVAL -> "Alignment time"
                        RoutineSchedule.Kind.ONCE -> "Run"
                        else -> "Time"
                    },
                )
            },
        ) {
            TimePicker(state = timeState)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeoutPicker(value: Int?, enabled: Boolean, onSelect: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
                    colors = plannerOutlinedFieldColors(),
                    shape = RoutineFieldShape,
            value = value?.let { "$it minutes" } ?: "No limit",
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text("Stop if still running after") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .fillMaxWidth()
                .semantics { contentDescription = "Routine timeout" },
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("No limit") },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            RoutineRules.TIMEOUT_OPTIONS.forEach { minutes ->
                DropdownMenuItem(
                    text = { Text("$minutes minutes") },
                    onClick = {
                        expanded = false
                        onSelect(minutes)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentPicker(
    bots: List<com.openmausbot.companion.core.Bot>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val canChoose = enabled && bots.isNotEmpty()
    val label = bots.firstOrNull { it.id == selected }?.name ?: "Choose a bot"
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (canChoose) expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
                    colors = plannerOutlinedFieldColors(),
                    shape = RoutineFieldShape,
            value = label,
            enabled = canChoose,
            singleLine = true,
            onValueChange = {},
            readOnly = true,
            label = { Text("Bot") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = canChoose)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Choose a bot") },
                modifier = Modifier.semantics { this.selected = selected.isEmpty() },
                onClick = {
                    expanded = false
                    onSelect("")
                },
            )
            bots.forEach { bot ->
                val isSelected = bot.id == selected
                DropdownMenuItem(
                    text = { Text(bot.name) },
                    modifier = Modifier.semantics { this.selected = isSelected },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(bot.id)
                    },
                )
            }
        }
    }
}

/** A `Picker(.inline)` row: one choice of several, hit at 48 dp. */
@Composable
private fun RadioRow(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    painter: Int? = null,
    onSelect: () -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(
                selectedColor = palette.violet,
                unselectedColor = palette.sub,
                disabledSelectedColor = palette.sub.copy(alpha = 0.45f),
                disabledUnselectedColor = palette.sub.copy(alpha = 0.35f),
            ),
        )
        painter?.let {
            Icon(
                painter = painterResource(it),
                contentDescription = null,
                tint = if (enabled) palette.sub else palette.sub.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = label,
            fontSize = 15.sp,
            color = if (enabled) palette.ink else palette.sub.copy(alpha = 0.5f),
        )
    }
}

/** A labeled value that opens a picker. Long values can move below the label. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    trailingIcon: @Composable (() -> Unit)? = null,
    valueMenu: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val palette = studioPalette()
        Text(label, fontSize = 15.sp, color = palette.sub, modifier = Modifier.padding(end = 12.dp))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value, fontSize = 15.sp, color = palette.violet)
                trailingIcon?.invoke()
            }
            valueMenu?.invoke()
        }
    }
}

/** Keep the wire's Sunday-first order at every width. */
@Composable
private fun WeekdayPicker(weekdays: Set<Int>, enabled: Boolean, onToggle: (Int, Boolean) -> Unit) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val comfortableWidth = if (largeText) 60.dp else MIN_TOUCH_TARGET
        val columns = when {
            maxWidth >= comfortableWidth * 7 -> 7
            maxWidth >= comfortableWidth * 4 -> 4
            maxWidth >= comfortableWidth * 3 -> 3
            else -> 2
        }
        Column {
            RoutineRules.DAY_NAMES.indices.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { day ->
                        DayToggle(
                            name = RoutineRules.DAY_NAMES[day],
                            on = day in weekdays,
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                            onToggle = { onToggle(day, it) },
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun DayToggle(
    name: String,
    on: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onToggle: (Boolean) -> Unit,
) {
    val palette = studioPalette()
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier.heightIn(min = MIN_TOUCH_TARGET)
            .clip(shape)
            .toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
            .semantics { contentDescription = name }
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)
                .background(
                    when {
                        !enabled -> palette.wash.copy(alpha = 0.5f)
                        on -> palette.ink
                        else -> palette.wash
                    },
                    shape,
                )
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.take(3),
                modifier = Modifier.clearAndSetSemantics {},
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    !enabled -> palette.sub.copy(alpha = 0.5f)
                    on -> palette.canvas
                    else -> palette.sub
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * The staged half travels too: rotating with the time dialog open must not
 * forget which day it is bounding.
 */
private val OnceDraftSaver = listSaver<OnceDraft, String>(
    save = { listOf(it.millis.toString(), it.stagedDate?.toEpochDay()?.toString() ?: "") },
    restore = {
        OnceDraft(
            millis = it[0].toLong(),
            stagedDate = it[1].toLongOrNull()?.let(LocalDate::ofEpochDay),
        )
    },
)

/**
 * Internal rather than private so the test can round-trip the very saver the
 * sheet uses: "survives a recreation" is a claim about this representation.
 */
internal val AgentChoiceSaver = listSaver<AgentChoice, String>(
    save = { listOf(it.botId, it.applied.toString()) + it.additionalBots },
    restore = { AgentChoice(botId = it[0], applied = it[1].toBooleanStrict(), additionalBots = it.drop(2)) },
)

private val WeekdaysSaver = listSaver<Set<Int>, Int>(
    save = { it.sorted() },
    restore = { it.toSet() },
)

private val RunLocationSaver = listSaver<RoutineRunLocation, String>(
    save = { listOf(it.wireValue) },
    restore = {
        RoutineRunLocation.entries.firstOrNull { entry -> entry.wireValue == it.first() }
            ?: RoutineRunLocation.MAUS
    },
)

private val ScheduleKindSaver = listSaver<RoutineSchedule.Kind, String>(
    save = { listOf(it.name) },
    restore = { RoutineSchedule.Kind.valueOf(it.first()) },
)
