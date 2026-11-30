package com.openmausbot.companion.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.openmausbot.companion.core.ConnectedAppsRules
import com.openmausbot.companion.core.ConnectorAccount
import com.openmausbot.companion.core.ConnectorCard
import com.openmausbot.companion.core.ConnectorCatalog
import com.openmausbot.companion.core.ConnectorStatus
import com.openmausbot.companion.core.ConnectorStatuses
import kotlinx.coroutines.launch

/**
 * The paired-phone inventory for apps connected on the computer.
 *
 * Authorization deliberately leaves the app for the system browser. The
 * desktop owns provider credentials and revocation, and the paired phone only
 * starts an authorization flow and reports the inventory it was given.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConnectedAppsScreen(onBack: () -> Unit) {
    val environment = LocalCompanion.current
    val session = environment.session
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var catalog by remember { mutableStateOf<ConnectorCatalog?>(null) }
    var inventory by remember { mutableStateOf(ConnectedAppsInventory()) }
    // Everything typed, and the dialog holding it, outlive a rotation: this
    // Activity is recreated on one, and the catalog behind them is re-fetched.
    var query by rememberSaveable { mutableStateOf("") }
    var connectedOnly by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var aliasTarget by rememberSaveable(stateSaver = AliasTargetSaver) {
        mutableStateOf<AliasTarget?>(null)
    }
    var alias by rememberSaveable { mutableStateOf("") }

    suspend fun refresh(showProgress: Boolean = false) {
        if (showProgress) refreshing = true
        try {
            session.loadAllConnectorStatuses()?.let { response ->
                inventory = ConnectedAppsPolicy.accept(inventory, response)
            }
        } finally {
            if (showProgress) refreshing = false
        }
    }

    fun authorize(slug: String, accountAlias: String?) {
        scope.launch {
            val url = session.authorizeConnector(slug, accountAlias) ?: return@launch
            try {
                // The core client accepts only a well-formed HTTPS URL. ACTION_VIEW
                // keeps provider cookies, redirects and account choice in the
                // browser instead of placing them in our process.
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toASCIIString())))
            } catch (_: ActivityNotFoundException) {
                session.actionError = "This phone has no browser available to open the authorization page."
            } catch (_: SecurityException) {
                session.actionError = "The authorization page could not be opened. Check your browser restrictions and try again."
            }
        }
    }

    LaunchedEffect(Unit) {
        loading = true
        try {
            catalog = session.loadConnectorCatalog()
            refresh()
        } finally {
            loading = false
        }
    }

    // Authorization finishes in the browser, so the answer arrives while this
    // screen is away — iOS re-reads on `scenePhase == .active`
    // (`ios/App/ConnectedAppsView.swift:90-92`), without the full-screen
    // spinner its `load` uses. The first resume is this screen's own entry,
    // which the effect above already loaded, so it is skipped rather than
    // asking twice.
    var entered by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (entered) scope.launch { refresh() } else entered = true
        onPauseOrDispose {}
    }

    val statuses = inventory.statuses
    val matches = remember(catalog, query, statuses, connectedOnly) {
        ConnectedAppsPolicy.filterCards(catalog?.cards.orEmpty(), query).filter { card ->
            !connectedOnly || statuses?.get(card.slug)?.connected == true
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SettingsHeader("Connected Apps", onBack) {
            ChromeButton(
                icon = Icons.Filled.Refresh,
                contentDescription = if (refreshing) "Refreshing" else "Refresh",
                enabled = !refreshing,
                size = 32.dp,
                onClick = { scope.launch { refresh(showProgress = true) } },
            )
        }
        HorizontalDivider()

        // The same gesture the roster uses for the same question (RosterScreen.kt:167),
        // and iOS's `.refreshable` (ConnectedAppsView.swift:89).
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refresh(showProgress = true) } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "app-filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search apps") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            shape = SettingsFieldShape,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (statuses != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !connectedOnly, onClick = { connectedOnly = false }, label = { Text("All apps") })
                                FilterChip(
                                    selected = connectedOnly,
                                    onClick = { connectedOnly = true },
                                    label = { Text("Connected · ${statuses.values.count { it.connected }}") },
                                )
                            }
                        }
                    }
                }

                if (inventory.credentialStoreUnreadable) {
                    item(key = "store-warning") {
                        CredentialStoreWarning(hasLastKnownInventory = statuses != null)
                    }
                }
                if (statuses == null && !loading && !inventory.credentialStoreUnreadable && catalog?.configured == true) {
                    item(key = "inventory-unavailable") {
                        Text("Connection status is unavailable. Refresh to try again.", color = secondaryTint)
                    }
                }
                if (ConnectedAppsPolicy.showSetupNotice(catalog, inventory.credentialStoreUnreadable)) {
                    item(key = "setup") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("Connected apps need setup", fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Configure Composio on your computer first. Provider credentials are never returned to this phone.",
                                    color = secondaryTint,
                                    fontSize = 13.sp,
                                )
                            }
                        }
                    }
                }

                items(matches, key = { "connector-${it.slug}" }) { card ->
                    ConnectorListRow(
                        card = card,
                        status = statuses?.get(card.slug),
                        hasAuthoritativeInventory = statuses != null,
                        configured = catalog?.configured == true,
                        onConnect = { authorize(card.slug, ConnectedAppsRules.firstAccountAlias) },
                        onAddAccount = {
                            alias = ""
                            aliasTarget = AliasTarget(slug = card.slug, label = card.label)
                        },
                    )
                }

                if (!loading && matches.isEmpty()) {
                    item(key = "empty") {
                        val message = when {
                            catalog?.cards.isNullOrEmpty() -> "No connected apps are available from this computer."
                            query.isNotBlank() -> "No apps match your search."
                            connectedOnly -> "No apps are connected yet."
                            else -> "No apps to show."
                        }
                        Text(message, color = secondaryTint, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }

                if (loading) {
                    item(key = "loading") {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                        }
                    }
                }
            }
        }
    }

    aliasTarget?.let { target ->
        val normalized = ConnectedAppsRules.additionalAccountAlias(alias)
        AlertDialog(
            onDismissRequest = { aliasTarget = null },
            title = { Text("Account alias") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = alias,
                        shape = SettingsFieldShape,
                        onValueChange = { alias = it },
                        label = { Text("Work, Personal, Client…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "An alias makes the account explicit when an agent uses more than one ${target.label} account.",
                        color = secondaryTint,
                        fontSize = 13.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = normalized != null,
                    onClick = {
                        aliasTarget = null
                        authorize(target.slug, normalized)
                    },
                ) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { aliasTarget = null }) { Text("Cancel") } },
        )
    }
}

/**
 * What the alias dialog is about: the connector it will authorize and the name
 * it says out loud. Kept apart from [ConnectorCard] because it has to survive a
 * rotation on its own — the catalog it came from is being fetched again at that
 * moment, and a dialog holding typed text cannot wait for the network.
 */
