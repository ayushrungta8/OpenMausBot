package com.openmausbot.companion.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp

// Light neutrals follow the desktop Daylight surfaces. The shared accent
// stays monochrome in both modes so a bot can carry its own color.
private val LightColors = lightColorScheme(
    primary = Color(0xFF242424),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2E2E2),
    onPrimaryContainer = Color(0xFF181818),
    secondary = Color(0xFF545454),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E6E6),
    onSecondaryContainer = Color(0xFF242424),
    tertiary = Color(0xFF805500),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE6AF),
    onTertiaryContainer = Color(0xFF513400),
    background = Color(0xFFFCFCFC),
    onBackground = Color(0xFF0D0D0D),
    surface = Color(0xFFFCFCFC),
    onSurface = Color(0xFF0D0D0D),
    surfaceVariant = Color(0xFFE6E6E6),
    onSurfaceVariant = Color(0xFF575757),
    surfaceTint = Color(0xFF242424),
    inverseSurface = Color(0xFF202020),
    inverseOnSurface = Color(0xFFF5F5F5),
    inversePrimary = Color(0xFFF5F5F5),
    outline = Color(0xFF757575),
    outlineVariant = Color(0xFFD0D0D0),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7F7),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE6E6E6),
    surfaceContainerHighest = Color(0xFFDEDEDE),
)

// Dark anchors are sampled from the Mac settings surface, card and controls.
private val DarkColors = darkColorScheme(
    primary = Color(0xFFF5F5F5),
    onPrimary = Color(0xFF121212),
    primaryContainer = Color(0xFF363636),
    onPrimaryContainer = Color(0xFFF5F5F5),
    secondary = Color(0xFFBDBDBD),
    onSecondary = Color(0xFF181818),
    secondaryContainer = Color(0xFF2D2D2D),
    onSecondaryContainer = Color(0xFFF5F5F5),
    tertiary = Color(0xFFFFBD68),
    onTertiary = Color(0xFF301A00),
    tertiaryContainer = Color(0xFF51350D),
    onTertiaryContainer = Color(0xFFFFDAA2),
    background = Color(0xFF121212),
    onBackground = Color(0xFFF5F5F5),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFF5F5F5),
    surfaceVariant = Color(0xFF2D2D2D),
    onSurfaceVariant = Color(0xFFACACAC),
    surfaceTint = Color(0xFFF5F5F5),
    inverseSurface = Color(0xFFF5F5F5),
    inverseOnSurface = Color(0xFF202020),
    inversePrimary = Color(0xFF242424),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFF343434),
    surfaceContainerLowest = Color(0xFF0A0A0A),
    surfaceContainerLow = Color(0xFF202020),
    surfaceContainer = Color(0xFF242424),
    surfaceContainerHigh = Color(0xFF2D2D2D),
    surfaceContainerHighest = Color(0xFF3D3D3D),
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
private fun TextStyle.companionStyle(): TextStyle = copy(
    fontFamily = FontFamily.SansSerif,
    letterSpacing = 0.sp,
    textDirection = TextDirection.ContentOrLtr,
)

private val CompanionTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.companionStyle(),
        displayMedium = displayMedium.companionStyle(),
        displaySmall = displaySmall.companionStyle(),
        headlineLarge = headlineLarge.companionStyle(),
        headlineMedium = headlineMedium.companionStyle(),
        headlineSmall = headlineSmall.companionStyle(),
        titleLarge = titleLarge.companionStyle(),
        titleMedium = titleMedium.companionStyle(),
        titleSmall = titleSmall.companionStyle(),
        bodyLarge = bodyLarge.companionStyle().copy(fontSize = 16.sp, lineHeight = 21.sp),
        bodyMedium = bodyMedium.companionStyle().copy(lineHeight = 19.sp),
        bodySmall = bodySmall.companionStyle(),
        labelLarge = labelLarge.companionStyle(),
        labelMedium = labelMedium.companionStyle(),
        labelSmall = labelSmall.companionStyle(),
    )
}

@Composable
fun CompanionTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = CompanionTypography,
        content = content,
    )
}

/** SwiftUI's `Color.secondary` — the muted foreground everything quiet uses. */
val secondaryTint: Color
    @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant


// The desktop uses green to report a live or successful state.
internal val successTint: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        Color(0xFF43D591)
    } else {
        Color(0xFF1F7A4D)
    }
