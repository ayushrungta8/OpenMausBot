package com.openmausbot.companion.ui

import com.openmausbot.companion.R
import com.openmausbot.companion.core.Routine
import com.openmausbot.companion.core.RoutineRun
import com.openmausbot.companion.core.RoutineSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The schedule-row glyph and its tonal container, chosen from what the routine is for. */
internal data class RoutineTileVisual(val icon: Int, val tone: StudioTone)

internal fun routineTileVisual(routine: Routine, missingBot: Boolean = false): RoutineTileVisual {
    val name = routine.name.lowercase(Locale.ROOT)
    return when {
        missingBot -> RoutineTileVisual(R.drawable.ic_planner_warning, StudioTone.ORANGE)
        matchesAny(name, "voice", "audio", "call", "transcript", "dictation") ->
            RoutineTileVisual(R.drawable.ic_studio_audio_lines, StudioTone.VIOLET)
        matchesAny(
            name,
            "whatsapp", "message", "messages", "chat", "slack", "telegram", "sms",
            "reply", "replies", "discord", "imessage",
        ) -> RoutineTileVisual(R.drawable.ic_home_chat, StudioTone.MINT)
        matchesAny(name, "mail", "inbox", "email", "gmail") ->
            RoutineTileVisual(R.drawable.ic_planner_mail, StudioTone.BLUE)
        matchesAny(name, "news", "newsletter", "digest", "briefing", "headline", "headlines") ->
            RoutineTileVisual(R.drawable.ic_planner_news, StudioTone.ORANGE)
        matchesAny(name, "fare", "flight", "fly", "trip", "travel", "hotel", "itinerary") ->
            RoutineTileVisual(R.drawable.ic_planner_plane, StudioTone.BLUE)
        matchesAny(name, "morning", "sunrise", "wake", "daybreak") ->
            RoutineTileVisual(R.drawable.ic_planner_sunrise, StudioTone.ORANGE)
        matchesAny(name, "code", "deploy", "release", "build", "pull request") ->
            RoutineTileVisual(R.drawable.ic_planner_code, StudioTone.VIOLET)
        matchesAny(name, "report", "weekly", "metric", "chart", "summary") ->
            RoutineTileVisual(R.drawable.ic_planner_chart, StudioTone.MINT)
        else -> {
            val index = Math.floorMod(routine.id.hashCode() + routine.name.hashCode(), StudioTone.entries.size)
            RoutineTileVisual(R.drawable.ic_studio_routines, StudioTone.entries[index])
        }
    }
}

private fun matchesAny(text: String, vararg terms: String): Boolean = terms.any { it in text }

/** The device time zone's city, for the schedule and history time-zone captions. */
internal fun zoneCityLabel(zone: ZoneId): String {
    val id = zone.id
    return when {
        id == "UTC" || id == "Etc/UTC" || id == "GMT" || id == "Etc/GMT" || id == "UCT" || id == "Z" -> "UTC"
        id.contains('/') -> id.substringAfterLast('/').replace('_', ' ')
        else -> id
    }
}

internal fun routineScopeSummary(routines: List<Routine>): String {
    val count = routines.size
    return "$count ${plural(count, "routine")}"
}

private fun plural(count: Int, noun: String): String = if (count == 1) noun else "${noun}s"

internal fun routineScheduleHeading(routines: List<Routine>): String =
    if (routines.isNotEmpty() && routines.all { it.schedule.type == RoutineSchedule.Kind.DAILY && it.schedule.weekdays.orEmpty().toSet() == (0..6).toSet() }) {
        "Daily schedule"
    } else {
        "Upcoming"
    }

internal fun routineNextRunsZoneNote(zone: ZoneId): String =
    "Next runs shown in ${zoneCityLabel(zone)} time"

internal fun routineHistoryZoneNote(zone: ZoneId): String =
    "Run times shown in ${zoneCityLabel(zone)} time"

internal fun routineHelpTimeZoneNote(zone: ZoneId): String =
    "Schedule's next runs and History times use this phone's time zone (${zoneCityLabel(zone)} time). " +
        "Each routine's own schedule keeps its own time zone."

internal data class RoutineHistoryDay(
    val date: LocalDate,
    val label: String,
    val runs: List<RoutineRun>,
)

internal fun routineHistoryDayLabel(
    date: LocalDate,
    today: LocalDate,
    locale: Locale = Locale.getDefault(),
): String {
    if (date == today) return "Today"
    val pattern = if (date.year == today.year) "EEEE, MMM d" else "EEEE, MMM d, yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, locale))
}

internal fun routineHistoryDays(
    runs: List<RoutineRun>,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): List<RoutineHistoryDay> {
    if (runs.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<LocalDate, MutableList<RoutineRun>>()
    runs.sortedByDescending { it.scheduledFor }.forEach { run ->
        val date = Instant.ofEpochMilli(run.scheduledFor.toLong()).atZone(zone).toLocalDate()
        grouped.getOrPut(date) { mutableListOf() }.add(run)
    }
    return grouped.map { (date, dayRuns) ->
        RoutineHistoryDay(
            date = date,
            label = routineHistoryDayLabel(date, today, locale),
            runs = dayRuns,
        )
    }
}

internal fun routineRunTime(
    run: RoutineRun,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter.ofPattern("HH:mm", locale).format(
    Instant.ofEpochMilli(run.scheduledFor.toLong()).atZone(zone),
)

internal fun routineRunDuration(run: RoutineRun): String? {
    val start = run.startedAt ?: return null
    val finish = run.finishedAt ?: return null
    if (!start.isFinite() || !finish.isFinite() || start < 0.0 || finish < start) return null
    val seconds = ((finish - start) / 1000.0).toLong().coerceAtLeast(0L)
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}

internal fun routineRunHistorySubtitle(
    run: RoutineRun,
    botName: String?,
    showBot: Boolean,
): String = buildList {
    if (showBot) add(botName ?: RoutineRules.DELETED_AGENT)
    add(RoutineRules.runStatusLabel(run.status))
    routineRunDuration(run)?.let(::add)
    if (run.manual) add("Manual")
}.joinToString(" · ")
