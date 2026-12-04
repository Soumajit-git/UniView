package com.example.uniview.print

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SlideElement
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.PdfSessionManager
import java.io.FileOutputStream

object PrintHelper {
    fun printDocument(
        context: Context,
        jobName: String,
        uri: Uri,
        format: DocumentFormat,
        renderedDocument: RenderedDocument?,
        pdfSession: PdfSessionManager?
    ) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter: PrintDocumentAdapter = if (format == DocumentFormat.PDF) {
            PdfStreamPrintAdapter(
                context = context,
                documentName = jobName,
                uri = uri,
                knownPageCount = pdfSession?.pageCount ?: PrintDocumentInfo.PAGE_COUNT_UNKNOWN
            )
        } else {
            RenderedContentPrintAdapter(
                context = context,
                documentName = jobName,
                renderedDocument = renderedDocument
            )
        }

        printManager.print(
            jobName,
            adapter,
            PrintAttributes.Builder().build()
        )
    }
}

private class PdfStreamPrintAdapter(
    private val context: Context,
    private val documentName: String,
    private val uri: Uri,
    private val knownPageCount: Int
) : PrintDocumentAdapter() {

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }

        val info = PrintDocumentInfo.Builder(documentName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .apply {
                if (knownPageCount > 0) setPageCount(knownPageCount)
                else setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            }
            .build()

        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            return
        }

        try {
            val input = context.contentResolver.openInputStream(uri)
            if (input == null) {
                callback.onWriteFailed("Unable to read PDF file for printing.")
                return
            }

            input.use { inStream ->
                FileOutputStream(destination.fileDescriptor).use { outStream ->
                    val buffer = ByteArray(16 * 1024)
                    var bytesRead = inStream.read(buffer)
                    while (bytesRead != -1) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }
                        outStream.write(buffer, 0, bytesRead)
                        bytesRead = inStream.read(buffer)
                    }
                    outStream.flush()
                }
            }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            callback.onWriteFailed(e.message ?: "Failed to write PDF output.")
        }
    }
}

