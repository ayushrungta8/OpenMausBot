package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openmausbot.companion.R
import com.openmausbot.companion.avatar.AvatarImagePicker
import com.openmausbot.companion.avatar.AvatarImageRules
import com.openmausbot.companion.avatar.PreparedAvatar
import com.openmausbot.companion.core.AvatarCrop
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotProfilePatch
import com.openmausbot.companion.core.ChatMode
import com.openmausbot.companion.core.ConfigStatus
import com.openmausbot.companion.core.ConversationRouting
import com.openmausbot.companion.core.EngineUsageLimit
import com.openmausbot.companion.core.Instance
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.RoutinesResponse
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.Voice
import com.openmausbot.companion.core.VoiceProvider
import com.openmausbot.companion.core.displayTitle
import com.openmausbot.companion.core.forTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class BotSettingsWrite { MODEL, PROFILE, NOTIFICATIONS }

private enum class BotSettingsPage { HOME, MODEL, VOICE, PROFILE }

private data class BotSettingsFeedback(val text: String, val error: Boolean = false)

private const val AVATAR_TAB_MASCOT = "mascot"
private const val AVATAR_TAB_GENERATE = "generate"
private const val AVATAR_TAB_UPLOAD = "upload"

private fun initialAvatarTab(bot: Bot): String =
    if (bot.avatarUrl != null && (bot.avatarCrop ?: AvatarCrop.MASCOT) != AvatarCrop.MASCOT) {
        AVATAR_TAB_UPLOAD
    } else {
        AVATAR_TAB_MASCOT
    }

/**
 * The paired-safe subset of bot settings — the port of
 * `ios/App/AgentProfileView.swift`.
 *
 * The model, identity, avatar, notifications and the renderer-neutral voice
 * choice. Shared provider keys stay on the computer: this sheet sees the model
 * catalog and configured / not configured, and offers no field that could
 * carry a key.
 */
