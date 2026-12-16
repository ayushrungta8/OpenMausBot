package com.openmausbot.companion.ui

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class RosterHomeDesignTest {
    private val zone = ZoneOffset.UTC
    private val locale = Locale.US
    private val now = LocalDateTime.of(2026, 12, 17, 15, 0)
        .toInstant(ZoneOffset.UTC)
        .toEpochMilli()

    private fun at(month: Int, day: Int, hour: Int, minute: Int): Double =
        LocalDateTime.of(2026, month, day, hour, minute)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
            .toDouble()

    @Test
    fun `home rows show the clock today and a short date on earlier days`() {
        val today = at(12, 17, 9, 30)
        assertEquals(RelativeStamp.time(today, zone, locale), RosterLayout.rowStamp(today, now, zone, locale))
        assertEquals("Dec 16", RosterLayout.rowStamp(at(12, 16, 23, 59), now, zone, locale))
        assertEquals("Dec 14", RosterLayout.rowStamp(at(12, 14, 12, 0), now, zone, locale))
        assertEquals("Dec 2", RosterLayout.rowStamp(at(12, 2, 12, 0), now, zone, locale))
        assertEquals("", RosterLayout.rowStamp(0.0, now, zone, locale))
    }

    @Test
    fun `a blank preview falls back to the bot role and a draft still wins`() {
        assertEquals("Chief of Staff", RosterLayout.rowPreview("", "Chief of Staff", null))
        assertEquals("Chief of Staff", RosterLayout.rowPreview("   ", "Chief of Staff", null))
        assertEquals("Draft: follow up", RosterLayout.rowPreview("", "Chief of Staff", "follow up"))
        assertEquals(
            "Release notes · Ready for review.",
            RosterLayout.rowPreview("## Release notes\n\n- **Ready for review.**", "Chief of Staff", null),
        )
    }

    @Test
    fun `one group is labelled Group and several are Groups`() {
        assertEquals("Group", RosterLayout.groupLabel(1))
        assertEquals("Groups", RosterLayout.groupLabel(0))
        assertEquals("Groups", RosterLayout.groupLabel(2))
    }
}
