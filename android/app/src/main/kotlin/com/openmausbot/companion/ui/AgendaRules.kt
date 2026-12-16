package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaEventInput
import com.openmausbot.companion.core.AgendaResponse
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaTask
import com.openmausbot.companion.core.AgendaTaskList
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

enum class AgendaTaskScope(val label: String) {
    BY_DATE("By date"),
    ALL_OPEN("All open"),
}

/** Pure date, timezone and validation rules for the Tasks agenda. */
object AgendaRules {
    const val ALL_DAY: String = "All day"
    const val NO_EVENTS_TITLE: String = "No events"
    const val NO_EVENTS_DESCRIPTION: String = "Nothing is scheduled for this day."
    const val NO_TASKS_TITLE: String = "No tasks"
    const val NO_TASKS_DESCRIPTION: String = "Nothing due today."
    const val NO_CALENDARS_TITLE: String = "No calendars"
    const val NO_CALENDARS_DESCRIPTION: String = "No calendars are available to show."
    const val NO_CALENDARS_SELECTED_TITLE: String = "No calendars selected"
    const val NO_CALENDARS_SELECTED_DESCRIPTION: String = "Choose calendars to see events here."
    const val NO_TASK_LISTS_TITLE: String = "No task lists"
    const val NO_TASK_LISTS_DESCRIPTION: String = "No task lists are available to show."
    const val NO_TASK_LISTS_SELECTED_TITLE: String = "No task lists selected"
    const val NO_TASK_LISTS_SELECTED_DESCRIPTION: String = "Choose task lists to see tasks here."
    const val READ_ONLY_LABEL: String = "Read-only"
    const val SHEET_TITLE: String = "Calendars and lists"
    const val SHEET_MAX_HEIGHT_FRACTION: Float = 0.72f
    const val TIME_ZONE_NOTE_PREFIX: String = "Times use "
    const val READ_ONLY_FOOTER: String =
        "Change access on the connected computer to make changes from here."
    const val CONNECTED_APPS_ACTION: String = "Connected Apps"
    const val RETRY: String = "Retry"

    fun zoneId(name: String?): ZoneId = runCatching { ZoneId.of(name ?: "UTC") }.getOrDefault(ZoneOffset.UTC)

    fun shortTimeZone(name: String?): String {
        val parsed = runCatching { ZoneId.of(name?.trim().orEmpty()) }.getOrNull() ?: return "UTC"
        return parsed.id.substringAfterLast('/').replace('_', ' ')
    }

    fun today(zoneName: String?, now: Instant = Instant.now()): String =
        now.atZone(zoneId(zoneName)).toLocalDate().toString()

    fun parseDate(value: String?): LocalDate? =
        value?.takeIf { it.length == 10 }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun dateText(date: LocalDate): String = date.toString()

    fun addDays(date: String, days: Int): String? =
        parseDate(date)?.plusDays(days.toLong())?.toString()

