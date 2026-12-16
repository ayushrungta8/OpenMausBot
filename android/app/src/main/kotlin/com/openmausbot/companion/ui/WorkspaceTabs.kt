package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R

private val WorkspacePillShape = RoundedCornerShape(999.dp)

internal fun StudioPalette.homePaper(): Color =
    if (canvas.luminance() < 0.5f) Color(0xFF212126) else Color.White

internal fun StudioPalette.homeFocus(): Color =
    if (canvas.luminance() < 0.5f) Color(0xFFBCB3FF) else Color(0xFF5345C4)

@Composable
internal fun WorkspaceTabs(
    tasksSelected: Boolean,
    onHome: () -> Unit,
    onTasks: () -> Unit,
    modifier: Modifier = Modifier,
    createExpanded: Boolean = false,
    onCreateClick: (() -> Unit)? = null,
    onCreateMenuChange: (Boolean) -> Unit = {},
    createMenu: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val palette = studioPalette()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Row(
        modifier = modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 17.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .shadow(
                    elevation = 8.dp,
                    shape = WorkspacePillShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.10f),
                    spotColor = Color.Black.copy(alpha = 0.16f),
                )
                .clip(WorkspacePillShape)
                .background(palette.homePaper())
                .border(1.dp, palette.line, WorkspacePillShape)
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkspaceTab(
                label = "Home",
                icon = R.drawable.ic_home_house,
                selected = !tasksSelected,
                onClick = onHome,
                horizontalPadding = if (largeText) 12.dp else 16.dp,
                largeText = largeText,
            )
            WorkspaceTab(
                label = "Tasks",
                icon = R.drawable.ic_home_calendar_clock,
                selected = tasksSelected,
                onClick = onTasks,
                horizontalPadding = if (largeText) 12.dp else 16.dp,
                largeText = largeText,
            )
        }
        if (onCreateClick != null) {
            Box {
                Box(modifier = Modifier.shadow(8.dp, CircleShape, clip = false)) {
                    TouchTarget(
                        onClick = onCreateClick,
                        size = 52.dp,
                        contentDescription = "Create",
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .background(palette.ink, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(if (tasksSelected) R.drawable.ic_home_plus else R.drawable.ic_home_compose),
                                contentDescription = null,
                                tint = palette.canvas,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                if (createMenu != null) {
                    CompanionDropdownMenu(
                        expanded = createExpanded,
                        onDismissRequest = { onCreateMenuChange(false) },
                    ) {
                        createMenu()
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceTab(
    label: String,
    icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
    horizontalPadding: Dp,
    largeText: Boolean,
) {
    val palette = studioPalette()
    val content = if (selected) palette.canvas else palette.ink
    Row(
        modifier = Modifier
            .clip(WorkspacePillShape)
            .background(if (selected) palette.ink else Color.Transparent, WorkspacePillShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = content,
            fontSize = if (largeText) 13.sp else 14.sp,
            lineHeight = 18.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}
