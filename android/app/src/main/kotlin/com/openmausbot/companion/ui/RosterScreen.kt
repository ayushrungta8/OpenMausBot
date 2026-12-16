package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.Chat
import com.openmausbot.companion.core.ChatSummary
import com.openmausbot.companion.core.Room
import com.openmausbot.companion.core.SearchHit
import com.openmausbot.companion.core.Session
import com.openmausbot.companion.core.chat
import com.openmausbot.companion.core.chatSummaries
import com.openmausbot.companion.core.displayTitle
import com.openmausbot.companion.core.forTask
import com.openmausbot.companion.core.listStamp
import com.openmausbot.companion.core.threadGroups
import com.openmausbot.companion.storage.ListDensity
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Stable
internal class HomeBotCreation(private val session: Session, private val scope: CoroutineScope) {
    var pending by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    fun create(onCreated: (Bot) -> Unit) {
        if (pending) return
        pending = true
        failure = null
        scope.launch {
            try {
                val bot = session.createBot { error ->
                    failure = writeFailureText(error, "Couldn’t create a bot.")
                }
                if (bot != null) {
                    onCreated(bot)
                } else if (failure == null) {
                    failure = "Couldn’t create a bot. Check the connection and retry."
                }
            } finally {
                pending = false
            }
        }
    }

    fun dismissFailure() {
        failure = null
    }
}

