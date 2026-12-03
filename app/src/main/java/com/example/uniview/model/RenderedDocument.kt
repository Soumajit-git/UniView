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
data class RichTextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val fontSizeSp: Float? = null,
    val textColorArgb: Int? = null,
    val highlightColorArgb: Int? = null,
    val fontFamily: DocFontFamily = DocFontFamily.DEFAULT
)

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
    val verticalMergeContinue: Boolean = false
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
        val isCodeBlock: Boolean = false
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
    val borderRightArgb: Int? = null
)

@Immutable
data class CellData(
    val value: String,
    val style: CellStyleInfo = CellStyleInfo(),
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val isMergedShadow: Boolean = false
)

@Immutable
data class SheetData(
    val name: String,
    val rows: List<List<CellData>>,
    val columnCount: Int,
    val columnWidthsDp: List<Float> = emptyList()
)

@Immutable
data class SlideParagraph(
    val spans: List<RichTextSpan>,
    val align: DocTextAlign = DocTextAlign.START,
    val indentLevel: Int = 0,
    val isBullet: Boolean = false,
    val bulletChar: String = "•"
)

enum class SlideVerticalAlign {
    TOP,
    CENTER,
    BOTTOM
}

sealed interface SlideElement {
    val xRatio: Float?
    val yRatio: Float?
    val wRatio: Float?
    val hRatio: Float?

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
        val paragraphs: List<SlideParagraph>
    ) : SlideElement

    @Immutable
    data class ImageElement(
        override val xRatio: Float? = null,
        override val yRatio: Float? = null,
        override val wRatio: Float? = null,
        override val hRatio: Float? = null,
        val bytes: ByteArray
    ) : SlideElement {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ImageElement) return false
            return xRatio == other.xRatio &&
                yRatio == other.yRatio &&
                wRatio == other.wRatio &&
                hRatio == other.hRatio &&
                bytes.contentEquals(other.bytes)
        }

        override fun hashCode(): Int {
            var result = xRatio?.hashCode() ?: 0
            result = 31 * result + (yRatio?.hashCode() ?: 0)
            result = 31 * result + (wRatio?.hashCode() ?: 0)
            result = 31 * result + (hRatio?.hashCode() ?: 0)
            result = 31 * result + bytes.contentHashCode()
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
        val columnWidthsPt: List<Float> = emptyList()
    ) : SlideElement
}

@Immutable
data class SlideData(
    val slideNumber: Int,
    val widthPt: Float = 960f,
    val heightPt: Float = 540f,
    val backgroundColorArgb: Int? = null,
    val defaultTextColorArgb: Int? = null,
    val elements: List<SlideElement>,
    val notes: String? = null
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
        val isEmpty: Boolean = blocks.isEmpty()
    ) : RenderedDocument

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
