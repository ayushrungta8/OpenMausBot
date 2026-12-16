package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.openmausbot.companion.R

internal val StudioCanvasLight = Color(0xFFFBFBFC)
internal val StudioSurfaceLight = Color(0xFFFFFFFF)
internal val StudioWashLight = Color(0xFFEFEFF2)
internal val StudioLineLight = Color(0xFFE5E5EA)
internal val StudioCanvasDark = Color(0xFF131316)
internal val StudioSurfaceDark = Color(0xFF212126)
internal val StudioWashDark = Color(0xFF29292F)
internal val StudioLineDark = Color(0xFF34343B)

internal data class StudioPalette(
    val canvas: Color,
    val surface: Color,
    val ink: Color,
    val sub: Color,
    val wash: Color,
    val line: Color,
    val violet: Color,
    val lilac: Color,
    val aqua: Color,
    val foam: Color,
    val amber: Color,
    val peach: Color,
    val berry: Color,
    val blush: Color,
    val blue: Color,
    val sky: Color,
    val danger: Color,
    val error: Color,
)

private val StudioDarkPalette = StudioPalette(
    canvas = StudioCanvasDark,
    surface = StudioSurfaceDark,
    ink = Color(0xFFF6F5FA),
    sub = Color(0xFFB0AEB9),
    wash = StudioWashDark,
    line = StudioLineDark,
    violet = Color(0xFFCFBAFF),
    lilac = Color(0xFF392C54),
    aqua = Color(0xFF62E2C7),
    foam = Color(0xFF163C36),
    amber = Color(0xFFFFC081),
    peach = Color(0xFF4B301F),
    berry = Color(0xFFFFACD5),
    blush = Color(0xFF4B2539),
    blue = Color(0xFF9ECAFF),
    sky = Color(0xFF1E3551),
    danger = Color(0xFFFF99A3),
    error = Color(0xFF50262F),
)

private val StudioLightPalette = StudioPalette(
    canvas = StudioCanvasLight,
    surface = StudioSurfaceLight,
    ink = Color(0xFF19191F),
    sub = Color(0xFF65656E),
    wash = StudioWashLight,
    line = StudioLineLight,
    violet = Color(0xFF6042BD),
    lilac = Color(0xFFEDE6FF),
    aqua = Color(0xFF00725F),
    foam = Color(0xFFD9F6ED),
    amber = Color(0xFF9A480A),
    peach = Color(0xFFFFE9CF),
    berry = Color(0xFFA32C63),
    blush = Color(0xFFFFE1EC),
    blue = Color(0xFF235CA8),
    sky = Color(0xFFE0EEFF),
    danger = Color(0xFFB42536),
    error = Color(0xFFFFE6E9),
)

internal val StudioGutter = 16.dp

internal enum class StudioTone { VIOLET, PINK, BLUE, MINT, ORANGE }

@Composable
internal fun studioPalette(): StudioPalette =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) StudioDarkPalette else StudioLightPalette

internal fun StudioPalette.toneForeground(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> violet
    StudioTone.PINK -> berry
    StudioTone.BLUE -> blue
    StudioTone.MINT -> aqua
    StudioTone.ORANGE -> amber
}

private fun StudioPalette.toneBackground(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> lilac
    StudioTone.PINK -> blush
    StudioTone.BLUE -> sky
    StudioTone.MINT -> foam
    StudioTone.ORANGE -> peach
}

@Composable
internal fun StudioDialogBars() {
    val view = LocalView.current
    val light = studioPalette().canvas.luminance() > 0.5f
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
}

@Composable
internal fun StudioBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    StudioDialogBars()
    val palette = studioPalette()
    StudioTextScale {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(palette.canvas)
                .safeDrawingPadding(),
            content = content,
        )
    }
}

@Composable
internal fun StudioHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(start = 9.dp, end = 9.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            TouchTarget(onClick = onBack, size = 48.dp, contentDescription = "Back") {
                Icon(
                    painter = painterResource(R.drawable.ic_studio_arrow_left),
                    contentDescription = null,
                    tint = palette.ink,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            Spacer(Modifier.width(48.dp))
        }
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
        trailing?.invoke()
    }
}

@Composable
internal fun StudioProfileHero(
    name: String,
    role: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    avatar: @Composable () -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "Edit bot profile",
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        avatar()
        Text(
            text = name,
            color = palette.ink,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (role.isNotBlank()) {
            Text(
                text = role,
                color = palette.sub,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun StudioIconTile(
    icon: Int,
    tone: StudioTone,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 23.dp,
) {
    val palette = studioPalette()
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.toneBackground(tone)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = palette.toneForeground(tone),
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun StudioOptionRow(
    icon: Int,
    tone: StudioTone,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    showChevron: Boolean = true,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .heightIn(min = 61.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioIconTile(icon = icon, tone = tone, size = 41.dp)
        Column(modifier = Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = palette.ink,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showChevron) {
                    Icon(
                        painter = painterResource(R.drawable.ic_studio_chevron_right),
                        contentDescription = null,
                        tint = palette.sub,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
internal fun StudioButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val palette = studioPalette()
    val container = when {
        !enabled -> palette.wash
        destructive -> palette.error
        else -> palette.ink
    }
    val content = when {
        !enabled -> palette.sub
        destructive -> palette.danger
        else -> palette.canvas
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState,
    sheetGesturesEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        containerColor = palette.canvas,
        contentColor = palette.ink,
    ) {
        StudioTextScale { content() }
    }
}
