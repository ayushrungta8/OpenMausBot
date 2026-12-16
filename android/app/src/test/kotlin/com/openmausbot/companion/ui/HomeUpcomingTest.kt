package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AgendaEvent
import com.openmausbot.companion.core.AgendaResponse
import com.openmausbot.companion.core.AgendaSourceState
import com.openmausbot.companion.core.AgendaSourceStatus
import com.openmausbot.companion.core.AgendaSources
import com.openmausbot.companion.core.Bot
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.Session
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeUpcomingTest {
    @Test
    fun `home passes a fresh snapshot once to the same bot only`() {
        val agenda = HomeAgenda()
        val now = Instant.parse("2026-12-16T10:00:00Z")
        val data = AgendaResponse(
            timeZone = "UTC",
            sources = readable(),
            events = listOf(event("later", "Later", start = "2026-12-16T12:00:00Z")),
        )
        agenda.store("a", data, now)
        assertNull(agenda.take("b", now))
        agenda.store("a", data, now)
        assertNull(agenda.take("a", now.plusSeconds(60)))
        agenda.store("a", data, now)
        assertEquals(data, agenda.take("a", now.plusSeconds(30)))
        assertNull(agenda.take("a", now.plusSeconds(31)))
        assertEquals("Later", agenda.upcoming("a", now.plusSeconds(31))?.title)
        assertNull(agenda.upcoming("a", now.plusSeconds(60)))
        assertNull(agenda.upcoming("b", now))
    }

    @Test
    fun `next keeps only future timed events later today`() {
        val zone = "Asia/Bangkok"
        val now = Instant.parse("2026-12-16T10:00:00Z")
        val response = AgendaResponse(
            timeZone = zone,
            sources = readable(),
            events = listOf(
                event("all-day", "Holiday", start = "2026-12-16", allDay = true),
                event("past", "Past", start = "2026-12-16T16:59:00+07:00"),
                event("now", "Now", start = "2026-12-16T17:00:00+07:00"),
                event("tomorrow", "Tomorrow", start = "2026-12-17T00:30:00+07:00"),
                event("cancelled", "Cancelled", start = "2026-12-16T18:00:00+07:00", status = "cancelled"),
                event("late", "Late", start = "2026-12-16T20:00:00+07:00"),
                event("soon", "Soon", start = "2026-12-16T18:30:00+07:00"),
            ),
        )

        val next = HomeUpcoming.next(response, now)!!

        assertEquals("Soon", next.title)
        assertEquals("18:30", next.time)
        assertEquals(Instant.parse("2026-12-16T11:30:00Z"), next.start)
    }

    @Test
    fun `next orders by instant and renders the server timezone in 24 hour time`() {
        val now = Instant.parse("2026-12-16T10:00:00Z")
        val serverZone = "America/Los_Angeles"
        val events = listOf(
            event(
                "new-york",
                "New York morning",
                start = "2026-12-16T09:00:00-05:00",
                timeZone = "America/New_York",
            ),
            event(
                "utc-later",
                "UTC later",
                start = "2026-12-16T15:00:00+00:00",
                timeZone = "UTC",
            ),
            event(
                "tokyo-local",
                "Tokyo local",
                start = "2026-12-16T23:30:00",
                timeZone = "Asia/Tokyo",
            ),
            event(
                "next-tokyo-day",
                "Next Tokyo day",
                start = "2026-12-17T07:00:00+09:00",
                timeZone = "Asia/Tokyo",
            ),
            event(
                "tomorrow-pst",
                "Tomorrow PST",
                start = "2026-12-17T08:00:00Z",
                timeZone = "UTC",
            ),
        )
        val response = AgendaResponse(timeZone = serverZone, sources = readable(), events = events)

        val next = HomeUpcoming.next(response, now)!!
        assertEquals("New York morning", next.title)
        assertEquals("06:00", next.time)

        val withoutNewYork = response.copy(events = events.filter { it.id != "new-york" })
        assertEquals("Tokyo local" to "06:30", HomeUpcoming.next(withoutNewYork, now)?.let { it.title to it.time })

        val padded = response.copy(
            events = listOf(event("padding", "Padding", start = "2026-12-16T16:05:00Z", timeZone = "UTC")),
        )
        assertEquals("08:05", HomeUpcoming.next(padded, now)?.time)
    }

    @Test
    fun `next omits unreadable, unavailable and empty calendars`() {
        val now = Instant.parse("2026-12-16T10:00:00Z")
        val event = event("later", "Later", start = "2026-12-16T12:00:00Z")
        val base = AgendaResponse(timeZone = "UTC", events = listOf(event))

        val ready = base.copy(sources = readable(AgendaSourceState.READY, canRead = true))
        val readOnly = base.copy(sources = readable(AgendaSourceState.READ_ONLY, canRead = true))
        assertEquals("12:00", HomeUpcoming.next(ready, now)?.time)
        assertEquals("12:00", HomeUpcoming.next(readOnly, now)?.time)

        listOf(
            AgendaSourceState.READY to false,
            AgendaSourceState.READ_ONLY to false,
            AgendaSourceState.NEEDS_CONNECTION to true,
            AgendaSourceState.UNAVAILABLE to true,
            AgendaSourceState.ERROR to true,
            AgendaSourceState.UNKNOWN to true,
            AgendaSourceState.NOT_CONFIGURED to true,
        ).forEach { (state, canRead) ->
            val response = base.copy(sources = readable(state, canRead))
            assertNull(HomeUpcoming.next(response, now), "expected $state/$canRead to be omitted")
        }
        assertNull(HomeUpcoming.next(ready.copy(events = emptyList()), now))
    }

    @Test
    fun `default bot skips hidden bots and the read needs a live paired connection`() {
        val hidden = bot("hidden").copy(hidden = true)
        val first = bot("first")
        val second = bot("second")

        assertEquals("first", HomeUpcoming.defaultBot(listOf(hidden, first, second))?.id)
        assertNull(HomeUpcoming.defaultBot(listOf(hidden, bot("other").copy(hidden = true))))

        assertTrue(HomeUpcoming.canLoad(Session.Status.Live, "computer-1", searching = false))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Live, "computer-1", searching = true))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Live, null, searching = false))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Connecting, "computer-1", searching = false))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Offline("offline"), "computer-1", searching = false))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Unpaired, "computer-1", searching = false))
        assertFalse(HomeUpcoming.canLoad(Session.Status.Unauthorized, "computer-1", searching = false))
    }

    @Test
    fun `next falls back to startMs, UTC and an untitled title for malformed fields`() {
        val now = Instant.parse("2026-12-16T10:00:00Z")
        val start = Instant.parse("2026-12-16T11:00:00Z")
        val malformed = AgendaEvent(
            id = "fallback",
            title = " ",
            allDay = false,
            start = "not-a-time",
            end = "",
            startMs = start.toEpochMilli().toDouble(),
            endMs = start.toEpochMilli().toDouble(),
        )
        val response = AgendaResponse(
            timeZone = "Not/AZone",
            sources = readable(),
            events = listOf(malformed),
        )

        val next = HomeUpcoming.next(response, now)!!

        assertEquals("Untitled event", next.title)
        assertEquals("11:00", next.time)
        assertEquals(start, next.start)
    }

    @Test
    fun `visible drops an event once its start has passed`() {
        val event = HomeUpcomingEvent(
            title = "Soon",
            time = "18:30",
            start = Instant.parse("2026-12-16T11:30:00Z"),
        )

        assertNotNull(HomeUpcoming.visible(event, Instant.parse("2026-12-16T11:29:59Z")))
        assertNull(HomeUpcoming.visible(event, Instant.parse("2026-12-16T11:30:00Z")))
        assertNull(HomeUpcoming.visible(null, Instant.parse("2026-12-16T11:00:00Z")))
    }

    private fun readable(
        state: AgendaSourceState = AgendaSourceState.READY,
        canRead: Boolean = true,
    ): AgendaSources = AgendaSources(
        googlecalendar = AgendaSourceStatus(state = state, canRead = canRead),
    )

    private fun event(
        id: String,
        title: String,
        start: String,
        allDay: Boolean = false,
        timeZone: String? = null,
        status: String = "confirmed",
    ): AgendaEvent = AgendaEvent(
        id = id,
        title = title,
        allDay = allDay,
        start = start,
        end = "",
        timeZone = timeZone,
        status = status,
    )

    private fun bot(id: String): Bot = Bot(
        id = id,
        threadId = "$id-main",
        name = id,
        title = "",
        description = "",
        notifications = true,
        color = "purple",
        unread = false,
        modelSelection = ModelSelection("instance-1", "model-1"),
        createdAt = 0.0,
    )
}
