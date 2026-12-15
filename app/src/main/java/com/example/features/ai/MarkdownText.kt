package com.example.features.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val indentLevel: Int, val text: String) : MarkdownBlock
    data class OrderedItem(val indentLevel: Int, val numberLabel: String, val text: String) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    data class CodeBlock(val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
private val BULLET_REGEX = Regex("""^(\s*)[-*•]\s+(.+)$""")
private val ORDERED_REGEX = Regex("""^(\s*)(\d+[.)])\s+(.+)$""")
private val DIVIDER_REGEX = Regex("""^\s*(?:---+|\*\*\*+|___+)\s*$""")
private val TABLE_SEPARATOR_REGEX = Regex("""^\s*\|?(?:\s*:?-+:?\s*\|)+\s*:?-+:?\s*\|?\s*$""")

internal fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    val lines = markdown.replace("\r\n", "\n").split("\n")
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphBuffer = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraphBuffer.joinToString("\n")))
            paragraphBuffer.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val rawLine = lines[i]
        val trimmed = rawLine.trim()

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // Fenced code block
        if (trimmed.startsWith("```")) {
            flushParagraph()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size) i++ // consume closing fence
            blocks.add(MarkdownBlock.CodeBlock(codeLines.joinToString("\n")))
            continue
        }

        // Divider
        if (DIVIDER_REGEX.matches(rawLine)) {
            flushParagraph()
            blocks.add(MarkdownBlock.Divider)
            i++
            continue
        }

        // Markdown table (header + separator row)
        if (trimmed.contains('|') && i + 1 < lines.size && TABLE_SEPARATOR_REGEX.matches(lines[i + 1])) {
            flushParagraph()
            val headers = splitTableRow(rawLine)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[i]))
                i++
            }
            if (headers.isNotEmpty()) {
                blocks.add(MarkdownBlock.Table(headers, rows))
                continue
            }
        }

        // Heading
        val headingMatch = HEADING_REGEX.matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim(),
                ),
            )
            i++
            continue
        }

        // Blockquote
        if (trimmed.startsWith("> ")) {
            flushParagraph()
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            blocks.add(MarkdownBlock.BlockQuote(quoteLines.joinToString("\n")))
            continue
        }

        // Bullet item
        val bulletMatch = BULLET_REGEX.matchEntire(rawLine)
        if (bulletMatch != null) {
            flushParagraph()
            val spaces = bulletMatch.groupValues[1].replace("\t", "  ").length
            blocks.add(
                MarkdownBlock.BulletItem(
                    indentLevel = (spaces / 2).coerceAtMost(3),
                    text = bulletMatch.groupValues[2].trim(),
                ),
            )
            i++
            continue
        }

        // Ordered list item
        val orderedMatch = ORDERED_REGEX.matchEntire(rawLine)
        if (orderedMatch != null) {
            flushParagraph()
            val spaces = orderedMatch.groupValues[1].replace("\t", "  ").length
            blocks.add(
                MarkdownBlock.OrderedItem(
                    indentLevel = (spaces / 2).coerceAtMost(3),
                    numberLabel = orderedMatch.groupValues[2],
                    text = orderedMatch.groupValues[3].trim(),
                ),
            )
            i++
            continue
        }

        paragraphBuffer.add(rawLine.trimEnd())
        i++
    }

    flushParagraph()
    return blocks
}

private fun splitTableRow(line: String): List<String> =
    line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split("|")
        .map { it.trim() }

internal fun parseInlineMarkdown(
    text: String,
    codeBackground: Color,
    codeColor: Color,
    linkColor: Color,
): AnnotatedString = buildAnnotatedString {
    appendInlineMarkdown(
        text = text,
        start = 0,
        end = text.length,
        codeBackground = codeBackground,
        codeColor = codeColor,
        linkColor = linkColor,
    )
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    text: String,
    start: Int,
    end: Int,
    codeBackground: Color,
    codeColor: Color,
    linkColor: Color,
) {
    var i = start
    while (i < end) {
        val ch = text[i]

        // Escaped character: \* \_ \` \~ \[
        if (ch == '\\' && i + 1 < end && text[i + 1] in charArrayOf('*', '_', '`', '~', '[', ']')) {
            append(text[i + 1])
            i += 2
            continue
        }

        // Inline code: `...`
        if (ch == '`') {
            val close = text.indexOf('`', i + 1)
            if (close in (i + 1) until end) {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBackground,
                        color = codeColor,
                    ),
                )
                append(text.substring(i + 1, close))
                pop()
                i = close + 1
                continue
            }
        }

        // Markdown link: [label](url)
        if (ch == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket in (i + 1) until (end - 1) && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen in (closeBracket + 2) until end) {
                    pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    appendInlineMarkdown(text, i + 1, closeBracket, codeBackground, codeColor, linkColor)
                    pop()
                    i = closeParen + 1
                    continue
                }
            }
        }

        // Bold + Italic: ***...***
        if (i + 2 < end && text[i] == '*' && text[i + 1] == '*' && text[i + 2] == '*' &&
            (i + 3 < end && !text[i + 3].isWhitespace())
        ) {
            val close = findClosingDelimiter(text, "***", i + 3, end)
            if (close != -1) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic))
                appendInlineMarkdown(text, i + 3, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 3
                continue
            }
        }

        // Bold: **...**
        if (i + 1 < end && text[i] == '*' && text[i + 1] == '*' &&
            (i + 2 < end && !text[i + 2].isWhitespace())
        ) {
            val close = findClosingDelimiter(text, "**", i + 2, end)
            if (close != -1) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInlineMarkdown(text, i + 2, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 2
                continue
            }
        }

        // Bold: __...__
        if (i + 1 < end && text[i] == '_' && text[i + 1] == '_' &&
            (i + 2 < end && !text[i + 2].isWhitespace())
        ) {
            val close = findClosingDelimiter(text, "__", i + 2, end)
            if (close != -1) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInlineMarkdown(text, i + 2, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 2
                continue
            }
        }

        // Strikethrough: ~~...~~
        if (i + 1 < end && text[i] == '~' && text[i + 1] == '~') {
            val close = findClosingDelimiter(text, "~~", i + 2, end)
            if (close != -1) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                appendInlineMarkdown(text, i + 2, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 2
                continue
            }
        }

        // Italic: *...*
        if (ch == '*' && (i + 1 < end && !text[i + 1].isWhitespace() && text[i + 1] != '*')) {
            val close = findClosingSingleAsterisk(text, i + 1, end)
            if (close != -1) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendInlineMarkdown(text, i + 1, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 1
                continue
            }
        }

        // Italic: _..._ (word-boundary guarded so snake_case is untouched)
        if (ch == '_' &&
            (i == start || !text[i - 1].isLetterOrDigit()) &&
            (i + 1 < end && !text[i + 1].isWhitespace() && text[i + 1] != '_')
        ) {
            val close = findClosingSingleUnderscore(text, i + 1, end)
            if (close != -1) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                appendInlineMarkdown(text, i + 1, close, codeBackground, codeColor, linkColor)
                pop()
                i = close + 1
                continue
            }
        }

        append(ch)
        i++
    }
}

