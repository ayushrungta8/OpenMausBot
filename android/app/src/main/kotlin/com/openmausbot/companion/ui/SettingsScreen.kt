package com.openmausbot.companion.ui

import android.content.ClipData
import com.google.firebase.FirebaseApp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.OpenMausApp
import com.openmausbot.companion.PhoneLocation
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.EngineUsageLimit
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.storage.ListDensity
import com.openmausbot.companion.storage.ThemePreference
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
    var showingConnectionDetails by rememberSaveable(connection?.id) { mutableStateOf(false) }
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

    val notificationsSection: @Composable () -> Unit = {
        SettingsStudioSectionLabel("Notifications")
        SettingsStudioRow(
            icon = R.drawable.ic_home_bell,
            tone = StudioTone.ORANGE,
            title = "Status",
            subtitle = NotificationPermissionController.statusText(notifications),
            showChevron = false,
        )
        if (NotificationPermissionController.buttonEnabled(notifications)) {
            SettingsStudioRow(
                icon = R.drawable.ic_home_bell,
                tone = StudioTone.ORANGE,
                title = NotificationPermissionController.buttonText(notifications),
                onClick = environment.notifications::act,
            )
        }
        if (FirebaseApp.getApps(LocalContext.current).isNotEmpty()) {
            val previews by environment.chatPreferences.pushReplyPreviews.collectAsState()
            SettingsStudioSwitchRow(
                icon = R.drawable.ic_studio_threads,
                tone = StudioTone.BLUE,
                title = "Push reply previews",
                checked = previews,
                onCheckedChange = environment.chatPreferences::setPushReplyPreviews,
            )
            SettingsStudioFootnote("Show a short excerpt of replies, questions, and approvals. The excerpt is sent through Firebase.")
        }
        val alwaysOnEnabled by environment.alwaysOnEnabled.collectAsState()
        SettingsStudioSwitchRow(
            icon = R.drawable.visual_settings_shield_check,
            tone = StudioTone.MINT,
            title = "Stay connected",
            subtitle = if (alwaysOnEnabled) {
                "Reminders can arrive while the app is closed. A connection notification stays visible."
            } else {
                "Alerts arrive while MausBot is open or recently in the background."
            },
            checked = alwaysOnEnabled,
            onCheckedChange = { environment.onToggleAlwaysOn() },
        )
    }

    val appearanceSection: @Composable () -> Unit = {
        SettingsStudioSectionLabel("Appearance")
        SettingsStudioRow(
            icon = R.drawable.visual_settings_moon,
            tone = StudioTone.VIOLET,
            title = "Theme",
            subtitle = theme.label,
            onClick = { choosingTheme = true },
        )
        SettingsStudioSwitchRow(
            icon = R.drawable.visual_settings_smartphone,
            tone = StudioTone.BLUE,
            title = "Haptics",
            subtitle = if (hapticsEnabled) "On" else "Off",
            checked = hapticsEnabled,
            onCheckedChange = environment.chatPreferences::setHapticsEnabled,
        )
        SettingsStudioRow(
            icon = R.drawable.ic_studio_threads,
            tone = StudioTone.MINT,
            title = "Quick replies",
            onClick = { editingQuickReplies = true },
        )
    }

    val chatSection: @Composable () -> Unit = {
        SettingsStudioSectionLabel("Chat")
        SettingsStudioSwitchRow(
            icon = R.drawable.ic_studio_threads,
            tone = StudioTone.ORANGE,
            title = "Color my messages",
            checked = colorMyMessages,
            onCheckedChange = environment.chatPreferences::setColorMyMessages,
        )
        SettingsStudioRow(
            icon = R.drawable.visual_settings_sliders,
            tone = StudioTone.BLUE,
            title = "Activity detail",
            subtitle = activityDetail.label,
            onClick = { choosingActivity = true },
        )
        SettingsStudioRow(
            icon = R.drawable.visual_settings_layers,
            tone = StudioTone.VIOLET,
            title = "Chat layout",
            subtitle = if (showBotCards) "Cards" else "List",
            onClick = {
                environment.chatPreferences.setShowBotCards(!showBotCards)
            },
        )
        SettingsStudioRow(
            icon = R.drawable.visual_settings_sliders,
            tone = StudioTone.MINT,
            title = "List density",
            subtitle = listDensity.label,
            onClick = { choosingListDensity = true },
        )
    }

    SettingsStudioPage {
        StudioHeader(title = "Settings", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SettingsStudioGutter)
                .padding(bottom = 24.dp),
        ) {
            SettingsStudioSectionLabel("Connection")
            val bound = connection
            if (bound != null) {
                val address = SettingsPolicy.addressText(bound)
                SettingsStudioRow(
                    icon = R.drawable.visual_settings_laptop,
                    tone = StudioTone.MINT,
                    title = bound.name,
                    subtitle = SettingsPolicy.statusText(status),
                    onClick = { showingConnectionDetails = !showingConnectionDetails },
                )
                if (showRecovery) {
                    SettingsStudioFootnote(troubleshootingText(status))
                    ReconnectRow(reconnecting, ::reconnect)
                }
                if (showingConnectionDetails) {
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
                }
                SettingsStudioRow(
                    icon = R.drawable.visual_settings_circle_plus,
                    tone = StudioTone.BLUE,
                    title = "Pair a computer",
                    onClick = {
                        haptics.play(TactileAction.CONNECT_ANOTHER_COMPUTER)
                        session.beginPairing()
                    },
                )
            } else {
                SettingsStudioRow(
                    icon = R.drawable.visual_settings_laptop,
                    tone = StudioTone.MINT,
                    title = "Connection",
                    subtitle = SettingsPolicy.statusText(status),
                    showChevron = false,
                )
                if (onConnect != null) {
                    SettingsStudioRow(
                        icon = R.drawable.visual_settings_circle_plus,
                        tone = StudioTone.BLUE,
                        title = "Connect a computer",
                        onClick = onConnect,
                    )
                }
            }

            val otherComputers = connections.filter { it.id != connection?.id }
            if (otherComputers.isNotEmpty()) {
                SettingsStudioSectionLabel("Other computers")
                otherComputers.forEach { computer ->
                    SettingsStudioRow(
                        icon = R.drawable.visual_settings_laptop,
                        tone = StudioTone.BLUE,
                        title = "Use ${computer.name}",
                        onClick = {
                            haptics.play(TactileAction.SWITCH_COMPUTER)
                            session.switchComputer(computer.id)
                        },
                    )
                    SettingsStudioRow(
                        icon = R.drawable.visual_settings_x,
                        tone = StudioTone.ORANGE,
                        title = "Remove ${computer.name}",
                        destructive = true,
                        showChevron = false,
                        onClick = { pendingComputerRemoval = computer },
                    )
                }
                SettingsStudioFootnote("Each computer is paired separately. Only the selected computer is active at a time.")
            }

            if (connection == null) {
                notificationsSection()
            }

            // Routine schedules live on the computer this phone is bound to.
            // With no binding there is nothing to schedule against, so the row
            // is absent rather than present and dead.
            if (onOpenRoutines != null || onOpenConnectedApps != null || onOpenVoice != null) {
                SettingsStudioSectionLabel("Workspace")
                onOpenConnectedApps?.let { openConnectedApps ->
                    SettingsStudioRow(
                        icon = R.drawable.visual_settings_layers,
                        tone = StudioTone.PINK,
                        title = "Connected apps",
                        onClick = openConnectedApps,
                    )
                }
                onOpenVoice?.let { openVoice ->
                    SettingsStudioRow(
                        icon = R.drawable.ic_studio_voice,
                        tone = StudioTone.ORANGE,
                        title = "Voice",
                        onClick = openVoice,
                    )
                }
                onOpenRoutines?.let { openRoutines ->
                    SettingsStudioRow(
                        icon = R.drawable.ic_studio_routines,
                        tone = StudioTone.PINK,
                        title = "Routines",
                        onClick = openRoutines,
                    )
                }
            }

            appearanceSection()
            chatSection()

            if (bound != null) {
                notificationsSection()
                UsageLimitSettings(session, bound)
                PhoneLocationSettings(bound)
            }

            if (connection != null && !showRecovery) {
                SettingsStudioSectionLabel("Help")
                SettingsStudioRow(
                    icon = R.drawable.visual_settings_shield_check,
                    tone = StudioTone.VIOLET,
                    title = if (showingConnectionHelp) "Hide connection help" else "Connection help",
                    expanded = showingConnectionHelp,
                    onClick = { showingConnectionHelp = !showingConnectionHelp },
                )
                if (showingConnectionHelp) {
                    SettingsStudioFootnote(troubleshootingText(status))
                    ReconnectRow(reconnecting, ::reconnect)
                }
            }

            if (updates != null) {
                SettingsStudioSectionLabel("App updates")
                SettingsStudioRow(
                    icon = R.drawable.visual_settings_refresh,
                    tone = StudioTone.BLUE,
                    title = if (updates.checking) "Checking for updates…" else "Check for Updates",
                    enabled = !updates.checking,
                    showChevron = false,
                    onClick = { updates.check(manual = true) },
                    trailing = {
                        if (updates.checking) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    },
                )
            }

            if (connection != null) {
                Column(Modifier.padding(top = 12.dp)) {
                    SettingsStudioRow(
                        icon = R.drawable.visual_settings_x,
                        tone = StudioTone.ORANGE,
                        title = if (connections.size > 1) "Remove this computer" else "Unpair this phone",
                        destructive = true,
                        showChevron = false,
                        onClick = { confirmingUnpair = true },
                    )
                    SettingsStudioFootnote(SettingsPolicy.UNPAIR_FOOTER)
                }
            }

            SettingsStudioSectionLabel("Not here")
            SettingsStudioNotice(SettingsPolicy.NOT_HERE)
        }
    }

    if (editingAddress) {
        AlertDialog(
            onDismissRequest = { editingAddress = false },
            title = { Text("Edit address") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(SettingsPolicy.EDIT_ADDRESS_MESSAGE, fontSize = 14.sp)
                    SettingsStudioField(
                        value = addressText,
                        onValueChange = {
                            addressText = it
                            addressError = null
                        },
                        placeholder = "https://mac.example or 192.168.1.42:8810",
                        singleLine = true,
                        isError = addressError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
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
    val palette = studioPalette()
    Column(Modifier.fillMaxWidth()) {
        SettingsStudioRow(
            icon = R.drawable.visual_settings_link,
            tone = StudioTone.BLUE,
            title = if (expanded) "Hide address" else "Address",
            subtitle = if (expanded) null else shortenedAddress(address),
            expanded = expanded,
            onClick = onToggle,
        )
        if (expanded) {
            SelectionContainer {
                Text(
                    text = address,
                    color = palette.ink,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, bottom = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.wash)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsStudioQuietButton(text = if (copied) "Copied" else "Copy", onClick = onCopy)
                SettingsStudioQuietButton(text = "Edit address", onClick = onEdit)
            }
        }
    }
}

@Composable
private fun ReconnectRow(reconnecting: Boolean, onClick: () -> Unit) {
    SettingsStudioRow(
        icon = R.drawable.visual_settings_refresh,
        tone = StudioTone.ORANGE,
        title = "Try reconnecting",
        enabled = !reconnecting,
        showChevron = false,
        onClick = onClick,
        trailing = {
            if (reconnecting) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        },
    )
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
    SettingsStudioSectionLabel("AI providers")
    SettingsStudioRow(
        icon = R.drawable.ic_studio_model,
        tone = StudioTone.MINT,
        title = if (expanded) "Hide usage limits" else "Show usage limits",
        expanded = expanded,
        onClick = { expanded = !expanded },
    )
    if (expanded) {
        val report = limits
        when {
            !loaded -> SettingsStudioFootnote("Loading usage limits…")
            report == null -> SettingsStudioFootnote("Couldn’t read usage limits from this workspace.")
            report.isEmpty() -> SettingsStudioFootnote("No providers reported a usage limit.")
            else -> report.forEach { limit ->
                SettingsStudioRow(
                    icon = R.drawable.ic_studio_model,
                    tone = StudioTone.MINT,
                    title = limit.name,
                    subtitle = limit.summary(),
                    showChevron = false,
                )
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
    SettingsStudioSectionLabel("Phone location")
    SettingsStudioRow(
        icon = R.drawable.visual_settings_map_pin,
        tone = StudioTone.BLUE,
        title = if (enabled) "Stop sharing" else "Allow location requests",
        subtitle = status,
        showChevron = false,
        onClick = {
            if (enabled) location.disable(connection.id) else requestLocation(connection.id)
        },
    )
    SettingsStudioFootnote("While MausBot is open, bots on this server can request your location without another prompt. A recent Android reading may be reused for up to 30 seconds.")
}
