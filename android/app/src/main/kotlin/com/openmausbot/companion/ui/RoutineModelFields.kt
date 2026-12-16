package com.openmausbot.companion.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import com.openmausbot.companion.core.Instance
import com.openmausbot.companion.core.ModelSelection

internal fun routineModelName(instances: List<Instance>, selection: ModelSelection): String {
    val instance = instances.firstOrNull { it.instanceId == selection.instanceId }
    val label = instance?.models?.options?.firstOrNull { it.id == selection.model }?.label
    if (!label.isNullOrEmpty()) return label
    if (instance != null && instance.models.defaultModel == selection.model) {
        val defaultLabel = instance.models.options.firstOrNull { it.id == instance.models.defaultModel }?.label
        if (!defaultLabel.isNullOrEmpty()) return defaultLabel
    }
    return selection.model.substringAfterLast('/').ifEmpty { selection.instanceId }
}

@Composable
internal fun RoutineModelFields(
    botDefault: ModelSelection,
    value: ModelSelection?,
    instances: List<Instance>,
    enabled: Boolean,
    botName: String?,
    onChange: (ModelSelection?) -> Unit,
) {
    val defaultName = routineModelName(instances, botDefault).substringAfterLast(" · ")
    val botLabel = botName?.trim()?.takeIf { it.isNotEmpty() }
    val canChooseSpecific = instances.isNotEmpty() || value != null
    ChoicePicker(
        label = "Model",
        choices = listOf(
            VoiceChoice(
                "default",
                "Bot’s model · $defaultName",
                botLabel?.let { "Uses $it’s current model" } ?: "Uses the bot’s current model",
                true,
            ),
            VoiceChoice(
                "specific",
                "Choose another model",
                "Only this routine changes",
                canChooseSpecific,
            ),
        ),
        selected = if (value == null) "default" else "specific",
        enabled = enabled,
        onSelect = { onChange(if (it == "specific") botDefault else null) },
    )
    if (value == null) return

    val selectedName = routineModelName(instances, value)
    val instance = instances.firstOrNull { it.instanceId == value.instanceId }
    val providers = instances.map {
        VoiceChoice(it.instanceId, ModelRules.instanceLabel(it), null, it.snapshot.isAvailable)
    }
    ChoicePicker(
        label = "Provider",
        choices = if (instance == null) providers + VoiceChoice(value.instanceId, value.instanceId, null, false)
            else providers,
        selected = value.instanceId,
        enabled = enabled && instances.isNotEmpty(),
        onSelect = { id -> instances.firstOrNull { it.instanceId == id }?.let { onChange(ModelRules.defaultsFor(it, value)) } },
    )
    ChoicePicker(
        label = "Model for this routine",
        choices = ModelRules.modelChoices(instance, value.model).map { VoiceChoice(it.id, it.label, null, true) },
        selected = value.model,
        enabled = enabled && instance?.snapshot?.isAvailable == true,
        onSelect = { onChange(value.copy(model = it)) },
    )
    val effortLevels = ModelRules.effortLevels(instance)
    if (effortLevels.isNotEmpty()) {
        ChoicePicker(
            label = "Reasoning effort",
            choices = listOf(VoiceChoice("", ModelRules.DEFAULT_EFFORT_LABEL, null, true)) +
                effortLevels.map { VoiceChoice(it, ModelRules.effortLabel(it), null, true) },
            selected = value.effort.orEmpty(),
            enabled = enabled && instance?.snapshot?.isAvailable == true,
            onSelect = { onChange(value.copy(effort = it.ifEmpty { null })) },
        )
    }
    Text(
        text = "Only this routine uses $selectedName. The bot’s other chats and routines keep its model.",
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = studioPalette().sub,
    )
}
