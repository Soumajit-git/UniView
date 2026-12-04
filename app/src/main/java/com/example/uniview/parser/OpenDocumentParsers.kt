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

object OpenDocumentParsers {

    private const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024

    private data class OdfStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        val fontSizeSp: Float? = null,
        val textColorArgb: Int? = null,
        val bgColorArgb: Int? = null,
        val borderColorArgb: Int? = null,
        val align: DocTextAlign = DocTextAlign.START,
        val fontFamily: DocFontFamily = DocFontFamily.DEFAULT,
        val colWidthDp: Float? = null
    )

    fun parseOdt(inputStream: InputStream): RenderedDocument.Word {
        val entries = readZipEntries(inputStream)
        checkEncryption(entries)

        val contentBytes = entries["content.xml"]
            ?: throw CorruptedDocumentException("Invalid ODT file: missing content.xml")

        val styles = mutableMapOf<String, OdfStyle>()
        entries["styles.xml"]?.let { styles.putAll(parseOdfStyles(it)) }
        styles.putAll(parseOdfStyles(contentBytes))

        val doc = parseXml(contentBytes)
        val textRoot = findElementsByLocalName(doc.documentElement, "text").firstOrNull()
            ?: throw CorruptedDocumentException("Invalid ODT structure: missing office:text")

        val blocks = mutableListOf<WordBlock>()
        extractOdtChildren(textRoot, styles, entries, indentLevel = 0, outBlocks = blocks)
        return RenderedDocument.Word(blocks = blocks)
    }

    fun parseOds(inputStream: InputStream): RenderedDocument.Spreadsheet {
        val entries = readZipEntries(inputStream)
        checkEncryption(entries)

        val contentBytes = entries["content.xml"]
            ?: throw CorruptedDocumentException("Invalid ODS file: missing content.xml")

        val styles = mutableMapOf<String, OdfStyle>()
        entries["styles.xml"]?.let { styles.putAll(parseOdfStyles(it)) }
        styles.putAll(parseOdfStyles(contentBytes))

        val doc = parseXml(contentBytes)
        val tables = findElementsByLocalName(doc.documentElement, "table")
        val sheets = mutableListOf<SheetData>()

        tables.forEachIndexed { sheetIdx, tableEl ->
            val sheetName = tableEl.attributeLocal("name")?.takeIf { it.isNotBlank() }
                ?: "Sheet ${sheetIdx + 1}"

            val colWidths = mutableListOf<Float>()
            for (colEl in directChildrenLocal(tableEl, "table-column")) {
                val repeated = colEl.attributeLocal("number-columns-repeated")?.toIntOrNull()?.coerceIn(1, 200) ?: 1
                val styleName = colEl.attributeLocal("style-name")
                val w = styleName?.let { styles[it]?.colWidthDp } ?: 110f
                repeat(repeated) {
                    if (colWidths.size < 300) colWidths.add(w)
                }
            }

            val parsedRows = mutableListOf<MutableList<CellData>>()
            var maxCol = 0

            for (rowEl in directChildrenLocal(tableEl, "table-row")) {
                if (parsedRows.size >= 10_000) break
                val rowRepeat = rowEl.attributeLocal("number-rows-repeated")?.toIntOrNull()?.coerceIn(1, 500) ?: 1
                val rowCells = mutableListOf<CellData>()

                for (child in directElementChildren(rowEl)) {
                    val local = child.localNameOrTag()
                    if (local != "table-cell" && local != "covered-table-cell") continue
                    val colRepeat = child.attributeLocal("number-columns-repeated")?.toIntOrNull()?.coerceIn(1, 200) ?: 1
                    val colSpan = child.attributeLocal("number-columns-spanned")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val rowSpan = child.attributeLocal("number-rows-spanned")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                    val styleName = child.attributeLocal("style-name")
                    val st = styleName?.let { styles[it] } ?: OdfStyle()
                    val cellText = directChildrenLocal(child, "p")
                        .joinToString("\n") { it.textContent.orEmpty() }
                        .trim()

                    val cellStyle = CellStyleInfo(
                        backgroundColorArgb = st.bgColorArgb,
                        textColorArgb = st.textColorArgb,
                        bold = st.bold,
                        italic = st.italic,
                        underline = st.underline,
                        fontSizeSp = st.fontSizeSp,
                        align = st.align,
                        borderTopArgb = st.borderColorArgb,
                        borderBottomArgb = st.borderColorArgb,
                        borderLeftArgb = st.borderColorArgb,
                        borderRightArgb = st.borderColorArgb
                    )

                    val isCovered = local == "covered-table-cell"
                    // Avoid expanding massive empty trailing repeated cells
                    val effectiveRepeat = if (cellText.isEmpty() && st.bgColorArgb == null && colRepeat > 20) 1 else colRepeat
                    repeat(effectiveRepeat) {
                        if (rowCells.size < 300) {
                            rowCells.add(
                                CellData(
                                    value = cellText,
                                    style = cellStyle,
                                    colSpan = colSpan,
                                    rowSpan = rowSpan,
                                    isMergedShadow = isCovered
                                )
                            )
                        }
                    }
                }

                // Trim completely empty trailing cells
                while (rowCells.isNotEmpty() && rowCells.last().value.isEmpty() && rowCells.last().style.backgroundColorArgb == null) {
                    rowCells.removeAt(rowCells.lastIndex)
                }

                if (rowCells.isNotEmpty() || rowRepeat < 20) {
                    val effectiveRowRepeat = if (rowCells.isEmpty()) rowRepeat.coerceAtMost(5) else rowRepeat.coerceAtMost(100)
                    repeat(effectiveRowRepeat) {
                        if (parsedRows.size < 10_000) {
                            parsedRows.add(rowCells.toMutableList())
                        }
                    }
                    if (rowCells.size > maxCol) maxCol = rowCells.size
                }
            }

            // Trim trailing empty rows
            while (parsedRows.isNotEmpty() && parsedRows.last().isEmpty()) {
                parsedRows.removeAt(parsedRows.lastIndex)
            }

            val finalCols = maxCol.coerceAtLeast(if (parsedRows.isEmpty()) 0 else 1)
            val normalizedRows = if (finalCols > 0) {
                parsedRows.map { r ->
                    List(finalCols) { idx -> r.getOrElse(idx) { CellData("") } }
                }
            } else emptyList()

            val normalizedWidths = List(finalCols) { idx ->
                colWidths.getOrElse(idx) { 110f }.coerceIn(64f, 260f)
            }

            sheets.add(
                SheetData(
                    name = sheetName,
                    rows = normalizedRows,
                    columnCount = finalCols,
                    columnWidthsDp = normalizedWidths
                )
            )
        }

        if (sheets.isEmpty()) {
            throw CorruptedDocumentException("No spreadsheets found in ODS file.")
        }
        return RenderedDocument.Spreadsheet(sheets = sheets)
    }

    fun parseOdp(inputStream: InputStream): RenderedDocument.Presentation {
        val entries = readZipEntries(inputStream)
        checkEncryption(entries)

        val contentBytes = entries["content.xml"]
            ?: throw CorruptedDocumentException("Invalid ODP file: missing content.xml")

        val styles = mutableMapOf<String, OdfStyle>()
        val stylesDoc = entries["styles.xml"]?.let { bytes ->
            styles.putAll(parseOdfStyles(bytes))
            runCatching { parseXml(bytes) }.getOrNull()
        }
        styles.putAll(parseOdfStyles(contentBytes))

        // Extract actual page dimensions from styles.xml <style:page-layout-properties>
        var pageWidthCm = 28f
        var pageHeightCm = 15.75f
        if (stylesDoc != null) {
            val layoutProps = findElementsByLocalName(stylesDoc.documentElement, "page-layout-properties").firstOrNull()
            val wCm = layoutProps?.attributeLocal("page-width")?.let(::parseCmOrPt)
            val hCm = layoutProps?.attributeLocal("page-height")?.let(::parseCmOrPt)
            if (wCm != null && wCm > 5f && hCm != null && hCm > 5f) {
                pageWidthCm = wCm
                pageHeightCm = hCm
            }
        }
        val pageWidthPt = (pageWidthCm * 28.3465f).coerceIn(360f, 1600f)
        val pageHeightPt = (pageHeightCm * 28.3465f).coerceIn(270f, 1200f)

        val masterPages = mutableMapOf<String, Element>()
        if (stylesDoc != null) {
            for (mp in findElementsByLocalName(stylesDoc.documentElement, "master-page")) {
                val mpName = mp.attributeLocal("name") ?: continue
                masterPages[mpName] = mp
            }
        }

        val doc = parseXml(contentBytes)
        val pages = findElementsByLocalName(doc.documentElement, "page")
        val isTemplatePreview = pages.isEmpty() && masterPages.isNotEmpty()
        if (pages.isEmpty() && masterPages.isEmpty()) {
            throw CorruptedDocumentException("No slides found in ODP file.")
        }

        fun extractOdpElements(
            container: Element,
            outElements: MutableList<SlideElement>,
            skipPlaceholders: Boolean
        ) {
            for (child in directElementChildren(container)) {
                when (child.localNameOrTag()) {
                    "g" -> extractOdpElements(child, outElements, skipPlaceholders)
                    "frame", "custom-shape", "rect", "ellipse" -> {
                        val isPlaceholder = child.attributeLocal("placeholder") == "true" ||
                            child.attributeLocal("class") != null
                        if (skipPlaceholders && isPlaceholder) continue

                        val x = parseCmOrPt(child.attributeLocal("x"))?.div(pageWidthCm)?.coerceIn(0f, 0.98f)
                        val y = parseCmOrPt(child.attributeLocal("y"))?.div(pageHeightCm)?.coerceIn(0f, 0.98f)
                        val w = parseCmOrPt(child.attributeLocal("width"))?.div(pageWidthCm)?.coerceIn(0.02f, 1f)
                        val h = parseCmOrPt(child.attributeLocal("height"))?.div(pageHeightCm)?.coerceIn(0.02f, 1f)
                        val frameStyle = child.attributeLocal("style-name")?.let { styles[it] }

                        val textBox = findFirstChildLocal(child, "text-box")
                        val imageEl = findFirstChildLocal(child, "image")
                        val tableEl = findFirstChildLocal(child, "table")

                        when {
                            imageEl != null -> {
                                val href = imageEl.attributeLocal("href")?.trimStart('/')
                                val imgBytes = href?.let { entries[it] }
                                if (imgBytes != null) {
                                    outElements.add(
                                        SlideElement.ImageElement(
                                            xRatio = x,
                                            yRatio = y,
                                            wRatio = w,
                                            hRatio = h,
                                            bytes = imgBytes
                                        )
                                    )
                                }
                            }
                            tableEl != null -> {
                                val rows = parseOdfTableRows(tableEl, styles)
                                if (rows.isNotEmpty()) {
                                    outElements.add(
                                        SlideElement.TableElement(
                                            xRatio = x,
                                            yRatio = y,
                                            wRatio = w,
                                            hRatio = h,
                                            rows = rows
                                        )
                                    )
                                }
                            }
                            else -> {
                                val textContainer = textBox ?: child
                                val paragraphs = mutableListOf<SlideParagraph>()
                                for (txtEl in findElementsByLocalNames(textContainer, setOf("p", "h"))) {
                                    val isHeading = txtEl.localNameOrTag() == "h"
                                    val pStyle = txtEl.attributeLocal("style-name")?.let { styles[it] } ?: OdfStyle()
                                    val effStyle = if (isHeading) pStyle.copy(bold = true) else pStyle
                                    val spans = extractOdfSpans(txtEl, effStyle, styles)
                                    if (spans.any { it.text.isNotBlank() }) {
                                        paragraphs.add(
                                            SlideParagraph(
                                                spans = spans,
                                                align = effStyle.align,
                                                isBullet = txtEl.parentNode?.localNameOrTag() == "list-item"
                                            )
                                        )
                                    }
                                }
                                if (paragraphs.isNotEmpty() || frameStyle?.bgColorArgb != null || frameStyle?.borderColorArgb != null) {
                                    outElements.add(
                                        SlideElement.TextShape(
                                            xRatio = x,
                                            yRatio = y,
                                            wRatio = w,
                                            hRatio = h,
                                            backgroundColorArgb = frameStyle?.bgColorArgb,
                                            borderColorArgb = frameStyle?.borderColorArgb,
                                            isOval = child.localNameOrTag() == "ellipse",
                                            paragraphs = paragraphs
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val slides = if (isTemplatePreview) {
            masterPages.values.mapIndexed { idx, masterEl ->
                val masterStyle = masterEl.attributeLocal("style-name")?.let { styles[it] }
                val elements = mutableListOf<SlideElement>()
                extractOdpElements(masterEl, elements, skipPlaceholders = false)
                SlideData(
                    slideNumber = idx + 1,
                    widthPt = pageWidthPt,
                    heightPt = pageHeightPt,
                    backgroundColorArgb = masterStyle?.bgColorArgb,
                    elements = elements,
                    notes = masterEl.attributeLocal("name")?.let { "Template Master: $it" }
                )
            }
        } else {
            pages.mapIndexed { idx, pageEl ->
                val pageStyle = pageEl.attributeLocal("style-name")?.let { styles[it] }
                val masterPage = pageEl.attributeLocal("master-page-name")?.let { masterPages[it] }
                val masterStyle = masterPage?.attributeLocal("style-name")?.let { styles[it] }

                val elements = mutableListOf<SlideElement>()
                if (masterPage != null) {
                    extractOdpElements(masterPage, elements, skipPlaceholders = true)
                }
                extractOdpElements(pageEl, elements, skipPlaceholders = false)

                val notesEl = findFirstChildLocal(pageEl, "notes")
                val notesText = notesEl?.let { n ->
                    findElementsByLocalName(n, "p")
                        .mapNotNull { it.textContent?.trim()?.takeIf { t -> t.isNotEmpty() } }
                        .joinToString("\n")
                        .takeIf { it.isNotBlank() }
                }

                SlideData(
                    slideNumber = idx + 1,
                    widthPt = pageWidthPt,
                    heightPt = pageHeightPt,
                    backgroundColorArgb = pageStyle?.bgColorArgb ?: masterStyle?.bgColorArgb,
                    elements = elements,
                    notes = notesText
                )
            }
        }

        return RenderedDocument.Presentation(slides = slides)
    }

    private fun extractOdtChildren(
        container: Element,
        styles: Map<String, OdfStyle>,
        entries: Map<String, ByteArray>,
        indentLevel: Int,
        outBlocks: MutableList<WordBlock>,
        listPrefix: String? = null
    ) {
        var listCounter = 0
        for (el in directElementChildren(container)) {
            when (el.localNameOrTag()) {
                "h" -> {
                    val level = el.attributeLocal("outline-level")?.toIntOrNull()?.coerceIn(1, 6) ?: 1
                    val pStyle = el.attributeLocal("style-name")?.let { styles[it] } ?: OdfStyle(bold = true)
                    val spans = extractOdfSpans(el, pStyle.copy(bold = true), styles)
                    if (spans.any { it.text.isNotBlank() }) {
                        outBlocks.add(
                            WordBlock.Heading(
                                level = level,
                                spans = spans,
                                align = pStyle.align
                            )
                        )
                    }
                }
                "p" -> {
                    // Check for embedded images and text-boxes inside frames in the paragraph
                    for (frameEl in findElementsByLocalName(el, "frame")) {
                        val wPt = parseCmOrPt(frameEl.attributeLocal("width"))?.times(28.3465f)
                        val hPt = parseCmOrPt(frameEl.attributeLocal("height"))?.times(28.3465f)
                        for (imgEl in directChildrenLocal(frameEl, "image")) {
                            val href = imgEl.attributeLocal("href")?.trimStart('/')
                            val imgBytes = href?.let { entries[it] }
                            if (imgBytes != null) {
                                outBlocks.add(WordBlock.ImageBlock(bytes = imgBytes, widthPt = wPt, heightPt = hPt))
                            }
                        }
                        for (tbEl in directChildrenLocal(frameEl, "text-box")) {
                            extractOdtChildren(tbEl, styles, entries, indentLevel, outBlocks)
                        }
                    }
                    val pStyle = el.attributeLocal("style-name")?.let { styles[it] } ?: OdfStyle()
                    val spans = extractOdfSpans(el, pStyle, styles)
                    if (spans.any { it.text.isNotBlank() }) {
                        outBlocks.add(
                            WordBlock.Paragraph(
                                spans = spans,
                                listMarker = listPrefix,
                                indentLevel = indentLevel,
                                align = pStyle.align,
                                backgroundColorArgb = pStyle.bgColorArgb
                            )
                        )
                    }
                }
                "frame" -> {
                    val wPt = parseCmOrPt(el.attributeLocal("width"))?.times(28.3465f)
                    val hPt = parseCmOrPt(el.attributeLocal("height"))?.times(28.3465f)
                    for (imgEl in directChildrenLocal(el, "image")) {
                        val href = imgEl.attributeLocal("href")?.trimStart('/')
                        val imgBytes = href?.let { entries[it] }
                        if (imgBytes != null) {
                            outBlocks.add(WordBlock.ImageBlock(bytes = imgBytes, widthPt = wPt, heightPt = hPt))
                        }
                    }
                    for (tbEl in directChildrenLocal(el, "text-box")) {
                        extractOdtChildren(tbEl, styles, entries, indentLevel, outBlocks)
                    }
                }
                "list" -> {
                    for (item in directChildrenLocal(el, "list-item")) {
                        listCounter++
                        extractOdtChildren(
                            container = item,
                            styles = styles,
                            entries = entries,
                            indentLevel = (indentLevel + 1).coerceAtMost(5),
                            outBlocks = outBlocks,
                            listPrefix = "•"
                        )
                    }
                }
                "table" -> {
                    val rows = parseOdfTableRows(el, styles)
                    if (rows.isNotEmpty()) {
                        outBlocks.add(WordBlock.Table(rows = rows))
                    }
                }
                "section" -> {
                    extractOdtChildren(el, styles, entries, indentLevel, outBlocks)
                }
            }
        }
    }

    private fun parseOdfTableRows(tableEl: Element, styles: Map<String, OdfStyle>): List<DocTableRow> {
        val rows = mutableListOf<DocTableRow>()
        for (rowEl in directChildrenLocal(tableEl, "table-row")) {
            val cells = mutableListOf<DocTableCell>()
            for (cellEl in directChildrenLocal(rowEl, "table-cell")) {
                val cStyle = cellEl.attributeLocal("style-name")?.let { styles[it] } ?: OdfStyle()
                val cellBlocks = directChildrenLocal(cellEl, "p").mapNotNull { pEl ->
                    val pStyle = pEl.attributeLocal("style-name")?.let { styles[it] } ?: OdfStyle()
                    val spans = extractOdfSpans(pEl, pStyle, styles)
                    if (spans.isEmpty()) null
                    else WordBlock.Paragraph(spans = spans, align = pStyle.align, spacingAfterDp = 2f)
                }
                val colSpan = cellEl.attributeLocal("number-columns-spanned")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val rowSpan = cellEl.attributeLocal("number-rows-spanned")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                cells.add(
                    DocTableCell(
                        blocks = cellBlocks.ifEmpty {
                            listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                        },
                        backgroundColorArgb = cStyle.bgColorArgb,
                        borderColorArgb = cStyle.borderColorArgb ?: 0xFFD1D5DB.toInt(),
                        colSpan = colSpan,
                        rowSpan = rowSpan,
                        align = cStyle.align
                    )
                )
            }
            if (cells.isNotEmpty()) rows.add(DocTableRow(cells))
        }
        return rows
    }

    private fun extractOdfSpans(
        el: Element,
        inherited: OdfStyle,
        styles: Map<String, OdfStyle>
    ): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        fun walk(node: Node, current: OdfStyle) {
            when (node.nodeType) {
                Node.TEXT_NODE -> {
                    val txt = node.nodeValue.orEmpty()
                    if (txt.isNotEmpty()) {
                        spans.add(
                            RichTextSpan(
                                text = txt,
                                bold = current.bold,
                                italic = current.italic,
                                underline = current.underline,
                                strikethrough = current.strike,
                                fontSizeSp = current.fontSizeSp,
                                textColorArgb = current.textColorArgb,
                                highlightColorArgb = current.bgColorArgb,
                                fontFamily = current.fontFamily
                            )
                        )
                    }
                }
                Node.ELEMENT_NODE -> {
                    val childEl = node as Element
                    when (childEl.localNameOrTag()) {
                        "span" -> {
                            val sName = childEl.attributeLocal("style-name")
                            val override = sName?.let { styles[it] }
                            val merged = if (override != null) mergeOdfStyle(current, override) else current
                            val children = childEl.childNodes
                            for (i in 0 until children.length) walk(children.item(i), merged)
                        }
                        "s" -> {
                            val count = childEl.attributeLocal("c")?.toIntOrNull()?.coerceIn(1, 20) ?: 1
                            spans.add(RichTextSpan(text = " ".repeat(count)))
                        }
                        "tab" -> spans.add(RichTextSpan(text = "    "))
                        "line-break" -> spans.add(RichTextSpan(text = "\n"))
                        else -> {
                            val children = childEl.childNodes
                            for (i in 0 until children.length) walk(children.item(i), current)
                        }
                    }
                }
            }
        }
        val children = el.childNodes
        for (i in 0 until children.length) walk(children.item(i), inherited)
        return spans
    }

    private fun mergeOdfStyle(base: OdfStyle, over: OdfStyle): OdfStyle {
        return OdfStyle(
            bold = base.bold || over.bold,
            italic = base.italic || over.italic,
            underline = base.underline || over.underline,
            strike = base.strike || over.strike,
            fontSizeSp = over.fontSizeSp ?: base.fontSizeSp,
            textColorArgb = over.textColorArgb ?: base.textColorArgb,
            bgColorArgb = over.bgColorArgb ?: base.bgColorArgb,
            borderColorArgb = over.borderColorArgb ?: base.borderColorArgb,
            align = if (over.align != DocTextAlign.START) over.align else base.align,
            fontFamily = if (over.fontFamily != DocFontFamily.DEFAULT) over.fontFamily else base.fontFamily,
            colWidthDp = over.colWidthDp ?: base.colWidthDp
        )
    }

    private fun parseOdfStyles(bytes: ByteArray): Map<String, OdfStyle> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val map = mutableMapOf<String, OdfStyle>()
        for (styleEl in findElementsByLocalName(doc.documentElement, "style")) {
            val name = styleEl.attributeLocal("name") ?: continue
            val textProps = findFirstChildLocal(styleEl, "text-properties")
            val paraProps = findFirstChildLocal(styleEl, "paragraph-properties")
            val cellProps = findFirstChildLocal(styleEl, "table-cell-properties")
            val colProps = findFirstChildLocal(styleEl, "table-column-properties")
            val drawingProps = findFirstChildLocal(styleEl, "drawing-page-properties")
            val graphicProps = findFirstChildLocal(styleEl, "graphic-properties")

            val bold = textProps?.attributeLocal("font-weight").equals("bold", true)
            val italic = textProps?.attributeLocal("font-style").equals("italic", true)
            val underline = textProps?.attributeLocal("text-underline-style")?.let { it != "none" && it.isNotBlank() } == true
            val strike = textProps?.attributeLocal("text-line-through-style")?.let { it != "none" && it.isNotBlank() } == true
            val fontSize = textProps?.attributeLocal("font-size")?.removeSuffix("pt")?.toFloatOrNull()?.coerceIn(8f, 64f)
            val textColor = parseCssHexColor(textProps?.attributeLocal("color"))
            val graphicFillNone = graphicProps?.attributeLocal("fill")?.equals("none", true) == true
            val graphicFillColor = if (graphicFillNone) null else graphicProps?.attributeLocal("fill-color")
            val bgColor = parseCssHexColor(
                textProps?.attributeLocal("background-color")
                    ?: cellProps?.attributeLocal("background-color")
                    ?: paraProps?.attributeLocal("background-color")
                    ?: drawingProps?.attributeLocal("fill-color")
                    ?: graphicFillColor
            )
            val align = when (paraProps?.attributeLocal("text-align")?.lowercase()) {
                "center" -> DocTextAlign.CENTER
                "end", "right" -> DocTextAlign.END
                "justify" -> DocTextAlign.JUSTIFY
                else -> DocTextAlign.START
            }
            val graphicStrokeNone = graphicProps?.attributeLocal("stroke")?.equals("none", true) == true
            val graphicStrokeColor = if (graphicStrokeNone) null else parseCssHexColor(graphicProps?.attributeLocal("stroke-color"))
            val borderColor = parseBorderColor(cellProps?.attributeLocal("border")) ?: graphicStrokeColor
            val colWidth = parseCmOrPt(colProps?.attributeLocal("column-width"))?.times(28f)

            map[name] = OdfStyle(
                bold = bold,
                italic = italic,
                underline = underline,
                strike = strike,
                fontSizeSp = fontSize,
                textColorArgb = textColor,
                bgColorArgb = bgColor,
                borderColorArgb = borderColor,
                align = align,
                colWidthDp = colWidth
            )
        }
        return map
    }

    private fun parseCssHexColor(value: String?): Int? {
        val hex = value?.trim()?.takeIf { it.startsWith("#") && it.length == 7 } ?: return null
        return runCatching { (0xFF shl 24) or hex.substring(1).toInt(16) }.getOrNull()
    }

    private fun parseBorderColor(borderAttr: String?): Int? {
        if (borderAttr.isNullOrBlank() || borderAttr == "none") return null
        val hexMatch = Regex("#[0-9a-fA-F]{6}").find(borderAttr)
        return hexMatch?.value?.let(::parseCssHexColor) ?: 0xFFBDBDBD.toInt()
    }

    private fun parseCmOrPt(value: String?): Float? {
        if (value.isNullOrBlank()) return null
        val v = value.trim().lowercase()
        return when {
            v.endsWith("cm") -> v.removeSuffix("cm").toFloatOrNull()
            v.endsWith("mm") -> v.removeSuffix("mm").toFloatOrNull()?.div(10f)
            v.endsWith("in") -> v.removeSuffix("in").toFloatOrNull()?.times(2.54f)
            v.endsWith("pt") -> v.removeSuffix("pt").toFloatOrNull()?.div(28.35f)
            else -> v.toFloatOrNull()
        }
    }

    private fun checkEncryption(entries: Map<String, ByteArray>) {
        val manifest = entries["META-INF/manifest.xml"] ?: return
        val text = String(manifest, Charsets.UTF_8)
        if (text.contains("encryption-data", ignoreCase = true)) {
            throw PasswordProtectedDocumentException()
        }
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var totalRead = 0
        try {
            ZipInputStream(inputStream).use { zis ->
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
                            if (entryRead > MAX_ENTRY_BYTES || totalRead > MAX_TOTAL_BYTES) break
                            out.write(buffer, 0, len)
                            len = zis.read(buffer)
                        }
                        result[name] = out.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to read OpenDocument archive.", e)
        }
        if (result.isEmpty()) {
            throw CorruptedDocumentException("OpenDocument archive is empty or corrupted.")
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
            throw CorruptedDocumentException("Malformed XML inside OpenDocument file.", e)
        }
    }

    private fun Node.localNameOrTag(): String = localName ?: nodeName.substringAfter(':')

    private fun directElementChildren(parent: Element): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val n = children.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) out.add(n as Element)
        }
        return out
    }

    private fun directChildrenLocal(parent: Element, localName: String): List<Element> {
        return directElementChildren(parent).filter { it.localNameOrTag() == localName }
    }

    private fun findFirstChildLocal(parent: Element, localName: String): Element? {
        return directElementChildren(parent).firstOrNull { it.localNameOrTag() == localName }
    }

    private fun findElementsByLocalName(root: Element, localName: String): List<Element> {
        val result = mutableListOf<Element>()
        fun traverse(el: Element) {
            for (child in directElementChildren(el)) {
                if (child.localNameOrTag() == localName) result.add(child)
                traverse(child)
            }
        }
        traverse(root)
        return result
    }

    private fun findElementsByLocalNames(root: Element, localNames: Set<String>): List<Element> {
        val result = mutableListOf<Element>()
        fun traverse(el: Element) {
            for (child in directElementChildren(el)) {
                if (child.localNameOrTag() in localNames) result.add(child)
                traverse(child)
            }
        }
        traverse(root)
        return result
    }

    private fun Element.attributeLocal(localName: String): String? {
        val direct = getAttribute(localName)
        if (direct.isNotEmpty()) return direct
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val name = attr.localName ?: attr.nodeName.substringAfter(':')
            if (name == localName) return attr.nodeValue
        }
        return null
    }
}
