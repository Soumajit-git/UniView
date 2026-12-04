package com.example.uniview.model

import androidx.compose.runtime.Immutable

enum class DocFontFamily {
    DEFAULT,
    SERIF,
    SANS_SERIF,
    MONOSPACE
}

enum class DocTextAlign {
    START,
    CENTER,
    END,
    JUSTIFY
}

enum class PlainTextKind {
    PLAIN,
    LOG,
    JSON,
    XML,
    YAML
}

@Immutable
data class GradientStop(
    val position: Float,
    val colorArgb: Int
)

@Immutable
data class FillStyle(
    val solidColorArgb: Int? = null,
    val gradientStops: List<GradientStop> = emptyList(),
    val gradientAngleDeg: Float = 90f,
    val imageBytes: ByteArray? = null,
    val imageAlpha: Float = 1f,
    val imageFitCenter: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FillStyle) return false
        val bytesEqual = when {
            imageBytes == null && other.imageBytes == null -> true
            imageBytes != null && other.imageBytes != null -> imageBytes.contentEquals(other.imageBytes)
            else -> false
        }
        return solidColorArgb == other.solidColorArgb &&
            gradientStops == other.gradientStops &&
            gradientAngleDeg == other.gradientAngleDeg &&
            bytesEqual &&
            imageAlpha == other.imageAlpha &&
            imageFitCenter == other.imageFitCenter
    }

    override fun hashCode(): Int {
        var result = solidColorArgb ?: 0
        result = 31 * result + gradientStops.hashCode()
        result = 31 * result + gradientAngleDeg.hashCode()
        result = 31 * result + (imageBytes?.contentHashCode() ?: 0)
        result = 31 * result + imageAlpha.hashCode()
        result = 31 * result + imageFitCenter.hashCode()
        return result
    }
}

@Immutable
data class RichTextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val fontSizeSp: Float? = null,
    val textColorArgb: Int? = null,
    val highlightColorArgb: Int? = null,
    val fontFamily: DocFontFamily = DocFontFamily.DEFAULT,
    val superscript: Boolean = false,
    val subscript: Boolean = false
)

enum class SlideVerticalAlign {
    TOP,
    CENTER,
    BOTTOM
}

@Immutable
data class DocTableCell(
    val blocks: List<WordBlock>,
    val backgroundColorArgb: Int? = null,
    val borderColorArgb: Int? = null,
    val borderTopArgb: Int? = borderColorArgb,
    val borderBottomArgb: Int? = borderColorArgb,
    val borderLeftArgb: Int? = borderColorArgb,
    val borderRightArgb: Int? = borderColorArgb,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val align: DocTextAlign = DocTextAlign.START,
    val verticalMergeContinue: Boolean = false,
    val verticalAlign: SlideVerticalAlign = SlideVerticalAlign.TOP
)

@Immutable
data class DocTableRow(
    val cells: List<DocTableCell>
)

sealed interface WordBlock {
    @Immutable
    data class Heading(
        val level: Int,
        val spans: List<RichTextSpan>,
        val align: DocTextAlign = DocTextAlign.START,
        val backgroundColorArgb: Int? = null,
        val spacingBeforeDp: Float = 10f,
        val spacingAfterDp: Float = 4f
    ) : WordBlock

    @Immutable
    data class Paragraph(
        val spans: List<RichTextSpan>,
        val listMarker: String? = null,
        val indentLevel: Int = 0,
        val align: DocTextAlign = DocTextAlign.START,
        val backgroundColorArgb: Int? = null,
        val leftBorderColorArgb: Int? = null,
        val spacingBeforeDp: Float = 0f,
        val spacingAfterDp: Float = 6f,
        val isCodeBlock: Boolean = false,
        val lineSpacingMultiplier: Float = 1.15f,
        val firstLineIndentDp: Float = 0f
    ) : WordBlock

