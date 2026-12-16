package com.openmausbot.companion.ui

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.openmausbot.companion.OpenMausApp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.ActivityDetail
import com.openmausbot.companion.core.Connection
import com.openmausbot.companion.core.EngineUsageLimit
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.storage.ThemePreference
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What little the phone gets to configure — the port of
 * `ios/App/SettingsView.swift`.
 *
 * Almost nothing, on purpose: provider keys, routine secrets and execution
 * policy stay on the computer, because losing the phone must not mean losing the
 * ability to lock it out (§13). This is a compact status and preference page
 * with its computer details one level down.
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
    val quickReplies by environment.chatPreferences.quickReplies.collectAsState()
    val pushPreviews by environment.chatPreferences.pushReplyPreviews.collectAsState()
    val alwaysOnEnabled by environment.alwaysOnEnabled.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val hapticsSample = rememberHaptics(enabled = true)
    var touchFeedbackEnabled by remember(context) { mutableStateOf(systemTouchFeedbackEnabled(context)) }
    LifecycleResumeEffect(context) {
        touchFeedbackEnabled = systemTouchFeedbackEnabled(context)
        onPauseOrDispose {}
    }
    val updates = LocalForkUpdates.current
    val app = context.applicationContext as? OpenMausApp
    val registeredPushPairing = app?.registeredPushPairing?.collectAsState()?.value
    val pushConfigured = registeredPushPairing != null && registeredPushPairing == connection?.id &&
        notifications == NotificationAccess.GRANTED

    var showingComputer by rememberSaveable(connection?.id) { mutableStateOf(false) }
    var editingAddress by remember { mutableStateOf(false) }
    var addressText by remember { mutableStateOf("") }
    var addressError by remember { mutableStateOf<String?>(null) }
    var showingFullAddress by rememberSaveable(connection?.id) { mutableStateOf(false) }
    var addressCopied by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var showingConnectionHelp by rememberSaveable { mutableStateOf(false) }
    var showingDesktopHelp by rememberSaveable { mutableStateOf(false) }
    var confirmingUnpair by remember { mutableStateOf(false) }
    var pendingComputerRemoval by remember { mutableStateOf<Connection?>(null) }
    var choosingActivity by remember { mutableStateOf(false) }
    var choosingTheme by rememberSaveable { mutableStateOf(false) }
    var choosingHomeLayout by rememberSaveable { mutableStateOf(false) }
    var editingQuickReplies by remember { mutableStateOf(false) }

    val bound = connection
    val showRecovery = status is Session.Status.Offline || status == Session.Status.Unauthorized ||
        (!showingConnectionHelp && (status != Session.Status.Live || reconnecting))

    BackHandler(enabled = showingComputer && bound != null) { showingComputer = false }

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
        SettingsGroup {
            SettingsGroupRow(
                icon = R.drawable.ic_home_bell,
                tone = StudioTone.ORANGE,
                title = "Notifications",
                subtitle = NotificationPermissionController.statusText(notifications),
                onClick = { openAppNotificationSettings(context) },
            )
            if (pushConfigured) {
                SettingsGroupDivider()
                SettingsGroupSwitchRow(
                    icon = R.drawable.ic_studio_threads,
                    tone = StudioTone.BLUE,
                    title = "Push reply previews",
                    checked = pushPreviews,
                    onCheckedChange = environment.chatPreferences::setPushReplyPreviews,
                )
            }
            if (!pushConfigured || alwaysOnEnabled) {
                SettingsGroupDivider()
                SettingsGroupSwitchRow(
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
        }
        if (pushConfigured) {
            SettingsStudioFootnote("Show a short excerpt of replies, questions, and approvals. The excerpt is sent through Firebase.")
        }
    }

    if (showingComputer && bound != null) {
        val boundConnection = bound
        SettingsStudioPage {
            StudioHeader(title = boundConnection.name, onBack = { showingComputer = false })
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SettingsStudioGutter)
                    .padding(bottom = 24.dp),
            ) {
                SettingsGroup {
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_laptop,
                        tone = StudioTone.MINT,
                        title = "Connection",
                        value = SettingsPolicy.statusText(status),
                        showChevron = false,
                    )
                    SettingsGroupDivider()
                    AddressRow(
                        address = SettingsPolicy.addressText(boundConnection),
                        expanded = showingFullAddress,
                        copied = addressCopied,
                        onToggle = { showingFullAddress = !showingFullAddress },
                        onCopy = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(ClipData.newPlainText(ADDRESS_CLIP_LABEL, SettingsPolicy.addressText(boundConnection))),
                                )
                                addressCopied = true
                                delay(COPIED_LABEL_MILLIS)
                                addressCopied = false
                            }
                        },
                        onEdit = {
                            addressText = SettingsPolicy.addressText(boundConnection)
                            addressError = null
                            editingAddress = true
                        },
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_circle_plus,
                        tone = StudioTone.BLUE,
                        title = "Pair a computer",
                        onClick = {
                            haptics.play(TactileAction.CONNECT_ANOTHER_COMPUTER)
                            session.beginPairing()
                        },
                    )
                    if (onOpenVoice != null) {
                        SettingsGroupDivider()
                        SettingsGroupRow(
                            icon = R.drawable.ic_studio_voice,
                            tone = StudioTone.ORANGE,
                            title = "Voice",
                            value = "Shared setup",
                            onClick = onOpenVoice,
                        )
                    }
                }
                if (showRecovery) {
                    SettingsStudioFootnote(troubleshootingText(status))
                    SettingsGroup {
                        ReconnectRow(reconnecting, ::reconnect)
                    }
                }

                val otherComputers = connections.filter { it.id != boundConnection.id }
                if (otherComputers.isNotEmpty()) {
                    SettingsStudioSectionLabel("Other computers")
                    SettingsGroup {
                        otherComputers.forEachIndexed { index, computer ->
                            if (index > 0) SettingsGroupDivider()
                            SettingsGroupRow(
                                icon = R.drawable.visual_settings_laptop,
                                tone = StudioTone.BLUE,
                                title = "Use ${computer.name}",
                                onClick = {
                                    haptics.play(TactileAction.SWITCH_COMPUTER)
                                    session.switchComputer(computer.id)
                                },
                            )
                            SettingsGroupDivider()
                            SettingsGroupRow(
                                icon = R.drawable.visual_settings_x,
                                tone = StudioTone.ORANGE,
                                title = "Remove ${computer.name}",
                                destructive = true,
                                showChevron = false,
                                onClick = { pendingComputerRemoval = computer },
                            )
                        }
                    }
                    SettingsStudioFootnote("Each computer is paired separately. Only the selected computer is active at a time.")
                }
            }
        }
    } else {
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
                SettingsGroup {
                    if (bound != null) {
                        SettingsGroupRow(
                            icon = R.drawable.visual_settings_laptop,
                            tone = StudioTone.MINT,
                            title = bound.name,
                            subtitle = SettingsPolicy.statusText(status),
                            onClick = { showingComputer = true },
                        )
                    } else {
                        SettingsGroupRow(
                            icon = R.drawable.visual_settings_laptop,
                            tone = StudioTone.MINT,
                            title = "Connection",
                            subtitle = SettingsPolicy.statusText(status),
                            showChevron = false,
                        )
                        if (onConnect != null) {
                            SettingsGroupDivider()
                            SettingsGroupRow(
                                icon = R.drawable.visual_settings_circle_plus,
                                tone = StudioTone.BLUE,
                                title = "Connect a computer",
                                onClick = onConnect,
                            )
                        }
                    }
                }
                if (bound != null && showRecovery) {
                    SettingsStudioFootnote(troubleshootingText(status))
                    SettingsGroup {
                        ReconnectRow(reconnecting, ::reconnect)
                    }
                }

                if (bound != null) {
                    UsageLimitSettings(session, bound)
                }

                val hasVoiceHere = bound == null && onOpenVoice != null
                if (onOpenConnectedApps != null || onOpenRoutines != null || hasVoiceHere) {
                    SettingsStudioSectionLabel("Workspace")
                    SettingsGroup {
                        if (onOpenConnectedApps != null) {
                            SettingsGroupRow(
                                icon = R.drawable.visual_settings_layers,
                                tone = StudioTone.PINK,
                                title = "Connected apps",
                                onClick = onOpenConnectedApps,
                            )
                            if (onOpenRoutines != null || hasVoiceHere) SettingsGroupDivider()
                        }
                        if (onOpenRoutines != null) {
                            SettingsGroupRow(
                                icon = R.drawable.ic_studio_routines,
                                tone = StudioTone.PINK,
                                title = "Routines",
                                onClick = onOpenRoutines,
                            )
                            if (hasVoiceHere) SettingsGroupDivider()
                        }
                        if (hasVoiceHere) {
                            SettingsGroupRow(
                                icon = R.drawable.ic_studio_voice,
                                tone = StudioTone.ORANGE,
                                title = "Voice",
                                value = "Shared setup",
                                onClick = onOpenVoice,
                            )
                        }
                    }
                }

                if (bound == null) {
                    notificationsSection()
                }

                SettingsStudioSectionLabel("Appearance")
                SettingsGroup {
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_moon,
                        tone = StudioTone.VIOLET,
                        title = "Theme",
                        value = theme.label,
                        onClick = { choosingTheme = true },
                    )
                    SettingsGroupDivider()
                    SettingsGroupSwitchRow(
                        icon = R.drawable.visual_settings_smartphone,
                        tone = StudioTone.BLUE,
                        title = "Haptics",
                        subtitle = if (touchFeedbackEnabled) {
                            "Feel feedback when sending or selecting."
                        } else {
                            "Turn on touch feedback in Android’s Sound and vibration settings."
                        },
                        checked = hapticsEnabled,
                        onCheckedChange = { enabled ->
                            environment.chatPreferences.setHapticsEnabled(enabled)
                            if (enabled) hapticsSample.play(HapticCue.SELECT)
                        },
                    )
                }

                SettingsStudioSectionLabel("Chat")
                SettingsGroup {
                    SettingsGroupSwitchRow(
                        icon = R.drawable.ic_studio_threads,
                        tone = StudioTone.ORANGE,
                        title = "Color my messages",
                        checked = colorMyMessages,
                        onCheckedChange = environment.chatPreferences::setColorMyMessages,
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_sliders,
                        tone = StudioTone.BLUE,
                        title = "Activity detail",
                        value = activityDetail.label,
                        onClick = { choosingActivity = true },
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_layers,
                        tone = StudioTone.VIOLET,
                        title = "Home layout",
                        value = if (showBotCards) "Cards" else "List",
                        onClick = { choosingHomeLayout = true },
                    )
                    SettingsGroupDivider()
                    SettingsGroupRow(
                        icon = R.drawable.ic_studio_threads,
                        tone = StudioTone.MINT,
                        title = "Quick replies",
                        subtitle = "Used in chat on this phone.",
                        value = when {
                            quickReplies.isEmpty() -> "None"
                            else -> quickReplies.size.toString()
                        },
                        onClick = { editingQuickReplies = true },
                    )
                }

                if (bound != null) {
                    PhoneLocationSettings(bound)
                }

                if (bound != null) {
                    notificationsSection()
                }

                SettingsStudioSectionLabel("Help")
                SettingsGroup {
                    val hasConnectionHelp = bound != null && !showRecovery
                    if (hasConnectionHelp) {
                        SettingsGroupRow(
                            icon = R.drawable.visual_settings_shield_check,
                            tone = StudioTone.VIOLET,
                            title = if (showingConnectionHelp) "Hide connection help" else "Connection help",
                            expanded = showingConnectionHelp,
                            onClick = { showingConnectionHelp = !showingConnectionHelp },
                        )
                        if (showingConnectionHelp) {
                            SettingsGroupDivider()
                            SettingsGroupMessage(troubleshootingText(status))
                            SettingsGroupDivider()
                            ReconnectRow(reconnecting, ::reconnect)
                        }
                        SettingsGroupDivider()
                    }
                    SettingsGroupRow(
                        icon = R.drawable.visual_settings_layers,
                        tone = StudioTone.BLUE,
                        title = SettingsPolicy.DESKTOP_HELP_TITLE,
                        expanded = showingDesktopHelp,
                        onClick = { showingDesktopHelp = !showingDesktopHelp },
                    )
                    if (showingDesktopHelp) {
                        SettingsGroupDivider()
                        SettingsGroupMessage(SettingsPolicy.DESKTOP_HELP)
                    }
                }

                if (updates != null) {
                    SettingsStudioSectionLabel("App updates")
                    SettingsGroup {
                        SettingsGroupRow(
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
                }

                if (bound != null) {
                    Column(Modifier.padding(top = 16.dp)) {
                        SettingsGroup {
                            SettingsGroupRow(
                                icon = R.drawable.visual_settings_x,
                                tone = StudioTone.ORANGE,
                                title = if (connections.size > 1) "Remove this computer" else "Unpair this phone",
                                destructive = true,
                                showChevron = false,
                                onClick = { confirmingUnpair = true },
                            )
                        }
                        SettingsStudioFootnote(SettingsPolicy.UNPAIR_FOOTER)
                    }
                }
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
        SettingsChoiceSheet(
            title = "Theme",
            options = ThemePreference.entries.map { SettingsChoice(it.label) },
            selectedIndex = ThemePreference.entries.indexOf(theme),
            onSelect = { index ->
                environment.chatPreferences.setTheme(ThemePreference.entries[index])
                choosingTheme = false
            },
            onDismiss = { choosingTheme = false },
        )
    }

    if (choosingActivity) {
        SettingsChoiceSheet(
            title = "Activity detail",
            options = ActivityDetail.entries.map { SettingsChoice(it.label, it.caption) },
            selectedIndex = ActivityDetail.entries.indexOf(activityDetail),
            onSelect = { index ->
                environment.chatPreferences.setActivityDetail(ActivityDetail.entries[index])
                choosingActivity = false
            },
            onDismiss = { choosingActivity = false },
        )
    }

    if (choosingHomeLayout) {
        HomeLayoutSheet(
            showCards = showBotCards,
            onSelect = { cards ->
                environment.chatPreferences.setShowBotCards(cards)
                choosingHomeLayout = false
            },
            onDismiss = { choosingHomeLayout = false },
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
    SettingsGroupRow(
        icon = R.drawable.visual_settings_link,
        tone = StudioTone.BLUE,
        title = "Address",
        subtitle = if (expanded) null else shortenedAddress(address),
        expanded = expanded,
        onClick = onToggle,
    )
    if (expanded) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
        ) {
            SelectionContainer {
                Text(
                    text = address,
                    color = palette.ink,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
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
    SettingsGroupRow(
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
    SettingsGroup {
        SettingsGroupRow(
            icon = R.drawable.ic_studio_model,
            tone = StudioTone.MINT,
            title = "Usage limits",
            expanded = expanded,
            onClick = { expanded = !expanded },
        )
        if (expanded) {
            val report = limits
            when {
                !loaded -> {
                    SettingsGroupDivider()
                    SettingsGroupMessage("Loading usage limits…")
                }
                report == null -> {
                    SettingsGroupDivider()
                    SettingsGroupMessage("Couldn’t read usage limits from this workspace.")
                }
                report.isEmpty() -> {
                    SettingsGroupDivider()
                    SettingsGroupMessage("No providers reported a usage limit.")
                }
                else -> report.forEach { limit ->
                    SettingsGroupDivider()
                    SettingsGroupRow(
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
}

@Composable
private fun PhoneLocationSettings(connection: Connection) {
    val location = (LocalContext.current.applicationContext as? OpenMausApp)?.phoneLocation ?: return
    val enabledFor by location.enabledFor.collectAsState()
    val availability by location.availability.collectAsState()
    val requestLocation = LocalCompanion.current.requestLocation
    val state = LocationChatsPolicy.state(connection.id, enabledFor, availability)
    SettingsStudioSectionLabel("Phone location")
    SettingsGroup {
        SettingsGroupSwitchRow(
            icon = R.drawable.visual_settings_map_pin,
            tone = StudioTone.BLUE,
            title = LocationChatsPolicy.TITLE,
            subtitle = state.status,
            subtitleError = state.blocked,
            checked = state.checked,
            onCheckedChange = { wantOn ->
                if (wantOn) {
                    if (enabledFor == connection.id) location.disable(connection.id)
                    requestLocation(connection.id)
                } else {
                    location.disable(connection.id)
                }
            },
        )
    }
    SettingsStudioFootnote(LocationChatsPolicy.FOOTNOTE)
}
