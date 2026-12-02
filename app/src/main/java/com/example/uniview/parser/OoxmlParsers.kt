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
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

object OoxmlParsers {

    private const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    fun parseDocx(inputStream: InputStream): RenderedDocument.Word {
        val entries = readZipEntries(inputStream)
        val documentBytes = entries["word/document.xml"]
            ?: throw CorruptedDocumentException("Invalid DOCX structure: missing word/document.xml")

        val headingStyles = entries["word/styles.xml"]?.let(::parseDocxHeadingStyles).orEmpty()
        val numberingFormats = entries["word/numbering.xml"]?.let(::parseDocxNumberingFormats).orEmpty()
        val docRels = entries["word/_rels/document.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "word") }
            .orEmpty()

        val doc = parseXml(documentBytes)
        val body = findFirstChildLocal(doc.documentElement, "body")
            ?: throw CorruptedDocumentException("Invalid DOCX structure: missing document body")

        val pageBgHex = findFirstChildLocal(doc.documentElement, "background")
            ?.attributeLocalOrNs("color")
            ?.let(::parseWordHexColor)

        val blocks = mutableListOf<WordBlock>()
        val listCounters = mutableMapOf<Pair<String, Int>, Int>()

        extractDocxBlocks(
            container = body,
            headingStyles = headingStyles,
            numberingFormats = numberingFormats,
            docRels = docRels,
            entries = entries,
            listCounters = listCounters,
            outBlocks = blocks
        )

        return RenderedDocument.Word(blocks = blocks, pageBackgroundColorArgb = pageBgHex)
    }

    fun parseXlsx(inputStream: InputStream): RenderedDocument.Spreadsheet {
        val entries = readZipEntries(inputStream)
        val workbookBytes = entries["xl/workbook.xml"]
            ?: throw CorruptedDocumentException("Invalid XLSX structure: missing xl/workbook.xml")

        val relsMap = entries["xl/_rels/workbook.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "xl") }
            .orEmpty()

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let(::parseXlsxSharedStrings)
            .orEmpty()

        val themeColors = entries["xl/theme/theme1.xml"]
            ?.let(::parseThemeColors)
            .orEmpty()

        val cellStyles = entries["xl/styles.xml"]
            ?.let { parseXlsxStyles(it, themeColors) }
            .orEmpty()

        val workbookDoc = parseXml(workbookBytes)
        val sheetElements = findElementsByLocalName(workbookDoc.documentElement, "sheet")

        val sheets = mutableListOf<SheetData>()
        sheetElements.forEachIndexed { index, sheetEl ->
            val name = sheetEl.getAttribute("name").ifBlank { "Sheet ${index + 1}" }
            val rId = sheetEl.attributeLocalOrNs("id")
            val targetPath = rId?.let { relsMap[it] }
                ?: "xl/worksheets/sheet${index + 1}.xml"

            val sheetBytes = entries[targetPath] ?: return@forEachIndexed
            sheets.add(parseXlsxSheet(name, sheetBytes, sharedStrings, cellStyles))
        }

        if (sheets.isEmpty()) {
            entries.keys
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .forEachIndexed { index, path ->
                    val bytes = entries[path] ?: return@forEachIndexed
                    sheets.add(parseXlsxSheet("Sheet ${index + 1}", bytes, sharedStrings, cellStyles))
                }
        }

        if (sheets.isEmpty()) {
            throw CorruptedDocumentException("No readable worksheets found in XLSX file.")
        }

        return RenderedDocument.Spreadsheet(sheets = sheets)
    }

    fun parsePptx(inputStream: InputStream): RenderedDocument.Presentation {
        val entries = readZipEntries(inputStream)
        val presentationBytes = entries["ppt/presentation.xml"]
            ?: throw CorruptedDocumentException("Invalid PPTX structure: missing ppt/presentation.xml")

        val presRels = entries["ppt/_rels/presentation.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "ppt") }
            .orEmpty()

        val themeColors = entries["ppt/theme/theme1.xml"]
            ?.let(::parseThemeColors)
            .orEmpty()

        val presDoc = parseXml(presentationBytes)
        val sldSz = findElementsByLocalName(presDoc.documentElement, "sldSz").firstOrNull()
        val slideCx = sldSz?.getAttribute("cx")?.toLongOrNull() ?: 9_144_000L // 10 in -> 16:9 default
        val slideCy = sldSz?.getAttribute("cy")?.toLongOrNull() ?: 5_143_500L
        val slideWidthPt = (slideCx / 12_700f).coerceIn(320f, 1920f)
        val slideHeightPt = (slideCy / 12_700f).coerceIn(240f, 1440f)

        val sldIdElements = findElementsByLocalName(presDoc.documentElement, "sldId")
        val slidePaths = sldIdElements.mapNotNull { el ->
            val rId = el.attributeLocalOrNs("id")
            rId?.let { presRels[it] }
        }.ifEmpty {
            entries.keys
                .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
                .sortedBy { extractTrailingNumber(it) }
        }

        if (slidePaths.isEmpty()) {
            throw CorruptedDocumentException("No slides found in PPTX presentation.")
        }

        val slides = slidePaths.mapIndexedNotNull { idx, slidePath ->
            val slideBytes = entries[slidePath] ?: return@mapIndexedNotNull null
            val slideFileName = slidePath.substringAfterLast('/')
            val slideRelsPath = "ppt/slides/_rels/$slideFileName.rels"
            val slideRels = entries[slideRelsPath]
                ?.let { parseRelationships(it, baseDir = "ppt/slides") }
                .orEmpty()

            val notesPath = slideRels.values.firstOrNull { it.contains("notesSlides/notesSlide") }
            val notesText = notesPath?.let { entries[it] }?.let(::parsePptxNotes)

            val masterOrLayoutBg = slideRels.values
                .firstOrNull { it.contains("slideLayouts/slideLayout") }
                ?.let { entries[it] }
                ?.let { parseSlideBackground(it, themeColors) }

            parsePptxSlide(
                slideNumber = idx + 1,
                slideBytes = slideBytes,
                slideRels = slideRels,
                entries = entries,
                themeColors = themeColors,
                slideCx = slideCx,
                slideCy = slideCy,
                slideWidthPt = slideWidthPt,
                slideHeightPt = slideHeightPt,
                fallbackBgColor = masterOrLayoutBg,
                notes = notesText
            )
        }

        return RenderedDocument.Presentation(slides = slides)
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val rawBytes = inputStream.readBytes()
        if (rawBytes.size >= OLE2_MAGIC.size &&
            OLE2_MAGIC.indices.all { rawBytes[it] == OLE2_MAGIC[it] }
        ) {
            val ascii = String(rawBytes.copyOfRange(0, minOf(rawBytes.size, 8192)), Charsets.ISO_8859_1)
            if (ascii.contains("EncryptedPackage") || ascii.contains("EncryptionInfo")) {
                throw PasswordProtectedDocumentException()
            }
            throw CorruptedDocumentException("File does not match OOXML format.")
        }

        val result = LinkedHashMap<String, ByteArray>()
        var totalRead = 0
        try {
            ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
                var entry = zis.nextEntry
                val buffer = ByteArray(8192)
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.trimStart('/')
                        val out = ByteArrayOutputStream()
                        var entryRead = 0
                        var len = zis.read(buffer)
                        while (len != -1) {
                            entryRead += len
                            totalRead += len
                            if (entryRead > MAX_ENTRY_BYTES || totalRead > MAX_TOTAL_BYTES) {
                                break
                            }
                            out.write(buffer, 0, len)
                            len = zis.read(buffer)
                        }
                        result[name] = out.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: PasswordProtectedDocumentException) {
            throw e
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to unpack document archive.", e)
        }

        if (result.isEmpty()) {
            throw CorruptedDocumentException("Document archive is empty or corrupted.")
        }
        return result
    }

    private fun parseXml(bytes: ByteArray): Document {
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            throw CorruptedDocumentException("Malformed XML inside document.", e)
        }
    }

    // region DOCX helpers

    private fun parseDocxHeadingStyles(bytes: ByteArray): Map<String, Int> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val result = mutableMapOf<String, Int>()
        for (style in findElementsByLocalName(doc.documentElement, "style")) {
            val styleId = style.attributeLocalOrNs("styleId") ?: continue
            val nameEl = findFirstChildLocal(style, "name")
            val nameVal = nameEl?.attributeLocalOrNs("val").orEmpty()
            val pPr = findFirstChildLocal(style, "pPr")
            val outlineLvl = pPr?.let { findFirstChildLocal(it, "outlineLvl") }
                ?.attributeLocalOrNs("val")?.toIntOrNull()

            val headingLevel = when {
                nameVal.equals("Title", ignoreCase = true) -> 1
                nameVal.equals("Subtitle", ignoreCase = true) -> 2
                nameVal.startsWith("heading ", ignoreCase = true) -> {
                    nameVal.substringAfter("heading ", "").trim().toIntOrNull()?.coerceIn(1, 6)
                }
                styleId.startsWith("Heading", ignoreCase = true) -> {
                    styleId.removePrefix("Heading").toIntOrNull()?.coerceIn(1, 6)
                }
                outlineLvl != null && outlineLvl in 0..5 -> outlineLvl + 1
                else -> null
            }
            if (headingLevel != null) {
                result[styleId] = headingLevel
            }
        }
        return result
    }

    private fun parseDocxNumberingFormats(bytes: ByteArray): Map<Pair<String, Int>, String> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val abstractMap = mutableMapOf<Pair<String, Int>, String>()
        for (abs in findElementsByLocalName(doc.documentElement, "abstractNum")) {
            val absId = abs.attributeLocalOrNs("abstractNumId") ?: continue
            for (lvl in findElementsByLocalName(abs, "lvl")) {
                val ilvl = lvl.attributeLocalOrNs("ilvl")?.toIntOrNull() ?: 0
                val numFmt = findFirstChildLocal(lvl, "numFmt")?.attributeLocalOrNs("val") ?: "bullet"
                abstractMap[absId to ilvl] = numFmt
            }
        }

        val numMap = mutableMapOf<Pair<String, Int>, String>()
        for (num in findElementsByLocalName(doc.documentElement, "num")) {
            val numId = num.attributeLocalOrNs("numId") ?: continue
            val absId = findFirstChildLocal(num, "abstractNumId")?.attributeLocalOrNs("val") ?: continue
            abstractMap.forEach { (key, fmt) ->
                if (key.first == absId) {
                    numMap[numId to key.second] = fmt
                }
            }
        }
        return numMap
    }

