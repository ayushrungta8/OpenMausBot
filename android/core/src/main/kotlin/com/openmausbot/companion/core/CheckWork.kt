package com.openmausbot.companion.core

private const val CHECK_CHANGES_TAG = "what-changed"
private val checkChangesBlock = Regex(
    """<$CHECK_CHANGES_TAG>([\s\S]*?)(?:</$CHECK_CHANGES_TAG>|$)""",
    RegexOption.IGNORE_CASE,
)

internal data class ChangeListSplit(val answer: String, val changes: String)

internal fun splitChangeList(text: String, open: Boolean = false): ChangeListSplit {
    val lists = mutableListOf<String>()
    val whole = if (open) "<$CHECK_CHANGES_TAG>$text" else text
    val answer = checkChangesBlock.replace(whole) { match ->
        val list = match.groupValues[1].trim()
        if (list.isNotEmpty()) lists += list
        ""
    }
    return if (answer == text) {
        ChangeListSplit(answer, "")
    } else {
        ChangeListSplit(answer.trim(), lists.joinToString("\n\n"))
    }
}

internal fun changeListOpen(text: String, open: Boolean = false): Boolean {
    val lower = text.lowercase()
    val from = lower.lastIndexOf("<$CHECK_CHANGES_TAG>")
    val to = lower.lastIndexOf("</$CHECK_CHANGES_TAG>")
    return if (from == to) open else from > to
}

internal fun hideCheckChangeLists(messages: List<Message>): List<Message> {
    val fixLines = mutableMapOf<String, Boolean>()
    var fixing = false
    var open = false
    for (message in messages) {
        if (message.role == Message.Role.USER || message.checkRound != null || message.checkChanges != null) {
            fixing = message.role != Message.Role.USER && message.checkRound != null
            open = false
        } else if (fixing && message.role == Message.Role.BOT && message.kind == Message.Kind.TEXT && message.from == null) {
            fixLines[message.id] = open
            open = changeListOpen(message.text.orEmpty(), open)
        }
    }
    if (fixLines.isEmpty()) return messages
    return messages.map { message ->
        val startOpen = fixLines[message.id] ?: return@map message
        val split = splitChangeList(message.text.orEmpty(), startOpen)
        message.copy(text = split.answer)
    }
}
