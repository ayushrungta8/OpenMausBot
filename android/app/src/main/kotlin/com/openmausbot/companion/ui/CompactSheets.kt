package com.openmausbot.companion.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The compact sheet shared by chat actions and the quick-reply editor. It uses
 * the Settings surface, title and row hierarchy so a modal feels like the page
 * it was opened from rather than a second design.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioCompactSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    StudioBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SettingsStudioGutter)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = title,
                color = palette.ink,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 2.dp, top = 2.dp),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 3.dp, bottom = 12.dp),
                )
            } else {
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

@Composable
internal fun TranscriptShareSheet(
    onDismiss: () -> Unit,
    onSelect: (ShareFormat) -> Unit,
) {
    val haptics = rememberHaptics()
    StudioCompactSheet(
        title = "Share transcript",
        subtitle = "Choose what to export for this thread.",
        onDismiss = onDismiss,
    ) {
        SettingsGroup {
            SettingsGroupRow(
                title = "Markdown",
                subtitle = "Formatted text that reads like chat",
                onClick = {
                    haptics.play(HapticCue.SELECT)
                    onSelect(ShareFormat.MARKDOWN)
                },
            )
            SettingsGroupDivider()
            SettingsGroupRow(
                title = "JSON",
                subtitle = "Structured data for tools and backups",
                onClick = {
                    haptics.play(HapticCue.SELECT)
                    onSelect(ShareFormat.JSON)
                },
            )
        }
    }
}
