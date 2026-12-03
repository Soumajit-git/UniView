package com.example.uniview.parser

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.WordBlock
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

object PlainTextAndMarkdownParsers {

    private const val MAX_TEXT_BYTES = 16 * 1024 * 1024
    private const val MAX_LINES = 80_000

    fun parsePlainText(inputStream: InputStream, kind: PlainTextKind): RenderedDocument.PlainText {
        try {
            val text = readDecodedText(inputStream)
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            val lines = if (normalized.isEmpty()) {
                emptyList()
            } else {
                normalized.split('\n').take(MAX_LINES)
            }
            return RenderedDocument.PlainText(lines = lines, kind = kind)
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to read text file: ${e.message}", e)
        }
    }

    fun parseMarkdown(inputStream: InputStream): RenderedDocument.Word {
        try {
            val text = readDecodedText(inputStream).replace("\r\n", "\n").replace('\r', '\n')
            val lines = text.split('\n')
            val blocks = mutableListOf<WordBlock>()
            var i = 0

            while (i < lines.size) {
                val line = lines[i]
                val trimmed = line.trim()

                if (trimmed.isEmpty()) {
                    i++
                    continue
                }

                // Fenced code block ```
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    val fence = if (trimmed.startsWith("```")) "```" else "~~~"
                    val codeLines = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith(fence)) {
                        codeLines.add(lines[i])
                        i++
                    }
                    if (i < lines.size) i++
                    blocks.add(
                        WordBlock.Paragraph(
                            spans = listOf(
                                RichTextSpan(
                                    text = codeLines.joinToString("\n"),
                                    fontFamily = DocFontFamily.MONOSPACE,
                                    fontSizeSp = 13f
                                )
                            ),
                            backgroundColorArgb = 0xFFF3F4F6.toInt(),
                            leftBorderColorArgb = 0xFFCBD5E1.toInt(),
                            isCodeBlock = true,
                            spacingBeforeDp = 4f,
                            spacingAfterDp = 8f
                        )
                    )
                    continue
                }

                // Horizontal rule
                if (Regex("^([-*_])(\\s*\\1){2,}\\s*$").matches(trimmed)) {
                    blocks.add(WordBlock.HorizontalRule)
                    i++
                    continue
                }

                // ATX Heading
                val headingMatch = Regex("^(#{1,6})\\s+(.+)$").find(trimmed)
                if (headingMatch != null) {
                    val level = headingMatch.groupValues[1].length
                    val content = headingMatch.groupValues[2].trimEnd('#').trim()
                    blocks.add(
                        WordBlock.Heading(
                            level = level,
                            spans = parseInlineMarkdown(content)
                        )
                    )
                    i++
                    continue
                }

                // Markdown Table
                if (trimmed.contains('|') && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1])) {
                    val headerCells = splitMarkdownTableRow(trimmed)
                    val tableRows = mutableListOf<DocTableRow>()
                    tableRows.add(
                        DocTableRow(
                            cells = headerCells.map { cell ->
                                DocTableCell(
                                    blocks = listOf(
                                        WordBlock.Paragraph(
                                            spans = parseInlineMarkdown(cell).map { it.copy(bold = true) },
                                            spacingAfterDp = 0f
                                        )
                                    ),
                                    backgroundColorArgb = 0xFFF1F5F9.toInt(),
                                    borderColorArgb = 0xFFCBD5E1.toInt()
                                )
                            }
                        )
                    )
                    i += 2
                    while (i < lines.size && lines[i].trim().contains('|')) {
                        val rowCells = splitMarkdownTableRow(lines[i].trim())
                        if (rowCells.isEmpty()) break
                        val colCount = headerCells.size.coerceAtLeast(rowCells.size)
                        tableRows.add(
                            DocTableRow(
                                cells = List(colCount) { idx ->
                                    DocTableCell(
                                        blocks = listOf(
                                            WordBlock.Paragraph(
                                                spans = parseInlineMarkdown(rowCells.getOrElse(idx) { "" }),
                                                spacingAfterDp = 0f
                                            )
                                        ),
                                        borderColorArgb = 0xFFE2E8F0.toInt()
                                    )
                                }
                            )
                        )
                        i++
                    }
                    blocks.add(WordBlock.Table(rows = tableRows))
                    continue
                }

                // Blockquote
                if (trimmed.startsWith(">")) {
                    val quoteLines = mutableListOf<String>()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                        i++
                    }
                    blocks.add(
                        WordBlock.Paragraph(
                            spans = parseInlineMarkdown(quoteLines.joinToString("\n")),
                            backgroundColorArgb = 0xFFF8FAFC.toInt(),
                            leftBorderColorArgb = 0xFF6366F1.toInt(),
                            indentLevel = 0,
                            spacingBeforeDp = 4f,
                            spacingAfterDp = 8f
                        )
                    )
                    continue
                }

                // Bullet or Ordered list item
                val bulletMatch = Regex("^(\\s*)[-*+]\\s+(.+)$").find(line)
                if (bulletMatch != null) {
                    val indent = (bulletMatch.groupValues[1].length / 2).coerceIn(0, 5)
                    val content = bulletMatch.groupValues[2]
                    val (marker, body) = when {
                        content.startsWith("[ ] ") -> "☐" to content.removePrefix("[ ] ")
                        content.startsWith("[x] ", true) -> "☑" to content.substring(4)
                        else -> "•" to content
                    }
                    blocks.add(
                        WordBlock.Paragraph(
                            spans = parseInlineMarkdown(body),
                            listMarker = marker,
                            indentLevel = indent
                        )
                    )
                    i++
                    continue
                }

                val orderedMatch = Regex("^(\\s*)(\\d+[.)])\\s+(.+)$").find(line)
                if (orderedMatch != null) {
                    val indent = (orderedMatch.groupValues[1].length / 2).coerceIn(0, 5)
                    val marker = orderedMatch.groupValues[2]
                    val body = orderedMatch.groupValues[3]
                    blocks.add(
                        WordBlock.Paragraph(
                            spans = parseInlineMarkdown(body),
                            listMarker = marker,
                            indentLevel = indent
                        )
                    )
                    i++
                    continue
                }

                // Standard paragraph: coalesce contiguous plain lines
                val paraLines = mutableListOf(trimmed)
                i++
                while (i < lines.size) {
                    val nextTrimmed = lines[i].trim()
                    if (nextTrimmed.isEmpty() ||
                        nextTrimmed.startsWith("#") ||
                        nextTrimmed.startsWith(">") ||
                        nextTrimmed.startsWith("```") ||
                        nextTrimmed.startsWith("~~~") ||
                        Regex("^[-*+]\\s+").containsMatchIn(nextTrimmed) ||
                        Regex("^\\d+[.)]\\s+").containsMatchIn(nextTrimmed)
                    ) {
                        break
                    }
                    paraLines.add(nextTrimmed)
                    i++
                }
                blocks.add(
                    WordBlock.Paragraph(
                        spans = parseInlineMarkdown(paraLines.joinToString(" "))
                    )
                )
            }

            return RenderedDocument.Word(blocks = blocks)
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to read Markdown document: ${e.message}", e)
        }
    }

    fun parseRtf(inputStream: InputStream): RenderedDocument.Word {
        try {
            val raw = readAsciiOrUtf8(inputStream)
            if (!raw.trimStart().startsWith("{\\rtf", ignoreCase = true)) {
                throw CorruptedDocumentException("Invalid RTF document header.")
            }
            return RtfParser(raw).parse()
        } catch (e: CorruptedDocumentException) {
            throw e
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to parse RTF document: ${e.message}", e)
        }
    }

    private fun isMarkdownTableSeparator(line: String): Boolean {
        val trimmed = line.trim().trim('|')
        if (!trimmed.contains('-')) return false
        return trimmed.split('|').all { cell ->
            Regex("^:?-{3,}:?$").matches(cell.trim())
        }
    }

    private fun splitMarkdownTableRow(line: String): List<String> {
        return line.trim()
            .removePrefix("|")
            .removeSuffix("|")
            .split('|')
            .map { it.trim() }
    }

    private fun parseInlineMarkdown(text: String): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        val tokenRegex = Regex(
            "(`[^`]+`|\\*\\*[^*]+\\*\\*|__[^_]+__|~~[^~]+~~|\\*[^*]+\\*|_[^_]+_|\\[([^\\]]+)]\\(([^)]+)\\))"
        )
        var cursor = 0
        for (match in tokenRegex.findAll(text)) {
            if (match.range.first > cursor) {
                spans.add(RichTextSpan(text = text.substring(cursor, match.range.first)))
            }
            val token = match.value
            when {
                token.startsWith("`") && token.endsWith("`") -> {
                    spans.add(
                        RichTextSpan(
                            text = token.substring(1, token.length - 1),
                            fontFamily = DocFontFamily.MONOSPACE,
                            highlightColorArgb = 0xFFEFF1F5.toInt(),
                            textColorArgb = 0xFFB42318.toInt()
                        )
                    )
                }
                (token.startsWith("**") && token.endsWith("**")) ||
                    (token.startsWith("__") && token.endsWith("__")) -> {
                    spans.add(RichTextSpan(text = token.substring(2, token.length - 2), bold = true))
                }
                token.startsWith("~~") && token.endsWith("~~") -> {
                    spans.add(RichTextSpan(text = token.substring(2, token.length - 2), strikethrough = true))
                }
                (token.startsWith("*") && token.endsWith("*")) ||
                    (token.startsWith("_") && token.endsWith("_")) -> {
                    spans.add(RichTextSpan(text = token.substring(1, token.length - 1), italic = true))
                }
                token.startsWith("[") -> {
                    val label = match.groupValues[2]
                    spans.add(
                        RichTextSpan(
                            text = label,
                            underline = true,
                            textColorArgb = 0xFF1D4ED8.toInt()
                        )
                    )
                }
                else -> spans.add(RichTextSpan(text = token))
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            spans.add(RichTextSpan(text = text.substring(cursor)))
        }
        return if (spans.isEmpty()) listOf(RichTextSpan(text = text)) else spans
    }

    private fun readDecodedText(inputStream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var read = inputStream.read(buf)
        while (read != -1 && total < MAX_TEXT_BYTES) {
            val toWrite = minOf(read, MAX_TEXT_BYTES - total)
            out.write(buf, 0, toWrite)
            total += toWrite
            read = inputStream.read(buf)
        }
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) return ""

        val (charset, offset) = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                StandardCharsets.UTF_8 to 3
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                StandardCharsets.UTF_16LE to 2
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                StandardCharsets.UTF_16BE to 2
            else -> StandardCharsets.UTF_8 to 0
        }
        return String(bytes, offset, bytes.size - offset, charset)
    }

    private fun readAsciiOrUtf8(inputStream: InputStream): String {
        val bytes = inputStream.readBytes()
        return String(bytes, Charset.forName("Windows-1252"))
    }
}

