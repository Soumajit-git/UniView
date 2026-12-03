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
import org.apache.poi.hwpf.model.PicturesTable
import org.apache.poi.hwpf.usermodel.BorderCode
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
                val picturesTable = runCatching { document.picturesTable }.getOrNull()
                val emittedPicOffsets = mutableSetOf<Int>()
                val blocks = mutableListOf<WordBlock>()
                var idx = 0

                while (idx < range.numParagraphs()) {
                    val paragraph = range.getParagraph(idx)
                    if (paragraph.isInTable) {
                        val table = runCatching { range.getTable(paragraph) }.getOrNull()
                        if (table != null) {
                            val rows = mutableListOf<DocTableRow>()
                            var maxCellWidthsPt = emptyList<Float>()
                            for (r in 0 until table.numRows()) {
                                val tableRow = table.getRow(r)
                                val cells = mutableListOf<DocTableCell>()
                                val rowWidthsPt = mutableListOf<Float>()
                                for (c in 0 until tableRow.numCells()) {
                                    val cell = tableRow.getCell(c)
                                    val wPt = (cell.width / 20f).takeIf { it > 10f }?.coerceIn(36f, 480f)
                                    if (wPt != null) rowWidthsPt.add(wPt)

                                    val cellBlocks = mutableListOf<WordBlock>()
                                    for (pIdx in 0 until cell.numParagraphs()) {
                                        val cp = cell.getParagraph(pIdx)
                                        val cpAlign = mapDocJustification(cp.justification)
                                        val cSpans = extractDocSpans(cp)
                                        if (cSpans.isNotEmpty()) {
                                            cellBlocks.add(
                                                WordBlock.Paragraph(
                                                    spans = cSpans,
                                                    align = cpAlign,
                                                    spacingAfterDp = 2f
                                                )
                                            )
                                        }
                                        extractInlineDocPictures(
                                            paragraph = cp,
                                            picturesTable = picturesTable,
                                            align = cpAlign,
                                            emittedPicOffsets = emittedPicOffsets,
                                            outBlocks = cellBlocks
                                        )
                                    }

                                    val topB = mapHwpfBorder(cell.brcTop)
                                    val botB = mapHwpfBorder(cell.brcBottom)
                                    val leftB = mapHwpfBorder(cell.brcLeft)
                                    val rightB = mapHwpfBorder(cell.brcRight)
                                    val hasExplicitNone = isExplicitlyNoBorder(cell.brcTop) &&
                                        isExplicitlyNoBorder(cell.brcBottom) &&
                                        isExplicitlyNoBorder(cell.brcLeft) &&
                                        isExplicitlyNoBorder(cell.brcRight)
                                    val defaultB = if (hasExplicitNone) null else 0xFFCBD5E1.toInt()

                                    cells.add(
                                        DocTableCell(
                                            blocks = cellBlocks.ifEmpty {
                                                listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                                            },
                                            borderColorArgb = topB ?: botB ?: leftB ?: rightB ?: defaultB,
                                            borderTopArgb = topB ?: defaultB,
                                            borderBottomArgb = botB ?: defaultB,
                                            borderLeftArgb = leftB ?: defaultB,
                                            borderRightArgb = rightB ?: defaultB
                                        )
                                    )
                                }
                                if (rowWidthsPt.size > maxCellWidthsPt.size) {
                                    maxCellWidthsPt = rowWidthsPt
                                }
                                if (cells.isNotEmpty()) rows.add(DocTableRow(cells))
                            }
                            if (rows.isNotEmpty()) {
                                blocks.add(WordBlock.Table(rows = rows, columnWidthsPt = maxCellWidthsPt))
                            }
                            idx += table.numParagraphs().coerceAtLeast(1)
                            continue
                        }
                    }

                    val align = mapDocJustification(paragraph.justification)
                    val spans = extractDocSpans(paragraph)
                    val combined = spans.joinToString("") { it.text }.trim()
                    if (combined.isNotEmpty()) {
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

                        val beforeDp = (paragraph.spacingBefore / 20f).coerceIn(0f, 32f)
                        val afterDp = (paragraph.spacingAfter / 20f).takeIf { it > 0f }?.coerceIn(2f, 32f) ?: 6f

                        if (headingLevel != null) {
                            blocks.add(
                                WordBlock.Heading(
                                    level = headingLevel,
                                    spans = spans,
                                    align = align,
                                    spacingBeforeDp = beforeDp.coerceAtLeast(6f),
                                    spacingAfterDp = afterDp
                                )
                            )
                        } else {
                            val marker = if (paragraph.isInList) "•" else null
                            blocks.add(
                                WordBlock.Paragraph(
                                    spans = spans,
                                    listMarker = marker,
                                    indentLevel = paragraph.ilvl.coerceIn(0, 5),
                                    align = align,
                                    spacingBeforeDp = beforeDp,
                                    spacingAfterDp = afterDp
                                )
                            )
                        }
                    }
                    extractInlineDocPictures(
                        paragraph = paragraph,
                        picturesTable = picturesTable,
                        align = align,
                        emittedPicOffsets = emittedPicOffsets,
                        outBlocks = blocks
                    )
                    idx++
                }

                // Append any remaining pictures not already emitted inline
                runCatching { picturesTable?.allPictures }.getOrNull()?.forEach { pic ->
                    val offset = runCatching { pic.startOffset }.getOrNull()
                    if (offset == null || offset !in emittedPicOffsets) {
                        val picBytes = runCatching { pic.content }.getOrNull()
                        if (picBytes != null && picBytes.isNotEmpty()) {
                            val wPt = (pic.dxaGoal / 20f * (pic.horizontalScalingFactor.takeIf { it > 0 } ?: 1000) / 1000f)
                                .takeIf { it > 2f }
                            val hPt = (pic.dyaGoal / 20f * (pic.verticalScalingFactor.takeIf { it > 0 } ?: 1000) / 1000f)
                                .takeIf { it > 2f }
                            blocks.add(WordBlock.ImageBlock(bytes = picBytes, widthPt = wPt, heightPt = hPt))
                        }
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

    private fun extractInlineDocPictures(
        paragraph: org.apache.poi.hwpf.usermodel.Paragraph,
        picturesTable: PicturesTable?,
        align: DocTextAlign,
        emittedPicOffsets: MutableSet<Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        if (picturesTable == null) return
        val runCount = runCatching { paragraph.numCharacterRuns() }.getOrElse { return }
        for (rIdx in 0 until runCount) {
            val run = paragraph.getCharacterRun(rIdx)
            if (runCatching { picturesTable.hasPicture(run) }.getOrDefault(false)) {
                val pic = runCatching { picturesTable.extractPicture(run, true) }.getOrNull() ?: continue
                val picBytes = runCatching { pic.content }.getOrNull() ?: continue
                if (picBytes.isNotEmpty()) {
                    emittedPicOffsets.add(run.picOffset)
                    runCatching { pic.startOffset }.getOrNull()?.let(emittedPicOffsets::add)
                    val wPt = (pic.dxaGoal / 20f * (pic.horizontalScalingFactor.takeIf { it > 0 } ?: 1000) / 1000f)
                        .takeIf { it > 2f }
                    val hPt = (pic.dyaGoal / 20f * (pic.verticalScalingFactor.takeIf { it > 0 } ?: 1000) / 1000f)
                        .takeIf { it > 2f }
                    outBlocks.add(
                        WordBlock.ImageBlock(
                            bytes = picBytes,
                            widthPt = wPt,
                            heightPt = hPt,
                            align = align
                        )
                    )
                }
            }
        }
    }

    private fun mapHwpfBorder(brc: BorderCode?): Int? {
        if (brc == null || brc.isEmpty) return null
        val type = brc.borderType
        if (type == 0 || type == 255) return null
        return 0xFFCBD5E1.toInt()
    }

    private fun isExplicitlyNoBorder(brc: BorderCode?): Boolean {
        if (brc == null) return false
        return brc.isEmpty || brc.borderType == 0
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
                val pictures = if (root.hasEntry("Pictures")) {
                    runCatching {
                        root.createDocumentInputStream("Pictures").use { parsePptPicturesStream(it.readBytes()) }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                val slides = parseBinaryPptRecords(docBytes, pictures)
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

    private fun parsePptPicturesStream(data: ByteArray): List<ByteArray> {
        val pictures = mutableListOf<ByteArray>()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= data.size) {
            buf.position(pos)
            val verInst = buf.short.toInt() and 0xFFFF
            val recType = buf.short.toInt() and 0xFFFF
            val recLen = buf.int
            val payloadStart = pos + 8
            if (recLen < 0 || payloadStart + recLen > data.size) break
            val payloadEnd = payloadStart + recLen

            val imgBytes: ByteArray? = when (recType) {
                0xF01D, 0xF01E, 0xF01F, 0xF029 -> {
                    // JPEG / PNG / DIB / TIFF blip: 1 or 2 16-byte UIDs + 1 byte tag (0xFF)
                    val instance = (verInst ushr 4) and 0x0FFF
                    val headerSkip = if ((instance and 0x001) != 0) 33 else 17
                    val start = payloadStart + headerSkip
                    if (start < payloadEnd) data.copyOfRange(start, payloadEnd) else null
                }
                else -> null
            }
            if (imgBytes != null) {
                pictures.add(imgBytes)
            }
            pos = payloadEnd
        }
        return pictures
    }

    private fun parseBinaryPptRecords(data: ByteArray, pictures: List<ByteArray>): List<SlideData> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val slideTextGroups = mutableListOf<Pair<String?, MutableList<String>>>()

        val rtDocument = 0x03E8
        val rtDocumentAtom = 0x03E9
        val rtSlide = 0x03EE
        val rtSlideListWithText = 0x0FF0
        val rtSlidePersistAtom = 0x03F3
        val rtTextHeaderAtom = 0x0F9F
        val rtTextCharsAtom = 0x0FA0
        val rtTextBytesAtom = 0x0FA8

        var slideMasterW = 5760f // 10 inches in 1/576 in
        var slideMasterH = 4320f // 7.5 inches in 1/576 in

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

        val escherSlides = mutableListOf<SlideData>()

        fun walkDocument(startOffset: Int, endOffset: Int) {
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
                    rtDocument -> walkDocument(payloadStart, payloadEnd)
                    rtDocumentAtom -> {
                        if (recLen >= 8) {
                            val w = buf.getInt(payloadStart)
                            val h = buf.getInt(payloadStart + 4)
                            if (w in 1000..30000 && h in 1000..30000) {
                                slideMasterW = w.toFloat()
                                slideMasterH = h.toFloat()
                            }
                        }
                    }
                    rtSlideListWithText -> {
                        if (instance == 0) {
                            insideSlideList = true
                            walkDocument(payloadStart, payloadEnd)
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
                            walkDocument(payloadStart, payloadEnd)
                        }
                    }
                }
                pos = payloadEnd
            }
        }

        walkDocument(0, data.size)

        val slideWidthPt = (slideMasterW / 8f).coerceIn(360f, 1600f)
        val slideHeightPt = (slideMasterH / 8f).coerceIn(270f, 1200f)

        // Scan top-level Slide (0x03EE) records for full Escher drawing shapes, positions, colors, and pictures
        var topPos = 0
        while (topPos + 8 <= data.size) {
            buf.position(topPos)
            buf.short
            val recType = buf.short.toInt() and 0xFFFF
            val recLen = buf.int
            val payloadStart = topPos + 8
            if (recLen < 0 || payloadStart + recLen > data.size) break
            val payloadEnd = payloadStart + recLen

            if (recType == rtSlide) {
                val parsedSlide = parseEscherSlideRecord(
                    buf = buf,
                    startOffset = payloadStart,
                    endOffset = payloadEnd,
                    slideNumber = escherSlides.size + 1,
                    slideMasterW = slideMasterW,
                    slideMasterH = slideMasterH,
                    slideWidthPt = slideWidthPt,
                    slideHeightPt = slideHeightPt,
                    pictures = pictures
                )
                if (parsedSlide != null) {
                    escherSlides.add(parsedSlide)
                }
            }
            topPos = payloadEnd
        }

        if (escherSlides.isNotEmpty()) {
            return escherSlides.mapIndexed { idx, slide ->
                if (slide.elements.any { it is SlideElement.TextShape && it.paragraphs.isNotEmpty() }) {
                    slide
                } else {
                    val fallbackGroup = slideTextGroups.getOrNull(idx)
                    if (fallbackGroup == null) slide
                    else {
                        val mergedElements = slide.elements.toMutableList()
                        mergedElements.addAll(buildFallbackTextElements(fallbackGroup.first, fallbackGroup.second))
                        slide.copy(elements = mergedElements)
                    }
                }
            }
        }

        return slideTextGroups.mapIndexed { idx, (title, lines) ->
            SlideData(
                slideNumber = idx + 1,
                widthPt = slideWidthPt,
                heightPt = slideHeightPt,
                elements = buildFallbackTextElements(title, lines)
            )
        }
    }

    private fun buildFallbackTextElements(title: String?, lines: List<String>): List<SlideElement> {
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
        return elements
    }

    private fun parseEscherSlideRecord(
        buf: ByteBuffer,
        startOffset: Int,
        endOffset: Int,
        slideNumber: Int,
        slideMasterW: Float,
        slideMasterH: Float,
        slideWidthPt: Float,
        slideHeightPt: Float,
        pictures: List<ByteArray>
    ): SlideData? {
        var slideBgColor: Int? = null
        val elements = mutableListOf<SlideElement>()

        fun parseSpContainer(cStart: Int, cEnd: Int) {
            var shapeType = 0
            var isBackgroundShape = false
            var fillColor: Int? = null
            var hasFill = true
            var lineColor: Int? = null
            var hasLine = false
            var pibIndex: Int? = null
            var bounds: FloatArray? = null
            val paragraphs = mutableListOf<SlideParagraph>()

            var p = cStart
            while (p + 8 <= cEnd) {
                buf.position(p)
                val vi = buf.short.toInt() and 0xFFFF
                val v = vi and 0x000F
                val inst = (vi ushr 4) and 0x0FFF
                val rt = buf.short.toInt() and 0xFFFF
                val rl = buf.int
                val ps = p + 8
                if (rl < 0 || ps + rl > cEnd) break
                val pe = ps + rl

                when (rt) {
                    0xF00A -> { // EscherSp
                        shapeType = inst
                        if (rl >= 8) {
                            val flags = buf.getInt(ps + 4)
                            isBackgroundShape = (flags and 0x0400) != 0
                        }
                    }
                    0xF00B -> { // EscherOpt
                        val propCount = inst
                        var opPos = ps
                        repeat(propCount) {
                            if (opPos + 6 > pe) break
                            val rawPropId = buf.getShort(opPos).toInt() and 0xFFFF
                            val propId = rawPropId and 0x3FFF
                            val opVal = buf.getInt(opPos + 2)
                            when (propId) {
                                0x0104 -> pibIndex = opVal
                                0x0181 -> fillColor = parsePptColorRef(opVal)
                                0x01BF -> if ((opVal and 0x0010_0000) != 0) hasFill = (opVal and 0x0010) != 0
                                0x01C0 -> lineColor = parsePptColorRef(opVal)
                                0x01FF -> if ((opVal and 0x0008_0000) != 0) hasLine = (opVal and 0x0008) != 0
                            }
                            opPos += 6
                        }
                    }
                    0xF010 -> { // EscherClientAnchor
                        if (rl == 8) {
                            val top = buf.getShort(ps).toFloat()
                            val left = buf.getShort(ps + 2).toFloat()
                            val right = buf.getShort(ps + 4).toFloat()
                            val bottom = buf.getShort(ps + 6).toFloat()
                            if (right > left && bottom > top) {
                                bounds = floatArrayOf(
                                    (left / slideMasterW).coerceIn(0f, 0.98f),
                                    (top / slideMasterH).coerceIn(0f, 0.98f),
                                    ((right - left) / slideMasterW).coerceIn(0.01f, 1f),
                                    ((bottom - top) / slideMasterH).coerceIn(0.01f, 1f)
                                )
                            }
                        } else if (rl >= 16) {
                            val top = buf.getInt(ps).toFloat()
                            val left = buf.getInt(ps + 4).toFloat()
                            val right = buf.getInt(ps + 8).toFloat()
                            val bottom = buf.getInt(ps + 12).toFloat()
                            if (right > left && bottom > top) {
                                bounds = floatArrayOf(
                                    (left / slideMasterW).coerceIn(0f, 0.98f),
                                    (top / slideMasterH).coerceIn(0f, 0.98f),
                                    ((right - left) / slideMasterW).coerceIn(0.01f, 1f),
                                    ((bottom - top) / slideMasterH).coerceIn(0.01f, 1f)
                                )
                            }
                        }
                    }
                    0xF00D -> { // EscherClientTextbox
                        var tPos = ps
                        var txtType = 1
                        while (tPos + 8 <= pe) {
                            buf.position(tPos)
                            buf.short
                            val tRt = buf.short.toInt() and 0xFFFF
                            val tRl = buf.int
                            val tPs = tPos + 8
                            if (tRl < 0 || tPs + tRl > pe) break
                            val tPe = tPs + tRl
                            when (tRt) {
                                0x0F9F -> if (tRl >= 4) txtType = buf.getInt(tPs)
                                0x0FA0 -> if (tRl > 0) {
                                    val raw = ByteArray(tRl)
                                    buf.position(tPs)
                                    buf.get(raw)
                                    val str = String(raw, StandardCharsets.UTF_16LE)
                                    str.replace('\r', '\n').replace('\u000B', '\n').split('\n')
                                        .map { it.trim() }.filter { it.isNotEmpty() }
                                        .forEach { line ->
                                            val isTitle = txtType == 0 || txtType == 6
                                            paragraphs.add(
                                                SlideParagraph(
                                                    spans = listOf(
                                                        RichTextSpan(
                                                            text = line,
                                                            bold = isTitle,
                                                            fontSizeSp = if (isTitle) 24f else 15f
                                                        )
                                                    ),
                                                    isBullet = !isTitle
                                                )
                                            )
                                        }
                                }
                                0x0FA8 -> if (tRl > 0) {
                                    val raw = ByteArray(tRl)
                                    buf.position(tPs)
                                    buf.get(raw)
                                    val str = String(raw, StandardCharsets.ISO_8859_1)
                                    str.replace('\r', '\n').replace('\u000B', '\n').split('\n')
                                        .map { it.trim() }.filter { it.isNotEmpty() }
                                        .forEach { line ->
                                            val isTitle = txtType == 0 || txtType == 6
                                            paragraphs.add(
                                                SlideParagraph(
                                                    spans = listOf(
                                                        RichTextSpan(
                                                            text = line,
                                                            bold = isTitle,
                                                            fontSizeSp = if (isTitle) 24f else 15f
                                                        )
                                                    ),
                                                    isBullet = !isTitle
                                                )
                                            )
                                        }
                                }
                            }
                            tPos = tPe
                        }
                    }
                    else -> if (v == 0x0F) parseSpContainer(ps, pe)
                }
                p = pe
            }

            if (isBackgroundShape) {
                if (hasFill && fillColor != null) slideBgColor = fillColor
                return
            }

            if (pibIndex != null && pibIndex in 1..pictures.size) {
                elements.add(
                    SlideElement.ImageElement(
                        xRatio = bounds?.getOrNull(0),
                        yRatio = bounds?.getOrNull(1),
                        wRatio = bounds?.getOrNull(2),
                        hRatio = bounds?.getOrNull(3),
                        bytes = pictures[pibIndex - 1]
                    )
                )
            } else if (paragraphs.isNotEmpty() || (hasFill && fillColor != null) || (hasLine && lineColor != null)) {
                elements.add(
                    SlideElement.TextShape(
                        xRatio = bounds?.getOrNull(0),
                        yRatio = bounds?.getOrNull(1),
                        wRatio = bounds?.getOrNull(2),
                        hRatio = bounds?.getOrNull(3),
                        backgroundColorArgb = if (hasFill) fillColor else null,
                        borderColorArgb = if (hasLine) lineColor else null,
                        isOval = shapeType == 3,
                        paragraphs = paragraphs
                    )
                )
            }
        }

        fun scan(sStart: Int, sEnd: Int) {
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
                    0xF004 -> parseSpContainer(ps, pe)
                    else -> if (v == 0x0F) scan(ps, pe)
                }
                p = pe
            }
        }

        scan(startOffset, endOffset)
        if (elements.isEmpty() && slideBgColor == null) return null

        return SlideData(
            slideNumber = slideNumber,
            widthPt = slideWidthPt,
            heightPt = slideHeightPt,
            backgroundColorArgb = slideBgColor,
            elements = elements
        )
    }

    private fun parsePptColorRef(colorRef: Int): Int? {
        val flag = (colorRef ushr 24) and 0xFF
        // Flag 0x08 means scheme color index (skip guessing scheme palette if unknown)
        if (flag == 0x08 || flag == 0xFE) return null
        val r = colorRef and 0xFF
        val g = (colorRef ushr 8) and 0xFF
        val b = (colorRef ushr 16) and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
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
