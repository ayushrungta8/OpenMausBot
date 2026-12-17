package com.openmausbot.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class PinnedWidgetContentTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun laysOutTheAllowedHomeWidgetTreeInReadingOrder() {
        val lines = PinnedWidgetContent.lines(
            json(
                """{"type":"Card","children":[
                    {"type":"Caption","value":"in 24 min"},
                    {"type":"Title","value":"Budget review"},
                    {"type":"Row","children":[{"type":"Text","value":"Room"},{"type":"Badge","label":"4B"}]},
                    {"type":"Progress","label":"Prep","value":3,"max":5},
                    {"type":"Button","label":"Join","onClickAction":{"type":"open_url","payload":{"url":"https://meet.example.com/abc"}}}
                ]}""",
            ),
        )
        assertEquals(listOf("in 24 min", "Budget review", "Room · 4B", "Prep · 3 / 5", "Join"), lines.map { it.text })
        assertEquals(PinnedWidgetTone.CAPTION, lines[0].tone)
        assertEquals(PinnedWidgetTone.TITLE, lines[1].tone)
        assertEquals(PinnedWidgetAction.OpenUrl("https://meet.example.com/abc"), lines[4].action)
    }

    @Test
    fun opensAThreadOnTheDeviceWithItsOwner() {
        assertEquals(
            PinnedWidgetAction.OpenThread("b1", "t-2"),
            PinnedWidgetContent.action(json("""{"type":"open_thread","payload":{"botId":"b1","threadId":"t-2"}}""")),
        )
        assertEquals(
            PinnedWidgetAction.OpenThread("g1", "t-3"),
            PinnedWidgetContent.action(json("""{"type":"open_thread","payload":{"groupId":"g1","threadId":"t-3"}}""")),
        )
        assertNull(PinnedWidgetContent.action(json("""{"type":"open_thread","payload":{"botId":"b1","threadId":"../x"}}""")))
    }

    @Test
    fun refusesUnsafeLinksAndCapsTheLineCount() {
        assertNull(PinnedWidgetContent.action(json("""{"type":"open_url","payload":{"url":"javascript:alert(1)"}}""")))
        assertNull(PinnedWidgetContent.action(json("""{"type":"open_phone_pairing"}""")))

        val children = (1..10).joinToString(",") { """{"type":"Text","value":"Line $it"}""" }
        val lines = PinnedWidgetContent.lines(json("""{"type":"Card","children":[$children]}"""))
        assertEquals(8, lines.size)
        assertEquals("…", lines.last().text)
        assertTrue(lines.dropLast(1).all { it.text.startsWith("Line ") })
    }
}
