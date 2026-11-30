package com.openmausbot.companion.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.CompanionState
import com.openmausbot.companion.core.Room
import kotlinx.coroutines.launch

/**
 * Make a room from the phone — the port of `ios/App/NewGroupSheet.swift`.
 *
 * A name, and which bots are in it. The harness names it after the first member
 * if the name is left blank, which is what the desktop's dialog does too — one
 * rule, two screens. That rule lives in `:core`'s `Client.createRoom`, which
 * drops a blank name from the body; this screen hands the field over as typed and
 * does not second-guess it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewGroupSheet(onCreated: (Room) -> Unit, onDismiss: () -> Unit) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val state by session.state.collectAsState()
    val focus = LocalFocusManager.current

    var name by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(emptySet<String>()) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val bots = remember(state) { NewGroupRules.selectable(state) }
    // Keep the original picks, but only submit and count bots still in the fleet.
    val availableMembers = NewGroupRules.members(bots, members)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = remember { { value: SheetValue -> value != SheetValue.Hidden || !creating } },
    )
    val dismiss = { if (!creating) onDismiss() }

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState, sheetGesturesEnabled = !creating) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CreationSheetTitle("New group")
            OutlinedTextField(
                value = name,
                onValueChange = { newName ->
                    name = newName
                    error = null
                },
                label = { Text("Group name (optional)") },
                supportingText = { Text("Leave blank for an automatic name.") },
                shape = SettingsFieldShape,
                enabled = !creating,
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )
            BotPickerHeading(availableMembers.size, bots.isNotEmpty())
            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                items(bots, key = { it.id }) { bot ->
                    BotPickRow(
                        bot = bot,
                        selected = bot.id in members,
                        enabled = !creating,
                        onToggle = {
                            members = if (bot.id in members) members - bot.id else members + bot.id
                            error = null
                            haptics.play(TactileAction.TOGGLE_GROUP_MEMBER)
                        },
                    )
                }
            }
            CreationSheetActions(
                dismissLabel = "Cancel",
                submitLabel = if (creating) "Creating…" else "Create",
                busy = creating,
                submitEnabled = NewGroupRules.canCreate(availableMembers, creating),
                error = error,
                onDismiss = dismiss,
                onSubmit = {
                    val ordered = NewGroupRules.members(NewGroupRules.selectable(session.state.value), members)
                    if (NewGroupRules.canCreate(ordered, creating)) {
                        creating = true
                        error = null
                        focus.clearFocus()
                        scope.launch {
                            try {
                                val room = session.createRoom(name, ordered) { message -> error = message }
                                if (room != null) {
                                    haptics.play(TactileAction.CREATE_GROUP_SUCCESS)
                                    onCreated(room)
                                } else if (error == null) {
                                    error = "Couldn’t create the group. Check the connection and try again."
                                }
                            } finally {
                                creating = false
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun CreationSheetTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 20.dp))
}

@Composable
internal fun BotPickerHeading(selected: Int, hasBots: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Bots", style = MaterialTheme.typography.titleSmall)
        Text(
            when {
                !hasBots -> "No bots available"
                selected == 0 -> "Choose at least one"
                else -> "$selected selected"
            },
            style = MaterialTheme.typography.bodySmall,
            color = secondaryTint,
        )
    }
}

@Composable
internal fun CreationSheetActions(
    dismissLabel: String,
    submitLabel: String,
    busy: Boolean,
    submitEnabled: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    Column {
        HorizontalDivider()
        if (error != null) {
            Text(
                error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(dismissLabel) }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onSubmit, enabled = submitEnabled) { Text(submitLabel) }
        }
    }
}

@Composable
internal fun BotPickRow(bot: Bot, selected: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A list of many, and a picker is not a place anything is happening.
        BotAvatar(bot = bot, size = 36.dp, state = MausState.IDLE, animated = false)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = bot.name,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (bot.title.isNotEmpty()) {
                Text(
                    text = bot.title,
                    fontSize = 13.sp,
                    color = secondaryTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // The row itself carries the checked state to the reader; the mark is
        // the same tick and empty ring iOS draws.
        if (selected) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = Color(MausPalette.argb(bot.color)),
                modifier = Modifier.size(22.dp),
            )
        } else {
            Box(
                Modifier
                    .size(22.dp)
                    .border(2.dp, secondaryTint.copy(alpha = 0.4f), CircleShape),
            )
        }
    }
}

/**
 * Who a group can be made from, in what order, and when Create is live.
 *
 * The name is not a rule of this screen: `:core` decides that a blank one is
 * left out of the request so the harness can name the room after its first
 * member.
 */
internal object NewGroupRules {
    /** Roster order, hidden bots left out — the order the picker offers them in. */
    fun selectable(state: CompanionState): List<Bot> = state.bots.filter { it.hidden != true }

    /**
     * Members in the order the picker listed them rather than the order they were
     * tapped, so a room the harness has to name follows the list, not the taps.
     * Anything [bots] no longer offers is dropped on the way out.
     */
    fun members(bots: List<Bot>, selected: Set<String>): List<String> =
        bots.mapNotNull { bot -> bot.id.takeIf { it in selected } }

    /** One available bot is enough. A request in flight can only be sent once. */
    fun canCreate(members: List<String>, creating: Boolean): Boolean =
        members.isNotEmpty() && !creating
}
