package com.openmausbot.companion.ui

import androidx.compose.runtime.Composable
import com.openmausbot.companion.core.Instance
import com.openmausbot.companion.core.ModelSelection

@Composable
internal fun RoutineModelFields(
    botDefault: ModelSelection,
    value: ModelSelection?,
    instances: List<Instance>,
    enabled: Boolean,
    onChange: (ModelSelection?) -> Unit,
) {
    ChoicePicker(
        label = "AI for this routine",
        choices = listOf(
            VoiceChoice("default", "Follow the agent’s AI", null, true),
            VoiceChoice("specific", "Choose an AI", null, true),
        ),
        selected = if (value == null) "default" else "specific",
        enabled = enabled,
        onSelect = { onChange(if (it == "specific") botDefault else null) },
    )
    if (value == null) return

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
        label = "Model",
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
}