@Composable
internal fun rememberHomeBotCreation(bondGeneration: Int = 0): HomeBotCreation {
    val session = LocalCompanion.current.session
    // A local destination change must not release the duplicate-tap guard
    // while the computer is still handling the first POST.
    return key(session, bondGeneration) {
        val scope = rememberCoroutineScope()
        remember { HomeBotCreation(session, scope) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RosterScreen(
    navigator: CompanionNavigator,
    botCreation: HomeBotCreation = rememberHomeBotCreation(),
    homeAgenda: HomeAgenda? = null,
) {
    val palette = studioPalette()
    val environment = LocalCompanion.current
    val session = environment.session
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val status by session.status.collectAsState()
    // The same preference the transcript folds by, from the same store: a reader
    // who turned activity off must not still read tool names here.
    val activityDetail by environment.chatPreferences.activityDetail.collectAsState()
    val showBotCards by environment.chatPreferences.showBotCards.collectAsState()
    val listDensity by environment.chatPreferences.listDensity.collectAsState()

    var bar by rememberSaveable(stateSaver = RosterBarSaver) { mutableStateOf(RosterBar()) }
    var messageResults by remember { mutableStateOf<Pair<String, List<SearchHit>>?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var showingUpdates by remember { mutableStateOf(false) }
    var showingHistory by remember { mutableStateOf(false) }
    var showingCreate by remember { mutableStateOf(false) }
    var showingNewGroup by remember { mutableStateOf(false) }
    var showingNewSection by remember { mutableStateOf(false) }
    var expandedBots by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var collapsedFolders by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var creatingThreads by remember { mutableStateOf(emptySet<String>()) }
    var managingThreads by remember { mutableStateOf<Chat?>(null) }

    val query = bar.query.trim()
    val connectionId = connection?.id
    val listState = rememberLazyListState()
    val defaultAgendaBotId = remember(state.bots, session, connectionId) {
        HomeUpcoming.defaultBot(state.bots, AgendaBotSelection.get(session))?.id
    }
    val canLoadUpcoming = HomeUpcoming.canLoad(status, connectionId, bar.searchOpen)
    var upcoming by remember(session, connectionId, defaultAgendaBotId) {
        mutableStateOf(homeAgenda?.upcoming(defaultAgendaBotId))
    }
    var upcomingLoaded by remember(session, connectionId, defaultAgendaBotId) {
        mutableStateOf(false)
    }
    LaunchedEffect(session, connectionId, defaultAgendaBotId, canLoadUpcoming) {
        if (!HomeUpcoming.active(session.status.value, connectionId) || defaultAgendaBotId == null) {
            upcoming = null
            upcomingLoaded = false
            return@LaunchedEffect
        }
        if (!canLoadUpcoming || upcomingLoaded) return@LaunchedEffect
        val loaded = session.loadAgenda(defaultAgendaBotId)
        val stillActive = session.connection.value?.id == connectionId &&
            session.status.value == Session.Status.Live &&
            HomeUpcoming.defaultBot(session.state.value.bots, AgendaBotSelection.get(session))?.id == defaultAgendaBotId
        if (stillActive) {
            homeAgenda?.store(defaultAgendaBotId, loaded)
            if (!listState.canScrollBackward && !listState.isScrollInProgress) listState.requestScrollToItem(0)
            upcoming = loaded?.let { HomeUpcoming.next(it) }
            upcomingLoaded = true
        }
    }
    val density = LocalDensity.current
    val cardColumns = if (LocalConfiguration.current.screenWidthDp < 360 || density.fontScale >= 1.5f) 1 else 2
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val keyboard = LocalSoftwareKeyboardController.current
    val cancelSearch = {
        keyboard?.hide()
        bar = bar.cancelSearch()
    }
    BackHandler(enabled = bar.searchOpen && !imeVisible, onBack = cancelSearch)

    // Local filtering is always on; the computer is only asked past two
    // characters and after a quiet moment (§10).
    val remoteQuery = (SearchPolicy.decide(query) as? SearchPolicy.Decision.Remote)?.query
    val currentResults = messageResults?.takeIf { it.first == remoteQuery }
    val hits = currentResults?.second.orEmpty()
    val searching = remoteQuery != null && currentResults == null
    LaunchedEffect(remoteQuery) {
        messageResults = null
        if (remoteQuery != null) {
            delay(SearchPolicy.DEBOUNCE_MILLIS)
            messageResults = remoteQuery to session.search(remoteQuery)
        }
    }

    // Folding the fleet walks every thread's transcript, so it is keyed on the
    // state and the activity level alone: typing filters the fold instead of
    // repeating it.
    val summaries = remember(state, activityDetail) { state.chatSummaries(activityDetail) }
    // Only a search has rows to filter; the unsearched roster is assembled
    // section by section below.
    val rows = remember(summaries, query, state.queuedThreadIds) {
        rosterThreadRows(summaries, query, state.queuedThreadIds)
    }
    val approvals = remember(state) { state.pendingApprovals }
    val waiting = remember(state, approvals) { RosterLayout.waitingChats(state, approvals) }
    // One pass over the fleet rather than one per row: resolving a face walks the
    // chat's visible transcript.
    val faces = remember(state, summaries) {
        summaries.associate { it.id to MausState.forChat(it.chat, state) }
    }
    val summariesById = remember(summaries) { summaries.associateBy { it.id } }
    // Hoisted out of the list: read inside a lazy item, `state` would make that
    // item's recompose scope the whole fleet.
    val needsYou = remember(state, approvals) {
        state.updates(approvals).count { it.kind == UpdateKind.NEEDS_YOU }
    }
    val attention = remember(state) { state.crossBotAttention().filter { it.task.activity == "waiting-on-you" } }
    val attentionBots = remember(attention) { attention.mapTo(mutableSetOf()) { it.botId } }
    val canCreateSection = remember(state) { SectionRules.selectable(state).isNotEmpty() }

    fun createBot() {
        val searchAtCreate = bar
        botCreation.create { bot ->
            if (scope.isActive && navigator.current == Destination.Roster &&
                bar == searchAtCreate && !showingCreate && !showingUpdates &&
                !showingNewGroup && !showingNewSection && managingThreads == null
            ) {
                haptics.play(TactileAction.CREATE_BOT_SUCCESS)
                navigator.open(Chat.BotChat(bot))
            }
        }
    }

    val entry: @Composable (ChatSummary, Boolean) -> Unit = { summary, compact ->
        val bot = (summary.chat as? Chat.BotChat)?.bot
        val expanded = bot != null && bot.id in expandedBots
        val hasMultipleThreads = remember(bot, state.queuedThreadIds) {
            bot?.threadGroups(queuedThreadIds = state.queuedThreadIds)?.sumOf { it.tasks.size }?.let { it > 1 } == true
        }
        val toggleThreads: (() -> Unit)? = if (bot != null && query.isBlank() && (hasMultipleThreads || expanded)) {
            {
                haptics.play(HapticCue.SELECT)
                expandedBots = if (expanded) expandedBots - bot.id else expandedBots + bot.id
            }
        } else null
        val waitingHere = summary.id in waiting ||
            (summary.chat is Chat.BotChat && summary.chat.id in attentionBots)
        Column {
            RosterChatRow(
                summary = summary,
                face = faces[summary.id] ?: MausState.IDLE,
                waiting = waitingHere,
                compact = compact,
                density = listDensity,
                draft = environment.chatDrafts.get(summary.chat.threadId)?.text?.trim()?.takeIf { it.isNotEmpty() },
                onToggleThreads = if (expanded) null else toggleThreads,
                onClick = {
                    navigator.open(
                        environment.chatPreferences.resolvingEntryThread(summary.chat, connection?.id),
                    )
                },
            )
            if (bot != null && (query.isNotBlank() || expanded)) {
                BotThreadTree(
                    bot = bot,
                    queuedThreadIds = state.queuedThreadIds,
                    query = query,
                    expanded = expanded,
                    collapsedFolders = collapsedFolders,
                    creating = bot.id in creatingThreads,
                    onToggle = { toggleThreads?.invoke() },
                    onToggleFolder = { key ->
                        haptics.play(HapticCue.SELECT)
                        collapsedFolders = if (key in collapsedFolders) collapsedFolders - key else collapsedFolders + key
                    },
                    onCreate = {
                        // Hoisted across bot sections and search, so moving a row
                        // cannot permit a second creation while the first is pending.
                        if (bot.id !in creatingThreads) {
                            creatingThreads = creatingThreads + bot.id
                            scope.launch {
                                try {
                                    val created = session.createTask(bot, title = null)
                                    if (created != null) {
                                        navigator.openPicked(Chat.BotChat(created))
                                    } else if (session.actionError == null) {
                                        session.actionError = "Couldn't create a thread. Check the connection and try again."
                                    }
                                } finally {
                                    creatingThreads = creatingThreads - bot.id
                                }
                            }
                        }
                    },
                    onManage = { managingThreads = Chat.BotChat(bot) },
                    onOpen = { chat ->
                        if (query.isNotBlank()) navigator.openDestination(chat)
                        else navigator.openPicked(chat)
                    },
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(palette.canvas)) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (bar.searchOpen) {
                HomeSearchHeader(onCancel = cancelSearch)
                HomeSearchField(
                    bar = bar,
                    onBar = { bar = it },
                    onSearch = { keyboard?.hide() },
                )
            } else {
                HomeAppBar(
                    needsYou = needsYou,
                    onSearch = {
                        haptics.play(TactileAction.OPEN_SEARCH)
                        bar = bar.openSearch()
                    },
                    onOpenUpdates = {
                        haptics.play(TactileAction.OPEN_UPDATES)
                        showingUpdates = true
                    },
                    onSettings = { navigator.push(Destination.Settings) },
                )
            }
            RosterConnectionIssue(status)
            if (botCreation.pending || botCreation.failure != null) {
                NewBotFeedback(
                    failure = botCreation.failure,
                    onRetry = ::createBot,
                    onDismiss = botCreation::dismissFailure,
                )
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    scope.launch {
                        refreshing = true
                        // Session.refresh waits until the stream leaves connecting
                        // (or 10s), so the spinner means what it appears to mean.
                        session.refresh()
                        refreshing = false
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val hasHomeContent = RosterLayout.listsAnyBot(summaries) ||
                    state.unsectionedChannels.isNotEmpty() ||
                    state.botChats.isNotEmpty() ||
                    state.sidebarSections.isNotEmpty()
                val nothingToList = if (bar.searchOpen) {
                    if (query.isEmpty()) {
                        status == Session.Status.Live && !hasHomeContent
                    } else {
                        rows.isEmpty() && hits.isEmpty()
                    }
                } else {
                    status == Session.Status.Live && !hasHomeContent
                }
                if (nothingToList) {
                    EmptyState(
                        title = when {
                            query.isEmpty() -> "No bots yet"
                            searching -> "Searching messages…"
                            else -> "No results"
                        },
                        description = "Bots you create on your computer show up here.".takeIf { bar.searchOpen && query.isEmpty() },
                    )
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 0.dp, bottom = 18.dp),
                ) {
                    if (bar.searchOpen) {
                        if (query.isNotEmpty() && hits.isNotEmpty()) {
                            item(key = "search-header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = StudioGutter, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HomeSectionLabel("Messages")
                                    Spacer(Modifier.weight(1f))
                                    if (searching) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = palette.sub,
                                        )
                                    }
                                }
                            }
                            items(hits, key = { it.id }) { hit ->
                                SearchHitRow(
                                    hit = hit,
                                    onClick = {
                                        scope.launch {
                                            // Session.open switches task, sets the
                                            // active branch, loads the `around` page
                                            // and focuses the message — the chat
                                            // screen honours the focus when it opens.
                                            session.open(hit)?.let {
                                                haptics.play(TactileAction.OPEN_SEARCH_RESULT)
                                                navigator.openDestination(it)
                                            }
                                        }
                                    },
                                )
                            }
                            if (rows.isNotEmpty()) {
                                item(key = "chats-label") {
                                    HomeSectionLabel(
                                        "Threads",
                                        modifier = Modifier.padding(start = StudioGutter, end = StudioGutter, top = 14.dp, bottom = 4.dp),
                                    )
                                }
                            }
                        }
                        items(rows, key = { it.chat.threadId }) { summary ->
                            entry(summary, true)
                        }
                    } else {
                        if (attention.isNotEmpty()) {
                            item(key = "attention-label") {
                                HomeSectionLabel(
                                    "Needs attention",
                                    icon = R.drawable.ic_home_bell,
                                    modifier = Modifier.padding(start = StudioGutter, end = StudioGutter, top = 2.dp, bottom = 4.dp),
                                )
                            }
                            items(attention, key = { "attention-${it.id}" }) { attentionEntry ->
                                HomeAttentionRow(
                                    entry = attentionEntry,
                                    onClick = {
                                        state.bots.firstOrNull { it.id == attentionEntry.botId }
                                            ?.let { bot -> Chat.BotChat(bot.forTask(attentionEntry.task.threadId) ?: bot) }
                                            ?.let(navigator::open)
                                    },
                                )
                            }
                        }
                        val upcomingEvent = HomeUpcoming.visible(upcoming)
                        if (upcomingEvent != null && HomeUpcoming.active(status, connectionId)) {
                            item(key = "up-next") {
                                HomeUpcomingCard(
                                    event = upcomingEvent,
                                    onClick = { navigator.push(Destination.Tasks) },
                                )
                            }
                        }
                        val favorites = buildList {
                            state.unsectionedChief?.let { summariesById[it.id] }?.let(::add)
                            addAll(state.pinnedBots.mapNotNull { summariesById[it.id] })
                        }
                        val unsectioned = (favorites + state.unsectionedBots.mapNotNull { summariesById[it.id] })
                            .distinctBy { it.id }
                        if (unsectioned.isNotEmpty()) {
                            item(key = "chats-label") {
                                HomeSectionHeader(
                                    title = "Chats",
                                    icon = R.drawable.ic_home_chat,
                                    onOpenHistory = { showingHistory = true },
                                )
                            }
                            if (showBotCards) {
                                items(unsectioned.chunked(cardColumns), key = { "cards-${it.first().id}" }) { cards ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = StudioGutter, vertical = 4.dp)
                                            .height(IntrinsicSize.Min),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        cards.forEach { summary ->
                                            BotGridCard(
                                                chat = summary.chat,
                                                face = faces[summary.id] ?: MausState.IDLE,
                                                waiting = summary.id in waiting ||
                                                    (summary.chat is Chat.BotChat && summary.chat.id in attentionBots),
                                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                            ) {
                                                navigator.open(
                                                    environment.chatPreferences.resolvingEntryThread(
                                                        summary.chat,
                                                        connection?.id,
                                                    ),
                                                )
                                            }
                                        }
                                        if (cards.size < cardColumns) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(unsectioned, key = { "bot-${it.id}" }) { summary ->
                                    entry(summary, false)
                                }
                            }
                        }
                        if (state.unsectionedChannels.isNotEmpty()) {
                            item(key = "channels") {
                                HomeGroupSection(
                                    title = RosterLayout.groupLabel(state.unsectionedChannels.size),
                                    rooms = state.unsectionedChannels,
                                    onOpen = { navigator.open(Chat.RoomChat(it)) },
                                )
                            }
                        }
                        if (state.botChats.isNotEmpty()) {
                            item(key = "bot-chats") {
                                HomeGroupSection(
                                    title = "Bot threads",
                                    rooms = state.botChats,
                                    onOpen = { navigator.open(Chat.RoomChat(it)) },
                                )
                            }
                        }
                        // Chiefs, then the section's channels, then its bots —
                        // the order of `rosterSections` in `ChatListView.swift`.
                        state.sidebarSections.forEach { section ->
                            item(key = "section-${section.id}") {
                                HomeSectionLabel(
                                    section.name,
                                    icon = R.drawable.ic_home_chat,
                                    modifier = Modifier.padding(start = StudioGutter, end = StudioGutter, top = 18.dp, bottom = 4.dp),
                                )
                            }
                            val sectionChiefs = section.chiefs.mapNotNull { summariesById[it.id] }
                            val sectionBots = section.bots.mapNotNull { summariesById[it.id] }
                            items(sectionChiefs, key = { "section-${section.id}-chief-${it.id}" }) { summary ->
                                entry(summary, false)
                            }
                            if (section.channels.isNotEmpty()) {
                                item(key = "section-${section.id}-channels") {
                                    HomeGroupSection(
                                        title = RosterLayout.groupLabel(section.channels.size),
                                        rooms = section.channels,
                                        onOpen = { navigator.open(Chat.RoomChat(it)) },
                                    )
                                }
                            }
                            items(sectionBots, key = { "section-${section.id}-bot-${it.id}" }) { summary ->
                                entry(summary, false)
                            }
                        }
                    }
                }
            }
            if (!bar.searchOpen) {
                WorkspaceTabs(
                    tasksSelected = false,
                    onHome = {},
                    onTasks = { navigator.push(Destination.Tasks) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    createExpanded = showingCreate,
                    onCreateClick = { showingCreate = true },
                    onCreateMenuChange = { showingCreate = it },
                    createMenu = {
                        DropdownMenuItem(
                            text = { Text("New bot") },
                            enabled = !botCreation.pending,
                            onClick = {
                                showingCreate = false
                                createBot()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("New group") },
                            onClick = {
                                showingCreate = false
                                haptics.play(TactileAction.START_NEW_GROUP)
                                showingNewGroup = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("New section") },
                            enabled = canCreateSection,
                            onClick = {
                                showingCreate = false
                                haptics.play(TactileAction.START_NEW_SECTION)
                                showingNewSection = true
                            },
                        )
                    },
                )
            }
        }
    }

    if (showingUpdates) {
        UpdatesSheet(
            onOpen = { chat ->
                showingUpdates = false
                navigator.openDestination(chat)
            },
            onDismiss = { showingUpdates = false },
        )
    }

    if (showingHistory) {
        HistorySheet(
            onOpen = { chat ->
                showingHistory = false
                navigator.openDestination(chat)
            },
            onDismiss = { showingHistory = false },
        )
    }

    if (showingNewGroup) {
        NewGroupSheet(
            onCreated = { room ->
                showingNewGroup = false
                navigator.open(Chat.RoomChat(room))
            },
            onDismiss = { showingNewGroup = false },
        )
    }

    if (showingNewSection) {
        NewSectionSheet(onDismiss = { showingNewSection = false })
    }

    managingThreads?.let { chat ->
        TaskSheet(
            chat = chat,
            onDismiss = { managingThreads = null },
            onSelectTask = { target ->
                managingThreads = null
                session.state.value.chat(target)?.let(navigator::openPicked)
            },
        )
    }
}

/** Two flags and a string: enough to survive a rotation with the search still up. */
private val RosterBarSaver = listSaver<RosterBar, Any>(
    save = { listOf(it.searchOpen, it.query) },
    restore = { RosterBar(searchOpen = it[0] as Boolean, query = it[1] as String) },
)

private val StringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

@Composable
private fun HomeAppBar(
    needsYou: Int,
    onSearch: () -> Unit,
    onOpenUpdates: () -> Unit,
    onSettings: () -> Unit,
) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 70.dp)
            .padding(start = StudioGutter, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Home",
            color = palette.ink,
            fontSize = 29.sp,
            lineHeight = 33.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-1.7).sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        HomeBarIcon(
            icon = R.drawable.ic_home_search,
            contentDescription = "Search chats",
            onClick = onSearch,
        )
        Box {
            HomeBarIcon(
                icon = R.drawable.ic_home_bell,
                contentDescription = if (needsYou > 0) "Updates, $needsYou waiting" else "Updates",
                onClick = onOpenUpdates,
            )
            if (needsYou > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 9.dp, end = 10.dp)
                        .size(11.dp)
                        .background(palette.canvas, CircleShape)
                        .padding(2.dp)
                        .background(palette.homeFocus(), CircleShape),
                )
            }
        }
        HomeBarIcon(
            icon = R.drawable.ic_home_settings,
            contentDescription = "Settings",
            onClick = onSettings,
        )
    }
}

