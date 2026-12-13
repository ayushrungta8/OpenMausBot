package com.openmausbot.companion.core

enum class PlanMark { DONE, DOING, TODO }

data class PlanStep(val text: String, val mark: PlanMark)

private val planLine = Regex("""^- \[([x~ ])\] (.+)$""")
private val planTools = setOf("todowrite", "update_plan")
private val acpPlan = Regex("""^Plan: \d+ of \d+ done""")

private fun Message.planSteps(): List<PlanStep>? {
    if (kind != Message.Kind.ACTIVITY) return null
    val activity = tool ?: return null
    val name = activity.name
    if (name.lowercase() !in planTools && !acpPlan.containsMatchIn(name)) return null
    val lines = activity.input.orEmpty().lineSequence().filter {
        it.isNotBlank() && it.trim() != "[… preview shortened]"
    }
    val steps = mutableListOf<PlanStep>()
    for (line in lines) {
        val match = planLine.matchEntire(line) ?: return null
        val mark = when (match.groupValues[1]) {
            "x" -> PlanMark.DONE
            "~" -> PlanMark.DOING
            else -> PlanMark.TODO
        }
        steps += PlanStep(match.groupValues[2], mark)
    }
    return steps.takeIf { it.isNotEmpty() }
}

internal fun transcriptPlans(messages: List<Message>): List<TranscriptRow.Plan> {
    data class Checklist(val updates: MutableList<Message>, var steps: List<PlanStep>)

    val plans = mutableMapOf<String, Checklist>()
    var request = 0
    var latest: String? = null
    for (message in messages) {
        if (message.role == Message.Role.USER && message.steered != true) {
            request++
            latest = null
        }
        val turn = message.turnId?.let { "turn.$it" } ?: "request.$request"
        if (message.turnId != null && latest != turn) latest = null
        val steps = message.planSteps()
        if (steps != null) {
            val plan = plans.getOrPut(turn) { Checklist(mutableListOf(), steps) }
            plan.updates += message
            plan.steps = steps
            latest = turn
        } else if (latest == turn && (message.turnTerminal == true ||
                message.tool?.name?.let { it.startsWith("stopped:") || it.startsWith("error:") } == true)) {
            latest = null
        }
    }
    return plans.map { (turn, plan) -> TranscriptRow.Plan(plan.updates, plan.steps, latest == turn) }
}
