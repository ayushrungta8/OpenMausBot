package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaSources
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaTaskList

private data class AgendaChoiceItem(
    val id: String,
    val label: String,
    val tone: StudioTone,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgendaListsSheet(
    sources: AgendaSources?,
    calendars: List<AgendaCalendar>,
    taskLists: List<AgendaTaskList>,
    selection: AgendaSelection,
    onToggleCalendar: (String) -> Unit,
    onToggleTaskList: (String) -> Unit,
    onConnect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = studioPalette()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val maxHeight = remember(screenHeight) {
        val height = if (screenHeight > 0) screenHeight else 640
        (height * AgendaRules.SHEET_MAX_HEIGHT_FRACTION).dp
    }
    val calendarIds = remember(calendars) { calendars.map { it.id } }
    val taskListIds = remember(taskLists) { taskLists.map { it.id } }
    val calendarItems = remember(calendars, calendarIds) {
        calendars.map { calendar ->
            AgendaChoiceItem(
                id = calendar.id,
                label = AgendaRules.calendarDisplayName(calendar),
                tone = agendaToneFor(calendar.id, calendarIds),
            )
        }
    }
    val taskListItems = remember(taskLists, taskListIds) {
        taskLists.map { taskList ->
            AgendaChoiceItem(
                id = taskList.id,
                label = AgendaRules.taskListDisplayName(taskList),
                tone = agendaToneFor(taskList.id, taskListIds, StudioTone.MINT),
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.canvas,
        contentColor = palette.ink,
    ) {
        StudioTextScale {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .padding(start = PlannerGutter, end = PlannerGutter, bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Calendars and lists",
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.ink,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
                    ) {
                        Text(
                            text = "Done",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.violet,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AgendaChoiceGroup(
                        title = "Calendars",
                        icon = R.drawable.ic_planner_calendar,
                        status = sources?.googlecalendar,
                        items = calendarItems,
                        selectedIds = selection.hiddenCalendarIds,
                        emptyMessage = AgendaRules.NO_CALENDARS_TITLE,
                        connectTitle = "Connect Google Calendar",
                        connectDescription = "See your events here.",
                        connectContentDescription = "Connect Google Calendar",
                        onToggle = onToggleCalendar,
                        onConnect = { onConnect("Google Calendar") },
                    )
                    AgendaChoiceGroup(
                        title = "Task lists",
                        status = sources?.googletasks,
                        items = taskListItems,
                        selectedIds = selection.hiddenTaskListIds,
                        emptyMessage = AgendaRules.NO_TASK_LISTS_TITLE,
                        connectTitle = "Connect Google Tasks",
                        connectDescription = "See your tasks here.",
                        connectContentDescription = "Connect Google Tasks",
                        onToggle = onToggleTaskList,
                        onConnect = { onConnect("Google Tasks") },
                    )
                }
            }
        }
    }
}

@Composable
private fun AgendaChoiceGroup(
    icon: Int? = null,
    title: String,
    status: AgendaSourceStatus?,
    items: List<AgendaChoiceItem>,
    selectedIds: Set<String>,
    emptyMessage: String,
    connectTitle: String,
    connectDescription: String,
    connectContentDescription: String,
    onToggle: (String) -> Unit,
    onConnect: () -> Unit,
) {
    val palette = studioPalette()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.sub,
            modifier = Modifier.padding(start = 4.dp),
        )
        SettingsGroup {
            when {
                status == null -> AgendaSheetMessage("Loading…")
                !AgendaRules.sourceReadable(status) -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = connectTitle,
                                fontSize = 16.sp,
                                lineHeight = 21.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.ink,
                            )
                            Text(
                                text = connectDescription,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                color = palette.sub,
                            )
                        }
                        TextButton(
                            onClick = onConnect,
                            modifier = Modifier
                                .heightIn(min = MIN_TOUCH_TARGET)
                                .semantics { contentDescription = connectContentDescription },
                        ) {
                            Text(
                                text = "Connect",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.violet,
                            )
                        }
                    }
                }
                items.isEmpty() -> AgendaSheetMessage(emptyMessage)
                else -> items.forEachIndexed { index, item ->
                    if (index > 0) SettingsGroupDivider()
                    AgendaChoiceRow(
                        label = item.label,
                        icon = icon,
                        tone = item.tone,
                        selected = item.id !in selectedIds,
                        onToggle = { onToggle(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AgendaSheetMessage(text: String) {
    val palette = studioPalette()
    Text(
        text = text,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        color = palette.sub,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 16.dp),
    )
}

@Composable
private fun AgendaChoiceRow(
    icon: Int?,
    label: String,
    tone: StudioTone,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .toggleable(
                value = selected,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AgendaSourceMark(tone, icon)
        Text(
            text = label,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = palette.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) palette.ink else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (selected) palette.ink else palette.sub.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(7.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = palette.canvas,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
