package com.openmausbot.companion

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal sealed interface PinnedWidgetAction {
    data class OpenUrl(val url: String) : PinnedWidgetAction
    data class OpenThread(val botId: String, val threadId: String) : PinnedWidgetAction
}

internal enum class PinnedWidgetTone { TITLE, BODY, CAPTION, BUTTON }

internal data class PinnedWidgetLine(
    val text: String,
    val tone: PinnedWidgetTone = PinnedWidgetTone.BODY,
    val action: PinnedWidgetAction? = null,
)

internal object PinnedWidgetContent {
    const val MAX_LINES = 8
    private val threadIdPattern = Regex("[\\w-]{1,128}")

    fun lines(root: JsonElement?, maxLines: Int = MAX_LINES): List<PinnedWidgetLine> {
        if (root !is JsonObject || maxLines <= 0) return emptyList()
        val collected = mutableListOf<PinnedWidgetLine>()
        var truncated = false
        fun add(text: String, tone: PinnedWidgetTone, action: PinnedWidgetAction?) {
            if (collected.size < maxLines) collected += PinnedWidgetLine(text, tone, action) else truncated = true
        }
        fun value(node: JsonObject, vararg keys: String): String? {
            for (key in keys) {
                val raw = (node[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: continue
                val clean = raw.replace(Regex("\\s+"), " ").trim()
                if (clean.isNotEmpty()) return clean.take(240)
            }
            return null
        }
        fun toneFor(type: String): PinnedWidgetTone = when (type) {
            "Title" -> PinnedWidgetTone.TITLE
            "Caption", "Label", "Badge" -> PinnedWidgetTone.CAPTION
            "Button" -> PinnedWidgetTone.BUTTON
            else -> PinnedWidgetTone.BODY
        }
        fun visit(node: JsonElement?, inherited: PinnedWidgetAction? = null) {
            val obj = node as? JsonObject ?: return
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return
            val action = action(obj["onClickAction"]) ?: inherited
            when (type) {
                "Card", "Col", "Box", "ListViewItem" -> {
                    if (type == "Card") value(obj, "title")?.let { add(it, PinnedWidgetTone.TITLE, action) }
                    (obj["children"] as? JsonArray)?.forEach { visit(it, action) }
                }
                "ListView" -> (obj["children"] as? JsonArray)?.forEach { visit(it, action) }
                "Row" -> {
                    val parts = mutableListOf<String>()
                    var rowAction = action
                    fun collect(element: JsonElement?) {
                        val child = element as? JsonObject ?: return
                        val childType = (child["type"] as? JsonPrimitive)?.contentOrNull ?: return
                        rowAction = rowAction ?: action(child["onClickAction"])
                        when (childType) {
                            "Icon", "Spacer", "Divider" -> Unit
                            "Text", "Title", "Caption", "Label", "Badge", "Button" ->
                                value(child, "value", "text", "label", "title", "caption")?.let { parts += it }
                            else -> (child["children"] as? JsonArray)?.forEach(::collect)
                        }
                    }
                    (obj["children"] as? JsonArray)?.forEach(::collect)
                    if (parts.isNotEmpty()) add(parts.joinToString(" · "), PinnedWidgetTone.BODY, rowAction)
                    else (obj["children"] as? JsonArray)?.forEach { visit(it, action) }
                }
                "Text", "Title", "Caption", "Label" -> value(obj, "value", "text", "label", "title", "caption")?.let {
                    add(it, toneFor(type), action)
                }
                "Badge" -> value(obj, "label", "value", "text")?.let { add(it, PinnedWidgetTone.CAPTION, action) }
                "Button" -> value(obj, "label", "value", "text")?.let { add(it, PinnedWidgetTone.BUTTON, action) }
                "Progress" -> {
                    val label = value(obj, "label", "text", "caption")
                    val current = (obj["value"] as? JsonPrimitive)?.contentOrNull?.trim()
                    val max = (obj["max"] as? JsonPrimitive)?.contentOrNull?.trim()
                    val progress = when {
                        current != null && max != null -> "$current / $max"
                        current != null -> current
                        else -> null
                    }
                    val text = listOfNotNull(label, progress).joinToString(" · ").takeIf { it.isNotEmpty() }
                    text?.let { add(it, PinnedWidgetTone.BODY, action) }
                }
                "Divider", "Spacer", "Icon" -> Unit
                else -> (obj["children"] as? JsonArray)?.forEach { visit(it, action) }
            }
        }
        visit(root)
        if (truncated && maxLines > 1) return collected.dropLast(1) + PinnedWidgetLine("…", PinnedWidgetTone.CAPTION)
        return collected
    }

    fun action(raw: JsonElement?): PinnedWidgetAction? {
        val obj = raw as? JsonObject ?: return null
        val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: return null
        val payload = obj["payload"] as? JsonObject ?: return null
        return when (type) {
            "open_url" -> {
                val url = (payload["url"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                url?.takeIf { uri -> uri.startsWith("https://", ignoreCase = true) || uri.startsWith("http://", ignoreCase = true) }
                    ?.let(PinnedWidgetAction::OpenUrl)
            }
            "open_thread" -> {
                val threadId = (payload["threadId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val botId = (payload["botId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val groupId = (payload["groupId"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val owner = botId ?: groupId
                if (threadId != null && owner != null && threadId.matches(threadIdPattern) && owner.matches(threadIdPattern)) {
                    PinnedWidgetAction.OpenThread(owner, threadId)
                } else null
            }
            else -> null
        }
    }
}
