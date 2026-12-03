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
import com.example.uniview.model.SlideVerticalAlign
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

        val docRels = entries["word/_rels/document.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "word") }
            .orEmpty()

        val themePath = docRels.values.firstOrNull { it.contains("theme/theme") && it.endsWith(".xml") }
            ?: "word/theme/theme1.xml"
        val themeColorMap = entries[themePath]?.let(::parseThemeColorMap).orEmpty()

        val stylesContext = entries["word/styles.xml"]
            ?.let { parseDocxStylesContext(it, themeColorMap) }
            ?: DocxStylesContext()

        val numberingFormats = entries["word/numbering.xml"]?.let(::parseDocxNumberingFormats).orEmpty()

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
            styles = stylesContext,
            themeColorMap = themeColorMap,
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

        val defaultThemePath = presRels.values.firstOrNull { it.contains("theme/theme") && it.endsWith(".xml") }
            ?: "ppt/theme/theme1.xml"
        val defaultThemeMap = entries[defaultThemePath]?.let(::parseThemeColorMap).orEmpty()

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

        val masterCache = mutableMapOf<String, PptxMasterInfo>()
        val layoutCache = mutableMapOf<String, PptxLayoutInfo?>()

        val slides = slidePaths.mapIndexedNotNull { idx, slidePath ->
            val slideBytes = entries[slidePath] ?: return@mapIndexedNotNull null
            val slideDir = slidePath.substringBeforeLast('/', "ppt/slides")
            val slideFileName = slidePath.substringAfterLast('/')
            val slideRelsPath = "$slideDir/_rels/$slideFileName.rels"
            val slideRels = entries[slideRelsPath]
                ?.let { parseRelationships(it, baseDir = slideDir) }
                .orEmpty()

            val notesPath = slideRels.values.firstOrNull { it.contains("notesSlides/notesSlide") }
            val notesText = notesPath?.let { entries[it] }?.let(::parsePptxNotes)

            val layoutPath = slideRels.values.firstOrNull { it.contains("slideLayouts/slideLayout") }
            val layoutInfo = layoutPath?.let { path ->
                if (layoutCache.containsKey(path)) {
                    layoutCache[path]
                } else {
                    loadPptxLayout(
                        layoutPath = path,
                        entries = entries,
                        defaultThemeMap = defaultThemeMap,
                        masterCache = masterCache,
                        slideCx = slideCx,
                        slideCy = slideCy
                    ).also { layoutCache[path] = it }
                }
            }

            parsePptxSlide(
                slideNumber = idx + 1,
                slideBytes = slideBytes,
                slideRels = slideRels,
                entries = entries,
                defaultThemeMap = defaultThemeMap,
                layoutInfo = layoutInfo,
                slideCx = slideCx,
                slideCy = slideCy,
                slideWidthPt = slideWidthPt,
                slideHeightPt = slideHeightPt,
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

    private data class DocxRunStyle(
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val strike: Boolean? = null,
        val fontSizeSp: Float? = null,
        val textColorArgb: Int? = null,
        val highlightColorArgb: Int? = null,
        val fontFamily: DocFontFamily? = null
    ) {
        fun merge(over: DocxRunStyle): DocxRunStyle = DocxRunStyle(
            bold = over.bold ?: bold,
            italic = over.italic ?: italic,
            underline = over.underline ?: underline,
            strike = over.strike ?: strike,
            fontSizeSp = over.fontSizeSp ?: fontSizeSp,
            textColorArgb = over.textColorArgb ?: textColorArgb,
            highlightColorArgb = over.highlightColorArgb ?: highlightColorArgb,
            fontFamily = over.fontFamily ?: fontFamily
        )
    }

    private data class DocxParaStyle(
        val align: DocTextAlign? = null,
        val spacingBeforeDp: Float? = null,
        val spacingAfterDp: Float? = null,
        val indentLevel: Int? = null,
        val numId: String? = null,
        val ilvl: Int? = null,
        val bgColorArgb: Int? = null,
        val leftBorderColorArgb: Int? = null,
        val bottomBorderColorArgb: Int? = null,
        val outlineLevel: Int? = null,
        val headingLevel: Int? = null,
        val runStyle: DocxRunStyle = DocxRunStyle()
    ) {
        fun merge(over: DocxParaStyle): DocxParaStyle = DocxParaStyle(
            align = over.align ?: align,
            spacingBeforeDp = over.spacingBeforeDp ?: spacingBeforeDp,
            spacingAfterDp = over.spacingAfterDp ?: spacingAfterDp,
            indentLevel = over.indentLevel ?: indentLevel,
            numId = over.numId ?: numId,
            ilvl = over.ilvl ?: ilvl,
            bgColorArgb = over.bgColorArgb ?: bgColorArgb,
            leftBorderColorArgb = over.leftBorderColorArgb ?: leftBorderColorArgb,
            bottomBorderColorArgb = over.bottomBorderColorArgb ?: bottomBorderColorArgb,
            outlineLevel = over.outlineLevel ?: outlineLevel,
            headingLevel = over.headingLevel ?: headingLevel,
            runStyle = runStyle.merge(over.runStyle)
        )
    }

    private data class DocxBorderSpec(
        val present: Boolean,
        val colorArgb: Int?
    )

    private data class DocxTableBorders(
        val top: DocxBorderSpec? = null,
        val bottom: DocxBorderSpec? = null,
        val left: DocxBorderSpec? = null,
        val right: DocxBorderSpec? = null,
        val insideH: DocxBorderSpec? = null,
        val insideV: DocxBorderSpec? = null
    ) {
        fun merge(over: DocxTableBorders): DocxTableBorders = DocxTableBorders(
            top = over.top ?: top,
            bottom = over.bottom ?: bottom,
            left = over.left ?: left,
            right = over.right ?: right,
            insideH = over.insideH ?: insideH,
            insideV = over.insideV ?: insideV
        )
    }

    private data class DocxRawStyle(
        val styleId: String,
        val type: String,
        val basedOn: String?,
        val paraStyle: DocxParaStyle,
        val tableBorders: DocxTableBorders
    )

    private class DocxStylesContext(
        val defaultParaStyle: DocxParaStyle = DocxParaStyle(),
        val defaultParaStyleId: String? = null,
        val paraStyles: Map<String, DocxParaStyle> = emptyMap(),
        val charStyles: Map<String, DocxRunStyle> = emptyMap(),
        val tableBorders: Map<String, DocxTableBorders> = emptyMap()
    )

    private fun parseDocxStylesContext(
        bytes: ByteArray,
        themeColorMap: Map<String, Int>
    ): DocxStylesContext {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return DocxStylesContext()
        val root = doc.documentElement

        val docDefaults = findFirstChildLocal(root, "docDefaults")
        val defRunStyle = docDefaults
            ?.let { findFirstChildLocal(it, "rPrDefault") }
            ?.let { findFirstChildLocal(it, "rPr") }
            ?.let { parseDocxRPr(it, themeColorMap) }
            ?: DocxRunStyle()

        val defParaStyle = docDefaults
            ?.let { findFirstChildLocal(it, "pPrDefault") }
            ?.let { findFirstChildLocal(it, "pPr") }
            ?.let { parseDocxPPr(it, themeColorMap) }
            ?.copy(runStyle = defRunStyle)
            ?: DocxParaStyle(runStyle = defRunStyle)

        val rawMap = mutableMapOf<String, DocxRawStyle>()
        var defaultParaId: String? = null

        for (style in findElementsByLocalName(root, "style")) {
            val styleId = style.attributeLocalOrNs("styleId") ?: continue
            val type = style.attributeLocalOrNs("type").orEmpty().ifBlank { "paragraph" }
            val isDefault = style.attributeLocalOrNs("default").let { it == "1" || it.equals("true", true) }
            if (type == "paragraph" && isDefault && defaultParaId == null) {
                defaultParaId = styleId
            }

            val basedOn = findFirstChildLocal(style, "basedOn")?.attributeLocalOrNs("val")
            val nameVal = findFirstChildLocal(style, "name")?.attributeLocalOrNs("val").orEmpty()
            val pPr = findFirstChildLocal(style, "pPr")?.let { parseDocxPPr(it, themeColorMap) } ?: DocxParaStyle()
            val rPr = findFirstChildLocal(style, "rPr")?.let { parseDocxRPr(it, themeColorMap) } ?: DocxRunStyle()
            val tblBorders = findFirstChildLocal(style, "tblPr")
                ?.let { findFirstChildLocal(it, "tblBorders") }
                ?.let { parseDocxTableBorders(it, themeColorMap) }
                ?: DocxTableBorders()

            val headingLevel = when {
                nameVal.equals("Title", ignoreCase = true) -> 1
                nameVal.equals("Subtitle", ignoreCase = true) -> 2
                nameVal.startsWith("heading ", ignoreCase = true) -> {
                    nameVal.substringAfter("heading ", "").trim().toIntOrNull()?.coerceIn(1, 6)
                }
                styleId.startsWith("Heading", ignoreCase = true) -> {
                    styleId.removePrefix("Heading").toIntOrNull()?.coerceIn(1, 6)
                }
                pPr.outlineLevel != null && pPr.outlineLevel in 0..5 -> pPr.outlineLevel + 1
                else -> null
            }

            rawMap[styleId] = DocxRawStyle(
                styleId = styleId,
                type = type,
                basedOn = basedOn,
                paraStyle = pPr.copy(headingLevel = headingLevel, runStyle = rPr),
                tableBorders = tblBorders
            )
        }

        val resolvedPara = mutableMapOf<String, DocxParaStyle>()
        val resolvedChar = mutableMapOf<String, DocxRunStyle>()
        val resolvedTbl = mutableMapOf<String, DocxTableBorders>()

        fun resolvePara(id: String, visited: MutableSet<String>): DocxParaStyle {
            resolvedPara[id]?.let { return it }
            val raw = rawMap[id] ?: return defParaStyle
            if (!visited.add(id)) return raw.paraStyle
            val parent = raw.basedOn?.let { resolvePara(it, visited) } ?: defParaStyle
            val merged = parent.merge(raw.paraStyle)
            resolvedPara[id] = merged
            return merged
        }

        fun resolveChar(id: String, visited: MutableSet<String>): DocxRunStyle {
            resolvedChar[id]?.let { return it }
            val raw = rawMap[id] ?: return DocxRunStyle()
            if (!visited.add(id)) return raw.paraStyle.runStyle
            val parent = raw.basedOn?.let { resolveChar(it, visited) } ?: DocxRunStyle()
            val merged = parent.merge(raw.paraStyle.runStyle)
            resolvedChar[id] = merged
            return merged
        }

        fun resolveTbl(id: String, visited: MutableSet<String>): DocxTableBorders {
            resolvedTbl[id]?.let { return it }
            val raw = rawMap[id] ?: return DocxTableBorders()
            if (!visited.add(id)) return raw.tableBorders
            val parent = raw.basedOn?.let { resolveTbl(it, visited) } ?: DocxTableBorders()
            val merged = parent.merge(raw.tableBorders)
            resolvedTbl[id] = merged
            return merged
        }

        rawMap.values.forEach { raw ->
            when (raw.type) {
                "paragraph" -> resolvePara(raw.styleId, mutableSetOf())
                "character" -> resolveChar(raw.styleId, mutableSetOf())
                "table" -> resolveTbl(raw.styleId, mutableSetOf())
            }
        }

        return DocxStylesContext(
            defaultParaStyle = defParaStyle,
            defaultParaStyleId = defaultParaId,
            paraStyles = resolvedPara,
            charStyles = resolvedChar,
            tableBorders = resolvedTbl
        )
    }

    private fun parseDocxRPr(rPr: Element, themeColorMap: Map<String, Int>): DocxRunStyle {
        val bold = parseWordToggleAttr(rPr, "b")
        val italic = parseWordToggleAttr(rPr, "i")
        val uEl = findFirstChildLocal(rPr, "u")
        val underline = if (uEl != null) uEl.attributeLocalOrNs("val") != "none" else null
        val strike = parseWordToggleAttr(rPr, "strike")
        val fontSizeSp = findFirstChildLocal(rPr, "sz")
            ?.attributeLocalOrNs("val")?.toFloatOrNull()?.div(2f)?.coerceIn(7f, 72f)
        val textColor = findFirstChildLocal(rPr, "color")?.let { parseWordColorElement(it, themeColorMap) }
        val highlightColor = findFirstChildLocal(rPr, "highlight")
            ?.attributeLocalOrNs("val")?.let(::parseNamedHighlightColor)
            ?: findFirstChildLocal(rPr, "shd")
                ?.attributeLocalOrNs("fill")?.let(::parseWordHexColor)
        val fontName = findFirstChildLocal(rPr, "rFonts")
            ?.let { it.attributeLocalOrNs("ascii") ?: it.attributeLocalOrNs("hAnsi") ?: it.attributeLocalOrNs("cs") }
        val fontFamily = fontName?.let(::classifyFontFamily)
        return DocxRunStyle(
            bold = bold,
            italic = italic,
            underline = underline,
            strike = strike,
            fontSizeSp = fontSizeSp,
            textColorArgb = textColor,
            highlightColorArgb = highlightColor,
            fontFamily = fontFamily
        )
    }

    private fun parseDocxPPr(pPr: Element, themeColorMap: Map<String, Int>): DocxParaStyle {
        val jcVal = findFirstChildLocal(pPr, "jc")?.attributeLocalOrNs("val")
        val align = when (jcVal?.lowercase()) {
            "center" -> DocTextAlign.CENTER
            "right", "end" -> DocTextAlign.END
            "both", "distribute" -> DocTextAlign.JUSTIFY
            "left", "start" -> DocTextAlign.START
            else -> null
        }

        val spacingEl = findFirstChildLocal(pPr, "spacing")
        val beforeDp = spacingEl?.attributeLocalOrNs("before")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 40f)
        val afterDp = spacingEl?.attributeLocalOrNs("after")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 40f)

        val numPr = findFirstChildLocal(pPr, "numPr")
        val numId = numPr?.let { findFirstChildLocal(it, "numId") }?.attributeLocalOrNs("val")
        val ilvl = numPr?.let { findFirstChildLocal(it, "ilvl") }?.attributeLocalOrNs("val")?.toIntOrNull()

        val indEl = findFirstChildLocal(pPr, "ind")
        val leftTwips = indEl?.attributeLocalOrNs("left")?.toFloatOrNull()
            ?: indEl?.attributeLocalOrNs("start")?.toFloatOrNull()
        val indentLevel = ilvl?.coerceIn(0, 5)
            ?: leftTwips?.let { (it / 360f).roundToInt().coerceIn(0, 5) }

        val pBg = findFirstChildLocal(pPr, "shd")?.let { shd ->
            parseWordHexColor(shd.attributeLocalOrNs("fill"))
                ?: resolveWordThemeAttribute(shd, "themeFill", "themeFillTint", "themeFillShade", themeColorMap)
        }

        val pBdr = findFirstChildLocal(pPr, "pBdr")
        val leftBorder = pBdr?.let { parseDocxBorderSide(it, "left", themeColorMap) }?.takeIf { it.present }?.colorArgb
        val bottomBorder = pBdr?.let { parseDocxBorderSide(it, "bottom", themeColorMap) }?.takeIf { it.present }?.colorArgb

        val outlineLvl = findFirstChildLocal(pPr, "outlineLvl")?.attributeLocalOrNs("val")?.toIntOrNull()

        return DocxParaStyle(
            align = align,
            spacingBeforeDp = beforeDp,
            spacingAfterDp = afterDp,
            indentLevel = indentLevel,
            numId = numId,
            ilvl = ilvl,
            bgColorArgb = pBg,
            leftBorderColorArgb = leftBorder,
            bottomBorderColorArgb = bottomBorder,
            outlineLevel = outlineLvl
        )
    }

    private fun parseDocxBorderSide(
        parent: Element,
        sideName: String,
        themeColorMap: Map<String, Int>
    ): DocxBorderSpec? {
        val el = findFirstChildLocal(parent, sideName) ?: return null
        val valAttr = el.attributeLocalOrNs("val").orEmpty()
        if (valAttr.equals("none", true) || valAttr.equals("nil", true)) {
            return DocxBorderSpec(present = false, colorArgb = null)
        }
        val color = parseWordHexColor(el.attributeLocalOrNs("color"))
            ?: resolveWordThemeAttribute(el, "themeColor", "themeTint", "themeShade", themeColorMap)
            ?: 0xFFCBD5E1.toInt()
        return DocxBorderSpec(present = true, colorArgb = color)
    }

    private fun parseDocxTableBorders(
        bordersEl: Element,
        themeColorMap: Map<String, Int>
    ): DocxTableBorders {
        return DocxTableBorders(
            top = parseDocxBorderSide(bordersEl, "top", themeColorMap),
            bottom = parseDocxBorderSide(bordersEl, "bottom", themeColorMap),
            left = parseDocxBorderSide(bordersEl, "left", themeColorMap)
                ?: parseDocxBorderSide(bordersEl, "start", themeColorMap),
            right = parseDocxBorderSide(bordersEl, "right", themeColorMap)
                ?: parseDocxBorderSide(bordersEl, "end", themeColorMap),
            insideH = parseDocxBorderSide(bordersEl, "insideH", themeColorMap),
            insideV = parseDocxBorderSide(bordersEl, "insideV", themeColorMap)
        )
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
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        for (node in directChildrenUnwrapped(container)) {
            when (node.localName ?: node.nodeName.substringAfter(':')) {
                "p" -> {
                    extractDocxParagraphAndImages(
                        pEl = node,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        entries = entries,
                        listCounters = listCounters,
                        outBlocks = outBlocks
                    )
                }
                "tbl" -> {
                    val table = parseDocxTable(
                        tblEl = node,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        entries = entries,
                        listCounters = listCounters
                    )
                    if (table != null) outBlocks.add(table)
                }
                "sdt" -> {
                    val sdtContent = findFirstChildLocal(node, "sdtContent")
                    if (sdtContent != null) {
                        extractDocxBlocks(
                            container = sdtContent,
                            styles = styles,
                            themeColorMap = themeColorMap,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks
                        )
                    }
                }
            }
        }
    }

    private fun extractDocxParagraphAndImages(
        pEl: Element,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        val pPr = findFirstChildLocal(pEl, "pPr")
        val pStyleId = pPr?.let { findFirstChildLocal(it, "pStyle") }?.attributeLocalOrNs("val")
            ?: styles.defaultParaStyleId
        val baseParaStyle = pStyleId?.let { styles.paraStyles[it] } ?: styles.defaultParaStyle
        val inlineParaStyle = pPr?.let { parseDocxPPr(it, themeColorMap) } ?: DocxParaStyle()
        val mergedPara = baseParaStyle.merge(inlineParaStyle)

        val align = mergedPara.align ?: DocTextAlign.START

        val headingLevel = mergedPara.headingLevel
            ?: mergedPara.outlineLevel?.takeIf { it in 0..5 }?.plus(1)
            ?: pStyleId?.let {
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
        val indentLevel = (mergedPara.indentLevel ?: 0).coerceIn(0, 5)
        val numId = mergedPara.numId
        val ilvl = (mergedPara.ilvl ?: 0).coerceIn(0, 5)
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

        // Extract images and nested text boxes inside drawings/picts (unwrapping AlternateContent so nothing duplicates)
        val extractedExtraBlocks = mutableListOf<WordBlock>()
        extractDocxEmbeddedObjects(
            element = pEl,
            align = align,
            styles = styles,
            themeColorMap = themeColorMap,
            numberingFormats = numberingFormats,
            docRels = docRels,
            entries = entries,
            listCounters = listCounters,
            outBlocks = extractedExtraBlocks
        )

        val inlineRunDefaults = pPr?.let { findFirstChildLocal(it, "rPr") }
            ?.let { parseDocxRPr(it, themeColorMap) }
        val paragraphRunBase = if (inlineRunDefaults != null) {
            mergedPara.runStyle.merge(inlineRunDefaults)
        } else {
            mergedPara.runStyle
        }

        val spans = extractDocxRuns(
            container = pEl,
            baseRunStyle = paragraphRunBase,
            styles = styles,
            themeColorMap = themeColorMap
        )
        val combinedText = spans.joinToString("") { it.text }

        if (combinedText.isNotBlank()) {
            if (headingLevel != null) {
                outBlocks.add(
                    WordBlock.Heading(
                        level = headingLevel,
                        spans = spans,
                        align = align,
                        backgroundColorArgb = mergedPara.bgColorArgb,
                        spacingBeforeDp = mergedPara.spacingBeforeDp ?: 10f,
                        spacingAfterDp = mergedPara.spacingAfterDp ?: 4f
                    )
                )
            } else {
                outBlocks.add(
                    WordBlock.Paragraph(
                        spans = spans,
                        listMarker = listMarker,
                        indentLevel = indentLevel,
                        align = align,
                        backgroundColorArgb = mergedPara.bgColorArgb,
                        leftBorderColorArgb = mergedPara.leftBorderColorArgb,
                        spacingBeforeDp = mergedPara.spacingBeforeDp ?: 0f,
                        spacingAfterDp = mergedPara.spacingAfterDp ?: 6f
                    )
                )
            }
        }
        if (mergedPara.bottomBorderColorArgb != null) {
            outBlocks.add(WordBlock.HorizontalRule)
        }

        outBlocks.addAll(extractedExtraBlocks)
    }

    private fun extractDocxEmbeddedObjects(
        element: Element,
        align: DocTextAlign,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        fun walk(el: Element) {
            for (child in directChildrenUnwrapped(el)) {
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "drawing" -> extractDocxDrawing(child, align, styles, themeColorMap, numberingFormats, docRels, entries, listCounters, outBlocks)
                    "pict" -> extractDocxPict(child, align, styles, themeColorMap, numberingFormats, docRels, entries, listCounters, outBlocks)
                    "r", "hyperlink", "ins", "smartTag", "sdt", "sdtContent" -> walk(child)
                }
            }
        }
        walk(element)
    }

    private fun extractDocxDrawing(
        drawingEl: Element,
        align: DocTextAlign,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        fun walkDrawing(el: Element, extentPt: Pair<Float?, Float?>) {
            for (child in directChildrenUnwrapped(el)) {
                val name = child.localName ?: child.nodeName.substringAfter(':')
                when (name) {
                    "inline", "anchor" -> {
                        val extent = findFirstChildLocal(child, "extent")
                        val wPt = extent?.getAttribute("cx")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        val hPt = extent?.getAttribute("cy")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        walkDrawing(child, wPt to hPt)
                    }
                    "blip" -> {
                        val rId = child.attributeLocalOrNs("embed") ?: child.attributeLocalOrNs("link")
                        val targetPath = rId?.let { docRels[it] }
                        val imgBytes = targetPath?.let { entries[it] }
                        if (imgBytes != null) {
                            outBlocks.add(
                                WordBlock.ImageBlock(
                                    bytes = imgBytes,
                                    widthPt = extentPt.first,
                                    heightPt = extentPt.second,
                                    align = align
                                )
                            )
                        }
                    }
                    "txbxContent" -> {
                        extractDocxBlocks(
                            container = child,
                            styles = styles,
                            themeColorMap = themeColorMap,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks
                        )
                    }
                    else -> walkDrawing(child, extentPt)
                }
            }
        }
        walkDrawing(drawingEl, null to null)
    }

    private fun extractDocxPict(
        pictEl: Element,
        align: DocTextAlign,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        fun walkPict(el: Element, shapeSizePt: Pair<Float?, Float?>) {
            for (child in directChildrenUnwrapped(el)) {
                val name = child.localName ?: child.nodeName.substringAfter(':')
                when (name) {
                    "shape", "rect", "oval", "roundrect", "group" -> {
                        val parsedSize = parseVmlStyleSizePt(child.getAttribute("style"))
                        val nextSize = (parsedSize.first ?: shapeSizePt.first) to (parsedSize.second ?: shapeSizePt.second)
                        walkPict(child, nextSize)
                    }
                    "imagedata" -> {
                        val rId = child.attributeLocalOrNs("id") ?: child.attributeLocalOrNs("relid")
                        val targetPath = rId?.let { docRels[it] }
                        val imgBytes = targetPath?.let { entries[it] }
                        if (imgBytes != null) {
                            outBlocks.add(
                                WordBlock.ImageBlock(
                                    bytes = imgBytes,
                                    widthPt = shapeSizePt.first,
                                    heightPt = shapeSizePt.second,
                                    align = align
                                )
                            )
                        }
                    }
                    "txbxContent" -> {
                        extractDocxBlocks(
                            container = child,
                            styles = styles,
                            themeColorMap = themeColorMap,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks
                        )
                    }
                    else -> walkPict(child, shapeSizePt)
                }
            }
        }
        walkPict(pictEl, null to null)
    }

    private fun parseVmlStyleSizePt(styleAttr: String?): Pair<Float?, Float?> {
        if (styleAttr.isNullOrBlank()) return null to null
        var widthPt: Float? = null
        var heightPt: Float? = null
        styleAttr.split(';').forEach { prop ->
            val parts = prop.split(':')
            if (parts.size == 2) {
                val key = parts[0].trim().lowercase()
                val rawVal = parts[1].trim()
                val pts = parseCssUnitToPt(rawVal)
                if (pts != null && pts > 1f) {
                    if (key == "width") widthPt = pts
                    else if (key == "height") heightPt = pts
                }
            }
        }
        return widthPt to heightPt
    }

    private fun parseCssUnitToPt(value: String): Float? {
        val v = value.lowercase()
        return when {
            v.endsWith("pt") -> v.removeSuffix("pt").toFloatOrNull()
            v.endsWith("in") -> v.removeSuffix("in").toFloatOrNull()?.times(72f)
            v.endsWith("cm") -> v.removeSuffix("cm").toFloatOrNull()?.times(28.3465f)
            v.endsWith("mm") -> v.removeSuffix("mm").toFloatOrNull()?.times(2.83465f)
            v.endsWith("px") -> v.removeSuffix("px").toFloatOrNull()?.times(0.75f)
            else -> v.toFloatOrNull()
        }
    }

    private fun formatListCounter(value: Int, fmt: String): String {
        return when (fmt) {
            "lowerLetter" -> "${'a' + ((value - 1) % 26)}."
            "upperLetter" -> "${'A' + ((value - 1) % 26)}."
            else -> "$value."
        }
    }

    private fun extractDocxRuns(
        container: Element,
        baseRunStyle: DocxRunStyle,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>
    ): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        fun walk(el: Element) {
            for (child in directChildrenUnwrapped(el)) {
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "r" -> {
                        val rPr = findFirstChildLocal(child, "rPr")
                        val rStyleId = rPr?.let { findFirstChildLocal(it, "rStyle") }?.attributeLocalOrNs("val")
                        val charStyle = rStyleId?.let { styles.charStyles[it] }
                        val inlineStyle = rPr?.let { parseDocxRPr(it, themeColorMap) } ?: DocxRunStyle()
                        val effective = baseRunStyle.let {
                            if (charStyle != null) it.merge(charStyle) else it
                        }.merge(inlineStyle)

                        val sb = StringBuilder()
                        for (rc in directChildrenUnwrapped(child)) {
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
                                    bold = effective.bold == true,
                                    italic = effective.italic == true,
                                    underline = effective.underline == true,
                                    strikethrough = effective.strike == true,
                                    fontSizeSp = effective.fontSizeSp,
                                    textColorArgb = effective.textColorArgb,
                                    highlightColorArgb = effective.highlightColorArgb,
                                    fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT
                                )
                            )
                        }
                    }
                    "oMath", "oMathPara" -> {
                        val mathText = findElementsByLocalName(child, "t").joinToString("") { it.textContent }
                        if (mathText.isNotEmpty()) {
                            spans.add(
                                RichTextSpan(
                                    text = mathText,
                                    italic = true,
                                    fontSizeSp = baseRunStyle.fontSizeSp,
                                    textColorArgb = baseRunStyle.textColorArgb,
                                    fontFamily = DocFontFamily.SERIF
                                )
                            )
                        }
                    }
                    "hyperlink", "ins", "smartTag", "sdt", "sdtContent", "fldSimple" -> walk(child)
                }
            }
        }
        walk(container)
        return mergeAdjacentSpans(spans)
    }

    private fun parseWordToggleAttr(rPr: Element, tagName: String): Boolean? {
        val el = findFirstChildLocal(rPr, tagName) ?: return null
        val valAttr = el.attributeLocalOrNs("val")
        return valAttr == null || (valAttr != "0" && !valAttr.equals("false", ignoreCase = true))
    }

    private fun parseDocxTable(
        tblEl: Element,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>
    ): WordBlock.Table? {
        val tblPr = findFirstChildLocal(tblEl, "tblPr")
        val tblStyleId = tblPr?.let { findFirstChildLocal(it, "tblStyle") }?.attributeLocalOrNs("val")
        val styleBorders = tblStyleId?.let { styles.tableBorders[it] } ?: DocxTableBorders()
        val inlineTblBorders = tblPr?.let { findFirstChildLocal(it, "tblBorders") }
            ?.let { parseDocxTableBorders(it, themeColorMap) }
            ?: DocxTableBorders()
        val effectiveTblBorders = styleBorders.merge(inlineTblBorders)
        val hasExplicitTableBorderSpec = tblPr?.let { findFirstChildLocal(it, "tblBorders") } != null ||
            styleBorders != DocxTableBorders()

        val tblGrid = findFirstChildLocal(tblEl, "tblGrid")
        val colWidthsPt = tblGrid?.let { grid ->
            findElementsByLocalName(grid, "gridCol").mapNotNull { col ->
                col.attributeLocalOrNs("w")?.toFloatOrNull()?.div(20f)?.coerceIn(36f, 480f)
            }
        }.orEmpty()

        val trElements = directChildrenUnwrapped(tblEl).filter {
            (it.localName ?: it.nodeName.substringAfter(':')) == "tr"
        }

        val rows = mutableListOf<DocTableRow>()
        val rowCount = trElements.size
        trElements.forEachIndexed { rowIdx, tr ->
            val tcElements = directChildrenUnwrapped(tr).filter {
                (it.localName ?: it.nodeName.substringAfter(':')) == "tc"
            }
            val rowCells = mutableListOf<DocTableCell>()
            val colCount = tcElements.size
            tcElements.forEachIndexed { colIdx, tc ->
                val tcPr = findFirstChildLocal(tc, "tcPr")
                val bg = tcPr?.let { findFirstChildLocal(it, "shd") }?.let { shd ->
                    parseWordHexColor(shd.attributeLocalOrNs("fill"))
                        ?: resolveWordThemeAttribute(shd, "themeFill", "themeFillTint", "themeFillShade", themeColorMap)
                }
                val gridSpan = tcPr?.let { findFirstChildLocal(it, "gridSpan") }
                    ?.attributeLocalOrNs("val")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                val vMergeEl = tcPr?.let { findFirstChildLocal(it, "vMerge") }
                val isVMergeContinue = vMergeEl != null &&
                    !vMergeEl.attributeLocalOrNs("val").equals("restart", ignoreCase = true)

                val tcBordersEl = tcPr?.let { findFirstChildLocal(it, "tcBorders") }
                val tcTop = tcBordersEl?.let { parseDocxBorderSide(it, "top", themeColorMap) }
                val tcBottom = tcBordersEl?.let { parseDocxBorderSide(it, "bottom", themeColorMap) }
                val tcLeft = tcBordersEl?.let {
                    parseDocxBorderSide(it, "left", themeColorMap) ?: parseDocxBorderSide(it, "start", themeColorMap)
                }
                val tcRight = tcBordersEl?.let {
                    parseDocxBorderSide(it, "right", themeColorMap) ?: parseDocxBorderSide(it, "end", themeColorMap)
                }

                val defaultGridColor = if (hasExplicitTableBorderSpec) null else 0xFFCBD5E1.toInt()
                val topSpec = tcTop ?: if (rowIdx == 0) effectiveTblBorders.top else effectiveTblBorders.insideH
                val bottomSpec = tcBottom ?: if (rowIdx == rowCount - 1) effectiveTblBorders.bottom else effectiveTblBorders.insideH
                val leftSpec = tcLeft ?: if (colIdx == 0) effectiveTblBorders.left else effectiveTblBorders.insideV
                val rightSpec = tcRight ?: if (colIdx == colCount - 1) effectiveTblBorders.right else effectiveTblBorders.insideV

                val borderTop = if (isVMergeContinue) null else if (topSpec != null) (if (topSpec.present) topSpec.colorArgb else null) else defaultGridColor
                val borderBottom = if (bottomSpec != null) (if (bottomSpec.present) bottomSpec.colorArgb else null) else defaultGridColor
                val borderLeft = if (leftSpec != null) (if (leftSpec.present) leftSpec.colorArgb else null) else defaultGridColor
                val borderRight = if (rightSpec != null) (if (rightSpec.present) rightSpec.colorArgb else null) else defaultGridColor

                val cellBlocks = mutableListOf<WordBlock>()
                extractDocxBlocks(
                    container = tc,
                    styles = styles,
                    themeColorMap = themeColorMap,
                    numberingFormats = numberingFormats,
                    docRels = docRels,
                    entries = entries,
                    listCounters = listCounters,
                    outBlocks = cellBlocks
                )

                rowCells.add(
                    DocTableCell(
                        blocks = cellBlocks.ifEmpty {
                            listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                        },
                        backgroundColorArgb = bg,
                        borderColorArgb = borderTop ?: borderBottom ?: borderLeft ?: borderRight,
                        borderTopArgb = borderTop,
                        borderBottomArgb = borderBottom,
                        borderLeftArgb = borderLeft,
                        borderRightArgb = borderRight,
                        colSpan = gridSpan,
                        verticalMergeContinue = isVMergeContinue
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
                val bEl = findFirstChildLocal(fEl, "b")
                val bold = bEl != null && bEl.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                val iEl = findFirstChildLocal(fEl, "i")
                val italic = iEl != null && iEl.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                val uEl = findFirstChildLocal(fEl, "u")
                val underline = uEl != null && uEl.getAttribute("val").let { it != "none" }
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
            val sb = StringBuilder()
            val children = si.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.localName ?: node.nodeName.substringAfter(':')) {
                    "t" -> sb.append(node.textContent.orEmpty())
                    "r" -> findFirstChildLocal(node, "t")?.let { sb.append(it.textContent.orEmpty()) }
                }
            }
            sb.toString()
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

    private data class PptxRunDefaults(
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val strike: Boolean? = null,
        val fontSizePt: Float? = null,
        val textColorArgb: Int? = null,
        val fontFamily: DocFontFamily? = null
    ) {
        fun merge(over: PptxRunDefaults): PptxRunDefaults = PptxRunDefaults(
            bold = over.bold ?: bold,
            italic = over.italic ?: italic,
            underline = over.underline ?: underline,
            strike = over.strike ?: strike,
            fontSizePt = over.fontSizePt ?: fontSizePt,
            textColorArgb = over.textColorArgb ?: textColorArgb,
            fontFamily = over.fontFamily ?: fontFamily
        )
    }

    private data class PptxParaStyle(
        val align: DocTextAlign? = null,
        val isBullet: Boolean? = null,
        val bulletChar: String? = null,
        val isAutoNum: Boolean = false,
        val defRPr: PptxRunDefaults = PptxRunDefaults()
    ) {
        fun merge(over: PptxParaStyle): PptxParaStyle = PptxParaStyle(
            align = over.align ?: align,
            isBullet = over.isBullet ?: isBullet,
            bulletChar = over.bulletChar ?: bulletChar,
            isAutoNum = over.isAutoNum || isAutoNum,
            defRPr = defRPr.merge(over.defRPr)
        )
    }

    private data class PptxBodyProps(
        val verticalAlign: SlideVerticalAlign = SlideVerticalAlign.TOP,
        val paddingLeftPt: Float = 4f,
        val paddingRightPt: Float = 4f,
        val paddingTopPt: Float = 3f,
        val paddingBottomPt: Float = 3f,
        val fontScale: Float = 1f
    )

    private class PptxPlaceholderTemplate(
        val bounds: FloatArray?,
        val listStyles: Map<Int, PptxParaStyle>,
        val bodyProps: PptxBodyProps?,
        val backgroundColorArgb: Int?,
        val borderColorArgb: Int?
    )

    private data class PptxMasterInfo(
        val themeMap: Map<String, Int>,
        val clrMap: Map<String, String>,
        val backgroundColorArgb: Int?,
        val titleStyles: Map<Int, PptxParaStyle>,
        val bodyStyles: Map<Int, PptxParaStyle>,
        val otherStyles: Map<Int, PptxParaStyle>,
        val placeholders: Map<Pair<String, String>, PptxPlaceholderTemplate>,
        val staticElements: List<SlideElement>
    )

    private data class PptxLayoutInfo(
        val master: PptxMasterInfo?,
        val clrMap: Map<String, String>,
        val themeMap: Map<String, Int>,
        val backgroundColorArgb: Int?,
        val showMasterSp: Boolean,
        val placeholders: Map<Pair<String, String>, PptxPlaceholderTemplate>,
        val staticElements: List<SlideElement>
    )

    private data class CoordTransform(
        val offsetX: Double = 0.0,
        val offsetY: Double = 0.0,
        val scaleX: Double = 1.0,
        val scaleY: Double = 1.0
    ) {
        fun mapX(x: Double): Double = offsetX + x * scaleX
        fun mapY(y: Double): Double = offsetY + y * scaleY
        fun mapW(w: Double): Double = w * scaleX
        fun mapH(h: Double): Double = h * scaleY

        fun compose(grpXfrm: Element): CoordTransform {
            val off = findFirstChildLocal(grpXfrm, "off") ?: return this
            val ext = findFirstChildLocal(grpXfrm, "ext") ?: return this
            val chOff = findFirstChildLocal(grpXfrm, "chOff")
            val chExt = findFirstChildLocal(grpXfrm, "chExt")

            val gx = off.getAttribute("x").toDoubleOrNull() ?: return this
            val gy = off.getAttribute("y").toDoubleOrNull() ?: return this
            val gw = ext.getAttribute("cx").toDoubleOrNull()?.takeIf { it > 0.0 } ?: return this
            val gh = ext.getAttribute("cy").toDoubleOrNull()?.takeIf { it > 0.0 } ?: return this

            val cx = chOff?.getAttribute("x")?.toDoubleOrNull() ?: gx
            val cy = chOff?.getAttribute("y")?.toDoubleOrNull() ?: gy
            val cw = chExt?.getAttribute("cx")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: gw
            val ch = chExt?.getAttribute("cy")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: gh

            val childScaleX = (gw / cw) * scaleX
            val childScaleY = (gh / ch) * scaleY
            val childOffsetX = offsetX + (gx - cx * (gw / cw)) * scaleX
            val childOffsetY = offsetY + (gy - cy * (gh / ch)) * scaleY

            return CoordTransform(
                offsetX = childOffsetX,
                offsetY = childOffsetY,
                scaleX = childScaleX,
                scaleY = childScaleY
            )
        }
    }

    private fun loadPptxMaster(
        masterPath: String,
        entries: Map<String, ByteArray>,
        defaultThemeMap: Map<String, Int>,
        masterCache: MutableMap<String, PptxMasterInfo>,
        slideCx: Long,
        slideCy: Long
    ): PptxMasterInfo? {
        masterCache[masterPath]?.let { return it }
        val bytes = entries[masterPath] ?: return null
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return null
        val root = doc.documentElement

        val masterDir = masterPath.substringBeforeLast('/', "ppt/slideMasters")
        val masterFileName = masterPath.substringAfterLast('/')
        val masterRels = entries["$masterDir/_rels/$masterFileName.rels"]
            ?.let { parseRelationships(it, baseDir = masterDir) }
            .orEmpty()

        val themePath = masterRels.values.firstOrNull { it.contains("theme/theme") && it.endsWith(".xml") }
        val themeMap = themePath?.let { entries[it] }?.let(::parseThemeColorMap) ?: defaultThemeMap
        val clrMap = parseClrMap(findFirstChildLocal(root, "clrMap"))
        val bg = parseSlideBackground(root, themeMap, clrMap)

        val txStyles = findFirstChildLocal(root, "txStyles")
        val titleStyles = txStyles?.let { findFirstChildLocal(it, "titleStyle") }
            ?.let { parseListStyle(it, themeMap, clrMap) }.orEmpty()
        val bodyStyles = txStyles?.let { findFirstChildLocal(it, "bodyStyle") }
            ?.let { parseListStyle(it, themeMap, clrMap) }.orEmpty()
        val otherStyles = txStyles?.let { findFirstChildLocal(it, "otherStyle") }
            ?.let { parseListStyle(it, themeMap, clrMap) }.orEmpty()

        val placeholders = mutableMapOf<Pair<String, String>, PptxPlaceholderTemplate>()
        val staticElements = mutableListOf<SlideElement>()
        val spTree = findElementsByLocalName(root, "spTree").firstOrNull()
        if (spTree != null) {
            extractTemplateSpTree(
                spTree = spTree,
                rels = masterRels,
                entries = entries,
                themeMap = themeMap,
                clrMap = clrMap,
                slideCx = slideCx,
                slideCy = slideCy,
                transform = CoordTransform(),
                placeholders = placeholders,
                staticElements = staticElements
            )
        }

        val info = PptxMasterInfo(
            themeMap = themeMap,
            clrMap = clrMap,
            backgroundColorArgb = bg,
            titleStyles = titleStyles,
            bodyStyles = bodyStyles,
            otherStyles = otherStyles,
            placeholders = placeholders,
            staticElements = staticElements
        )
        masterCache[masterPath] = info
        return info
    }

    private fun loadPptxLayout(
        layoutPath: String,
        entries: Map<String, ByteArray>,
        defaultThemeMap: Map<String, Int>,
        masterCache: MutableMap<String, PptxMasterInfo>,
        slideCx: Long,
        slideCy: Long
    ): PptxLayoutInfo? {
        val bytes = entries[layoutPath] ?: return null
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return null
        val root = doc.documentElement

        val layoutDir = layoutPath.substringBeforeLast('/', "ppt/slideLayouts")
        val layoutFileName = layoutPath.substringAfterLast('/')
        val layoutRels = entries["$layoutDir/_rels/$layoutFileName.rels"]
            ?.let { parseRelationships(it, baseDir = layoutDir) }
            .orEmpty()

        val masterPath = layoutRels.values.firstOrNull { it.contains("slideMasters/slideMaster") }
        val master = masterPath?.let {
            loadPptxMaster(it, entries, defaultThemeMap, masterCache, slideCx, slideCy)
        }

        val themeMap = master?.themeMap ?: defaultThemeMap
        val clrMap = parseClrMapOverride(findFirstChildLocal(root, "clrMapOvr"), master?.clrMap ?: DEFAULT_CLR_MAP)
        val showMasterSp = root.getAttribute("showMasterSp").let { it.isBlank() || it == "1" || it.equals("true", true) }
        val bg = parseSlideBackground(root, themeMap, clrMap) ?: master?.backgroundColorArgb

        val placeholders = mutableMapOf<Pair<String, String>, PptxPlaceholderTemplate>()
        val staticElements = mutableListOf<SlideElement>()
        val spTree = findElementsByLocalName(root, "spTree").firstOrNull()
        if (spTree != null) {
            extractTemplateSpTree(
                spTree = spTree,
                rels = layoutRels,
                entries = entries,
                themeMap = themeMap,
                clrMap = clrMap,
                slideCx = slideCx,
                slideCy = slideCy,
                transform = CoordTransform(),
                placeholders = placeholders,
                staticElements = staticElements
            )
        }

        return PptxLayoutInfo(
            master = master,
            clrMap = clrMap,
            themeMap = themeMap,
            backgroundColorArgb = bg,
            showMasterSp = showMasterSp,
            placeholders = placeholders,
            staticElements = staticElements
        )
    }

    private fun extractTemplateSpTree(
        spTree: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        placeholders: MutableMap<Pair<String, String>, PptxPlaceholderTemplate>,
        staticElements: MutableList<SlideElement>
    ) {
        for (child in directChildrenUnwrapped(spTree)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "grpSp" -> {
                    val grpXfrm = findFirstChildLocal(child, "grpSpPr")?.let { findFirstChildLocal(it, "xfrm") }
                    val nextTransform = if (grpXfrm != null) transform.compose(grpXfrm) else transform
                    extractTemplateSpTree(
                        spTree = child,
                        rels = rels,
                        entries = entries,
                        themeMap = themeMap,
                        clrMap = clrMap,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        transform = nextTransform,
                        placeholders = placeholders,
                        staticElements = staticElements
                    )
                }
                "sp" -> {
                    val phEl = findFirstChildLocal(child, "nvSpPr")
                        ?.let { findFirstChildLocal(it, "nvPr") }
                        ?.let { findFirstChildLocal(it, "ph") }
                    val spPr = findFirstChildLocal(child, "spPr")
                    val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy, transform) }
                    val txBody = findFirstChildLocal(child, "txBody")
                    val lstStyle = txBody?.let { findFirstChildLocal(it, "lstStyle") }
                        ?.let { parseListStyle(it, themeMap, clrMap) }.orEmpty()
                    val bodyProps = txBody?.let { findFirstChildLocal(it, "bodyPr") }?.let(::parseBodyProps)
                    val shapeStyle = findFirstChildLocal(child, "style")
                    val fill = spPr?.let { extractFillColor(it, shapeStyle, themeMap, clrMap) }
                    val border = spPr?.let { extractBorderInfo(it, shapeStyle, themeMap, clrMap) }?.first

                    if (phEl != null) {
                        val phType = phEl.getAttribute("type").ifBlank { "body" }
                        val phIdx = phEl.getAttribute("idx")
                        val tpl = PptxPlaceholderTemplate(
                            bounds = bounds,
                            listStyles = lstStyle,
                            bodyProps = bodyProps,
                            backgroundColorArgb = fill,
                            borderColorArgb = border
                        )
                        placeholders[phType to phIdx] = tpl
                        if (phIdx.isNotBlank() && !placeholders.containsKey(phType to "")) {
                            placeholders[phType to ""] = tpl
                        }
                    } else {
                        // Decorative non-placeholder shape on master/layout (header bars, footer graphics, etc.)
                        val element = parsePptxSpElement(
                            spEl = child,
                            themeMap = themeMap,
                            clrMap = clrMap,
                            layoutInfo = null,
                            slideCx = slideCx,
                            slideCy = slideCy,
                            transform = transform,
                            defaultTextColor = resolveSchemeColor("tx1", themeMap, clrMap)
                        )
                        if (element != null) {
                            staticElements.add(element)
                        }
                    }
                }
                "cxnSp" -> {
                    parsePptxConnectorElement(child, themeMap, clrMap, slideCx, slideCy, transform)
                        ?.let(staticElements::add)
                }
                "pic" -> {
                    parsePptxPicElement(child, rels, entries, slideCx, slideCy, transform)
                        ?.let(staticElements::add)
                }
            }
        }
    }

    private fun parseSlideBackground(
        root: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        val cSld = findFirstChildLocal(root, "cSld") ?: root
        val bg = findFirstChildLocal(cSld, "bg") ?: return null
        val bgPr = findFirstChildLocal(bg, "bgPr")
        if (bgPr != null) {
            return extractFillColor(bgPr, null, themeMap, clrMap)
        }
        val bgRef = findFirstChildLocal(bg, "bgRef") ?: return null
        return extractColorContainer(bgRef, themeMap, clrMap)
    }

    private fun parsePptxSlide(
        slideNumber: Int,
        slideBytes: ByteArray,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        defaultThemeMap: Map<String, Int>,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        slideWidthPt: Float,
        slideHeightPt: Float,
        notes: String?
    ): SlideData {
        val doc = parseXml(slideBytes)
        val root = doc.documentElement
        val themeMap = layoutInfo?.themeMap ?: defaultThemeMap
        val clrMap = parseClrMapOverride(
            findFirstChildLocal(root, "clrMapOvr"),
            layoutInfo?.clrMap ?: DEFAULT_CLR_MAP
        )

        val slideBg = parseSlideBackground(root, themeMap, clrMap)
            ?: layoutInfo?.backgroundColorArgb

        val rawTx1 = resolveSchemeColor("tx1", themeMap, clrMap)
        val defaultTextColor = ensureContrastingTextColor(rawTx1, slideBg)

        val elements = mutableListOf<SlideElement>()
        val showMasterSp = root.getAttribute("showMasterSp").let { it.isBlank() || it == "1" || it.equals("true", true) }
        if (showMasterSp && layoutInfo != null) {
            if (layoutInfo.showMasterSp) {
                layoutInfo.master?.staticElements?.let { elements.addAll(it) }
            }
            elements.addAll(layoutInfo.staticElements)
        }

        val spTree = findElementsByLocalName(root, "spTree").firstOrNull()
        if (spTree != null) {
            extractSpTreeElements(
                spTree = spTree,
                slideRels = slideRels,
                entries = entries,
                themeMap = themeMap,
                clrMap = clrMap,
                layoutInfo = layoutInfo,
                slideCx = slideCx,
                slideCy = slideCy,
                transform = CoordTransform(),
                defaultTextColor = defaultTextColor,
                outElements = elements
            )
        }

        return SlideData(
            slideNumber = slideNumber,
            widthPt = slideWidthPt,
            heightPt = slideHeightPt,
            backgroundColorArgb = slideBg,
            defaultTextColorArgb = defaultTextColor,
            elements = elements,
            notes = notes?.takeIf { it.isNotBlank() }
        )
    }

    private fun extractSpTreeElements(
        spTree: Element,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        defaultTextColor: Int?,
        outElements: MutableList<SlideElement>
    ) {
        for (child in directChildrenUnwrapped(spTree)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "grpSp" -> {
                    val grpXfrm = findFirstChildLocal(child, "grpSpPr")?.let { findFirstChildLocal(it, "xfrm") }
                    val nextTransform = if (grpXfrm != null) transform.compose(grpXfrm) else transform
                    extractSpTreeElements(
                        spTree = child,
                        slideRels = slideRels,
                        entries = entries,
                        themeMap = themeMap,
                        clrMap = clrMap,
                        layoutInfo = layoutInfo,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        transform = nextTransform,
                        defaultTextColor = defaultTextColor,
                        outElements = outElements
                    )
                }
                "sp" -> {
                    parsePptxSpElement(
                        spEl = child,
                        themeMap = themeMap,
                        clrMap = clrMap,
                        layoutInfo = layoutInfo,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        transform = transform,
                        defaultTextColor = defaultTextColor
                    )?.let(outElements::add)
                }
                "cxnSp" -> {
                    parsePptxConnectorElement(child, themeMap, clrMap, slideCx, slideCy, transform)
                        ?.let(outElements::add)
                }
                "pic" -> {
                    parsePptxPicElement(child, slideRels, entries, slideCx, slideCy, transform)
                        ?.let(outElements::add)
                }
                "graphicFrame" -> {
                    val xfrmParent = findFirstChildLocal(child, "xfrm")
                        ?.let { extractDirectXfrmBounds(it, slideCx, slideCy, transform) }
                    for (tbl in findElementsByLocalName(child, "tbl")) {
                        val (rows, colWidthsPt) = parseDrawingTable(tbl, themeMap, clrMap)
                        if (rows.isNotEmpty()) {
                            outElements.add(
                                SlideElement.TableElement(
                                    xRatio = xfrmParent?.getOrNull(0),
                                    yRatio = xfrmParent?.getOrNull(1),
                                    wRatio = xfrmParent?.getOrNull(2),
                                    hRatio = xfrmParent?.getOrNull(3),
                                    rows = rows,
                                    columnWidthsPt = colWidthsPt
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun parsePptxSpElement(
        spEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        defaultTextColor: Int?
    ): SlideElement.TextShape? {
        val phEl = findFirstChildLocal(spEl, "nvSpPr")
            ?.let { findFirstChildLocal(it, "nvPr") }
            ?.let { findFirstChildLocal(it, "ph") }
        val phType = phEl?.getAttribute("type").orEmpty()
        val phIdx = phEl?.getAttribute("idx").orEmpty()
        val isPlaceholder = phEl != null
        val isTitle = phType == "title" || phType == "ctrTitle"
        val isFooterOrSlideNum = phType == "sldNum" || phType == "dt" || phType == "ftr"

        val layoutTpl = if (isPlaceholder && layoutInfo != null) {
            val lookupType = phType.ifBlank { "body" }
            layoutInfo.placeholders[lookupType to phIdx]
                ?: layoutInfo.placeholders[lookupType to ""]
                ?: if (phIdx.isNotBlank()) layoutInfo.placeholders.entries.firstOrNull { it.key.second == phIdx }?.value else null
        } else null

        val masterTpl = if (isPlaceholder && layoutInfo?.master != null) {
            val lookupType = phType.ifBlank { "body" }
            layoutInfo.master.placeholders[lookupType to phIdx]
                ?: layoutInfo.master.placeholders[lookupType to ""]
        } else null

        val masterTxStyles = when {
            isTitle -> layoutInfo?.master?.titleStyles.orEmpty()
            phType == "body" || phType == "subTitle" -> layoutInfo?.master?.bodyStyles.orEmpty()
            else -> layoutInfo?.master?.otherStyles.orEmpty()
        }

        val spPr = findFirstChildLocal(spEl, "spPr")
        val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy, transform) }
            ?: layoutTpl?.bounds
            ?: masterTpl?.bounds

        val shapeStyle = findFirstChildLocal(spEl, "style")
        val shapeFill = spPr?.let { extractFillColor(it, shapeStyle, themeMap, clrMap) }
            ?: layoutTpl?.backgroundColorArgb
            ?: masterTpl?.backgroundColorArgb

        val borderInfo = spPr?.let { extractBorderInfo(it, shapeStyle, themeMap, clrMap) }
        val borderColor = borderInfo?.first ?: layoutTpl?.borderColorArgb ?: masterTpl?.borderColorArgb
        val borderWidthDp = borderInfo?.second ?: 1f

        val prstGeom = spPr?.let { findFirstChildLocal(it, "prstGeom") }?.getAttribute("prst").orEmpty()
        val isOval = prstGeom.equals("ellipse", ignoreCase = true)
        val cornerRadiusDp = when {
            prstGeom.equals("roundRect", ignoreCase = true) -> 10f
            prstGeom.equals("rect", ignoreCase = true) -> 0f
            else -> 4f
        }

        val txBody = findFirstChildLocal(spEl, "txBody")
        val bodyProps = txBody?.let { findFirstChildLocal(it, "bodyPr") }?.let(::parseBodyProps)
            ?: layoutTpl?.bodyProps
            ?: masterTpl?.bodyProps
            ?: PptxBodyProps()

        val shapeLstStyle = txBody?.let { findFirstChildLocal(it, "lstStyle") }
            ?.let { parseListStyle(it, themeMap, clrMap) }
            .orEmpty()

        val paragraphs = mutableListOf<SlideParagraph>()
        val autoNumCounters = mutableMapOf<Int, Int>()

        if (txBody != null) {
            val shapeDefaultFont = when {
                isTitle -> 28f
                phType == "subTitle" -> 20f
                isFooterOrSlideNum -> 11f
                else -> null
            }

            val shapeTextContrastFallback = if (shapeFill != null) {
                ensureContrastingTextColor(defaultTextColor, shapeFill)
            } else {
                defaultTextColor
            }

            for (p in directChildrenUnwrapped(txBody).filter { (it.localName ?: it.nodeName.substringAfter(':')) == "p" }) {
                val pPr = findFirstChildLocal(p, "pPr")
                val level = pPr?.getAttribute("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0

                val masterLevelStyle = masterTxStyles[level] ?: PptxParaStyle()
                val masterPhLevelStyle = masterTpl?.listStyles?.get(level) ?: PptxParaStyle()
                val layoutPhLevelStyle = layoutTpl?.listStyles?.get(level) ?: PptxParaStyle()
                val shapeLevelStyle = shapeLstStyle[level] ?: PptxParaStyle()
                val inlineParaStyle = pPr?.let { parsePptxPPr(it, themeMap, clrMap) } ?: PptxParaStyle()

                val effectivePara = masterLevelStyle
                    .merge(masterPhLevelStyle)
                    .merge(layoutPhLevelStyle)
                    .merge(shapeLevelStyle)
                    .merge(inlineParaStyle)

                val fontDefault = effectivePara.defRPr.fontSizePt ?: shapeDefaultFont
                val defaultRunColor = effectivePara.defRPr.textColorArgb ?: shapeTextContrastFallback

                val spans = extractDrawingRuns(
                    pEl = p,
                    themeMap = themeMap,
                    clrMap = clrMap,
                    inheritedDefaults = effectivePara.defRPr.copy(
                        fontSizePt = fontDefault,
                        textColorArgb = defaultRunColor
                    ),
                    fontScaleMultiplier = bodyProps.fontScale
                )
                val combined = spans.joinToString("") { it.text }
                if (combined.isBlank()) continue

                val hasBuNone = pPr?.let { findFirstChildLocal(it, "buNone") } != null
                val isBullet = !isTitle && !isFooterOrSlideNum && !hasBuNone && (
                    effectivePara.isBullet == true ||
                        (effectivePara.isBullet == null && phType == "body")
                    )
                val bulletChar = when {
                    effectivePara.isAutoNum -> {
                        val next = (autoNumCounters[level] ?: 0) + 1
                        autoNumCounters[level] = next
                        "$next."
                    }
                    else -> effectivePara.bulletChar ?: "•"
                }

                val align = effectivePara.align
                    ?: if (phType == "ctrTitle") DocTextAlign.CENTER else DocTextAlign.START

                paragraphs.add(
                    SlideParagraph(
                        spans = spans,
                        align = align,
                        indentLevel = level.coerceIn(0, 5),
                        isBullet = isBullet,
                        bulletChar = bulletChar
                    )
                )
            }
        }

        if (paragraphs.isEmpty() && shapeFill == null && borderColor == null) return null

        return SlideElement.TextShape(
            xRatio = bounds?.getOrNull(0),
            yRatio = bounds?.getOrNull(1),
            wRatio = bounds?.getOrNull(2),
            hRatio = bounds?.getOrNull(3),
            backgroundColorArgb = shapeFill,
            borderColorArgb = borderColor,
            borderWidthDp = borderWidthDp,
            cornerRadiusDp = cornerRadiusDp,
            isOval = isOval,
            verticalAlign = bodyProps.verticalAlign,
            paddingLeftPt = bodyProps.paddingLeftPt,
            paddingRightPt = bodyProps.paddingRightPt,
            paddingTopPt = bodyProps.paddingTopPt,
            paddingBottomPt = bodyProps.paddingBottomPt,
            paragraphs = paragraphs
        )
    }

    private fun parsePptxConnectorElement(
        cxnEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform
    ): SlideElement.TextShape? {
        val spPr = findFirstChildLocal(cxnEl, "spPr") ?: return null
        val bounds = extractXfrmBounds(spPr, slideCx, slideCy, transform) ?: return null
        val styleEl = findFirstChildLocal(cxnEl, "style")
        val borderInfo = extractBorderInfo(spPr, styleEl, themeMap, clrMap) ?: return null
        val lineColor = borderInfo.first

        // Ensure hairline connectors remain visible on thin lines
        val wRatio = bounds[2].coerceAtLeast(0.004f)
        val hRatio = bounds[3].coerceAtLeast(0.004f)

        return SlideElement.TextShape(
            xRatio = bounds[0],
            yRatio = bounds[1],
            wRatio = wRatio,
            hRatio = hRatio,
            backgroundColorArgb = lineColor,
            cornerRadiusDp = 0f,
            paddingLeftPt = 0f,
            paddingRightPt = 0f,
            paddingTopPt = 0f,
            paddingBottomPt = 0f,
            paragraphs = emptyList()
        )
    }

    private fun parsePptxPicElement(
        picEl: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform
    ): SlideElement.ImageElement? {
        val spPr = findFirstChildLocal(picEl, "spPr")
        val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy, transform) }
        val blip = findElementsByLocalName(picEl, "blip").firstOrNull()
        val rId = blip?.attributeLocalOrNs("embed") ?: blip?.attributeLocalOrNs("link")
        val targetPath = rId?.let { rels[it] }
        val imgBytes = targetPath?.let { entries[it] } ?: return null
        return SlideElement.ImageElement(
            xRatio = bounds?.getOrNull(0),
            yRatio = bounds?.getOrNull(1),
            wRatio = bounds?.getOrNull(2),
            hRatio = bounds?.getOrNull(3),
            bytes = imgBytes
        )
    }

    private fun parseListStyle(
        lstStyleEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Map<Int, PptxParaStyle> {
        val map = mutableMapOf<Int, PptxParaStyle>()
        for (lvl in 1..9) {
            val lvlEl = findFirstChildLocal(lstStyleEl, "lvl${lvl}pPr") ?: continue
            map[lvl - 1] = parsePptxPPr(lvlEl, themeMap, clrMap)
        }
        return map
    }

    private fun parsePptxPPr(
        pPr: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): PptxParaStyle {
        val align = when (pPr.getAttribute("algn").lowercase()) {
            "ctr" -> DocTextAlign.CENTER
            "r" -> DocTextAlign.END
            "just" -> DocTextAlign.JUSTIFY
            "l" -> DocTextAlign.START
            else -> null
        }
        val hasBuNone = findFirstChildLocal(pPr, "buNone") != null
        val buCharEl = findFirstChildLocal(pPr, "buChar")
        val buAutoNum = findFirstChildLocal(pPr, "buAutoNum") != null
        val isBullet = when {
            hasBuNone -> false
            buCharEl != null || buAutoNum -> true
            else -> null
        }
        val bulletChar = buCharEl?.getAttribute("char")?.takeIf { it.isNotBlank() }
        val defRPr = findFirstChildLocal(pPr, "defRPr")?.let { parsePptxRPr(it, themeMap, clrMap) }
            ?: PptxRunDefaults()

        return PptxParaStyle(
            align = align,
            isBullet = isBullet,
            bulletChar = bulletChar,
            isAutoNum = buAutoNum,
            defRPr = defRPr
        )
    }

    private fun parsePptxRPr(
        rPr: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): PptxRunDefaults {
        val bAttr = rPr.getAttribute("b")
        val bold = when {
            bAttr == "1" || bAttr.equals("true", true) -> true
            bAttr == "0" || bAttr.equals("false", true) -> false
            else -> null
        }
        val iAttr = rPr.getAttribute("i")
        val italic = when {
            iAttr == "1" || iAttr.equals("true", true) -> true
            iAttr == "0" || iAttr.equals("false", true) -> false
            else -> null
        }
        val uAttr = rPr.getAttribute("u")
        val underline = when {
            uAttr.isNotEmpty() && uAttr != "none" -> true
            uAttr == "none" -> false
            else -> null
        }
        val strikeAttr = rPr.getAttribute("strike")
        val strike = when {
            strikeAttr.isNotEmpty() && strikeAttr != "noStrike" -> true
            strikeAttr == "noStrike" -> false
            else -> null
        }
        val szPt = rPr.getAttribute("sz").toFloatOrNull()?.div(100f)?.coerceIn(7f, 72f)
        val color = findFirstChildLocal(rPr, "solidFill")?.let { extractDrawingSolidColor(it, themeMap, clrMap) }
        val latinFont = findFirstChildLocal(rPr, "latin")?.getAttribute("typeface")?.takeIf { it.isNotBlank() }
        return PptxRunDefaults(
            bold = bold,
            italic = italic,
            underline = underline,
            strike = strike,
            fontSizePt = szPt,
            textColorArgb = color,
            fontFamily = latinFont?.let(::classifyFontFamily)
        )
    }

    private fun parseBodyProps(bodyPr: Element): PptxBodyProps {
        val vAlign = when (bodyPr.getAttribute("anchor").lowercase()) {
            "ctr" -> SlideVerticalAlign.CENTER
            "b" -> SlideVerticalAlign.BOTTOM
            else -> SlideVerticalAlign.TOP
        }
        val lIns = bodyPr.getAttribute("lIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 4f
        val rIns = bodyPr.getAttribute("rIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 4f
        val tIns = bodyPr.getAttribute("tIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3f
        val bIns = bodyPr.getAttribute("bIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3f
        val normAutofit = findFirstChildLocal(bodyPr, "normAutofit")
        val fontScale = normAutofit?.getAttribute("fontScale")?.toFloatOrNull()
            ?.div(100_000f)?.coerceIn(0.45f, 1.0f) ?: 1f
        return PptxBodyProps(
            verticalAlign = vAlign,
            paddingLeftPt = lIns,
            paddingRightPt = rIns,
            paddingTopPt = tIns,
            paddingBottomPt = bIns,
            fontScale = fontScale
        )
    }

    private fun extractFillColor(
        spPr: Element,
        styleEl: Element?,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        if (findFirstChildLocal(spPr, "noFill") != null) return null
        findFirstChildLocal(spPr, "solidFill")?.let {
            return extractDrawingSolidColor(it, themeMap, clrMap)
        }
        findFirstChildLocal(spPr, "gradFill")?.let { grad ->
            val stops = findElementsByLocalName(grad, "gs")
            val chosen = stops.getOrNull(stops.size / 2) ?: stops.firstOrNull()
            val stopColor = chosen?.let { extractColorContainer(it, themeMap, clrMap) }
            if (stopColor != null) return stopColor
        }
        val fillRef = styleEl?.let { findFirstChildLocal(it, "fillRef") }
        if (fillRef != null && fillRef.getAttribute("idx") != "0") {
            return extractColorContainer(fillRef, themeMap, clrMap)
        }
        return null
    }

    private fun extractBorderInfo(
        spPr: Element,
        styleEl: Element?,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Pair<Int, Float>? {
        val ln = findFirstChildLocal(spPr, "ln")
        if (ln != null) {
            if (findFirstChildLocal(ln, "noFill") != null) return null
            val color = findFirstChildLocal(ln, "solidFill")
                ?.let { extractDrawingSolidColor(it, themeMap, clrMap) }
            if (color != null) {
                val widthDp = ln.getAttribute("w").toFloatOrNull()?.div(12_700f)?.coerceIn(0.5f, 6f) ?: 1f
                return color to widthDp
            }
        }
        val lnRef = styleEl?.let { findFirstChildLocal(it, "lnRef") }
        if (lnRef != null && lnRef.getAttribute("idx") != "0") {
            val color = extractColorContainer(lnRef, themeMap, clrMap)
            if (color != null) return color to 1f
        }
        return null
    }

    private fun extractXfrmBounds(
        spPr: Element,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform = CoordTransform()
    ): FloatArray? {
        val xfrm = findFirstChildLocal(spPr, "xfrm") ?: return null
        return extractDirectXfrmBounds(xfrm, slideCx, slideCy, transform)
    }

    private fun extractDirectXfrmBounds(
        xfrm: Element,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform = CoordTransform()
    ): FloatArray? {
        val off = findFirstChildLocal(xfrm, "off") ?: return null
        val ext = findFirstChildLocal(xfrm, "ext") ?: return null
        val x = off.getAttribute("x").toDoubleOrNull() ?: return null
        val y = off.getAttribute("y").toDoubleOrNull() ?: return null
        val w = ext.getAttribute("cx").toDoubleOrNull() ?: return null
        val h = ext.getAttribute("cy").toDoubleOrNull() ?: return null
        if (slideCx <= 0 || slideCy <= 0) return null

        val worldX = transform.mapX(x)
        val worldY = transform.mapY(y)
        val worldW = transform.mapW(w)
        val worldH = transform.mapH(h)

        return floatArrayOf(
            (worldX / slideCx).toFloat().coerceIn(0f, 0.98f),
            (worldY / slideCy).toFloat().coerceIn(0f, 0.98f),
            (worldW / slideCx).toFloat().coerceIn(0.004f, 1f),
            (worldH / slideCy).toFloat().coerceIn(0.004f, 1f)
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
                val text = extractDrawingRuns(p, emptyMap(), DEFAULT_CLR_MAP).joinToString("") { it.text }.trim()
                if (text.isNotEmpty()) paragraphs.add(text)
            }
        }
        return paragraphs.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private fun extractDrawingRuns(
        pEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        inheritedDefaults: PptxRunDefaults = PptxRunDefaults(),
        fontScaleMultiplier: Float = 1f
    ): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        for (child in directChildrenUnwrapped(pEl)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "r" -> {
                    val rPr = findFirstChildLocal(child, "rPr")
                    val inline = rPr?.let { parsePptxRPr(it, themeMap, clrMap) } ?: PptxRunDefaults()
                    val effective = inheritedDefaults.merge(inline)
                    val highlight = rPr?.let { findFirstChildLocal(it, "highlight") }
                        ?.let { extractColorContainer(it, themeMap, clrMap) }
                    val szPt = effective.fontSizePt?.let { (it * fontScaleMultiplier).coerceIn(7f, 72f) }
                    val text = findFirstChildLocal(child, "t")?.textContent.orEmpty()
                    if (text.isNotEmpty()) {
                        spans.add(
                            RichTextSpan(
                                text = text,
                                bold = effective.bold == true,
                                italic = effective.italic == true,
                                underline = effective.underline == true,
                                strikethrough = effective.strike == true,
                                fontSizeSp = szPt,
                                textColorArgb = effective.textColorArgb,
                                highlightColorArgb = highlight,
                                fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT
                            )
                        )
                    }
                }
                "br" -> spans.add(RichTextSpan(text = "\n"))
                "fld" -> {
                    val rPr = findFirstChildLocal(child, "rPr")
                    val inline = rPr?.let { parsePptxRPr(it, themeMap, clrMap) } ?: PptxRunDefaults()
                    val effective = inheritedDefaults.merge(inline)
                    val text = findFirstChildLocal(child, "t")?.textContent.orEmpty()
                    if (text.isNotEmpty()) {
                        spans.add(
                            RichTextSpan(
                                text = text,
                                bold = effective.bold == true,
                                italic = effective.italic == true,
                                underline = effective.underline == true,
                                strikethrough = effective.strike == true,
                                fontSizeSp = effective.fontSizePt?.let { (it * fontScaleMultiplier).coerceIn(7f, 72f) },
                                textColorArgb = effective.textColorArgb,
                                fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT
                            )
                        )
                    }
                }
            }
        }
        return mergeAdjacentSpans(spans)
    }

    private fun parseDrawingTable(
        tblEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Pair<List<DocTableRow>, List<Float>> {
        val tblGrid = findFirstChildLocal(tblEl, "tblGrid")
        val colWidthsPt = tblGrid?.let { grid ->
            findElementsByLocalName(grid, "gridCol").mapNotNull { col ->
                col.getAttribute("w").toFloatOrNull()?.div(12_700f)?.coerceIn(28f, 600f)
            }
        }.orEmpty()

        val rows = mutableListOf<DocTableRow>()
        for (tr in directChildrenUnwrapped(tblEl).filter { (it.localName ?: it.nodeName.substringAfter(':')) == "tr" }) {
            val cells = mutableListOf<DocTableCell>()
            for (tc in directChildrenUnwrapped(tr).filter { (it.localName ?: it.nodeName.substringAfter(':')) == "tc" }) {
                if (tc.getAttribute("hMerge") == "1" || tc.getAttribute("hMerge").equals("true", true)) {
                    continue
                }
                val isVMerge = tc.getAttribute("vMerge") == "1" || tc.getAttribute("vMerge").equals("true", true)
                val gridSpan = tc.getAttribute("gridSpan").toIntOrNull()?.coerceAtLeast(1) ?: 1
                val rowSpan = tc.getAttribute("rowSpan").toIntOrNull()?.coerceAtLeast(1) ?: 1

                val tcPr = findFirstChildLocal(tc, "tcPr")
                val bg = tcPr?.let { extractFillColor(it, null, themeMap, clrMap) }
                val borderTop = if (isVMerge) null else tcPr?.let { findFirstChildLocal(it, "lnT") }?.let { extractLineColor(it, themeMap, clrMap) } ?: 0xFFCBD5E1.toInt()
                val borderBottom = tcPr?.let { findFirstChildLocal(it, "lnB") }?.let { extractLineColor(it, themeMap, clrMap) } ?: 0xFFCBD5E1.toInt()
                val borderLeft = tcPr?.let { findFirstChildLocal(it, "lnL") }?.let { extractLineColor(it, themeMap, clrMap) } ?: 0xFFCBD5E1.toInt()
                val borderRight = tcPr?.let { findFirstChildLocal(it, "lnR") }?.let { extractLineColor(it, themeMap, clrMap) } ?: 0xFFCBD5E1.toInt()

                val cellBlocks = findElementsByLocalName(tc, "p").mapNotNull { p ->
                    val pPr = findFirstChildLocal(p, "pPr")
                    val align = when (pPr?.getAttribute("algn")?.lowercase()) {
                        "ctr" -> DocTextAlign.CENTER
                        "r" -> DocTextAlign.END
                        "just" -> DocTextAlign.JUSTIFY
                        else -> DocTextAlign.START
                    }
                    val spans = extractDrawingRuns(
                        pEl = p,
                        themeMap = themeMap,
                        clrMap = clrMap,
                        inheritedDefaults = PptxRunDefaults(fontSizePt = 12f)
                    )
                    if (spans.isEmpty()) null
                    else WordBlock.Paragraph(spans = spans, align = align, spacingAfterDp = 2f)
                }
                cells.add(
                    DocTableCell(
                        blocks = cellBlocks.ifEmpty {
                            listOf(WordBlock.Paragraph(spans = listOf(RichTextSpan("")), spacingAfterDp = 0f))
                        },
                        backgroundColorArgb = bg,
                        borderColorArgb = 0xFFCBD5E1.toInt(),
                        borderTopArgb = borderTop,
                        borderBottomArgb = borderBottom,
                        borderLeftArgb = borderLeft,
                        borderRightArgb = borderRight,
                        colSpan = gridSpan,
                        rowSpan = rowSpan,
                        verticalMergeContinue = isVMerge
                    )
                )
            }
            if (cells.isNotEmpty()) rows.add(DocTableRow(cells))
        }
        return rows to colWidthsPt
    }

    private fun extractLineColor(
        lnEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        if (findFirstChildLocal(lnEl, "noFill") != null) return null
        return findFirstChildLocal(lnEl, "solidFill")?.let { extractDrawingSolidColor(it, themeMap, clrMap) }
    }

    // endregion

    // region Color & Theme utilities

    private val DEFAULT_CLR_MAP = mapOf(
        "bg1" to "lt1",
        "tx1" to "dk1",
        "bg2" to "lt2",
        "tx2" to "dk2",
        "accent1" to "accent1",
        "accent2" to "accent2",
        "accent3" to "accent3",
        "accent4" to "accent4",
        "accent5" to "accent5",
        "accent6" to "accent6",
        "hlink" to "hlink",
        "folHlink" to "folHlink"
    )

    private val THEME_COLOR_ORDER = listOf(
        "lt1", "dk1", "lt2", "dk2",
        "accent1", "accent2", "accent3", "accent4", "accent5", "accent6",
        "hlink", "folHlink"
    )

    private fun parseClrMap(clrMapEl: Element?): Map<String, String> {
        if (clrMapEl == null) return DEFAULT_CLR_MAP
        val map = DEFAULT_CLR_MAP.toMutableMap()
        DEFAULT_CLR_MAP.keys.forEach { key ->
            val mapped = clrMapEl.getAttribute(key)
            if (mapped.isNotBlank()) map[key] = mapped
        }
        return map
    }

    private fun parseClrMapOverride(clrMapOvrEl: Element?, base: Map<String, String>): Map<String, String> {
        if (clrMapOvrEl == null) return base
        val overrideEl = findFirstChildLocal(clrMapOvrEl, "overrideClrMapping") ?: return base
        val map = base.toMutableMap()
        DEFAULT_CLR_MAP.keys.forEach { key ->
            val mapped = overrideEl.getAttribute(key)
            if (mapped.isNotBlank()) map[key] = mapped
        }
        return map
    }

    private fun parseThemeColors(bytes: ByteArray): List<Int> {
        val map = parseThemeColorMap(bytes)
        if (map.isEmpty()) return emptyList()
        return THEME_COLOR_ORDER.map { tag ->
            map[tag] ?: when (tag) {
                "lt1" -> 0xFFFFFFFF.toInt()
                "dk1" -> 0xFF000000.toInt()
                else -> 0xFF3F51B5.toInt()
            }
        }
    }

    private fun parseThemeColorMap(bytes: ByteArray): Map<String, Int> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val clrScheme = findElementsByLocalName(doc.documentElement, "clrScheme").firstOrNull()
            ?: return emptyMap()
        val result = mutableMapOf<String, Int>()
        for (tag in THEME_COLOR_ORDER) {
            val el = findFirstChildLocal(clrScheme, tag)
            val srgb = el?.let { findFirstChildLocal(it, "srgbClr") }?.getAttribute("val")
            val sysClr = el?.let { findFirstChildLocal(it, "sysClr") }?.getAttribute("lastClr")
            val resolved = parseRgbHex(srgb ?: sysClr) ?: when (tag) {
                "lt1" -> 0xFFFFFFFF.toInt()
                "dk1" -> 0xFF000000.toInt()
                else -> 0xFF3F51B5.toInt()
            }
            result[tag] = resolved
        }
        // Convenience Word aliases
        result["light1"] = result["lt1"] ?: 0xFFFFFFFF.toInt()
        result["dark1"] = result["dk1"] ?: 0xFF000000.toInt()
        result["light2"] = result["lt2"] ?: 0xFFF1F5F9.toInt()
        result["dark2"] = result["dk2"] ?: 0xFF1E293B.toInt()
        result["background1"] = result["light1"]!!
        result["text1"] = result["dark1"]!!
        result["background2"] = result["light2"]!!
        result["text2"] = result["dark2"]!!
        result["hyperlink"] = result["hlink"] ?: 0xFF2563EB.toInt()
        result["followedHyperlink"] = result["folHlink"] ?: 0xFF7C3AED.toInt()
        return result
    }

    private fun resolveSchemeColor(
        schemeName: String,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        val mapped = clrMap[schemeName] ?: schemeName
        return themeMap[mapped] ?: themeMap[schemeName] ?: when (mapped) {
            "lt1", "bg1" -> 0xFFFFFFFF.toInt()
            "dk1", "tx1" -> 0xFF000000.toInt()
            else -> null
        }
    }

    private fun ensureContrastingTextColor(textColorArgb: Int?, bgColorArgb: Int?): Int? {
        if (bgColorArgb == null) return textColorArgb
        val bgLum = relativeLuminance(bgColorArgb)
        val candidate = textColorArgb ?: 0xFF1A1C20.toInt()
        val txtLum = relativeLuminance(candidate)
        val brighter = maxOf(bgLum, txtLum)
        val darker = minOf(bgLum, txtLum)
        val contrast = (brighter + 0.05) / (darker + 0.05)
        if (contrast >= 2.2) return textColorArgb
        return if (bgLum < 0.35) 0xFFFFFFFF.toInt() else 0xFF1A1C20.toInt()
    }

    private fun relativeLuminance(argb: Int): Double {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun parseWordColorElement(colorEl: Element, themeColorMap: Map<String, Int>): Int? {
        parseWordHexColor(colorEl.attributeLocalOrNs("val"))?.let { return it }
        return resolveWordThemeAttribute(colorEl, "themeColor", "themeTint", "themeShade", themeColorMap)
    }

    private fun resolveWordThemeAttribute(
        el: Element,
        colorAttr: String,
        tintAttr: String,
        shadeAttr: String,
        themeColorMap: Map<String, Int>
    ): Int? {
        val themeKey = el.attributeLocalOrNs(colorAttr) ?: return null
        val base = themeColorMap[themeKey] ?: return null
        val tintHex = el.attributeLocalOrNs(tintAttr)
        val shadeHex = el.attributeLocalOrNs(shadeAttr)
        if (tintHex != null) {
            val tVal = tintHex.toIntOrNull(16)
            if (tVal != null) {
                val tint = (1.0 - tVal / 255.0).coerceIn(0.0, 1.0)
                return applyColorTint(base, tint)
            }
        }
        if (shadeHex != null) {
            val sVal = shadeHex.toIntOrNull(16)
            if (sVal != null) {
                val shade = -(1.0 - sVal / 255.0).coerceIn(0.0, 1.0)
                return applyColorTint(base, shade)
            }
        }
        return base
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

    private fun extractDrawingSolidColor(
        solidFillEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String> = DEFAULT_CLR_MAP
    ): Int? {
        return extractColorContainer(solidFillEl, themeMap, clrMap)
    }

    private fun extractColorContainer(
        containerEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        findFirstChildLocal(containerEl, "srgbClr")?.let { srgb ->
            val base = parseRgbHex(srgb.getAttribute("val")) ?: return null
            return applyDrawingColorModifiers(base, srgb)
        }
        findFirstChildLocal(containerEl, "schemeClr")?.let { scheme ->
            val valName = scheme.getAttribute("val")
            if (valName == "phClr") return null
            val base = resolveSchemeColor(valName, themeMap, clrMap) ?: return null
            return applyDrawingColorModifiers(base, scheme)
        }
        findFirstChildLocal(containerEl, "sysClr")?.let { sys ->
            val base = parseRgbHex(sys.getAttribute("lastClr")) ?: return null
            return applyDrawingColorModifiers(base, sys)
        }
        findFirstChildLocal(containerEl, "prstClr")?.let { prst ->
            val base = parsePresetColor(prst.getAttribute("val")) ?: return null
            return applyDrawingColorModifiers(base, prst)
        }
        return null
    }

    private fun applyDrawingColorModifiers(baseArgb: Int, colorNode: Element): Int {
        var result = baseArgb
        val lumMod = findFirstChildLocal(colorNode, "lumMod")?.getAttribute("val")?.toDoubleOrNull()
        val lumOff = findFirstChildLocal(colorNode, "lumOff")?.getAttribute("val")?.toDoubleOrNull()
        if (lumMod != null || lumOff != null) {
            val mod = (lumMod ?: 100_000.0) / 100_000.0
            val off = (lumOff ?: 0.0) / 100_000.0
            val r = (((result ushr 16) and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            val g = (((result ushr 8) and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            val b = ((result and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            result = (result and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        val tint = findFirstChildLocal(colorNode, "tint")?.getAttribute("val")?.toDoubleOrNull()
        if (tint != null) {
            val t = (1.0 - tint / 100_000.0).coerceIn(0.0, 1.0)
            result = applyColorTint(result, t)
        }
        val shade = findFirstChildLocal(colorNode, "shade")?.getAttribute("val")?.toDoubleOrNull()
        if (shade != null) {
            val s = -(1.0 - shade / 100_000.0).coerceIn(0.0, 1.0)
            result = applyColorTint(result, s)
        }
        val alpha = findFirstChildLocal(colorNode, "alpha")?.getAttribute("val")?.toIntOrNull()
        if (alpha != null) {
            val aByte = ((alpha / 100_000f) * 255f).roundToInt().coerceIn(0, 255)
            result = (aByte shl 24) or (result and 0x00FFFFFF)
        }
        return result
    }

    private fun parsePresetColor(name: String): Int? {
        return when (name.lowercase()) {
            "white" -> 0xFFFFFFFF.toInt()
            "black" -> 0xFF000000.toInt()
            "red" -> 0xFFFF0000.toInt()
            "green" -> 0xFF008000.toInt()
            "blue" -> 0xFF0000FF.toInt()
            "yellow" -> 0xFFFFFF00.toInt()
            "gray", "grey" -> 0xFF808080.toInt()
            "lightgray", "lightgrey" -> 0xFFD3D3D3.toInt()
            "darkgray", "darkgrey" -> 0xFFA9A9A9.toInt()
            else -> null
        }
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

    private fun directChildrenUnwrapped(parent: Element): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val name = el.localName ?: el.nodeName.substringAfter(':')
            if (name == "AlternateContent") {
                val chosen = findFirstChildLocal(el, "Choice")
                    ?: findFirstChildLocal(el, "Fallback")
                if (chosen != null) {
                    out.addAll(directChildrenUnwrapped(chosen))
                }
            } else {
                out.add(el)
            }
        }
        return out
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
