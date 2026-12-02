package com.example.uniview.parser

import com.example.uniview.model.CellData
import com.example.uniview.model.CellStyleInfo
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SheetData
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideParagraph
import com.example.uniview.model.WordBlock
import org.apache.poi.EncryptedDocumentException
import org.apache.poi.hssf.OldExcelFormatException
import org.apache.poi.hssf.record.PaletteRecord
import org.apache.poi.hssf.usermodel.HSSFFormulaEvaluator
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.OldWordFileFormatException
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

object LegacyOfficeParsers {

    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    fun parseDoc(inputStream: InputStream): RenderedDocument.Word {
        val bytes = inputStream.readBytes()
        if (startsWithZip(bytes)) {
            return OoxmlParsers.parseDocx(ByteArrayInputStream(bytes))
        }

        try {
            HWPFDocument(ByteArrayInputStream(bytes)).use { document ->
                val range = document.range
                val styleSheet = document.styleSheet
                val blocks = mutableListOf<WordBlock>()
                var idx = 0

                while (idx < range.numParagraphs()) {
                    val paragraph = range.getParagraph(idx)
                    if (paragraph.isInTable) {
                        val table = runCatching { range.getTable(paragraph) }.getOrNull()
                        if (table != null) {
                            val rows = mutableListOf<DocTableRow>()
                            for (r in 0 until table.numRows()) {
                                val tableRow = table.getRow(r)
                                val cells = mutableListOf<DocTableCell>()
                                for (c in 0 until tableRow.numCells()) {
                                    val cell = tableRow.getCell(c)
                                    val cellBlocks = (0 until cell.numParagraphs()).mapNotNull { pIdx ->
                                        val cp = cell.getParagraph(pIdx)
                                        val cSpans = extractDocSpans(cp)
                                        if (cSpans.isEmpty()) null
                                        else WordBlock.Paragraph(
                                            spans = cSpans,
                                            align = mapDocJustification(cp.justification),
                                            spacingAfterDp = 2f
                                        )
                                    }
                                    cells.add(
                                        DocTableCell(
                                            blocks = cellBlocks.ifEmpty {
                                                listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                                            },
                                            borderColorArgb = 0xFFCBD5E1.toInt()
                                        )
                                    )
                                }
                                if (cells.isNotEmpty()) rows.add(DocTableRow(cells))
                            }
                            if (rows.isNotEmpty()) {
                                blocks.add(WordBlock.Table(rows = rows))
                            }
                            idx += table.numParagraphs().coerceAtLeast(1)
                            continue
                        }
                    }

                    val spans = extractDocSpans(paragraph)
                    val combined = spans.joinToString("") { it.text }.trim()
                    if (combined.isNotEmpty()) {
                        val align = mapDocJustification(paragraph.justification)
                        val styleName = runCatching {
                            styleSheet.getStyleDescription(paragraph.styleIndex.toInt())?.name
                        }.getOrNull().orEmpty()

                        val headingLevel = when {
                            styleName.equals("Title", ignoreCase = true) -> 1
                            styleName.equals("Subtitle", ignoreCase = true) -> 2
                            styleName.startsWith("Heading ", ignoreCase = true) -> {
                                styleName.substringAfter("Heading ", "").trim().toIntOrNull()?.coerceIn(1, 6)
                            }
                            else -> null
                        }

                        if (headingLevel != null) {
                            blocks.add(WordBlock.Heading(level = headingLevel, spans = spans, align = align))
                        } else {
                            val marker = if (paragraph.isInList) "•" else null
                            blocks.add(
                                WordBlock.Paragraph(
                                    spans = spans,
                                    listMarker = marker,
                                    indentLevel = paragraph.ilvl.coerceIn(0, 5),
                                    align = align
                                )
                            )
                        }
                    }
                    idx++
                }

                // Append embedded pictures if present
                runCatching { document.picturesTable?.allPictures }.getOrNull()?.forEach { pic ->
                    val picBytes = runCatching { pic.content }.getOrNull()
                    if (picBytes != null && picBytes.isNotEmpty()) {
                        blocks.add(WordBlock.ImageBlock(bytes = picBytes))
                    }
                }

                return RenderedDocument.Word(blocks = blocks)
            }
        } catch (_: EncryptedDocumentException) {
            throw PasswordProtectedDocumentException()
        } catch (e: OldWordFileFormatException) {
            throw CorruptedDocumentException("Pre-Word 97 (.doc) binary format is not supported.", e)
        } catch (e: PasswordProtectedDocumentException) {
            throw e
        } catch (e: Exception) {
            if (e.message?.contains("encrypt", ignoreCase = true) == true ||
                e.message?.contains("password", ignoreCase = true) == true
            ) {
                throw PasswordProtectedDocumentException()
            }
            throw CorruptedDocumentException("Unable to read .doc file: ${e.message}", e)
        }
    }

