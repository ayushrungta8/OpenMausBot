package com.openmausbot.companion.ui

import com.openmausbot.companion.core.AttachedMessageContent
import com.openmausbot.companion.core.DisplayedMessageAttachment
import com.openmausbot.companion.core.Markdown
import com.openmausbot.companion.core.MarkdownBlock

/** A short, plain display projection. The transcript keeps the original message. */
internal fun plainRosterPreview(source: String): String {
    if (source.isBlank()) return ""
    val body = source.replaceFirst(peerTransportNote, "")
    val parsed = AttachedMessageContent.parse(body)
    val text = buildString {
        var afterHeading = false
        for (block in Markdown.blocks(parsed.text)) {
            val segment = when (block) {
                is MarkdownBlock.Code -> block.text
                is MarkdownBlock.Bullet -> plainInline(block.text)
                is MarkdownBlock.Heading -> plainInline(block.text)
                is MarkdownBlock.Ordered -> plainInline(block.text)
                is MarkdownBlock.Paragraph -> plainInline(block.text)
                is MarkdownBlock.Quote -> plainInline(block.text)
                is MarkdownBlock.Table -> block.header.joinToString(" · ", transform = ::plainInline)
                MarkdownBlock.Rule -> continue
            }.trim()
            if (segment.isEmpty()) continue
            if (isNotEmpty()) append(if (afterHeading) " · " else " ")
            append(segment)
            afterHeading = block is MarkdownBlock.Heading
        }
    }.replace(previewWhitespace, " ")
    return text.ifBlank {
        when (parsed.attachments.size) {
            0 -> ""
            1 -> if (parsed.attachments.single().kind == DisplayedMessageAttachment.Kind.IMAGE) "Photo" else "Attachment"
            else -> "Attachments"
        }
    }
}

private fun plainInline(text: String): String = InlineMarkdown.plain(InlineMarkdown.parse(text))

private val peerTransportNote = Regex(
    """^\[(?:Message from|Delegated by|Thread opened by|Posted by) @[^,\]\r\n]+, another bot in this OpenMausBot workspace[^\]\r\n]*\]\s*""",
)
private val previewWhitespace = Regex("""\s+""")
