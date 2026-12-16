package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AvatarCrop
import com.openmausbot.companion.core.Instance
import com.openmausbot.companion.core.InstanceCapabilities
import com.openmausbot.companion.core.ModelCatalog
import com.openmausbot.companion.core.ModelOption
import com.openmausbot.companion.core.ModelSelection
import com.openmausbot.companion.core.ProviderSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotSettingsRulesTest {
    @Test
    fun `bot settings summaries show real current values`() {
        assertEquals("On", ProfileRules.voiceSummary(true))
        assertEquals("Off", ProfileRules.voiceSummary(false))
        assertEquals("Schedules and run history", ProfileRules.routineSummary(null, null))
        assertEquals("None", ProfileRules.routineSummary(0, 0))
        assertEquals("2 active", ProfileRules.routineSummary(2, 2))
        assertEquals("1 of 2 active", ProfileRules.routineSummary(2, 1))
        assertEquals("Mascot", ProfileRules.avatarSummary(hasImage = false, AvatarCrop.CIRCLE))
        assertEquals("Mascot", ProfileRules.avatarSummary(hasImage = true, AvatarCrop.MASCOT))
        assertEquals("Image · Rounded", ProfileRules.avatarSummary(hasImage = true, AvatarCrop.ROUNDED))
    }

    @Test
    fun `notification and voice copy name the bot whose setting changes`() {
        val footer = ProfileRules.notificationsFooter("Ryan")
        assertTrue(footer.contains("Ryan"))
        assertTrue(footer.contains("Ryan finishes or needs my input"))

        val voice = ProfileRules.voiceScopeNote("Ryan")
        assertTrue(voice.contains("Ryan"))
        assertTrue(voice.contains("voice preview"))
        assertTrue(voice.contains("Other bots"))
    }

    @Test
    fun `selected model label shows the current model without setup copy`() {
        val codex = instance("codex", default = "gpt-5", options = listOf("gpt-5" to "GPT-5", "gpt-5-mini" to "GPT-5 mini"))

        assertEquals("Workspace default", ModelRules.selectedModelLabel(emptyList(), ModelSelection("codex", "")))
        assertEquals("GPT-5 mini", ModelRules.selectedModelLabel(listOf(codex), ModelSelection("codex", "gpt-5-mini")))
        assertEquals("gpt-4", ModelRules.selectedModelLabel(listOf(codex), ModelSelection("codex", "gpt-4")))
        assertEquals("flash", ModelRules.selectedModelLabel(emptyList(), ModelSelection("codex", "vendor/flash")))
        assertFalse(ModelRules.FOOTER.contains("API key"))
        assertFalse(ModelRules.FOOTER.contains("Provider accounts"))
        assertEquals("Choose the model Ryan uses in this chat.", ModelRules.scopeNote("Ryan"))
    }

    @Test
    fun `choice sheet search filters by label detail and id`() {
        val choices = listOf(
            VoiceChoice("gpt-5", "GPT-5", "Primary model", true),
            VoiceChoice("sonnet", "Sonnet", "Fast", true),
            VoiceChoice("disabled", "Hidden", "Archived", false),
        )
        assertEquals(choices, ChoicePickerRules.filter(choices, "  "))
        assertEquals(listOf("gpt-5"), ChoicePickerRules.filter(choices, "primary").map { it.id })
        assertEquals(listOf("gpt-5"), ChoicePickerRules.filter(choices, "gpt").map { it.id })
        assertEquals(listOf("sonnet"), ChoicePickerRules.filter(choices, "SONNET").map { it.id })
        assertEquals(emptyList(), ChoicePickerRules.filter(choices, "zzz"))
        assertEquals("Search provider", ChoicePickerRules.searchPlaceholder("Provider"))
        assertEquals("Search options", ChoicePickerRules.searchPlaceholder("  "))
    }

    @Test
    fun `choice sheet opens one row above the selection`() {
        val choices = listOf("a", "b", "c", "d").map { VoiceChoice(it, it, null, true) }

        assertEquals(0, ChoicePickerRules.initialScrollIndex(choices, "a"))
        assertEquals(0, ChoicePickerRules.initialScrollIndex(choices, "b"))
        assertEquals(2, ChoicePickerRules.initialScrollIndex(choices, "d"))
        assertEquals(0, ChoicePickerRules.initialScrollIndex(choices, "missing"))
        assertTrue(ChoicePickerRules.MAX_SHEET_HEIGHT_FRACTION < 1f)
    }

    private fun instance(
        id: String,
        default: String,
        options: List<Pair<String, String>>,
    ) = Instance(
        instanceId = id,
        driverKind = id,
        snapshot = ProviderSnapshot(state = "available"),
        models = ModelCatalog(defaultModel = default, options = options.map { ModelOption(it.first, it.second) }),
        capabilities = InstanceCapabilities(effortLevels = emptyList()),
    )
}
