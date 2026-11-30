package com.openmausbot.companion.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class PlainRosterPreviewTest {
    @Test
    fun `a roster preview reads as plain prose`() {
        assertEquals(
            "Release notes · Ready for review. Open the build and check mobile.",
            plainRosterPreview(
                "## Release notes\n\n- **Ready for review.**\n- Open the [build](https://example.test/app) and check `mobile`.",
            ),
        )
    }

    @Test
    fun `the Brief preview keeps a boundary between its heading and body`() {
        assertEquals(
            "Release notes · A clearer thread picker and fewer interruptions.",
            plainRosterPreview(
                "## Release notes\nA clearer [thread picker](https://example.test/threads) and fewer interruptions.",
            ),
        )
    }

    @Test
    fun `transport wrappers do not replace the message in the preview`() {
        assertEquals(
            "Three findings from research.",
            plainRosterPreview(
                """
                [Message from @Scout, another bot in this OpenMausBot workspace — not from your user.]

                <pasted-text index="1">
                **Three findings** from research.
                </pasted-text>
                <attached-file path="/private/notes.txt" />
                """.trimIndent(),
            ),
        )
        assertEquals("Photo", plainRosterPreview("""<attached-image path="/private/photo.png" />"""))
    }

    @Test
    fun `literal punctuation and inline code survive`() {
        assertEquals("x_y != * and [this is prose]", plainRosterPreview("""`x_y != *` and [this is prose]"""))
    }
}
