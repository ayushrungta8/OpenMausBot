package com.openmausbot.companion.ui

import android.content.ClipData
import com.google.firebase.FirebaseApp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.OpenMausApp
import com.openmausbot.companion.PhoneLocation
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.EngineUsageLimit
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.storage.ThemePreference
import com.openmausbot.companion.storage.ListDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What little the phone gets to configure — the port of
 * `ios/App/SettingsView.swift`.
 *
 * Almost nothing, on purpose: Phone settings, API keys and pairing all live
 * on the computer, because losing the phone must not mean losing the ability to
 * lock it out (§13). This is a status page with an unpair button.
 *
 * It is also the screen the unpaired home reaches, which is why both actions are
 * optional. `SettingsView(onConnect:)` in `ios/App/SettingsView.swift` does the
 * same thing: someone who answered "Not now" can still get to notifications
 * without first entering the connection flow they just declined, and the parts
 * that need a pairing — routines, unpairing, the address — are simply not there
 * to be pressed.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenRoutines: (() -> Unit)? = null,
    onOpenConnectedApps: (() -> Unit)? = null,
    onOpenVoice: (() -> Unit)? = null,
    /** Offered instead of the computer's details when there is no pairing. */
    onConnect: (() -> Unit)? = null,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val connection by session.connection.collectAsState()
    val connections by session.connections.collectAsState()
    val status by session.status.collectAsState()
    val notifications by environment.notifications.access.collectAsState()
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val theme by environment.chatPreferences.theme.collectAsState()
    val showBotCards by environment.chatPreferences.showBotCards.collectAsState()
    val hapticsEnabled by environment.chatPreferences.hapticsEnabled.collectAsState()
    val colorMyMessages by environment.chatPreferences.colorMyMessages.collectAsState()
    val listDensity by environment.chatPreferences.listDensity.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberHaptics()
    val updates = LocalForkUpdates.current

    var editingAddress by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("") }
    var addressError by remember { mutableStateOf<String?>(null) }
    var showingFullAddress by remember { mutableStateOf(false) }
    var addressCopied by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var showingConnectionHelp by rememberSaveable { mutableStateOf(false) }
    var confirmingUnpair by remember { mutableStateOf(false) }
    var pendingComputerRemoval by remember { mutableStateOf<Connection?>(null) }
    var choosingActivity by remember { mutableStateOf(false) }
    var choosingTheme by rememberSaveable { mutableStateOf(false) }
    var choosingListDensity by rememberSaveable { mutableStateOf(false) }
    var editingQuickReplies by remember { mutableStateOf(false) }

    val showRecovery = status is Session.Status.Offline || status == Session.Status.Unauthorized ||
        (!showingConnectionHelp && (status != Session.Status.Live || reconnecting))

    fun reconnect() {
        if (reconnecting) return
        reconnecting = true
        scope.launch {
            try {
                session.refresh()
            } finally {
                reconnecting = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsHeader("Settings", onBack, prominent = true)
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            SettingsSection("Computer") {
                val bound = connection
                if (bound != null) {
                    val address = SettingsPolicy.addressText(bound)
                    SettingsRow(
                        bound.name,
                        SettingsPolicy.statusText(status),
                        statusIndicator = successTint.takeIf { status == Session.Status.Live },
                    )
                    SettingsDivider()
                    AddressRow(
                        address = address,
                        expanded = showingFullAddress,
                        copied = addressCopied,
                        onToggle = { showingFullAddress = !showingFullAddress },
                        onCopy = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(ClipData.newPlainText(ADDRESS_CLIP_LABEL, address)),
                                )
                                addressCopied = true
                                delay(COPIED_LABEL_MILLIS)
                                addressCopied = false
                            }
                        },
                        onEdit = {
                            addressText = address
                            addressError = null
                            editingAddress = true
                        },
                    )
                } else {
                    SettingsRow("Connection", SettingsPolicy.statusText(status))
                    if (onConnect != null) SettingsButton("Connect a computer", onClick = onConnect)
                }
                if (bound != null && showRecovery) {
                    Footnote(troubleshootingText(status))
                    ReconnectButton(reconnecting, ::reconnect)
                }
                if (bound != null) {
                    SettingsDivider()
                    SettingsButton("Connect another computer") {
                        haptics.play(TactileAction.CONNECT_ANOTHER_COMPUTER)
                        session.beginPairing()
                    }
                }
            }

            val otherComputers = connections.filter { it.id != connection?.id }
            if (otherComputers.isNotEmpty()) {
                SettingsSection("Other computers") {
                    otherComputers.forEach { computer ->
                        SettingsButton("Use ${computer.name}") {
                            haptics.play(TactileAction.SWITCH_COMPUTER)
                            session.switchComputer(computer.id)
                        }
                        SettingsButton("Remove ${computer.name}", destructive = true) {
                            pendingComputerRemoval = computer
                        }
                    }
                    Footnote("Each computer is paired separately. Only the selected computer is active at a time.")
                }
            }

            // Routine schedules live on the computer this phone is bound to.
            // With no binding there is nothing to schedule against, so the row
            // is absent rather than present and dead.
            if (onOpenRoutines != null || onOpenConnectedApps != null || onOpenVoice != null) {
                SettingsSection("Workspace") {
                    onOpenRoutines?.let { openRoutines ->
                        SettingsButton(
                            text = "Threads & Routines",
                            disclosure = true,
                            onClick = openRoutines,
                        )
                    }
                    onOpenConnectedApps?.let { openConnectedApps ->
                        if (onOpenRoutines != null) SettingsDivider()
                        SettingsButton(
                            text = "Connected Apps",
                            disclosure = true,
                            onClick = openConnectedApps,
                        )
                    }
                    onOpenVoice?.let { openVoice ->
                        if (onOpenRoutines != null || onOpenConnectedApps != null) SettingsDivider()
                        SettingsButton(
                            text = "Voice",
                            disclosure = true,
                            onClick = openVoice,
                        )
                    }
                }
            }

            connection?.let { paired ->
                UsageLimitSettings(session, paired)
                PhoneLocationSettings(paired)
            }

            SettingsSection("Notifications") {
                SettingsRow(
                    "Status",
                    NotificationPermissionController.statusText(notifications),
                )
                if (NotificationPermissionController.buttonEnabled(notifications)) {
                    SettingsButton(
                        text = NotificationPermissionController.buttonText(notifications),
                        onClick = environment.notifications::act,
                    )
                }
                if (FirebaseApp.getApps(LocalContext.current).isNotEmpty()) {
                    val previews by environment.chatPreferences.pushReplyPreviews.collectAsState()
                    SettingsDivider()
                    SwitchRow(
                        "Push reply previews",
                        checked = previews,
                        onCheckedChange = environment.chatPreferences::setPushReplyPreviews,
                    )
                    Footnote("Show a short excerpt of replies, questions, and approvals. The excerpt is sent through Firebase.")
                }
                SettingsDivider()
                val alwaysOnEnabled by environment.alwaysOnEnabled.collectAsState()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Stay connected", style = MaterialTheme.typography.bodyLarge)
                        Footnote(
                            if (alwaysOnEnabled) {
                                "Reminders can arrive while the app is closed. A connection notification stays visible."
                            } else {
                                "Alerts arrive while MausBot is open or recently in the background."
                            },
                        )
                    }
                    Switch(
                        checked = alwaysOnEnabled,
                        onCheckedChange = { environment.onToggleAlwaysOn() },
                        modifier = Modifier.semantics { contentDescription = "Stay connected" },
                    )
                }
            }

            SettingsSection("Chat") {
                SwitchRow("Color my messages", colorMyMessages, onCheckedChange = environment.chatPreferences::setColorMyMessages)
                SettingsDivider()
                SettingsButton("Activity detail", value = activityDetail.label) { choosingActivity = true }
                Footnote(activityDetail.caption)
                SettingsDivider()
                SettingsButton("Quick replies", disclosure = true) { editingQuickReplies = true }
            }

            SettingsSection("Appearance") {
                SettingsButton("Theme", value = theme.label) { choosingTheme = true }
                SettingsDivider()
                SettingsButton("Chat layout", value = if (showBotCards) "Cards" else "List") {
                    environment.chatPreferences.setShowBotCards(!showBotCards)
                }
                SettingsDivider()
                SettingsButton("List density", value = listDensity.label) { choosingListDensity = true }
            }

            SettingsSection("Feedback") {
                SwitchRow(
                    label = "Haptics",
                    checked = hapticsEnabled,
                    onCheckedChange = environment.chatPreferences::setHapticsEnabled,
                )
            }


            if (connection != null) {
                SettingsSection(null) {
                    SettingsButton(
                        text = if (connections.size > 1) "Remove this computer" else "Unpair this phone",
                        destructive = true,
                    ) { confirmingUnpair = true }
                    Footnote(SettingsPolicy.UNPAIR_FOOTER)
                }
            }

            if (connection != null && !showRecovery) {
                SettingsSection("Help") {
                    SettingsButton(
                        text = if (showingConnectionHelp) "Hide connection help" else "Connection help",
                        disclosure = !showingConnectionHelp,
                    ) { showingConnectionHelp = !showingConnectionHelp }
                    if (showingConnectionHelp) {
                        Footnote(troubleshootingText(status))
                        ReconnectButton(reconnecting, ::reconnect)
                    }
                }
            }

            if (updates != null) {
                SettingsSection("App updates") {
                    SettingsButton(
                        text = if (updates.checking) "Checking for updates…" else "Check for Updates",
                        enabled = !updates.checking,
                    ) {
                        updates.check(manual = true)
                    }
                }
            }

            SettingsSection("Not here") {
                Footnote(SettingsPolicy.NOT_HERE)
            }
        }
    }

    if (editingAddress) {
        AlertDialog(
            onDismissRequest = { editingAddress = false },
            title = { Text("Edit address") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(SettingsPolicy.EDIT_ADDRESS_MESSAGE, fontSize = 14.sp)
                    OutlinedTextField(
                        value = addressText,
                        shape = SettingsFieldShape,
                        onValueChange = {
                            addressText = it
                            addressError = null
                        },
                        placeholder = { Text("https://mac.example or 192.168.1.42:8810") },
                        singleLine = true,
                        isError = addressError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    addressError?.let {
                        Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        // Session re-parses, re-dials and persists; the walk and
                        // promote semantics stay its job. The form only refuses
                        // what it can already tell is not an address.
                        if (session.updateAddress(addressText)) {
                            editingAddress = false
                        } else {
                            addressError = AddressEdit.INVALID
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingAddress = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmingUnpair) {
        AlertDialog(
            onDismissRequest = { confirmingUnpair = false },
            title = { Text(if (connections.size > 1) "Remove ${connection?.name}?" else SettingsPolicy.UNPAIR_CONFIRM_TITLE) },
            text = {
                Text(
                    if (connections.size > 1) {
                        "This removes the saved connection from this phone only. Another saved computer will stay available."
                    } else {
                        SettingsPolicy.UNPAIR_CONFIRM_MESSAGE
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingUnpair = false
                        // Local token and connection only. Revoking the device
                        // itself is Settings → Phone on the computer (§6).
                        session.signOut()
                    },
                ) {
                    // With another computer saved this removes one of them; the
                    // phone stays paired, so "Unpair" would be the wrong promise.
                    Text(
                        text = if (connections.size > 1) "Remove" else "Unpair",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingUnpair = false }) { Text("Cancel") }
            },
        )
    }

    pendingComputerRemoval?.let { computer ->
        AlertDialog(
            onDismissRequest = { pendingComputerRemoval = null },
            title = { Text("Remove ${computer.name}?") },
            text = { Text("This removes the saved connection from this phone only.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingComputerRemoval = null
                        session.forgetConnection(computer.id)
                    },
                ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingComputerRemoval = null }) { Text("Cancel") }
            },
        )
    }

    if (choosingTheme) {
        AlertDialog(
            onDismissRequest = { choosingTheme = false },
            title = { Text("Theme") },
            text = {
                Column {
                    ThemePreference.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MIN_TOUCH_TARGET)
                                .selectable(selected = theme == option, role = Role.RadioButton) {
                                    environment.chatPreferences.setTheme(option)
                                    choosingTheme = false
                                },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = theme == option, onClick = null)
                            Text(option.label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingTheme = false }) { Text("Cancel") }
            },
        )
    }

    if (choosingListDensity) {
        AlertDialog(
            onDismissRequest = { choosingListDensity = false },
            title = { Text("List density") },
            text = {
                Column {
                    ListDensity.entries.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET)
                                .selectable(selected = listDensity == option, role = Role.RadioButton) {
                                    environment.chatPreferences.setListDensity(option)
                                    choosingListDensity = false
                                },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = listDensity == option, onClick = null)
                            Text(option.label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingListDensity = false }) { Text("Cancel") } },
        )
    }

    if (choosingActivity) {
        AlertDialog(
            onDismissRequest = { choosingActivity = false },
            title = { Text("Activity detail") },
            text = {
                // iOS draws a Picker (SettingsView.swift:67-78), which marks the
                // choice already in force; three plain buttons do not.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ActivityDetail.entries.forEach { detail ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = MIN_TOUCH_TARGET)
                                .selectable(
                                    selected = detail == activityDetail,
                                    role = Role.RadioButton,
                                    onClick = {
                                        environment.chatPreferences.setActivityDetail(detail)
                                        choosingActivity = false
                                    },
                                )
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = detail == activityDetail, onClick = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(detail.label, textAlign = TextAlign.Start)
                                Text(detail.caption, fontSize = 12.sp, color = secondaryTint)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { choosingActivity = false }) { Text("Cancel") } },
        )
    }

    if (editingQuickReplies) {
        QuickRepliesEditor(
            preferences = environment.chatPreferences,
            onDismiss = { editingQuickReplies = false },
        )
    }
}