private data class AliasTarget(val slug: String, val label: String)

private val AliasTargetSaver = listSaver<AliasTarget?, String>(
    save = { target -> target?.let { listOf(it.slug, it.label) }.orEmpty() },
    restore = { saved -> saved.takeIf { it.size == 2 }?.let { AliasTarget(it[0], it[1]) } },
)

@Composable
private fun CredentialStoreWarning(hasLastKnownInventory: Boolean) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Connection status unavailable",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                if (hasLastKnownInventory) {
                    "Showing the last known connections. Restart OpenMausBot on your computer, then refresh."
                } else {
                    "Restart OpenMausBot on your computer, then refresh."
                },
                color = secondaryTint,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectorListRow(
    card: ConnectorCard,
    status: ConnectorStatus?,
    hasAuthoritativeInventory: Boolean,
    configured: Boolean,
    onConnect: () -> Unit,
    onAddAccount: () -> Unit,
) {
    val accounts = status?.accounts.orEmpty()
    val connected = status?.connected == true
    val pending = status?.pending == true

    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    card.label,
                    Modifier.padding(end = 12.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                when {
                    pending -> Text("Connecting…", color = secondaryTint, style = MaterialTheme.typography.bodySmall)
                    connected -> Text("Connected", color = successTint, style = MaterialTheme.typography.bodySmall)
                    hasAuthoritativeInventory && accounts.isEmpty() -> FilledTonalButton(
                        onClick = onConnect,
                        enabled = configured,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) { Text("Connect") }
                }
            }
            val summary = ConnectedAppsPolicy.summary(card.blurb)
            if (summary.isNotEmpty()) {
                Text(summary, color = secondaryTint, style = MaterialTheme.typography.bodySmall)
            }
            if (accounts.isNotEmpty()) {
                accounts.forEach { account -> ConnectorAccountRow(account) }
                TextButton(
                    onClick = onAddAccount,
                    enabled = ConnectedAppsRules.canAddAnotherAccount(accounts),
                ) { Text("Add another account") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ConnectorAccountRow(account: ConnectorAccount) {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 7.dp)) {
        Text(account.displayName, style = MaterialTheme.typography.bodyMedium)
        Text(ConnectedAppsPolicy.statusLabel(account.status), color = secondaryTint, style = MaterialTheme.typography.bodySmall)
        SelectionContainer {
            Text(account.id, color = secondaryTint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Pure state transition so an unavailable store can never erase a known inventory. */
data class ConnectedAppsInventory(
    val statuses: Map<String, ConnectorStatus>? = null,
    val credentialStoreUnreadable: Boolean = false,
)

object ConnectedAppsPolicy {
    fun accept(previous: ConnectedAppsInventory, response: ConnectorStatuses): ConnectedAppsInventory =
        if (response.isAuthoritative) {
            ConnectedAppsInventory(statuses = response.services)
        } else {
            previous.copy(credentialStoreUnreadable = true)
        }

    /**
     * The provider's own wire word, made readable —
     * `status.replacingOccurrences(of: "_", with: " ").capitalized` in
     * `ios/App/ConnectedAppsView.swift:144`. Case is fixed, not the phone's
     * locale: these are ASCII protocol words, not prose.
     */
    fun statusLabel(status: String): String =
        status.replace('_', ' ').split(' ').joinToString(" ") { word ->
            word.lowercase().replaceFirstChar(Char::uppercaseChar)
        }

    fun summary(blurb: String): String {
        val firstSentence = blurb.trim().lineSequence().first().substringBefore(". ")
        if (firstSentence.length <= 84) return firstSentence
        val clauseEnd = firstSentence.lastIndexOf(", ", startIndex = 84)
        val end = if (clauseEnd >= 36) clauseEnd else firstSentence.lastIndexOf(' ', startIndex = 84)
        if (end <= 0) return firstSentence
        return firstSentence.take(end).trimEnd(',', ':', ';') + "…"
    }

    fun showSetupNotice(catalog: ConnectorCatalog?, credentialStoreUnreadable: Boolean): Boolean =
        catalog?.configured == false && !credentialStoreUnreadable

    fun filterCards(cards: List<ConnectorCard>, query: String): List<ConnectorCard> {
        val needle = query.trim()
        if (needle.isEmpty()) return cards
        return cards.filter { card ->
            card.label.contains(needle, ignoreCase = true) || card.slug.contains(needle, ignoreCase = true)
        }
    }
}
