package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaCalendar
import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaTask
import com.openmausbot.companion.core.AgendaTaskList
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AgendaDesignRulesTest {
    private val en = Locale.US

    @Test
    fun `timezone labels stay short and readable`() {
        assertEquals("Bangkok", AgendaRules.shortTimeZone("Asia/Bangkok"))
        assertEquals("Los Angeles", AgendaRules.shortTimeZone("America/Los_Angeles"))
        assertEquals("Berlin", AgendaRules.shortTimeZone("Europe/Berlin"))
        assertEquals("UTC", AgendaRules.shortTimeZone("UTC"))
        assertEquals("UTC", AgendaRules.shortTimeZone(null))
        assertEquals("UTC", AgendaRules.shortTimeZone("Not/AZone"))
    }

    @Test
    fun `by date keeps completed tasks due that day while all open includes every undated or future open task`() {
        val tasks = listOf(
            task("today", "Send report", "2026-12-16", "@default"),
            task("done", "Book flight", "2026-12-16", "@default", status = "completed"),
            task("work", "Design review", "2026-12-16", "work"),
            task("no-date", "Inbox sweep", null, "@default"),
            task("tomorrow", "Future task", "2026-12-17", "@default"),
            task("done-other", "Old task", "2026-12-16", "work", status = "completed"),
        )

        assertEquals(
            listOf("work", "today", "done", "done-other"),
            AgendaRules.tasksForScope(tasks, "2026-12-16", scope = AgendaTaskScope.BY_DATE).map { it.id },
        )
        assertEquals(
            listOf("work", "done-other"),
            AgendaRules.tasksForScope(tasks, "2026-12-16", "work", AgendaTaskScope.BY_DATE).map { it.id },
        )
        assertEquals(
            listOf("work", "today", "tomorrow", "no-date"),
            AgendaRules.tasksForScope(tasks, "2026-12-16", scope = AgendaTaskScope.ALL_OPEN).map { it.id },
        )
        assertEquals(
            listOf("work"),
            AgendaRules.tasksForScope(tasks, "2026-12-16", "work", AgendaTaskScope.ALL_OPEN).map { it.id },
        )
        assertEquals(2, AgendaRules.pendingCount(AgendaRules.tasksForScope(tasks, "2026-12-16")))
    }

    @Test
    fun `task copy matches the agenda header and row wording`() {
        val dueToday = task("today", "Send report", "2026-12-16", "work")
        val undated = task("none", "Inbox sweep", null, "work")

        assertEquals(AgendaTaskScope.BY_DATE.label, "By date")
        assertEquals(AgendaTaskScope.ALL_OPEN.label, "All open")
        assertEquals("2 left", AgendaRules.tasksCountLabel(2))
        assertEquals("All done", AgendaRules.tasksCountLabel(0))
        assertEquals("Work", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.BY_DATE, "Work", en))
        assertEquals("Work · Dec 16", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.ALL_OPEN, "Work", en))
        assertEquals("Work · No date", AgendaRules.taskRowMeta(undated, AgendaTaskScope.ALL_OPEN, "Work", en))
        assertEquals("Tasks · Dec 16", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.ALL_OPEN, " ", en))
        assertEquals("Tasks", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.BY_DATE, "person@example.com", en))
        assertEquals("Nothing due today.", AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, ""))
        assertEquals("Nothing due in work.", AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, "Work"))
        assertEquals("No open tasks.", AgendaRules.emptyTasksDescription(AgendaTaskScope.ALL_OPEN, ""))
        assertEquals("No open tasks in work.", AgendaRules.emptyTasksDescription(AgendaTaskScope.ALL_OPEN, "Work"))
        assertEquals(AgendaRules.NO_TASKS_DESCRIPTION, AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, ""))
        assertEquals("No calendars selected", AgendaRules.NO_CALENDARS_SELECTED_TITLE)
        assertEquals("No task lists selected", AgendaRules.NO_TASK_LISTS_SELECTED_TITLE)
        assertNotEquals(AgendaRules.NO_EVENTS_DESCRIPTION, AgendaRules.NO_CALENDARS_SELECTED_DESCRIPTION)
        assertNotEquals(AgendaRules.NO_TASKS_DESCRIPTION, AgendaRules.NO_TASK_LISTS_SELECTED_DESCRIPTION)
        assertEquals("Calendars and lists", AgendaRules.SHEET_TITLE)
    }

    @Test
    fun `event subtitles identify the calendar alongside the location and hide account emails`() {
        assertEquals(
            "Work · Studio 2",
            plannerEventSubtitle(event(location = "Studio 2", calendarName = "Old name"), AgendaCalendar("work", "Work")),
        )
        assertEquals("Home", plannerEventSubtitle(event(location = "Home", calendarName = "Home")))
        val email = "person@example.com"
        assertEquals(
            "Room 2",
            plannerEventSubtitle(event(location = "Room 2", calendarName = email)),
        )
        assertEquals(
            "Work calendar",
            plannerEventSubtitle(event(location = " ", calendarName = "Work calendar")),
        )
        assertEquals(
            "Google Calendar",
            plannerEventSubtitle(event(location = null, calendarName = email)),
        )
        assertEquals(
            "Google Calendar",
            plannerEventSubtitle(event(location = null, calendarName = "  ")),
        )
        assertEquals(
            "Google Calendar",
            plannerEventSubtitle(event(location = null, calendarName = "Team (person@example.com)")),
        )
    }

    @Test
    fun `calendar and task list names hide emails and fall back to readable labels`() {
        assertEquals(
            "Primary",
            AgendaRules.calendarDisplayName(AgendaCalendar("primary", "", primary = true)),
        )
        assertEquals(
            "Work",
            AgendaRules.calendarDisplayName(AgendaCalendar("work", "Work (person@example.com)")),
        )
        assertEquals(
            "Calendar",
            AgendaRules.calendarDisplayName(AgendaCalendar("other", "person@example.com")),
        )
        assertEquals(
            "Family",
            AgendaRules.calendarDisplayName(AgendaCalendar("family", "Family")),
        )
        assertEquals("Tasks", AgendaRules.taskListDisplayName(AgendaTaskList("x", " ")))
        assertEquals("Tasks", AgendaRules.taskListDisplayName(AgendaTaskList("x", "person@example.com")))
        assertEquals("Errands", AgendaRules.taskListDisplayName(AgendaTaskList("x", "Errands (person@example.com)")))
    }

    @Test
    fun `calendar and task list choices filter independently and start selected`() {
        val events = listOf(
            event(id = "a", calendarId = "cal-a"),
            event(id = "b", calendarId = "cal-b"),
            event(id = "c", calendarId = "cal-c"),
        )
        val tasks = listOf(
            task("t-a", "A", "2026-12-16", "list-a"),
            task("t-b", "B", "2026-12-16", "list-b"),
        )
        val selection = AgendaSelection()
        assertTrue(selection.isCalendarSelected("cal-a"))
        assertTrue(selection.isTaskListSelected("list-a"))
        assertEquals(listOf("a", "b", "c"), AgendaRules.visibleEvents(events, emptySet()).map { it.id })
        assertEquals(listOf("a", "c"), AgendaRules.visibleEvents(events, setOf("cal-b")).map { it.id })
        assertEquals(
            listOf("a", "c"),
            AgendaRules.eventsForDay(events, "2026-12-16", "UTC", setOf("cal-b")).map { it.id },
        )
        assertEquals(listOf("t-a"), AgendaRules.visibleTasks(tasks, setOf("list-b")).map { it.id })
        val hiddenCalendar = selection.toggleCalendar("cal-a")
        assertFalse(hiddenCalendar.isCalendarSelected("cal-a"))
        assertTrue(hiddenCalendar.isTaskListSelected("list-a"))
        val hiddenBoth = hiddenCalendar.toggleTaskList("list-a")
        assertFalse(hiddenBoth.isTaskListSelected("list-a"))
        assertTrue(hiddenBoth.toggleCalendar("cal-a").toggleTaskList("list-a").hiddenCalendarIds.isEmpty())
    }

    @Test
    fun `three calendars and two task lists receive distinct color cues`() {
        val calendarIds = listOf("cal-a", "cal-b", "cal-c")
        val tones = calendarIds.map { agendaToneFor(it, calendarIds) }
        assertEquals(3, tones.toSet().size)
        val listTones = listOf("list-a", "list-b").map { agendaToneFor(it, listOf("list-a", "list-b"), StudioTone.MINT) }
        assertEquals(2, listTones.toSet().size)
        assertEquals(5, (tones + listTones).distinct().size)
    }

    @Test
    fun `source rules distinguish readable, read-only and missing connections`() {
        assertTrue(AgendaRules.sourceReadable(AgendaSourceStatus(state = AgendaSourceState.READY, canRead = true)))
        assertTrue(AgendaRules.sourceReadable(AgendaSourceStatus(state = AgendaSourceState.READ_ONLY, canRead = true)))
        assertFalse(AgendaRules.sourceReadable(AgendaSourceStatus(state = AgendaSourceState.READ_ONLY, canRead = false)))
        assertFalse(
            AgendaRules.sourceReadable(AgendaSourceStatus(state = AgendaSourceState.NEEDS_CONNECTION, canRead = false)),
        )
        assertTrue(AgendaRules.sourceReadOnly(AgendaSourceStatus(state = AgendaSourceState.READ_ONLY)))
        assertFalse(AgendaRules.sourceReadOnly(AgendaSourceStatus(state = AgendaSourceState.READY)))
    }

    private fun task(
        id: String,
        title: String,
        dueDate: String?,
        listId: String,
        status: String = "needsAction",
    ) = AgendaTask(
        id = id,
        listId = listId,
        title = title,
        dueDate = dueDate,
        status = status,
    )

    private fun event(
        location: String? = null,
        calendarName: String? = null,
        id: String = "e-1",
        calendarId: String = "primary",
    ) = AgendaEvent(
        id = id,
        title = "Planning",
        allDay = true,
        start = "2026-12-16",
        end = "2026-12-17",
        location = location,
        calendarId = calendarId,
        calendarName = calendarName,
    )
}
