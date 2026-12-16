package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaEvent
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AgendaReviewRulesTest {
    private val en = Locale.US
    private val zone = "America/Los_Angeles"

    @Test
    fun `event detail when shows one date and a same-day time range`() {
        val day = java.time.LocalDate.parse("2026-12-16")
        val start = day.atTime(20, 0).atZone(ZoneId.of(zone)).toOffsetDateTime()
        val end = start.plusHours(1)
        val event = AgendaEvent(
            id = "e-1",
            title = "Evening review",
            start = start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            end = end.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            timeZone = zone,
            startMs = start.toInstant().toEpochMilli().toDouble(),
            endMs = end.toInstant().toEpochMilli().toDouble(),
        )

        val whenText = AgendaRules.eventDetailWhen(event, zone, en)

        assertEquals("Wed, Dec 16 · 20:00 – 21:00", whenText)
        assertEquals(1, whenText.split("Dec 16").size - 1)
    }

    @Test
    fun `event detail when labels all-day events once`() {
        val event = AgendaEvent(
            id = "e-2",
            title = "Holiday",
            allDay = true,
            start = "2026-12-16",
            end = "2026-12-17",
            timeZone = zone,
        )

        assertEquals("All day · December 16, 2026", AgendaRules.eventDetailWhen(event, zone, en))
    }

    @Test
    fun `event details omit missing location and raw account calendar names`() {
        val event = AgendaEvent(
            id = "e-3",
            title = "Focus block",
            start = "2026-12-16T09:00:00-08:00",
            end = "2026-12-16T10:00:00-08:00",
            timeZone = zone,
            location = "   ",
            calendarName = "owner@example.com",
        )

        assertNull(AgendaRules.eventLocation(event))
        assertNull(AgendaRules.eventCalendarLabel(event))
        assertEquals("Room 2", AgendaRules.eventLocation(event.copy(location = " Room 2 ")))
        assertEquals("Work", AgendaRules.eventCalendarLabel(event.copy(calendarName = "Work")))
    }
}