    @Immutable
    data class ImageBlock(
        val bytes: ByteArray,
        val widthPt: Float? = null,
        val heightPt: Float? = null,
        val align: DocTextAlign = DocTextAlign.CENTER
    ) : WordBlock {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ImageBlock) return false
            return bytes.contentEquals(other.bytes) &&
                widthPt == other.widthPt &&
                heightPt == other.heightPt &&
                align == other.align
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + (widthPt?.hashCode() ?: 0)
            result = 31 * result + (heightPt?.hashCode() ?: 0)
            result = 31 * result + align.hashCode()
            return result
        }
    }

    @Immutable
    data class Table(
        val rows: List<DocTableRow>,
        val columnWidthsPt: List<Float> = emptyList()
    ) : WordBlock

    data object HorizontalRule : WordBlock
}

@Immutable
data class CellStyleInfo(
    val backgroundColorArgb: Int? = null,
    val textColorArgb: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val fontSizeSp: Float? = null,
    val align: DocTextAlign = DocTextAlign.START,
    val borderTopArgb: Int? = null,
    val borderBottomArgb: Int? = null,
    val borderLeftArgb: Int? = null,
    val borderRightArgb: Int? = null,
    val wrapText: Boolean = true,
    val verticalAlign: SlideVerticalAlign = SlideVerticalAlign.CENTER,
    val numberFormat: String? = null,
    val rotationDeg: Float = 0f,
    val strikethrough: Boolean = false,
    val isHyperlink: Boolean = false,
    val dataBarFraction: Float? = null,
    val dataBarColorArgb: Int? = null
)

@Immutable
data class CellData(
    val value: String,
    val style: CellStyleInfo = CellStyleInfo(),
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val isMergedShadow: Boolean = false,
    val formula: String? = null,
    val comment: String? = null,
    val hyperlinkUrl: String? = null
)

@Immutable
data class ChartSeries(
    val name: String,
    val categories: List<String>,
    val values: List<Double>,
    val colorArgb: Int? = null
)

@Immutable
data class SheetChart(
    val title: String,
    val chartType: String,
    val series: List<ChartSeries>
)

@Immutable
data class SheetImage(
    val bytes: ByteArray,
    val col: Int = 0,
    val row: Int = 0,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val widthDp: Float? = null,
    val heightDp: Float? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SheetImage) return false
        return bytes.contentEquals(other.bytes) &&
            col == other.col &&
            row == other.row &&
            colSpan == other.colSpan &&
            rowSpan == other.rowSpan &&
            widthDp == other.widthDp &&
            heightDp == other.heightDp
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + col
        result = 31 * result + row
        result = 31 * result + colSpan
        result = 31 * result + rowSpan
        result = 31 * result + (widthDp?.hashCode() ?: 0)
        result = 31 * result + (heightDp?.hashCode() ?: 0)
        return result
    }
}

@Immutable
data class SheetData(
    val name: String,
    val rows: List<List<CellData>>,
    val columnCount: Int,
    val columnWidthsDp: List<Float> = emptyList(),
    val rowHeightsDp: Map<Int, Float> = emptyMap(),
    val frozenRowCount: Int = 0,
    val frozenColCount: Int = 0,
    val embeddedImages: List<SheetImage> = emptyList(),
    val showGridLines: Boolean = true,
    val tabColorArgb: Int? = null,
    val charts: List<SheetChart> = emptyList(),
    val textAnnotations: List<String> = emptyList()
)

@Immutable
data class SlideParagraph(
    val spans: List<RichTextSpan>,
    val align: DocTextAlign = DocTextAlign.START,
    val indentLevel: Int = 0,
    val isBullet: Boolean = false,
    val bulletChar: String = "•",
    val lineSpacingMultiplier: Float = 1.12f,
    val spacingBeforePt: Float = 0f,
    val spacingAfterPt: Float = 0f,
    val bulletColorArgb: Int? = null
)

enum class SlideTransitionType {
    NONE,
    FADE,
    PUSH,
    WIPE,
    SPLIT,
    COVER,
    ZOOM
}

enum class SlideAnimationEffect {
    NONE,
    FADE_IN,
    FLY_IN,
    ZOOM_IN,
    WIPE_IN
}

sealed interface SlideElement {
    val xRatio: Float?
    val yRatio: Float?
    val wRatio: Float?
    val hRatio: Float?
    val spId: String?
    val rotationDeg: Float
    val flipH: Boolean
    val flipV: Boolean
    val fillStyle: FillStyle?
    val customSvgPathData: String?
    val animationStep: Int?
    val animationEffect: SlideAnimationEffect

