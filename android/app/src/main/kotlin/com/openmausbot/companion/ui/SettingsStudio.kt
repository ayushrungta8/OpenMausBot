package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R

internal val SettingsStudioGutter = StudioGutter

internal fun StudioPalette.settingsToneBackground(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> lilac
    StudioTone.PINK -> blush
    StudioTone.BLUE -> sky
    StudioTone.MINT -> foam
    StudioTone.ORANGE -> peach
}

@Composable
internal fun SettingsStudioPage(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvas),
        content = content,
    )
}

@Composable
internal fun SettingsStudioTile(
    icon: Int,
    tone: StudioTone,
    modifier: Modifier = Modifier,
    size: Int = 38,
) {
    val palette = studioPalette()
    Box(
        modifier = modifier
            .size(size.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(palette.settingsToneBackground(tone)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = palette.toneForeground(tone),
            modifier = Modifier.size((size * 0.5f).dp),
        )
    }
}

@Composable
internal fun SettingsStudioHero(
    icon: Int,
    tone: StudioTone,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    val height = LocalWindowInfo.current.containerSize.height
    val compact = height < with(LocalDensity.current) { 600.dp.roundToPx() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 10.dp,
                end = 10.dp,
                top = if (compact) 18.dp else 30.dp,
                bottom = if (compact) 14.dp else 22.dp,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        StudioIconTile(icon = icon, tone = tone, size = 46.dp, iconSize = 23.dp)
        Text(
            text = title,
            color = palette.ink,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            color = palette.sub,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun SettingsStudioSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    Text(
        text = text,
        color = palette.sub,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 1.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
internal fun SettingsStudioRow(
    icon: Int,
    tone: StudioTone,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
    showChevron: Boolean = true,
    expanded: Boolean? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = studioPalette()
    val chevron = when {
        expanded == null -> R.drawable.ic_studio_chevron_right
        expanded -> R.drawable.visual_settings_chevron_up
        else -> R.drawable.visual_settings_chevron_down
    }
    val base = modifier
        .fillMaxWidth()
        .alpha(if (enabled) 1f else 0.45f)
        .heightIn(min = 60.dp)
    val rowModifier = if (onClick != null) {
        base
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        base
    }
    Row(
        modifier = rowModifier.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsStudioTile(icon = icon, tone = tone)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = when {
                    !enabled -> palette.sub
                    destructive -> palette.danger
                    else -> palette.ink
                },
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        trailing?.invoke()
        if (showChevron) {
            Icon(
                painter = painterResource(chevron),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
internal fun SettingsStudioSwitchRow(
    icon: Int,
    tone: StudioTone,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 60.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsStudioTile(icon = icon, tone = tone)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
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

@Composable
internal fun SettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .border(1.dp, palette.line.copy(alpha = 0.75f), RoundedCornerShape(20.dp))
            .padding(vertical = 2.dp),
        content = content,
    )
}

@Composable
internal fun SettingsGroupDivider(
    modifier: Modifier = Modifier,
    inset: Dp = 14.dp,
) {
    val palette = studioPalette()
    HorizontalDivider(
        modifier = modifier.padding(start = inset, end = 14.dp),
        thickness = 0.5.dp,
        color = palette.line.copy(alpha = 0.65f),
    )
}

@Composable
internal fun SettingsGroupRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    icon: Int? = null,
    tone: StudioTone = StudioTone.VIOLET,
    enabled: Boolean = true,
    destructive: Boolean = false,
    showChevron: Boolean = true,
    expanded: Boolean? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = studioPalette()
    val chevron = when {
        expanded == null -> R.drawable.ic_studio_chevron_right
        expanded -> R.drawable.visual_settings_chevron_up
        else -> R.drawable.visual_settings_chevron_down
    }
    val base = modifier
        .fillMaxWidth()
        .alpha(if (enabled) 1f else 0.45f)
        .heightIn(min = 56.dp)
    val rowModifier = if (onClick != null) {
        base
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        base
    }
    Row(
        modifier = rowModifier.padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsStudioTile(icon = icon, tone = tone, size = 34)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = when {
                    !enabled -> palette.sub
                    destructive -> palette.danger
                    else -> palette.ink
                },
                fontSize = 16.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        trailing?.invoke()
        if (trailing == null && !value.isNullOrBlank()) {
            Text(
                text = value,
                color = palette.sub,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                painter = painterResource(chevron),
                contentDescription = null,
                tint = palette.sub,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SettingsGroupSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: Int? = null,
    tone: StudioTone = StudioTone.VIOLET,
    enabled: Boolean = true,
    subtitleError: Boolean = false,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            SettingsStudioTile(icon = icon, tone = tone, size = 34)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.ink,
                fontSize = 16.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = if (subtitleError) palette.danger else palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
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

@Composable
internal fun SettingsGroupMessage(
    text: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
) {
    val palette = studioPalette()
    Text(
        text = text,
        color = if (error) palette.danger else palette.sub,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

@Composable
internal fun SettingsStudioFootnote(
    text: String,
    modifier: Modifier = Modifier,
) {
    val palette = studioPalette()
    Text(
        text = text,
        color = palette.sub,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = modifier.padding(horizontal = 2.dp, vertical = 4.dp),
    )
}

@Composable
internal fun SettingsStudioNotice(
    text: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    error: Boolean = false,
) {
    val palette = studioPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (error) palette.error else palette.wash)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        title?.let {
            Text(
                text = it,
                color = if (error) palette.danger else palette.ink,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = text,
            color = if (error) palette.danger else palette.sub,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
internal fun SettingsStudioField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
    singleLine: Boolean = true,
    leadingIcon: Int? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle? = null,
) {
    val palette = studioPalette()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        isError = isError,
        singleLine = singleLine,
        label = if (label != null) {
            { Text(label) }
        } else {
            null
        },
        placeholder = if (placeholder != null) {
            { Text(placeholder) }
        } else {
            null
        },
        supportingText = if (supportingText != null) {
            { Text(supportingText) }
        } else {
            null
        },
        leadingIcon = if (leadingIcon != null) {
            {
                Icon(
                    painter = painterResource(leadingIcon),
                    contentDescription = null,
                    tint = palette.sub,
                    modifier = Modifier.size(19.dp),
                )
            }
        } else {
            null
        },
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        textStyle = (textStyle ?: androidx.compose.material3.LocalTextStyle.current).copy(color = palette.ink),
        shape = SettingsFieldShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.ink,
            unfocusedTextColor = palette.ink,
            disabledTextColor = palette.sub,
            focusedContainerColor = palette.wash,
            unfocusedContainerColor = palette.wash,
            disabledContainerColor = palette.wash,
            cursorColor = palette.violet,
            focusedBorderColor = palette.violet,
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent,
            focusedLabelColor = palette.violet,
            unfocusedLabelColor = palette.sub,
            disabledLabelColor = palette.sub,
            focusedPlaceholderColor = palette.sub,
            unfocusedPlaceholderColor = palette.sub,
            focusedSupportingTextColor = palette.sub,
            unfocusedSupportingTextColor = palette.sub,
            errorBorderColor = palette.danger,
            errorLabelColor = palette.danger,
            errorTextColor = palette.ink,
            errorCursorColor = palette.danger,
            errorContainerColor = palette.wash,
        ),
    )
}

@Composable
internal fun SettingsStudioSegment(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.wash)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (selected) palette.ink else Color.Transparent)
                    .selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) palette.canvas else palette.sub,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun SettingsStudioPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    destructive: Boolean = false,
) {
    val palette = studioPalette()
    val container = when {
        !enabled || loading -> palette.wash
        destructive -> palette.error
        else -> palette.ink
    }
    val content = when {
        !enabled || loading -> palette.sub
        destructive -> palette.danger
        else -> palette.canvas
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = content,
                )
            }
            Text(
                text = text,
                color = content,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun SettingsStudioQuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val palette = studioPalette()
    val color = when {
        !enabled -> palette.sub.copy(alpha = 0.5f)
        destructive -> palette.danger
        else -> palette.violet
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun SettingsStudioIconButton(
    icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = studioPalette()
    TouchTarget(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentDescription = contentDescription,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = if (enabled) palette.ink else palette.sub.copy(alpha = 0.5f),
            modifier = Modifier.size(21.dp),
        )
    }
}