private class RtfParser(private val raw: String) {

    private data class RtfState(
        var bold: Boolean = false,
        var italic: Boolean = false,
        var underline: Boolean = false,
        var strike: Boolean = false,
        var fontSizeSp: Float? = null,
        var textColorIdx: Int = 0,
        var highlightColorIdx: Int = 0,
        var fontFamily: DocFontFamily = DocFontFamily.DEFAULT,
        var align: DocTextAlign = DocTextAlign.START,
        var leftIndentDp: Int = 0,
        var inTableRow: Boolean = false,
        var ucSkip: Int = 1,
        var skipGroup: Boolean = false
    ) {
        fun copyState() = copy()
    }

    private val colorTable = mutableListOf<Int?>(null) // index 0 = auto/default
    private val fontFamilies = mutableMapOf<Int, DocFontFamily>()
    private val stateStack = ArrayDeque<RtfState>()
    private var state = RtfState()

    private val blocks = mutableListOf<WordBlock>()
    private val currentSpans = mutableListOf<RichTextSpan>()
    private val currentText = StringBuilder()

    private var currentRowCells = mutableListOf<DocTableCell>()
    private var pendingTableRows = mutableListOf<DocTableRow>()
    private var currentCellBlocks = mutableListOf<WordBlock>()

    private companion object {
        val RTF_CTRL_REGEX = Regex("([a-zA-Z]+)(-?\\d+)? ?")
    }

