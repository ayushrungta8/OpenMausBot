package com.openmausbot.companion.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R

internal val LightFocus = Color(0xFF4F458F)
internal val DarkFocus = Color(0xFFCCBFFF)

// Solid controls stay monochrome so each bot's accent carries its identity.
private val LightColors = lightColorScheme(
    primary = Color(0xFF282438),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE8DDFB),
    onPrimaryContainer = Color(0xFF514183),
    secondary = Color(0xFF625E6B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9E3F4),
    onSecondaryContainer = Color(0xFF17171C),
    tertiary = Color(0xFF834638),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFAE6D7),
    onTertiaryContainer = Color(0xFF834638),
    background = StudioCanvasLight,
    onBackground = Color(0xFF19191F),
    surface = StudioCanvasLight,
    onSurface = Color(0xFF19191F),
    surfaceVariant = StudioWashLight,
    onSurfaceVariant = Color(0xFF65656E),
    surfaceTint = Color(0xFF282438),
    inverseSurface = Color(0xFF19191F),
    inverseOnSurface = StudioCanvasLight,
    inversePrimary = Color(0xFFE9E1FF),
    outline = Color(0xFF81798D),
    outlineVariant = StudioLineLight,
    surfaceContainerLowest = StudioCanvasLight,
    surfaceContainerLow = StudioSurfaceLight,
    surfaceContainer = StudioWashLight,
    surfaceContainerHigh = StudioSurfaceLight,
    surfaceContainerHighest = StudioWashLight,
    error = Color(0xFF8C3D35),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9EAE8),
    onErrorContainer = Color(0xFF8C3D35),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE9E1FF),
    onPrimary = Color(0xFF26203C),
    primaryContainer = Color(0xFF372B52),
    onPrimaryContainer = Color(0xFFE9E1FF),
    secondary = Color(0xFFBBB3C6),
    onSecondary = Color(0xFF26203C),
    secondaryContainer = Color(0xFF392F4A),
    onSecondaryContainer = Color(0xFFF8F6FC),
    tertiary = Color(0xFFFFD6BE),
    onTertiary = Color(0xFF26203C),
    tertiaryContainer = Color(0xFF493528),
    onTertiaryContainer = Color(0xFFFFD6BE),
    background = StudioCanvasDark,
    onBackground = Color(0xFFF6F5FA),
    surface = StudioCanvasDark,
    onSurface = Color(0xFFF6F5FA),
    surfaceVariant = StudioWashDark,
    onSurfaceVariant = Color(0xFFB0AEB9),
    surfaceTint = Color(0xFFE9E1FF),
    inverseSurface = Color(0xFFF6F5FA),
    inverseOnSurface = StudioCanvasDark,
    inversePrimary = Color(0xFF282438),
    outline = Color(0xFF8F869C),
    outlineVariant = StudioLineDark,
    surfaceContainerLowest = StudioCanvasDark,
    surfaceContainerLow = StudioSurfaceDark,
    surfaceContainer = StudioWashDark,
    surfaceContainerHigh = StudioSurfaceDark,
    surfaceContainerHighest = StudioWashDark,
    error = Color(0xFFF4B1A6),
    onError = Color(0xFF422D31),
    errorContainer = Color(0xFF422D31),
    onErrorContainer = Color(0xFFF4B1A6),
)