    @Immutable
    data class TextShape(
        override val xRatio: Float? = null,
        override val yRatio: Float? = null,
        override val wRatio: Float? = null,
        override val hRatio: Float? = null,
        val backgroundColorArgb: Int? = null,
        val borderColorArgb: Int? = null,
        val borderWidthDp: Float = 1f,
        val cornerRadiusDp: Float = 4f,
        val isOval: Boolean = false,
        val verticalAlign: SlideVerticalAlign = SlideVerticalAlign.TOP,
        val paddingLeftPt: Float = 4f,
        val paddingRightPt: Float = 4f,
        val paddingTopPt: Float = 3f,
        val paddingBottomPt: Float = 3f,
        val paragraphs: List<SlideParagraph>,
        override val spId: String? = null,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        override val fillStyle: FillStyle? = null,
        override val customSvgPathData: String? = null,
        override val animationStep: Int? = null,
        override val animationEffect: SlideAnimationEffect = SlideAnimationEffect.NONE,
        val isDashed: Boolean = false
    ) : SlideElement

    @Immutable
    data class ImageElement(
        override val xRatio: Float? = null,
        override val yRatio: Float? = null,
        override val wRatio: Float? = null,
        override val hRatio: Float? = null,
        val bytes: ByteArray,
        override val spId: String? = null,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        override val fillStyle: FillStyle? = null,
        override val customSvgPathData: String? = null,
        override val animationStep: Int? = null,
        override val animationEffect: SlideAnimationEffect = SlideAnimationEffect.NONE
    ) : SlideElement {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ImageElement) return false
            return xRatio == other.xRatio &&
                yRatio == other.yRatio &&
                wRatio == other.wRatio &&
                hRatio == other.hRatio &&
                bytes.contentEquals(other.bytes) &&
                spId == other.spId &&
                rotationDeg == other.rotationDeg &&
                flipH == other.flipH &&
                flipV == other.flipV &&
                fillStyle == other.fillStyle &&
                customSvgPathData == other.customSvgPathData &&
                animationStep == other.animationStep &&
                animationEffect == other.animationEffect
        }

        override fun hashCode(): Int {
            var result = xRatio?.hashCode() ?: 0
            result = 31 * result + (yRatio?.hashCode() ?: 0)
            result = 31 * result + (wRatio?.hashCode() ?: 0)
            result = 31 * result + (hRatio?.hashCode() ?: 0)
            result = 31 * result + bytes.contentHashCode()
            result = 31 * result + (spId?.hashCode() ?: 0)
            result = 31 * result + rotationDeg.hashCode()
            result = 31 * result + flipH.hashCode()
            result = 31 * result + flipV.hashCode()
            result = 31 * result + (fillStyle?.hashCode() ?: 0)
            result = 31 * result + (customSvgPathData?.hashCode() ?: 0)
            result = 31 * result + (animationStep ?: 0)
            result = 31 * result + animationEffect.hashCode()
            return result
        }
    }

    @Immutable
    data class TableElement(
        override val xRatio: Float? = null,
        override val yRatio: Float? = null,
        override val wRatio: Float? = null,
        override val hRatio: Float? = null,
        val rows: List<DocTableRow>,
        val columnWidthsPt: List<Float> = emptyList(),
        override val spId: String? = null,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        override val fillStyle: FillStyle? = null,
        override val customSvgPathData: String? = null,
        override val animationStep: Int? = null,
        override val animationEffect: SlideAnimationEffect = SlideAnimationEffect.NONE
    ) : SlideElement

    @Immutable
    data class ChartElement(
        override val xRatio: Float? = null,
        override val yRatio: Float? = null,
        override val wRatio: Float? = null,
        override val hRatio: Float? = null,
        val chart: SheetChart,
        override val spId: String? = null,
        override val rotationDeg: Float = 0f,
        override val flipH: Boolean = false,
        override val flipV: Boolean = false,
        override val fillStyle: FillStyle? = null,
        override val customSvgPathData: String? = null,
        override val animationStep: Int? = null,
        override val animationEffect: SlideAnimationEffect = SlideAnimationEffect.NONE
    ) : SlideElement
}

