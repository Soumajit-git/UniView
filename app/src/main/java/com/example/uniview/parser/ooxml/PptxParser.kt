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
import com.example.uniview.model.SlideAnimationEffect
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideInteractiveTrigger
import com.example.uniview.model.SlideParagraph
import com.example.uniview.model.SlideTransitionType
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.DEFAULT_CLR_MAP
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.attributeLocalOrNs
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.classifyFontFamily
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.directChildrenUnwrapped
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.ensureContrastingTextColor
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.extractColorContainer
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.extractDrawingSolidColor
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.extractTrailingNumber
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findElementsByLocalName
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findFirstChildLocal
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.mergeAdjacentSpans
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseClrMap
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseClrMapOverride
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseDrawingChartXml
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseRelationships
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseThemeColorMapFromDoc
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseXml
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.readZipEntries
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.resolveSchemeColor
import org.w3c.dom.Element
import java.io.InputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object PptxParser {

    private data class PptxThemeInfo(
        val colorMap: Map<String, Int> = emptyMap(),
        val majorFont: String? = null,
        val minorFont: String? = null
    )

    private data class PptxRunDefaults(
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val strike: Boolean? = null,
        val fontSizePt: Float? = null,
        val textColorArgb: Int? = null,
        val fontFamily: DocFontFamily? = null,
        val superscript: Boolean? = null,
        val subscript: Boolean? = null,
        val isHyperlink: Boolean = false
    ) {
        fun merge(over: PptxRunDefaults): PptxRunDefaults = PptxRunDefaults(
            bold = over.bold ?: bold,
            italic = over.italic ?: italic,
            underline = over.underline ?: underline,
            strike = over.strike ?: strike,
            fontSizePt = over.fontSizePt ?: fontSizePt,
            textColorArgb = over.textColorArgb ?: textColorArgb,
            fontFamily = over.fontFamily ?: fontFamily,
            superscript = over.superscript ?: superscript,
            subscript = over.subscript ?: subscript,
            isHyperlink = over.isHyperlink || isHyperlink
        )
    }

    private data class PptxParaStyle(
        val align: DocTextAlign? = null,
        val isBullet: Boolean? = null,
        val bulletChar: String? = null,
        val isAutoNum: Boolean = false,
        val autoNumType: String? = null,
        val bulletColorArgb: Int? = null,
        val lineSpacingMultiplier: Float? = null,
        val spacingBeforePt: Float? = null,
        val spacingAfterPt: Float? = null,
        val defRPr: PptxRunDefaults = PptxRunDefaults()
    ) {
        fun merge(over: PptxParaStyle): PptxParaStyle = PptxParaStyle(
            align = over.align ?: align,
            isBullet = over.isBullet ?: isBullet,
            bulletChar = over.bulletChar ?: bulletChar,
            isAutoNum = over.isAutoNum || isAutoNum,
            autoNumType = over.autoNumType ?: autoNumType,
            bulletColorArgb = over.bulletColorArgb ?: bulletColorArgb,
            lineSpacingMultiplier = over.lineSpacingMultiplier ?: lineSpacingMultiplier,
            spacingBeforePt = over.spacingBeforePt ?: spacingBeforePt,
            spacingAfterPt = over.spacingAfterPt ?: spacingAfterPt,
            defRPr = defRPr.merge(over.defRPr)
        )
    }

    private data class PptxBodyProps(
        val verticalAlign: SlideVerticalAlign = SlideVerticalAlign.TOP,
        val paddingLeftPt: Float = 4f,
        val paddingRightPt: Float = 4f,
        val paddingTopPt: Float = 3f,
        val paddingBottomPt: Float = 3f,
        val fontScale: Float = 1f,
        val lnSpcReduction: Float = 0f
    )

    private class PptxPlaceholderTemplate(
        val bounds: FloatArray?,
        val listStyles: Map<Int, PptxParaStyle>,
        val bodyProps: PptxBodyProps?,
        val fillStyle: FillStyle?,
        val borderColorArgb: Int?
    )

    private data class PptxMasterInfo(
        val themeInfo: PptxThemeInfo,
        val clrMap: Map<String, String>,
        val backgroundFill: FillStyle?,
        val titleStyles: Map<Int, PptxParaStyle>,
        val bodyStyles: Map<Int, PptxParaStyle>,
        val otherStyles: Map<Int, PptxParaStyle>,
        val placeholders: Map<Pair<String, String>, PptxPlaceholderTemplate>,
        val staticElements: List<SlideElement>
    )

    private data class PptxLayoutInfo(
        val master: PptxMasterInfo?,
        val clrMap: Map<String, String>,
        val themeInfo: PptxThemeInfo,
        val backgroundFill: FillStyle?,
        val showMasterSp: Boolean,
        val placeholders: Map<Pair<String, String>, PptxPlaceholderTemplate>,
        val staticElements: List<SlideElement>
    )

    private class XfrmInfo(
        val bounds: FloatArray?,
        val rotationDeg: Float = 0f,
        val flipH: Boolean = false,
        val flipV: Boolean = false
    )

    private data class CoordTransform(
        val offsetX: Double = 0.0,
        val offsetY: Double = 0.0,
        val scaleX: Double = 1.0,
        val scaleY: Double = 1.0,
        val rotationDeg: Float = 0f,
        val flipH: Boolean = false,
        val flipV: Boolean = false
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
            val grpRot = grpXfrm.getAttribute("rot").toFloatOrNull()?.div(60_000f) ?: 0f
            val grpFlipH = grpXfrm.getAttribute("flipH").let { it == "1" || it.equals("true", true) }
            val grpFlipV = grpXfrm.getAttribute("flipV").let { it == "1" || it.equals("true", true) }

            return CoordTransform(
                offsetX = childOffsetX,
                offsetY = childOffsetY,
                scaleX = childScaleX,
                scaleY = childScaleY,
                rotationDeg = (rotationDeg + grpRot) % 360f,
                flipH = flipH xor grpFlipH,
                flipV = flipV xor grpFlipV
            )
        }
    }

    fun parse(inputStream: InputStream): RenderedDocument.Presentation {
        val entries = readZipEntries(inputStream)
        val presentationBytes = entries["ppt/presentation.xml"]
            ?: throw CorruptedDocumentException("Invalid PPTX structure: missing ppt/presentation.xml")

        val presRels = entries["ppt/_rels/presentation.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "ppt") }
            .orEmpty()

        val defaultThemePath = presRels.values.firstOrNull { it.contains("theme/theme") && it.endsWith(".xml") }
            ?: "ppt/theme/theme1.xml"
        val defaultThemeInfo = entries[defaultThemePath]?.let(::parseThemeInfo) ?: PptxThemeInfo()

        val presDoc = parseXml(presentationBytes)
        val sldSz = findElementsByLocalName(presDoc.documentElement, "sldSz").firstOrNull()
        val slideCx = sldSz?.getAttribute("cx")?.toLongOrNull() ?: 9_144_000L
        val slideCy = sldSz?.getAttribute("cy")?.toLongOrNull() ?: 5_143_500L
        val slideWidthPt = (slideCx / 12_700f).coerceIn(180f, 10_000f)
        val slideHeightPt = (slideCy / 12_700f).coerceIn(180f, 10_000f)

        val sldIdElements = findElementsByLocalName(presDoc.documentElement, "sldId")
        val slidePaths = sldIdElements.mapNotNull { el ->
            val rId = el.attributeLocalOrNs("id")
            rId?.let { presRels[it] }
        }.ifEmpty {
            entries.keys.asSequence()
                .filter { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
                .sortedBy { extractTrailingNumber(it) }
                .toList()
        }

        val masterCache = mutableMapOf<String, PptxMasterInfo>()
        val layoutCache = mutableMapOf<String, PptxLayoutInfo?>()

        if (slidePaths.isEmpty()) {
            val templateSlides = buildTemplateLayoutPreviewSlides(
                entries = entries,
                defaultThemeInfo = defaultThemeInfo,
                masterCache = masterCache,
                layoutCache = layoutCache,
                slideCx = slideCx,
                slideCy = slideCy,
                slideWidthPt = slideWidthPt,
                slideHeightPt = slideHeightPt
            )
            if (templateSlides.isEmpty()) {
                throw CorruptedDocumentException("No slides found in PPTX presentation.")
            }
            return RenderedDocument.Presentation(slides = templateSlides)
        }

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
                        defaultThemeInfo = defaultThemeInfo,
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
                defaultThemeInfo = defaultThemeInfo,
                layoutInfo = layoutInfo,
                slideCx = slideCx,
                slideCy = slideCy,
                slideWidthPt = slideWidthPt,
                slideHeightPt = slideHeightPt,
                notes = notesText
            )
        }

        if (slides.isEmpty()) {
            throw CorruptedDocumentException("No slides found in PPTX presentation.")
        }

        return RenderedDocument.Presentation(slides = slides)
    }

    private fun buildTemplateLayoutPreviewSlides(
        entries: Map<String, ByteArray>,
        defaultThemeInfo: PptxThemeInfo,
        masterCache: MutableMap<String, PptxMasterInfo>,
        layoutCache: MutableMap<String, PptxLayoutInfo?>,
        slideCx: Long,
        slideCy: Long,
        slideWidthPt: Float,
        slideHeightPt: Float
    ): List<SlideData> {
        val layoutPaths = entries.keys
            .filter { it.startsWith("ppt/slideLayouts/slideLayout") && it.endsWith(".xml") }
            .sortedBy { extractTrailingNumber(it) }

        if (layoutPaths.isNotEmpty()) {
            return layoutPaths.mapIndexedNotNull { idx, layoutPath ->
                val layoutInfo = layoutCache.getOrPut(layoutPath) {
                    loadPptxLayout(layoutPath, entries, defaultThemeInfo, masterCache, slideCx, slideCy)
                } ?: return@mapIndexedNotNull null
                val layoutDoc = entries[layoutPath]?.let { runCatching { parseXml(it) }.getOrNull() }
                val layoutName = layoutDoc?.documentElement?.let { findFirstChildLocal(it, "cSld") }
                    ?.getAttribute("name")?.takeIf { it.isNotBlank() }
                    ?: "Layout ${idx + 1}"
                val elements = mutableListOf<SlideElement>()
                if (layoutInfo.showMasterSp) {
                    layoutInfo.master?.staticElements?.let(elements::addAll)
                }
                elements.addAll(layoutInfo.staticElements)

                val spTree = layoutDoc?.documentElement?.let { findElementsByLocalName(it, "spTree").firstOrNull() }
                if (spTree != null) {
                    val layoutDir = layoutPath.substringBeforeLast('/', "ppt/slideLayouts")
                    val layoutFile = layoutPath.substringAfterLast('/')
                    val layoutRels = entries["$layoutDir/_rels/$layoutFile.rels"]
                        ?.let { parseRelationships(it, baseDir = layoutDir) }
                        .orEmpty()
                    val defaultTextColor = ensureContrastingTextColor(
                        resolveSchemeColor("tx1", layoutInfo.themeInfo.colorMap, layoutInfo.clrMap),
                        layoutInfo.backgroundFill?.solidColorArgb
                    )
                    for (sp in directChildrenUnwrapped(spTree).filter {
                        (it.localName ?: it.nodeName.substringAfter(':')) == "sp"
                    }) {
                        val phEl = findFirstChildLocal(sp, "nvSpPr")
                            ?.let { findFirstChildLocal(it, "nvPr") }
                            ?.let { findFirstChildLocal(it, "ph") }
                            ?: continue
                        val parsed = parsePptxSpElement(
                            spEl = sp,
                            rels = layoutRels,
                            entries = entries,
                            themeInfo = layoutInfo.themeInfo,
                            clrMap = layoutInfo.clrMap,
                            layoutInfo = layoutInfo,
                            slideCx = slideCx,
                            slideCy = slideCy,
                            transform = CoordTransform(),
                            defaultTextColor = defaultTextColor,
                            timingMap = emptyMap(),
                            slideNumber = idx + 1
                        )
                        if (parsed != null && parsed.paragraphs.isNotEmpty()) {
                            elements.add(parsed)
                        } else {
                            val spPr = findFirstChildLocal(sp, "spPr")
                            val bounds = spPr?.let { extractXfrmBounds(it, slideCx, slideCy, CoordTransform()) }
                            if (bounds != null) {
                                val phType = phEl.getAttribute("type").ifBlank { "body" }
                                val label = when (phType) {
                                    "title", "ctrTitle" -> "Title Placeholder"
                                    "subTitle" -> "Subtitle Placeholder"
                                    "dt" -> "Date"
                                    "ftr" -> "Footer"
                                    "sldNum" -> "${idx + 1}"
                                    else -> "Content Placeholder"
                                }
                                elements.add(
                                    SlideElement.TextShape(
                                        xRatio = bounds[0],
                                        yRatio = bounds[1],
                                        wRatio = bounds[2],
                                        hRatio = bounds[3],
                                        borderColorArgb = (defaultTextColor ?: 0xFF64748B.toInt()) and 0x00FFFFFF or (0x55 shl 24),
                                        isDashed = true,
                                        paragraphs = listOf(
                                            SlideParagraph(
                                                spans = listOf(
                                                    RichTextSpan(
                                                        text = label,
                                                        italic = true,
                                                        fontSizeSp = if (phType.contains("title", true)) 22f else 13f,
                                                        textColorArgb = defaultTextColor
                                                    )
                                                ),
                                                align = if (phType == "ctrTitle") DocTextAlign.CENTER else DocTextAlign.START
                                            )
                                        )
                                    )
                                )
                            }
                        }
                    }
                }

                SlideData(
                    slideNumber = idx + 1,
                    widthPt = slideWidthPt,
                    heightPt = slideHeightPt,
                    backgroundColorArgb = layoutInfo.backgroundFill?.solidColorArgb,
                    defaultTextColorArgb = ensureContrastingTextColor(
                        resolveSchemeColor("tx1", layoutInfo.themeInfo.colorMap, layoutInfo.clrMap),
                        layoutInfo.backgroundFill?.solidColorArgb
                    ),
                    elements = elements,
                    notes = "Template Layout: $layoutName",
                    backgroundFill = layoutInfo.backgroundFill
                )
            }
        }

        val masterPaths = entries.keys
            .filter { it.startsWith("ppt/slideMasters/slideMaster") && it.endsWith(".xml") }
            .sortedBy { extractTrailingNumber(it) }
        return masterPaths.mapIndexedNotNull { idx, masterPath ->
            val master = loadPptxMaster(masterPath, entries, defaultThemeInfo, masterCache, slideCx, slideCy)
                ?: return@mapIndexedNotNull null
            SlideData(
                slideNumber = idx + 1,
                widthPt = slideWidthPt,
                heightPt = slideHeightPt,
                backgroundColorArgb = master.backgroundFill?.solidColorArgb,
                defaultTextColorArgb = ensureContrastingTextColor(
                    resolveSchemeColor("tx1", master.themeInfo.colorMap, master.clrMap),
                    master.backgroundFill?.solidColorArgb
                ),
                elements = master.staticElements,
                notes = "Template Master ${idx + 1}",
                backgroundFill = master.backgroundFill
            )
        }
    }

    private fun parseThemeInfo(bytes: ByteArray): PptxThemeInfo {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return PptxThemeInfo()
        val colorMap = parseThemeColorMapFromDoc(doc)
        val fontScheme = findElementsByLocalName(doc.documentElement, "fontScheme").firstOrNull()
        val majorFont = fontScheme?.let { findFirstChildLocal(it, "majorFont") }
            ?.let { findFirstChildLocal(it, "latin") }
            ?.getAttribute("typeface")
            ?.takeIf { it.isNotBlank() }
        val minorFont = fontScheme?.let { findFirstChildLocal(it, "minorFont") }
            ?.let { findFirstChildLocal(it, "latin") }
            ?.getAttribute("typeface")
            ?.takeIf { it.isNotBlank() }
        return PptxThemeInfo(
            colorMap = colorMap,
            majorFont = majorFont,
            minorFont = minorFont
        )
    }

    private fun loadPptxMaster(
        masterPath: String,
        entries: Map<String, ByteArray>,
        defaultThemeInfo: PptxThemeInfo,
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
        val themeInfo = themePath?.let { entries[it] }?.let(::parseThemeInfo) ?: defaultThemeInfo
        val themeMap = themeInfo.colorMap
        val clrMap = parseClrMap(findFirstChildLocal(root, "clrMap"))
        val bgFill = parseSlideBackground(root, masterRels, entries, themeMap, clrMap)

        val txStyles = findFirstChildLocal(root, "txStyles")
        val titleStyles = txStyles?.let { findFirstChildLocal(it, "titleStyle") }
            ?.let { parseListStyle(it, themeInfo, clrMap) }.orEmpty()
        val bodyStyles = txStyles?.let { findFirstChildLocal(it, "bodyStyle") }
            ?.let { parseListStyle(it, themeInfo, clrMap) }.orEmpty()
        val otherStyles = txStyles?.let { findFirstChildLocal(it, "otherStyle") }
            ?.let { parseListStyle(it, themeInfo, clrMap) }.orEmpty()

        val placeholders = mutableMapOf<Pair<String, String>, PptxPlaceholderTemplate>()
        val staticElements = mutableListOf<SlideElement>()
        val spTree = findElementsByLocalName(root, "spTree").firstOrNull()
        if (spTree != null) {
            extractTemplateSpTree(
                spTree = spTree,
                rels = masterRels,
                entries = entries,
                themeInfo = themeInfo,
                clrMap = clrMap,
                slideCx = slideCx,
                slideCy = slideCy,
                transform = CoordTransform(),
                placeholders = placeholders,
                staticElements = staticElements
            )
        }

        val info = PptxMasterInfo(
            themeInfo = themeInfo,
            clrMap = clrMap,
            backgroundFill = bgFill,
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
        defaultThemeInfo: PptxThemeInfo,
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
            loadPptxMaster(it, entries, defaultThemeInfo, masterCache, slideCx, slideCy)
        }

        val themeInfo = master?.themeInfo ?: defaultThemeInfo
        val themeMap = themeInfo.colorMap
        val clrMap = parseClrMapOverride(findFirstChildLocal(root, "clrMapOvr"), master?.clrMap ?: DEFAULT_CLR_MAP)
        val showMasterSp = root.getAttribute("showMasterSp").let { it.isBlank() || it == "1" || it.equals("true", true) }
        val bgFill = parseSlideBackground(root, layoutRels, entries, themeMap, clrMap) ?: master?.backgroundFill

        val placeholders = mutableMapOf<Pair<String, String>, PptxPlaceholderTemplate>()
        val staticElements = mutableListOf<SlideElement>()
        val spTree = findElementsByLocalName(root, "spTree").firstOrNull()
        if (spTree != null) {
            extractTemplateSpTree(
                spTree = spTree,
                rels = layoutRels,
                entries = entries,
                themeInfo = themeInfo,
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
            themeInfo = themeInfo,
            backgroundFill = bgFill,
            showMasterSp = showMasterSp,
            placeholders = placeholders,
            staticElements = staticElements
        )
    }

    private fun extractTemplateSpTree(
        spTree: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        placeholders: MutableMap<Pair<String, String>, PptxPlaceholderTemplate>,
        staticElements: MutableList<SlideElement>
    ) {
        val themeMap = themeInfo.colorMap
        for (child in directChildrenUnwrapped(spTree)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "grpSp" -> {
                    val grpXfrm = findFirstChildLocal(child, "grpSpPr")?.let { findFirstChildLocal(it, "xfrm") }
                    val nextTransform = if (grpXfrm != null) transform.compose(grpXfrm) else transform
                    extractTemplateSpTree(
                        spTree = child,
                        rels = rels,
                        entries = entries,
                        themeInfo = themeInfo,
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
                        ?.let { parseListStyle(it, themeInfo, clrMap) }.orEmpty()
                    val bodyProps = txBody?.let { findFirstChildLocal(it, "bodyPr") }?.let(::parseBodyProps)
                    val shapeStyle = findFirstChildLocal(child, "style")
                    val fillStyle = spPr?.let { extractFillStyle(it, shapeStyle, rels, entries, themeMap, clrMap) }
                    val border = spPr?.let { extractBorderInfo(it, shapeStyle, themeMap, clrMap) }?.first

                    if (phEl != null) {
                        val phType = phEl.getAttribute("type").ifBlank { "body" }
                        val phIdx = phEl.getAttribute("idx")
                        val tpl = PptxPlaceholderTemplate(
                            bounds = bounds,
                            listStyles = lstStyle,
                            bodyProps = bodyProps,
                            fillStyle = fillStyle,
                            borderColorArgb = border
                        )
                        placeholders[phType to phIdx] = tpl
                        if (phIdx.isNotBlank() && !placeholders.containsKey(phType to "")) {
                            placeholders[phType to ""] = tpl
                        }
                    } else {
                        val element = parsePptxSpElement(
                            spEl = child,
                            rels = rels,
                            entries = entries,
                            themeInfo = themeInfo,
                            clrMap = clrMap,
                            layoutInfo = null,
                            slideCx = slideCx,
                            slideCy = slideCy,
                            transform = transform,
                            defaultTextColor = resolveSchemeColor("tx1", themeMap, clrMap),
                            timingMap = emptyMap()
                        )
                        if (element != null) {
                            staticElements.add(element)
                        }
                    }
                }
                "cxnSp" -> {
                    parsePptxConnectorElement(child, themeMap, clrMap, slideCx, slideCy, transform, emptyMap())
                        ?.let(staticElements::add)
                }
                "pic" -> {
                    parsePptxPicElement(child, rels, entries, slideCx, slideCy, transform, emptyMap())
                        ?.let(staticElements::add)
                }
            }
        }
    }

    private fun parseSlideBackground(
        root: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): FillStyle? {
        val cSld = findFirstChildLocal(root, "cSld") ?: root
        val bg = findFirstChildLocal(cSld, "bg") ?: return null
        val bgPr = findFirstChildLocal(bg, "bgPr")
        if (bgPr != null) {
            return extractFillStyle(bgPr, null, rels, entries, themeMap, clrMap)
        }
        val bgRef = findFirstChildLocal(bg, "bgRef") ?: return null
        return extractColorContainer(bgRef, themeMap, clrMap)?.let { FillStyle(solidColorArgb = it) }
    }

    private fun parseSlideTransition(root: Element): Pair<SlideTransitionType, Int> {
        val transitionEl = directChildrenUnwrapped(root).firstOrNull {
            (it.localName ?: it.nodeName.substringAfter(':')) == "transition"
        } ?: findFirstChildLocal(root, "transition")
            ?: return SlideTransitionType.NONE to 450

        val explicitDur = transitionEl.attributeLocalOrNs("dur")?.toIntOrNull()?.coerceIn(120, 2000)
        val spd = transitionEl.getAttribute("spd").lowercase()
        val durationMs = explicitDur ?: when (spd) {
            "slow" -> 800
            "fast" -> 250
            "med" -> 480
            else -> 450
        }

        val childNames = directChildrenUnwrapped(transitionEl).map {
            (it.localName ?: it.nodeName.substringAfter(':')).lowercase()
        }
        val type = when {
            // PowerPoint Morph (<p159:morph>) degrades gracefully to smooth crossfade.
            childNames.any { it == "fade" || it == "dissolve" || it == "morph" } -> SlideTransitionType.FADE
            childNames.any { it == "push" } -> SlideTransitionType.PUSH
            childNames.any { it == "wipe" || it == "blinds" || it == "strips" } -> SlideTransitionType.WIPE
            childNames.any { it == "split" } -> SlideTransitionType.SPLIT
            childNames.any { it == "cover" || it == "pull" || it == "uncover" } -> SlideTransitionType.COVER
            childNames.any { it == "zoom" } -> SlideTransitionType.ZOOM
            childNames.isNotEmpty() -> SlideTransitionType.FADE
            else -> SlideTransitionType.NONE
        }
        return type to durationMs
    }

    private data class ParsedSlideTiming(
        val stepMap: Map<String, Pair<Int, SlideAnimationEffect>>,
        val interactiveTriggers: List<SlideInteractiveTrigger>
    )

    private fun parseSlideTiming(root: Element): ParsedSlideTiming {
        val timingEl = directChildrenUnwrapped(root).firstOrNull {
            (it.localName ?: it.nodeName.substringAfter(':')) == "timing"
        } ?: findFirstChildLocal(root, "timing") ?: return ParsedSlideTiming(emptyMap(), emptyList())
        val result = linkedMapOf<String, Pair<Int, SlideAnimationEffect>>()
        var nextStep = 1

        fun detectEffect(container: Element): SlideAnimationEffect {
            for (cTn in findElementsByLocalName(container, "cTn")) {
                val presetId = cTn.getAttribute("presetID")
                when (presetId) {
                    "2", "12" -> return SlideAnimationEffect.FLY_IN
                    "22" -> return SlideAnimationEffect.WIPE_IN
                    "23", "53" -> return SlideAnimationEffect.ZOOM_IN
                    "10", "1" -> return SlideAnimationEffect.FADE_IN
                }
            }
            if (findElementsByLocalName(container, "animMotion").isNotEmpty()) return SlideAnimationEffect.FLY_IN
            if (findElementsByLocalName(container, "animScale").isNotEmpty()) return SlideAnimationEffect.ZOOM_IN
            val animEffect = findElementsByLocalName(container, "animEffect").firstOrNull()
            if (animEffect != null) {
                val filter = animEffect.getAttribute("filter").lowercase()
                return when {
                    filter.contains("wipe") -> SlideAnimationEffect.WIPE_IN
                    filter.contains("fly") || filter.contains("slide") -> SlideAnimationEffect.FLY_IN
                    filter.contains("zoom") || filter.contains("box") -> SlideAnimationEffect.ZOOM_IN
                    else -> SlideAnimationEffect.FADE_IN
                }
            }
            return SlideAnimationEffect.FADE_IN
        }

        val allCtns = findElementsByLocalName(timingEl, "cTn")
        val mainSeqEl = allCtns.firstOrNull { it.getAttribute("nodeType").equals("mainSeq", true) }
        val mainChildTnLst = mainSeqEl?.let { findFirstChildLocal(it, "childTnLst") }
        if (mainChildTnLst != null) {
            for (clickGroup in directChildrenUnwrapped(mainChildTnLst)) {
                val spTargets = findElementsByLocalName(clickGroup, "spTgt")
                    .mapNotNull { it.getAttribute("spid").takeIf(String::isNotBlank) }
                    .distinct()
                if (spTargets.isEmpty()) continue
                val effect = detectEffect(clickGroup)
                val step = nextStep++
                for (spId in spTargets) {
                    if (!result.containsKey(spId)) {
                        result[spId] = step to effect
                    }
                }
            }
        }

        val interactiveTriggers = mutableListOf<SlideInteractiveTrigger>()
        val interactiveManagedSpIds = hashSetOf<String>()
        for (seqCtn in allCtns) {
            if (!seqCtn.getAttribute("nodeType").equals("interactiveSeq", true)) continue
            val triggerSpId = findFirstChildLocal(seqCtn, "stCondLst")
                ?.let { findElementsByLocalName(it, "spTgt").firstOrNull() }
                ?.getAttribute("spid")
                ?.takeIf { it.isNotBlank() }
                ?: continue
            val seqChildTnLst = findFirstChildLocal(seqCtn, "childTnLst") ?: continue
            val primaryPar = directChildrenUnwrapped(seqChildTnLst).firstOrNull() ?: seqChildTnLst
            val enterSpIds = linkedSetOf<String>()
            val exitSpIds = linkedSetOf<String>()
            for (cTn in findElementsByLocalName(primaryPar, "cTn")) {
                val presetClass = cTn.getAttribute("presetClass").lowercase()
                if (presetClass == "entr" || presetClass == "exit") {
                    for (spTgt in findElementsByLocalName(cTn, "spTgt")) {
                        val spid = spTgt.getAttribute("spid").takeIf { it.isNotBlank() } ?: continue
                        interactiveManagedSpIds.add(spid)
                        if (presetClass == "entr") {
                            enterSpIds.add(spid)
                        } else {
                            exitSpIds.add(spid)
                        }
                    }
                }
            }
            if (enterSpIds.isNotEmpty()) {
                interactiveTriggers.add(
                    SlideInteractiveTrigger(
                        triggerSpId = triggerSpId,
                        enterSpIds = enterSpIds.toList(),
                        exitSpIds = (exitSpIds - enterSpIds).toList()
                    )
                )
            }
        }

        val bldLst = findFirstChildLocal(timingEl, "bldLst")
        if (bldLst != null && (mainChildTnLst != null || interactiveTriggers.isEmpty())) {
            for (bldP in findElementsByLocalName(bldLst, "bldP")) {
                val spId = bldP.getAttribute("spid").takeIf { it.isNotBlank() } ?: continue
                if (!result.containsKey(spId) && spId !in interactiveManagedSpIds) {
                    result[spId] = (nextStep++) to SlideAnimationEffect.FADE_IN
                }
            }
        }

        return ParsedSlideTiming(
            stepMap = result,
            interactiveTriggers = interactiveTriggers
        )
    }

    private fun parsePptxSlide(
        slideNumber: Int,
        slideBytes: ByteArray,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        defaultThemeInfo: PptxThemeInfo,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        slideWidthPt: Float,
        slideHeightPt: Float,
        notes: String?
    ): SlideData {
        val doc = parseXml(slideBytes)
        val root = doc.documentElement
        val themeInfo = layoutInfo?.themeInfo ?: defaultThemeInfo
        val themeMap = themeInfo.colorMap
        val clrMap = parseClrMapOverride(
            findFirstChildLocal(root, "clrMapOvr"),
            layoutInfo?.clrMap ?: DEFAULT_CLR_MAP
        )

        val slideBgFill = parseSlideBackground(root, slideRels, entries, themeMap, clrMap)
            ?: layoutInfo?.backgroundFill
        val slideBg = slideBgFill?.solidColorArgb

        val rawTx1 = resolveSchemeColor("tx1", themeMap, clrMap)
        val defaultTextColor = ensureContrastingTextColor(rawTx1, slideBg)
        val (transitionType, transitionDurationMs) = parseSlideTransition(root)
        val timing = parseSlideTiming(root)
        val isHidden = root.getAttribute("show").let { it == "0" || it.equals("false", true) }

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
                themeInfo = themeInfo,
                clrMap = clrMap,
                layoutInfo = layoutInfo,
                slideCx = slideCx,
                slideCy = slideCy,
                transform = CoordTransform(),
                defaultTextColor = defaultTextColor,
                timingMap = timing.stepMap,
                slideNumber = slideNumber,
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
            notes = notes?.takeIf { it.isNotBlank() },
            backgroundFill = slideBgFill,
            transitionType = transitionType,
            transitionDurationMs = transitionDurationMs,
            isHidden = isHidden,
            interactiveTriggers = timing.interactiveTriggers
        )
    }

    private fun extractSpTreeElements(
        spTree: Element,
        slideRels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        defaultTextColor: Int?,
        timingMap: Map<String, Pair<Int, SlideAnimationEffect>>,
        slideNumber: Int?,
        outElements: MutableList<SlideElement>
    ) {
        val themeMap = themeInfo.colorMap
        for (child in directChildrenUnwrapped(spTree)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "grpSp" -> {
                    val grpXfrm = findFirstChildLocal(child, "grpSpPr")?.let { findFirstChildLocal(it, "xfrm") }
                    val nextTransform = if (grpXfrm != null) transform.compose(grpXfrm) else transform
                    extractSpTreeElements(
                        spTree = child,
                        slideRels = slideRels,
                        entries = entries,
                        themeInfo = themeInfo,
                        clrMap = clrMap,
                        layoutInfo = layoutInfo,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        transform = nextTransform,
                        defaultTextColor = defaultTextColor,
                        timingMap = timingMap,
                        slideNumber = slideNumber,
                        outElements = outElements
                    )
                }
                "sp" -> {
                    parsePptxSpElement(
                        spEl = child,
                        rels = slideRels,
                        entries = entries,
                        themeInfo = themeInfo,
                        clrMap = clrMap,
                        layoutInfo = layoutInfo,
                        slideCx = slideCx,
                        slideCy = slideCy,
                        transform = transform,
                        defaultTextColor = defaultTextColor,
                        timingMap = timingMap,
                        slideNumber = slideNumber
                    )?.let(outElements::add)
                }
                "cxnSp" -> {
                    parsePptxConnectorElement(child, themeMap, clrMap, slideCx, slideCy, transform, timingMap)
                        ?.let(outElements::add)
                }
                "pic" -> {
                    parsePptxPicElement(child, slideRels, entries, slideCx, slideCy, transform, timingMap)
                        ?.let(outElements::add)
                }
                "graphicFrame" -> {
                    val spId = extractShapeId(child, "nvGraphicFramePr")
                    val anim = spId?.let { timingMap[it] }
                    val xfrmInfo = findFirstChildLocal(child, "xfrm")
                        ?.let { extractDirectXfrmInfo(it, slideCx, slideCy, transform) }

                    var emittedFrameElement = false
                    for (tbl in findElementsByLocalName(child, "tbl")) {
                        val (rows, colWidthsPt) = parseDrawingTable(tbl, themeInfo, clrMap)
                        if (rows.isNotEmpty()) {
                            emittedFrameElement = true
                            outElements.add(
                                SlideElement.TableElement(
                                    xRatio = xfrmInfo?.bounds?.getOrNull(0),
                                    yRatio = xfrmInfo?.bounds?.getOrNull(1),
                                    wRatio = xfrmInfo?.bounds?.getOrNull(2),
                                    hRatio = xfrmInfo?.bounds?.getOrNull(3),
                                    rows = rows,
                                    columnWidthsPt = colWidthsPt,
                                    spId = spId,
                                    rotationDeg = xfrmInfo?.rotationDeg ?: 0f,
                                    flipH = xfrmInfo?.flipH ?: false,
                                    flipV = xfrmInfo?.flipV ?: false,
                                    animationStep = anim?.first,
                                    animationEffect = anim?.second ?: SlideAnimationEffect.NONE
                                )
                            )
                        }
                    }

                    if (!emittedFrameElement) {
                        val chartRef = findElementsByLocalName(child, "chart").firstOrNull()
                        val chartRelId = chartRef?.attributeLocalOrNs("id")
                        val chartBytes = chartRelId?.let { slideRels[it] }?.let { entries[it] }
                        val parsedChart = chartBytes?.let { parseDrawingChartXml(it, themeMap, clrMap) }
                        if (parsedChart != null) {
                            emittedFrameElement = true
                            outElements.add(
                                SlideElement.ChartElement(
                                    xRatio = xfrmInfo?.bounds?.getOrNull(0),
                                    yRatio = xfrmInfo?.bounds?.getOrNull(1),
                                    wRatio = xfrmInfo?.bounds?.getOrNull(2),
                                    hRatio = xfrmInfo?.bounds?.getOrNull(3),
                                    chart = parsedChart,
                                    spId = spId,
                                    rotationDeg = xfrmInfo?.rotationDeg ?: 0f,
                                    flipH = xfrmInfo?.flipH ?: false,
                                    flipV = xfrmInfo?.flipV ?: false,
                                    animationStep = anim?.first,
                                    animationEffect = anim?.second ?: SlideAnimationEffect.NONE
                                )
                            )
                        }
                    }

                    if (!emittedFrameElement) {
                        val dgmRel = findElementsByLocalName(child, "relIds").firstOrNull()
                        val dmPath = dgmRel?.attributeLocalOrNs("dm")?.let { slideRels[it] }
                        if (dmPath != null) {
                            extractSmartArtFallback(
                                dmPath = dmPath,
                                entries = entries,
                                xfrmInfo = xfrmInfo,
                                spId = spId,
                                anim = anim,
                                defaultTextColor = defaultTextColor,
                                outElements = outElements
                            )
                        }
                    }
                }
            }
        }
    }

    private fun extractSmartArtFallback(
        dmPath: String,
        entries: Map<String, ByteArray>,
        xfrmInfo: XfrmInfo?,
        spId: String?,
        anim: Pair<Int, SlideAnimationEffect>?,
        defaultTextColor: Int?,
        outElements: MutableList<SlideElement>
    ) {
        val dataBytes = entries[dmPath] ?: return
        val doc = runCatching { parseXml(dataBytes) }.getOrNull() ?: return
        val items = findElementsByLocalName(doc.documentElement, "pt")
            .mapNotNull { pt ->
                val txt = findElementsByLocalName(pt, "t")
                    .joinToString(" ") { it.textContent.orEmpty().trim() }
                    .trim()
                txt.takeIf { it.isNotEmpty() }
            }
            .distinct()
        if (items.isEmpty()) return

        val paragraphs = items.map { label ->
            SlideParagraph(
                spans = listOf(
                    RichTextSpan(
                        text = label,
                        fontSizeSp = 13f,
                        textColorArgb = defaultTextColor
                    )
                ),
                isBullet = true,
                bulletChar = "▸"
            )
        }
        outElements.add(
            SlideElement.TextShape(
                xRatio = xfrmInfo?.bounds?.getOrNull(0),
                yRatio = xfrmInfo?.bounds?.getOrNull(1),
                wRatio = xfrmInfo?.bounds?.getOrNull(2),
                hRatio = xfrmInfo?.bounds?.getOrNull(3),
                backgroundColorArgb = 0x142563EB,
                borderColorArgb = 0x552563EB,
                cornerRadiusDp = 8f,
                paragraphs = paragraphs,
                spId = spId,
                rotationDeg = xfrmInfo?.rotationDeg ?: 0f,
                flipH = xfrmInfo?.flipH ?: false,
                flipV = xfrmInfo?.flipV ?: false,
                animationStep = anim?.first,
                animationEffect = anim?.second ?: SlideAnimationEffect.NONE
            )
        )
    }

    private fun extractShapeId(el: Element, nvContainerName: String): String? {
        return findFirstChildLocal(el, nvContainerName)
            ?.let { findFirstChildLocal(it, "cNvPr") }
            ?.getAttribute("id")
            ?.takeIf { it.isNotBlank() }
    }

    private fun parsePptxSpElement(
        spEl: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>,
        layoutInfo: PptxLayoutInfo?,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        defaultTextColor: Int?,
        timingMap: Map<String, Pair<Int, SlideAnimationEffect>>,
        slideNumber: Int? = null
    ): SlideElement.TextShape? {
        val themeMap = themeInfo.colorMap
        val spId = extractShapeId(spEl, "nvSpPr")
        val anim = spId?.let { timingMap[it] }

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
            isPlaceholder && !isFooterOrSlideNum && (
                phType.isEmpty() ||
                    phType == "body" ||
                    phType == "subTitle" ||
                    phType == "obj" ||
                    phType == "tbl" ||
                    phType == "chart" ||
                    phType == "dgm" ||
                    phType == "clipArt" ||
                    phType == "media"
                ) -> layoutInfo?.master?.bodyStyles.orEmpty()
            else -> layoutInfo?.master?.otherStyles.orEmpty()
        }

        val useBgFill = spEl.getAttribute("useBgFill").let { it == "1" || it.equals("true", true) }
        val spPr = findFirstChildLocal(spEl, "spPr")
        val xfrmInfo = spPr?.let { extractXfrmInfo(it, slideCx, slideCy, transform) }
        val bounds = xfrmInfo?.bounds
            ?: layoutTpl?.bounds
            ?: masterTpl?.bounds

        val shapeStyle = findFirstChildLocal(spEl, "style")
        val shapeFillStyle = spPr?.let {
            extractFillStyle(
                spPr = it,
                styleEl = shapeStyle,
                rels = rels,
                entries = entries,
                themeMap = themeMap,
                clrMap = clrMap,
                allowStyleFillFallback = !useBgFill
            )
        }
            ?: if (!useBgFill) (layoutTpl?.fillStyle ?: masterTpl?.fillStyle) else null
        val shapeFill = shapeFillStyle?.solidColorArgb

        val borderInfo = spPr?.let { extractBorderInfo(it, shapeStyle, themeMap, clrMap) }
        val innerShadowBorderArgb = if (borderInfo == null && useBgFill && shapeFillStyle == null && spPr != null) {
            findFirstChildLocal(spPr, "effectLst")
                ?.let { findFirstChildLocal(it, "innerShdw") }
                ?.let { extractColorContainer(it, themeMap, clrMap) }
                ?.let { c -> (c and 0x00FFFFFF) or (0x66 shl 24) }
        } else null
        val borderColor = borderInfo?.first ?: innerShadowBorderArgb ?: layoutTpl?.borderColorArgb ?: masterTpl?.borderColorArgb
        val borderWidthDp = borderInfo?.second ?: if (innerShadowBorderArgb != null) 1.25f else 1f
        val isDashed = borderInfo?.third ?: false

        val prstGeom = spPr?.let { findFirstChildLocal(it, "prstGeom") }?.getAttribute("prst").orEmpty()
        val customSvgPathData = spPr?.let { parseCustomGeometryPath(it) } ?: presetGeomToSvgPath(prstGeom, spPr)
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
            ?.let { parseListStyle(it, themeInfo, clrMap) }
            .orEmpty()

        val paragraphs = mutableListOf<SlideParagraph>()
        val autoNumCounters = mutableMapOf<Int, Int>()

        val themeDefaultFontFamily = if (isTitle) {
            themeInfo.majorFont?.let(::classifyFontFamily)
        } else {
            themeInfo.minorFont?.let(::classifyFontFamily)
        }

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

            var pendingBlankSpacerPt = 0f
            for (p in directChildrenUnwrapped(txBody).filter { (it.localName ?: it.nodeName.substringAfter(':')) == "p" }) {
                val pPr = findFirstChildLocal(p, "pPr")
                val level = pPr?.getAttribute("lvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0

                val masterLevelStyle = masterTxStyles[level] ?: PptxParaStyle()
                val masterPhLevelStyle = masterTpl?.listStyles?.get(level) ?: PptxParaStyle()
                val layoutPhLevelStyle = layoutTpl?.listStyles?.get(level) ?: PptxParaStyle()
                val shapeLevelStyle = shapeLstStyle[level] ?: PptxParaStyle()
                val inlineParaStyle = pPr?.let { parsePptxPPr(it, themeInfo, clrMap) } ?: PptxParaStyle()

                val effectivePara = masterLevelStyle
                    .merge(masterPhLevelStyle)
                    .merge(layoutPhLevelStyle)
                    .merge(shapeLevelStyle)
                    .merge(inlineParaStyle)

                val fontDefault = effectivePara.defRPr.fontSizePt ?: shapeDefaultFont
                val defaultRunColor = effectivePara.defRPr.textColorArgb ?: shapeTextContrastFallback
                val defaultFontFamily = effectivePara.defRPr.fontFamily ?: themeDefaultFontFamily

                val spans = extractDrawingRuns(
                    pEl = p,
                    themeInfo = themeInfo,
                    clrMap = clrMap,
                    inheritedDefaults = effectivePara.defRPr.copy(
                        fontSizePt = fontDefault,
                        textColorArgb = defaultRunColor,
                        fontFamily = defaultFontFamily
                    ),
                    fontScaleMultiplier = bodyProps.fontScale,
                    slideNumber = slideNumber
                )
                val combined = spans.joinToString("") { it.text }
                val baseLineMult = effectivePara.lineSpacingMultiplier ?: 1.16f
                val effectiveLineMult = (baseLineMult * (1f - bodyProps.lnSpcReduction)).coerceIn(0.85f, 2.8f)
                val effSpcBefPt = if (paragraphs.isNotEmpty() || pendingBlankSpacerPt > 0f) {
                    effectivePara.spacingBeforePt ?: 0f
                } else {
                    0f
                }
                val effSpcAftPt = effectivePara.spacingAfterPt ?: 0f
                if (combined.isBlank()) {
                    if (paragraphs.isNotEmpty()) {
                        val endParaSz = findFirstChildLocal(p, "endParaRPr")
                            ?.getAttribute("sz")?.toFloatOrNull()?.div(100f)?.coerceIn(4f, 200f)
                            ?: fontDefault
                            ?: 14f
                        val blankLineHeightPt = endParaSz * bodyProps.fontScale * effectiveLineMult +
                            effSpcBefPt +
                            effSpcAftPt
                        pendingBlankSpacerPt += blankLineHeightPt.coerceIn(2f, 120f)
                    }
                    continue
                }
                if (pendingBlankSpacerPt > 0f && paragraphs.isNotEmpty()) {
                    val prev = paragraphs.last()
                    paragraphs[paragraphs.lastIndex] = prev.copy(
                        spacingAfterPt = (prev.spacingAfterPt + pendingBlankSpacerPt).coerceIn(0f, 240f)
                    )
                    pendingBlankSpacerPt = 0f
                }

                val hasBuNone = pPr?.let { findFirstChildLocal(it, "buNone") } != null
                val isBullet = !isTitle && !isFooterOrSlideNum && !hasBuNone && (
                    effectivePara.isBullet == true ||
                        (effectivePara.isBullet == null && (phType == "body" || (phType.isEmpty() && isPlaceholder)))
                    )
                val bulletChar = when {
                    effectivePara.isAutoNum -> {
                        val next = (autoNumCounters[level] ?: 0) + 1
                        autoNumCounters[level] = next
                        formatAutoNumMarker(next, effectivePara.autoNumType)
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
                        bulletChar = bulletChar,
                        lineSpacingMultiplier = effectiveLineMult,
                        spacingBeforePt = effSpcBefPt,
                        spacingAfterPt = effSpcAftPt,
                        bulletColorArgb = effectivePara.bulletColorArgb
                    )
                )
            }
        }

        if (paragraphs.isEmpty() && shapeFillStyle == null && borderColor == null && customSvgPathData == null) return null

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
            paragraphs = paragraphs,
            spId = spId,
            rotationDeg = xfrmInfo?.rotationDeg ?: 0f,
            flipH = xfrmInfo?.flipH ?: false,
            flipV = xfrmInfo?.flipV ?: false,
            fillStyle = shapeFillStyle,
            customSvgPathData = customSvgPathData,
            animationStep = anim?.first,
            animationEffect = anim?.second ?: SlideAnimationEffect.NONE,
            isDashed = isDashed
        )
    }

    private fun formatAutoNumMarker(index: Int, schemeType: String?): String {
        val type = schemeType?.lowercase().orEmpty()
        return when {
            type.startsWith("alphalc") -> "${('a' + ((index - 1) % 26))}."
            type.startsWith("alphauc") -> "${('A' + ((index - 1) % 26))}."
            type.startsWith("romanlc") -> "${toRomanNumeral(index).lowercase()}."
            type.startsWith("romanuc") -> "${toRomanNumeral(index)}."
            else -> "$index."
        }
    }

    private fun toRomanNumeral(num: Int): String {
        val n = num.coerceIn(1, 3999)
        val values = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val symbols = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        val sb = StringBuilder()
        var rem = n
        for (i in values.indices) {
            while (rem >= values[i]) {
                rem -= values[i]
                sb.append(symbols[i])
            }
        }
        return sb.toString()
    }

    private fun presetGeomToSvgPath(prst: String, spPr: Element? = null): String? {
        return when (prst.lowercase()) {
            "donut" -> {
                val adj = spPr?.let { findFirstChildLocal(it, "prstGeom") }
                    ?.let { findFirstChildLocal(it, "avLst") }
                    ?.let { findElementsByLocalName(it, "gd").firstOrNull { g -> g.getAttribute("name") == "adj" } }
                    ?.getAttribute("fmla")
                    ?.removePrefix("val ")
                    ?.trim()
                    ?.toFloatOrNull()
                    ?: 25_000f
                val thickness = (adj / 100_000f).coerceIn(0.05f, 0.45f) * 1000f
                val rIn = (500f - thickness).coerceIn(40f, 460f)
                val topIn = 500f - rIn
                val botIn = 500f + rIn
                String.format(
                    Locale.US,
                    "M 500 0 A 500 500 0 1 1 500 1000 A 500 500 0 1 1 500 0 Z M 500 %.1f A %.1f %.1f 0 1 0 500 %.1f A %.1f %.1f 0 1 0 500 %.1f Z",
                    topIn, rIn, rIn, botIn, rIn, rIn, topIn
                )
            }
            "triangle" -> "M 500 0 L 1000 1000 L 0 1000 Z"
            "rttriangle" -> "M 0 0 L 1000 1000 L 0 1000 Z"
            "diamond" -> "M 500 0 L 1000 500 L 500 1000 L 0 500 Z"
            "pentagon", "homeplate" -> "M 0 0 L 750 0 L 1000 500 L 750 1000 L 0 1000 Z"
            "chevron" -> "M 0 0 L 750 0 L 1000 500 L 750 1000 L 0 1000 L 250 500 Z"
            "rightarrow" -> "M 0 250 L 650 250 L 650 0 L 1000 500 L 650 1000 L 650 750 L 0 750 Z"
            "leftarrow" -> "M 1000 250 L 350 250 L 350 0 L 0 500 L 350 1000 L 350 750 L 1000 750 Z"
            "uparrow" -> "M 250 1000 L 250 350 L 0 350 L 500 0 L 1000 350 L 750 350 L 750 1000 Z"
            "downarrow" -> "M 250 0 L 250 650 L 0 650 L 500 1000 L 1000 650 L 750 650 L 750 0 Z"
            "parallelogram" -> "M 200 0 L 1000 0 L 800 1000 L 0 1000 Z"
            "trapezoid" -> "M 200 0 L 800 0 L 1000 1000 L 0 1000 Z"
            "hexagon" -> "M 250 0 L 750 0 L 1000 500 L 750 1000 L 250 1000 L 0 500 Z"
            "octagon" -> "M 290 0 L 710 0 L 1000 290 L 1000 710 L 710 1000 L 290 1000 L 0 710 L 0 290 Z"
            "plus" -> "M 350 0 L 650 0 L 650 350 L 1000 350 L 1000 650 L 650 650 L 650 1000 L 350 1000 L 350 650 L 0 650 L 0 350 L 350 350 Z"
            "star5" -> "M 500 0 L 618 363 L 1000 363 L 691 588 L 809 951 L 500 726 L 191 951 L 309 588 L 0 363 L 382 363 Z"
            else -> null
        }
    }

    private fun parsePptxConnectorElement(
        cxnEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        timingMap: Map<String, Pair<Int, SlideAnimationEffect>>
    ): SlideElement.TextShape? {
        val spId = extractShapeId(cxnEl, "nvCxnSpPr")
        val anim = spId?.let { timingMap[it] }
        val spPr = findFirstChildLocal(cxnEl, "spPr") ?: return null
        val xfrmInfo = extractXfrmInfo(spPr, slideCx, slideCy, transform) ?: return null
        val bounds = xfrmInfo.bounds ?: return null
        val styleEl = findFirstChildLocal(cxnEl, "style")
        val borderInfo = extractBorderInfo(spPr, styleEl, themeMap, clrMap) ?: return null
        val lineColor = borderInfo.first

        val wRatio = bounds[2].coerceAtLeast(0.004f)
        val hRatio = bounds[3].coerceAtLeast(0.004f)

        return SlideElement.TextShape(
            xRatio = bounds[0],
            yRatio = bounds[1],
            wRatio = wRatio,
            hRatio = hRatio,
            backgroundColorArgb = if (borderInfo.third) null else lineColor,
            borderColorArgb = if (borderInfo.third) lineColor else null,
            borderWidthDp = borderInfo.second,
            cornerRadiusDp = 0f,
            paddingLeftPt = 0f,
            paddingRightPt = 0f,
            paddingTopPt = 0f,
            paddingBottomPt = 0f,
            paragraphs = emptyList(),
            spId = spId,
            rotationDeg = xfrmInfo.rotationDeg,
            flipH = xfrmInfo.flipH,
            flipV = xfrmInfo.flipV,
            animationStep = anim?.first,
            animationEffect = anim?.second ?: SlideAnimationEffect.NONE,
            isDashed = borderInfo.third
        )
    }

    private fun parsePptxPicElement(
        picEl: Element,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform,
        timingMap: Map<String, Pair<Int, SlideAnimationEffect>>
    ): SlideElement.ImageElement? {
        val spId = extractShapeId(picEl, "nvPicPr")
        val anim = spId?.let { timingMap[it] }
        val spPr = findFirstChildLocal(picEl, "spPr")
        val xfrmInfo = spPr?.let { extractXfrmInfo(it, slideCx, slideCy, transform) }
        val bounds = xfrmInfo?.bounds
        val blip = findElementsByLocalName(picEl, "blip").firstOrNull()
        val rId = blip?.attributeLocalOrNs("embed") ?: blip?.attributeLocalOrNs("link")
        val targetPath = rId?.let { rels[it] }
        val imgBytes = targetPath?.let { entries[it] } ?: return null
        return SlideElement.ImageElement(
            xRatio = bounds?.getOrNull(0),
            yRatio = bounds?.getOrNull(1),
            wRatio = bounds?.getOrNull(2),
            hRatio = bounds?.getOrNull(3),
            bytes = imgBytes,
            spId = spId,
            rotationDeg = xfrmInfo?.rotationDeg ?: 0f,
            flipH = xfrmInfo?.flipH ?: false,
            flipV = xfrmInfo?.flipV ?: false,
            animationStep = anim?.first,
            animationEffect = anim?.second ?: SlideAnimationEffect.NONE
        )
    }

    private fun parseCustomGeometryPath(spPr: Element): String? {
        val custGeom = findFirstChildLocal(spPr, "custGeom") ?: return null
        val pathLst = findFirstChildLocal(custGeom, "pathLst") ?: return null
        val pathEls = directChildrenUnwrapped(pathLst).filter {
            (it.localName ?: it.nodeName.substringAfter(':')) == "path"
        }
        if (pathEls.isEmpty()) return null

        val sb = StringBuilder()
        fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v)

        for (pathEl in pathEls) {
            val allPts = findElementsByLocalName(pathEl, "pt")
            val maxPtX = allPts.mapNotNull { it.getAttribute("x").toFloatOrNull() }.maxOrNull() ?: 1000f
            val maxPtY = allPts.mapNotNull { it.getAttribute("y").toFloatOrNull() }.maxOrNull() ?: 1000f
            val pathW = (pathEl.getAttribute("w").toFloatOrNull()?.takeIf { it > 0f } ?: maxPtX).coerceAtLeast(1f)
            val pathH = (pathEl.getAttribute("h").toFloatOrNull()?.takeIf { it > 0f } ?: maxPtY).coerceAtLeast(1f)

            fun nx(raw: Float): Float = (raw / pathW) * 1000f
            fun ny(raw: Float): Float = (raw / pathH) * 1000f

            var curX = 0f
            var curY = 0f
            for (cmd in directChildrenUnwrapped(pathEl)) {
                val name = cmd.localName ?: cmd.nodeName.substringAfter(':')
                when (name) {
                    "moveTo" -> {
                        val pt = findFirstChildLocal(cmd, "pt") ?: continue
                        val x = pt.getAttribute("x").toFloatOrNull() ?: continue
                        val y = pt.getAttribute("y").toFloatOrNull() ?: continue
                        curX = nx(x)
                        curY = ny(y)
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append("M ").append(fmt(curX)).append(' ').append(fmt(curY))
                    }
                    "lnTo" -> {
                        val pt = findFirstChildLocal(cmd, "pt") ?: continue
                        val x = pt.getAttribute("x").toFloatOrNull() ?: continue
                        val y = pt.getAttribute("y").toFloatOrNull() ?: continue
                        curX = nx(x)
                        curY = ny(y)
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append("L ").append(fmt(curX)).append(' ').append(fmt(curY))
                    }
                    "cubicBezTo" -> {
                        val pts = directChildrenUnwrapped(cmd).filter {
                            (it.localName ?: it.nodeName.substringAfter(':')) == "pt"
                        }
                        if (pts.size < 3) continue
                        val coords = pts.take(3).mapNotNull {
                            val x = it.getAttribute("x").toFloatOrNull()
                            val y = it.getAttribute("y").toFloatOrNull()
                            if (x != null && y != null) nx(x) to ny(y) else null
                        }
                        if (coords.size < 3) continue
                        curX = coords[2].first
                        curY = coords[2].second
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append("C ")
                            .append(fmt(coords[0].first)).append(' ').append(fmt(coords[0].second)).append(' ')
                            .append(fmt(coords[1].first)).append(' ').append(fmt(coords[1].second)).append(' ')
                            .append(fmt(curX)).append(' ').append(fmt(curY))
                    }
                    "quadBezTo" -> {
                        val pts = directChildrenUnwrapped(cmd).filter {
                            (it.localName ?: it.nodeName.substringAfter(':')) == "pt"
                        }
                        if (pts.size < 2) continue
                        val coords = pts.take(2).mapNotNull {
                            val x = it.getAttribute("x").toFloatOrNull()
                            val y = it.getAttribute("y").toFloatOrNull()
                            if (x != null && y != null) nx(x) to ny(y) else null
                        }
                        if (coords.size < 2) continue
                        curX = coords[1].first
                        curY = coords[1].second
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append("Q ")
                            .append(fmt(coords[0].first)).append(' ').append(fmt(coords[0].second)).append(' ')
                            .append(fmt(curX)).append(' ').append(fmt(curY))
                    }
                    "arcTo" -> {
                        val wR = cmd.getAttribute("wR").toFloatOrNull() ?: continue
                        val hR = cmd.getAttribute("hR").toFloatOrNull() ?: continue
                        val stAng = cmd.getAttribute("stAng").toDoubleOrNull() ?: continue
                        val swAng = cmd.getAttribute("swAng").toDoubleOrNull() ?: continue
                        val rx = nx(wR).coerceAtLeast(0.01f)
                        val ry = ny(hR).coerceAtLeast(0.01f)
                        val stRad = stAng / 60_000.0 * (PI / 180.0)
                        val endRad = (stAng + swAng) / 60_000.0 * (PI / 180.0)
                        val cx = curX - rx * cos(stRad)
                        val cy = curY - ry * sin(stRad)
                        val endX = (cx + rx * cos(endRad)).toFloat()
                        val endY = (cy + ry * sin(endRad)).toFloat()
                        val largeArc = if (abs(swAng / 60_000.0) > 180.0) 1 else 0
                        val sweep = if (swAng >= 0.0) 1 else 0
                        curX = endX
                        curY = endY
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append("A ").append(fmt(rx)).append(' ').append(fmt(ry))
                            .append(" 0 ").append(largeArc).append(' ').append(sweep).append(' ')
                            .append(fmt(endX)).append(' ').append(fmt(endY))
                    }
                    "close" -> {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append('Z')
                    }
                }
            }
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun parseListStyle(
        lstStyleEl: Element,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>
    ): Map<Int, PptxParaStyle> {
        val map = mutableMapOf<Int, PptxParaStyle>()
        for (lvl in 1..9) {
            val lvlEl = findFirstChildLocal(lstStyleEl, "lvl${lvl}pPr") ?: continue
            map[lvl - 1] = parsePptxPPr(lvlEl, themeInfo, clrMap)
        }
        return map
    }

    private fun parsePptxPPr(
        pPr: Element,
        themeInfo: PptxThemeInfo,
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
        val buAutoNumEl = findFirstChildLocal(pPr, "buAutoNum")
        val buAutoNum = buAutoNumEl != null
        val autoNumType = buAutoNumEl?.getAttribute("type")?.takeIf { it.isNotBlank() }
        val isBullet = when {
            hasBuNone -> false
            buCharEl != null || buAutoNum -> true
            else -> null
        }
        val bulletChar = buCharEl?.getAttribute("char")?.takeIf { it.isNotBlank() }
        val bulletColor = findFirstChildLocal(pPr, "buClr")
            ?.let { extractColorContainer(it, themeInfo.colorMap, clrMap) }

        val defRPr = findFirstChildLocal(pPr, "defRPr")?.let { parsePptxRPr(it, themeInfo, clrMap) }
            ?: PptxRunDefaults()

        val lnSpcEl = findFirstChildLocal(pPr, "lnSpc")
        val lnSpcPct = lnSpcEl?.let { findFirstChildLocal(it, "spcPct") }
            ?.getAttribute("val")?.toFloatOrNull()?.div(100_000f)
            ?.times(1.18f)?.coerceIn(0.85f, 2.8f)
            ?: lnSpcEl?.let { findFirstChildLocal(it, "spcPts") }
                ?.getAttribute("val")?.toFloatOrNull()?.div(100f)?.let { pts ->
                    val refSz = defRPr.fontSizePt ?: 16f
                    (pts / refSz.coerceAtLeast(6f)).coerceIn(0.85f, 2.8f)
                }
        val spcBefPt = findFirstChildLocal(pPr, "spcBef")
            ?.let { el ->
                findFirstChildLocal(el, "spcPts")?.getAttribute("val")?.toFloatOrNull()?.div(100f)
                    ?: findFirstChildLocal(el, "spcPct")?.getAttribute("val")?.toFloatOrNull()?.div(100_000f)?.times(12f)
            }?.coerceIn(0f, 64f)
        val spcAftPt = findFirstChildLocal(pPr, "spcAft")
            ?.let { el ->
                findFirstChildLocal(el, "spcPts")?.getAttribute("val")?.toFloatOrNull()?.div(100f)
                    ?: findFirstChildLocal(el, "spcPct")?.getAttribute("val")?.toFloatOrNull()?.div(100_000f)?.times(12f)
            }?.coerceIn(0f, 64f)

        return PptxParaStyle(
            align = align,
            isBullet = isBullet,
            bulletChar = bulletChar,
            isAutoNum = buAutoNum,
            autoNumType = autoNumType,
            bulletColorArgb = bulletColor,
            lineSpacingMultiplier = lnSpcPct,
            spacingBeforePt = spcBefPt,
            spacingAfterPt = spcAftPt,
            defRPr = defRPr
        )
    }

    private fun parsePptxRPr(
        rPr: Element,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>
    ): PptxRunDefaults {
        val themeMap = themeInfo.colorMap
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
        val hlinkEl = findFirstChildLocal(rPr, "hlinkClick")
        val isHyperlink = hlinkEl != null
        val uAttr = rPr.getAttribute("u")
        val underline = when {
            uAttr.isNotEmpty() && uAttr != "none" -> true
            uAttr == "none" -> false
            isHyperlink -> true
            else -> null
        }
        val strikeAttr = rPr.getAttribute("strike")
        val strike = when {
            strikeAttr.isNotEmpty() && strikeAttr != "noStrike" -> true
            strikeAttr == "noStrike" -> false
            else -> null
        }
        val baseline = rPr.getAttribute("baseline").toIntOrNull()
        val superscript = if (baseline != null && baseline > 0) true else null
        val subscript = if (baseline != null && baseline < 0) true else null
        val szPt = rPr.getAttribute("sz").toFloatOrNull()?.div(100f)?.coerceIn(4f, 200f)
        val color = findFirstChildLocal(rPr, "solidFill")?.let { extractDrawingSolidColor(it, themeMap, clrMap) }
            ?: if (isHyperlink) resolveSchemeColor("hlink", themeMap, clrMap) ?: 0xFF1D4ED8.toInt() else null
        val rawLatin = findFirstChildLocal(rPr, "latin")?.getAttribute("typeface")?.takeIf { it.isNotBlank() }
        val resolvedFontName = when {
            rawLatin == null -> null
            rawLatin.startsWith("+mj", ignoreCase = true) -> themeInfo.majorFont
            rawLatin.startsWith("+mn", ignoreCase = true) -> themeInfo.minorFont
            else -> rawLatin
        }
        return PptxRunDefaults(
            bold = bold,
            italic = italic,
            underline = underline,
            strike = strike,
            fontSizePt = szPt,
            textColorArgb = color,
            fontFamily = resolvedFontName?.let(::classifyFontFamily),
            superscript = superscript,
            subscript = subscript,
            isHyperlink = isHyperlink
        )
    }

    private fun parseBodyProps(bodyPr: Element): PptxBodyProps {
        val vAlign = when (bodyPr.getAttribute("anchor").lowercase()) {
            "ctr" -> SlideVerticalAlign.CENTER
            "b" -> SlideVerticalAlign.BOTTOM
            else -> SlideVerticalAlign.TOP
        }
        val lIns = bodyPr.getAttribute("lIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 7.2f
        val rIns = bodyPr.getAttribute("rIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 7.2f
        val tIns = bodyPr.getAttribute("tIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3.6f
        val bIns = bodyPr.getAttribute("bIns").toFloatOrNull()?.div(12_700f)?.coerceIn(0f, 36f) ?: 3.6f
        val normAutofit = findFirstChildLocal(bodyPr, "normAutofit")
        val fontScale = normAutofit?.getAttribute("fontScale")?.toFloatOrNull()
            ?.div(100_000f)?.coerceIn(0.15f, 1.0f) ?: 1f
        val lnSpcReduction = normAutofit?.getAttribute("lnSpcReduction")?.toFloatOrNull()
            ?.div(100_000f)?.coerceIn(0f, 0.45f) ?: 0f
        return PptxBodyProps(
            verticalAlign = vAlign,
            paddingLeftPt = lIns,
            paddingRightPt = rIns,
            paddingTopPt = tIns,
            paddingBottomPt = bIns,
            fontScale = fontScale,
            lnSpcReduction = lnSpcReduction
        )
    }

    private fun extractFillStyle(
        spPr: Element,
        styleEl: Element?,
        rels: Map<String, String>,
        entries: Map<String, ByteArray>,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>,
        allowStyleFillFallback: Boolean = true
    ): FillStyle? {
        if (findFirstChildLocal(spPr, "noFill") != null) return null

        findFirstChildLocal(spPr, "solidFill")?.let { solid ->
            val color = extractDrawingSolidColor(solid, themeMap, clrMap)
            if (color != null) return FillStyle(solidColorArgb = color)
        }

        findFirstChildLocal(spPr, "gradFill")?.let { grad ->
            val stops = findElementsByLocalName(grad, "gs").mapNotNull { gs ->
                val pos = (gs.getAttribute("pos").toFloatOrNull() ?: 0f) / 100_000f
                val color = extractColorContainer(gs, themeMap, clrMap) ?: return@mapNotNull null
                GradientStop(position = pos.coerceIn(0f, 1f), colorArgb = color)
            }.sortedBy { it.position }
            if (stops.isNotEmpty()) {
                val ang = findFirstChildLocal(grad, "lin")?.getAttribute("ang")?.toFloatOrNull()
                    ?.div(60_000f) ?: 90f
                val midColor = stops[stops.size / 2].colorArgb
                return FillStyle(
                    solidColorArgb = midColor,
                    gradientStops = stops,
                    gradientAngleDeg = ((ang % 360f) + 360f) % 360f
                )
            }
        }

        findFirstChildLocal(spPr, "blipFill")?.let { blipFill ->
            val blip = findElementsByLocalName(blipFill, "blip").firstOrNull()
            val rId = blip?.attributeLocalOrNs("embed") ?: blip?.attributeLocalOrNs("link")
            val imgBytes = rId?.let { rels[it] }?.let { entries[it] }
            if (imgBytes != null) {
                return FillStyle(imageBytes = imgBytes)
            }
        }

        if (allowStyleFillFallback) {
            val fillRef = styleEl?.let { findFirstChildLocal(it, "fillRef") }
            if (fillRef != null && fillRef.getAttribute("idx") != "0") {
                extractColorContainer(fillRef, themeMap, clrMap)?.let {
                    return FillStyle(solidColorArgb = it)
                }
            }
        }
        return null
    }

    private fun extractFillColor(
        spPr: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        return extractFillStyle(spPr, null, emptyMap(), emptyMap(), themeMap, clrMap)?.solidColorArgb
    }

    private fun extractBorderInfo(
        spPr: Element,
        styleEl: Element?,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Triple<Int, Float, Boolean>? {
        val ln = findFirstChildLocal(spPr, "ln")
        if (ln != null) {
            if (findFirstChildLocal(ln, "noFill") != null) return null
            val color = findFirstChildLocal(ln, "solidFill")
                ?.let { extractDrawingSolidColor(it, themeMap, clrMap) }
            val dashVal = findFirstChildLocal(ln, "prstDash")?.getAttribute("val").orEmpty()
            val isDashed = dashVal.isNotEmpty() && !dashVal.equals("solid", true)
            if (color != null) {
                val widthDp = ln.getAttribute("w").toFloatOrNull()?.div(12_700f)?.coerceIn(0.5f, 6f) ?: 1f
                return Triple(color, widthDp, isDashed)
            }
        }
        val lnRef = styleEl?.let { findFirstChildLocal(it, "lnRef") }
        if (lnRef != null && lnRef.getAttribute("idx") != "0") {
            val color = extractColorContainer(lnRef, themeMap, clrMap)
            if (color != null) return Triple(color, 1f, false)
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

    private fun extractXfrmInfo(
        spPr: Element,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform = CoordTransform()
    ): XfrmInfo? {
        val xfrm = findFirstChildLocal(spPr, "xfrm") ?: return null
        return extractDirectXfrmInfo(xfrm, slideCx, slideCy, transform)
    }

    private fun extractDirectXfrmBounds(
        xfrm: Element,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform = CoordTransform()
    ): FloatArray? {
        return extractDirectXfrmInfo(xfrm, slideCx, slideCy, transform).bounds
    }

    private fun extractDirectXfrmInfo(
        xfrm: Element,
        slideCx: Long,
        slideCy: Long,
        transform: CoordTransform = CoordTransform()
    ): XfrmInfo {
        val rot = xfrm.getAttribute("rot").toFloatOrNull()?.div(60_000f) ?: 0f
        val flipH = xfrm.getAttribute("flipH").let { it == "1" || it.equals("true", true) }
        val flipV = xfrm.getAttribute("flipV").let { it == "1" || it.equals("true", true) }

        val off = findFirstChildLocal(xfrm, "off")
        val ext = findFirstChildLocal(xfrm, "ext")
        val bounds = if (off != null && ext != null && slideCx > 0 && slideCy > 0) {
            val x = off.getAttribute("x").toDoubleOrNull()
            val y = off.getAttribute("y").toDoubleOrNull()
            val w = ext.getAttribute("cx").toDoubleOrNull()
            val h = ext.getAttribute("cy").toDoubleOrNull()
            if (x != null && y != null && w != null && h != null) {
                val worldX = transform.mapX(x)
                val worldY = transform.mapY(y)
                val worldW = transform.mapW(w)
                val worldH = transform.mapH(h)
                floatArrayOf(
                    (worldX / slideCx).toFloat().coerceIn(-5f, 5f),
                    (worldY / slideCy).toFloat().coerceIn(-5f, 5f),
                    (worldW / slideCx).toFloat().coerceIn(0.002f, 10f),
                    (worldH / slideCy).toFloat().coerceIn(0.002f, 10f)
                )
            } else null
        } else null

        return XfrmInfo(
            bounds = bounds,
            rotationDeg = ((transform.rotationDeg + rot) % 360f),
            flipH = transform.flipH xor flipH,
            flipV = transform.flipV xor flipV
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
                val text = extractDrawingRuns(p, PptxThemeInfo(), DEFAULT_CLR_MAP).joinToString("") { it.text }.trim()
                if (text.isNotEmpty()) paragraphs.add(text)
            }
        }
        return paragraphs.joinToString("\n").takeIf { it.isNotBlank() }
    }

    private fun extractDrawingRuns(
        pEl: Element,
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>,
        inheritedDefaults: PptxRunDefaults = PptxRunDefaults(),
        fontScaleMultiplier: Float = 1f,
        slideNumber: Int? = null
    ): List<RichTextSpan> {
        val themeMap = themeInfo.colorMap
        val spans = mutableListOf<RichTextSpan>()
        for (child in directChildrenUnwrapped(pEl)) {
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "r" -> {
                    val rPr = findFirstChildLocal(child, "rPr")
                    val inline = rPr?.let { parsePptxRPr(it, themeInfo, clrMap) } ?: PptxRunDefaults()
                    val effective = inheritedDefaults.merge(inline)
                    val highlight = rPr?.let { findFirstChildLocal(it, "highlight") }
                        ?.let { extractColorContainer(it, themeMap, clrMap) }
                    val szPt = effective.fontSizePt?.let { (it * fontScaleMultiplier).coerceIn(4f, 200f) }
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
                                fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT,
                                superscript = effective.superscript == true,
                                subscript = effective.subscript == true
                            )
                        )
                    }
                }
                "br" -> spans.add(RichTextSpan(text = "\n"))
                "fld" -> {
                    val fldType = child.getAttribute("type").lowercase()
                    val rPr = findFirstChildLocal(child, "rPr")
                    val inline = rPr?.let { parsePptxRPr(it, themeInfo, clrMap) } ?: PptxRunDefaults()
                    val effective = inheritedDefaults.merge(inline)
                    val highlight = rPr?.let { findFirstChildLocal(it, "highlight") }
                        ?.let { extractColorContainer(it, themeMap, clrMap) }
                    val rawText = findFirstChildLocal(child, "t")?.textContent.orEmpty()
                    val text = if (fldType == "slidenum" && slideNumber != null &&
                        (rawText.isBlank() || rawText == "#" || rawText == "‹#›" || rawText == "<#>")
                    ) {
                        slideNumber.toString()
                    } else {
                        rawText
                    }
                    if (text.isNotEmpty()) {
                        spans.add(
                            RichTextSpan(
                                text = text,
                                bold = effective.bold == true,
                                italic = effective.italic == true,
                                underline = effective.underline == true,
                                strikethrough = effective.strike == true,
                                fontSizeSp = effective.fontSizePt?.let { (it * fontScaleMultiplier).coerceIn(4f, 200f) },
                                textColorArgb = effective.textColorArgb,
                                highlightColorArgb = highlight,
                                fontFamily = effective.fontFamily ?: DocFontFamily.DEFAULT,
                                superscript = effective.superscript == true,
                                subscript = effective.subscript == true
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
        themeInfo: PptxThemeInfo,
        clrMap: Map<String, String>
    ): Pair<List<DocTableRow>, List<Float>> {
        val themeMap = themeInfo.colorMap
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
                val bg = tcPr?.let { extractFillColor(it, themeMap, clrMap) }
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
                        themeInfo = themeInfo,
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
}
