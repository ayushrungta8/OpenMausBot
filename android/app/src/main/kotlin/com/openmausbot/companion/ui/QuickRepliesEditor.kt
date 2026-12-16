package com.openmausbot.companion.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.QuickReply
import com.openmausbot.companion.storage.ChatPreferences

/**
 * The editor behind Settings → Quick replies.
 *
 * One phone-wide list, shared by every bot and group. Material sheets do not
 * have iOS's built-in list edit mode, so ordering is explicit with Move up/down
 * controls; that also works for keyboard and TalkBack users on a narrow phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickRepliesEditor(
    preferences: ChatPreferences,
    onDismiss: () -> Unit,
) {
    val replies by preferences.quickReplies.collectAsState()
    var editing by remember { mutableStateOf<QuickReply?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val palette = studioPalette()

    StudioCompactSheet(
        title = "Quick replies",
        subtitle = QuickRepliesPolicy.SCOPE,
        onDismiss = onDismiss,
    ) {
        if (replies.isEmpty()) {
            Text(
                text = QuickRepliesPolicy.emptyExample(),
                color = palette.sub,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(start = 2.dp, bottom = 12.dp),
            )
        } else {
            SettingsGroup {
                replies.forEachIndexed { index, reply ->
                    if (index > 0) SettingsGroupDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = reply.title,
                                    color = palette.ink,
                                    fontSize = 16.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = reply.prompt,
                                    color = palette.sub,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            SettingsStudioQuietButton(text = "Edit", onClick = { editing = reply })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            SettingsStudioQuietButton(
                                text = "Move up",
                                enabled = QuickRepliesPolicy.canMoveUp(index),
                                onClick = { preferences.setQuickReplies(replies.move(index, index - 1)) },
                            )
                            SettingsStudioQuietButton(
                                text = "Move down",
                                enabled = QuickRepliesPolicy.canMoveDown(index, replies.size),
                                onClick = { preferences.setQuickReplies(replies.move(index, index + 1)) },
                            )
                            SettingsStudioQuietButton(
                                text = "Remove",
                                destructive = true,
                                onClick = { preferences.setQuickReplies(replies.filterNot { it.id == reply.id }) },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.padding(top = 12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsStudioQuietButton(
                text = "Restore defaults",
                onClick = { confirmReset = true },
            )
            Spacer(Modifier.weight(1f))
            SettingsStudioQuietButton(
                text = "Done",
                onClick = onDismiss,
            )
        }
        Spacer(Modifier.padding(top = 4.dp))
        StudioButton(
            text = "Add reply",
            onClick = { adding = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    editing?.let { reply ->
        QuickReplyForm(
            initial = reply,
            onDismiss = { editing = null },
            onSave = { updated ->
                preferences.setQuickReplies(replies.map { if (it.id == updated.id) updated else it })
                editing = null
            },
        )
    }
    if (adding) {
        QuickReplyForm(
            initial = remember { QuickReply(title = "", prompt = "", icon = QuickReply.ICON_CHOICES.first()) },
            onDismiss = { adding = false },
            onSave = { created ->
                preferences.setQuickReplies(replies + created)
                adding = false
            },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Restore default replies?") },
            text = { Text(QuickRepliesPolicy.resetMessage()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        preferences.resetQuickReplies()
                        confirmReset = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) { Text("Restore defaults") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun QuickReplyForm(
    initial: QuickReply,
    onDismiss: () -> Unit,
    onSave: (QuickReply) -> Unit,
) {
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var prompt by remember(initial.id) { mutableStateOf(initial.prompt) }
    var icon by remember(initial.id) { mutableStateOf(initial.icon) }
    val haptics = rememberHaptics()
    val cleanTitle = title.trim()
    val cleanPrompt = prompt.trim()
    val palette = studioPalette()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.ink,
        textContentColor = palette.ink,
        title = {
            Text(
                if (initial.title.isBlank()) "New quick reply" else "Edit quick reply",
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    shape = SettingsFieldShape,
                    onValueChange = { title = it },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = prompt,
                    shape = SettingsFieldShape,
                    onValueChange = { prompt = it },
                    label = { Text("Prompt") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Icon", fontSize = 14.sp, color = palette.sub)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QuickReply.ICON_CHOICES.forEach { choice ->
                        FilterChip(
                            selected = choice == icon,
                            onClick = {
                                icon = choice
                                haptics.play(TactileAction.CHOOSE_QUICK_REPLY_ICON)
                            },
                            // The composer's own table, so the mark chosen here is
                            // the mark that turns up above the composer.
                            label = { Text(quickReplyGlyph(choice), fontSize = 13.sp) },
                            // The glyph is a mark, not a word: the id is what a
                            // screen reader can say, as iOS's `accessibilityLabel(icon)` does.
                            modifier = Modifier.semantics { contentDescription = choice },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = cleanTitle.isNotEmpty() && cleanPrompt.isNotEmpty(),
                onClick = { onSave(initial.copy(title = cleanTitle, prompt = cleanPrompt, icon = icon)) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun <T> List<T>.move(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().also { items -> items.add(to, items.removeAt(from)) }
}
