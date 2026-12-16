package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaTask
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgendaRulesTest {
    private val zone = "America/Los_Angeles"
    private val en = Locale.US

    @Test
    fun `server timezone decides today and never device local`() {
        // 2026-12-16T02:30Z is still 2026-12-15 in Los Angeles and already the 16th in UTC.
        val instant = Instant.parse("2026-12-16T02:30:00Z")

        assertEquals("2026-12-15", AgendaRules.today(zone, instant))
        assertEquals("2026-12-16", AgendaRules.today("UTC", instant))
        assertEquals("Z", AgendaRules.zoneId("Not/AZone").id)
    }

    @Test
    fun `all-day dates stay local and span exclusive end dates`() {
        val holiday = event(
            id = "all-day",
            title = "Holiday",
            allDay = true,
            start = "2026-12-15",
            end = "2026-12-17",
        )
        val events = listOf(holiday)

        assertEquals(listOf("all-day"), AgendaRules.eventsForDay(events, "2026-12-15", zone).map { it.id })
        assertEquals(listOf("all-day"), AgendaRules.eventsForDay(events, "2026-12-16", zone).map { it.id })
        assertTrue(AgendaRules.eventsForDay(events, "2026-12-17", zone).isEmpty())
        assertEquals("All day", AgendaRules.timeRangeText(holiday, zone, en))
        assertEquals(
            "All day · December 15, 2026 – December 16, 2026",
            AgendaRules.eventWhenText(holiday, zone, en),
        )
        assertEquals("2026-12-15", AgendaRules.eventEditDate(holiday, "Asia/Tokyo"))
        assertEquals("2026-12-17", AgendaRules.eventEditEndDate(holiday, zone))
    }

    @Test
    fun `overnight timed events overlap both days and show their date range`() {
        val start = OffsetDateTime.parse("2026-12-15T22:00:00-08:00")
        val end = OffsetDateTime.parse("2026-12-16T02:00:00-08:00")
        val overnight = event(
            id = "overnight",
            title = "Night shift",
            allDay = false,
            start = start.toString(),
            end = end.toString(),
            timeZone = zone,
            startMs = start.toInstant().toEpochMilli().toDouble(),
            endMs = end.toInstant().toEpochMilli().toDouble(),
        )
        val events = listOf(overnight)
        assertEquals(listOf("overnight"), AgendaRules.eventsForDay(events, "2026-12-15", zone).map { it.id })
        assertEquals(listOf("overnight"), AgendaRules.eventsForDay(events, "2026-12-16", zone).map { it.id })
        assertTrue(AgendaRules.eventsForDay(events, "2026-12-14", zone).isEmpty())
        assertTrue(AgendaRules.eventsForDay(events, "2026-12-17", zone).isEmpty())
        assertEquals("Tue, Dec 15 – Wed, Dec 16", AgendaRules.eventDateText(overnight, zone, en))
        assertEquals("10:00 PM – 2:00 AM", AgendaRules.timeRangeText(overnight, zone, en))
        assertEquals("Tue, Dec 15 – Wed, Dec 16 · 10:00 PM – 2:00 AM", AgendaRules.eventWhenText(overnight, zone, en))
        assertEquals("2026-12-15", AgendaRules.eventEditDate(overnight, zone))
        assertEquals("2026-12-16", AgendaRules.eventEditEndDate(overnight, zone))
    }

    @Test
    fun `timed events ending at midnight stay half-open and invalid ends fall back to the start day`() {
        val start = OffsetDateTime.parse("2026-12-15T20:00:00-08:00")
        val end = OffsetDateTime.parse("2026-12-16T00:00:00-08:00")
        val midnight = event(
            id = "midnight",
            title = "Late",
            allDay = false,
            start = start.toString(),
            end = end.toString(),
            timeZone = zone,
            startMs = start.toInstant().toEpochMilli().toDouble(),
            endMs = end.toInstant().toEpochMilli().toDouble(),
        )
        assertEquals(listOf("midnight"), AgendaRules.eventsForDay(listOf(midnight), "2026-12-15", zone).map { it.id })
        assertTrue(AgendaRules.eventsForDay(listOf(midnight), "2026-12-16", zone).isEmpty())

        val dangling = event(
            id = "dangling",
            title = "No end",
            allDay = false,
            start = "2026-12-15T09:00:00-08:00",
            end = "not-a-time",
            timeZone = zone,
        )
        assertEquals(listOf("dangling"), AgendaRules.eventsForDay(listOf(dangling), "2026-12-15", zone).map { it.id })
        assertTrue(AgendaRules.eventsForDay(listOf(dangling), "2026-12-16", zone).isEmpty())
    }

    @Test
    fun `timed events are grouped and shown in the server timezone`() {
        val local = OffsetDateTime.parse("2026-12-15T20:30:00-08:00")
        val other = OffsetDateTime.parse("2026-12-15T10:00:00+09:00")
        val evening = event(
            id = "evening",
            title = "Evening review",
            allDay = false,
            start = local.toString(),
            end = local.plusMinutes(30).toString(),
            timeZone = zone,
            startMs = local.toInstant().toEpochMilli().toDouble(),
            endMs = local.plusMinutes(30).toInstant().toEpochMilli().toDouble(),
        )
        val tokyoMorning = event(
            id = "tokyo",
            title = "Tokyo morning",
            allDay = false,
            start = other.toString(),
            end = other.plusHours(1).toString(),
            timeZone = "Asia/Tokyo",
            startMs = other.toInstant().toEpochMilli().toDouble(),
            endMs = other.plusHours(1).toInstant().toEpochMilli().toDouble(),
        )
        val events = listOf(evening, tokyoMorning)

        // 01:00Z on Dec 15 is still Dec 14 17:00 in Los Angeles, while the evening event is Dec 15 there.
        assertEquals(listOf("evening"), AgendaRules.eventsForDay(events, "2026-12-15", zone).map { it.id })
        assertEquals(listOf("tokyo"), AgendaRules.eventsForDay(events, "2026-12-14", zone).map { it.id })
        assertTrue(AgendaRules.eventsForDay(events, "2026-12-15", "Asia/Tokyo").none { it.id == "evening" })
        assertEquals("8:30 PM – 9:00 PM", AgendaRules.timeRangeText(evening, zone, en))
        assertEquals("2026-12-15", AgendaRules.eventEditDate(evening, zone))
        assertEquals("20:30", AgendaRules.eventEditTime(evening, zone, "09:00"))
        assertEquals("21:00", AgendaRules.eventEditTime(evening, zone, "10:00", end = true))
        assertEquals("17:00", AgendaRules.eventEditTime(tokyoMorning, zone, "09:00"))
        assertEquals("18:00", AgendaRules.eventEditTime(tokyoMorning, zone, "10:00", end = true))
        assertEquals("2026-12-14", AgendaRules.eventEditDate(tokyoMorning, zone))
        assertEquals("Asia/Tokyo", AgendaRules.eventZone(tokyoMorning, zone))
        assertEquals(zone, AgendaRules.eventZone(null, zone))
    }

    @Test
    fun `tasks filter by due date and list while keeping undated open tasks`() {
        val tasks = listOf(
            task(id = "today", title = "Send report", dueDate = "2026-12-15", listId = "@default"),
            task(id = "done", title = "Book flight", dueDate = "2026-12-15", listId = "@default", status = "completed"),
            task(id = "other-list", title = "Design review", dueDate = "2026-12-15", listId = "work"),
            task(id = "no-date", title = "Inbox sweep", dueDate = null, listId = "@default"),
            task(id = "tomorrow", title = "Tomorrow task", dueDate = "2026-12-16", listId = "@default"),
        )

        assertEquals(
            listOf("other-list", "today", "no-date", "done"),
            AgendaRules.tasksForDay(tasks, "2026-12-15").map { it.id },
        )
        assertEquals(
            listOf("other-list"),
            AgendaRules.tasksForDay(tasks, "2026-12-15", "work").map { it.id },
        )
        assertEquals(1, AgendaRules.pendingCount(AgendaRules.tasksForDay(tasks, "2026-12-15", "work")))
        assertEquals("2026-12-15", AgendaRules.taskDate(task(id = "due-fallback", title = "x", dueDate = null, due = "2026-12-15T00:00:00.000Z")))
        assertEquals("Work", AgendaRules.taskListFilterLabel("work", listOf("@default" to "My Tasks", "work" to "Work")))
        assertEquals("All task lists", AgendaRules.taskListFilterLabel(null, emptyList()))
    }

    @Test
    fun `event validation requires a title, a date and an end after start`() {
        assertNotNull(AgendaRules.validateEvent("", "2026-12-15", false, "09:00", "10:00"))
        assertNotNull(AgendaRules.validateEvent("Review", "not-a-date", false, "09:00", "10:00"))
        assertNotNull(AgendaRules.validateEvent("Review", "2026-12-15", false, "10:00", "10:00"))
        assertNotNull(AgendaRules.validateEvent("Review", "2026-12-15", false, "11:00", "10:30"))
        assertNull(AgendaRules.validateEvent("Review", "2026-12-15", false, "09:00", "10:00"))
        assertNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", ""))
        assertNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", "", endDate = "2026-12-18"))
        assertNotNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", "", endDate = "2026-12-15"))
        assertNotNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", "", endDate = "2026-12-14"))
        assertNotNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", "", endDate = "not-a-date"))
        assertNotNull(AgendaRules.validateEvent("Holiday", "2026-12-15", true, "", "", endDate = "2028-01-01"))
        assertNull(AgendaRules.validateEvent("Night shift", "2026-12-15", false, "22:00", "02:00", endDate = "2026-12-16"))
        assertNotNull(AgendaRules.validateEvent("Night shift", "2026-12-15", false, "22:00", "02:00"))
        assertNotNull(AgendaRules.validateEvent("Night shift", "2026-12-15", false, "22:00", "02:00", endDate = "2026-12-15"))
        assertNotNull(AgendaRules.validateEvent("Night shift", "2026-12-15", false, "22:00", "02:00", endDate = "not-a-date"))
        assertNotNull(AgendaRules.validateEvent("Long", "2026-12-15", false, "09:00", "10:00", endDate = "2028-01-01"))
    }

    @Test
    fun `task validation allows an undated task and rejects invalid dates`() {
        assertNotNull(AgendaRules.validateTask("", "2026-12-15"))
        assertNull(AgendaRules.validateTask("Send report", ""))
        assertNull(AgendaRules.validateTask("Send report", "   "))
        assertNotNull(AgendaRules.validateTask("Send report", "not-a-date"))
        assertNotNull(AgendaRules.validateTask("x".repeat(1025), "2026-12-15"))
        assertNull(AgendaRules.validateTask("Send report", "2026-12-15"))
    }

    @Test
    fun `event input keeps all-day dates untouched and preserves the calendar on edit`() {
        val allDay = AgendaRules.buildEventInput(
            title = "  Holiday  ",
            date = "2026-12-15",
            allDay = true,
            start = "09:00",
            end = "10:00",
            timeZone = zone,
            location = "  Home  ",
            calendarId = "team@example.com",
            seed = null,
        )
        assertEquals("Holiday", allDay.title)
        assertEquals("2026-12-15", allDay.date)
        assertTrue(allDay.allDay)
        assertNull(allDay.start)
        assertNull(allDay.end)
        assertEquals("2026-12-16", allDay.endDate)
        assertEquals(zone, allDay.timeZone)
        assertEquals("Home", allDay.location)
        assertEquals("team@example.com", allDay.calendarId)

        val timed = AgendaRules.buildEventInput(
            title = "Review",
            date = "2026-12-15",
            allDay = false,
            start = "09:00",
            end = "10:00",
            timeZone = zone,
            location = " ",
            calendarId = null,
            seed = event(id = "e", title = "Old", allDay = false, start = "2026-12-15T09:00:00-08:00", end = "2026-12-15T10:00:00-08:00"),
        )
        assertFalse(timed.allDay)
        assertEquals("09:00", timed.start)
        assertEquals("10:00", timed.end)
        assertNull(timed.endDate)
        assertNull(timed.location)
        assertEquals("primary", timed.calendarId)

        val multiDay = AgendaRules.buildEventInput(
            title = "Conference",
            date = "2026-12-15",
            allDay = true,
            start = "",
            end = "",
            timeZone = zone,
            location = "",
            calendarId = "primary",
            seed = null,
            endDate = "2026-12-18",
        )
        assertEquals("2026-12-18", multiDay.endDate)

        val seededAllDay = AgendaRules.buildEventInput(
            title = "Conference",
            date = "2026-12-15",
            allDay = true,
            start = "",
            end = "",
            timeZone = zone,
            location = "",
            calendarId = "primary",
            seed = event(id = "multi", title = "Conference", allDay = true, start = "2026-12-15", end = "2026-12-18"),
        )
        assertEquals("2026-12-18", seededAllDay.endDate)

        val overnight = AgendaRules.buildEventInput(
            title = "Night shift",
            date = "2026-12-15",
            allDay = false,
            start = "22:00",
            end = "02:00",
            timeZone = zone,
            location = "",
            calendarId = "primary",
            seed = null,
            endDate = "2026-12-16",
        )
        assertEquals("2026-12-16", overnight.endDate)

        val sameDayOvernightInput = AgendaRules.buildEventInput(
            title = "Night shift",
            date = "2026-12-15",
            allDay = false,
            start = "22:00",
            end = "02:00",
            timeZone = zone,
            location = "",
            calendarId = "primary",
            seed = null,
            endDate = "2026-12-15",
        )
        assertNull(sameDayOvernightInput.endDate)

        val multiDaySeed = event(
            id = "multi-timed",
            title = "Night shift",
            allDay = false,
            start = "2026-12-15T22:00:00-08:00",
            end = "2026-12-16T02:00:00-08:00",
            timeZone = zone,
        )
        val preserved = AgendaRules.buildEventInput(
            title = "Night shift",
            date = "2026-12-15",
            allDay = false,
            start = "22:00",
            end = "02:00",
            timeZone = zone,
            location = "",
            calendarId = "primary",
            seed = multiDaySeed,
        )
        assertEquals("2026-12-16", preserved.endDate)
    }

    @Test
    fun `week strip starts Monday and every source state has plain wording`() {
        val wednesday = LocalDate.parse("2026-12-16")
        assertEquals("2026-12-14", AgendaRules.weekStart(wednesday).toString())
        assertEquals(
            listOf("2026-12-14", "2026-12-15", "2026-12-16", "2026-12-17", "2026-12-18", "2026-12-19", "2026-12-20"),
            AgendaRules.weekDates(wednesday).map { it.toString() },
        )
        assertEquals("2026-12-14" to "2026-12-20", AgendaRules.weekRange(wednesday))
        assertEquals("Wednesday, December 16, 2026", AgendaRules.accessibleDate(wednesday, en))
        assertEquals("Dec 16", AgendaRules.monthDay(wednesday, en))

        assertEquals("Ready", AgendaRules.sourceLabel(AgendaSourceState.READY))
        assertEquals("Not configured", AgendaRules.sourceLabel(AgendaSourceState.NOT_CONFIGURED))
        assertEquals("Needs connection", AgendaRules.sourceLabel(AgendaSourceState.NEEDS_CONNECTION))
        assertEquals("Read-only", AgendaRules.sourceLabel(AgendaSourceState.READ_ONLY))
        assertEquals("Unavailable", AgendaRules.sourceLabel(AgendaSourceState.UNAVAILABLE))
        assertEquals("Unavailable", AgendaRules.sourceLabel(AgendaSourceState.ERROR))
        assertEquals("Unavailable", AgendaRules.sourceLabel(AgendaSourceState.UNKNOWN))

        assertTrue(AgendaRules.sourceRetryable(AgendaSourceStatus(state = AgendaSourceState.ERROR, retryable = false)))
        assertFalse(AgendaRules.sourceRetryable(AgendaSourceStatus(state = AgendaSourceState.READY, retryable = false)))
        assertTrue(AgendaRules.sourceNeedsConnection(AgendaSourceStatus(state = AgendaSourceState.NEEDS_CONNECTION)))
        assertTrue(AgendaRules.sourceNeedsConnection(AgendaSourceStatus(state = AgendaSourceState.UNAVAILABLE)))
    }

    private fun event(
        id: String,
        title: String,
        allDay: Boolean,
        start: String,
        end: String,
        timeZone: String? = null,
        startMs: Double = 0.0,
        endMs: Double = 0.0,
    ) = AgendaEvent(
        id = id,
        title = title,
        allDay = allDay,
        start = start,
        end = end,
        timeZone = timeZone,
        startMs = startMs,
        endMs = endMs,
        calendarId = "primary",
    )

    private fun task(
        id: String,
        title: String,
        dueDate: String?,
        listId: String = "@default",
        due: String? = null,
        status: String = "needsAction",
    ) = AgendaTask(
        id = id,
        listId = listId,
        title = title,
        due = due,
        dueDate = dueDate,
        status = status,
    )
}