@Composable
internal fun AgentProfileSheet(
    bot: Bot,
    onDismiss: () -> Unit,
    onOpenOverview: (String) -> Unit,
    onOpenThreads: (() -> Unit)?,
    onOpenRoutines: (String) -> Unit,
    onShareTranscript: () -> Unit,
) {
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val palette = studioPalette()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val player = environment.voicePreview

    // The record the sheet was opened on, so the form has an origin even after
    // the fleet drops the agent; `current` is what every action is applied to.
    val opened = remember { bot }
    val current = state.bot(opened.id) ?: opened
    val currentTask = current.forTask(opened.threadId)

    var form by rememberSaveable(stateSaver = ProfileFormSaver) {
        mutableStateOf(ProfileForm.of(opened))
    }
    var baseline by rememberSaveable(stateSaver = ProfileFormSaver) {
        mutableStateOf(ProfileForm.of(opened))
    }
    var prompt by rememberSaveable { mutableStateOf("") }
    var avatarTab by rememberSaveable { mutableStateOf(initialAvatarTab(opened)) }
    var voices by remember { mutableStateOf<List<Voice>>(emptyList()) }
    var config by remember { mutableStateOf<ConfigStatus?>(null) }
    var busy by remember { mutableStateOf(false) }
    var switchingEngine by remember { mutableStateOf(false) }
    var pendingWrite by remember { mutableStateOf<BotSettingsWrite?>(null) }
    var modelFeedback by remember { mutableStateOf<BotSettingsFeedback?>(null) }
    var profileFeedback by remember { mutableStateOf<BotSettingsFeedback?>(null) }
    var homeFeedback by remember { mutableStateOf<BotSettingsFeedback?>(null) }
    var pageName by rememberSaveable { mutableStateOf(BotSettingsPage.HOME.name) }
    val page = BotSettingsPage.entries.firstOrNull { it.name == pageName } ?: BotSettingsPage.HOME
    val controlsEnabled = !busy && pendingWrite == null
    val profileDirty = form != ProfileRules.applyLoadedConfig(baseline, config)

    fun editProfile(next: ProfileForm) {
        form = next
        profileFeedback = null
    }

    // The Model section. The draft survives rotation; the catalog is reloaded.
    var instances by remember { mutableStateOf<List<Instance>>(emptyList()) }
    var modelsLoaded by remember { mutableStateOf(false) }
    val connection by session.connection.collectAsState()
    val chatModeFlow = remember(environment.chatPreferences, connection?.id, opened.id) {
        environment.chatPreferences.chatModeFlow(connection?.id, opened.id)
    }
    val chatMode by chatModeFlow.collectAsState()
    var usage by remember(connection) { mutableStateOf<List<EngineUsageLimit>>(emptyList()) }
    val connectionStatus by session.status.collectAsState()
    val connectionId = connection?.id
    val canShowRoutines = connectionId != null &&
        connectionStatus != Session.Status.Unauthorized && connectionStatus != Session.Status.Unpaired
    var routines by remember(session, connectionId) { mutableStateOf<RoutinesResponse?>(null) }
    LaunchedEffect(connection) {
        usage = session.engineUsageLimits().orEmpty()
    }
    LaunchedEffect(session, connectionId, connectionStatus) {
        if (!canShowRoutines) {
            routines = null
            return@LaunchedEffect
        }
        if (routines == null) routines = session.cachedRoutines()
        if (connectionStatus == Session.Status.Live) {
            session.loadRoutines(reuseFresh = true) { code ->
                if (code == 401 || code == 403) routines = null
            }?.let { routines = it }
        }
    }
    val matchingRoutines = remember(routines, opened.id, canShowRoutines) {
        routines?.takeIf { canShowRoutines }?.routines?.filter { routine ->
            routine.botId == opened.id || routine.botIds?.contains(opened.id) == true
        }
    }
    var savedModel by remember { mutableStateOf(opened.modelSelection) }
    var selectedInstanceId by rememberSaveable { mutableStateOf(opened.modelSelection.instanceId) }
    var selectedModelId by rememberSaveable { mutableStateOf(opened.modelSelection.model) }
    // "" is the engine default; the picker has no null row.
    var selectedEffort by rememberSaveable { mutableStateOf(opened.modelSelection.effort.orEmpty()) }
    val selectedInstance = instances.firstOrNull { it.instanceId == selectedInstanceId }
    val modelDraft = ModelSelection(selectedInstanceId, selectedModelId, selectedEffort.ifEmpty { null })
    val modelSubtitle = ModelRules.selectedModelLabel(instances, savedModel)
    val currentThreadTitle = run {
        val threadId = opened.threadId
        when {
            ConversationRouting.isMainThread(current, threadId) -> "Main chat"
            else -> current.tasks?.firstOrNull { it.threadId == threadId }?.displayTitle
                ?: "Untitled thread"
        }
    }
    val routinesSubtitle = ProfileRules.routineSummary(
        matchingRoutines?.size,
        matchingRoutines?.count { it.enabled },
    )
    val avatarCropOptions = listOf(AvatarCrop.CIRCLE, AvatarCrop.ROUNDED, AvatarCrop.SQUARE)
    val avatarTabIndex = when (avatarTab) {
        AVATAR_TAB_GENERATE -> 1
        AVATAR_TAB_UPLOAD -> 2
        else -> 0
    }

    fun liveBot(): Bot = session.state.value.bot(opened.id) ?: opened

    fun showModel(selection: ModelSelection) {
        modelFeedback = null
        selectedInstanceId = selection.instanceId
        selectedModelId = selection.model
        selectedEffort = selection.effort.orEmpty()
    }

    fun toggleNotifications(next: Boolean) {
        if (pendingWrite != null) return
        val target = liveBot()
        pendingWrite = BotSettingsWrite.NOTIFICATIONS
        homeFeedback = null
        focus.clearFocus()
        scope.launch {
            try {
                val updated = session.updateProfile(
                    BotProfilePatch(notifications = next),
                    target,
                ) { error ->
                    homeFeedback = BotSettingsFeedback(
                        writeFailureText(error, "Couldn’t update notifications. Try again."),
                        error = true,
                    )
                }
                if (updated != null) {
                    val saved = updated.notifications
                    form = form.copy(notifications = saved)
                    baseline = baseline.copy(notifications = saved)
                    homeFeedback = BotSettingsFeedback("Notifications updated")
                } else if (homeFeedback == null) {
                    homeFeedback = BotSettingsFeedback(
                        "Couldn’t update notifications. Check the connection and try again.",
                        error = true,
                    )
                }
            } finally {
                pendingWrite = null
            }
        }
    }

    fun useMascot() {
        if (pendingWrite != null) return
        scope.launch {
            busy = true
            try {
                val updated = session.updateProfile(
                    BotProfilePatch(
                        avatarUrl = BotProfilePatch.AvatarURL.Clear,
                        avatarCrop = AvatarCrop.MASCOT,
                    ),
                    liveBot(),
                )
                if (updated != null) {
                    val crop = updated.avatarCrop ?: AvatarCrop.MASCOT
                    form = form.copy(crop = crop)
                    baseline = baseline.copy(crop = crop)
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val loaded = coroutineScope {
            val status = async { session.configStatus() }
            val options = async { session.voiceOptions() }
            val catalog = async { session.modelInstances() }
            Triple(status.await(), options.await(), catalog.await())
        }
        config = loaded.first
        voices = loaded.second
        instances = loaded.third
        modelsLoaded = true
        // A stored "speak replies" that nothing can speak is turned off before
        // the toggle is ever drawn.
        form = ProfileRules.applyLoadedConfig(form, loaded.first)
    }

    // One preview at a time, and none that outlives this sheet.
    DisposableEffect(lifecycleOwner) {
        player.bind(lifecycleOwner)
        onDispose { player.unbind(lifecycleOwner) }
    }
    LaunchedEffect(Unit) {
        player.playbackErrors.collect { session.actionError = it }
    }

    val pickImage = rememberLauncherForActivityResult(
        remember { AvatarImagePicker.contract() },
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                when (val prepared = AvatarImagePicker.read(context.contentResolver, uri)) {
                    is PreparedAvatar.Rejected -> session.actionError = prepared.message
                    is PreparedAvatar.Ready -> {
                        val intended = AvatarImageRules.intendedUploadCrop(form.crop)
                        val updated = session.uploadAvatar(
                            data = prepared.data,
                            mime = prepared.mime,
                            forBot = liveBot(),
                            crop = intended,
                        )
                        if (updated != null) {
                            val crop = updated.avatarCrop ?: intended
                            form = form.copy(crop = crop)
                            baseline = baseline.copy(crop = crop)
                            avatarTab = AVATAR_TAB_UPLOAD
                        }
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    val dismiss = { if (pendingWrite == null) onDismiss() }

    fun saveProfile() {
        if (pendingWrite != null) return
        val patch = ProfileRules.patch(form, baseline, config)
        val target = liveBot()
        pendingWrite = BotSettingsWrite.PROFILE
        profileFeedback = null
        focus.clearFocus()
        scope.launch {
            try {
                val updated = session.updateProfile(patch, target) { error ->
                    profileFeedback = BotSettingsFeedback(
                        writeFailureText(error, "Couldn’t save the profile. Try again."),
                        error = true,
                    )
                }
                if (updated != null) {
                    baseline = ProfileForm.of(updated)
                    form = ProfileRules.applyLoadedConfig(baseline, config)
                    profileFeedback = BotSettingsFeedback("Profile saved")
                } else if (profileFeedback == null) {
                    profileFeedback = BotSettingsFeedback("Couldn’t save the profile. Check the connection and try again.", error = true)
                }
            } finally {
                pendingWrite = null
            }
        }
    }

    fun goBack() {
        if (pendingWrite != null) return
        if (page == BotSettingsPage.HOME) dismiss() else pageName = BotSettingsPage.HOME.name
    }

    Dialog(
        onDismissRequest = { goBack() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler { goBack() }
        Box(modifier = Modifier.fillMaxSize()) {
            StudioBackdrop {
                when (page) {
                    BotSettingsPage.HOME -> {
                        StudioHeader(title = "Bot settings", onBack = dismiss)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            BotSettingsHero(
                                name = current.name,
                                role = current.title,
                                editEnabled = pendingWrite == null,
                                onEdit = {
                                    homeFeedback = null
                                    pageName = BotSettingsPage.PROFILE.name
                                },
                            ) {
                                BotAvatar(
                                    bot = current.copy(avatarCrop = form.crop),
                                    size = 88.dp,
                                    state = MausState.HAPPY,
                                    contentDescription = "${current.name} avatar",
                                )
                            }
                            BotSettingsGroup {
                                BotSettingsRow(
                                    icon = R.drawable.ic_studio_overview,
                                    tone = StudioTone.BLUE,
                                    title = "Overview",
                                    trailing = "What ${current.name} does",
                                    enabled = pendingWrite == null,
                                    onClick = { onOpenOverview(bot.id) },
                                )
                                BotSettingsDivider()
                                BotSettingsRow(
                                    icon = R.drawable.ic_studio_routines,
                                    tone = StudioTone.PINK,
                                    title = "Routines",
                                    trailing = routinesSubtitle,
                                    enabled = pendingWrite == null,
                                    onClick = { onOpenRoutines(bot.id) },
                                )
                            }
                            BotSettingsGroup(caption = "Configure bot") {
                                BotSettingsRow(
                                    icon = R.drawable.ic_studio_model,
                                    tone = StudioTone.MINT,
                                    title = "Model",
                                    trailing = modelSubtitle.substringAfterLast(" · "),
                                    enabled = pendingWrite == null,
                                    onClick = { pageName = BotSettingsPage.MODEL.name },
                                )
                                BotSettingsDivider()
                                BotSettingsRow(
                                    icon = R.drawable.ic_studio_voice,
                                    tone = StudioTone.ORANGE,
                                    title = "Voice",
                                    trailing = ProfileRules.voiceSummary(form.speakReplies),
                                    enabled = pendingWrite == null,
                                    onClick = { pageName = BotSettingsPage.VOICE.name },
                                )
                                BotSettingsDivider()
                                ChoicePicker(
                                    label = "Chat mode",
                                    leadingIcon = R.drawable.ic_studio_threads,
                                    choices = listOf(
                                        VoiceChoice(
                                            id = ChatMode.MAIN.wireValue,
                                            label = "Main chat",
                                            detail = "One conversation. Older threads stay searchable.",
                                            enabled = true,
                                        ),
                                        VoiceChoice(
                                            id = ChatMode.MULTIPLE.wireValue,
                                            label = "Multiple threads",
                                            detail = "Keep separate threads and pick up where you left off.",
                                            enabled = true,
                                        ),
                                    ),
                                    selected = chatMode.wireValue,
                                    enabled = pendingWrite == null,
                                    markSelection = true,
                                    onSelect = { mode ->
                                        val next = ChatMode.fromWire(mode)
                                        if (next != chatMode) {
                                            environment.chatPreferences.setChatMode(connection?.id, opened.id, next)
                                        }
                                    },
                                )
                                if (onOpenThreads != null && chatMode == ChatMode.MULTIPLE) {
                                    BotSettingsDivider()
                                    BotSettingsRow(
                                        icon = R.drawable.ic_studio_threads,
                                        tone = StudioTone.VIOLET,
                                        title = "Threads",
                                        trailing = currentThreadTitle,
                                        enabled = pendingWrite == null,
                                        onClick = onOpenThreads,
                                    )
                                }
                            }
                            BotNotificationsCard(
                                checked = form.notifications,
                                enabled = pendingWrite == null,
                                footer = ProfileRules.notificationsFooter(current.name),
                                onCheckedChange = ::toggleNotifications,
                            )
                            homeFeedback?.let { feedback ->
                                WriteFeedback(
                                    feedback = feedback,
                                    modifier = Modifier.padding(horizontal = StudioGutter + 4.dp),
                                )
                            }
                        }
                    }

                    BotSettingsPage.MODEL -> {
                        StudioHeader(
                            title = "Model",
                            onBack = { if (pendingWrite == null) pageName = BotSettingsPage.HOME.name },
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = ModelRules.scopeNote(current.name),
                                color = palette.sub,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                            BotSettingsGroup(caption = "Thread model", footer = ModelRules.FOOTER) {
                                val instanceChoices = ModelRules.instanceChoices(instances, savedModel)
                                if (!modelsLoaded) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 52.dp)
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(
                                            ModelRules.LOADING,
                                            color = palette.ink,
                                            fontSize = 15.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                    }
                                } else if (instanceChoices.isEmpty()) {
                                    Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        IconNote(text = ModelRules.NONE_AVAILABLE, icon = Icons.Filled.Warning)
                                    }
                                } else {
                                    val providerRows = buildList {
                                        if (ModelRules.providerMissing(instances, selectedInstanceId)) {
                                            add(
                                                VoiceChoice(
                                                    id = selectedInstanceId,
                                                    label = ModelRules.CURRENT_PROVIDER_UNAVAILABLE,
                                                    detail = null,
                                                    enabled = false,
                                                ),
                                            )
                                        }
                                        instanceChoices.forEach {
                                            add(
                                                VoiceChoice(
                                                    id = it.instanceId,
                                                    label = ModelRules.instanceLabel(it),
                                                    detail = usage.firstOrNull { limit -> limit.engine == it.instanceId }?.summary(),
                                                    enabled = it.snapshot.isAvailable,
                                                ),
                                            )
                                        }
                                    }
                                    ChoicePicker(
                                        label = "Provider",
                                        choices = providerRows,
                                        selected = selectedInstanceId,
                                        enabled = controlsEnabled,
                                        markSelection = true,
                                        onSelect = { id ->
                                            val instance = instances.firstOrNull { it.instanceId == id }
                                            if (instance != null) showModel(ModelRules.defaultsFor(instance, savedModel))
                                        },
                                    )
                                    usage.firstOrNull { it.engine == selectedInstanceId }?.let { limit ->
                                        Text(
                                            text = limit.summary(),
                                            color = palette.sub,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                                        )
                                    }
                                    BotSettingsDivider()
                                    ChoicePicker(
                                        label = "Model",
                                        choices = ModelRules.modelChoices(selectedInstance, selectedModelId).map {
                                            VoiceChoice(id = it.id, label = it.label, detail = null, enabled = true)
                                        },
                                        selected = selectedModelId,
                                        enabled = controlsEnabled && selectedInstance?.snapshot?.isAvailable == true,
                                        markSelection = true,
                                        onSelect = { showModel(modelDraft.copy(model = it)) },
                                    )
                                    val effortLevels = ModelRules.effortLevels(selectedInstance)
                                    if (effortLevels.isNotEmpty()) {
                                        BotSettingsDivider()
                                        ChoicePicker(
                                            label = "Reasoning effort",
                                            choices = buildList {
                                                add(VoiceChoice(id = "", label = ModelRules.DEFAULT_EFFORT_LABEL, detail = null, enabled = true))
                                                effortLevels.forEach {
                                                    add(VoiceChoice(id = it, label = ModelRules.effortLabel(it), detail = null, enabled = true))
                                                }
                                            },
                                            selected = selectedEffort,
                                            enabled = controlsEnabled,
                                            markSelection = true,
                                            onSelect = { showModel(modelDraft.copy(effort = it.ifEmpty { null })) },
                                        )
                                    }
                                    ModelRules.note(currentTask?.busy, selectedInstance)?.let { note ->
                                        BotSettingsDivider()
                                        Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                            IconNote(text = note, icon = Icons.Filled.Info)
                                        }
                                    }
                                    modelFeedback?.let { feedback ->
                                        Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                            WriteFeedback(feedback)
                                        }
                                    }
                                    if (modelDraft != savedModel || pendingWrite == BotSettingsWrite.MODEL) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.End,
                                        ) {
                                            StudioButton(
                                                text = if (pendingWrite == BotSettingsWrite.MODEL) "Applying…" else "Apply model",
                                                enabled = controlsEnabled && currentTask != null && ModelRules.canApply(
                                                    loaded = modelsLoaded,
                                                    botBusy = currentTask?.busy,
                                                    instance = selectedInstance,
                                                    draft = modelDraft,
                                                    saved = savedModel,
                                                ),
                                                onClick = {
                                                    val target = liveBot().forTask(opened.threadId)
                                                    if (pendingWrite == null && target != null) {
                                                        pendingWrite = BotSettingsWrite.MODEL
                                                        modelFeedback = null
                                                        focus.clearFocus()
                                                        scope.launch {
                                                            try {
                                                                val updated = session.updateModel(modelDraft, target) { error ->
                                                                    modelFeedback = BotSettingsFeedback(
                                                                        writeFailureText(error, "Couldn’t apply the model. Try again."),
                                                                        error = true,
                                                                    )
                                                                }
                                                                if (updated != null) {
                                                                    savedModel = updated.modelSelection
                                                                    showModel(updated.modelSelection)
                                                                    modelFeedback = BotSettingsFeedback("Model applied")
                                                                } else if (modelFeedback == null) {
                                                                    modelFeedback = BotSettingsFeedback("Couldn’t apply the model. Check the connection and try again.", error = true)
                                                                }
                                                            } finally {
                                                                pendingWrite = null
                                                            }
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    BotSettingsPage.VOICE -> {
                        StudioHeader(
                            title = "Voice",
                            onBack = { if (pendingWrite == null) pageName = BotSettingsPage.HOME.name },
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = ProfileRules.voiceScopeNote(current.name),
                                color = palette.sub,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                            VoiceSection(
                                config = config,
                                enabled = controlsEnabled,
                                switching = switchingEngine,
                                onSwitchEngine = { next ->
                                    // The desktop's Voice engine group: one field of the
                                    // ordinary config write, then a fresh voice list,
                                    // because every engine names its own voices.
                                    if (!controlsEnabled || switchingEngine || config?.voiceProvider == next) return@VoiceSection
                                    scope.launch {
                                        switchingEngine = true
                                        try {
                                            val updated = session.switchVoiceProvider(next)
                                            if (updated != null) {
                                                val (resetForm, resetBaseline) = ProfileRules.afterVoiceProviderSwitch(
                                                    form = form,
                                                    baseline = baseline,
                                                    config = updated,
                                                )
                                                form = resetForm
                                                baseline = resetBaseline
                                                config = updated
                                                // Never render or preview the previous
                                                // provider's identifiers while reloading.
                                                voices = emptyList()
                                                voices = session.voiceOptions()
                                            }
                                        } finally {
                                            switchingEngine = false
                                        }
                                    }
                                },
                            ) {
                                ChoicePicker(
                                    label = "Voice",
                                    choices = ProfileRules.voiceChoices(config, voices, form.voice),
                                    selected = form.voice,
                                    enabled = controlsEnabled,
                                    markSelection = true,
                                    onSelect = { editProfile(form.copy(voice = it)) },
                                )
                                BotSettingsDivider()
                                SwitchRow(
                                    label = "Speak replies for ${current.name}",
                                    checked = form.speakReplies,
                                    enabled = controlsEnabled && ProfileRules.selectedVoiceCanSpeak(config, form.voice),
                                    onCheckedChange = { editProfile(form.copy(speakReplies = it)) },
                                )
                                BotSettingsDivider()
                                ActionRow(
                                    text = "Preview ${current.name}’s voice",
                                    painter = R.drawable.ic_volume_up,
                                    enabled = controlsEnabled && ProfileRules.canPreview(busy, config, form.voice),
                                    onClick = {
                                        scope.launch {
                                            if (!ProfileRules.selectedVoiceCanSpeak(config, form.voice)) {
                                                session.actionError = ProfileRules.PREVIEW_REFUSED
                                                return@launch
                                            }
                                            busy = true
                                            try {
                                                val data = session.previewVoice(form.voice, liveBot())
                                                    ?: return@launch
                                                // `rememberCoroutineScope` dispatches on
                                                // main, and starting a preview reaches
                                                // MediaPlayer.prepare(), which blocks
                                                // until the source is decodable. The
                                                // controller serialises every transition
                                                // on its own lock and its callbacks are
                                                // delivered on the main Looper, so it is
                                                // safe to start from a worker; the result
                                                // lands back on main to be reported.
                                                val failure = withContext(Dispatchers.IO) {
                                                    player.play(data)
                                                }
                                                failure?.let { session.actionError = it }
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                )
                                ProfileRules.pickAVoiceHint(config, form.voice)?.let { hint ->
                                    Box(modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
                                        IconNote(text = hint, icon = Icons.Filled.Info)
                                    }
                                }
                            }
                        }
                        BotProfileSaveBar(
                            showButton = profileDirty || pendingWrite == BotSettingsWrite.PROFILE,
                            canSave = controlsEnabled && !switchingEngine && ProfileRules.canSave(form, busy),
                            saving = pendingWrite == BotSettingsWrite.PROFILE,
                            feedback = profileFeedback,
                            onSave = { saveProfile() },
                        )
                    }

                    BotSettingsPage.PROFILE -> {
                        StudioHeader(
                            title = "Bot profile",
                            onBack = { if (pendingWrite == null) pageName = BotSettingsPage.HOME.name },
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 6.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            BotSettingsGroup(caption = "Avatar") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp, bottom = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    BotAvatar(
                                        bot = current.copy(avatarCrop = form.crop),
                                        size = 108.dp,
                                        state = MausState.HAPPY,
                                        contentDescription = "${current.name} avatar",
                                    )
                                    Text(
                                        text = ProfileRules.avatarSummary(current.avatarUrl != null, form.crop),
                                        color = palette.sub,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                    )
                                }
                                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                                    SettingsStudioSegment(
                                        options = listOf("Mascot", "Generate", "Upload"),
                                        selectedIndex = avatarTabIndex,
                                        enabled = controlsEnabled,
                                        onSelect = { index ->
                                            avatarTab = when (index) {
                                                1 -> AVATAR_TAB_GENERATE
                                                2 -> AVATAR_TAB_UPLOAD
                                                else -> AVATAR_TAB_MASCOT
                                            }
                                        },
                                    )
                                }
                                BotSettingsDivider()
                                when (avatarTab) {
                                    AVATAR_TAB_MASCOT -> Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = if (current.avatarUrl != null) {
                                                "Switch back to the built-in mascot. Your uploaded image will be removed."
                                            } else {
                                                "This bot is using its mascot."
                                            },
                                            color = palette.sub,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                        )
                                        if (current.avatarUrl != null) {
                                            ActionRow(
                                                text = "Use mascot",
                                                icon = Icons.Filled.Delete,
                                                enabled = controlsEnabled,
                                                destructive = true,
                                                onClick = { useMascot() },
                                            )
                                        }
                                    }

                                    AVATAR_TAB_GENERATE -> Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        SettingsStudioField(
                                            value = prompt,
                                            onValueChange = { prompt = it },
                                            label = "Art direction",
                                            placeholder = "Describe the avatar you want",
                                            enabled = controlsEnabled,
                                            singleLine = false,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        ActionRow(
                                            text = "Generate on computer",
                                            painter = R.drawable.ic_sparkles,
                                            enabled = controlsEnabled && ProfileRules.canGenerate(busy, config, prompt),
                                            onClick = {
                                                scope.launch {
                                                    busy = true
                                                    try {
                                                        val intended = AvatarImageRules.intendedUploadCrop(form.crop)
                                                        val generated = session.generateAvatar(
                                                            ProfileRules.generatePrompt(prompt),
                                                            liveBot(),
                                                        ) ?: return@launch
                                                        // Generation picks a safe crop server-side;
                                                        // the selector is the user's explicit choice,
                                                        // so persist it against the returned
                                                        // attachment rather than leaving the two out
                                                        // of sync.
                                                        val updated = session.updateProfile(
                                                            BotProfilePatch(avatarCrop = intended),
                                                            generated,
                                                        )
                                                        val crop = if (updated != null) {
                                                            updated.avatarCrop ?: intended
                                                        } else {
                                                            // Generation itself succeeded: reflect its
                                                            // authoritative fallback rather than
                                                            // claiming the requested crop was saved.
                                                            generated.avatarCrop ?: AvatarCrop.MASCOT
                                                        }
                                                        form = form.copy(crop = crop)
                                                        baseline = baseline.copy(crop = crop)
                                                        avatarTab = AVATAR_TAB_UPLOAD
                                                    } finally {
                                                        busy = false
                                                    }
                                                }
                                            },
                                        )
                                        Text(
                                            text = ProfileRules.generateFooter(config),
                                            color = palette.sub,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                        )
                                    }

                                    else -> Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(palette.wash)
                                                .border(1.dp, palette.line, RoundedCornerShape(16.dp))
                                                .clickable(enabled = controlsEnabled, role = Role.Button) {
                                                    pickImage.launch(AvatarImagePicker.request())
                                                }
                                                .padding(horizontal = 12.dp, vertical = 18.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.AddCircle,
                                                contentDescription = null,
                                                tint = palette.violet,
                                                modifier = Modifier.size(26.dp),
                                            )
                                            Text(
                                                text = "Upload image",
                                                color = palette.ink,
                                                fontSize = 15.sp,
                                                lineHeight = 20.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = "PNG, JPEG, GIF, or WebP · up to 10 MB",
                                                color = palette.sub,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                        if (current.avatarUrl != null) {
                                            ActionRow(
                                                text = "Use mascot",
                                                icon = Icons.Filled.Delete,
                                                enabled = controlsEnabled,
                                                destructive = true,
                                                onClick = { useMascot() },
                                            )
                                        }
                                        if (current.avatarUrl != null || form.crop != AvatarCrop.MASCOT) {
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(
                                                    text = "Shape",
                                                    color = palette.sub,
                                                    fontSize = 13.sp,
                                                    lineHeight = 18.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 4.dp),
                                                )
                                                SettingsStudioSegment(
                                                    options = avatarCropOptions.map(ProfileRules::cropLabel),
                                                    selectedIndex = avatarCropOptions.indexOf(form.crop),
                                                    enabled = controlsEnabled && current.avatarUrl != null,
                                                    onSelect = { index ->
                                                        editProfile(form.copy(crop = avatarCropOptions[index]))
                                                    },
                                                )
                                                if (current.avatarUrl == null) {
                                                    Text(
                                                        text = "Upload an image to choose its shape.",
                                                        color = palette.sub,
                                                        fontSize = 13.sp,
                                                        lineHeight = 18.sp,
                                                        modifier = Modifier.padding(horizontal = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = ProfileRules.AVATAR_FOOTER,
                                            color = palette.sub,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                        )
                                    }
                                }
                            }
                            BotSettingsGroup(caption = "Identity") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    SettingsStudioField(
                                        value = form.name,
                                        onValueChange = { editProfile(form.copy(name = it)) },
                                        label = "Name",
                                        enabled = controlsEnabled,
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.Words,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    SettingsStudioField(
                                        value = form.title,
                                        onValueChange = { editProfile(form.copy(title = it)) },
                                        label = "Title",
                                        enabled = controlsEnabled,
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    SettingsStudioField(
                                        value = form.description,
                                        onValueChange = { editProfile(form.copy(description = it)) },
                                        label = "What this bot does",
                                        placeholder = "Describe what this bot does",
                                        enabled = controlsEnabled,
                                        singleLine = false,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                        BotProfileSaveBar(
                            showButton = profileDirty || pendingWrite == BotSettingsWrite.PROFILE,
                            canSave = controlsEnabled && !switchingEngine && ProfileRules.canSave(form, busy),
                            saving = pendingWrite == BotSettingsWrite.PROFILE,
                            feedback = profileFeedback,
                            onSave = { saveProfile() },
                        )
                    }
                }
            }
            if (busy) {
                Box(
                    modifier = Modifier.matchParentSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(44.dp))
                }
            }
        }
    }
}

@Composable
private fun BotSettingsHero(
    name: String,
    role: String,
    editEnabled: Boolean,
    onEdit: () -> Unit,
    avatar: @Composable () -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        avatar()
        Text(
            text = name,
            color = palette.ink,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (role.isNotBlank()) {
            Text(
                text = role,
                color = palette.sub,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(modifier = Modifier.height(1.dp))
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .alpha(if (editEnabled) 1f else 0.45f)
                .clip(RoundedCornerShape(999.dp))
                .background(palette.wash)
                .clickable(enabled = editEnabled, role = Role.Button, onClick = onEdit)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = null,
                tint = palette.ink,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Edit",
                color = palette.ink,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun BotNotificationsCard(
    checked: Boolean,
    enabled: Boolean,
    footer: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = studioPalette()
    BotSettingsGroup(footer = footer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Notifications",
                    color = palette.ink,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.canvas,
                    checkedTrackColor = palette.ink,
                    uncheckedThumbColor = palette.sub,
                    uncheckedTrackColor = palette.wash,
                ),
            )
        }
    }
}

@Composable
private fun BotProfileSaveBar(
    showButton: Boolean,
    canSave: Boolean,
    saving: Boolean,
    feedback: BotSettingsFeedback?,
    onSave: () -> Unit,
) {
    if (showButton || feedback != null) {
        val palette = studioPalette()
        HorizontalDivider(color = palette.line)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            feedback?.let { WriteFeedback(it) }
            if (showButton) {
                StudioButton(
                    text = if (saving) "Saving…" else "Save profile changes",
                    enabled = canSave,
                    onClick = onSave,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}

@Composable
private fun WriteFeedback(
    feedback: BotSettingsFeedback,
    modifier: Modifier = Modifier,
) {
    Text(
        text = feedback.text,
        style = MaterialTheme.typography.bodySmall,
        color = if (feedback.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .padding(vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** A quiet label and selected-value row that opens the shared searchable picker sheet. */
@Composable
internal fun ChoicePicker(
    label: String,
    choices: List<VoiceChoice>,
    selected: String,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    markSelection: Boolean = false,
    leadingIcon: Int? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val palette = studioPalette()
    val selectedLabel = choices.firstOrNull { it.id == selected }?.label.orEmpty()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button) { expanded = true }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) SettingsStudioTile(icon = leadingIcon, tone = StudioTone.VIOLET, size = 34)
        Text(
            text = label,
            color = palette.ink,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = if (leadingIcon != null) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = selectedLabel.ifEmpty { "—" },
            color = palette.sub,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 170.dp),
        )
        Icon(
            painter = painterResource(R.drawable.ic_studio_chevron_right),
            contentDescription = null,
            tint = palette.sub,
            modifier = Modifier.size(19.dp),
        )
    }
    if (expanded && enabled) {
        ChoiceOptionsSheet(
            title = label,
            choices = choices,
            selected = selected,
            onDismiss = { expanded = false },
            onSelect = {
                expanded = false
                onSelect(it)
            },
        )
    }
}

/**
 * The Voice section: its words, and which of them stand in for the picker.
 *
 * Both come from one [ProfileRules.voiceCopy] call, so the branch and the
 * sentence explaining it cannot disagree. This exists as its own composable
 * because the defect it guards lives in the composition rather than in any
 * value a rule returns — the screen once drew a correct sentence in the wrong
 * slot with the whole suite green — and, like `DataTableCard`, the assertion
 * has to be over what is mounted. `VoiceSectionWiringTest` mounts exactly this.
 *
 * The engine picker rides above the branch: like the desktop's Voice engine
 * group it is drawn in every state, because switching away is how you repair
 * an engine whose credential is missing.
 */
@Composable
internal fun VoiceSection(
    config: ConfigStatus?,
    enabled: Boolean = true,
    switching: Boolean = false,
    onSwitchEngine: (VoiceProvider) -> Unit = {},
    canSpeak: @Composable () -> Unit,
) {
    val copy = ProfileRules.voiceCopy(config)
    FormSection(header = "Voice", footer = copy.footer) {
        ChoicePicker(
            label = "Voice engine",
            choices = ProfileRules.providerChoices(),
            selected = (config?.voiceProvider ?: VoiceProvider.ELEVENLABS).wire,
            onSelect = { next -> onSwitchEngine(VoiceProvider.fromWire(next)) },
            enabled = enabled && !switching,
        )
        if (copy.unconfiguredNotice != null) {
            IconNote(text = copy.unconfiguredNotice, painter = R.drawable.ic_volume_off)
        } else {
            canSpeak()
        }
    }
}

@Composable
internal fun FormSection(
    header: String?,
    footer: String? = null,
    contentHorizontalPadding: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        header?.let {
            Text(
                text = it.uppercase(),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.sub,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surface, RoundedCornerShape(20.dp))
                .border(1.dp, palette.line, RoundedCornerShape(20.dp))
                .padding(horizontal = contentHorizontalPadding, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
        footer?.let {
            Text(
                text = it,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = palette.sub,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** A `Button` row of a Form: full width, left aligned, hit at 48 dp. */
@Composable
internal fun ActionRow(
    text: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    painter: Int? = null,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val tone = actionTone(icon, painter)
    val textColor = when {
        !enabled -> palette.sub.copy(alpha = 0.5f)
        destructive -> palette.danger
        icon == null && painter == null -> palette.violet
        else -> palette.ink
    }
    val iconColor = when {
        !enabled -> palette.sub.copy(alpha = 0.5f)
        destructive -> palette.danger
        tone != null -> palette.toneForeground(tone)
        else -> palette.violet
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            icon != null -> Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(20.dp),
            )
            painter != null -> Icon(
                painter = painterResource(painter),
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = text,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun actionTone(icon: ImageVector?, painter: Int?): StudioTone? = when {
    painter == R.drawable.ic_studio_threads -> StudioTone.VIOLET
    painter == R.drawable.ic_volume_up -> StudioTone.ORANGE
    painter == R.drawable.ic_sparkles -> StudioTone.MINT
    painter == R.drawable.ic_display -> StudioTone.BLUE
    painter == R.drawable.ic_cloud -> StudioTone.MINT
    icon == Icons.Filled.AddCircle -> StudioTone.BLUE
    else -> null
}

/** A `Toggle` row: the whole line switches, and it is 48 dp tall. */
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) palette.ink else palette.sub.copy(alpha = 0.5f),
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.canvas,
                checkedTrackColor = palette.ink,
                uncheckedThumbColor = palette.sub,
                uncheckedTrackColor = palette.wash,
            ),
        )
    }
}

/** SwiftUI's `Label(_, systemImage:)` in its quiet, informational form. */
@Composable
internal fun IconNote(
    text: String,
    icon: ImageVector? = null,
    painter: Int? = null,
    tint: Color = Color.Unspecified,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val resolved = if (tint == Color.Unspecified) secondaryTint else tint
        when {
            icon != null -> Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolved,
                modifier = Modifier.size(18.dp),
            )
            painter != null -> Icon(
                painter = painterResource(painter),
                contentDescription = null,
                tint = resolved,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(text = text, fontSize = 13.sp, color = resolved)
    }
}

/** Rotation must not throw away a half-typed profile. */
private val ProfileFormSaver = listSaver<ProfileForm, Any>(
    save = {
        listOf(
            it.name,
            it.title,
            it.description,
            it.notifications,
            it.crop.name,
            it.voice,
            it.speakReplies,
        )
    },
    restore = {
        ProfileForm(
            name = it[0] as String,
            title = it[1] as String,
            description = it[2] as String,
            notifications = it[3] as Boolean,
            crop = AvatarCrop.valueOf(it[4] as String),
            voice = it[5] as String,
            speakReplies = it[6] as Boolean,
        )
    },
)