@Immutable
data class SlideInteractiveTrigger(
    val triggerSpId: String,
    val enterSpIds: List<String>,
    val exitSpIds: List<String> = emptyList()
)

@Immutable
data class SlideData(
    val slideNumber: Int,
    val widthPt: Float = 960f,
    val heightPt: Float = 540f,
    val backgroundColorArgb: Int? = null,
    val defaultTextColorArgb: Int? = null,
    val elements: List<SlideElement>,
    val notes: String? = null,
    val backgroundFill: FillStyle? = null,
    val transitionType: SlideTransitionType = SlideTransitionType.NONE,
    val transitionDurationMs: Int = 450,
    val isHidden: Boolean = false,
    val interactiveTriggers: List<SlideInteractiveTrigger> = emptyList()
)

sealed interface XpsElement {
    @Immutable
    data class PathElement(
        val pathData: String,
        val fillColorArgb: Int? = null,
        val strokeColorArgb: Int? = null,
        val strokeWidth: Float = 1f,
        val offsetX: Float = 0f,
        val offsetY: Float = 0f
    ) : XpsElement

    @Immutable
    data class GlyphsElement(
        val unicodeString: String,
        val originX: Float,
        val originY: Float,
        val fontSize: Float,
        val fillColorArgb: Int? = null,
        val isBold: Boolean = false,
        val isItalic: Boolean = false,
        val fontFamily: DocFontFamily = DocFontFamily.DEFAULT
    ) : XpsElement

    @Immutable
    data class ImageElement(
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val bytes: ByteArray
    ) : XpsElement {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ImageElement) return false
            return x == other.x && y == other.y && width == other.width && height == other.height &&
                bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            var result = x.hashCode()
            result = 31 * result + y.hashCode()
            result = 31 * result + width.hashCode()
            result = 31 * result + height.hashCode()
            result = 31 * result + bytes.contentHashCode()
            return result
        }
    }
}

@Immutable
data class XpsPageData(
    val pageNumber: Int,
    val widthPx: Float,
    val heightPx: Float,
    val elements: List<XpsElement>
)

@Immutable
data class EpubChapter(
    val title: String,
    val htmlContent: String,
    val printBlocks: List<WordBlock>
)

sealed interface RenderedDocument {
    @Immutable
    data class Pdf(
        val pageCount: Int
    ) : RenderedDocument

    @Immutable
    data class Word(
        val blocks: List<WordBlock>,
        val pageBackgroundColorArgb: Int? = null,
        val isEmpty: Boolean = blocks.isEmpty(),
        val pageBackgroundFill: FillStyle? = null,
        val headerBlocks: List<WordBlock> = emptyList(),
        val footerBlocks: List<WordBlock> = emptyList(),
        val positionedPages: List<SlideData> = emptyList()
    ) : RenderedDocument {
        val hasAnyContent: Boolean
            get() = !isEmpty || headerBlocks.isNotEmpty() || footerBlocks.isNotEmpty() || positionedPages.isNotEmpty()
    }

    @Immutable
    data class Spreadsheet(
        val sheets: List<SheetData>
    ) : RenderedDocument

    @Immutable
    data class Presentation(
        val slides: List<SlideData>
    ) : RenderedDocument

    @Immutable
    data class Csv(
        val headers: List<String>,
        val rows: List<List<String>>,
        val columnCount: Int
    ) : RenderedDocument

    @Immutable
    data class PlainText(
        val lines: List<String>,
        val kind: PlainTextKind
    ) : RenderedDocument

    @Immutable
    data class Epub(
        val bookTitle: String,
        val author: String?,
        val chapters: List<EpubChapter>
    ) : RenderedDocument

    @Immutable
    data class Xps(
        val pages: List<XpsPageData>
    ) : RenderedDocument
}

class PasswordProtectedDocumentException(
    message: String = "This document is password-protected and cannot be opened."
) : Exception(message)

class CorruptedDocumentException(
    message: String = "This document appears to be corrupted or unreadable.",
    cause: Throwable? = null
) : Exception(message, cause)

class UnsupportedDocumentException(
    message: String = "This file format is not supported by UniView."
) : Exception(message)