    fun weekStart(date: LocalDate): LocalDate =
        date.minusDays((date.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())

    fun weekDates(selected: LocalDate): List<LocalDate> {
        val start = weekStart(selected)
        return (0L..6L).map { start.plusDays(it) }
    }

    fun weekRange(selected: LocalDate): Pair<String, String> {
        val dates = weekDates(selected)
        return dates.first().toString() to dates.last().toString()
    }

    fun dateHeading(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", locale))

    fun shortDate(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        date.format(DateTimeFormatter.ofPattern("EEE, MMM d", locale))

    fun weekDayLabel(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        date.format(DateTimeFormatter.ofPattern("EEE", locale))

    fun dayNumber(date: LocalDate): String = date.dayOfMonth.toString()

    fun accessibleDate(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        date.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", locale))

    fun monthDay(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        date.format(DateTimeFormatter.ofPattern("MMM d", locale))

    fun parseInstant(value: String?, zoneName: String?): Instant? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        runCatching { return OffsetDateTime.parse(text).toInstant() }
        runCatching { return Instant.parse(text) }
        runCatching {
            return LocalDateTime.parse(text).atZone(zoneId(zoneName ?: "UTC")).toInstant()
        }
        return null
    }

    private fun eventStartDate(event: AgendaEvent, serverTimeZone: String): LocalDate? {
        val instant = parseInstant(event.start, event.timeZone ?: serverTimeZone)
            ?: event.startMs.takeIf { it > 0.0 }?.let { Instant.ofEpochMilli(it.toLong()) }
        return instant?.atZone(zoneId(serverTimeZone))?.toLocalDate()
            ?: event.start.take(10).let(::parseDate)
    }

    fun eventInstant(event: AgendaEvent, serverTimeZone: String): Instant? =
        parseInstant(event.start, event.timeZone ?: serverTimeZone)
            ?: event.startMs.takeIf { it > 0.0 }?.let { Instant.ofEpochMilli(it.toLong()) }

    fun eventEndInstant(event: AgendaEvent, serverTimeZone: String): Instant? =
        parseInstant(event.end, event.timeZone ?: serverTimeZone)
            ?: event.endMs.takeIf { it > 0.0 }?.let { Instant.ofEpochMilli(it.toLong()) }

    /** All-day events use their local date strings; timed events overlap the server's day. */
    fun eventsForDay(
        events: List<AgendaEvent>,
        date: String,
        serverTimeZone: String,
        hiddenCalendarIds: Set<String> = emptySet(),
    ): List<AgendaEvent> {
        val day = parseDate(date) ?: return emptyList()
        val zone = zoneId(serverTimeZone)
        val dayStart = day.atStartOfDay(zone).toInstant()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant()
        return visibleEvents(events, hiddenCalendarIds).filter { event ->
            if (event.allDay) {
                val start = parseDate(event.start) ?: return@filter false
                val endExclusive = parseDate(event.end) ?: start.plusDays(1)
                !day.isBefore(start) && day.isBefore(endExclusive)
            } else {
                val start = eventInstant(event, serverTimeZone) ?: return@filter false
                val end = eventEndInstant(event, serverTimeZone)
                if (end != null && end.isAfter(start)) {
                    start.isBefore(dayEnd) && end.isAfter(dayStart)
                } else {
                    !start.isBefore(dayStart) && start.isBefore(dayEnd)
                }
            }
        }.sortedWith(compareBy<AgendaEvent>({ if (it.allDay) 0 else 1 }, { eventSortInstant(it, serverTimeZone) }, { it.title }))
    }

    private fun eventSortInstant(event: AgendaEvent, serverTimeZone: String): Long =
        if (event.allDay) {
            parseDate(event.start)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli() ?: 0L
        } else {
            eventInstant(event, serverTimeZone)?.toEpochMilli()
                ?: event.startMs.takeIf { it > 0.0 }?.toLong()
                ?: Long.MAX_VALUE
        }

    private fun timeFormatter(locale: Locale): DateTimeFormatter =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)

    fun timeRangeText(
        event: AgendaEvent,
        serverTimeZone: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (event.allDay) return ALL_DAY
        val zone = zoneId(serverTimeZone)
        val start = eventInstant(event, serverTimeZone)
        val end = eventEndInstant(event, serverTimeZone)
        val formatter = timeFormatter(locale)
        if (start == null) {
            return event.start.substringAfter('T', event.start).take(5).ifEmpty { "Time unavailable" }
        }
        val startText = formatter.format(start.atZone(zone))
        if (end == null || !end.isAfter(start)) return startText
        val endText = formatter.format(end.atZone(zone))
        return "$startText – $endText"
    }

    fun eventDateText(
        event: AgendaEvent,
        serverTimeZone: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (event.allDay) {
            val start = parseDate(event.start)
            val endExclusive = parseDate(event.end)
            if (start == null) return event.start
            val lastDay = endExclusive?.minusDays(1)
            val dateText = DateTimeFormatter.ofPattern("MMMM d, yyyy", locale).format(start)
            return if (lastDay != null && lastDay.isAfter(start)) {
                "$dateText – " + DateTimeFormatter.ofPattern("MMMM d, yyyy", locale).format(lastDay)
            } else {
                dateText
            }
        }
        val zone = zoneId(serverTimeZone)
        val start = eventInstant(event, serverTimeZone) ?: return event.start
        val startDate = start.atZone(zone).toLocalDate()
        val endDate = eventEndInstant(event, serverTimeZone)?.takeIf { it.isAfter(start) }?.atZone(zone)?.toLocalDate()
        return if (endDate != null && endDate.isAfter(startDate)) {
            "${shortDate(startDate, locale)} – ${shortDate(endDate, locale)}"
        } else {
            shortDate(startDate, locale)
        }
    }

    fun eventWhenText(
        event: AgendaEvent,
        serverTimeZone: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (event.allDay) return "${ALL_DAY} · ${eventDateText(event, serverTimeZone, locale)}"
        return "${eventDateText(event, serverTimeZone, locale)} · ${timeRangeText(event, serverTimeZone, locale)}"
    }

    fun eventDetailWhen(
        event: AgendaEvent,
        serverTimeZone: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        val date = eventDateText(event, serverTimeZone, locale)
        if (event.allDay) return "$ALL_DAY · $date"
        val time = plannerEventTime(event, serverTimeZone)
        val range = time.end?.let { "${time.start} – $it" } ?: time.start
        return "$date · $range"
    }

    fun eventLocation(event: AgendaEvent): String? =
        event.location?.trim()?.takeIf { it.isNotEmpty() }

    fun eventCalendarLabel(event: AgendaEvent): String? {
        val name = event.calendarName?.trim().orEmpty()
        if (name.isEmpty() || calendarAccountAddress.containsMatchIn(name)) return null
        return name
    }

    private val calendarAccountAddress = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
    private val parentheticalEmail = Regex("\\s*\\([^)]*@[^)]*\\)")

    fun cleanDisplayName(raw: String?, fallback: String): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return fallback
        val withoutEmailNote = text.replace(parentheticalEmail, "").trim().ifEmpty { text }
        return if (calendarAccountAddress.containsMatchIn(withoutEmailNote)) fallback else withoutEmailNote
    }

    fun calendarDisplayName(calendar: AgendaCalendar): String =
        cleanDisplayName(calendar.name, if (calendar.primary) "Primary" else "Calendar")

    fun taskListDisplayName(taskList: AgendaTaskList): String =
        cleanDisplayName(taskList.title, "Tasks")

    fun visibleEvents(events: List<AgendaEvent>, hiddenCalendarIds: Set<String>): List<AgendaEvent> =
        if (hiddenCalendarIds.isEmpty()) events else events.filter { it.calendarId !in hiddenCalendarIds }

    fun visibleTasks(tasks: List<AgendaTask>, hiddenTaskListIds: Set<String>): List<AgendaTask> =
        if (hiddenTaskListIds.isEmpty()) tasks else tasks.filter { it.listId !in hiddenTaskListIds }

    private val CLOCK = Regex("([01]\\d|2[0-3]):[0-5]\\d")

    fun eventEditDate(event: AgendaEvent, serverTimeZone: String): String {
        if (event.allDay) return parseDate(event.start)?.toString() ?: event.start
        val zone = zoneId(serverTimeZone)
        return eventInstant(event, serverTimeZone)?.atZone(zone)?.toLocalDate()?.toString()
            ?: event.start.take(10).let(::parseDate)?.toString()
            ?: event.start.take(10)
    }

    fun eventEditEndDate(event: AgendaEvent, serverTimeZone: String): String {
        if (event.allDay) {
            val start = parseDate(event.start) ?: return event.end
            val end = parseDate(event.end)?.takeIf { it.isAfter(start) } ?: start.plusDays(1)
            return end.toString()
        }
        val zone = zoneId(serverTimeZone)
        val startDate = eventInstant(event, serverTimeZone)?.atZone(zone)?.toLocalDate()
        val endDate = eventEndInstant(event, serverTimeZone)?.atZone(zone)?.toLocalDate()
        if (endDate != null && (startDate == null || !endDate.isBefore(startDate))) return endDate.toString()
        return eventEditDate(event, serverTimeZone)
    }

    fun eventEditTime(
        event: AgendaEvent,
        serverTimeZone: String,
        default: String,
        end: Boolean = false,
    ): String {
        if (event.allDay) return default
        val zone = zoneId(serverTimeZone)
        val instant = if (end) eventEndInstant(event, serverTimeZone) else eventInstant(event, serverTimeZone)
        val time = instant?.atZone(zone)?.toLocalTime()?.format(DateTimeFormatter.ofPattern("HH:mm"))
        return time?.takeIf { CLOCK.matches(it) } ?: default
    }

    fun eventZone(event: AgendaEvent?, serverTimeZone: String): String =
        event?.timeZone?.takeIf { it.isNotBlank() } ?: serverTimeZone

    fun taskDate(task: AgendaTask): String? =
        task.dueDate?.takeIf { parseDate(it) != null }
            ?: task.due?.take(10)?.takeIf { parseDate(it) != null }

    fun tasksForDay(
        tasks: List<AgendaTask>,
        date: String,
        listId: String? = null,
    ): List<AgendaTask> = tasks.filter { task ->
        if (listId != null && task.listId != listId) return@filter false
        val due = taskDate(task)
        if (due == null) !task.isCompleted else due == date
    }.sortedWith(compareBy<AgendaTask>({ it.isCompleted }, { taskDate(it) ?: "9999-12-31" }, { it.title }))

    fun tasksForScope(
        tasks: List<AgendaTask>,
        date: String,
        listId: String? = null,
        scope: AgendaTaskScope = AgendaTaskScope.BY_DATE,
    ): List<AgendaTask> = tasks.filter { task ->
        if (listId != null && task.listId != listId) return@filter false
        when (scope) {
            AgendaTaskScope.BY_DATE -> taskDate(task) == date
            AgendaTaskScope.ALL_OPEN -> !task.isCompleted
        }
    }.sortedWith(
        compareBy<AgendaTask>(
            { if (scope == AgendaTaskScope.BY_DATE) it.isCompleted else false },
            { taskDate(it) ?: "9999-12-31" },
            { it.title },
        ),
    )

    fun pendingCount(tasks: List<AgendaTask>): Int = tasks.count { !it.isCompleted }

    fun tasksCountLabel(pending: Int): String = if (pending > 0) "$pending left" else "All done"

    fun taskRowMeta(
        task: AgendaTask,
        scope: AgendaTaskScope,
        listName: String?,
        locale: Locale = Locale.getDefault(),
    ): String {
        val list = cleanDisplayName(listName, "Tasks")
        if (scope == AgendaTaskScope.BY_DATE) return list
        val due = taskDate(task)?.let(::parseDate)?.let { monthDay(it, locale) } ?: "No date"
        return "$list · $due"
    }

    fun emptyTasksDescription(scope: AgendaTaskScope, listLabel: String): String {
        val list = cleanDisplayName(listLabel, "").lowercase(Locale.getDefault())
        return when (scope) {
            AgendaTaskScope.BY_DATE ->
                if (list.isEmpty()) NO_TASKS_DESCRIPTION else "Nothing due in $list."
            AgendaTaskScope.ALL_OPEN ->
                if (list.isEmpty()) "No open tasks." else "No open tasks in $list."
        }
    }

    fun taskListFilterLabel(listId: String?, lists: List<Pair<String, String>>): String =
        if (listId == null) "All task lists"
        else lists.firstOrNull { it.first == listId }?.second ?: "Task list"

    fun isDateText(value: String): Boolean = parseDate(value) != null

    fun validateEvent(
        title: String,
        date: String,
        allDay: Boolean,
        start: String,
        end: String,
        endDate: String? = null,
    ): String? {
        if (title.isBlank()) return "Add a title for this event."
        if (title.trim().length > 500) return "Keep the title under 500 characters."
        if (!isDateText(date)) return "Choose a valid date."
        val requestedEndDate = endDate?.trim().orEmpty()
        if (requestedEndDate.isNotEmpty() && !isDateText(requestedEndDate)) return "Choose a valid end date."
        val resolvedEndDate = requestedEndDate.ifEmpty { if (allDay) addDays(date, 1) ?: date else date }
        val limit = addDays(date, 366)
        if (allDay) {
            if (resolvedEndDate <= date) return "The end date must be after the start date."
            if (limit != null && resolvedEndDate > limit) return "Keep the event under a year."
            return null
        }
        val validTime = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        if (!validTime.matches(start) || !validTime.matches(end)) return "Choose a start and end time."
        if ("${resolvedEndDate}T${end}" <= "${date}T${start}") return "The end time must be after the start time."
        if (limit != null && resolvedEndDate > limit) return "Keep the event under a year."
        return null
    }

    fun validateTask(title: String, date: String): String? {
        if (title.isBlank()) return "Add a title for this task."
        if (title.trim().length > 1024) return "Keep the title under 1,024 characters."
        val trimmedDate = date.trim()
        if (trimmedDate.isNotEmpty() && !isDateText(trimmedDate)) return "Choose a valid due date."
        return null
    }

    fun buildEventInput(
        title: String,
        date: String,
        allDay: Boolean,
        start: String,
        end: String,
        timeZone: String,
        location: String,
        calendarId: String?,
        seed: AgendaEvent?,
        endDate: String? = null,
    ): AgendaEventInput {
        val requestedEndDate = endDate?.trim()?.takeIf { it.isNotEmpty() }
        val startDate = parseDate(date)
        val resolvedEndDate = if (allDay) {
            requestedEndDate ?: if (startDate != null && seed != null && seed.allDay && parseDate(seed.start) == startDate) {
                parseDate(seed.end)?.takeIf { it > startDate }?.toString() ?: addDays(date, 1)
            } else {
                addDays(date, 1)
            }
        } else {
            when {
                requestedEndDate != null -> requestedEndDate.takeIf { it != date }
                seed != null && !seed.allDay && parseDate(eventEditDate(seed, timeZone)) == parseDate(date) ->
                    eventEditEndDate(seed, timeZone).takeIf { it != date }
                else -> null
            }
        }
        return AgendaEventInput(
            title = title.trim(),
            date = date,
            allDay = allDay,
            start = if (allDay) null else start,
            end = if (allDay) null else end,
            endDate = resolvedEndDate,
            timeZone = timeZone,
            location = location.trim().takeIf { it.isNotEmpty() },
            calendarId = calendarId?.takeIf { it.isNotBlank() } ?: "primary",
        )
    }

    fun sourceLabel(state: AgendaSourceState): String = when (state) {
        AgendaSourceState.READY -> "Ready"
        AgendaSourceState.NOT_CONFIGURED -> "Not configured"
        AgendaSourceState.NEEDS_CONNECTION -> "Needs connection"
        AgendaSourceState.READ_ONLY -> "Read-only"
        AgendaSourceState.UNAVAILABLE -> "Unavailable"
        AgendaSourceState.ERROR -> "Unavailable"
        AgendaSourceState.UNKNOWN -> "Unavailable"
    }

    fun sourceRetryable(status: AgendaSourceStatus): Boolean =
        status.retryable || status.state == AgendaSourceState.ERROR ||
            status.state == AgendaSourceState.NEEDS_CONNECTION

    fun sourceNeedsConnection(status: AgendaSourceStatus): Boolean =
        status.state == AgendaSourceState.NEEDS_CONNECTION ||
            status.state == AgendaSourceState.NOT_CONFIGURED ||
            status.state == AgendaSourceState.UNAVAILABLE

    fun sourceReadable(status: AgendaSourceStatus): Boolean =
        status.canRead &&
            (status.state == AgendaSourceState.READY || status.state == AgendaSourceState.READ_ONLY)

    fun sourceReadOnly(status: AgendaSourceStatus): Boolean =
        status.state == AgendaSourceState.READ_ONLY
}
