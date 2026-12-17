package com.openmausbot.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

class PhoneExtrasTest {
    private fun widget(id: String, updatedAt: Long, title: String = "Widget") = HomeWidget(
        id = id,
        botId = "b1",
        threadId = "t1",
        title = title,
        size = "small",
        root = Json.parseToJsonElement("""{"type":"Card","children":[]}"""),
        createdAt = 1,
        updatedAt = updatedAt,
    )

    @Test
    fun homeWidgetFramesReplaceInPlaceAndKeepTheNewestFirst() {
        var state = CompanionState()
        state = state.apply(Frame.HomeWidgetChanged(widget("hwfirst123", 10, "First")))
        state = state.apply(Frame.HomeWidgetChanged(widget("hwsecond123", 20, "Second")))
        assertEquals("hwsecond123", state.latestHomeWidget?.id)

        state = state.apply(Frame.HomeWidgetChanged(widget("hwfirst123", 30, "First again")))
        assertEquals(listOf("hwfirst123", "hwsecond123"), state.homeWidgets.map { it.id })
        assertEquals("First again", state.latestHomeWidget?.title)

        state = state.apply(Frame.HomeWidgetDeleted("hwfirst123"))
        assertEquals(listOf("hwsecond123"), state.homeWidgets.map { it.id })
        state = state.apply(Frame.HomeWidgetDeleted("hwsecond123"))
        assertNull(state.latestHomeWidget)
    }

    @Test
    fun decodesHomeWidgetFramesAndListsWithoutKnowingNewerFields() {
        val stream = CompanionJson.decodeFromString<StreamFrame>(
            """{"kind":"home-widget","seq":4,"widget":{"id":"hwabcdef12","botId":"b1","threadId":"t1","title":"Score","size":"medium","root":{"type":"Card","children":[]},"createdAt":1,"updatedAt":2,"future":true}}""",
        )
        assertEquals(4, stream.seq)
        assertEquals("Score", (stream.frame as Frame.HomeWidgetChanged).widget.title)

        val deleted = CompanionJson.decodeFromString<StreamFrame>(
            """{"kind":"home-widget.deleted","seq":5,"id":"hwabcdef12"}""",
        )
        assertEquals(Frame.HomeWidgetDeleted("hwabcdef12"), deleted.frame)

        val list = CompanionJson.decodeFromString<HomeWidgetList>(
            """{"widgets":[{"id":"hwabcdef12","botId":"b1","threadId":"t1","title":"Score","size":"small","root":{"type":"Card","children":[]},"createdAt":1,"updatedAt":2}]}""",
        )
        assertEquals("hwabcdef12", list.widgets.newest?.id)
    }

    @Test
    fun decodesSuggestedReplySettingAndAnswerWithDefaults() {
        assertEquals(true, CompanionJson.decodeFromString<SuggestedReplySetting>("""{"on":true}""").on)
        val answer = CompanionJson.decodeFromString<SuggestedReplyAnswer>("""{"text":"Next","texts":[" Next ","","Later","Third","Fourth"]}""")
        assertEquals(listOf("Next", "Later", "Third"), answer.suggestions)
        assertEquals(false, answer.off)
    }
}
