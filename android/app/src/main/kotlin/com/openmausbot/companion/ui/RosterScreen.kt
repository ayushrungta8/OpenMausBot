package com.openmausbot.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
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
import com.openmausbot.companion.core.chatSummary
import com.openmausbot.companion.core.chatSummaries
import com.openmausbot.companion.core.forTask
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
) {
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
    var showingCreate by remember { mutableStateOf(false) }
    var showingNewGroup by remember { mutableStateOf(false) }
    var showingNewSection by remember { mutableStateOf(false) }
    var expandedBots by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var collapsedFolders by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    var creatingThreads by remember { mutableStateOf(emptySet<String>()) }
    var managingThreads by remember { mutableStateOf<Chat?>(null) }
    var showingFullHistory by rememberSaveable(connection?.id) { mutableStateOf(false) }

    val query = bar.query.trim()
    val density = LocalDensity.current
    val cardColumns = if (LocalConfiguration.current.screenWidthDp < 360 || density.fontScale >= 1.5f) 1 else 2
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val largeSearch = bar.searchOpen && density.fontScale >= 1.5f
    val keyboard = LocalSoftwareKeyboardController.current
    val cancelSearch = {
        keyboard?.hide()
        bar = bar.cancelSearch()
    }
    BackHandler(enabled = bar.searchOpen && !imeVisible, onBack = cancelSearch)
    val history = remember(state.bots, state.messages, state.queuedThreadIds, query.isEmpty()) {
        if (query.isEmpty()) state.recentBotThreads() else emptyList()
    }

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
    val rooms = state.rooms
    val tiles = remember(state) {
        rooms.associate { it.id to RosterLayout.memberBots(state, it) }
    }
    val needsYou = remember(state, approvals) {
        state.updates(approvals).count { it.kind == UpdateKind.NEEDS_YOU }
    }
    val attention = remember(state) {
        state.crossBotAttention().filter { it.task.activity == "waiting-on-you" }
    }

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

    val entry: @Composable (ChatSummary, Boolean) -> Unit = { summary, last ->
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
        Column {
            ChatRow(
                summary = summary,
                face = faces[summary.id] ?: MausState.IDLE,
                waiting = summary.id in waiting,
                last = last,
                density = listDensity,
                onToggleThreads = if (expanded) null else toggleThreads,
                onClick = { navigator.open(environment.chatPreferences.restoringThread(summary.chat, connection?.id)) },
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
                                        navigator.open(Chat.BotChat(created))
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
                    onOpen = navigator::open,
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (largeSearch) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChromeButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Cancel search",
                        onClick = cancelSearch,
                        size = 38.dp,
                    )
                    Text("Search", style = MaterialTheme.typography.titleLarge)
                }
            } else RosterHeader(
                name = connection?.name,
                status = status,
                onSettings = { navigator.push(Destination.Settings) },
                showingCreate = showingCreate,
                onCreateMenuChange = { showingCreate = it },
                onCreateBot = ::createBot,
                canCreateBot = !botCreation.pending,
                onCreateGroup = {
                    haptics.play(TactileAction.START_NEW_GROUP)
                    showingNewGroup = true
                },
                onCreateSection = {
                    haptics.play(TactileAction.START_NEW_SECTION)
                    showingNewSection = true
                },
                canCreateSection = remember(state) { SectionRules.selectable(state).isNotEmpty() },
            )
            RosterConnectionIssue(status)
            OfflineCopyBanner()
            RosterSearchBar(
                needsYou = needsYou,
                bar = bar,
                fullWidthSearch = largeSearch,
                onCancel = cancelSearch,
                onBar = { bar = it },
                onOpenUpdates = {
                    haptics.play(TactileAction.OPEN_UPDATES)
                    showingUpdates = true
                },
                onOpenSearch = {
                    haptics.play(TactileAction.OPEN_SEARCH)
                    bar = bar.openSearch()
                },
            )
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
                // Unsearched, the empty state is about bots: channels are tiles
                // in the strip. The first live status follows fleet hydration.
                val nothingToList = if (query.isEmpty()) {
                    status == Session.Status.Live && !RosterLayout.listsAnyBot(summaries)
                } else {
                    rows.isEmpty()
                }
                if (nothingToList && hits.isEmpty()) {
                    EmptyState(
                        title = when {
                            query.isEmpty() -> "No bots yet"
                            searching -> "Searching messages…"
                            else -> "No results"
                        },
                        description = "Bots you create on your computer show up here.".takeIf { query.isEmpty() },
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 5.dp, bottom = 12.dp),
                ) {
                    if (RosterLayout.showsGroups(query)) {
                        if (attention.isNotEmpty()) {
                            item(key = "attention-label") {
                                SectionLabel("Needs attention", Modifier.padding(top = 2.dp, bottom = 4.dp))
                            }
                            items(attention, key = { "attention-${it.id}" }) { entry ->
                                AttentionRow(entry = entry, onOpen = {
                                    state.bots.firstOrNull { it.id == entry.botId }
                                        ?.let { bot -> Chat.BotChat(bot.forTask(entry.task.threadId) ?: bot) }
                                        ?.let(navigator::open)
                                })
                            }
                        }
                        val favorites = buildList {
                            state.unsectionedChief?.let { summariesById[it.id] }?.let(::add)
                            addAll(state.pinnedBots.mapNotNull { summariesById[it.id] })
                        }
                        if (state.unsectionedChannels.isNotEmpty()) {
                            item(key = "channels") {
                                GroupsStrip(
                                    title = "Groups",
                                    rooms = state.unsectionedChannels,
                                    members = tiles,
                                    onOpen = { navigator.open(Chat.RoomChat(it)) },
                                )
                            }
                        }
                        if (state.botChats.isNotEmpty()) {
                            item(key = "bot-chats") {
                                GroupsStrip(
                                    title = "Bot threads",
                                    rooms = state.botChats,
                                    members = tiles,
                                    onOpen = { navigator.open(Chat.RoomChat(it)) },
                                )
                            }
                        }
                        val unsectioned = (favorites + state.unsectionedBots.mapNotNull { summariesById[it.id] })
                            .distinctBy { it.id }
                        if (showBotCards) {
                            items(unsectioned.chunked(cardColumns), key = { "cards-${it.first().id}" }) { cards ->
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 4.dp)
                                        .height(IntrinsicSize.Min),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    cards.forEach { summary ->
                                        BotGridCard(
                                            chat = summary.chat,
                                            face = faces[summary.id] ?: MausState.IDLE,
                                            waiting = summary.id in waiting,
                                            modifier = Modifier.weight(1f).fillMaxHeight(),
                                        ) {
                                            navigator.open(
                                                environment.chatPreferences.restoringThread(summary.chat, connection?.id),
                                            )
                                        }
                                    }
                                    if (cards.size < cardColumns) Spacer(Modifier.weight(1f))
                                }
                            }
                        } else {
                            itemsIndexed(unsectioned, key = { _, summary -> "bot-${summary.id}" }) { index, summary ->
                                entry(summary, index == unsectioned.lastIndex)
                            }
                        }
                        rosterHistory(
                            threads = history,
                            expanded = showingFullHistory,
                            onExpand = { showingFullHistory = !showingFullHistory },
                            preview = { state.chatSummary(it, activityDetail)?.preview.orEmpty() },
                            onOpen = { target -> session.state.value.chat(target)?.let(navigator::open) },
                        )
                        // Chiefs, then the section's channels, then its bots —
                        // the order of `rosterSections` in `ChatListView.swift`.
                        state.sidebarSections.forEach { section ->
                            item(key = "section-${section.id}") {
                                SectionLabel(section.name, Modifier.padding(top = 18.dp, bottom = 4.dp))
                            }
                            val sectionChiefs = section.chiefs.mapNotNull { summariesById[it.id] }
                            val sectionBots = section.bots.mapNotNull { summariesById[it.id] }
                            itemsIndexed(
                                sectionChiefs,
                                key = { _, summary -> "section-${section.id}-chief-${summary.id}" },
                            ) { index, summary ->
                                entry(
                                    summary,
                                    // A divider separates two rows. The strip is
                                    // not a row, and neither is the end of the
                                    // section.
                                    index == sectionChiefs.lastIndex &&
                                        (section.channels.isNotEmpty() || sectionBots.isEmpty()),
                                )
                            }
                            if (section.channels.isNotEmpty()) {
                                item(key = "section-${section.id}-channels") {
                                    GroupsStrip(
                                        title = "Groups",
                                        rooms = section.channels,
                                        members = tiles,
                                        onOpen = { navigator.open(Chat.RoomChat(it)) },
                                        )
                                }
                            }
                            itemsIndexed(
                                sectionBots,
                                key = { _, summary -> "section-${section.id}-bot-${summary.id}" },
                            ) { index, summary ->
                                entry(summary, index == sectionBots.lastIndex)
                            }
                        }
                    }

                    if (query.isNotEmpty() && hits.isNotEmpty()) {
                        item(key = "search-header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SectionLabel("Messages")
                                Spacer(Modifier.weight(1f))
                                if (searching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(end = 20.dp)
                                            .size(14.dp),
                                        strokeWidth = 2.dp,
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
                                            navigator.open(it)
                                        }
                                    }
                                },
                            )
                        }
                        item(key = "chats-label") {
                            SectionLabel("Threads", Modifier.padding(top = 14.dp, bottom = 4.dp))
                        }
                    }

                    if (query.isNotEmpty()) {
                        itemsIndexed(rows, key = { _, summary -> summary.chat.threadId }) { index, summary ->
                            entry(summary, index == rows.lastIndex)
                        }
                    }
                }
            }
            if (!bar.searchOpen || !imeVisible) {
                WorkspaceTabs(
                    tasksSelected = false,
                    onHome = {},
                    onTasks = { navigator.push(Destination.Routines) },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }

        }
    }

    if (showingUpdates) {
        UpdatesSheet(
            onOpen = { chat ->
                showingUpdates = false
                navigator.open(chat)
            },
            onDismiss = { showingUpdates = false },
        )
    }

    if (showingNewGroup && state.canAct) {
        NewGroupSheet(
            onCreated = { room ->
                showingNewGroup = false
                navigator.open(Chat.RoomChat(room))
            },
            onDismiss = { showingNewGroup = false },
        )
    }

    if (showingNewSection && state.canAct) {
        NewSectionSheet(onDismiss = { showingNewSection = false })
    }

    managingThreads?.let { chat ->
        TaskSheet(
            chat = chat,
            onDismiss = { managingThreads = null },
            onSelectTask = { target ->
                managingThreads = null
                session.state.value.chat(target)?.let(navigator::open)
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
private fun RosterHeader(
    name: String?,
    status: Session.Status,
    onSettings: () -> Unit,
    showingCreate: Boolean,
    onCreateMenuChange: (Boolean) -> Unit,
    onCreateBot: () -> Unit,
    canCreateBot: Boolean,
    onCreateGroup: () -> Unit,
    onCreateSection: () -> Unit,
    canCreateSection: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 21.dp, end = 17.dp, top = 15.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = "Chats",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (status == Session.Status.Live) {
                    Box(Modifier.size(6.dp).background(successTint, CircleShape))
                }
                Text(
                    text = RosterLayout.headerSubtitle(name, status),
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondaryTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        ChromeButton(
            icon = Icons.Filled.Settings,
            contentDescription = "Settings",
            onClick = onSettings,
            size = 42.dp,
        )
        Box {
            TouchTarget(onClick = { onCreateMenuChange(true) }, contentDescription = "Create") {
                Box(
                    modifier = Modifier.size(42.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(15.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
            CompanionDropdownMenu(expanded = showingCreate, onDismissRequest = { onCreateMenuChange(false) }) {
                DropdownMenuItem(text = { Text("New bot") }, enabled = canCreateBot, onClick = {
                    onCreateMenuChange(false)
                    onCreateBot()
                })
                DropdownMenuItem(text = { Text("New group") }, onClick = {
                    onCreateMenuChange(false)
                    onCreateGroup()
                })
                DropdownMenuItem(text = { Text("New section") }, enabled = canCreateSection, onClick = {
                    onCreateMenuChange(false)
                    onCreateSection()
                })
            }
        }
    }
}

@Composable
private fun NewBotFeedback(failure: String?, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .background(colors.surfaceContainerHigh, RoundedCornerShape(16.dp))
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(start = 14.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (failure == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
            )
        }
        Text(
            text = failure ?: "Creating bot…",
            style = MaterialTheme.typography.bodyMedium,
            color = if (failure == null) colors.onSurface else colors.error,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (failure != null) {
            Button(onClick = onRetry) { Text("Retry") }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, "Dismiss bot creation error", modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** A heading over a stretch of the list. */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = RosterLayout.sectionLabel(text),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.4.sp,
        color = secondaryTint,
        modifier = modifier.padding(horizontal = 20.dp),
    )
}

/** Group shortcuts and the action to start a group. */
@Composable
private fun GroupsStrip(
    title: String,
    rooms: List<Room>,
    members: Map<String, List<Bot>>,
    onOpen: (Room) -> Unit,
) {
    Column(
        modifier = Modifier.padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionLabel(title)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            items(rooms, key = { it.id }) { room ->
                GroupTile(
                    room = room,
                    members = members[room.id].orEmpty(),
                    onClick = { onOpen(room) },
                )
            }
        }
    }
}

/**
 * A room as a round tile: the first two members' mascots stacked, its name
 * beneath.
 */
@Composable
private fun GroupTile(room: Room, members: List<Bot>, onClick: () -> Unit) {
    GroupTileFrame(
        label = room.name,
        labelColor = MaterialTheme.colorScheme.onSurface,
        wrapLabel = room.dm != true,
        onClick = onClick,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .background(secondaryTint.copy(alpha = 0.14f), CircleShape),
        )
        members.getOrNull(0)?.let {
            BotAvatar(
                bot = it,
                size = 34.dp,
                state = MausState.HAPPY,
                animated = false,
                modifier = Modifier.offset(x = (-9).dp, y = (-6).dp),
            )
        }
        members.getOrNull(1)?.let {
            Box(
                modifier = Modifier
                    .offset(x = 11.dp, y = 9.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(2.dp),
            ) {
                BotAvatar(bot = it, size = 30.dp, state = MausState.HAPPY, animated = false)
            }
        }
        if (room.unread) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(14.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(2.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            )
        }
    }
}

@Composable
private fun GroupTileFrame(
    label: String,
    labelColor: Color,
    wrapLabel: Boolean,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .width(if (wrapLabel) 92.dp else 76.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center, content = content)
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = labelColor,
            maxLines = if (wrapLabel) 2 else 1,
            lineHeight = if (wrapLabel) 16.sp else TextUnit.Unspecified,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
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
    val colors = MaterialTheme.colorScheme
    val accent = remember(chat.color) { Color(MausPalette.argb(chat.color)) }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier.heightIn(min = 68.dp).clip(shape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp)
                .background(accent.copy(alpha = 0.15f), RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ChatAvatar(chat, size = 34.dp, state = face, animated = chat.busy)
            if (chat.unread) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(11.dp)
                        .background(colors.surfaceContainerLow, CircleShape)
                        .padding(2.dp)
                        .background(colors.primary, CircleShape)
                        .semantics { contentDescription = "Unread" },
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = chat.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (chat.unread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BotRosterStatus(chat, waiting)
        }
    }
}

@Composable
private fun ChatRow(
    summary: ChatSummary,
    face: MausState,
    waiting: Boolean,
    last: Boolean,
    density: ListDensity,
    onToggleThreads: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val chat = summary.chat
    val now = remember(summary.lastActivity) { System.currentTimeMillis() }
    val accent = remember(chat.color) { Color(MausPalette.argb(chat.color)) }
    val preview = remember(summary.preview, chat.subtitle) {
        plainRosterPreview(summary.preview).ifBlank { plainRosterPreview(chat.subtitle) }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = if (onToggleThreads == null) 0.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f)
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 20.dp, vertical = when (density) {
                        ListDensity.COMPACT -> 7.dp
                        ListDensity.STANDARD -> 12.dp
                        ListDensity.COMFORTABLE -> 18.dp
                    }),
                horizontalArrangement = Arrangement.spacedBy(15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(48.dp)
                        .background(accent.copy(alpha = 0.13f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ChatAvatar(chat = chat, size = 37.dp, state = face, animated = chat.busy)
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = chat.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (chat.unread) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (chat is Chat.RoomChat) {
                            Text(
                                text = RelativeStamp.list(summary.lastActivity, now, locale = Locale.getDefault()),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (chat.unread) MaterialTheme.colorScheme.primary else secondaryTint,
                                maxLines = 1,
                            )
                        }
                        if (chat.unread) {
                            Box(
                                Modifier.align(Alignment.CenterVertically).size(7.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                                    .semantics { contentDescription = "Unread" },
                            )
                        }
                    }
                    if (chat is Chat.RoomChat && !waiting && !chat.busy) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = secondaryTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        BotRosterStatus(chat, waiting)
                    }
                }
            }
            if (onToggleThreads != null) {
                TouchTarget(onClick = onToggleThreads, contentDescription = "${chat.name}'s threads") {
                    Icon(Icons.Filled.ArrowDropDown, null, tint = secondaryTint)
                }
            }
        }
        if (!last) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 81.dp, end = 20.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
private fun BotRosterStatus(chat: Chat, waiting: Boolean) {
    val status = when {
        waiting -> "Needs you"
        chat.busy -> "Working"
        else -> return
    }
    Text(
        text = status,
        style = MaterialTheme.typography.bodySmall,
        color = if (waiting) MaterialTheme.colorScheme.primary else secondaryTint,
        fontWeight = if (waiting) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
private fun RosterSearchBar(
    needsYou: Int,
    bar: RosterBar,
    fullWidthSearch: Boolean,
    onCancel: () -> Unit,
    onBar: (RosterBar) -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenSearch: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(bar.searchOpen) {
        if (bar.searchOpen) focus.requestFocus() else focusManager.clearFocus()
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bar.searchOpen) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .chromeCapsule()
                    .heightIn(min = BAR_HEIGHT)
                    .padding(start = if (fullWidthSearch) 14.dp else 16.dp, end = if (fullWidthSearch) 2.dp else 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!fullWidthSearch) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = secondaryTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                val inputStyle = if (fullWidthSearch) MaterialTheme.typography.bodyMedium
                    else LocalTextStyle.current.copy(fontSize = 17.sp)
                Box(modifier = Modifier.weight(1f)) {
                    if (bar.query.isEmpty()) {
                        Text("Search chats", style = inputStyle, color = secondaryTint)
                    }
                    BasicTextField(
                        value = bar.query,
                        onValueChange = { onBar(bar.typed(it)) },
                        singleLine = true,
                        textStyle = inputStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus),
                    )
                }
                if (bar.query.isNotEmpty()) {
                    TouchTarget(onClick = { onBar(bar.clearQuery()) }, size = 24.dp) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Clear search",
                            tint = secondaryTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (!fullWidthSearch) {
                Box(
                    modifier = Modifier
                        .chromeCapsule()
                        .clip(CircleShape)
                        .heightIn(min = BAR_HEIGHT)
                        .clickable(role = Role.Button, onClick = onCancel)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Cancel", fontSize = 17.sp)
                }
            }
        } else {
            Box {
                ChromeButton(
                    icon = Icons.Filled.Notifications,
                    contentDescription = if (needsYou > 0) "Updates, $needsYou waiting" else "Updates",
                    onClick = onOpenUpdates,
                    size = 48.dp,
                )
                if (needsYou > 0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 6.dp).size(8.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
            }
            Row(
                modifier = Modifier.weight(1f)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .heightIn(min = MIN_TOUCH_TARGET)
                    .clickable(role = Role.Button, onClick = onOpenSearch)
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = secondaryTint)
                Text("Search chats", style = MaterialTheme.typography.bodyMedium, color = secondaryTint)
            }
        }
    }
}

private val BAR_HEIGHT = 52.dp

@Composable
private fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    val now = remember(hit.id) { System.currentTimeMillis() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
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
            tint = secondaryTint,
            modifier = Modifier
                .size(26.dp)
                .background(secondaryTint.copy(alpha = 0.13f), CircleShape)
                .padding(5.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(hit.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                hit.task?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, fontSize = 12.sp, color = secondaryTint)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = RelativeStamp.list(hit.at, now, locale = Locale.getDefault()),
                    fontSize = 12.sp,
                    color = secondaryTint,
                )
            }
            Text(
                text = hit.snippet,
                fontSize = 14.sp,
                color = secondaryTint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Keep connection failures visible below the header. */
@Composable
private fun RosterConnectionIssue(status: Session.Status) {
    val banner: Pair<String, Color>? = when (status) {
        Session.Status.Live, Session.Status.Unpaired, Session.Status.Connecting -> null
        is Session.Status.Offline -> status.message to Color(MausPalette.argb("orange"))
        Session.Status.Unauthorized ->
            "This phone was unpaired on the computer." to MaterialTheme.colorScheme.error
    }
    val (text, tint) = banner ?: return
    Text(
        text = text,
        fontSize = 13.sp,
        color = tint,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(secondaryTint.copy(alpha = 0.12f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