@Composable
internal fun SettingsSection(title: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        title?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(22.dp))
                .padding(horizontal = 16.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = { content() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsRow(
    label: String,
    value: String,
    valueColor: Color = secondaryTint,
    statusIndicator: Color? = null,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            statusIndicator?.let { Box(Modifier.size(6.dp).background(it, CircleShape)) }
            Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
        }
    }
}

/**
 * The address, short enough to read at a glance and long enough to copy — the
 * port of the connection details in `ios/App/SettingsView.swift:346-371`.
 */
@Composable
private fun AddressRow(
    address: String,
    expanded: Boolean,
    copied: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        SettingsButton(
            text = if (expanded) "Hide address" else "Address",
            value = if (expanded) null else shortenedAddress(address),
            disclosure = !expanded,
            onClick = onToggle,
        )
        if (expanded) {
            SelectionContainer {
                Text(
                    text = address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = secondaryTint,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCopy) { Text(if (copied) "Copied" else "Copy") }
                TextButton(onClick = onEdit) { Text("Edit address") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsButton(
    text: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    value: String? = null,
    disclosure: Boolean = value != null,
    /** Drawn at the end of the row — a progress indicator while one is running. */
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> secondaryTint
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text,
                Modifier.padding(end = if (value != null) 12.dp else 0.dp),
                color = tint,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (value != null) {
                Text(
                    text = value,
                    color = secondaryTint,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.widthIn(max = 180.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (disclosure) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = secondaryTint)
        }
        trailing?.invoke()
    }
}

@Composable
private fun ReconnectButton(reconnecting: Boolean, onClick: () -> Unit) {
    SettingsButton(
        text = "Try reconnecting",
        enabled = !reconnecting,
        trailing = {
            if (reconnecting) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        },
        onClick = onClick,
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
}

@Composable
private fun Footnote(text: String) {
    Text(text = text, fontSize = 13.sp, color = secondaryTint)
}

private const val ADDRESS_CLIP_LABEL = "OpenMausMobile computer address"

/** Long enough for "Copied" to be read, short enough not to linger (iOS `:363-367`). */
private const val COPIED_LABEL_MILLIS = 2_000L

/**
 * What the Troubleshooting section says before offering to reconnect — the port
 * of `ConnectionSecurityView.troubleshootingText` (`ios/App/SettingsView.swift:445-458`).
 */
internal fun troubleshootingText(status: Session.Status): String = when (status) {
    Session.Status.Live -> "This computer is connected and responding normally."
    Session.Status.Connecting -> "OpenMausBot is trying the saved connection automatically."
    Session.Status.Unauthorized -> "This phone was removed from the computer. Pair it again to reconnect."
    Session.Status.Unpaired -> "This phone is not paired with a computer."
    is Session.Status.Offline -> status.message
}

/**
 * The address with its middle taken out, so a long tailnet name still shows the
 * host and the port it ends in — `shortened` in `ios/App/SettingsView.swift:460-464`.
 */
internal fun shortenedAddress(address: String): String {
    if (address.length <= 14) return address
    val leading = minOf(20, maxOf(8, address.length - 8))
    return address.take(leading) + "…" + address.takeLast(6)
}


@Composable
private fun UsageLimitSettings(session: Session, connection: Connection) {
    var expanded by rememberSaveable(connection) { mutableStateOf(false) }
    var limits by remember(connection) { mutableStateOf<List<EngineUsageLimit>?>(null) }
    var loaded by remember(connection) { mutableStateOf(false) }
    LaunchedEffect(connection, expanded) {
        if (expanded) {
            loaded = false
            limits = session.engineUsageLimits()
            loaded = true
        }
    }
    SettingsSection("AI providers") {
        SettingsButton(
            text = if (expanded) "Hide usage limits" else "Show usage limits",
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            val report = limits
            when {
                !loaded -> Footnote("Loading usage limits…")
                report == null -> Footnote("Couldn’t read usage limits from this workspace.")
                report.isEmpty() -> Footnote("No providers reported a usage limit.")
                else -> report.forEach { SettingsRow(it.name, it.summary()) }
            }
        }
    }
}

@Composable
private fun PhoneLocationSettings(connection: Connection) {
    val location = (LocalContext.current.applicationContext as OpenMausApp).phoneLocation
    val enabledFor by location.enabledFor.collectAsState()
    val availability by location.availability.collectAsState()
    val requestLocation = LocalCompanion.current.requestLocation
    val enabled = enabledFor == connection.id
    val status = if (!enabled) "Off" else when (val state = availability) {
        PhoneLocation.Availability.Waiting -> "Waiting for server"
        PhoneLocation.Availability.Ready -> "On for this server"
        is PhoneLocation.Availability.Failed -> state.message
    }
    SettingsSection("Phone location") {
        SettingsRow("Status", status)
        SettingsButton(if (enabled) "Stop sharing" else "Allow location requests") {
            if (enabled) location.disable(connection.id) else requestLocation(connection.id)
        }
        Footnote("While MausBot is open, bots on this server can request your location without another prompt. A recent Android reading may be reused for up to 30 seconds.")
    }
}
