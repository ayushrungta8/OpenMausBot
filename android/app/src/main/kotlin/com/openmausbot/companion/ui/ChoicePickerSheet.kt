package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.openmausbot.companion.R

internal object ChoicePickerRules {
    const val MAX_SHEET_HEIGHT_FRACTION: Float = 0.72f

    fun filter(choices: List<VoiceChoice>, query: String): List<VoiceChoice> {
        val needle = query.trim()
        if (needle.isEmpty()) return choices
        return choices.filter { choice ->
            choice.label.contains(needle, ignoreCase = true) ||
                choice.detail?.contains(needle, ignoreCase = true) == true ||
                choice.id.contains(needle, ignoreCase = true)
        }
    }

    /** Scroll one row above the selection so the current choice is obvious when the sheet opens. */
    fun initialScrollIndex(choices: List<VoiceChoice>, selected: String): Int =
        (choices.indexOfFirst { it.id == selected } - 1).coerceAtLeast(0)

    fun searchPlaceholder(title: String): String {
        val subject = title.trim().lowercase().ifBlank { "options" }
        return "Search $subject"
    }
}

/**
 * The shared height-limited picker sheet: fixed title, Close and Search at the
 * top, a scrolling result list, and a highlighted selected row.
 */
@Composable
internal fun ChoiceOptionsSheet(
    title: String,
    choices: List<VoiceChoice>,
    selected: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val palette = studioPalette()
    var query by remember { mutableStateOf("") }
    val filtered = remember(choices, query) { ChoicePickerRules.filter(choices, query) }
    val initialIndex = remember(choices, selected) {
        ChoicePickerRules.initialScrollIndex(choices, selected)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    LaunchedEffect(query, filtered) {
        if (filtered.isEmpty()) return@LaunchedEffect
        if (query.isBlank()) {
            listState.scrollToItem(ChoicePickerRules.initialScrollIndex(filtered, selected))
        } else {
            listState.scrollToItem(0)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        StudioTextScale {
            Box(modifier = Modifier.fillMaxSize().imePadding()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(onClick = onDismiss),
                )
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .heightIn(max = maxHeight * ChoicePickerRules.MAX_SHEET_HEIGHT_FRACTION)
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .background(palette.surface)
                            .navigationBarsPadding(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = title,
                                color = palette.ink,
                                fontSize = 18.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TouchTarget(onClick = onDismiss, contentDescription = "Close") {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = null,
                                    tint = palette.sub,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        SettingsStudioField(
                            value = query,
                            onValueChange = { query = it },
                            label = "Search",
                            placeholder = ChoicePickerRules.searchPlaceholder(title),
                            leadingIcon = R.drawable.ic_home_search,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 10.dp),
                        )
                        HorizontalDivider(color = palette.line.copy(alpha = 0.7f), thickness = 0.5.dp)
                        if (filtered.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "No matches",
                                    color = palette.sub,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                            ) {
                                itemsIndexed(filtered, key = { _, choice -> choice.id }) { index, choice ->
                                    val checked = choice.id == selected
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (checked) palette.wash else Color.Transparent),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 56.dp)
                                                .alpha(if (choice.enabled) 1f else 0.45f)
                                                .clickable(enabled = choice.enabled, role = Role.Button) {
                                                    onSelect(choice.id)
                                                }
                                                .semantics { this.selected = checked }
                                                .padding(horizontal = 20.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = choice.label,
                                                    color = palette.ink,
                                                    fontSize = 15.sp,
                                                    lineHeight = 20.sp,
                                                    fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                                choice.detail?.let { detail ->
                                                    Text(
                                                        text = detail,
                                                        color = palette.sub,
                                                        fontSize = 13.sp,
                                                        lineHeight = 18.sp,
                                                        modifier = Modifier.padding(top = 2.dp),
                                                    )
                                                }
                                            }
                                            if (checked) {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    tint = palette.violet,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        if (index < filtered.lastIndex) {
                                            HorizontalDivider(
                                                color = palette.line.copy(alpha = 0.6f),
                                                thickness = 0.5.dp,
                                                modifier = Modifier.padding(horizontal = 20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