    fun parse(): RenderedDocument.Word {
        var i = 0
        val len = raw.length

        while (i < len) {
            val ch = raw[i]
            when (ch) {
                '{' -> {
                    flushTextRun()
                    stateStack.addLast(state.copyState())

                    // Look ahead for destination groups to handle/skip
                    val lookahead = raw.substring(i + 1, minOf(i + 24, len))
                    when {
                        lookahead.startsWith("\\fonttbl") -> {
                            i = parseFontTable(i)
                            state = stateStack.removeLast()
                            continue
                        }
                        lookahead.startsWith("\\colortbl") -> {
                            i = parseColorTable(i)
                            state = stateStack.removeLast()
                            continue
                        }
                        lookahead.startsWith("\\*") ||
                            lookahead.startsWith("\\stylesheet") ||
                            lookahead.startsWith("\\info") ||
                            lookahead.startsWith("\\pict") ||
                            lookahead.startsWith("\\object") ||
                            lookahead.startsWith("\\header") ||
                            lookahead.startsWith("\\footer") -> {
                            state.skipGroup = true
                        }
                    }
                    i++
                }
                '}' -> {
                    flushTextRun()
                    if (stateStack.isNotEmpty()) {
                        state = stateStack.removeLast()
                    }
                    i++
                }
                '\\' -> {
                    if (i + 1 >= len) break
                    val next = raw[i + 1]
                    when (next) {
                        '\\', '{', '}' -> {
                            if (!state.skipGroup) currentText.append(next)
                            i += 2
                        }
                        '~' -> {
                            if (!state.skipGroup) currentText.append(' ')
                            i += 2
                        }
                        '_' -> {
                            if (!state.skipGroup) currentText.append('-')
                            i += 2
                        }
                        '\'' -> {
                            val hex = raw.substring(i + 2, minOf(i + 4, len))
                            val byteVal = hex.toIntOrNull(16)
                            if (!state.skipGroup && byteVal != null) {
                                currentText.append(byteVal.toChar())
                            }
                            i += 4
                        }
                        '\r', '\n' -> {
                            if (!state.skipGroup) flushParagraph()
                            i += 2
                        }
                        else -> {
                            val ctrlMatch = RTF_CTRL_REGEX.matchAt(raw, i + 1)
                            if (ctrlMatch != null) {
                                val word = ctrlMatch.groupValues[1]
                                val param = ctrlMatch.groupValues[2].toIntOrNull()
                                i += 1 + ctrlMatch.value.length
                                if (!state.skipGroup) {
                                    i = handleControlWord(word, param, i)
                                }
                            } else {
                                i += 2
                            }
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (!state.skipGroup) currentText.append(ch)
                    i++
                }
            }
        }

        flushParagraph()
        flushPendingTable()
        return RenderedDocument.Word(blocks = blocks)
    }

    private fun handleControlWord(word: String, param: Int?, nextIndex: Int): Int {
        var idx = nextIndex
        when (word) {
            "par", "line" -> {
                if (word == "line") {
                    currentText.append('\n')
                } else {
                    flushParagraph()
                }
            }
            "tab" -> currentText.append("    ")
            "emdash" -> currentText.append('—')
            "endash" -> currentText.append('–')
            "lquote" -> currentText.append('‘')
            "rquote" -> currentText.append('’')
            "ldblquote" -> currentText.append('“')
            "rdblquote" -> currentText.append('”')
            "bullet" -> currentText.append('•')
            "u" -> {
                val codePoint = param ?: 0
                val normalized = if (codePoint < 0) codePoint + 65536 else codePoint
                currentText.append(normalized.toChar())
                // Skip ucSkip fallback characters
                var skipped = 0
                while (idx < raw.length && skipped < state.ucSkip) {
                    if (raw[idx] == '\\' && idx + 3 < raw.length && raw[idx + 1] == '\'') {
                        idx += 4
                    } else if (raw[idx] == '{' || raw[idx] == '}') {
                        break
                    } else {
                        idx++
                    }
                    skipped++
                }
            }
            "uc" -> state.ucSkip = param ?: 1
            "b" -> {
                flushTextRun()
                state.bold = param != 0
            }
            "i" -> {
                flushTextRun()
                state.italic = param != 0
            }
            "ul" -> {
                flushTextRun()
                state.underline = param != 0
            }
            "ulnone" -> {
                flushTextRun()
                state.underline = false
            }
            "strike" -> {
                flushTextRun()
                state.strike = param != 0
            }
            "fs" -> {
                flushTextRun()
                if (param != null && param > 0) {
                    state.fontSizeSp = (param / 2f).coerceIn(8f, 64f)
                }
            }
            "cf" -> {
                flushTextRun()
                state.textColorIdx = param ?: 0
            }
            "highlight", "cb" -> {
                flushTextRun()
                state.highlightColorIdx = param ?: 0
            }
            "f" -> {
                flushTextRun()
                state.fontFamily = fontFamilies[param] ?: DocFontFamily.DEFAULT
            }
            "pard" -> {
                flushTextRun()
                state.align = DocTextAlign.START
                state.leftIndentDp = 0
                state.inTableRow = false
            }
            "plain" -> {
                flushTextRun()
                state.bold = false
                state.italic = false
                state.underline = false
                state.strike = false
                state.fontSizeSp = null
                state.textColorIdx = 0
                state.highlightColorIdx = 0
                state.fontFamily = DocFontFamily.DEFAULT
            }
            "ql" -> state.align = DocTextAlign.START
            "qc" -> state.align = DocTextAlign.CENTER
            "qr" -> state.align = DocTextAlign.END
            "qj" -> state.align = DocTextAlign.JUSTIFY
            "li" -> state.leftIndentDp = ((param ?: 0) / 360).coerceIn(0, 5)
            "intbl" -> state.inTableRow = true
            "cell" -> {
                flushParagraphIntoCell()
            }
            "row" -> {
                if (currentCellBlocks.isNotEmpty() || currentSpans.isNotEmpty() || currentText.isNotEmpty()) {
                    flushParagraphIntoCell()
                }
                if (currentRowCells.isNotEmpty()) {
                    pendingTableRows.add(DocTableRow(cells = currentRowCells.toList()))
                    currentRowCells = mutableListOf()
                }
            }
        }
        return idx
    }

    private fun flushTextRun() {
        if (currentText.isEmpty()) return
        currentSpans.add(
            RichTextSpan(
                text = currentText.toString(),
                bold = state.bold,
                italic = state.italic,
                underline = state.underline,
                strikethrough = state.strike,
                fontSizeSp = state.fontSizeSp,
                textColorArgb = colorTable.getOrNull(state.textColorIdx),
                highlightColorArgb = colorTable.getOrNull(state.highlightColorIdx),
                fontFamily = state.fontFamily
            )
        )
        currentText.setLength(0)
    }

    private fun flushParagraphIntoCell() {
        flushTextRun()
        if (currentSpans.isNotEmpty()) {
            currentCellBlocks.add(
                WordBlock.Paragraph(
                    spans = currentSpans.toList(),
                    align = state.align,
                    spacingAfterDp = 2f
                )
            )
            currentSpans.clear()
        }
        currentRowCells.add(
            DocTableCell(
                blocks = currentCellBlocks.ifEmpty {
                    listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                }.toList(),
                borderColorArgb = 0xFFD1D5DB.toInt()
            )
        )
        currentCellBlocks = mutableListOf()
    }

    private fun flushParagraph() {
        flushTextRun()
        if (state.inTableRow) {
            if (currentSpans.isNotEmpty()) {
                currentCellBlocks.add(
                    WordBlock.Paragraph(
                        spans = currentSpans.toList(),
                        align = state.align,
                        spacingAfterDp = 2f
                    )
                )
                currentSpans.clear()
            }
            return
        }

        flushPendingTable()
        if (currentSpans.isEmpty()) return
        val combined = currentSpans.joinToString("") { it.text }
        if (combined.isBlank()) {
            currentSpans.clear()
            return
        }

        blocks.add(
            WordBlock.Paragraph(
                spans = currentSpans.toList(),
                indentLevel = state.leftIndentDp,
                align = state.align
            )
        )
        currentSpans.clear()
    }

    private fun flushPendingTable() {
        if (pendingTableRows.isNotEmpty()) {
            blocks.add(WordBlock.Table(rows = pendingTableRows.toList()))
            pendingTableRows = mutableListOf()
        }
    }

    private fun parseColorTable(startIndex: Int): Int {
        val end = findMatchingBraceEnd(startIndex)
        val body = raw.substring(startIndex, end)
        val entries = body.substringAfter("\\colortbl").split(';')
        // RTF color table often starts with ";" (index 0 = auto), followed by entries
        colorTable.clear()
        for (entry in entries.dropLast(1)) {
            val r = Regex("\\\\red(\\d+)").find(entry)?.groupValues?.get(1)?.toIntOrNull()
            val g = Regex("\\\\green(\\d+)").find(entry)?.groupValues?.get(1)?.toIntOrNull()
            val b = Regex("\\\\blue(\\d+)").find(entry)?.groupValues?.get(1)?.toIntOrNull()
            if (r != null && g != null && b != null) {
                colorTable.add((0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF))
            } else {
                colorTable.add(null)
            }
        }
        if (colorTable.isEmpty()) colorTable.add(null)
        return end
    }

    private fun parseFontTable(startIndex: Int): Int {
        val end = findMatchingBraceEnd(startIndex)
        val body = raw.substring(startIndex, end)
        val fontMatchRegex = Regex("\\{\\\\f(\\d+)\\\\f([a-zA-Z]+)[^}]*\\}")
        for (m in fontMatchRegex.findAll(body)) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            val fam = m.groupValues[2].lowercase()
            fontFamilies[id] = when (fam) {
                "roman" -> DocFontFamily.SERIF
                "modern", "tech" -> DocFontFamily.MONOSPACE
                "swiss" -> DocFontFamily.SANS_SERIF
                else -> DocFontFamily.DEFAULT
            }
        }
        return end
    }

    private fun findMatchingBraceEnd(startIndex: Int): Int {
        var depth = 0
        var i = startIndex
        while (i < raw.length) {
            when (raw[i]) {
                '\\' -> i += 2
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    depth--
                    i++
                    if (depth <= 0) return i
                }
                else -> i++
            }
        }
        return raw.length
    }
}
