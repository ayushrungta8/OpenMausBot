package com.openmausbot.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.BotOverview
import kotlinx.coroutines.launch

/**
 * "What this bot does" — a read-only, server-authored explanation of one bot's
 * standing configuration. The port of the same explanation
 * `ios/App/AgentProfileView.swift` opens from the profile sheet.
 *
 * Nothing here is editable. Identity, notifications and voice stay on
 * [AgentProfileSheet]; this screen only asks the paired computer what it wrote
 * about the agent and shows the sentences back — who it is, what it does, what
 * it can reach, what it refuses, and its most recent changes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotOverviewScreen(botId: String, onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val state by session.state.collectAsState()
    val connection by session.connection.collectAsState()
    val connectionId = connection?.id
    val scope = rememberCoroutineScope()
    val bot = remember(state, botId) { state.bot(botId) }

    var overview by remember(botId, connectionId) { mutableStateOf<BotOverview?>(null) }
    var loading by remember(botId, connectionId) { mutableStateOf(true) }
    var refreshing by remember(botId, connectionId) { mutableStateOf(false) }
    var failure by remember(botId, connectionId) { mutableStateOf<OverviewFailure?>(null) }

    suspend fun refresh(showProgress: Boolean = false) {
        if (refreshing || (showProgress && loading)) return
        if (showProgress) refreshing = true
        try {
            var error: Throwable? = null
            val result = session.loadOverview(botId) { error = it }
            if (session.connection.value?.id != connectionId) return
            if (result != null) {
                overview = result
                failure = null
            } else {
                failure = OverviewRules.loadFailure(session.status.value, error)
            }
        } finally {
            if (showProgress) refreshing = false
        }
    }

    LaunchedEffect(botId, connectionId) {
        loading = true
        failure = null
        try {
            refresh()
        } finally {
            loading = false
        }
    }

    val name = overview?.who?.name ?: bot?.name.orEmpty()
    val title = OverviewRules.title(name)

    SettingsStudioPage {
        StudioHeader(title = title, onBack = onBack)

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                if (failure?.canRetry != false) scope.launch { refresh(showProgress = true) }
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SettingsStudioGutter)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val current = overview
                when {
                    loading -> SettingsStudioRow(
                        icon = R.drawable.ic_studio_overview,
                        tone = StudioTone.VIOLET,
                        title = "Loading overview…",
                        showChevron = false,
                        trailing = {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        },
                    )
                    else -> {
                        failure?.let { problem ->
                            SettingsStudioNotice(
                                title = if (current == null) problem.title else "Couldn’t refresh the overview",
                                text = listOfNotNull(problem.message, problem.nextStep).joinToString("\n\n"),
                                error = true,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                            if (problem.canRetry) {
                                SettingsStudioRow(
                                    icon = R.drawable.visual_settings_refresh,
                                    tone = StudioTone.BLUE,
                                    title = "Try again",
                                    enabled = !refreshing,
                                    showChevron = false,
                                    onClick = { scope.launch { refresh(showProgress = true) } },
                                )
                            }
                        }
                        if (current != null) {
                            OverviewBody(current, bot)
                        } else if (failure != null && bot != null) {
                            OverviewFallback(bot)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewBody(overview: BotOverview, bot: Bot?) {
    val instructions = remember(overview.who.soulLead) { OverviewRules.instructions(overview.who.soulLead) }
    val browser = remember(overview.reaches) { OverviewRules.browserCapability(overview) }
    val computer = remember(overview.reaches, bot) { OverviewRules.computerCapability(overview, bot) }
    val otherReaches = remember(overview.reaches) { OverviewRules.otherReaches(overview.reaches) }
    var instructionsExpanded by rememberSaveable { mutableStateOf(false) }

    SettingsStudioSectionLabel(OverviewRules.WHO)
    SettingsStudioRow(
        icon = R.drawable.ic_studio_overview,
        tone = StudioTone.VIOLET,
        title = overview.who.name,
        subtitle = overview.who.title.takeIf { it.isNotBlank() },
        showChevron = false,
    )
    if (overview.who.blurb.isNotBlank()) {
        SettingsStudioFootnote(overview.who.blurb)
    }
    if (instructions.isNotBlank()) {
        SettingsStudioRow(
            icon = R.drawable.visual_settings_sliders,
            tone = StudioTone.VIOLET,
            title = "Standing instructions",
            expanded = instructionsExpanded,
            onClick = { instructionsExpanded = !instructionsExpanded },
        )
        if (instructionsExpanded) {
            SettingsStudioNotice(instructions, modifier = Modifier.padding(bottom = 4.dp))
        }
    }

    SettingsStudioSectionLabel(OverviewRules.ACCESS)
    CapabilityRows(browser, computer)

    SettingsStudioSectionLabel(OverviewRules.DOES)
    if (overview.does.isEmpty()) {
        SettingsStudioFootnote(OverviewRules.EMPTY_DOES)
    } else {
        overview.does.forEach { line ->
            SettingsStudioRow(
                icon = R.drawable.ic_schedule,
                tone = StudioTone.MINT,
                title = line,
                showChevron = false,
            )
        }
    }

    if (otherReaches.isNotEmpty()) {
        SettingsStudioSectionLabel(OverviewRules.REACHES)
        otherReaches.forEach { line ->
            SettingsStudioRow(
                icon = R.drawable.ic_hub,
                tone = StudioTone.BLUE,
                title = line,
                showChevron = false,
            )
        }
    }
    if (overview.wont.isNotEmpty()) {
        SettingsStudioSectionLabel(OverviewRules.WONT)
        overview.wont.forEach { line ->
            SettingsStudioRow(
                icon = R.drawable.ic_block,
                tone = StudioTone.PINK,
                title = line,
                showChevron = false,
            )
        }
    }

    SettingsStudioSectionLabel(OverviewRules.RECENT)
    if (overview.recent.isEmpty()) {
        SettingsStudioFootnote(OverviewRules.EMPTY_RECENT)
    } else {
        overview.recent.forEach { entry ->
            SettingsStudioRow(
                icon = R.drawable.ic_home_history,
                tone = StudioTone.VIOLET,
                title = OverviewRules.changeSummary(entry.summary),
                subtitle = RelativeStamp.dateAndTime(entry.at, keepTimeTogether = true),
                showChevron = false,
            )
        }
    }
}

@Composable
private fun OverviewFallback(bot: Bot) {
    val browser = OverviewRules.browserCapability(null)
    val computer = OverviewRules.computerCapability(null, bot)

    SettingsStudioSectionLabel(OverviewRules.WHO)
    SettingsStudioRow(
        icon = R.drawable.ic_studio_overview,
        tone = StudioTone.VIOLET,
        title = bot.name,
        subtitle = bot.title.takeIf { it.isNotBlank() },
        showChevron = false,
    )
    if (bot.description.isNotBlank()) {
        SettingsStudioFootnote(bot.description)
    }

    SettingsStudioSectionLabel(OverviewRules.ACCESS)
    CapabilityRows(browser, computer)
}

@Composable
private fun CapabilityRows(browser: BrowserCapability, computer: ComputerCapability) {
    SettingsStudioRow(
        icon = R.drawable.ic_hub,
        tone = StudioTone.BLUE,
        title = OverviewRules.BROWSER,
        subtitle = browser.detail,
        showChevron = false,
        trailing = { OverviewValue(browser.value) },
    )
    SettingsStudioRow(
        icon = R.drawable.ic_display,
        tone = StudioTone.MINT,
        title = OverviewRules.COMPUTER,
        subtitle = computer.detail,
        showChevron = false,
        trailing = { OverviewValue(computer.value) },
    )
}

@Composable
private fun OverviewValue(text: String) {
    val palette = studioPalette()
    Text(
        text = text,
        color = palette.sub,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.End,
    )
}