/**
 * Reading direction comes from the words, not from the locale's layout.
 *
 * Compose's default is [TextDirection.Unspecified], and — unlike the platform's
 * own `TextView`, whose default is `TEXT_DIRECTION_FIRST_STRONG` — it resolves
 * straight off `LocalLayoutDirection`: an RTL locale gives *every* paragraph an
 * RTL base level, English or not. On an `ar-EG` device that produced three
 * measured defects, all of them the same bidi reordering:
 *
 *  - trailing punctuation jumped to the front — *"What do you mostly want help
 *    with?"* drew as *"?What do you mostly want help with"*, because a neutral
 *    `?` at the end of an LTR run inside an RTL paragraph resolves to the
 *    paragraph level and is reordered to the paragraph's leading edge;
 *  - a counted list came out backwards — the bot's *"1 2 3 … 20"* drew as
 *    *"16 15 … 1"*, because digits are weak, the spaces between them resolve to
 *    R, and the whole sequence lays out right to left;
 *  - one-line roster previews lost their opening characters — *"error: CUA
 *    Driver is not ready…"* drew as *"ror: CUA Driver…"*, the line being aligned
 *    to the right and ellipsised at what the paragraph thought was its start.
 *
 * [TextDirection.ContentOrLtr] resolves the base level from the first strong
 * character instead: English stays LTR with its punctuation in place, Arabic a
 * user types stays RTL, and text with no strong character at all — a bare
 * number, a timestamp, a path — falls back to LTR rather than to the locale.
 * That last fallback is the one place this goes past `TextView`'s
 * `FIRST_STRONG` (which falls back to the layout direction), and it is what
 * fixes the counted list.
 *
 * It is a choice about this product, not a fact about text, and it has a price:
 * a paragraph with no strong character is anchored LTR even when an Arabic user
 * typed it — Arabic-Indic digits, an emoji-only line, bare punctuation from the
 * composer. The choice is made for what this app actually carries: counts,
 * clock times, file paths, code and command output, read left to right whoever
 * is holding the phone. If the app ever ships an RTL translation, or grows text
 * where a neutral line should follow the reader rather than the content, this
 * is the line to come back to.
 *
 * This is only about the direction glyphs are *ordered* in. Where the box sits
 * is untouched: `Row`/`Column`, `padding(start=)`, `placeRelative` and the
 * auto-mirrored icons all keep reading `LocalLayoutDirection`, so the chrome,
 * the bubble sides and the table's mirrored columns still follow the locale.
 *
 * It is set on the theme's [Typography] rather than at every call site, so it
 * reaches whatever Compose draws under this theme — the message bubbles, the
 * roster previews, the labels — by way of `LocalTextStyle` and the
 * `MaterialTheme.typography` slots, with nothing new to remember at the next
 * call site.
 *
 * Its reach ends where the theme does. Notifications are drawn by SystemUI in
 * its own window, from strings that never pass through a Compose typography, so
 * the same policy has to be carried there inside the string itself — see
 * `notifications.NotificationText`, which anchors each notification paragraph
 * that would otherwise take the shade's base direction.
 */
private val StudioFontFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

private fun TextStyle.companionStyle(): TextStyle = copy(
    fontFamily = StudioFontFamily,
    letterSpacing = (-0.026).em,
    textDirection = TextDirection.ContentOrLtr,
)

private val CompanionTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.companionStyle().copy(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold),
        displayMedium = displayMedium.companionStyle().copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
        displaySmall = displaySmall.companionStyle().copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        headlineLarge = headlineLarge.companionStyle().copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        headlineMedium = headlineMedium.companionStyle().copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.companionStyle().copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.companionStyle().copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.companionStyle().copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.companionStyle().copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
        bodyLarge = bodyLarge.companionStyle().copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
        bodyMedium = bodyMedium.companionStyle().copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
        bodySmall = bodySmall.companionStyle().copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
        labelLarge = labelLarge.companionStyle().copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
        labelMedium = labelMedium.companionStyle().copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.companionStyle().copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun CompanionTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    StudioTextScale {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = CompanionTypography,
            content = content,
        )
    }
}

@Composable
internal fun StudioTextScale(content: @Composable () -> Unit) {
    val device = LocalDensity.current
    val typeDensity = remember(device) {
        if (device.fontScale >= 1f) device else Density(device.density, 1f)
    }
    CompositionLocalProvider(LocalDensity provides typeDensity, content = content)
}

/** SwiftUI's `Color.secondary` — the muted foreground everything quiet uses. */
val secondaryTint: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant


// The desktop uses green to report a live or successful state.
internal val successTint: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        Color(0xFFA1DEC2)
    } else {
        Color(0xFF25674D)
    }
