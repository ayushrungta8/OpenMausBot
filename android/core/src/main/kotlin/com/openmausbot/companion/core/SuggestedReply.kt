package com.openmausbot.companion.core

import kotlinx.serialization.Serializable

/** GET /api/suggested-reply: whether this server offers next-message suggestions. */
@Serializable
data class SuggestedReplySetting(val on: Boolean = false)

/** POST /api/suggested-reply: up to three next-message suggestions after a reply. */
@Serializable
data class SuggestedReplyAnswer(
    val text: String? = null,
    val texts: List<String> = emptyList(),
    val off: Boolean = false,
) {
    val suggestions: List<String>
        get() = texts.map { it.trim() }.filter { it.isNotEmpty() }.take(SUGGESTION_LIMIT)

    companion object {
        const val SUGGESTION_LIMIT = 3
    }
}
