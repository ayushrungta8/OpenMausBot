package com.openmausbot.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.R
import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.Routine
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val PlannerGutter: Dp = StudioGutter
internal val PlannerFieldShape = RoundedCornerShape(16.dp)

internal fun StudioPalette.plannerToneForeground(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> violet
    StudioTone.PINK -> berry
    StudioTone.BLUE -> blue
    StudioTone.MINT -> aqua
    StudioTone.ORANGE -> amber
}

internal fun StudioPalette.plannerToneBackground(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> lilac
    StudioTone.PINK -> blush
    StudioTone.BLUE -> sky
    StudioTone.MINT -> foam
    StudioTone.ORANGE -> peach
}

private fun agendaAccent(tone: StudioTone): Color = when (tone) {
    StudioTone.VIOLET -> Color(0xFFB197FF)
    StudioTone.PINK -> Color(0xFFFF79B4)
    StudioTone.BLUE -> Color(0xFF63B5FF)
    StudioTone.MINT -> Color(0xFF44D7B0)
    StudioTone.ORANGE -> Color(0xFFFFAC54)
}

@Composable
internal fun AgendaSourceMark(tone: StudioTone, icon: Int? = null) {
    if (icon == null) {
        Box(Modifier.size(10.dp).background(agendaAccent(tone), CircleShape))
        return
    }
    Box(
        modifier = Modifier.size(32.dp).background(agendaAccent(tone), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = StudioCanvasDark,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
internal fun PlannerIconAction(
    painter: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    glyph: Dp = 21.dp,
    tint: Color = Color.Unspecified,
) {
    val palette = studioPalette()
    TouchTarget(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentDescription = contentDescription,
    ) {
        Icon(
            painter = painterResource(painter),
            contentDescription = null,
            tint = if (tint == Color.Unspecified) palette.ink else tint,
            modifier = Modifier.size(glyph),
        )
    }
}

@Composable
internal fun PlannerIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    glyph: Dp = 21.dp,
    tint: Color = Color.Unspecified,
) {
    val palette = studioPalette()
    TouchTarget(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentDescription = contentDescription,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (tint == Color.Unspecified) palette.ink else tint,
            modifier = Modifier.size(glyph),
        )
    }
}

@Composable
internal fun PlannerLinkAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = Icons.Filled.Add,
) {
    val palette = studioPalette()
    Row(
        modifier = modifier
            .heightIn(min = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = palette.violet,
                modifier = Modifier.size(17.dp),
            )
        }
        Text(
            text = text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = palette.violet,
        )
    }
}

internal fun plannerDateHeading(
    date: LocalDate,
    today: String,
    locale: Locale = Locale.getDefault(),
): String {
    val shortDate = AgendaRules.monthDay(date, locale)
    if (date.toString() == today) return "Today, $shortDate"
    val pattern = if (date.year == LocalDate.now().year) "EEEE, MMM d" else "EEEE, MMM d, yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

internal fun plannerWeekDayLabel(date: LocalDate, locale: Locale = Locale.getDefault()): String =
    date.format(DateTimeFormatter.ofPattern("EEEEE", locale))

internal data class PlannerEventTime(val start: String, val end: String?)

internal fun plannerEventTime(event: AgendaEvent, serverTimeZone: String): PlannerEventTime {
    if (event.allDay) return PlannerEventTime(AgendaRules.ALL_DAY, null)
    val startInstant = AgendaRules.eventInstant(event, serverTimeZone)
    val endInstant = AgendaRules.eventEndInstant(event, serverTimeZone)
    val fallback = event.start.substringAfter('T', event.start).take(5).ifEmpty { "Time unavailable" }
    val start = AgendaRules.eventEditTime(event, serverTimeZone, fallback)
    val end = if (startInstant != null && endInstant != null && endInstant.isAfter(startInstant)) {
        AgendaRules.eventEditTime(event, serverTimeZone, "", end = true).takeIf { it.isNotBlank() }
    } else {
        null
    }
    return PlannerEventTime(start, end)
}

internal fun plannerEventSubtitle(event: AgendaEvent, calendar: AgendaCalendar? = null): String {
    val name = calendar?.let(AgendaRules::calendarDisplayName) ?: AgendaRules.eventCalendarLabel(event)
    val location = AgendaRules.eventLocation(event)
    return listOfNotNull(name, location).distinct().joinToString(" · ").ifEmpty { "Google Calendar" }
}

internal fun plannerEventIcon(event: AgendaEvent): Int {
    val terms = listOfNotNull(event.title, event.location, event.calendarName?.takeUnless { "@" in it })
        .joinToString(" ")
        .lowercase(Locale.ROOT)
        .split(Regex("[^a-z]+"))
        .toSet()
    return when {
        listOf(
            "meet", "zoom", "call", "video", "standup", "meeting", "webex", "teams", "huddle", "interview",
        ).any { it in terms } ->
            R.drawable.ic_planner_video
        listOf(
            "lunch", "dinner", "breakfast", "brunch", "coffee", "food", "restaurant", "cafe",
        ).any { it in terms } ->
            R.drawable.ic_planner_food
        listOf(
            "gym", "workout", "walk", "hike", "run", "running", "strength", "training", "yoga", "fitness", "exercise",
        ).any { it in terms } ->
            R.drawable.ic_planner_fitness
        listOf("flight", "fly", "airport", "travel", "trip").any { it in terms } ->
            R.drawable.ic_planner_plane
        event.allDay -> R.drawable.ic_planner_calendar
        else -> R.drawable.ic_planner_clock
    }
}

internal data class PlannerTileVisual(val icon: Int, val tone: StudioTone)

internal fun plannerRoutineVisual(routine: Routine, missingBot: Boolean = false): PlannerTileVisual {
    val name = routine.name.lowercase(Locale.ROOT)
    val semantic = when {
        missingBot -> PlannerTileVisual(R.drawable.ic_planner_warning, StudioTone.ORANGE)
        listOf("news", "digest", "newsletter", "briefing").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_news, StudioTone.MINT)
        listOf("fare", "flight", "fly", "trip", "travel", "hotel", "itinerary").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_plane, StudioTone.BLUE)
        listOf("morning", "sunrise", "wake", "daybreak").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_sunrise, StudioTone.ORANGE)
        listOf("mail", "inbox", "email").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_mail, StudioTone.PINK)
        listOf("code", "deploy", "release", "build", "pull request").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_code, StudioTone.VIOLET)
        listOf("report", "weekly", "metric", "chart", "summary").any { it in name } ->
            PlannerTileVisual(R.drawable.ic_planner_chart, StudioTone.MINT)
        else -> {
            val index = Math.floorMod(routine.id.hashCode() + routine.name.hashCode(), StudioTone.entries.size)
            PlannerTileVisual(R.drawable.ic_studio_routines, StudioTone.entries[index])
        }
    }
    return semantic
}

@Composable
internal fun PlannerFormSection(
    header: String?,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = studioPalette()
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = PlannerGutter),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        header?.let {
            Text(
                text = it,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.sub,
                letterSpacing = 0.4.sp,
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        footer?.let {
            Text(
                text = it,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = palette.sub,
            )
        }
    }
}

@Composable
internal fun plannerOutlinedFieldColors(): TextFieldColors {
    val palette = studioPalette()
    return OutlinedTextFieldDefaults.colors(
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
    )
}
