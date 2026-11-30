package com.openmausbot.companion.core

sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Bullet(val indent: Int, val text: String, val checked: Boolean? = null) : MarkdownBlock
    data class Ordered(val indent: Int, val number: Int, val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Code(val language: String?, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Table(val header: List<String>, val alignments: List<TableAlignment>, val rows: List<List<String>>) : MarkdownBlock
    data object Rule : MarkdownBlock
}

enum class TableAlignment { START, CENTER, END }

object Markdown {
    fun blocks(source: String): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            blocks += MarkdownBlock.Paragraph(buildString {
                paragraph.forEachIndexed { index, line ->
                    val nextLine = index < paragraph.lastIndex
                    val escapedBreak = nextLine && line.trimEnd().takeLastWhile { it == '\\' }.length % 2 == 1
                    val hardBreak = nextLine && (escapedBreak || line.endsWith("  "))
                    append(if (escapedBreak) line.trim().dropLast(1) else line.trim())
                    if (nextLine) append(if (hardBreak) '\n' else ' ')
                }
            })
            paragraph.clear()
        }

        val lines = source
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split('\n')
        var index = 0
        while (index < lines.size) {
            val line = lines[index++]
            val trimmed = line.trim()

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flushParagraph()
                val marker = trimmed.first()
                val fenceLength = trimmed.takeWhile { it == marker }.length
                val language = trimmed.drop(fenceLength).trim().ifEmpty { null }
                val body = mutableListOf<String>()
                while (index < lines.size) {
                    val next = lines[index++]
                    val closing = next.trim()
                    if (closing.length >= fenceLength && closing.all { it == marker }) break
                    body += next
                }
                blocks += MarkdownBlock.Code(language, body.joinToString("\n"))
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                continue
            }

            if (trimmed.length >= 3 && trimmed.first() in "-*_") {
                if (trimmed.all { it == trimmed.first() }) {
                    flushParagraph()
                    blocks += MarkdownBlock.Rule
                    continue
                }
            }

            heading(trimmed)?.let {
                flushParagraph()
                blocks += it
                continue
            }

            if (trimmed.startsWith('>')) {
                flushParagraph()
                blocks += MarkdownBlock.Quote(trimmed.drop(1).trim())
                continue
            }

            listItem(line)?.let {
                flushParagraph()
                blocks += it
                continue
            }

            val header = tableCells(trimmed)
            val alignments = if (header != null) lines.getOrNull(index)?.let(::tableAlignments) else null
            if (header != null && alignments?.size == header.size) {
                flushParagraph()
                index++
                val rows = mutableListOf<List<String>>()
                while (index < lines.size) {
                    val next = lines[index].trim()
                    if (next.startsWith('>') || heading(next) != null || listItem(next) != null ||
                        next.startsWith("```") || next.startsWith("~~~")) break
                    val cells = tableCells(next) ?: break
                    rows += List(header.size) { cells.getOrElse(it) { "" } }
                    index++
                }
                blocks += MarkdownBlock.Table(header, alignments, rows)
                continue
            }

            paragraph += line
        }
        flushParagraph()
        return blocks
    }

    private val tableDelimiter = Regex(":?-+:?")
    private val taskMarker = Regex("""^\[([ xX])]\s+(.*)$""")

    private fun tableAlignments(line: String): List<TableAlignment>? {
        val cells = tableCells(line.trim()) ?: listOf(line.trim())
        return cells.map { cell ->
            if (!tableDelimiter.matches(cell)) return null
            when {
                cell.startsWith(':') && cell.endsWith(':') -> TableAlignment.CENTER
                cell.endsWith(':') -> TableAlignment.END
                else -> TableAlignment.START
            }
        }
    }

    private fun tableCells(line: String): List<String>? {
        if ('|' !in line) return null
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var lastDelimiter = -1
        var index = 0
        while (index < line.length) {
            val character = line[index]
            val next = line.getOrNull(index + 1)
            if (character == '\\' && (next == '|' || next == '\\')) {
                // GFM also removes a table pipe escape inside inline code.
                if (next == '\\') cell.append('\\')
                cell.append(next)
                index += 2
                continue
            }
            if (character == '|') {
                if (index != 0) cells += cell.toString().trim()
                cell.clear()
                lastDelimiter = index
            } else {
                cell.append(character)
            }
            index++
        }
        if (lastDelimiter < 0) return null
        if (lastDelimiter != line.lastIndex) cells += cell.toString().trim()
        return cells.ifEmpty { null }
    }

    private fun heading(trimmed: String): MarkdownBlock.Heading? {
        val hashes = trimmed.takeWhile { it == '#' }.length
        if (hashes !in 1..6) return null
        val rest = trimmed.drop(hashes)
        if (!rest.startsWith(' ')) return null
        return MarkdownBlock.Heading(hashes, rest.trim())
    }

    private fun listItem(line: String): MarkdownBlock? {
        val leading = line.takeWhile { it == ' ' || it == '\t' }.length
        val indent = (leading / 2).coerceAtMost(4)
        val trimmed = line.trim()

        listOf("- ", "* ", "+ ").firstOrNull(trimmed::startsWith)?.let {
            val text = trimmed.drop(2)
            val task = taskMarker.matchEntire(text)
            return if (task == null) MarkdownBlock.Bullet(indent, text)
            else MarkdownBlock.Bullet(indent, task.groupValues[2], checked = task.groupValues[1] != " ")
        }

        val digits = trimmed.takeWhile(Char::isDigit)
        if (digits.isNotEmpty() && digits.length <= 9) {
            val rest = trimmed.drop(digits.length)
            if (rest.startsWith(". ") || rest.startsWith(") ")) {
                return MarkdownBlock.Ordered(indent, digits.toIntOrNull() ?: 1, rest.drop(2))
            }
        }
        return null
    }
}