@Composable
private fun HomeBarIcon(
    icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    TouchTarget(onClick = onClick, size = 48.dp, contentDescription = contentDescription) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = palette.ink,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun HomeSearchHeader(onCancel: () -> Unit) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 70.dp)
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TouchTarget(onClick = onCancel, size = 48.dp, contentDescription = "Cancel search") {
            Icon(
                painter = painterResource(R.drawable.ic_studio_arrow_left),
                contentDescription = null,
                tint = palette.ink,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = "Search",
            color = palette.ink,
            fontSize = 29.sp,
            lineHeight = 33.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-1.7).sp,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
    }
}

@Composable
private fun HomeSearchField(
    bar: RosterBar,
    onBar: (RosterBar) -> Unit,
    onSearch: () -> Unit,
) {
    val palette = studioPalette()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(bar.searchOpen) {
        if (bar.searchOpen) focus.requestFocus() else focusManager.clearFocus()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = StudioGutter, end = StudioGutter, top = 2.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.wash)
            .heightIn(min = 50.dp)
            .padding(start = 14.dp, end = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_home_search),
            contentDescription = null,
            tint = palette.sub,
            modifier = Modifier.size(18.dp),
        )
        val inputStyle = LocalTextStyle.current.copy(
            fontSize = 15.sp,
            lineHeight = 20.sp,
            color = palette.ink,
        )
        Box(modifier = Modifier.weight(1f)) {
            if (bar.query.isEmpty()) {
                Text("Search chats", style = inputStyle, color = palette.sub)
            }
            BasicTextField(
                value = bar.query,
                onValueChange = { onBar(bar.typed(it)) },
                singleLine = true,
                textStyle = inputStyle,
                cursorBrush = SolidColor(palette.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
            )
        }
        if (bar.query.isNotEmpty()) {
            TouchTarget(
                onClick = { onBar(bar.clearQuery()) },
                size = 48.dp,
                contentDescription = "Clear search",
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = palette.sub,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    title: String,
    icon: Int,
    onOpenHistory: () -> Unit,
) {
    val palette = studioPalette()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = StudioGutter, end = 4.dp)
            .height(22.dp),
    ) {
        HomeSectionLabel(
            title,
            icon = icon,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .requiredSize(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onOpenHistory)
                .semantics { contentDescription = "History" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_home_history),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun HomeSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    icon: Int? = null,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            color = palette.sub,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.1).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NewBotFeedback(failure: String?, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val palette = studioPalette()
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = StudioGutter, vertical = 4.dp)
            .background(palette.wash, RoundedCornerShape(16.dp))
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(start = 14.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (failure == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = palette.sub,
            )
        }
        Text(
            text = failure ?: "Creating bot…",
            fontSize = 14.sp,
            lineHeight = 20.sp,
            color = if (failure == null) palette.ink else palette.danger,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (failure != null) {
            StudioButton(text = "Retry", onClick = onRetry)
            TouchTarget(onClick = onDismiss, size = 48.dp, contentDescription = "Dismiss bot creation error") {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = palette.sub,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Group shortcuts shown below the bot chats as full-width rows. */
@Composable
private fun HomeGroupSection(
    title: String,
    rooms: List<Room>,
    onOpen: (Room) -> Unit,
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        HomeSectionLabel(
            title,
            icon = R.drawable.ic_home_users,
            modifier = Modifier.padding(start = StudioGutter, end = StudioGutter, bottom = 4.dp),
        )
        rooms.forEach { room ->
            key(room.id) {
                HomeGroupRow(room = room, onClick = { onOpen(room) })
            }
        }
    }
}

@Composable
private fun HomeGroupRow(room: Room, onClick: () -> Unit) {
    val palette = studioPalette()
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = StudioGutter)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StudioIconTile(
                icon = R.drawable.ic_home_users,
                tone = StudioTone.MINT,
                size = 46.dp,
                iconSize = 23.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = room.name,
                        color = palette.ink,
                        fontSize = 16.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.55).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_chevron_right),
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val members = room.memberIds.size
                    Text(
                        text = "$members ${if (members == 1) "member" else "members"}",
                        color = palette.sub,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Normal,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (room.unread) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(palette.homeFocus(), CircleShape)
                                .semantics { contentDescription = "Unread" },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BotGridCard(
    chat: Chat,
    face: MausState,
    waiting: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .heightIn(min = 70.dp)
            .clip(shape)
            .background(palette.surface)
            .border(1.dp, palette.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .background(palette.wash, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ChatAvatar(chat, size = 34.dp, state = face, animated = chat.busy)
            if (chat.unread) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(11.dp)
                        .background(palette.surface, CircleShape)
                        .padding(2.dp)
                        .background(palette.homeFocus(), CircleShape)
                        .semantics { contentDescription = "Unread" },
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = chat.name,
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = if (chat.unread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val status = when {
                waiting -> "Needs you"
                chat.busy -> "Working"
                else -> null
            }
            if (status != null) {
                Text(
                    text = status,
                    color = if (waiting) palette.amber else palette.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (waiting) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun HomeAttentionRow(entry: AttentionEntry, onClick: () -> Unit) {
    val palette = studioPalette()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = StudioGutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.task.displayTitle,
                color = if (entry.task.activity == "waiting-on-you") palette.amber else palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = if (entry.task.unread == true) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${entry.botName} · ${entry.statusLine()}",
                color = palette.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RosterChatRow(
    summary: ChatSummary,
    face: MausState,
    waiting: Boolean,
    compact: Boolean,
    density: ListDensity,
    draft: String?,
    onToggleThreads: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val palette = studioPalette()
    val chat = summary.chat
    val now = remember(summary.lastActivity) { System.currentTimeMillis() }
    val preview = remember(summary.preview, chat.subtitle, draft) {
        RosterLayout.rowPreview(summary.preview, chat.subtitle, draft)
    }
    val stampAt = remember(summary.lastActivity, chat) {
        if (summary.lastActivity > 0.0) summary.lastActivity
        else if (chat is Chat.BotChat) {
            chat.bot.tasks?.firstOrNull { it.threadId == chat.threadId }?.listStamp ?: 0.0
        } else 0.0
    }
    val time = RosterLayout.rowStamp(stampAt, now, locale = Locale.getDefault())
    val quiet = compact || density == ListDensity.COMPACT
    val spacious = !quiet && density == ListDensity.COMFORTABLE
    val rowHeight = when {
        quiet -> 62.dp
        spacious -> 78.dp
        else -> 72.dp
    }
    val avatarSize = if (quiet) 38.dp else 46.dp
    val verticalPadding = when {
        quiet -> 8.dp
        spacious -> 12.dp
        else -> 8.dp
    }
    val rowSpacing = if (quiet) 12.dp else 13.dp
    val textSpacing = when {
        quiet -> 2.dp
        spacious -> 4.dp
        else -> 3.dp
    }
    val titleSize = if (quiet) 15.sp else 16.sp
    val titleLine = if (quiet) 20.sp else 22.sp
    val previewSize = when {
        quiet -> 13.sp
        spacious -> 14.sp
        else -> 13.sp
    }
    val previewLine = when {
        quiet -> 18.sp
        spacious -> 20.sp
        else -> 19.sp
    }
    val hasTrailingLine = preview.isNotBlank() || waiting || chat.busy || chat.unread
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = StudioGutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = rowHeight)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = verticalPadding),
            horizontalArrangement = Arrangement.spacedBy(rowSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatAvatar(
                chat = chat,
                size = avatarSize,
                state = face,
                animated = chat.busy,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(textSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = chat.name,
                        color = palette.ink,
                        fontSize = titleSize,
                        lineHeight = titleLine,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = if (quiet) (-0.5).sp else (-0.55).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (time.isNotEmpty()) {
                        Text(
                            text = time,
                            color = palette.sub,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = (-0.2).sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                        )
                    }
                }
                if (hasTrailingLine) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = preview,
                            color = palette.sub,
                            fontSize = previewSize,
                            lineHeight = previewLine,
                            fontWeight = FontWeight.Normal,
                            letterSpacing = (-0.3).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            waiting -> Text(
                                text = "Needs you",
                                color = palette.amber,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            chat.busy -> Text(
                                text = "Working",
                                color = palette.sub,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            chat.unread -> Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(palette.homeFocus(), CircleShape)
                                    .semantics { contentDescription = "Unread" },
                            )
                        }
                    }
                }
            }
        }
        if (onToggleThreads != null) {
            TouchTarget(
                onClick = onToggleThreads,
                size = 48.dp,
                contentDescription = "${chat.name}'s threads",
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_home_chevron_down),
                    contentDescription = null,
                    tint = palette.sub,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    val palette = studioPalette()
    val now = remember(hit.id) { System.currentTimeMillis() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = StudioGutter, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // Who said it. Two hits with the same words are otherwise identical.
        Icon(
            // A person for what you said, the Maus mark for what a bot said —
            // iOS makes the same split with person.fill and a speech bubble.
            painter = if (SearchHitRole.isFromUser(hit.role)) {
                rememberVectorPainter(Icons.Filled.Person)
            } else {
                painterResource(R.drawable.ic_maus_mark)
            },
            contentDescription = SearchHitRole.contentDescription(hit.role, hit.name),
            tint = palette.sub,
            modifier = Modifier
                .size(28.dp)
                .background(palette.wash, CircleShape)
                .padding(6.dp),
        )

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    hit.name,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )
                hit.task?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 12.sp, color = palette.sub)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = RelativeStamp.list(hit.at, now, locale = Locale.getDefault()),
                    fontSize = 12.sp,
                    color = palette.sub,
                )
            }
            Text(
                text = hit.snippet,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = palette.sub,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Keep connection failures visible below the header. */
@Composable
private fun RosterConnectionIssue(status: Session.Status) {
    val palette = studioPalette()
    val banner: TitleAndTone? = when (status) {
        Session.Status.Live, Session.Status.Unpaired, Session.Status.Connecting -> null
        is Session.Status.Offline -> TitleAndTone(status.message, palette.amber, palette.peach)
        Session.Status.Unauthorized ->
            TitleAndTone("This phone was unpaired on the computer.", palette.danger, palette.error)
    }
    val (text, foreground, background) = banner ?: return
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        color = foreground,
        modifier = Modifier
            .padding(horizontal = StudioGutter, vertical = 4.dp)
            .fillMaxWidth()
            .background(background, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

private data class TitleAndTone(
    val title: String,
    val foreground: Color,
    val background: Color,
)