    private fun extractDocSpans(paragraph: org.apache.poi.hwpf.usermodel.Paragraph): List<RichTextSpan> {
        val runCount = runCatching { paragraph.numCharacterRuns() }.getOrElse {
            val fallback = cleanWordControlChars(runCatching { paragraph.text() }.getOrDefault(""))
            return if (fallback.isNotEmpty()) listOf(RichTextSpan(text = fallback)) else emptyList()
        }
        val spans = mutableListOf<RichTextSpan>()
        for (rIdx in 0 until runCount) {
            val run = paragraph.getCharacterRun(rIdx)
            val text = cleanWordControlChars(run.text())
            if (text.isNotEmpty()) {
                val color = mapHwpfColor(run.ico24)
                val fontFamily = classifyDocFont(run.fontName)
                spans.add(
                    RichTextSpan(
                        text = text,
                        bold = run.isBold,
                        italic = run.isItalic,
                        underline = run.underlineCode != 0,
                        strikethrough = run.isStrikeThrough,
                        fontSizeSp = (run.fontSize / 2f).takeIf { it in 7f..72f },
                        textColorArgb = color,
                        fontFamily = fontFamily
                    )
                )
            }
        }
        return spans
    }

    private fun mapDocJustification(justification: Int): DocTextAlign {
        return when (justification) {
            1 -> DocTextAlign.CENTER
            2 -> DocTextAlign.END
            3 -> DocTextAlign.JUSTIFY
            else -> DocTextAlign.START
        }
    }

