package com.openmausbot.companion.ui

import com.openmausbot.companion.core.QuickReply

/**
 * Copy and rules for the quick-reply editor. Quick replies are one phone-wide
 * list shared by every chat, not a per-bot setting.
 */
object QuickRepliesPolicy {
    const val SCOPE: String =
        "Reusable prompts shown above an empty message field in every chat on this phone. Tap one to send its prompt."

    fun emptyExample(): String {
        val sample = QuickReply.DEFAULTS.first()
        return "For example, “${sample.title}” sends “${sample.prompt}”."
    }

    fun canMoveUp(index: Int): Boolean = index > 0

    fun canMoveDown(index: Int, count: Int): Boolean = index in 0 until count - 1

    fun resetMessage(): String =
        "The ${QuickReply.DEFAULTS.size} default replies will replace your current list on every chat on this phone."
}