private class RenderedContentPrintAdapter(
    private val context: Context,
    private val documentName: String,
    private val renderedDocument: RenderedDocument?
) : PrintDocumentAdapter() {

    private var printAttributes: PrintAttributes = PrintAttributes.Builder().build()
    private var preparedPages: List<List<PrintBlock>> = emptyList()

    private sealed interface PrintBlock {
        data class TextBlock(
            val text: String,
            val textSizePt: Float,
            val isBold: Boolean = false,
            val isItalic: Boolean = false,
            val isMonospace: Boolean = false,
            val indentPx: Float = 0f,
            val spacingAfterPx: Float = 10f,
            val color: Int = Color.BLACK,
            val alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
        ) : PrintBlock

        data class TableRowBlock(
            val cells: List<String>,
            val isHeader: Boolean = false
        ) : PrintBlock

        data object PageBreak : PrintBlock
    }

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }

        printAttributes = newAttributes
        val pdfDoc = PrintedPdfDocument(context, newAttributes)
        val contentWidth = (pdfDoc.pageWidth - pdfDoc.pageContentRect.left * 2).coerceAtLeast(300)
        val contentHeight = (pdfDoc.pageHeight - 96).coerceAtLeast(400)
        pdfDoc.close()

        preparedPages = paginateBlocks(
            blocks = buildPrintBlocks(),
            contentWidth = contentWidth.toFloat(),
            contentHeight = contentHeight.toFloat()
        )

        val info = PrintDocumentInfo.Builder(documentName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(preparedPages.size.coerceAtLeast(1))
            .build()

        callback.onLayoutFinished(info, true)
    }

    override fun onWrite(
        pages: Array<out PageRange>,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback
    ) {
        val pdfDocument = PrintedPdfDocument(context, printAttributes)
        try {
            val totalPages = preparedPages.size.coerceAtLeast(1)
            val writtenRanges = mutableListOf<PageRange>()

            for (pageIndex in 0 until totalPages) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onWriteCancelled()
                    return
                }
                if (!isPageInRange(pageIndex, pages)) continue

                val page = pdfDocument.startPage(pageIndex)
                drawPage(
                    page = page,
                    blocks = preparedPages.getOrElse(pageIndex) { emptyList() },
                    pageNumber = pageIndex + 1,
                    totalPages = totalPages
                )
                pdfDocument.finishPage(page)
                writtenRanges.add(PageRange(pageIndex, pageIndex))
            }

            FileOutputStream(destination.fileDescriptor).use { out ->
                pdfDocument.writeTo(out)
            }
            callback.onWriteFinished(
                if (writtenRanges.isEmpty()) arrayOf(PageRange.ALL_PAGES) else writtenRanges.toTypedArray()
            )
        } catch (e: Exception) {
            callback.onWriteFailed(e.message ?: "Failed to print document.")
        } finally {
            pdfDocument.close()
        }
    }

    private fun buildPrintBlocks(): List<PrintBlock> {
        val doc = renderedDocument ?: return listOf(
            PrintBlock.TextBlock(text = documentName, textSizePt = 16f, isBold = true)
        )

        return when (doc) {
            is RenderedDocument.Word -> wordBlocksToPrintBlocks(doc.blocks)

            is RenderedDocument.Csv -> buildList {
                add(PrintBlock.TextBlock(text = documentName, textSizePt = 14f, isBold = true, spacingAfterPx = 10f))
                if (doc.headers.isNotEmpty()) {
                    add(PrintBlock.TableRowBlock(cells = doc.headers, isHeader = true))
                }
                doc.rows.take(2_000).forEach { row ->
                    add(PrintBlock.TableRowBlock(cells = row, isHeader = false))
                }
            }

            is RenderedDocument.Spreadsheet -> buildList {
                doc.sheets.forEachIndexed { sheetIdx, sheet ->
                    if (sheetIdx > 0) add(PrintBlock.PageBreak)
                    add(PrintBlock.TextBlock(text = sheet.name, textSizePt = 14f, isBold = true, spacingAfterPx = 10f))
                    sheet.rows.take(1_500).forEachIndexed { rowIdx, row ->
                        add(
                            PrintBlock.TableRowBlock(
                                cells = row.map { it.value },
                                isHeader = rowIdx == 0
                            )
                        )
                    }
                }
            }

            is RenderedDocument.Presentation -> buildList {
                doc.slides.forEachIndexed { idx, slide ->
                    if (idx > 0) add(PrintBlock.PageBreak)
                    add(
                        PrintBlock.TextBlock(
                            text = "Slide ${slide.slideNumber}",
                            textSizePt = 10f,
                            isBold = true,
                            color = Color.DKGRAY,
                            spacingAfterPx = 8f
                        )
                    )
                    slide.elements.forEach { element ->
                        when (element) {
                            is SlideElement.TextShape -> {
                                element.paragraphs.forEach { para ->
                                    val prefix = if (para.isBullet) "${para.bulletChar}  " else ""
                                    val firstSpan = para.spans.firstOrNull()
                                    add(
                                        PrintBlock.TextBlock(
                                            text = prefix + para.spans.joinToString("") { it.text },
                                            textSizePt = firstSpan?.fontSizeSp ?: 12f,
                                            isBold = firstSpan?.bold == true,
                                            isItalic = firstSpan?.italic == true,
                                            indentPx = para.indentLevel * 16f,
                                            spacingAfterPx = 8f,
                                            alignment = mapAlign(para.align)
                                        )
                                    )
                                }
                            }
                            is SlideElement.TableElement -> {
                                element.rows.forEachIndexed { rIdx, row ->
                                    add(
                                        PrintBlock.TableRowBlock(
                                            cells = row.cells.map { cell ->
                                                cell.blocks.joinToString("\n") { blockText(it) }
                                            },
                                            isHeader = rIdx == 0
                                        )
                                    )
                                }
                            }
                            is SlideElement.ChartElement -> {
                                val chartSummary = element.chart.series.joinToString("; ") { ser ->
                                    "${ser.name}: ${ser.values.take(6).joinToString(", ")}"
                                }
                                add(
                                    PrintBlock.TextBlock(
                                        text = "[Chart: ${element.chart.title}] $chartSummary",
                                        textSizePt = 11f,
                                        isItalic = true,
                                        spacingAfterPx = 8f
                                    )
                                )
                            }
                            is SlideElement.ImageElement -> Unit
                        }
                    }
                    if (!slide.notes.isNullOrBlank()) {
                        add(
                            PrintBlock.TextBlock(
                                text = "Notes: ${slide.notes}",
                                textSizePt = 10f,
                                isItalic = true,
                                color = Color.DKGRAY,
                                spacingAfterPx = 10f
                            )
                        )
                    }
                }
            }

            is RenderedDocument.PlainText -> buildList {
                add(PrintBlock.TextBlock(text = documentName, textSizePt = 13f, isBold = true, spacingAfterPx = 10f))
                doc.lines.take(4_000).forEach { line ->
                    add(
                        PrintBlock.TextBlock(
                            text = line.ifEmpty { " " },
                            textSizePt = 9.5f,
                            isMonospace = true,
                            spacingAfterPx = 3f
                        )
                    )
                }
            }

            is RenderedDocument.Epub -> buildList {
                add(PrintBlock.TextBlock(text = doc.bookTitle, textSizePt = 18f, isBold = true, spacingAfterPx = 8f))
                if (!doc.author.isNullOrBlank()) {
                    add(PrintBlock.TextBlock(text = doc.author, textSizePt = 12f, isItalic = true, color = Color.DKGRAY, spacingAfterPx = 16f))
                }
                doc.chapters.forEachIndexed { idx, chapter ->
                    if (idx > 0) add(PrintBlock.PageBreak)
                    add(PrintBlock.TextBlock(text = chapter.title, textSizePt = 15f, isBold = true, spacingAfterPx = 10f))
                    addAll(wordBlocksToPrintBlocks(chapter.printBlocks))
                }
            }

            is RenderedDocument.Xps -> buildList {
                doc.pages.forEachIndexed { idx, page ->
                    if (idx > 0) add(PrintBlock.PageBreak)
                    page.elements.filterIsInstance<com.example.uniview.model.XpsElement.GlyphsElement>()
                        .forEach { glyph ->
                            add(
                                PrintBlock.TextBlock(
                                    text = glyph.unicodeString,
                                    textSizePt = glyph.fontSize.coerceIn(9f, 22f),
                                    isBold = glyph.isBold,
                                    isItalic = glyph.isItalic,
                                    spacingAfterPx = 4f
                                )
                            )
                        }
                }
            }

            is RenderedDocument.Pdf -> emptyList()
        }
    }

    private fun wordBlocksToPrintBlocks(wordBlocks: List<WordBlock>): List<PrintBlock> = buildList {
        wordBlocks.forEach { block ->
            when (block) {
                is WordBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> 18f
                        2 -> 15f
                        else -> 13f
                    }
                    add(
                        PrintBlock.TextBlock(
                            text = block.spans.joinToString("") { it.text },
                            textSizePt = size,
                            isBold = true,
                            spacingAfterPx = 12f,
                            alignment = mapAlign(block.align)
                        )
                    )
                }
                is WordBlock.Paragraph -> {
                    val prefix = block.listMarker?.let { "$it  " }.orEmpty()
                    val firstSpan = block.spans.firstOrNull()
                    add(
                        PrintBlock.TextBlock(
                            text = prefix + block.spans.joinToString("") { it.text },
                            textSizePt = firstSpan?.fontSizeSp ?: 11f,
                            isBold = block.spans.size == 1 && firstSpan?.bold == true,
                            isItalic = block.spans.size == 1 && firstSpan?.italic == true,
                            isMonospace = block.isCodeBlock,
                            indentPx = block.indentLevel * 16f,
                            spacingAfterPx = 8f,
                            alignment = mapAlign(block.align)
                        )
                    )
                }
                is WordBlock.Table -> {
                    block.rows.forEachIndexed { rowIdx, row ->
                        add(
                            PrintBlock.TableRowBlock(
                                cells = row.cells.map { cell ->
                                    cell.blocks.joinToString("\n") { blockText(it) }
                                },
                                isHeader = rowIdx == 0
                            )
                        )
                    }
                    add(PrintBlock.TextBlock(text = "", textSizePt = 6f, spacingAfterPx = 6f))
                }
                is WordBlock.HorizontalRule -> {
                    add(PrintBlock.TextBlock(text = "────────────────────────", textSizePt = 10f, color = Color.GRAY, spacingAfterPx = 8f))
                }
                is WordBlock.ImageBlock -> Unit
            }
        }
    }

    private fun blockText(block: WordBlock): String = when (block) {
        is WordBlock.Heading -> block.spans.joinToString("") { it.text }
        is WordBlock.Paragraph -> block.spans.joinToString("") { it.text }
        else -> ""
    }

    private fun mapAlign(align: DocTextAlign): Layout.Alignment = when (align) {
        DocTextAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
        DocTextAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
        DocTextAlign.START, DocTextAlign.JUSTIFY -> Layout.Alignment.ALIGN_NORMAL
    }

    private fun paginateBlocks(
        blocks: List<PrintBlock>,
        contentWidth: Float,
        contentHeight: Float
    ): List<List<PrintBlock>> {
        if (blocks.isEmpty()) return listOf(emptyList())
        val pages = mutableListOf<MutableList<PrintBlock>>()
        var currentPage = mutableListOf<PrintBlock>()
        var yOffset = 0f

        for (block in blocks) {
            if (block is PrintBlock.PageBreak) {
                if (currentPage.isNotEmpty()) {
                    pages.add(currentPage)
                    currentPage = mutableListOf()
                    yOffset = 0f
                }
                continue
            }

            val blockHeight = measureBlockHeight(block, contentWidth)
            if (yOffset + blockHeight > contentHeight && currentPage.isNotEmpty()) {
                pages.add(currentPage)
                currentPage = mutableListOf()
                yOffset = 0f
            }
            currentPage.add(block)
            yOffset += blockHeight
        }

        if (currentPage.isNotEmpty() || pages.isEmpty()) {
            pages.add(currentPage)
        }
        return pages
    }

    private fun measureBlockHeight(block: PrintBlock, contentWidth: Float): Float {
        return when (block) {
            is PrintBlock.TextBlock -> {
                val paint = createTextPaint(block)
                val availableWidth = (contentWidth - block.indentPx).toInt().coerceAtLeast(60)
                val layout = buildStaticLayout(block.text, paint, availableWidth, block.alignment)
                layout.height.toFloat() + block.spacingAfterPx
            }
            is PrintBlock.TableRowBlock -> {
                val visibleCells = block.cells.take(8)
                val colWidth = (contentWidth / visibleCells.size.coerceAtLeast(1)).toInt().coerceAtLeast(32)
                val paint = createTableTextPaint(block.isHeader)
                val maxH = visibleCells.maxOfOrNull { cell ->
                    buildStaticLayout(cell.ifBlank { " " }, paint, (colWidth - 8).coerceAtLeast(20)).height
                } ?: 14
                (maxH + 10).toFloat()
            }
            is PrintBlock.PageBreak -> 0f
        }
    }

    private fun drawPage(
        page: PdfDocument.Page,
        blocks: List<PrintBlock>,
        pageNumber: Int,
        totalPages: Int
    ) {
        val canvas = page.canvas
        val margin = 40f
        val contentWidth = (canvas.width - margin * 2).coerceAtLeast(200f)
        var y = margin

        val borderPaint = Paint().apply {
            color = Color.LTGRAY
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }
        val headerBgPaint = Paint().apply {
            color = Color.rgb(240, 242, 248)
            style = Paint.Style.FILL
        }

        for (block in blocks) {
            when (block) {
                is PrintBlock.TextBlock -> {
                    val paint = createTextPaint(block)
                    val availableWidth = (contentWidth - block.indentPx).toInt().coerceAtLeast(60)
                    val layout = buildStaticLayout(block.text, paint, availableWidth, block.alignment)
                    canvas.save()
                    canvas.translate(margin + block.indentPx, y)
                    layout.draw(canvas)
                    canvas.restore()
                    y += layout.height + block.spacingAfterPx
                }
                is PrintBlock.TableRowBlock -> {
                    val visibleCells = block.cells.take(8)
                    val colCount = visibleCells.size.coerceAtLeast(1)
                    val colWidth = contentWidth / colCount
                    val paint = createTableTextPaint(block.isHeader)
                    val rowHeight = (visibleCells.maxOfOrNull { cell ->
                        buildStaticLayout(
                            cell.ifBlank { " " },
                            paint,
                            (colWidth - 8).toInt().coerceAtLeast(20)
                        ).height
                    } ?: 14) + 10f

                    if (block.isHeader) {
                        canvas.drawRect(margin, y, margin + contentWidth, y + rowHeight, headerBgPaint)
                    }

                    visibleCells.forEachIndexed { idx, cell ->
                        val left = margin + idx * colWidth
                        canvas.drawRect(left, y, left + colWidth, y + rowHeight, borderPaint)
                        val cellLayout = buildStaticLayout(
                            cell,
                            paint,
                            (colWidth - 8).toInt().coerceAtLeast(20)
                        )
                        canvas.save()
                        canvas.translate(left + 4f, y + 5f)
                        cellLayout.draw(canvas)
                        canvas.restore()
                    }
                    y += rowHeight
                }
                is PrintBlock.PageBreak -> Unit
            }
        }

        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GRAY
            textSize = 9f
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(
            "Page $pageNumber of $totalPages",
            canvas.width - margin,
            canvas.height - 20f,
            footerPaint
        )
    }

    private fun createTextPaint(block: PrintBlock.TextBlock): TextPaint {
        val style = when {
            block.isBold && block.isItalic -> Typeface.BOLD_ITALIC
            block.isBold -> Typeface.BOLD
            block.isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val family = if (block.isMonospace) Typeface.MONOSPACE else Typeface.DEFAULT
        return TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = block.color
            textSize = block.textSizePt
            typeface = Typeface.create(family, style)
        }
    }

    private fun createTableTextPaint(isHeader: Boolean): TextPaint {
        return TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, if (isHeader) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setLineSpacing(2f, 1.15f)
            .setIncludePad(false)
            .build()
    }

    private fun isPageInRange(pageIndex: Int, ranges: Array<out PageRange>): Boolean {
        return ranges.any { range -> pageIndex in range.start..range.end }
    }
}