private fun findClosingDelimiter(text: String, delimiter: String, from: Int, end: Int): Int {
    var search = from
    while (search <= end - delimiter.length) {
        val idx = text.indexOf(delimiter, search)
        if (idx == -1 || idx > end - delimiter.length) return -1
        if (idx > from && !text[idx - 1].isWhitespace()) {
            return idx
        }
        search = idx + 1
    }
    return -1
}

private fun findClosingSingleAsterisk(text: String, from: Int, end: Int): Int {
    var idx = from
    while (idx < end) {
        if (text[idx] == '*') {
            val prevIsStar = idx > from && text[idx - 1] == '*'
            val nextIsStar = idx + 1 < end && text[idx + 1] == '*'
            if (!prevIsStar && !nextIsStar && idx > from && !text[idx - 1].isWhitespace()) {
                return idx
            }
        }
        idx++
    }
    return -1
}

private fun findClosingSingleUnderscore(text: String, from: Int, end: Int): Int {
    var idx = from
    while (idx < end) {
        if (text[idx] == '_') {
            val prevOk = idx > from && !text[idx - 1].isWhitespace() && text[idx - 1] != '_'
            val nextOk = idx + 1 >= end || !text[idx + 1].isLetterOrDigit()
            if (prevOk && nextOk) {
                return idx
            }
        }
        idx++
    }
    return -1
}

@Composable
fun MarkdownText(
    markdown: String,
    color: Color,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
    val codeColor = MaterialTheme.colorScheme.onSurface
    val linkColor = MaterialTheme.colorScheme.primary
    val accentColor = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        2 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        else -> style.copy(fontWeight = FontWeight.SemiBold)
                    }
                    val annotated = remember(block.text, codeBg, codeColor, linkColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor, linkColor)
                    }
                    Text(
                        text = annotated,
                        style = headingStyle,
                        color = color,
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, codeBg, codeColor, linkColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor, linkColor)
                    }
                    Text(
                        text = annotated,
                        style = style,
                        color = color,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    val annotated = remember(block.text, codeBg, codeColor, linkColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor, linkColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = if (block.indentLevel == 0) "•" else "◦",
                            style = style.copy(fontWeight = FontWeight.Bold),
                            color = accentColor,
                            modifier = Modifier.width(16.dp),
                        )
                        Text(
                            text = annotated,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.OrderedItem -> {
                    val annotated = remember(block.text, codeBg, codeColor, linkColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor, linkColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = block.numberLabel,
                            style = style.copy(fontWeight = FontWeight.SemiBold),
                            color = accentColor,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        Text(
                            text = annotated,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.BlockQuote -> {
                    val annotated = remember(block.text, codeBg, codeColor, linkColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor, linkColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(accentColor.copy(alpha = 0.7f)),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = annotated,
                            style = style.copy(fontStyle = FontStyle.Italic),
                            color = color.copy(alpha = 0.9f),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = codeBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = codeColor,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                block.headers.forEach { header ->
                                    Text(
                                        text = parseInlineMarkdown(header, codeBg, codeColor, linkColor),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = color,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            HorizontalDivider(color = color.copy(alpha = 0.15f))
                            block.rows.forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    block.headers.indices.forEach { colIdx ->
                                        val cell = row.getOrElse(colIdx) { "" }
                                        Text(
                                            text = parseInlineMarkdown(cell, codeBg, codeColor, linkColor),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = color,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = color.copy(alpha = 0.18f),
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}
