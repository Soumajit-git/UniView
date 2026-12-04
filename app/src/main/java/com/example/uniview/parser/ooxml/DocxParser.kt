package com.example.uniview.parser.ooxml

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.FillStyle
import com.example.uniview.model.GradientStop
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideParagraph
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.DEFAULT_CLR_MAP
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.RelEntry
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.attributeLocalOrNs
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.classifyFontFamily
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.directChildrenUnwrapped
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.extractColorContainer
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.extractDrawingSolidColor
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findElementsByLocalName
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findFirstChildLocal
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.mergeAdjacentSpans
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseNamedHighlightColor
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseRelationshipsWithTypes
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseThemeColorMap
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseWordColorElement
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseWordHexColor
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseXml
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.partRelsPath
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.readZipEntries
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.resolveWordThemeAttribute
import org.w3c.dom.Element
import java.io.InputStream
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object DocxParser {

    private val BEHIND_ZINDEX_REGEX = Regex("""z-index\s*:\s*-""")

    private class DocxBackgroundCollector(
        var fillStyle: FillStyle? = null
    )

    private class DocxParagraphBehindHolder(
        var behindShapeBgArgb: Int? = null
    )

    private class DocxFieldState(
        val instrText: StringBuilder = StringBuilder(),
        var inInstr: Boolean = true,
        var isHyperlink: Boolean = false,
        var hasDisplayText: Boolean = false
    )

    private data class DocxRunStyle(
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val strike: Boolean? = null,
        val fontSizeSp: Float? = null,
        val textColorArgb: Int? = null,
        val highlightColorArgb: Int? = null,
        val fontFamily: DocFontFamily? = null,
        val superscript: Boolean? = null,
        val subscript: Boolean? = null
    ) {
        fun merge(over: DocxRunStyle): DocxRunStyle = DocxRunStyle(
            bold = over.bold ?: bold,
            italic = over.italic ?: italic,
            underline = over.underline ?: underline,
            strike = over.strike ?: strike,
            fontSizeSp = over.fontSizeSp ?: fontSizeSp,
            textColorArgb = over.textColorArgb ?: textColorArgb,
            highlightColorArgb = over.highlightColorArgb ?: highlightColorArgb,
            fontFamily = over.fontFamily ?: fontFamily,
            superscript = over.superscript ?: superscript,
            subscript = over.subscript ?: subscript
        )
    }

    private data class DocxParaStyle(
        val align: DocTextAlign? = null,
        val spacingBeforeDp: Float? = null,
        val spacingAfterDp: Float? = null,
        val lineSpacingMultiplier: Float? = null,
        val firstLineIndentDp: Float? = null,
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
            lineSpacingMultiplier = over.lineSpacingMultiplier ?: lineSpacingMultiplier,
            firstLineIndentDp = over.firstLineIndentDp ?: firstLineIndentDp,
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

    private data class DocxTableCondStyle(
        val paraStyle: DocxParaStyle = DocxParaStyle(),
        val cellBgArgb: Int? = null,
        val borders: DocxTableBorders = DocxTableBorders()
    )

    private data class DocxRawStyle(
        val styleId: String,
        val type: String,
        val basedOn: String?,
        val paraStyle: DocxParaStyle,
        val tableBorders: DocxTableBorders,
        val tableCondStyles: Map<String, DocxTableCondStyle> = emptyMap()
    )

    private class DocxStylesContext(
        val defaultParaStyle: DocxParaStyle = DocxParaStyle(),
        val defaultParaStyleId: String? = null,
        val paraStyles: Map<String, DocxParaStyle> = emptyMap(),
        val charStyles: Map<String, DocxRunStyle> = emptyMap(),
        val tableBorders: Map<String, DocxTableBorders> = emptyMap(),
        val tableCondStyles: Map<String, Map<String, DocxTableCondStyle>> = emptyMap()
    )

    fun parse(inputStream: InputStream): RenderedDocument.Word {
        val entries = readZipEntries(inputStream)
        val documentBytes = entries["word/document.xml"]
            ?: throw CorruptedDocumentException("Invalid DOCX structure: missing word/document.xml")

        val docRelEntries = entries["word/_rels/document.xml.rels"]
            ?.let { parseRelationshipsWithTypes(it, baseDir = "word") }
            .orEmpty()
        val docRels = docRelEntries.mapValues { it.value.targetPath }
        val hyperlinkIds = docRelEntries.values
            .filter { it.type.endsWith("/hyperlink") || it.type.contains("hyperlink", ignoreCase = true) }
            .map { it.id }
            .toSet()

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

        val bgCollector = DocxBackgroundCollector(
            fillStyle = parseDocxBackgroundElement(
                docRoot = doc.documentElement,
                themeColorMap = themeColorMap,
                docRels = docRels,
                entries = entries
            )
        )

        val blocks = mutableListOf<WordBlock>()
        val listCounters = mutableMapOf<Pair<String, Int>, Int>()

        extractDocxBlocks(
            container = body,
            styles = stylesContext,
            themeColorMap = themeColorMap,
            numberingFormats = numberingFormats,
            docRels = docRels,
            hyperlinkIds = hyperlinkIds,
            entries = entries,
            listCounters = listCounters,
            outBlocks = blocks,
            bgCollector = bgCollector,
            isHeaderOrFooter = false
        )

        val headerTargets = resolveDocxHeaderFooterPaths(
            body = body,
            docRelEntries = docRelEntries,
            refLocalName = "headerReference",
            relTypeSuffix = "/header"
        )
        val footerTargets = resolveDocxHeaderFooterPaths(
            body = body,
            docRelEntries = docRelEntries,
            refLocalName = "footerReference",
            relTypeSuffix = "/footer"
        )

        val headerBlocks = mutableListOf<WordBlock>()
        for (headerPath in headerTargets) {
            val hBytes = entries[headerPath] ?: continue
            val hRelEntries = entries[partRelsPath(headerPath)]
                ?.let { parseRelationshipsWithTypes(it, baseDir = headerPath.substringBeforeLast('/', "word")) }
                .orEmpty()
            val mergedRels = docRels + hRelEntries.mapValues { it.value.targetPath }
            val mergedHyperlinks = hyperlinkIds + hRelEntries.values
                .filter { it.type.endsWith("/hyperlink") || it.type.contains("hyperlink", ignoreCase = true) }
                .map { it.id }
            val hDoc = runCatching { parseXml(hBytes) }.getOrNull() ?: continue
            extractDocxBlocks(
                container = hDoc.documentElement,
                styles = stylesContext,
                themeColorMap = themeColorMap,
                numberingFormats = numberingFormats,
                docRels = mergedRels,
                hyperlinkIds = mergedHyperlinks,
                entries = entries,
                listCounters = listCounters,
                outBlocks = headerBlocks,
                bgCollector = bgCollector,
                isHeaderOrFooter = true
            )
        }

        val footerBlocks = mutableListOf<WordBlock>()
        for (footerPath in footerTargets) {
            val fBytes = entries[footerPath] ?: continue
            val fRelEntries = entries[partRelsPath(footerPath)]
                ?.let { parseRelationshipsWithTypes(it, baseDir = footerPath.substringBeforeLast('/', "word")) }
                .orEmpty()
            val mergedRels = docRels + fRelEntries.mapValues { it.value.targetPath }
            val mergedHyperlinks = hyperlinkIds + fRelEntries.values
                .filter { it.type.endsWith("/hyperlink") || it.type.contains("hyperlink", ignoreCase = true) }
                .map { it.id }
            val fDoc = runCatching { parseXml(fBytes) }.getOrNull() ?: continue
            extractDocxBlocks(
                container = fDoc.documentElement,
                styles = stylesContext,
                themeColorMap = themeColorMap,
                numberingFormats = numberingFormats,
                docRels = mergedRels,
                hyperlinkIds = mergedHyperlinks,
                entries = entries,
                listCounters = listCounters,
                outBlocks = footerBlocks,
                bgCollector = bgCollector,
                isHeaderOrFooter = true
            )
        }

        val footnotePath = docRelEntries.values.firstOrNull { it.type.endsWith("/footnotes") }?.targetPath
            ?: "word/footnotes.xml"
        val endnotePath = docRelEntries.values.firstOrNull { it.type.endsWith("/endnotes") }?.targetPath
            ?: "word/endnotes.xml"
        val notesBlocks = mutableListOf<WordBlock>()
        entries[footnotePath]?.let {
            extractDocxNotesBlocks(
                notesBytes = it,
                noteTagName = "footnote",
                styles = stylesContext,
                themeColorMap = themeColorMap,
                numberingFormats = numberingFormats,
                docRels = docRels,
                hyperlinkIds = hyperlinkIds,
                entries = entries,
                listCounters = listCounters,
                outBlocks = notesBlocks
            )
        }
        entries[endnotePath]?.let {
            extractDocxNotesBlocks(
                notesBytes = it,
                noteTagName = "endnote",
                styles = stylesContext,
                themeColorMap = themeColorMap,
                numberingFormats = numberingFormats,
                docRels = docRels,
                hyperlinkIds = hyperlinkIds,
                entries = entries,
                listCounters = listCounters,
                outBlocks = notesBlocks
            )
        }
        if (notesBlocks.isNotEmpty()) {
            blocks.add(WordBlock.HorizontalRule)
            blocks.addAll(notesBlocks)
        }

        val resolvedBgFill = bgCollector.fillStyle
        val positionedPages = buildDocxPositionedPages(
            body = body,
            styles = stylesContext,
            themeColorMap = themeColorMap,
            numberingFormats = numberingFormats,
            docRels = docRels,
            hyperlinkIds = hyperlinkIds,
            entries = entries,
            pageBackgroundFill = resolvedBgFill
        )
        return RenderedDocument.Word(
            blocks = blocks,
            pageBackgroundColorArgb = resolvedBgFill?.solidColorArgb,
            isEmpty = blocks.isEmpty() && headerBlocks.isEmpty() && footerBlocks.isEmpty() && positionedPages.isEmpty(),
            pageBackgroundFill = resolvedBgFill,
            headerBlocks = headerBlocks,
            footerBlocks = footerBlocks,
            positionedPages = positionedPages
        )
    }

    private fun parseDocxBackgroundElement(
        docRoot: Element,
        themeColorMap: Map<String, Int>,
        docRels: Map<String, String>,
        entries: Map<String, ByteArray>
    ): FillStyle? {
        val bgEl = findFirstChildLocal(docRoot, "background") ?: return null
        val solidColor = parseWordHexColor(bgEl.attributeLocalOrNs("color"))
            ?: resolveWordThemeAttribute(bgEl, "themeColor", "themeTint", "themeShade", themeColorMap)

        val vBg = findFirstChildLocal(bgEl, "background")
        val vFill = vBg?.let { findFirstChildLocal(it, "fill") }
        if (vFill != null) {
            val rId = vFill.attributeLocalOrNs("id") ?: vFill.attributeLocalOrNs("relid")
            val imgBytes = rId?.let { docRels[it] }?.let { entries[it] }
            if (imgBytes != null) {
                return FillStyle(solidColorArgb = solidColor, imageBytes = imgBytes)
            }
            val fillType = vFill.attributeLocalOrNs("type")?.lowercase()
            if (fillType == "gradient" || fillType == "gradientradial") {
                val c1 = parseWordHexColor(vFill.attributeLocalOrNs("color")) ?: solidColor
                val c2 = parseWordHexColor(vFill.attributeLocalOrNs("color2"))
                if (c1 != null && c2 != null) {
                    val angle = vFill.attributeLocalOrNs("angle")?.toFloatOrNull() ?: 90f
                    return FillStyle(
                        solidColorArgb = c1,
                        gradientStops = listOf(GradientStop(0f, c1), GradientStop(1f, c2)),
                        gradientAngleDeg = angle
                    )
                }
            }
        }

        return solidColor?.let { FillStyle(solidColorArgb = it) }
    }

    private fun resolveDocxHeaderFooterPaths(
        body: Element,
        docRelEntries: Map<String, RelEntry>,
        refLocalName: String,
        relTypeSuffix: String
    ): List<String> {
        val orderedIds = mutableListOf<String>()
        val allRefs = findElementsByLocalName(body, refLocalName)
        val hasTitlePg = findElementsByLocalName(body, "titlePg").isNotEmpty()
        val firstRefs = if (hasTitlePg) {
            allRefs.filter { it.attributeLocalOrNs("type").equals("first", ignoreCase = true) }
        } else {
            emptyList()
        }
        val defaultRefs = allRefs.filter {
            val t = it.attributeLocalOrNs("type")
            t.isNullOrBlank() || t.equals("default", ignoreCase = true)
        }
        val chosenRefs = (firstRefs + defaultRefs).ifEmpty { allRefs.take(1) }
        for (ref in chosenRefs) {
            val rId = ref.attributeLocalOrNs("id") ?: continue
            if (rId !in orderedIds) orderedIds.add(rId)
        }
        val paths = orderedIds.mapNotNull { docRelEntries[it]?.targetPath }.distinct()
        if (paths.isNotEmpty()) return paths

        return docRelEntries.values
            .filter { it.type.endsWith(relTypeSuffix, ignoreCase = true) }
            .map { it.targetPath }
            .distinct()
            .take(1)
    }

    private fun extractDocxNotesBlocks(
        notesBytes: ByteArray,
        noteTagName: String,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>
    ) {
        val doc = runCatching { parseXml(notesBytes) }.getOrNull() ?: return
        val notes = findElementsByLocalName(doc.documentElement, noteTagName)
        for (note in notes) {
            val typeAttr = note.attributeLocalOrNs("type").orEmpty()
            if (typeAttr.equals("separator", true) || typeAttr.equals("continuationSeparator", true)) {
                continue
            }
            val idInt = note.attributeLocalOrNs("id")?.toIntOrNull() ?: 0
            if (idInt <= 0) continue

            val noteBlocks = mutableListOf<WordBlock>()
            extractDocxBlocks(
                container = note,
                styles = styles,
                themeColorMap = themeColorMap,
                numberingFormats = numberingFormats,
                docRels = docRels,
                hyperlinkIds = hyperlinkIds,
                entries = entries,
                listCounters = listCounters,
                outBlocks = noteBlocks
            )
            if (noteBlocks.isEmpty()) continue
            val first = noteBlocks[0]
            if (first is WordBlock.Paragraph) {
                val prefixSpan = RichTextSpan(
                    text = "[$idInt] ",
                    bold = true,
                    fontSizeSp = 11f,
                    textColorArgb = 0xFF475569.toInt(),
                    superscript = true
                )
                noteBlocks[0] = first.copy(
                    spans = listOf(prefixSpan) + first.spans,
                    spacingBeforeDp = 2f,
                    spacingAfterDp = 4f
                )
            }
            outBlocks.addAll(noteBlocks)
        }
    }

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

            val condStyles = mutableMapOf<String, DocxTableCondStyle>()
            if (type == "table") {
                for (condEl in directChildrenUnwrapped(style).filter {
                    (it.localName ?: it.nodeName.substringAfter(':')) == "tblStylePr"
                }) {
                    val condType = condEl.attributeLocalOrNs("type") ?: continue
                    val condPPr = findFirstChildLocal(condEl, "pPr")?.let { parseDocxPPr(it, themeColorMap) } ?: DocxParaStyle()
                    val condRPr = findFirstChildLocal(condEl, "rPr")?.let { parseDocxRPr(it, themeColorMap) } ?: DocxRunStyle()
                    val condTcPr = findFirstChildLocal(condEl, "tcPr")
                    val condBg = condTcPr?.let { findFirstChildLocal(it, "shd") }?.let { shd ->
                        parseWordHexColor(shd.attributeLocalOrNs("fill"))
                            ?: resolveWordThemeAttribute(shd, "themeFill", "themeFillTint", "themeFillShade", themeColorMap)
                    }
                    val condBorders = condTcPr?.let { findFirstChildLocal(it, "tcBorders") }
                        ?.let { parseDocxTableBorders(it, themeColorMap) }
                        ?: DocxTableBorders()
                    condStyles[condType] = DocxTableCondStyle(
                        paraStyle = condPPr.copy(runStyle = condRPr),
                        cellBgArgb = condBg,
                        borders = condBorders
                    )
                }
            }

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
                tableBorders = tblBorders,
                tableCondStyles = condStyles
            )
        }

        val resolvedPara = mutableMapOf<String, DocxParaStyle>()
        val resolvedChar = mutableMapOf<String, DocxRunStyle>()
        val resolvedTbl = mutableMapOf<String, DocxTableBorders>()
        val resolvedTblCond = mutableMapOf<String, Map<String, DocxTableCondStyle>>()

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

        fun resolveTblCond(id: String, visited: MutableSet<String>): Map<String, DocxTableCondStyle> {
            resolvedTblCond[id]?.let { return it }
            val raw = rawMap[id] ?: return emptyMap()
            if (!visited.add(id)) return raw.tableCondStyles
            val parent = raw.basedOn?.let { resolveTblCond(it, visited) }.orEmpty()
            val merged = parent.toMutableMap()
            raw.tableCondStyles.forEach { (k, v) ->
                val base = merged[k]
                merged[k] = if (base == null) v else DocxTableCondStyle(
                    paraStyle = base.paraStyle.merge(v.paraStyle),
                    cellBgArgb = v.cellBgArgb ?: base.cellBgArgb,
                    borders = base.borders.merge(v.borders)
                )
            }
            resolvedTblCond[id] = merged
            return merged
        }

        rawMap.values.forEach { raw ->
            when (raw.type) {
                "paragraph" -> resolvePara(raw.styleId, mutableSetOf())
                "character" -> resolveChar(raw.styleId, mutableSetOf())
                "table" -> {
                    resolveTbl(raw.styleId, mutableSetOf())
                    resolveTblCond(raw.styleId, mutableSetOf())
                }
            }
        }

        return DocxStylesContext(
            defaultParaStyle = defParaStyle,
            defaultParaStyleId = defaultParaId,
            paraStyles = resolvedPara,
            charStyles = resolvedChar,
            tableBorders = resolvedTbl,
            tableCondStyles = resolvedTblCond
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
            ?: findFirstChildLocal(rPr, "shd")?.let { shd ->
                parseWordHexColor(shd.attributeLocalOrNs("fill"))
                    ?: resolveWordThemeAttribute(shd, "themeFill", "themeFillTint", "themeFillShade", themeColorMap)
            }
        val fontName = findFirstChildLocal(rPr, "rFonts")
            ?.let { it.attributeLocalOrNs("ascii") ?: it.attributeLocalOrNs("hAnsi") ?: it.attributeLocalOrNs("cs") }
        val fontFamily = fontName?.let(::classifyFontFamily)
        val vertAlign = findFirstChildLocal(rPr, "vertAlign")?.attributeLocalOrNs("val")?.lowercase()
        val superscript = when (vertAlign) {
            "superscript" -> true
            "baseline", "subscript" -> false
            else -> null
        }
        val subscript = when (vertAlign) {
            "subscript" -> true
            "baseline", "superscript" -> false
            else -> null
        }
        return DocxRunStyle(
            bold = bold,
            italic = italic,
            underline = underline,
            strike = strike,
            fontSizeSp = fontSizeSp,
            textColorArgb = textColor,
            highlightColorArgb = highlightColor,
            fontFamily = fontFamily,
            superscript = superscript,
            subscript = subscript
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
        val lineVal = spacingEl?.attributeLocalOrNs("line")?.toFloatOrNull()
        val lineRule = spacingEl?.attributeLocalOrNs("lineRule")?.lowercase()
        val lineSpacingMultiplier = if (lineVal != null && lineVal > 0f) {
            when (lineRule) {
                "exact", "atleast" -> ((lineVal / 20f) / 14f).coerceIn(0.85f, 3.0f)
                else -> (lineVal / 240f).coerceIn(0.85f, 3.0f)
            }
        } else null

        val numPr = findFirstChildLocal(pPr, "numPr")
        val numId = numPr?.let { findFirstChildLocal(it, "numId") }?.attributeLocalOrNs("val")
        val ilvl = numPr?.let { findFirstChildLocal(it, "ilvl") }?.attributeLocalOrNs("val")?.toIntOrNull()

        val indEl = findFirstChildLocal(pPr, "ind")
        val leftTwips = indEl?.attributeLocalOrNs("left")?.toFloatOrNull()
            ?: indEl?.attributeLocalOrNs("start")?.toFloatOrNull()
        val indentLevel = ilvl?.coerceIn(0, 5)
            ?: leftTwips?.let { (it / 360f).roundToInt().coerceIn(0, 5) }
        val firstLineTwips = indEl?.attributeLocalOrNs("firstLine")?.toFloatOrNull()
        val hangingTwips = indEl?.attributeLocalOrNs("hanging")?.toFloatOrNull()
        val firstLineIndentDp = when {
            firstLineTwips != null && firstLineTwips > 0f -> (firstLineTwips / 20f).coerceIn(0f, 120f)
            hangingTwips != null && hangingTwips > 0f -> -(hangingTwips / 20f).coerceIn(0f, 120f)
            else -> null
        }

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
            lineSpacingMultiplier = lineSpacingMultiplier,
            firstLineIndentDp = firstLineIndentDp,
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
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>,
        extraParaDefaults: DocxParaStyle? = null,
        bgCollector: DocxBackgroundCollector? = null,
        isHeaderOrFooter: Boolean = false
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
                        hyperlinkIds = hyperlinkIds,
                        entries = entries,
                        listCounters = listCounters,
                        outBlocks = outBlocks,
                        extraParaDefaults = extraParaDefaults,
                        bgCollector = bgCollector,
                        isHeaderOrFooter = isHeaderOrFooter
                    )
                }
                "tbl" -> {
                    val table = parseDocxTable(
                        tblEl = node,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        hyperlinkIds = hyperlinkIds,
                        entries = entries,
                        listCounters = listCounters,
                        extraParaDefaults = extraParaDefaults,
                        bgCollector = bgCollector,
                        isHeaderOrFooter = isHeaderOrFooter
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
                            hyperlinkIds = hyperlinkIds,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks,
                            extraParaDefaults = extraParaDefaults,
                            bgCollector = bgCollector,
                            isHeaderOrFooter = isHeaderOrFooter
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
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>,
        extraParaDefaults: DocxParaStyle? = null,
        bgCollector: DocxBackgroundCollector? = null,
        isHeaderOrFooter: Boolean = false
    ) {
        val pPr = findFirstChildLocal(pEl, "pPr")
        val pStyleId = pPr?.let { findFirstChildLocal(it, "pStyle") }?.attributeLocalOrNs("val")
            ?: styles.defaultParaStyleId
        val baseParaStyle = (pStyleId?.let { styles.paraStyles[it] } ?: styles.defaultParaStyle).let {
            if (extraParaDefaults != null) it.merge(extraParaDefaults) else it
        }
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

        val extractedExtraBlocks = mutableListOf<WordBlock>()
        val paraBehindHolder = DocxParagraphBehindHolder()
        extractDocxEmbeddedObjects(
            element = pEl,
            align = align,
            styles = styles,
            themeColorMap = themeColorMap,
            numberingFormats = numberingFormats,
            docRels = docRels,
            hyperlinkIds = hyperlinkIds,
            entries = entries,
            listCounters = listCounters,
            outBlocks = extractedExtraBlocks,
            bgCollector = bgCollector,
            isHeaderOrFooter = isHeaderOrFooter,
            paraBehindHolder = paraBehindHolder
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
            themeColorMap = themeColorMap,
            hyperlinkIds = hyperlinkIds
        )
        val combinedText = spans.joinToString("") { it.text }
        val effectiveParaBgArgb = mergedPara.bgColorArgb ?: paraBehindHolder.behindShapeBgArgb

        if (combinedText.isNotBlank()) {
            if (headingLevel != null) {
                outBlocks.add(
                    WordBlock.Heading(
                        level = headingLevel,
                        spans = spans,
                        align = align,
                        backgroundColorArgb = effectiveParaBgArgb,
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
                        backgroundColorArgb = effectiveParaBgArgb,
                        leftBorderColorArgb = mergedPara.leftBorderColorArgb,
                        spacingBeforeDp = mergedPara.spacingBeforeDp ?: 0f,
                        spacingAfterDp = mergedPara.spacingAfterDp ?: 6f,
                        lineSpacingMultiplier = mergedPara.lineSpacingMultiplier ?: 1.15f,
                        firstLineIndentDp = mergedPara.firstLineIndentDp ?: 0f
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
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>,
        bgCollector: DocxBackgroundCollector?,
        isHeaderOrFooter: Boolean,
        paraBehindHolder: DocxParagraphBehindHolder? = null
    ) {
        fun walk(el: Element) {
            for (child in directChildrenUnwrapped(el)) {
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "drawing" -> extractDocxDrawing(
                        drawingEl = child,
                        align = align,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        hyperlinkIds = hyperlinkIds,
                        entries = entries,
                        listCounters = listCounters,
                        outBlocks = outBlocks,
                        bgCollector = bgCollector,
                        isHeaderOrFooter = isHeaderOrFooter,
                        paraBehindHolder = paraBehindHolder
                    )
                    "pict" -> extractDocxPict(
                        pictEl = child,
                        align = align,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        docRels = docRels,
                        hyperlinkIds = hyperlinkIds,
                        entries = entries,
                        listCounters = listCounters,
                        outBlocks = outBlocks,
                        bgCollector = bgCollector,
                        isHeaderOrFooter = isHeaderOrFooter,
                        paraBehindHolder = paraBehindHolder
                    )
                    "r", "hyperlink", "ins", "smartTag", "sdt", "sdtContent" -> walk(child)
                }
            }
        }
        walk(element)
    }

    private enum class DocxBehindMode { NONE, WATERMARK, FULL_PAGE }

    private fun extractDocxDrawing(
        drawingEl: Element,
        align: DocTextAlign,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>,
        bgCollector: DocxBackgroundCollector?,
        isHeaderOrFooter: Boolean,
        paraBehindHolder: DocxParagraphBehindHolder? = null
    ) {
        fun walkDrawing(
            el: Element,
            extentPt: Pair<Float?, Float?>,
            behindMode: DocxBehindMode,
            shapeBgArgb: Int?
        ) {
            for (child in directChildrenUnwrapped(el)) {
                val name = child.localName ?: child.nodeName.substringAfter(':')
                when (name) {
                    "inline" -> {
                        val extent = findFirstChildLocal(child, "extent")
                        val wPt = extent?.getAttribute("cx")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        val hPt = extent?.getAttribute("cy")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        walkDrawing(child, wPt to hPt, DocxBehindMode.NONE, shapeBgArgb)
                    }
                    "anchor" -> {
                        val extent = findFirstChildLocal(child, "extent")
                        val wPt = extent?.getAttribute("cx")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        val hPt = extent?.getAttribute("cy")?.toFloatOrNull()?.div(12_700f)?.takeIf { it > 1f }
                        val behindDoc = child.attributeLocalOrNs("behindDoc").let {
                            it == "1" || it.equals("true", ignoreCase = true)
                        }
                        val nextBehind = if (behindDoc) {
                            val isLargeBg = (wPt ?: 0f) >= 380f && (hPt ?: 0f) >= 500f
                            if (isLargeBg) DocxBehindMode.FULL_PAGE else DocxBehindMode.WATERMARK
                        } else {
                            DocxBehindMode.NONE
                        }
                        walkDrawing(child, wPt to hPt, nextBehind, shapeBgArgb)
                    }
                    "wsp" -> {
                        val localBg = extractDrawingShapeFillColor(child, themeColorMap) ?: shapeBgArgb
                        if (behindMode != DocxBehindMode.NONE && localBg != null &&
                            findFirstChildLocal(child, "txbx") == null &&
                            paraBehindHolder != null && paraBehindHolder.behindShapeBgArgb == null
                        ) {
                            paraBehindHolder.behindShapeBgArgb = localBg
                        }
                        walkDrawing(child, extentPt, behindMode, localBg)
                    }
                    "blip" -> {
                        val rId = child.attributeLocalOrNs("embed") ?: child.attributeLocalOrNs("link")
                        val targetPath = rId?.let { docRels[it] }
                        val imgBytes = targetPath?.let { entries[it] }
                        if (imgBytes != null) {
                            if (behindMode != DocxBehindMode.NONE) {
                                if (bgCollector != null && bgCollector.fillStyle?.imageBytes == null) {
                                    val existing = bgCollector.fillStyle
                                    bgCollector.fillStyle = (existing ?: FillStyle()).copy(
                                        imageBytes = imgBytes,
                                        imageAlpha = 0.2f,
                                        imageFitCenter = behindMode == DocxBehindMode.WATERMARK
                                    )
                                }
                            } else {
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
                    }
                    "txbxContent" -> {
                        val shapeDefaults = shapeBgArgb?.let { DocxParaStyle(bgColorArgb = it) }
                        extractDocxBlocks(
                            container = child,
                            styles = styles,
                            themeColorMap = themeColorMap,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            hyperlinkIds = hyperlinkIds,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks,
                            extraParaDefaults = shapeDefaults,
                            bgCollector = bgCollector,
                            isHeaderOrFooter = isHeaderOrFooter
                        )
                    }
                    else -> walkDrawing(child, extentPt, behindMode, shapeBgArgb)
                }
            }
        }
        walkDrawing(drawingEl, null to null, DocxBehindMode.NONE, null)
    }

    private fun extractDrawingShapeFillColor(wspEl: Element, themeColorMap: Map<String, Int>): Int? {
        val spPr = findFirstChildLocal(wspEl, "spPr")
        if (spPr != null) {
            if (findFirstChildLocal(spPr, "noFill") != null) return null
            findFirstChildLocal(spPr, "solidFill")?.let { solid ->
                extractDrawingSolidColor(solid, themeColorMap, DEFAULT_CLR_MAP)?.let { return it }
            }
            findFirstChildLocal(spPr, "gradFill")?.let { grad ->
                findElementsByLocalName(grad, "gs").firstOrNull()?.let { gs ->
                    extractColorContainer(gs, themeColorMap, DEFAULT_CLR_MAP)?.let { return it }
                }
            }
        }
        val styleEl = findFirstChildLocal(wspEl, "style")
        val fillRef = styleEl?.let { findFirstChildLocal(it, "fillRef") }
        if (fillRef != null && fillRef.getAttribute("idx") != "0") {
            extractColorContainer(fillRef, themeColorMap, DEFAULT_CLR_MAP)?.let { return it }
        }
        return null
    }

    private fun extractDocxPict(
        pictEl: Element,
        align: DocTextAlign,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        outBlocks: MutableList<WordBlock>,
        bgCollector: DocxBackgroundCollector?,
        isHeaderOrFooter: Boolean,
        paraBehindHolder: DocxParagraphBehindHolder? = null
    ) {
        fun walkPict(
            el: Element,
            shapeSizePt: Pair<Float?, Float?>,
            shapeBgArgb: Int?,
            isBehindZIndex: Boolean
        ) {
            for (child in directChildrenUnwrapped(el)) {
                val name = child.localName ?: child.nodeName.substringAfter(':')
                when (name) {
                    "shape", "rect", "oval", "roundrect", "group" -> {
                        val styleStr = child.getAttribute("style")
                        val parsedSize = parseVmlStyleSizePt(styleStr)
                        val nextSize = (parsedSize.first ?: shapeSizePt.first) to (parsedSize.second ?: shapeSizePt.second)
                        val fillEl = findFirstChildLocal(child, "fill")
                        val filledAttr = child.getAttribute("filled")
                        val isUnfilled = filledAttr.equals("f", true) || filledAttr.equals("false", true)
                        val vmlColor = if (isUnfilled) {
                            null
                        } else {
                            parseVmlColor(child.getAttribute("fillcolor"))
                                ?: fillEl?.let { parseVmlColor(it.getAttribute("color")) }
                                ?: shapeBgArgb
                        }
                        val behind = isBehindZIndex || BEHIND_ZINDEX_REGEX.containsMatchIn(styleStr.lowercase())
                        if (behind && vmlColor != null &&
                            findFirstChildLocal(child, "textbox") == null &&
                            paraBehindHolder != null && paraBehindHolder.behindShapeBgArgb == null
                        ) {
                            paraBehindHolder.behindShapeBgArgb = vmlColor
                        }
                        walkPict(child, nextSize, vmlColor, behind)
                    }
                    "textpath" -> {
                        val watermarkText = child.getAttribute("string").trim()
                        if (watermarkText.isNotEmpty()) {
                            outBlocks.add(
                                WordBlock.Paragraph(
                                    spans = listOf(
                                        RichTextSpan(
                                            text = watermarkText,
                                            italic = true,
                                            fontSizeSp = 12f,
                                            textColorArgb = 0xFF94A3B8.toInt()
                                        )
                                    ),
                                    align = DocTextAlign.CENTER,
                                    spacingAfterDp = 4f
                                )
                            )
                        }
                    }
                    "imagedata" -> {
                        val rId = child.attributeLocalOrNs("id") ?: child.attributeLocalOrNs("relid")
                        val targetPath = rId?.let { docRels[it] }
                        val imgBytes = targetPath?.let { entries[it] }
                        if (imgBytes != null) {
                            val isLargeBehindHeader = isHeaderOrFooter &&
                                (shapeSizePt.first ?: 0f) >= 380f &&
                                (shapeSizePt.second ?: 0f) >= 500f
                            if (isBehindZIndex || isLargeBehindHeader) {
                                if (bgCollector != null && bgCollector.fillStyle?.imageBytes == null) {
                                    val existing = bgCollector.fillStyle
                                    bgCollector.fillStyle = (existing ?: FillStyle()).copy(
                                        imageBytes = imgBytes,
                                        imageAlpha = 0.2f,
                                        imageFitCenter = !isLargeBehindHeader
                                    )
                                }
                            } else {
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
                    }
                    "txbxContent" -> {
                        val shapeDefaults = shapeBgArgb?.let { DocxParaStyle(bgColorArgb = it) }
                        extractDocxBlocks(
                            container = child,
                            styles = styles,
                            themeColorMap = themeColorMap,
                            numberingFormats = numberingFormats,
                            docRels = docRels,
                            hyperlinkIds = hyperlinkIds,
                            entries = entries,
                            listCounters = listCounters,
                            outBlocks = outBlocks,
                            extraParaDefaults = shapeDefaults,
                            bgCollector = bgCollector,
                            isHeaderOrFooter = isHeaderOrFooter
                        )
                    }
                    else -> walkPict(child, shapeSizePt, shapeBgArgb, isBehindZIndex)
                }
            }
        }
        walkPict(pictEl, null to null, null, false)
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
        themeColorMap: Map<String, Int>,
        hyperlinkIds: Set<String> = emptySet()
    ): List<RichTextSpan> {
        val spans = mutableListOf<RichTextSpan>()
        val fieldStack = ArrayDeque<DocxFieldState>()

        fun applyHyperlinkStyleIfActive(style: DocxRunStyle): DocxRunStyle {
            val activeFieldLink = fieldStack.any { !it.inInstr && it.isHyperlink }
            return if (activeFieldLink) {
                style.copy(
                    textColorArgb = style.textColorArgb
                        ?: themeColorMap["hlink"]
                        ?: 0xFF2563EB.toInt(),
                    underline = style.underline ?: true
                )
            } else {
                style
            }
        }

        fun walk(el: Element, currentBaseStyle: DocxRunStyle) {
            for (child in directChildrenUnwrapped(el)) {
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "r" -> {
                        val rPr = findFirstChildLocal(child, "rPr")
                        val rStyleId = rPr?.let { findFirstChildLocal(it, "rStyle") }?.attributeLocalOrNs("val")
                        val charStyle = rStyleId?.let { styles.charStyles[it] }
                        val inlineStyle = rPr?.let { parseDocxRPr(it, themeColorMap) } ?: DocxRunStyle()
                        val effective = applyHyperlinkStyleIfActive(
                            currentBaseStyle.let {
                                if (charStyle != null) it.merge(charStyle) else it
                            }.merge(inlineStyle)
                        )

                        val sb = StringBuilder()
                        fun flushText() {
                            if (sb.isNotEmpty()) {
                                spans.add(buildDocxSpan(sb.toString(), effective))
                                sb.setLength(0)
                            }
                        }

                        for (rc in directChildrenUnwrapped(child)) {
                            when (rc.localName ?: rc.nodeName.substringAfter(':')) {
                                "fldChar" -> {
                                    flushText()
                                    when (rc.attributeLocalOrNs("fldCharType")?.lowercase()) {
                                        "begin" -> fieldStack.addLast(DocxFieldState())
                                        "separate" -> fieldStack.lastOrNull()?.let { st ->
                                            st.inInstr = false
                                            st.isHyperlink = st.instrText.toString()
                                                .contains("HYPERLINK", ignoreCase = true)
                                        }
                                        "end" -> {
                                            if (fieldStack.isNotEmpty()) {
                                                val ended = fieldStack.removeLast()
                                                if (!ended.hasDisplayText) {
                                                    val instr = ended.instrText.toString().trim().uppercase()
                                                    if (instr == "PAGE" || instr.startsWith("PAGE ") ||
                                                        instr == "NUMPAGES" || instr.startsWith("NUMPAGES ")
                                                    ) {
                                                        spans.add(buildDocxSpan("1", effective))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                "instrText" -> {
                                    fieldStack.lastOrNull()?.instrText?.append(rc.textContent.orEmpty())
                                }
                                "t", "delText" -> {
                                    if (fieldStack.lastOrNull()?.inInstr != true) {
                                        val txt = rc.textContent
                                        if (txt.isNotEmpty()) {
                                            sb.append(txt)
                                            fieldStack.forEach { if (!it.inInstr) it.hasDisplayText = true }
                                        }
                                    }
                                }
                                "sym" -> {
                                    if (fieldStack.lastOrNull()?.inInstr != true) {
                                        val sym = mapWordSymbolChar(
                                            fontName = rc.attributeLocalOrNs("font"),
                                            charHex = rc.attributeLocalOrNs("char")
                                        )
                                        if (sym != null) {
                                            sb.append(sym)
                                            fieldStack.forEach { if (!it.inInstr) it.hasDisplayText = true }
                                        }
                                    }
                                }
                                "tab" -> {
                                    if (fieldStack.lastOrNull()?.inInstr != true) {
                                        sb.append("    ")
                                    }
                                }
                                "br", "cr" -> {
                                    if (fieldStack.lastOrNull()?.inInstr != true) {
                                        sb.append("\n")
                                    }
                                }
                                "footnoteReference", "endnoteReference" -> {
                                    val noteId = rc.attributeLocalOrNs("id")?.toIntOrNull()
                                    if (noteId != null && noteId > 0) {
                                        flushText()
                                        spans.add(
                                            RichTextSpan(
                                                text = "[$noteId]",
                                                fontSizeSp = effective.fontSizeSp ?: 10f,
                                                textColorArgb = effective.textColorArgb ?: 0xFF475569.toInt(),
                                                superscript = true
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        flushText()
                    }
                    "oMath", "oMathPara" -> {
                        val mathText = findElementsByLocalName(child, "t").joinToString("") { it.textContent }
                        if (mathText.isNotEmpty()) {
                            spans.add(
                                RichTextSpan(
                                    text = mathText,
                                    italic = true,
                                    fontSizeSp = currentBaseStyle.fontSizeSp,
                                    textColorArgb = currentBaseStyle.textColorArgb,
                                    fontFamily = DocFontFamily.SERIF
                                )
                            )
                        }
                    }
                    "hyperlink" -> {
                        val rId = child.attributeLocalOrNs("id")
                        val anchor = child.attributeLocalOrNs("anchor")
                        val isHyperlink = rId == null || rId in hyperlinkIds || !anchor.isNullOrBlank() || rId.isNotBlank()
                        val linkStyle = if (isHyperlink) {
                            currentBaseStyle.copy(
                                textColorArgb = currentBaseStyle.textColorArgb
                                    ?: themeColorMap["hlink"]
                                    ?: 0xFF2563EB.toInt(),
                                underline = currentBaseStyle.underline ?: true
                            )
                        } else {
                            currentBaseStyle
                        }
                        walk(child, linkStyle)
                    }
                    "fldSimple" -> {
                        val instr = child.attributeLocalOrNs("instr").orEmpty()
                        val simpleStyle = if (instr.contains("HYPERLINK", ignoreCase = true)) {
                            currentBaseStyle.copy(
                                textColorArgb = currentBaseStyle.textColorArgb
                                    ?: themeColorMap["hlink"]
                                    ?: 0xFF2563EB.toInt(),
                                underline = currentBaseStyle.underline ?: true
                            )
                        } else {
                            currentBaseStyle
                        }
                        walk(child, simpleStyle)
                    }
                    "ins", "smartTag", "sdt", "sdtContent" -> walk(child, currentBaseStyle)
                }
            }
        }
        walk(container, baseRunStyle)
        return mergeAdjacentSpans(spans)
    }

    private fun mapWordSymbolChar(fontName: String?, charHex: String?): String? {
        val code = charHex?.trim()?.removePrefix("0x")?.removePrefix("0X")?.toIntOrNull(16) ?: return null
        if (code in 0xF000..0xF0FF) {
            return when (code) {
                0xF06C -> "●"
                0xF06D -> "○"
                0xF06E -> "■"
                0xF06F -> "□"
                0xF076 -> "❖"
                0xF0A7 -> "▪"
                0xF0A8 -> "☐"
                0xF0B7 -> "•"
                0xF0D8 -> "➢"
                0xF0DF -> "←"
                0xF0E0 -> "➔"
                0xF0E8 -> "→"
                0xF0FB -> "✗"
                0xF0FC -> "✓"
                0xF0FE -> "☑"
                else -> {
                    val low = code and 0xFF
                    if (low in 0x20..0x7E && !fontName.equals("Symbol", ignoreCase = true)) {
                        low.toChar().toString()
                    } else {
                        "•"
                    }
                }
            }
        }
        return runCatching { String(Character.toChars(code)) }.getOrNull()
    }

    private fun buildDocxSpan(text: String, effective: DocxRunStyle): RichTextSpan {
        return RichTextSpan(
            text = text,
            bold = effective.bold == true,
            italic = effective.italic == true,
            underline = effective.underline == true,
            strikethrough = effective.strike == true,
            fontSizeSp = effective.fontSizeSp,
            textColorArgb = effective.textColorArgb,
            highlightColorArgb = effective.highlightColorArgb,
            fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT,
            superscript = effective.superscript == true,
            subscript = effective.subscript == true
        )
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
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        extraParaDefaults: DocxParaStyle? = null,
        bgCollector: DocxBackgroundCollector? = null,
        isHeaderOrFooter: Boolean = false
    ): WordBlock.Table? {
        val tblPr = findFirstChildLocal(tblEl, "tblPr")
        val tblStyleId = tblPr?.let { findFirstChildLocal(it, "tblStyle") }?.attributeLocalOrNs("val")
        val styleBorders = tblStyleId?.let { styles.tableBorders[it] } ?: DocxTableBorders()
        val condMap = tblStyleId?.let { styles.tableCondStyles[it] }.orEmpty()
        val inlineTblBorders = tblPr?.let { findFirstChildLocal(it, "tblBorders") }
            ?.let { parseDocxTableBorders(it, themeColorMap) }
            ?: DocxTableBorders()
        val effectiveTblBorders = styleBorders.merge(inlineTblBorders)
        val hasExplicitTableBorderSpec = tblPr?.let { findFirstChildLocal(it, "tblBorders") } != null ||
            styleBorders != DocxTableBorders()

        val tblLook = tblPr?.let { findFirstChildLocal(it, "tblLook") }
        fun lookFlag(attr: String, defaultVal: Boolean): Boolean {
            val v = tblLook?.attributeLocalOrNs(attr) ?: return defaultVal
            return v == "1" || v.equals("true", ignoreCase = true)
        }
        val useFirstRow = lookFlag("firstRow", true)
        val useLastRow = lookFlag("lastRow", false)
        val useFirstCol = lookFlag("firstColumn", false)
        val useLastCol = lookFlag("lastColumn", false)
        val useHBand = tblLook?.attributeLocalOrNs("noHBand")?.let { it != "1" && !it.equals("true", true) } ?: true
        val useVBand = tblLook?.attributeLocalOrNs("noVBand")?.let { it == "0" || it.equals("false", true) } ?: false

        val trElements = directChildrenUnwrapped(tblEl).filter {
            (it.localName ?: it.nodeName.substringAfter(':')) == "tr"
        }

        val tblGrid = findFirstChildLocal(tblEl, "tblGrid")
        val gridWidthsPt = tblGrid?.let { grid ->
            findElementsByLocalName(grid, "gridCol").mapNotNull { col ->
                col.attributeLocalOrNs("w")?.toFloatOrNull()?.div(20f)?.coerceIn(24f, 1200f)
            }
        }.orEmpty()
        val colWidthsPt = if (gridWidthsPt.isNotEmpty()) {
            gridWidthsPt
        } else {
            val firstTr = trElements.firstOrNull()
            val firstCells = firstTr?.let { tr ->
                directChildrenUnwrapped(tr).filter { (it.localName ?: it.nodeName.substringAfter(':')) == "tc" }
            }.orEmpty()
            firstCells.mapNotNull { tc ->
                val tcW = findFirstChildLocal(tc, "tcPr")?.let { findFirstChildLocal(it, "tcW") }
                val wRaw = tcW?.attributeLocalOrNs("w")?.toFloatOrNull() ?: return@mapNotNull null
                val wType = tcW.attributeLocalOrNs("type").orEmpty().lowercase()
                when (wType) {
                    "pct" -> ((wRaw / 50f) * 5f).coerceIn(24f, 1200f)
                    "dxa", "" -> (wRaw / 20f).coerceIn(24f, 1200f)
                    else -> null
                }
            }
        }

        val mutableRows = mutableListOf<MutableList<DocTableCell>>()
        val activeVerticalMerges = mutableMapOf<Int, Pair<Int, Int>>()
        val rowCount = trElements.size

        trElements.forEachIndexed { rowIdx, tr ->
            val trPr = findFirstChildLocal(tr, "trPr")
            val isExplicitTblHeader = trPr?.let { findFirstChildLocal(it, "tblHeader") } != null
            val tcElements = directChildrenUnwrapped(tr).filter {
                (it.localName ?: it.nodeName.substringAfter(':')) == "tc"
            }
            val rowCells = mutableListOf<DocTableCell>()
            val colCount = tcElements.size
            var logicalColCursor = 0

            tcElements.forEachIndexed { colIdx, tc ->
                val tcPr = findFirstChildLocal(tc, "tcPr")
                val gridSpan = tcPr?.let { findFirstChildLocal(it, "gridSpan") }
                    ?.attributeLocalOrNs("val")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

                val vMergeEl = tcPr?.let { findFirstChildLocal(it, "vMerge") }
                val isVMergeRestart = vMergeEl != null &&
                    vMergeEl.attributeLocalOrNs("val").equals("restart", ignoreCase = true)
                val isVMergeContinue = vMergeEl != null && !isVMergeRestart

                val vAlign = when (tcPr?.let { findFirstChildLocal(it, "vAlign") }?.attributeLocalOrNs("val")?.lowercase()) {
                    "center" -> SlideVerticalAlign.CENTER
                    "bottom" -> SlideVerticalAlign.BOTTOM
                    else -> SlideVerticalAlign.TOP
                }

                val matchedConds = mutableListOf<DocxTableCondStyle>()
                if (useHBand) {
                    val dataRowIdx = if (useFirstRow) rowIdx - 1 else rowIdx
                    if (dataRowIdx >= 0) {
                        val bandKey = if (dataRowIdx % 2 == 0) "band1Horz" else "band2Horz"
                        condMap[bandKey]?.let(matchedConds::add)
                    }
                }
                if (useVBand) {
                    val bandKey = if (logicalColCursor % 2 == 0) "band1Vert" else "band2Vert"
                    condMap[bandKey]?.let(matchedConds::add)
                }
                if (useFirstCol && colIdx == 0) condMap["firstCol"]?.let(matchedConds::add)
                if (useLastCol && colIdx == colCount - 1) condMap["lastCol"]?.let(matchedConds::add)
                if (useLastRow && rowIdx == rowCount - 1) condMap["lastRow"]?.let(matchedConds::add)
                if ((useFirstRow && rowIdx == 0) || isExplicitTblHeader) condMap["firstRow"]?.let(matchedConds::add)

                var condBg: Int? = null
                var condBorders = DocxTableBorders()
                var condParaStyle: DocxParaStyle? = null
                for (c in matchedConds) {
                    if (c.cellBgArgb != null) condBg = c.cellBgArgb
                    condBorders = condBorders.merge(c.borders)
                    condParaStyle = condParaStyle?.merge(c.paraStyle) ?: c.paraStyle
                }

                val explicitBg = tcPr?.let { findFirstChildLocal(it, "shd") }?.let { shd ->
                    parseWordHexColor(shd.attributeLocalOrNs("fill"))
                        ?: resolveWordThemeAttribute(shd, "themeFill", "themeFillTint", "themeFillShade", themeColorMap)
                }
                val bg = explicitBg ?: condBg ?: extraParaDefaults?.bgColorArgb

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
                val topSpec = tcTop ?: condBorders.top ?: if (rowIdx == 0) effectiveTblBorders.top else effectiveTblBorders.insideH
                val bottomSpec = tcBottom ?: condBorders.bottom ?: if (rowIdx == rowCount - 1) effectiveTblBorders.bottom else effectiveTblBorders.insideH
                val leftSpec = tcLeft ?: condBorders.left ?: if (colIdx == 0) effectiveTblBorders.left else effectiveTblBorders.insideV
                val rightSpec = tcRight ?: condBorders.right ?: if (colIdx == colCount - 1) effectiveTblBorders.right else effectiveTblBorders.insideV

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
                    hyperlinkIds = hyperlinkIds,
                    entries = entries,
                    listCounters = listCounters,
                    outBlocks = cellBlocks,
                    extraParaDefaults = condParaStyle,
                    bgCollector = bgCollector,
                    isHeaderOrFooter = isHeaderOrFooter
                )

                val cellIdxInRow = rowCells.size
                val cell = DocTableCell(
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
                    rowSpan = 1,
                    verticalMergeContinue = isVMergeContinue,
                    verticalAlign = vAlign
                )
                rowCells.add(cell)

                if (isVMergeContinue) {
                    val anchorCoord = activeVerticalMerges[logicalColCursor]
                    if (anchorCoord != null) {
                        val (aRowIdx, aCellIdx) = anchorCoord
                        val anchor = mutableRows[aRowIdx][aCellIdx]
                        mutableRows[aRowIdx][aCellIdx] = anchor.copy(
                            rowSpan = anchor.rowSpan + 1,
                            borderBottomArgb = borderBottom ?: anchor.borderBottomArgb
                        )
                    }
                } else {
                    for (cOffset in 0 until gridSpan) {
                        if (isVMergeRestart) {
                            activeVerticalMerges[logicalColCursor + cOffset] = rowIdx to cellIdxInRow
                        } else {
                            activeVerticalMerges.remove(logicalColCursor + cOffset)
                        }
                    }
                }
                logicalColCursor += gridSpan
            }
            if (rowCells.isNotEmpty()) {
                mutableRows.add(rowCells)
            }
        }
        val rows = mutableRows.map { DocTableRow(it) }
        if (rows.isEmpty()) return null
        return WordBlock.Table(rows = rows, columnWidthsPt = colWidthsPt)
    }

    private fun parseVmlColor(raw: String?): Int? {
        val clean = raw?.trim()?.substringBefore(' ')?.lowercase().orEmpty()
        if (clean.isBlank()) return null
        parseWordHexColor(clean)?.let { return it }
        return when (clean) {
            "white" -> 0xFFFFFFFF.toInt()
            "black" -> 0xFF000000.toInt()
            "red" -> 0xFFFF0000.toInt()
            "green" -> 0xFF008000.toInt()
            "blue" -> 0xFF0000FF.toInt()
            "yellow" -> 0xFFFFFF00.toInt()
            "gray", "grey" -> 0xFF808080.toInt()
            "silver" -> 0xFFC0C0C0.toInt()
            "navy" -> 0xFF000080.toInt()
            "teal" -> 0xFF008080.toInt()
            "aqua", "cyan" -> 0xFF00FFFF.toInt()
            "maroon" -> 0xFF800000.toInt()
            "purple" -> 0xFF800080.toInt()
            else -> null
        }
    }

    private data class DocxPageGeometry(
        val widthPt: Float,
        val heightPt: Float,
        val marginTopPt: Float,
        val marginBottomPt: Float,
        val marginLeftPt: Float,
        val marginRightPt: Float,
        val linePitchPt: Float
    )

    private data class DocxWrapRect(
        val leftPt: Float,
        val topPt: Float,
        val rightPt: Float,
        val bottomPt: Float
    )

    private data class PositionedDocxItem(
        val behindDoc: Boolean,
        val relativeHeight: Long,
        val order: Int,
        val element: SlideElement
    )

    private fun parseDocxPageGeometry(sectPr: Element?): DocxPageGeometry {
        val pgSz = sectPr?.let { findFirstChildLocal(it, "pgSz") }
        val wPt = pgSz?.attributeLocalOrNs("w")?.toFloatOrNull()?.div(20f)?.coerceIn(200f, 3000f) ?: 612f
        val hPt = pgSz?.attributeLocalOrNs("h")?.toFloatOrNull()?.div(20f)?.coerceIn(200f, 4000f) ?: 792f
        val pgMar = sectPr?.let { findFirstChildLocal(it, "pgMar") }
        val marT = pgMar?.attributeLocalOrNs("top")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 300f) ?: 72f
        val marB = pgMar?.attributeLocalOrNs("bottom")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 300f) ?: 72f
        val marL = pgMar?.attributeLocalOrNs("left")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 300f) ?: 72f
        val marR = pgMar?.attributeLocalOrNs("right")?.toFloatOrNull()?.div(20f)?.coerceIn(0f, 300f) ?: 72f
        val linePitch = sectPr?.let { findFirstChildLocal(it, "docGrid") }
            ?.attributeLocalOrNs("linePitch")?.toFloatOrNull()?.div(20f)?.coerceIn(8f, 60f) ?: 18f
        return DocxPageGeometry(
            widthPt = wPt,
            heightPt = hPt,
            marginTopPt = marT,
            marginBottomPt = marB,
            marginLeftPt = marL,
            marginRightPt = marR,
            linePitchPt = linePitch
        )
    }

    private fun collectUnwrappedElements(root: Element, localName: String): List<Element> {
        val result = mutableListOf<Element>()
        fun walk(el: Element) {
            for (child in directChildrenUnwrapped(el)) {
                val n = child.localName ?: child.nodeName.substringAfter(':')
                if (n == localName) result.add(child)
                walk(child)
            }
        }
        walk(root)
        return result
    }

    private fun collectBodyParagraphElements(container: Element): List<Element> {
        val out = mutableListOf<Element>()
        for (node in directChildrenUnwrapped(container)) {
            when (node.localName ?: node.nodeName.substringAfter(':')) {
                "p" -> out.add(node)
                "sdt" -> {
                    findFirstChildLocal(node, "sdtContent")?.let {
                        out.addAll(collectBodyParagraphElements(it))
                    }
                }
            }
        }
        return out
    }

    private fun buildDocxPositionedPages(
        body: Element,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        docRels: Map<String, String>,
        hyperlinkIds: Set<String>,
        entries: Map<String, ByteArray>,
        pageBackgroundFill: FillStyle?
    ): List<SlideData> {
        val topChildren = directChildrenUnwrapped(body)
        val hasBodyTables = topChildren.any { (it.localName ?: it.nodeName.substringAfter(':')) == "tbl" }
        if (hasBodyTables) return emptyList()

        val bodyParas = collectBodyParagraphElements(body)
        if (bodyParas.isEmpty() || bodyParas.size > 60) return emptyList()

        var totalAnchors = 0
        var totalAnchoredShapes = 0
        for (p in bodyParas) {
            val anchors = collectUnwrappedElements(p, "anchor")
            totalAnchors += anchors.size
            for (a in anchors) {
                val hasShapeOrPic = collectUnwrappedElements(a, "wsp").isNotEmpty() ||
                    collectUnwrappedElements(a, "pic").isNotEmpty()
                if (hasShapeOrPic) totalAnchoredShapes++
            }
        }
        if (totalAnchors < 3 || totalAnchoredShapes < 2) return emptyList()

        val geom = parseDocxPageGeometry(findFirstChildLocal(body, "sectPr"))
        val contentW = (geom.widthPt - geom.marginLeftPt - geom.marginRightPt).coerceAtLeast(100f)
        val contentH = (geom.heightPt - geom.marginTopPt - geom.marginBottomPt).coerceAtLeast(100f)
        val hasWatermarkBg = pageBackgroundFill?.imageBytes != null

        val pages = mutableListOf<SlideData>()
        var pageItems = mutableListOf<PositionedDocxItem>()
        var wrapExclusions = mutableListOf<DocxWrapRect>()
        var cursorYPt = geom.marginTopPt
        var isFirstParaOnPage = true
        var orderCounter = 0
        val listCounters = mutableMapOf<Pair<String, Int>, Int>()

        fun flushPage() {
            if (pageItems.isEmpty()) return
            val sortedElements = pageItems
                .sortedWith(
                    compareBy<PositionedDocxItem>(
                        { !it.behindDoc },
                        { it.relativeHeight },
                        { it.order }
                    )
                )
                .map { it.element }
            pages.add(
                SlideData(
                    slideNumber = pages.size + 1,
                    widthPt = geom.widthPt,
                    heightPt = geom.heightPt,
                    backgroundColorArgb = pageBackgroundFill?.solidColorArgb,
                    elements = sortedElements
                )
            )
            pageItems = mutableListOf()
            wrapExclusions = mutableListOf()
            cursorYPt = geom.marginTopPt
            isFirstParaOnPage = true
        }

        for (pEl in bodyParas) {
            val pPr = findFirstChildLocal(pEl, "pPr")
            val hasPageBreakBefore = pPr?.let { findFirstChildLocal(it, "pageBreakBefore") } != null
            val hasExplicitPageBreak = collectUnwrappedElements(pEl, "br")
                .any { it.attributeLocalOrNs("type").equals("page", ignoreCase = true) }
            if ((hasPageBreakBefore || hasExplicitPageBreak) && pageItems.isNotEmpty()) {
                flushPage()
            }

            val pStyleId = pPr?.let { findFirstChildLocal(it, "pStyle") }?.attributeLocalOrNs("val")
                ?: styles.defaultParaStyleId
            val baseParaStyle = pStyleId?.let { styles.paraStyles[it] } ?: styles.defaultParaStyle
            val inlineParaStyle = pPr?.let { parseDocxPPr(it, themeColorMap) } ?: DocxParaStyle()
            val mergedPara = baseParaStyle.merge(inlineParaStyle)
            val inlineRunDefaults = pPr?.let { findFirstChildLocal(it, "rPr") }
                ?.let { parseDocxRPr(it, themeColorMap) }
            val paragraphRunBase = if (inlineRunDefaults != null) {
                mergedPara.runStyle.merge(inlineRunDefaults)
            } else {
                mergedPara.runStyle
            }

            // 1. Place all floating wp:anchor elements anchored to this paragraph
            val anchors = collectUnwrappedElements(pEl, "anchor")
            for (anchor in anchors) {
                val extent = findFirstChildLocal(anchor, "extent")
                val rawWPt = extent?.attributeLocalOrNs("cx")?.toFloatOrNull()?.div(12_700f) ?: 0f
                val rawHPt = extent?.attributeLocalOrNs("cy")?.toFloatOrNull()?.div(12_700f) ?: 0f
                val behindDoc = anchor.attributeLocalOrNs("behindDoc").let {
                    it == "1" || it.equals("true", ignoreCase = true)
                }
                val relHeight = anchor.attributeLocalOrNs("relativeHeight")?.toLongOrNull() ?: 0L

                val posH = findFirstChildLocal(anchor, "positionH")
                val relFromH = posH?.attributeLocalOrNs("relativeFrom")?.lowercase().orEmpty()
                val (refLeft, refW) = when (relFromH) {
                    "page" -> 0f to geom.widthPt
                    "rightmargin" -> (geom.widthPt - geom.marginRightPt) to geom.marginRightPt
                    else -> geom.marginLeftPt to contentW
                }
                val posHOffsetPt = posH?.let { findFirstChildLocal(it, "posOffset") }
                    ?.textContent?.trim()?.toFloatOrNull()?.div(12_700f)
                val posHAlign = posH?.let { findFirstChildLocal(it, "align") }
                    ?.textContent?.trim()?.lowercase()
                val xPt = when {
                    posHOffsetPt != null -> refLeft + posHOffsetPt
                    posHAlign == "center" -> refLeft + (refW - rawWPt) / 2f
                    posHAlign == "right" -> refLeft + refW - rawWPt
                    else -> refLeft
                }

                val posV = findFirstChildLocal(anchor, "positionV")
                val relFromV = posV?.attributeLocalOrNs("relativeFrom")?.lowercase().orEmpty()
                val (refTop, refH) = when (relFromV) {
                    "page" -> 0f to geom.heightPt
                    "margin", "topmargin" -> geom.marginTopPt to contentH
                    else -> cursorYPt to contentH
                }
                val posVOffsetPt = posV?.let { findFirstChildLocal(it, "posOffset") }
                    ?.textContent?.trim()?.toFloatOrNull()?.div(12_700f)
                val posVAlign = posV?.let { findFirstChildLocal(it, "align") }
                    ?.textContent?.trim()?.lowercase()
                val yPt = when {
                    posVOffsetPt != null -> refTop + posVOffsetPt
                    posVAlign == "center" -> refTop + (refH - rawHPt) / 2f
                    posVAlign == "bottom" -> refTop + refH - rawHPt
                    else -> refTop
                }

                val hasSquareWrap = findFirstChildLocal(anchor, "wrapSquare") != null ||
                    findFirstChildLocal(anchor, "wrapTight") != null ||
                    findFirstChildLocal(anchor, "wrapThrough") != null
                if (hasSquareWrap && rawWPt > 1f && rawHPt > 1f) {
                    val distL = anchor.attributeLocalOrNs("distL")?.toFloatOrNull()?.div(12_700f) ?: 9f
                    val distR = anchor.attributeLocalOrNs("distR")?.toFloatOrNull()?.div(12_700f) ?: 9f
                    val distT = anchor.attributeLocalOrNs("distT")?.toFloatOrNull()?.div(12_700f) ?: 0f
                    val distB = anchor.attributeLocalOrNs("distB")?.toFloatOrNull()?.div(12_700f) ?: 0f
                    wrapExclusions.add(
                        DocxWrapRect(
                            leftPt = xPt - distL,
                            topPt = yPt - distT,
                            rightPt = xPt + rawWPt + distR,
                            bottomPt = yPt + rawHPt + distB
                        )
                    )
                }

                val picEl = collectUnwrappedElements(anchor, "pic").firstOrNull()
                if (picEl != null && rawWPt > 1f && rawHPt > 1f) {
                    val blip = findElementsByLocalName(picEl, "blip").firstOrNull()
                    val rId = blip?.attributeLocalOrNs("embed") ?: blip?.attributeLocalOrNs("link")
                    val imgBytes = rId?.let { docRels[it] }?.let { entries[it] }
                    if (imgBytes != null) {
                        pageItems.add(
                            PositionedDocxItem(
                                behindDoc = behindDoc,
                                relativeHeight = relHeight,
                                order = orderCounter++,
                                element = SlideElement.ImageElement(
                                    xRatio = xPt / geom.widthPt,
                                    yRatio = yPt / geom.heightPt,
                                    wRatio = rawWPt / geom.widthPt,
                                    hRatio = rawHPt / geom.heightPt,
                                    bytes = imgBytes
                                )
                            )
                        )
                        continue
                    }
                }

                val wspEl = collectUnwrappedElements(anchor, "wsp").firstOrNull()
                if (wspEl != null) {
                    val el = parseAnchoredWspShape(
                        wspEl = wspEl,
                        xPt = xPt,
                        yPt = yPt,
                        wPt = rawWPt,
                        hPt = rawHPt,
                        pageW = geom.widthPt,
                        pageH = geom.heightPt,
                        styles = styles,
                        themeColorMap = themeColorMap,
                        numberingFormats = numberingFormats,
                        hyperlinkIds = hyperlinkIds,
                        listCounters = listCounters,
                        hasWatermarkBg = hasWatermarkBg
                    )
                    if (el != null) {
                        pageItems.add(
                            PositionedDocxItem(
                                behindDoc = behindDoc,
                                relativeHeight = relHeight,
                                order = orderCounter++,
                                element = el
                            )
                        )
                    }
                }
            }

            // 2. Place any inline paragraph text (wrapped around active wrapSquare exclusions)
            val spans = extractDocxRuns(
                container = pEl,
                baseRunStyle = paragraphRunBase,
                styles = styles,
                themeColorMap = themeColorMap,
                hyperlinkIds = hyperlinkIds
            )
            val combinedText = spans.joinToString("") { it.text }
            val lineMult = (mergedPara.lineSpacingMultiplier ?: 1.15f).coerceIn(0.85f, 3.0f)
            val spcBeforePt = if (isFirstParaOnPage) 0f else (mergedPara.spacingBeforeDp ?: 0f)
            val spcAfterPt = mergedPara.spacingAfterDp ?: 6f

            if (combinedText.isNotBlank()) {
                val maxSz = spans.mapNotNull { it.fontSizeSp }.maxOrNull()
                    ?: paragraphRunBase.fontSizeSp
                    ?: 14f
                val paraStartY = cursorYPt + spcBeforePt
                var boxLeftPt = geom.marginLeftPt
                var boxRightPt = geom.widthPt - geom.marginRightPt

                for (ex in wrapExclusions) {
                    if (paraStartY < ex.bottomPt && paraStartY + maxSz > ex.topPt) {
                        val leftGap = ex.leftPt - boxLeftPt
                        val rightGap = boxRightPt - ex.rightPt
                        if (rightGap >= leftGap && ex.rightPt > boxLeftPt) {
                            boxLeftPt = ex.rightPt
                        } else if (ex.leftPt < boxRightPt) {
                            boxRightPt = ex.leftPt
                        }
                    }
                }

                val boxWPt = (boxRightPt - boxLeftPt).coerceAtLeast(48f)
                val upperCount = combinedText.count { it.isUpperCase() }
                val letterCount = combinedText.count { it.isLetter() }.coerceAtLeast(1)
                val isMostlyUpper = upperCount.toFloat() / letterCount > 0.6f
                val avgCharWPt = maxSz * (if (isMostlyUpper) 0.66f else 0.50f)
                val estLines = maxOf(
                    1,
                    combinedText.split('\n').sumOf { line ->
                        ceil((line.length * avgCharWPt) / (boxWPt - 4f).coerceAtLeast(24f)).toInt().coerceAtLeast(1)
                    }
                )
                val textHeightPt = estLines * maxSz * lineMult
                val boxHPt = (textHeightPt + 8f).coerceAtLeast(maxSz * 1.4f)

                pageItems.add(
                    PositionedDocxItem(
                        behindDoc = false,
                        relativeHeight = 1_000_000L + orderCounter,
                        order = orderCounter++,
                        element = SlideElement.TextShape(
                            xRatio = boxLeftPt / geom.widthPt,
                            yRatio = paraStartY / geom.heightPt,
                            wRatio = boxWPt / geom.widthPt,
                            hRatio = boxHPt / geom.heightPt,
                            backgroundColorArgb = mergedPara.bgColorArgb,
                            paddingLeftPt = 0f,
                            paddingRightPt = 0f,
                            paddingTopPt = 0f,
                            paddingBottomPt = 0f,
                            paragraphs = listOf(
                                SlideParagraph(
                                    spans = spans,
                                    align = mergedPara.align ?: DocTextAlign.START,
                                    lineSpacingMultiplier = lineMult,
                                    spacingBeforePt = 0f,
                                    spacingAfterPt = 0f
                                )
                            )
                        )
                    )
                )

                cursorYPt = paraStartY + textHeightPt + spcAfterPt
                isFirstParaOnPage = false
            } else {
                val emptyFontSz = paragraphRunBase.fontSizeSp ?: 12f
                val emptyStep = maxOf(geom.linePitchPt, emptyFontSz * lineMult) + spcAfterPt
                cursorYPt += emptyStep
                isFirstParaOnPage = false
            }
        }

        flushPage()
        return pages
    }

    private fun parseAnchoredWspShape(
        wspEl: Element,
        xPt: Float,
        yPt: Float,
        wPt: Float,
        hPt: Float,
        pageW: Float,
        pageH: Float,
        styles: DocxStylesContext,
        themeColorMap: Map<String, Int>,
        numberingFormats: Map<Pair<String, Int>, String>,
        hyperlinkIds: Set<String>,
        listCounters: MutableMap<Pair<String, Int>, Int>,
        hasWatermarkBg: Boolean
    ): SlideElement.TextShape? {
        val spPr = findFirstChildLocal(wspEl, "spPr")
        val styleEl = findFirstChildLocal(wspEl, "style")
        val prstGeom = spPr?.let { findFirstChildLocal(it, "prstGeom") }?.attributeLocalOrNs("prst").orEmpty()
        val isConnector = findFirstChildLocal(wspEl, "cNvCnPr") != null || prstGeom.equals("line", ignoreCase = true)

        val lnEl = spPr?.let { findFirstChildLocal(it, "ln") }
        val lnNoFill = lnEl != null && findFirstChildLocal(lnEl, "noFill") != null
        val lnWidthPt = lnEl?.attributeLocalOrNs("w")?.toFloatOrNull()?.div(12_700f)?.coerceIn(0.5f, 6f) ?: 1.25f
        val lnColor = if (lnNoFill) {
            null
        } else {
            lnEl?.let { findFirstChildLocal(it, "solidFill") }
                ?.let { extractDrawingSolidColor(it, themeColorMap, DEFAULT_CLR_MAP) }
                ?: styleEl?.let { findFirstChildLocal(it, "lnRef") }
                    ?.takeIf { it.attributeLocalOrNs("idx") != "0" }
                    ?.let { extractColorContainer(it, themeColorMap, DEFAULT_CLR_MAP) }
        }

        if (isConnector) {
            val lineColor = lnColor ?: return null
            val effWPt = maxOf(wPt, lnWidthPt, 1.5f)
            val effHPt = maxOf(hPt, lnWidthPt, 1.5f)
            return SlideElement.TextShape(
                xRatio = xPt / pageW,
                yRatio = yPt / pageH,
                wRatio = effWPt / pageW,
                hRatio = effHPt / pageH,
                backgroundColorArgb = lineColor,
                cornerRadiusDp = 0f,
                paddingLeftPt = 0f,
                paddingRightPt = 0f,
                paddingTopPt = 0f,
                paddingBottomPt = 0f,
                paragraphs = emptyList()
            )
        }

        if (wPt <= 0.5f || hPt <= 0.5f) return null

        val rawFillArgb = extractDrawingShapeFillColor(wspEl, themeColorMap)
        val effectiveFillArgb = if (hasWatermarkBg && lnColor == null && rawFillArgb == 0xFFFFFFFF.toInt()) {
            null
        } else {
            rawFillArgb
        }

        val bodyPr = findFirstChildLocal(wspEl, "bodyPr")
        val vAlign = when (bodyPr?.attributeLocalOrNs("anchor")?.lowercase()) {
            "ctr" -> SlideVerticalAlign.CENTER
            "b" -> SlideVerticalAlign.BOTTOM
            else -> SlideVerticalAlign.TOP
        }
        val padL = bodyPr?.attributeLocalOrNs("lIns")?.toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 7.2f
        val padR = bodyPr?.attributeLocalOrNs("rIns")?.toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 7.2f
        val padT = bodyPr?.attributeLocalOrNs("tIns")?.toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3.6f
        val padB = bodyPr?.attributeLocalOrNs("bIns")?.toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3.6f

        val txbxContent = findFirstChildLocal(wspEl, "txbx")?.let { findFirstChildLocal(it, "txbxContent") }
        val slideParagraphs = mutableListOf<SlideParagraph>()

        if (txbxContent != null) {
            var pendingBlankPt = 0f
            for (pEl in collectBodyParagraphElements(txbxContent)) {
                val pPr = findFirstChildLocal(pEl, "pPr")
                val pStyleId = pPr?.let { findFirstChildLocal(it, "pStyle") }?.attributeLocalOrNs("val")
                    ?: styles.defaultParaStyleId
                val baseParaStyle = pStyleId?.let { styles.paraStyles[it] } ?: styles.defaultParaStyle
                val inlineParaStyle = pPr?.let { parseDocxPPr(it, themeColorMap) } ?: DocxParaStyle()
                val mergedPara = baseParaStyle.merge(inlineParaStyle)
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
                    themeColorMap = themeColorMap,
                    hyperlinkIds = hyperlinkIds
                )
                val combined = spans.joinToString("") { it.text }
                val lineMult = (mergedPara.lineSpacingMultiplier ?: 1.15f).coerceIn(0.85f, 3.0f)
                val spcBef = if (slideParagraphs.isNotEmpty() || pendingBlankPt > 0f) {
                    mergedPara.spacingBeforeDp ?: 0f
                } else {
                    0f
                }
                val spcAft = mergedPara.spacingAfterDp ?: 4f

                if (combined.isBlank()) {
                    if (slideParagraphs.isNotEmpty()) {
                        val sz = paragraphRunBase.fontSizeSp ?: 10f
                        pendingBlankPt += (sz * lineMult + spcBef + spcAft).coerceIn(2f, 48f)
                    }
                    continue
                }

                if (pendingBlankPt > 0f && slideParagraphs.isNotEmpty()) {
                    val prev = slideParagraphs.last()
                    slideParagraphs[slideParagraphs.lastIndex] = prev.copy(
                        spacingAfterPt = (prev.spacingAfterPt + pendingBlankPt).coerceIn(0f, 96f)
                    )
                    pendingBlankPt = 0f
                }

                var listMarker: String? = null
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

                slideParagraphs.add(
                    SlideParagraph(
                        spans = spans,
                        align = mergedPara.align ?: DocTextAlign.START,
                        indentLevel = (mergedPara.indentLevel ?: 0).coerceIn(0, 5),
                        isBullet = listMarker != null,
                        bulletChar = listMarker ?: "•",
                        lineSpacingMultiplier = lineMult,
                        spacingBeforePt = spcBef,
                        spacingAfterPt = spcAft
                    )
                )
            }
            if (slideParagraphs.isNotEmpty()) {
                val lastIdx = slideParagraphs.lastIndex
                slideParagraphs[lastIdx] = slideParagraphs[lastIdx].copy(spacingAfterPt = 0f)
            }
        }

        if (slideParagraphs.isEmpty() && effectiveFillArgb == null && lnColor == null) return null

        val cornerDp = when {
            prstGeom.equals("roundRect", ignoreCase = true) -> 8f
            else -> 0f
        }
        return SlideElement.TextShape(
            xRatio = xPt / pageW,
            yRatio = yPt / pageH,
            wRatio = wPt / pageW,
            hRatio = hPt / pageH,
            backgroundColorArgb = effectiveFillArgb,
            borderColorArgb = lnColor,
            borderWidthDp = lnWidthPt,
            cornerRadiusDp = cornerDp,
            isOval = prstGeom.equals("ellipse", ignoreCase = true),
            verticalAlign = vAlign,
            paddingLeftPt = padL,
            paddingRightPt = padR,
            paddingTopPt = padT,
            paddingBottomPt = padB,
            paragraphs = slideParagraphs
        )
    }
}