    private fun mapHwpfColor(ico24: Int): Int? {
        if (ico24 == -1 || ico24 == 0xFFFFFF) return null
        val r = ico24 and 0xFF
        val g = (ico24 ushr 8) and 0xFF
        val b = (ico24 ushr 16) and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun classifyDocFont(name: String?): DocFontFamily {
        val lower = name?.lowercase().orEmpty()
        return when {
            lower.contains("courier") || lower.contains("consolas") || lower.contains("mono") -> DocFontFamily.MONOSPACE
            lower.contains("times") || lower.contains("georgia") || lower.contains("serif") -> DocFontFamily.SERIF
            lower.isNotBlank() -> DocFontFamily.SANS_SERIF
            else -> DocFontFamily.DEFAULT
        }
    }

    fun parseXls(inputStream: InputStream): RenderedDocument.Spreadsheet {
        val bytes = inputStream.readBytes()
        if (startsWithZip(bytes)) {
            return OoxmlParsers.parseXlsx(ByteArrayInputStream(bytes))
        }

        try {
            HSSFWorkbook(ByteArrayInputStream(bytes)).use { workbook ->
                val formatter = DataFormatter()
                val evaluator = runCatching { HSSFFormulaEvaluator(workbook) }.getOrNull()
                val palette = runCatching { workbook.internalWorkbook.customPalette }.getOrElse { PaletteRecord() }
                val sheets = mutableListOf<SheetData>()

                for (sIdx in 0 until workbook.numberOfSheets) {
                    val sheet = workbook.getSheetAt(sIdx) ?: continue
                    val sheetName = sheet.sheetName.ifBlank { "Sheet ${sIdx + 1}" }
                    val lastRow = sheet.lastRowNum.coerceAtMost(20_000)

                    val mergeTopLeft = mutableMapOf<Pair<Int, Int>, Pair<Int, Int>>()
                    val mergeShadows = mutableSetOf<Pair<Int, Int>>()
                    for (mIdx in 0 until sheet.numMergedRegions) {
                        val region = sheet.getMergedRegion(mIdx) ?: continue
                        val rSpan = (region.lastRow - region.firstRow + 1).coerceAtLeast(1)
                        val cSpan = (region.lastColumn - region.firstColumn + 1).coerceAtLeast(1)
                        mergeTopLeft[region.firstRow to region.firstColumn] = rSpan to cSpan
                        for (rr in region.firstRow..region.lastRow) {
                            for (cc in region.firstColumn..region.lastColumn) {
                                if (rr != region.firstRow || cc != region.firstColumn) {
                                    mergeShadows.add(rr to cc)
                                }
                            }
                        }
                    }

                    var maxCol = 0
                    val rawRows = mutableListOf<List<CellData>>()
                    for (rIdx in 0..lastRow) {
                        val row = sheet.getRow(rIdx)
                        if (row == null) {
                            rawRows.add(emptyList())
                            continue
                        }
                        val rowLastCol = row.lastCellNum.toInt().coerceIn(0, 500)
                        if (rowLastCol > maxCol) maxCol = rowLastCol
                        val cells = List(rowLastCol) { cIdx ->
                            val cell = row.getCell(cIdx)
                            val span = mergeTopLeft[rIdx to cIdx]
                            val isShadow = (rIdx to cIdx) in mergeShadows
                            if (cell == null) {
                                CellData(
                                    value = "",
                                    colSpan = span?.second ?: 1,
                                    rowSpan = span?.first ?: 1,
                                    isMergedShadow = isShadow
                                )
                            } else {
                                val valStr = runCatching {
                                    if (evaluator != null) formatter.formatCellValue(cell, evaluator)
                                    else formatter.formatCellValue(cell)
                                }.getOrElse {
                                    runCatching { formatter.formatCellValue(cell) }.getOrDefault("")
                                }

                                val st = cell.cellStyle
                                val font = st?.getFont(workbook)
                                val bgColor = if (st != null && st.fillPattern != FillPatternType.NO_FILL) {
                                    hssfColorIndexToArgb(st.fillForegroundColor, palette)
                                } else null
                                val textColor = font?.let { hssfColorIndexToArgb(it.color, palette) }
                                val align = when (st?.alignment) {
                                    HorizontalAlignment.CENTER, HorizontalAlignment.CENTER_SELECTION -> DocTextAlign.CENTER
                                    HorizontalAlignment.RIGHT -> DocTextAlign.END
                                    HorizontalAlignment.JUSTIFY -> DocTextAlign.JUSTIFY
                                    else -> DocTextAlign.START
                                }
                                val borderColor = 0xFF94A3B8.toInt()
                                val styleInfo = CellStyleInfo(
                                    backgroundColorArgb = bgColor,
                                    textColorArgb = textColor,
                                    bold = font?.bold == true,
                                    italic = font?.italic == true,
                                    underline = font?.underline?.toInt() != 0,
                                    fontSizeSp = font?.fontHeightInPoints?.toFloat()?.coerceIn(8f, 48f),
                                    align = align,
                                    borderTopArgb = if (st?.borderTop != BorderStyle.NONE) borderColor else null,
                                    borderBottomArgb = if (st?.borderBottom != BorderStyle.NONE) borderColor else null,
                                    borderLeftArgb = if (st?.borderLeft != BorderStyle.NONE) borderColor else null,
                                    borderRightArgb = if (st?.borderRight != BorderStyle.NONE) borderColor else null
                                )

                                CellData(
                                    value = valStr,
                                    style = styleInfo,
                                    colSpan = span?.second ?: 1,
                                    rowSpan = span?.first ?: 1,
                                    isMergedShadow = isShadow
                                )
                            }
                        }
                        rawRows.add(cells)
                    }

                    val trimmedRows = rawRows.dropLastWhile { r ->
                        r.all { it.value.isEmpty() && it.style.backgroundColorArgb == null }
                    }
                    val normalizedRows = if (maxCol > 0) {
                        trimmedRows.mapIndexed { rIdx, r ->
                            List(maxCol) { cIdx ->
                                r.getOrElse(cIdx) {
                                    CellData(value = "", isMergedShadow = (rIdx to cIdx) in mergeShadows)
                                }
                            }
                        }
                    } else emptyList()

                    val colWidths = List(maxCol) { cIdx ->
                        runCatching { sheet.getColumnWidthInPixels(cIdx).coerceIn(72f, 280f) }.getOrDefault(110f)
                    }

                    sheets.add(
                        SheetData(
                            name = sheetName,
                            rows = normalizedRows,
                            columnCount = maxCol,
                            columnWidthsDp = colWidths
                        )
                    )
                }

                if (sheets.isEmpty()) {
                    throw CorruptedDocumentException("No readable worksheets found in .xls file.")
                }
                return RenderedDocument.Spreadsheet(sheets = sheets)
            }
        } catch (_: EncryptedDocumentException) {
            throw PasswordProtectedDocumentException()
        } catch (e: OldExcelFormatException) {
            throw CorruptedDocumentException("Legacy Excel 5.0/95 format is not supported.", e)
        } catch (e: PasswordProtectedDocumentException) {
            throw e
        } catch (e: Exception) {
            if (e.message?.contains("encrypt", ignoreCase = true) == true ||
                e.message?.contains("password", ignoreCase = true) == true
            ) {
                throw PasswordProtectedDocumentException()
            }
            throw CorruptedDocumentException("Unable to read .xls file: ${e.message}", e)
        }
    }

    private fun hssfColorIndexToArgb(colorIndex: Short, palette: PaletteRecord): Int? {
        val rawIdx = colorIndex.toInt() and 0xFFFF
        // BIFF8 automatic foreground (64), background (65), and HSSFFont.COLOR_NORMAL (0x7FFF)
        if (rawIdx >= 64) return null
        val paletteIdx = if (rawIdx < 8) rawIdx + 8 else rawIdx
        val triplet = palette.getColor(paletteIdx) ?: return null
        if (triplet.size < 3) return null
        val r = triplet[0].toInt() and 0xFF
        val g = triplet[1].toInt() and 0xFF
        val b = triplet[2].toInt() and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Parses legacy .ppt binary PowerPoint documents directly via POIFSFileSystem without
     * touching java.awt.* classes (which are unavailable on Android).
     */
    fun parsePpt(inputStream: InputStream): RenderedDocument.Presentation {
        val bytes = inputStream.readBytes()
        if (startsWithZip(bytes)) {
            return OoxmlParsers.parsePptx(ByteArrayInputStream(bytes))
        }

        try {
            POIFSFileSystem(ByteArrayInputStream(bytes)).use { fs ->
                val root = fs.root
                if (root.hasEntry("EncryptedSummary")) {
                    throw PasswordProtectedDocumentException()
                }
                if (!root.hasEntry("PowerPoint Document")) {
                    throw CorruptedDocumentException("Invalid .ppt file: missing PowerPoint Document stream.")
                }

                val docBytes = root.createDocumentInputStream("PowerPoint Document").use { it.readBytes() }
                val slides = parseBinaryPptRecords(docBytes)
                if (slides.isEmpty()) {
                    throw CorruptedDocumentException("No readable slides found in .ppt presentation.")
                }
                return RenderedDocument.Presentation(slides = slides)
            }
        } catch (_: EncryptedDocumentException) {
            throw PasswordProtectedDocumentException()
        } catch (e: PasswordProtectedDocumentException) {
            throw e
        } catch (e: CorruptedDocumentException) {
            throw e
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to read .ppt file: ${e.message}", e)
        }
    }

    private fun parseBinaryPptRecords(data: ByteArray): List<SlideData> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val slideTextGroups = mutableListOf<Pair<String?, MutableList<String>>>()

        val rtDocument = 0x03E8
        val rtSlide = 0x03EE
        val rtSlideListWithText = 0x0FF0
        val rtSlidePersistAtom = 0x03F3
        val rtTextHeaderAtom = 0x0F9F
        val rtTextCharsAtom = 0x0FA0
        val rtTextBytesAtom = 0x0FA8

        var currentTitle: String? = null
        var currentBody = mutableListOf<String>()
        var currentTextType = 1
        var insideSlideList = false
        var seenAnyPersist = false

        fun flushSlide() {
            if (currentTitle != null || currentBody.isNotEmpty()) {
                slideTextGroups.add(currentTitle to currentBody)
            }
            currentTitle = null
            currentBody = mutableListOf()
        }

        fun walkRecords(startOffset: Int, endOffset: Int) {
            var pos = startOffset
            while (pos + 8 <= endOffset) {
                buf.position(pos)
                val verInst = buf.short.toInt() and 0xFFFF
                val ver = verInst and 0x000F
                val instance = (verInst ushr 4) and 0x0FFF
                val recType = buf.short.toInt() and 0xFFFF
                val recLen = buf.int
                val payloadStart = pos + 8
                if (recLen < 0 || payloadStart + recLen > endOffset) break
                val payloadEnd = payloadStart + recLen

                when (recType) {
                    rtDocument -> walkRecords(payloadStart, payloadEnd)
                    rtSlideListWithText -> {
                        if (instance == 0) {
                            insideSlideList = true
                            walkRecords(payloadStart, payloadEnd)
                            flushSlide()
                            insideSlideList = false
                        }
                    }
                    rtSlidePersistAtom -> {
                        if (insideSlideList) {
                            if (seenAnyPersist) flushSlide()
                            seenAnyPersist = true
                        }
                    }
                    rtTextHeaderAtom -> {
                        if (recLen >= 4) currentTextType = buf.getInt(payloadStart)
                    }
                    rtTextCharsAtom -> {
                        if (insideSlideList && recLen > 0) {
                            val raw = ByteArray(recLen)
                            buf.position(payloadStart)
                            buf.get(raw)
                            appendPptText(
                                String(raw, StandardCharsets.UTF_16LE),
                                currentTextType,
                                onTitle = { if (currentTitle == null) currentTitle = it else currentBody.add(it) },
                                onBody = { currentBody.add(it) }
                            )
                        }
                    }
                    rtTextBytesAtom -> {
                        if (insideSlideList && recLen > 0) {
                            val raw = ByteArray(recLen)
                            buf.position(payloadStart)
                            buf.get(raw)
                            appendPptText(
                                String(raw, StandardCharsets.ISO_8859_1),
                                currentTextType,
                                onTitle = { if (currentTitle == null) currentTitle = it else currentBody.add(it) },
                                onBody = { currentBody.add(it) }
                            )
                        }
                    }
                    else -> {
                        if (ver == 0x0F && recType != rtSlide) {
                            walkRecords(payloadStart, payloadEnd)
                        }
                    }
                }
                pos = payloadEnd
            }
        }

        walkRecords(0, data.size)

        if (slideTextGroups.isEmpty()) {
            var slidePos = 0
            while (slidePos + 8 <= data.size) {
                buf.position(slidePos)
                buf.short
                val recType = buf.short.toInt() and 0xFFFF
                val recLen = buf.int
                val payloadStart = slidePos + 8
                if (recLen < 0 || payloadStart + recLen > data.size) break
                val payloadEnd = payloadStart + recLen

                if (recType == rtSlide) {
                    var sTitle: String? = null
                    val sBody = mutableListOf<String>()
                    var sType = 1
                    fun scanSlide(sStart: Int, sEnd: Int) {
                        var p = sStart
                        while (p + 8 <= sEnd) {
                            buf.position(p)
                            val vi = buf.short.toInt() and 0xFFFF
                            val v = vi and 0x000F
                            val rt = buf.short.toInt() and 0xFFFF
                            val rl = buf.int
                            val ps = p + 8
                            if (rl < 0 || ps + rl > sEnd) break
                            val pe = ps + rl
                            when (rt) {
                                rtTextHeaderAtom -> if (rl >= 4) sType = buf.getInt(ps)
                                rtTextCharsAtom -> if (rl > 0) {
                                    val raw = ByteArray(rl)
                                    buf.position(ps)
                                    buf.get(raw)
                                    appendPptText(
                                        String(raw, StandardCharsets.UTF_16LE),
                                        sType,
                                        onTitle = { if (sTitle == null) sTitle = it else sBody.add(it) },
                                        onBody = { sBody.add(it) }
                                    )
                                }
                                rtTextBytesAtom -> if (rl > 0) {
                                    val raw = ByteArray(rl)
                                    buf.position(ps)
                                    buf.get(raw)
                                    appendPptText(
                                        String(raw, StandardCharsets.ISO_8859_1),
                                        sType,
                                        onTitle = { if (sTitle == null) sTitle = it else sBody.add(it) },
                                        onBody = { sBody.add(it) }
                                    )
                                }
                                else -> if (v == 0x0F) scanSlide(ps, pe)
                            }
                            p = pe
                        }
                    }
                    scanSlide(payloadStart, payloadEnd)
                    if (sTitle != null || sBody.isNotEmpty()) {
                        slideTextGroups.add(sTitle to sBody)
                    }
                }
                slidePos = payloadEnd
            }
        }

        return slideTextGroups.mapIndexed { idx, (title, lines) ->
            val elements = mutableListOf<SlideElement>()
            if (!title.isNullOrBlank()) {
                elements.add(
                    SlideElement.TextShape(
                        xRatio = 0.06f,
                        yRatio = 0.07f,
                        wRatio = 0.88f,
                        hRatio = 0.16f,
                        paragraphs = listOf(
                            SlideParagraph(
                                spans = listOf(
                                    RichTextSpan(
                                        text = title,
                                        bold = true,
                                        fontSizeSp = 24f,
                                        textColorArgb = 0xFF111827.toInt()
                                    )
                                ),
                                align = DocTextAlign.START,
                                isBullet = false
                            )
                        )
                    )
                )
            }
            if (lines.isNotEmpty()) {
                elements.add(
                    SlideElement.TextShape(
                        xRatio = 0.06f,
                        yRatio = if (title.isNullOrBlank()) 0.08f else 0.26f,
                        wRatio = 0.88f,
                        hRatio = 0.66f,
                        paragraphs = lines.map { line ->
                            SlideParagraph(
                                spans = listOf(
                                    RichTextSpan(
                                        text = line,
                                        fontSizeSp = 15f,
                                        textColorArgb = 0xFF1F2937.toInt()
                                    )
                                ),
                                isBullet = true
                            )
                        }
                    )
                )
            }
            SlideData(
                slideNumber = idx + 1,
                elements = elements
            )
        }
    }

    private inline fun appendPptText(
        raw: String,
        textType: Int,
        onTitle: (String) -> Unit,
        onBody: (String) -> Unit
    ) {
        val lines = raw.replace('\r', '\n')
            .replace('\u000B', '\n')
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (lines.isEmpty()) return
        if (textType == 0 || textType == 6) {
            onTitle(lines.joinToString(" "))
        } else {
            lines.forEach(onBody)
        }
    }

    private fun cleanWordControlChars(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var insideFieldInstruction = false
        for (ch in raw) {
            when (ch) {
                '\u0013' -> insideFieldInstruction = true
                '\u0014', '\u0015' -> insideFieldInstruction = false
                '\u0007', '\u0001', '\u0008', '\r' -> Unit
                else -> if (!insideFieldInstruction && (ch >= ' ' || ch == '\n' || ch == '\t')) {
                    sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    private fun startsWithZip(bytes: ByteArray): Boolean {
        return bytes.size >= ZIP_MAGIC.size &&
            ZIP_MAGIC.indices.all { bytes[it] == ZIP_MAGIC[it] }
    }
}
