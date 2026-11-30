package com.openmausbot.companion.ui

import com.openmausbot.companion.core.Markdown
import com.openmausbot.companion.core.MarkdownBlock

object OverviewRules {
    fun title(name: String): String = if (name.isBlank()) "Bot overview" else "What $name does"

    private val comments = Regex("""<!--[\s\S]*?(?:-->|$)""")
    private val profileHistory = Regex("""^([a-zA-Z][a-zA-Z0-9_]*): .+ → .+$""")

    /** The desktop may include document metadata or end the excerpt at a heading. */
    fun instructions(source: String): String = Markdown.blocks(source.replace(comments, ""))
        .mapNotNull { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> block.text
                is MarkdownBlock.Bullet -> block.text
                is MarkdownBlock.Ordered -> block.text
                is MarkdownBlock.Quote -> block.text
                else -> null
            }
        }
        .map { InlineMarkdown.plain(InlineMarkdown.parse(it)).trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ")

    fun changeSummary(summary: String): String {
        val clean = summary.trim()
        val field = profileHistory.matchEntire(clean)?.groupValues?.get(1) ?: return clean
        return when (field) {
            "soul" -> "Standing instructions updated"
            "name" -> "Name updated"
            "title" -> "Title updated"
            "description" -> "Description updated"
            "cwd" -> "Working folder updated"
            "notifications" -> "Notification preference updated"
            "speakReplies" -> "Spoken replies preference updated"
            else -> "Profile setting updated"
        }
    }

    const val EMPTY_DOES: String = "Nothing scheduled or learned yet."
    const val EMPTY_RECENT: String = "No changes recorded yet."
    const val FAILED: String = "Overview unavailable"

    const val WHO: String = "About"
    const val DOES: String = "What it does"
    const val REACHES: String = "Can reach"
    const val WONT: String = "Won't"
    const val RECENT: String = "Recent changes"
}
