package com.openmausbot.companion.push

import com.openmausbot.companion.core.NotificationFrame
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class PhonePushMessage(val pairing: String, val frame: NotificationFrame, val sequence: Int?) {
    @Serializable
    private data class Body(
        val v: Int,
        val kind: String,
        val botId: String,
        val botName: String,
        val threadId: String,
        val pairing: String,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val kinds = setOf("approval", "question", "sign-in", "done")

        fun decode(data: Map<String, String>, showReplyPreview: Boolean = false): PhonePushMessage? {
            val title = data["title"]?.takeIf { it.isNotBlank() && it.length <= 200 } ?: return null
            val body = data["body"] ?: return null
            val push = runCatching { json.decodeFromString<Body>(body) }.getOrNull() ?: return null
            if (push.v != 1 || push.kind !in kinds || push.pairing.isBlank() || push.botId.isBlank() ||
                push.threadId.isBlank() || push.threadId != data["threadIdentifier"]
            ) return null
            val prefix = "openmaus.${push.threadId}."
            val sequence = data["tag"]?.takeIf { it.startsWith(prefix) }
                ?.removePrefix(prefix)?.toIntOrNull()
            val preview = if (showReplyPreview && push.kind in setOf("done", "question", "approval")) {
                data["replyPreview"].orEmpty().take(640)
            } else ""
            return PhonePushMessage(
                pairing = push.pairing,
                frame = NotificationFrame(push.kind, push.botId, push.botName, push.threadId, title, preview),
                sequence = sequence,
            )
        }
    }
}
