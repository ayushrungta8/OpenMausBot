package com.openmausbot.companion.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class OverviewRulesTest {
    @Test
    fun `the title names the bot`() {
        assertEquals("What Maus does", OverviewRules.title("Maus"))
        assertEquals("Bot overview", OverviewRules.title(""))
    }

    @Test
    fun `instructions keep plain text without document metadata`() {
        assertEquals("", OverviewRules.instructions("<!-- hindsight-memory:start -->\n## Durable memory"))
        assertEquals("", OverviewRules.instructions("<!-- a comment cut off by the excerpt"))
        assertEquals(
            "Check primary sources before reporting.",
            OverviewRules.instructions("<!-- internal\nmetadata -->\n## Standing instructions\n\nCheck **primary sources** before reporting."),
        )
    }

    @Test
    fun `history uses readable labels and preserves prose`() {
        assertEquals("Standing instructions updated", OverviewRules.changeSummary("soul: 468 → 370 bytes"))
        assertEquals("Spoken replies preference updated", OverviewRules.changeSummary("speakReplies: \"off\" → \"on\""))
        assertEquals("Added a research routine.", OverviewRules.changeSummary("Added a research routine."))
    }
}
