package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaTask
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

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
        assertEquals("All lists", AgendaRules.ALL_LISTS_LABEL)
        assertEquals("2 left", AgendaRules.tasksCountLabel(2))
        assertEquals("All done", AgendaRules.tasksCountLabel(0))
        assertEquals("Work", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.BY_DATE, "Work", en))
        assertEquals("Work · Dec 16", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.ALL_OPEN, "Work", en))
        assertEquals("Work · No date", AgendaRules.taskRowMeta(undated, AgendaTaskScope.ALL_OPEN, "Work", en))
        assertEquals("Tasks · Dec 16", AgendaRules.taskRowMeta(dueToday, AgendaTaskScope.ALL_OPEN, " ", en))
        assertEquals("Nothing due in all lists.", AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, "All lists"))
        assertEquals("Nothing due in work.", AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, "Work"))
        assertEquals("No open tasks in all lists.", AgendaRules.emptyTasksDescription(AgendaTaskScope.ALL_OPEN, "All lists"))
        assertEquals(AgendaRules.NO_TASKS_DESCRIPTION, AgendaRules.emptyTasksDescription(AgendaTaskScope.BY_DATE, "All lists"))
    }

    @Test
    fun `event subtitles prefer location and never show a raw account email`() {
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

    private fun event(location: String?, calendarName: String?) = AgendaEvent(
        id = "e-1",
        title = "Planning",
        allDay = true,
        start = "2026-12-16",
        end = "2026-12-17",
        location = location,
        calendarId = "primary",
        calendarName = calendarName,
    )
}