    private fun extractDocxBlocks(
        container: Element,
        headingStyles: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        val children = container.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            when (node.localName ?: node.nodeName.substringAfter(':')) {
                "p" -> {
                    extractDocxParagraphAndImages(
                        pEl = node,
                        headingStyles = headingStyles,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        entries = entries,
                        listCounters = listCounters,
                        outBlocks = outBlocks
                    )
                }
                "tbl" -> {
                    val table = parseDocxTable(node, headingStyles, numberingFormats, docRels, entries, listCounters)
                    if (table != null) outBlocks.add(table)
                }
                "sdt" -> {
                    val sdtContent = findFirstChildLocal(node, "sdtContent")
                    if (sdtContent != null) {
                        extractDocxBlocks(
                            sdtContent,
                            headingStyles,
                            numberingFormats,
                            docRels,
                            entries,
                            listCounters,
                            outBlocks
                        )
                    }
                }
            }
        }
    }

    private fun extractDocxParagraphAndImages(
        pEl: Element,
        headingStyles: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        val pPr = findFirstChildLocal(pEl, "pPr")
        val jcVal = pPr?.let { findFirstChildLocal(it, "jc") }?.attributeLocalOrNs("val")
        val align = when (jcVal?.lowercase()) {
            "center" -> DocTextAlign.CENTER
            "right", "end" -> DocTextAlign.END
            "both", "distribute" -> DocTextAlign.JUSTIFY
            else -> DocTextAlign.START
        }

        // Extract embedded images inside drawings or pict elements
        for (blip in findElementsByLocalName(pEl, "blip")) {
            val rId = blip.attributeLocalOrNs("embed") ?: blip.attributeLocalOrNs("link")
            val targetPath = rId?.let { docRels[it] }
            val imgBytes = targetPath?.let { entries[it] }
            if (imgBytes != null) {
                outBlocks.add(WordBlock.ImageBlock(bytes = imgBytes, align = align))
            }
        }

        val pStyle = pPr?.let { findFirstChildLocal(it, "pStyle") }?.attributeLocalOrNs("val")
        val outlineLvl = pPr?.let { findFirstChildLocal(it, "outlineLvl") }
            ?.attributeLocalOrNs("val")?.toIntOrNull()

        val headingLevel = pStyle?.let { headingStyles[it] }
            ?: outlineLvl?.takeIf { it in 0..5 }?.plus(1)
            ?: pStyle?.let {
                when {
                    it.equals("Title", ignoreCase = true) -> 1
                    it.equals("Subtitle", ignoreCase = true) -> 2
                    it.startsWith("Heading", ignoreCase = true) -> {
                        it.removePrefix("Heading").toIntOrNull()?.coerceIn(1, 6)
                    }
                    else -> null
                }
            }

        var listMarker: String? = null
        var indentLevel = 0
        val numPr = pPr?.let { findFirstChildLocal(it, "numPr") }
        if (numPr != null) {
            val numId = findFirstChildLocal(numPr, "numId")?.attributeLocalOrNs("val")
            val ilvl = findFirstChildLocal(numPr, "ilvl")?.attributeLocalOrNs("val")?.toIntOrNull() ?: 0
            indentLevel = ilvl.coerceIn(0, 5)
            if (numId != null && numId != "0") {
                val fmt = numberingFormats[numId to ilvl] ?: "bullet"
                listMarker = if (fmt == "bullet" || fmt == "none") {
                    "•"
                } else {
                    val nextNum = (listCounters[numId to ilvl] ?: 0) + 1
                    listCounters[numId to ilvl] = nextNum
                    formatListCounter(nextNum, fmt)
                }
            }
        }

        val pBg = pPr?.let { findFirstChildLocal(it, "shd") }
            ?.attributeLocalOrNs("fill")
            ?.let(::parseWordHexColor)

        val spans = extractDocxRuns(pEl)
        val combinedText = spans.joinToString("") { it.text }
        if (combinedText.isBlank()) return

        if (headingLevel != null) {
            outBlocks.add(WordBlock.Heading(level = headingLevel, spans = spans, align = align))
        } else {
            outBlocks.add(
                WordBlock.Paragraph(
                    spans = spans,
                    listMarker = listMarker,
                    indentLevel = indentLevel,
                    align = align,
                    backgroundColorArgb = pBg
                )
            )
        }
    }

    private fun formatListCounter(value: Int, fmt: String): String {
        return when (fmt) {
            "lowerLetter" -> "${'a' + ((value - 1) % 26)}."
            "upperLetter" -> "${'A' + ((value - 1) % 26)}."
            else -> "$value."
        }
    }

    private fun extractDocxRuns(container: Element): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        fun walk(el: Element) {
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i) as? Element ?: continue
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "r" -> {
                        val rPr = findFirstChildLocal(child, "rPr")
                        val bold = rPr?.let { isWordToggleOn(it, "b") } == true
                        val italic = rPr?.let { isWordToggleOn(it, "i") } == true
                        val underline = rPr?.let {
                            val u = findFirstChildLocal(it, "u")
                            u != null && u.attributeLocalOrNs("val") != "none"
                        } == true
                        val strike = rPr?.let { isWordToggleOn(it, "strike") } == true
                        val fontSizeSp = rPr?.let { findFirstChildLocal(it, "sz") }
                            ?.attributeLocalOrNs("val")?.toFloatOrNull()?.div(2f)?.coerceIn(7f, 72f)
                        val textColor = rPr?.let { findFirstChildLocal(it, "color") }
                            ?.attributeLocalOrNs("val")?.let(::parseWordHexColor)
                        val highlightColor = rPr?.let { findFirstChildLocal(it, "highlight") }
                            ?.attributeLocalOrNs("val")?.let(::parseNamedHighlightColor)
                            ?: rPr?.let { findFirstChildLocal(it, "shd") }
                                ?.attributeLocalOrNs("fill")?.let(::parseWordHexColor)
                        val fontName = rPr?.let { findFirstChildLocal(it, "rFonts") }
                            ?.let { it.attributeLocalOrNs("ascii") ?: it.attributeLocalOrNs("hAnsi") }
                        val fontFamily = classifyFontFamily(fontName)

                        val sb = StringBuilder()
                        val rChildren = child.childNodes
                        for (j in 0 until rChildren.length) {
                            val rc = rChildren.item(j) as? Element ?: continue
                            when (rc.localName ?: rc.nodeName.substringAfter(':')) {
                                "t", "delText" -> sb.append(rc.textContent)
                                "tab" -> sb.append("    ")
                                "br", "cr" -> sb.append("\n")
                            }
                        }
                        if (sb.isNotEmpty()) {
                            spans.add(
                                RichTextSpan(
                                    text = sb.toString(),
                                    bold = bold,
                                    italic = italic,
                                    underline = underline,
                                    strikethrough = strike,
                                    fontSizeSp = fontSizeSp,
                                    textColorArgb = textColor,
                                    highlightColorArgb = highlightColor,
                                    fontFamily = fontFamily
                                )
                            )
                        }
                    }
                    "hyperlink", "ins", "smartTag", "sdt", "sdtContent" -> walk(child)
                }
            }
        }
        walk(container)
        return mergeAdjacentSpans(spans)
    }

    private fun isWordToggleOn(rPr: Element, tagName: String): Boolean {
        val el = findFirstChildLocal(rPr, tagName) ?: return false
        val valAttr = el.attributeLocalOrNs("val")
        return valAttr == null || (valAttr != "0" && !valAttr.equals("false", ignoreCase = true))
    }

    private fun parseDocxTable(
        tblEl: Element,
        headingStyles: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>
    ): WordBlock.Table? {
        val tblGrid = findFirstChildLocal(tblEl, "tblGrid")
        val colWidthsPt = tblGrid?.let { grid ->
            findElementsByLocalName(grid, "gridCol").mapNotNull { col ->
                col.attributeLocalOrNs("w")?.toFloatOrNull()?.div(20f)?.coerceIn(40f, 450f)
            }
        }.orEmpty()

        val rows = mutableListOf<DocTableRow>()
        val children = tblEl.childNodes
        for (i in 0 until children.length) {
            val tr = children.item(i) as? Element ?: continue
            if ((tr.localName ?: tr.nodeName.substringAfter(':')) != "tr") continue
            val rowCells = mutableListOf<DocTableCell>()
            val trChildren = tr.childNodes
            for (j in 0 until trChildren.length) {
                val tc = trChildren.item(j) as? Element ?: continue
                if ((tc.localName ?: tc.nodeName.substringAfter(':')) != "tc") continue
                val tcPr = findFirstChildLocal(tc, "tcPr")
                val bg = tcPr?.let { findFirstChildLocal(it, "shd") }
                    ?.attributeLocalOrNs("fill")?.let(::parseWordHexColor)
                val gridSpan = tcPr?.let { findFirstChildLocal(it, "gridSpan") }
                    ?.attributeLocalOrNs("val")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                val cellBlocks = mutableListOf<WordBlock>()
                val tcChildren = tc.childNodes
                for (k in 0 until tcChildren.length) {
                    val p = tcChildren.item(k) as? Element ?: continue
                    if ((p.localName ?: p.nodeName.substringAfter(':')) == "p") {
                        extractDocxParagraphAndImages(
                            pEl = p,
                            headingStyles = headingStyles,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = cellBlocks
                        )
                    }
                }
                rowCells.add(
                    DocTableCell(
                        blocks = cellBlocks.ifEmpty {
                            listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                        },
                        backgroundColorArgb = bg,
                        borderColorArgb = 0xFFCBD5E1.toInt(),
                        colSpan = gridSpan
                    )
                )
            }
            if (rowCells.isNotEmpty()) {
                rows.add(DocTableRow(rowCells))
            }
        }
        if (rows.isEmpty()) return null
        return WordBlock.Table(rows = rows, columnWidthsPt = colWidthsPt)
    }

    // endregion

    // region XLSX helpers

    private data class XlsxFont(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val fontSizeSp: Float? = null,
        val colorArgb: Int? = null
    )

    private fun parseXlsxStyles(bytes: ByteArray, themeColors: List<Int>): Map<Int, CellStyleInfo> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val root = doc.documentElement

        val fonts = findFirstChildLocal(root, "fonts")?.let { fontsEl ->
            findElementsByLocalName(fontsEl, "font").map { fEl ->
                val bold = findFirstChildLocal(fEl, "b") != null
                val italic = findFirstChildLocal(fEl, "i") != null
                val underline = findFirstChildLocal(fEl, "u") != null
                val sz = findFirstChildLocal(fEl, "sz")?.getAttribute("val")?.toFloatOrNull()?.coerceIn(8f, 48f)
                val color = findFirstChildLocal(fEl, "color")?.let { resolveDrawingOrExcelColor(it, themeColors) }
                XlsxFont(bold = bold, italic = italic, underline = underline, fontSizeSp = sz, colorArgb = color)
            }
        }.orEmpty()

        val fills = findFirstChildLocal(root, "fills")?.let { fillsEl ->
            findElementsByLocalName(fillsEl, "fill").map { fillEl ->
                val patternFill = findFirstChildLocal(fillEl, "patternFill")
                val patternType = patternFill?.getAttribute("patternType").orEmpty()
                if (patternType == "none" || patternType == "gray125" || patternType.isBlank()) {
                    null
                } else {
                    patternFill?.let { findFirstChildLocal(it, "fgColor") }
                        ?.let { resolveDrawingOrExcelColor(it, themeColors) }
                }
            }
        }.orEmpty()

        val borders = findFirstChildLocal(root, "borders")?.let { bordersEl ->
            findElementsByLocalName(bordersEl, "border").map { bEl ->
                val top = hasExcelBorder(bEl, "top", themeColors)
                val bottom = hasExcelBorder(bEl, "bottom", themeColors)
                val left = hasExcelBorder(bEl, "left", themeColors)
                val right = hasExcelBorder(bEl, "right", themeColors)
                listOf(top, bottom, left, right)
            }
        }.orEmpty()

        val cellXfsEl = findFirstChildLocal(root, "cellXfs") ?: return emptyMap()
        val result = mutableMapOf<Int, CellStyleInfo>()
        findElementsByLocalName(cellXfsEl, "xf").forEachIndexed { idx, xf ->
            val fontIdx = xf.getAttribute("fontId").toIntOrNull() ?: -1
            val fillIdx = xf.getAttribute("fillId").toIntOrNull() ?: -1
            val borderIdx = xf.getAttribute("borderId").toIntOrNull() ?: -1
            val alignmentEl = findFirstChildLocal(xf, "alignment")

            val font = fonts.getOrNull(fontIdx)
            val fillBg = fills.getOrNull(fillIdx)
            val borderList = borders.getOrNull(borderIdx)

            val align = when (alignmentEl?.getAttribute("horizontal")?.lowercase()) {
                "center", "centercontinuous" -> DocTextAlign.CENTER
                "right" -> DocTextAlign.END
                "justify" -> DocTextAlign.JUSTIFY
                else -> DocTextAlign.START
            }

            result[idx] = CellStyleInfo(
                backgroundColorArgb = fillBg,
                textColorArgb = font?.colorArgb,
                bold = font?.bold == true,
                italic = font?.italic == true,
                underline = font?.underline == true,
                fontSizeSp = font?.fontSizeSp,
                align = align,
                borderTopArgb = borderList?.getOrNull(0),
                borderBottomArgb = borderList?.getOrNull(1),
                borderLeftArgb = borderList?.getOrNull(2),
                borderRightArgb = borderList?.getOrNull(3)
            )
        }
        return result
    }

    private fun hasExcelBorder(borderEl: Element, side: String, themeColors: List<Int>): Int? {
        val sideEl = findFirstChildLocal(borderEl, side) ?: return null
        val style = sideEl.getAttribute("style")
        if (style.isBlank() || style == "none") return null
        val colorEl = findFirstChildLocal(sideEl, "color")
        return colorEl?.let { resolveDrawingOrExcelColor(it, themeColors) } ?: 0xFF94A3B8.toInt()
    }

    private fun parseXlsxSharedStrings(bytes: ByteArray): List<String> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyList()
        return findElementsByLocalName(doc.documentElement, "si").map { si ->
            findElementsByLocalName(si, "t").joinToString("") { it.textContent }
        }
    }

    private fun parseXlsxSheet(
        name: String,
        bytes: ByteArray,
        sharedStrings: List<String>,
        cellStyles: Map<Int, CellStyleInfo>
    ): SheetData {
        val doc = parseXml(bytes)
        val root = doc.documentElement

        // Column widths
        val colWidthMap = mutableMapOf<Int, Float>()
        for (colEl in findElementsByLocalName(root, "col")) {
            val minC = colEl.getAttribute("min").toIntOrNull()?.minus(1) ?: continue
            val maxC = colEl.getAttribute("max").toIntOrNull()?.minus(1) ?: minC
            val wChars = colEl.getAttribute("width").toFloatOrNull() ?: continue
            val dp = (wChars * 8.2f + 16f).coerceIn(64f, 300f)
            for (c in minC..minOf(maxC, 499)) {
                colWidthMap[c] = dp
            }
        }

        // Merged regions: (startRow, startCol) -> (rowSpan, colSpan)
        val mergeTopLeft = mutableMapOf<Pair<Int, Int>, Pair<Int, Int>>()
        val mergeShadows = mutableSetOf<Pair<Int, Int>>()
        for (mergeEl in findElementsByLocalName(root, "mergeCell")) {
            val ref = mergeEl.getAttribute("ref")
            val parts = ref.split(':')
            if (parts.size == 2) {
                val (c1, r1) = parseCellRef(parts[0], 0, 0)
                val (c2, r2) = parseCellRef(parts[1], c1, r1)
                val startR = minOf(r1, r2)
                val endR = maxOf(r1, r2)
                val startC = minOf(c1, c2)
                val endC = maxOf(c1, c2)
                val rSpan = (endR - startR + 1).coerceAtLeast(1)
                val cSpan = (endC - startC + 1).coerceAtLeast(1)
                if (rSpan > 1 || cSpan > 1) {
                    mergeTopLeft[startR to startC] = rSpan to cSpan
                    for (rr in startR..endR) {
                        for (cc in startC..endC) {
                            if (rr != startR || cc != startC) {
                                mergeShadows.add(rr to cc)
                            }
                        }
                    }
                }
            }
        }

        val rowElements = findElementsByLocalName(root, "row")
        val rowMap = linkedMapOf<Int, MutableMap<Int, CellData>>()
        var maxRow = -1
        var maxCol = -1
        var fallbackRowIdx = 0

        for (rowEl in rowElements) {
            val rAttr = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: fallbackRowIdx
            fallbackRowIdx = rAttr + 1
            if (rAttr > 20_000) continue

            val cellMap = rowMap.getOrPut(rAttr) { mutableMapOf() }
            var fallbackColIdx = 0
            val cellNodes = rowEl.childNodes
            for (i in 0 until cellNodes.length) {
                val cEl = cellNodes.item(i) as? Element ?: continue
                if ((cEl.localName ?: cEl.nodeName.substringAfter(':')) != "c") continue
                val ref = cEl.getAttribute("r")
                val (colIdx, rowIdx) = if (ref.isNotBlank()) {
                    parseCellRef(ref, fallbackColIdx, rAttr)
                } else {
                    fallbackColIdx to rAttr
                }
                fallbackColIdx = colIdx + 1
                if (colIdx > 499) continue

                val type = cEl.getAttribute("t")
                val styleIdx = cEl.getAttribute("s").toIntOrNull()
                val style = styleIdx?.let { cellStyles[it] } ?: CellStyleInfo()
                val vText = findFirstChildLocal(cEl, "v")?.textContent
                val value = when (type) {
                    "s" -> {
                        val idx = vText?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val isEl = findFirstChildLocal(cEl, "is")
                        if (isEl != null) {
                            findElementsByLocalName(isEl, "t").joinToString("") { it.textContent }
                        } else ""
                    }
                    "b" -> if (vText == "1" || vText.equals("true", true)) "TRUE" else "FALSE"
                    "str", "e" -> vText.orEmpty()
                    else -> vText ?: ""
                }

                val span = mergeTopLeft[rowIdx to colIdx]
                val isShadow = (rowIdx to colIdx) in mergeShadows
                if (value.isNotEmpty() || style != CellStyleInfo() || span != null) {
                    val targetRowMap = if (rowIdx == rAttr) cellMap else rowMap.getOrPut(rowIdx) { mutableMapOf() }
                    targetRowMap[colIdx] = CellData(
                        value = value,
                        style = style,
                        colSpan = span?.second ?: 1,
                        rowSpan = span?.first ?: 1,
                        isMergedShadow = isShadow
                    )
                    if (rowIdx > maxRow) maxRow = rowIdx
                    if (colIdx > maxCol) maxCol = colIdx
                }
            }
        }

        if (maxRow < 0 || maxCol < 0) {
            return SheetData(name = name, rows = emptyList(), columnCount = 0)
        }

        val colCount = maxCol + 1
        val rows = (0..maxRow).map { rIdx ->
            val cells = rowMap[rIdx]
            List(colCount) { cIdx ->
                cells?.get(cIdx) ?: CellData(
                    value = "",
                    isMergedShadow = (rIdx to cIdx) in mergeShadows
                )
            }
        }

        val colWidths = List(colCount) { cIdx ->
            colWidthMap[cIdx] ?: run {
                var maxLen = 6
                for (r in 0 until minOf(rows.size, 40)) {
                    val len = rows[r][cIdx].value.length
                    if (len > maxLen) maxLen = len
                }
                (maxLen * 8.2f + 24f).coerceIn(88f, 250f)
            }
        }

        return SheetData(
            name = name,
            rows = rows,
            columnCount = colCount,
            columnWidthsDp = colWidths
        )
    }

    private fun parseCellRef(ref: String, fallbackCol: Int, fallbackRow: Int): Pair<Int, Int> {
        var col = 0
        var row = 0
        var sawLetter = false
        var sawDigit = false
        for (ch in ref) {
            when {
                ch in 'A'..'Z' -> {
                    sawLetter = true
                    col = col * 26 + (ch - 'A' + 1)
                }
                ch in 'a'..'z' -> {
                    sawLetter = true
                    col = col * 26 + (ch - 'a' + 1)
                }
                ch in '0'..'9' -> {
                    sawDigit = true
                    row = row * 10 + (ch - '0')
                }
            }
        }
        val finalCol = if (sawLetter) (col - 1).coerceAtLeast(0) else fallbackCol
        val finalRow = if (sawDigit) (row - 1).coerceAtLeast(0) else fallbackRow
        return finalCol to finalRow
    }

    // endregion

    // region PPTX helpers

    private fun parseSlideBackground(bytes: ByteArray, themeColors: List<Int>): Int? {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return null
        val bg = findElementsByLocalName(doc.documentElement, "bg").firstOrNull() ?: return null
        val bgPr = findFirstChildLocal(bg, "bgPr") ?: bg
        val solidFill = findFirstChildLocal(bgPr, "solidFill") ?: return null
        return extractDrawingSolidColor(solidFill, themeColors)
    }

    private fun parsePptxSlide(
        slideNumber: Int,
        slideBytes: ByteArray,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeColors: List<Int>,
        slideCx: Long,
        slideCy: Long,
        slideWidthPt: Float,
        slideHeightPt: Float,
        fallbackBgColor: Int?,
        notes: String?
    ): SlideData {
        val doc = parseXml(slideBytes)
        val slideBg = parseSlideBackground(slideBytes, themeColors) ?: fallbackBgColor
        val elements = mutableListOf<SlideElement>()

        val spTree = findElementsByLocalName(doc.documentElement, "spTree").firstOrNull()
        if (spTree != null) {
            extractSpTreeElements(
                spTree = spTree,
                slideRels = slideRels,
                entries = entries,
                themeColors = themeColors,
                slideCx = slideCx,
                slideCy = slideCy,
                outElements = elements
            )
        }

        return SlideData(
            slideNumber = slideNumber,
            widthPt = slideWidthPt,
            heightPt = slideHeightPt,
            backgroundColorArgb = slideBg,
            elements = elements,
            notes = notes?.takeIf { it.isNotBlank() }
        )
    }

    private fun extractSpTreeElements(
        spTree: Element,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeColors: List<Int>,
        slideCx: Long,
        slideCy: Long,
        outElements: MutableList<SlideElement>
    ) {
        val children = spTree.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "grpSp" -> extractSpTreeElements(child, slideRels, entries, themeColors, slideCx, slideCy, outElements)
                "sp" -> {
                    val spPr = findFirstChildLocal(child, "spPr")
                    val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy) }
                    val shapeFill = spPr?.let { findFirstChildLocal(it, "solidFill") }
                        ?.let { extractDrawingSolidColor(it, themeColors) }
                    val borderColor = spPr?.let { findFirstChildLocal(it, "ln") }
                        ?.let { findFirstChildLocal(it, "solidFill") }
                        ?.let { extractDrawingSolidColor(it, themeColors) }

                    val phType = findFirstChildLocal(child, "nvSpPr")
                        ?.let { findFirstChildLocal(it, "nvPr") }
                        ?.let { findFirstChildLocal(it, "ph") }
                        ?.getAttribute("type")
                        .orEmpty()
                    val isTitle = phType == "title" || phType == "ctrTitle"

                    val txBody = findFirstChildLocal(child, "txBody") ?: continue
                    val paragraphs = mutableListOf<SlideParagraph>()
                    for (p in findElementsByLocalName(txBody, "p")) {
                        val spans = extractDrawingRuns(p, themeColors, defaultFontSize = if (isTitle) 26f else null)
                        val combined = spans.joinToString("") { it.text }
                        if (combined.isBlank()) continue
                        val pPr = findFirstChildLocal(p, "pPr")
                        val level = pPr?.getAttribute("lvl")?.toIntOrNull()?.coerceIn(0, 5) ?: 0
                        val hasBuNone = pPr?.let { findFirstChildLocal(it, "buNone") } != null
                        val hasBuChar = pPr?.let { findFirstChildLocal(it, "buChar") }
                        val isBullet = !isTitle && !hasBuNone && (hasBuChar != null || phType == "body")
                        val bulletChar = hasBuChar?.getAttribute("char")?.takeIf { it.isNotBlank() } ?: "•"
                        val align = when (pPr?.getAttribute("algn")?.lowercase()) {
                            "ctr" -> DocTextAlign.CENTER
                            "r" -> DocTextAlign.END
                            "just" -> DocTextAlign.JUSTIFY
                            else -> if (phType == "ctrTitle") DocTextAlign.CENTER else DocTextAlign.START
                        }
                        paragraphs.add(
                            SlideParagraph(
                                spans = spans,
                                align = align,
                                indentLevel = level,
                                isBullet = isBullet,
                                bulletChar = bulletChar
                            )
                        )
                    }

                    if (paragraphs.isNotEmpty() || shapeFill != null) {
                        outElements.add(
                            SlideElement.TextShape(
                                xRatio = bounds?.getOrNull(0),
                                yRatio = bounds?.getOrNull(1),
                                wRatio = bounds?.getOrNull(2),
                                hRatio = bounds?.getOrNull(3),
                                backgroundColorArgb = shapeFill,
                                borderColorArgb = borderColor,
                                paragraphs = paragraphs
                            )
                        )
                    }
                }
                "pic" -> {
                    val spPr = findFirstChildLocal(child, "spPr")
                    val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy) }
                    val blip = findElementsByLocalName(child, "blip").firstOrNull()
                    val rId = blip?.attributeLocalOrNs("embed") ?: blip?.attributeLocalOrNs("link")
                    val targetPath = rId?.let { slideRels[it] }
                    val imgBytes = targetPath?.let { entries[it] }
                    if (imgBytes != null) {
                        outElements.add(
                            SlideElement.ImageElement(
                                xRatio = bounds?.getOrNull(0),
                                yRatio = bounds?.getOrNull(1),
                                wRatio = bounds?.getOrNull(2),
                                hRatio = bounds?.getOrNull(3),
                                bytes = imgBytes
                            )
                        )
                    }
                }
                "graphicFrame" -> {
                    val xfrmParent = findFirstChildLocal(child, "xfrm")?.let { extractDirectXfrmBounds(it, slideCx, slideCy) }
                    for (tbl in findElementsByLocalName(child, "tbl")) {
                        val rows = parseDrawingTable(tbl, themeColors)
                        if (rows.isNotEmpty()) {
                            outElements.add(
                                SlideElement.TableElement(
                                    xRatio = xfrmParent?.getOrNull(0),
                                    yRatio = xfrmParent?.getOrNull(1),
                                    wRatio = xfrmParent?.getOrNull(2),
                                    hRatio = xfrmParent?.getOrNull(3),
                                    rows = rows
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun extractXfrmBounds(spPr: Element, slideCx: Long, slideCy: Long): FloatArray? {
        val xfrm = findFirstChildLocal(spPr, "xfrm") ?: return null
        return extractDirectXfrmBounds(xfrm, slideCx, slideCy)
    }

    private fun extractDirectXfrmBounds(xfrm: Element, slideCx: Long, slideCy: Long): FloatArray? {
        val off = findFirstChildLocal(xfrm, "off") ?: return null
        val ext = findFirstChildLocal(xfrm, "ext") ?: return null
        val x = off.getAttribute("x").toFloatOrNull() ?: return null
        val y = off.getAttribute("y").toFloatOrNull() ?: return null
        val w = ext.getAttribute("cx").toFloatOrNull() ?: return null
        val h = ext.getAttribute("cy").toFloatOrNull() ?: return null
        if (slideCx <= 0 || slideCy <= 0) return null
        return floatArrayOf(
            (x / slideCx).coerceIn(0f, 0.98f),
            (y / slideCy).coerceIn(0f, 0.98f),
            (w / slideCx).coerceIn(0.04f, 1f),
            (h / slideCy).coerceIn(0.04f, 1f)
        )
    }

    private fun parsePptxNotes(notesBytes: ByteArray): String? {
        val doc = runCatching { parseXml(notesBytes) }.getOrNull() ?: return null
        val paragraphs = mutableListOf<String>()
        for (sp in findElementsByLocalName(doc.documentElement, "sp")) {
            val phType = findFirstChildLocal(sp, "nvSpPr")
                ?.let { findFirstChildLocal(it, "nvPr") }
                ?.let { findFirstChildLocal(it, "ph") }
                ?.getAttribute("type")
                .orEmpty()
            if (phType == "sldNum") continue
            val txBody = findFirstChildLocal(sp, "txBody") ?: continue
            for (p in findElementsByLocalName(txBody, "p")) {
                val text = extractDrawingRuns(p, emptyList()).joinToString("") { it.text }.trim()
                if (text.isNotEmpty()) paragraphs.add(text)
            }
        }
        return paragraphs.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private fun extractDrawingRuns(
        pEl: Element,
        themeColors: List<Int>,
        defaultFontSize: Float? = null
    ): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        val children = pEl.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "r" -> {
                    val rPr = findFirstChildLocal(child, "rPr")
                    val bold = rPr?.getAttribute("b") == "1" || rPr?.getAttribute("b").equals("true", true)
                    val italic = rPr?.getAttribute("i") == "1" || rPr?.getAttribute("i").equals("true", true)
                    val uAttr = rPr?.getAttribute("u").orEmpty()
                    val underline = uAttr.isNotEmpty() && uAttr != "none"
                    val strikeAttr = rPr?.getAttribute("strike").orEmpty()
                    val strike = strikeAttr.isNotEmpty() && strikeAttr != "noStrike"
                    val szPt = rPr?.getAttribute("sz")?.toFloatOrNull()?.div(100f)?.coerceIn(8f, 72f)
                        ?: defaultFontSize
                    val color = rPr?.let { findFirstChildLocal(it, "solidFill") }
                        ?.let { extractDrawingSolidColor(it, themeColors) }
                    val highlight = rPr?.let { findFirstChildLocal(it, "highlight") }
                        ?.let { extractDrawingSolidColor(it, themeColors) }
                    val latinFont = rPr?.let { findFirstChildLocal(it, "latin") }?.getAttribute("typeface")

                    val text = findFirstChildLocal(child, "t")?.textContent.orEmpty()
                    if (text.isNotEmpty()) {
                        spans.add(
                            RichTextSpan(
                                text = text,
                                bold = bold,
                                italic = italic,
                                underline = underline,
                                strikethrough = strike,
                                fontSizeSp = szPt,
                                textColorArgb = color,
                                highlightColorArgb = highlight,
                                fontFamily = classifyFontFamily(latinFont)
                            )
                        )
                    }
                }
                "br" -> spans.add(RichTextSpan(text = "\n"))
                "fld" -> {
                    val text = findFirstChildLocal(child, "t")?.textContent.orEmpty()
                    if (text.isNotEmpty()) spans.add(RichTextSpan(text = text))
                }
            }
        }
        return mergeAdjacentSpans(spans)
    }

    private fun parseDrawingTable(tblEl: Element, themeColors: List<Int>): List<DocTableRow> {
        val rows = mutableListOf<DocTableRow>()
        for (tr in findElementsByLocalName(tblEl, "tr")) {
            val cells = mutableListOf<DocTableCell>()
            for (tc in findElementsByLocalName(tr, "tc")) {
                val tcPr = findFirstChildLocal(tc, "tcPr")
                val bg = tcPr?.let { findFirstChildLocal(it, "solidFill") }
                    ?.let { extractDrawingSolidColor(it, themeColors) }
                val cellBlocks = findElementsByLocalName(tc, "p").mapNotNull { p ->
                    val spans = extractDrawingRuns(p, themeColors)
                    if (spans.isEmpty()) null
                    else WordBlock.Paragraph(spans = spans, spacingAfterDp = 2f)
                }
                cells.add(
                    DocTableCell(
                        blocks = cellBlocks.ifEmpty {
                            listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                        },
                        backgroundColorArgb = bg,
                        borderColorArgb = 0xFFCBD5E1.toInt()
                    )
                )
            }
            if (cells.isNotEmpty()) rows.add(DocTableRow(cells))
        }
        return rows
    }

    // endregion

    // region Color & Theme utilities

    private fun parseThemeColors(bytes: ByteArray): List<Int> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyList()
        val clrScheme = findElementsByLocalName(doc.documentElement, "clrScheme").firstOrNull()
            ?: return emptyList()
        val orderedTags = listOf(
            "lt1", "dk1", "lt2", "dk2",
            "accent1", "accent2", "accent3", "accent4", "accent5", "accent6",
            "hlink", "folHlink"
        )
        return orderedTags.map { tag ->
            val el = findFirstChildLocal(clrScheme, tag)
            val srgb = el?.let { findFirstChildLocal(it, "srgbClr") }?.getAttribute("val")
            val sysClr = el?.let { findFirstChildLocal(it, "sysClr") }?.getAttribute("lastClr")
            parseRgbHex(srgb ?: sysClr) ?: when (tag) {
                "lt1" -> 0xFFFFFFFF.toInt()
                "dk1" -> 0xFF000000.toInt()
                else -> 0xFF3F51B5.toInt()
            }
        }
    }

    private fun resolveDrawingOrExcelColor(colorEl: Element, themeColors: List<Int>): Int? {
        val rgb = colorEl.getAttribute("rgb")
        if (rgb.isNotBlank()) {
            return parseArgbOrRgbHex(rgb)
        }
        val themeIdx = colorEl.getAttribute("theme").toIntOrNull()
        if (themeIdx != null) {
            val base = themeColors.getOrElse(themeIdx) {
                when (themeIdx) {
                    0 -> 0xFFFFFFFF.toInt()
                    1 -> 0xFF000000.toInt()
                    else -> return null
                }
            }
            val tint = colorEl.getAttribute("tint").toDoubleOrNull() ?: 0.0
            return applyColorTint(base, tint)
        }
        return null
    }

    private fun extractDrawingSolidColor(solidFillEl: Element, themeColors: List<Int>): Int? {
        findFirstChildLocal(solidFillEl, "srgbClr")?.let { srgb ->
            val base = parseRgbHex(srgb.getAttribute("val")) ?: return null
            val alpha = findFirstChildLocal(srgb, "alpha")?.getAttribute("val")?.toIntOrNull()
            return if (alpha != null) {
                val aByte = ((alpha / 100_000f) * 255f).roundToInt().coerceIn(0, 255)
                (aByte shl 24) or (base and 0x00FFFFFF)
            } else base
        }
        findFirstChildLocal(solidFillEl, "schemeClr")?.let { scheme ->
            val valName = scheme.getAttribute("val")
            val idx = when (valName) {
                "lt1", "bg1" -> 0
                "dk1", "tx1" -> 1
                "lt2", "bg2" -> 2
                "dk2", "tx2" -> 3
                "accent1" -> 4
                "accent2" -> 5
                "accent3" -> 6
                "accent4" -> 7
                "accent5" -> 8
                "accent6" -> 9
                else -> -1
            }
            val base = if (idx >= 0) themeColors.getOrNull(idx) else null
            return base?.let {
                val lumMod = findFirstChildLocal(scheme, "lumMod")?.getAttribute("val")?.toDoubleOrNull()
                val lumOff = findFirstChildLocal(scheme, "lumOff")?.getAttribute("val")?.toDoubleOrNull()
                if (lumMod != null || lumOff != null) {
                    val tint = ((lumOff ?: 0.0) / 100_000.0).coerceIn(-0.8, 0.8)
                    applyColorTint(it, tint)
                } else it
            }
        }
        return null
    }

    private fun applyColorTint(argb: Int, tint: Double): Int {
        if (tint == 0.0) return argb
        val a = (argb ushr 24) and 0xFF
        var r = (argb ushr 16) and 0xFF
        var g = (argb ushr 8) and 0xFF
        var b = argb and 0xFF
        if (tint > 0.0) {
            r = (r + (255 - r) * tint).roundToInt().coerceIn(0, 255)
            g = (g + (255 - g) * tint).roundToInt().coerceIn(0, 255)
            b = (b + (255 - b) * tint).roundToInt().coerceIn(0, 255)
        } else {
            val f = 1.0 + tint
            r = (r * f).roundToInt().coerceIn(0, 255)
            g = (g * f).roundToInt().coerceIn(0, 255)
            b = (b * f).roundToInt().coerceIn(0, 255)
        }
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun parseWordHexColor(value: String?): Int? {
        if (value.isNullOrBlank() || value.equals("auto", ignoreCase = true)) return null
        return parseRgbHex(value)
    }

    private fun parseRgbHex(hex: String?): Int? {
        val clean = hex?.trim()?.removePrefix("#") ?: return null
        if (clean.length != 6) return null
        return runCatching { (0xFF shl 24) or clean.toInt(16) }.getOrNull()
    }

    private fun parseArgbOrRgbHex(hex: String?): Int? {
        val clean = hex?.trim()?.removePrefix("#") ?: return null
        return when (clean.length) {
            6 -> runCatching { (0xFF shl 24) or clean.toInt(16) }.getOrNull()
            8 -> runCatching { clean.toLong(16).toInt() }.getOrNull()
            else -> null
        }
    }

    private fun parseNamedHighlightColor(name: String): Int? {
        return when (name.lowercase()) {
            "yellow" -> 0xFFFEF08A.toInt()
            "green" -> 0xFFBBF7D0.toInt()
            "cyan" -> 0xFFA5F3FC.toInt()
            "magenta" -> 0xFFF5D0FE.toInt()
            "blue" -> 0xFFBFDBFE.toInt()
            "red" -> 0xFFFECACA.toInt()
            "lightgray", "lightGray" -> 0xFFE5E7EB.toInt()
            else -> null
        }
    }

    private fun classifyFontFamily(fontName: String?): DocFontFamily {
        val f = fontName?.lowercase().orEmpty()
        return when {
            f.contains("mono") || f.contains("courier") || f.contains("consolas") || f.contains("code") ->
                DocFontFamily.MONOSPACE
            f.contains("times") || f.contains("georgia") || f.contains("garamond") || f.contains("serif") || f.contains("cambria") ->
                DocFontFamily.SERIF
            f.isNotBlank() -> DocFontFamily.SANS_SERIF
            else -> DocFontFamily.DEFAULT
        }
    }

    // endregion

    // region XML utilities

    private fun parseRelationships(bytes: ByteArray, baseDir: String): Map<String, String> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        for (rel in findElementsByLocalName(doc.documentElement, "Relationship")) {
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = resolveZipRelativePath(baseDir, target)
            }
        }
        return map
    }

    private fun resolveZipRelativePath(baseDir: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val combined = "$baseDir/$target".split('/')
        val stack = ArrayDeque<String>()
        for (part in combined) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    private fun findFirstChildLocal(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                val name = el.localName ?: el.nodeName.substringAfter(':')
                if (name == localName) return el
            }
        }
        return null
    }

    private fun findElementsByLocalName(root: Element, localName: String): List<Element> {
        val result = mutableListOf<Element>()
        fun traverse(el: Element) {
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val childEl = child as Element
                    val name = childEl.localName ?: childEl.nodeName.substringAfter(':')
                    if (name == localName) result.add(childEl)
                    traverse(childEl)
                }
            }
        }
        traverse(root)
        return result
    }

    private fun Element.attributeLocalOrNs(localName: String): String? {
        val direct = getAttribute(localName)
        if (direct.isNotEmpty()) return direct
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val attrLocal = attr.localName ?: attr.nodeName.substringAfter(':')
            if (attrLocal == localName) return attr.nodeValue
        }
        return null
    }

    private fun mergeAdjacentSpans(spans: List<RichTextSpan>): List<RichTextSpan> {
        if (spans.size <= 1) return spans
        val merged = mutableListOf<RichTextSpan>()
        for (span in spans) {
            val prev = merged.lastOrNull()
            if (prev != null &&
                prev.bold == span.bold &&
                prev.italic == span.italic &&
                prev.underline == span.underline &&
                prev.strikethrough == span.strikethrough &&
                prev.fontSizeSp == span.fontSizeSp &&
                prev.textColorArgb == span.textColorArgb &&
                prev.highlightColorArgb == span.highlightColorArgb &&
                prev.fontFamily == span.fontFamily
            ) {
                merged[merged.lastIndex] = prev.copy(text = prev.text + span.text)
            } else {
                merged.add(span)
            }
        }
        return merged
    }

    private fun extractTrailingNumber(path: String): Int {
        val digits = path.substringAfterLast('/').filter { it.isDigit() }
        return digits.toIntOrNull() ?: Int.MAX_VALUE
    }

    // endregion
}
