package com.example.uniview.ui.viewer.renderers

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.uniview.model.CellData
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SheetData
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.ui.components.glassContainerColor
import com.example.uniview.util.FormatUtils
import kotlin.math.ceil

internal data class SheetRowBlock(
    val startRowIdx: Int,
    val rows: List<List<CellData>>,
    val hasVerticalMerge: Boolean
)

internal fun partitionSheetRows(
    rows: List<List<CellData>>,
    baseRowIdx: Int
): List<SheetRowBlock> {
    if (rows.isEmpty()) return emptyList()
    val blocks = mutableListOf<SheetRowBlock>()
    var idx = 0
    while (idx < rows.size) {
        val maxSpan = rows[idx].maxOfOrNull { c ->
            if (!c.isMergedShadow) c.rowSpan.coerceAtLeast(1) else 1
        } ?: 1
        if (maxSpan <= 1) {
            blocks.add(
                SheetRowBlock(
                    startRowIdx = baseRowIdx + idx,
                    rows = listOf(rows[idx]),
                    hasVerticalMerge = false
                )
            )
            idx++
        } else {
            var endExclusive = (idx + maxSpan).coerceAtMost(rows.size)
            var scan = idx + 1
            while (scan < endExclusive) {
                val innerSpan = rows[scan].maxOfOrNull { c ->
                    if (!c.isMergedShadow) c.rowSpan.coerceAtLeast(1) else 1
                } ?: 1
                if (innerSpan > 1) {
                    endExclusive = maxOf(endExclusive, (scan + innerSpan).coerceAtMost(rows.size))
                }
                scan++
            }
            blocks.add(
                SheetRowBlock(
                    startRowIdx = baseRowIdx + idx,
                    rows = rows.subList(idx, endExclusive),
                    hasVerticalMerge = true
                )
            )
            idx = endExclusive
        }
    }
    return blocks
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpreadsheetDocumentViewImpl(
    document: RenderedDocument.Spreadsheet,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.sheets.isEmpty()) {
        EmptyRenderedDocumentMessage("No worksheets found.", modifier.padding(contentPadding))
        return
    }

    var selectedSheetIndex by rememberSaveable { mutableIntStateOf(0) }
    val safeIndex = selectedSheetIndex.coerceIn(0, document.sheets.lastIndex)
    val activeSheet = document.sheets[safeIndex]

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        if (document.sheets.size > 1) {
            PrimaryScrollableTabRow(
                selectedTabIndex = safeIndex,
                containerColor = glassContainerColor(elevated = true),
                edgePadding = 12.dp
            ) {
                document.sheets.forEachIndexed { idx, sheet ->
                    Tab(
                        selected = idx == safeIndex,
                        onClick = { selectedSheetIndex = idx },
                        text = {
                            Text(
                                text = sheet.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        } else {
            Surface(
                color = glassContainerColor(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = activeSheet.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        if (activeSheet.rows.isEmpty() || activeSheet.columnCount == 0) {
            EmptyRenderedDocumentMessage(
                message = "Worksheet \"${activeSheet.name}\" is empty.",
                modifier = Modifier
                    .weight(1f)
                    .background(PaperBackground)
                    .padding(bottom = contentPadding.calculateBottomPadding())
            )
        } else {
            val colWidths = remember(activeSheet) {
                if (activeSheet.columnWidthsDp.size == activeSheet.columnCount) {
                    activeSheet.columnWidthsDp.map { it.dp }
                } else {
                    computeColumnWidths(
                        columnCount = activeSheet.columnCount,
                        headers = List(activeSheet.columnCount) { FormatUtils.excelColumnName(it) },
                        sampleRows = activeSheet.rows.take(40).map { r -> r.map { it.value } }
                    )
                }
            }

            val frozenRowCount = activeSheet.frozenRowCount.coerceIn(0, minOf(12, activeSheet.rows.size))
            val frozenColCount = activeSheet.frozenColCount.coerceIn(0, minOf(6, activeSheet.columnCount))
            val frozenBlocks = remember(activeSheet, frozenRowCount) {
                partitionSheetRows(activeSheet.rows.take(frozenRowCount), baseRowIdx = 0)
            }
            val bodyBlocks = remember(activeSheet, frozenRowCount) {
                partitionSheetRows(activeSheet.rows.drop(frozenRowCount), baseRowIdx = frozenRowCount)
            }

            val horizontalScroll = rememberScrollState()
            val listState = rememberLazyListState()

            ZoomableDocumentViewport(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(PaperBackground)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)
                ) {
                    stickyHeader(key = "sheet_${safeIndex}_header") {
                        Column(modifier = Modifier.background(PaperHeaderBg)) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Box(
                                    modifier = Modifier
                                        .width(52.dp)
                                        .border(0.25.dp, PaperGridBorder)
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = "", style = MaterialTheme.typography.labelMedium)
                                }
                                if (frozenColCount > 0) {
                                    for (cIdx in 0 until frozenColCount) {
                                        Box(
                                            modifier = Modifier
                                                .width(colWidths[cIdx])
                                                .border(0.25.dp, PaperGridBorder)
                                                .padding(horizontal = 10.dp, vertical = 10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = FormatUtils.excelColumnName(cIdx),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = PaperInk
                                            )
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(1.5.dp)
                                            .height(38.dp)
                                            .background(PaperAccent.copy(alpha = 0.45f))
                                    )
                                }
                                if (frozenColCount < activeSheet.columnCount) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(horizontalScroll)
                                    ) {
                                        for (cIdx in frozenColCount until activeSheet.columnCount) {
                                            Box(
                                                modifier = Modifier
                                                    .width(colWidths[cIdx])
                                                    .border(0.25.dp, PaperGridBorder)
                                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = FormatUtils.excelColumnName(cIdx),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = PaperInk
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)

                            if (frozenBlocks.isNotEmpty()) {
                                frozenBlocks.forEach { block ->
                                    SheetBlockView(
                                        block = block,
                                        sheet = activeSheet,
                                        colWidths = colWidths,
                                        frozenColCount = frozenColCount,
                                        horizontalScroll = horizontalScroll
                                    )
                                }
                                HorizontalDivider(thickness = 1.5.dp, color = PaperAccent.copy(alpha = 0.45f))
                            }
                        }
                    }

                    itemsIndexed(
                        items = bodyBlocks,
                        key = { _, block -> "sheet_${safeIndex}_row_${block.startRowIdx}" }
                    ) { _, block ->
                        SheetBlockView(
                            block = block,
                            sheet = activeSheet,
                            colWidths = colWidths,
                            frozenColCount = frozenColCount,
                            horizontalScroll = horizontalScroll
                        )
                    }

                    if (activeSheet.embeddedImages.isNotEmpty()) {
                        item(key = "sheet_${safeIndex}_images") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)
                                Text(
                                    text = "Embedded Images & Charts",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PaperMutedInk
                                )
                                activeSheet.embeddedImages.forEach { sheetImage ->
                                    val bmp = rememberDecodedBitmap(sheetImage.bytes, maxDimPx = 1280)
                                    if (bmp != null && !bmp.isRecycled) {
                                        val aspect = if (sheetImage.widthDp != null && sheetImage.heightDp != null &&
                                            sheetImage.widthDp > 0f && sheetImage.heightDp > 0f
                                        ) {
                                            (sheetImage.widthDp / sheetImage.heightDp).coerceIn(0.2f, 5f)
                                        } else if (bmp.width > 0 && bmp.height > 0) {
                                            (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.2f, 5f)
                                        } else {
                                            1.5f
                                        }
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Worksheet image",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .widthIn(max = (sheetImage.widthDp ?: 420f).coerceIn(120f, 560f).dp)
                                                .fillMaxWidth()
                                                .aspectRatio(aspect)
                                                .clip(RoundedCornerShape(6.dp))
                                                .border(0.5.dp, PaperGridBorder, RoundedCornerShape(6.dp))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetBlockView(
    block: SheetRowBlock,
    sheet: SheetData,
    colWidths: List<Dp>,
    frozenColCount: Int,
    horizontalScroll: ScrollState
) {
    if (!block.hasVerticalMerge) {
        SheetRowView(
            rowIdx = block.startRowIdx,
            row = block.rows.first(),
            sheet = sheet,
            colWidths = colWidths,
            frozenColCount = frozenColCount,
            horizontalScroll = horizontalScroll
        )
    } else {
        SheetMergedBlockView(
            block = block,
            sheet = sheet,
            colWidths = colWidths,
            frozenColCount = frozenColCount,
            horizontalScroll = horizontalScroll
        )
    }
}

private fun estimateBlockRowHeightsDp(
    block: SheetRowBlock,
    sheet: SheetData,
    colWidths: List<Dp>
): List<Dp> {
    val rowCount = block.rows.size
    val heights = FloatArray(rowCount) { r ->
        val absRow = block.startRowIdx + r
        (sheet.rowHeightsDp[absRow]?.coerceIn(24f, 260f) ?: 38f).coerceAtLeast(38f)
    }

    // First pass: single-row cells
    for (r in 0 until rowCount) {
        val row = block.rows[r]
        row.forEachIndexed { c, cell ->
            if (!cell.isMergedShadow && cell.rowSpan <= 1) {
                val needed = estimateCellHeightDp(cell, c, colWidths)
                if (needed > heights[r]) heights[r] = needed
            }
        }
    }

    // Second pass: multi-row vertically merged cells add deficit to last spanned row
    for (r in 0 until rowCount) {
        val row = block.rows[r]
        row.forEachIndexed { c, cell ->
            if (!cell.isMergedShadow && cell.rowSpan > 1) {
                val lastRow = (r + cell.rowSpan - 1).coerceAtMost(rowCount - 1)
                var spanH = 0f
                for (k in r..lastRow) spanH += heights[k]
                val needed = estimateCellHeightDp(cell, c, colWidths)
                if (needed > spanH) {
                    heights[lastRow] += (needed - spanH)
                }
            }
        }
    }

    return heights.map { it.dp }
}

private fun estimateCellHeightDp(
    cell: CellData,
    startCol: Int,
    colWidths: List<Dp>
): Float {
    if (cell.value.isEmpty()) return 38f
    val cSpan = cell.colSpan.coerceAtLeast(1)
    var availW = 0f
    for (offset in 0 until cSpan) {
        val w = colWidths.getOrNull(startCol + offset)?.value ?: 110f
        availW += w
    }
    val textW = (availW - 20f).coerceAtLeast(24f)
    val fontSize = (cell.style.fontSizeSp ?: 13.5f).coerceIn(8f, 36f)
    val charWidth = (fontSize * 0.56f).coerceAtLeast(4.5f)
    val charsPerLine = (textW / charWidth).toInt().coerceAtLeast(1)

    val lineCount = if (!cell.style.wrapText) {
        1
    } else {
        cell.value.split('\n').sumOf { line ->
            if (line.isEmpty()) 1 else ceil(line.length.toDouble() / charsPerLine).toInt().coerceAtLeast(1)
        }.coerceAtLeast(1)
    }
    return (lineCount * fontSize * 1.38f + 20f).coerceIn(38f, 420f)
}

@Composable
private fun SheetMergedBlockView(
    block: SheetRowBlock,
    sheet: SheetData,
    colWidths: List<Dp>,
    frozenColCount: Int,
    horizontalScroll: ScrollState
) {
    val rowHeights = remember(block, sheet, colWidths) {
        estimateBlockRowHeightsDp(block, sheet, colWidths)
    }
    val totalHeight = remember(rowHeights) {
        var sum = 0.dp
        rowHeights.forEach { sum += it }
        sum
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(PaperBackground)
    ) {
        // Row number gutter matching exact row heights
        Column(modifier = Modifier.width(52.dp).height(totalHeight)) {
            rowHeights.forEachIndexed { rIdx, rH ->
                Box(
                    modifier = Modifier
                        .width(52.dp)
                        .height(rH)
                        .background(PaperHeaderBg)
                        .border(0.25.dp, PaperGridBorder)
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Text(
                        text = "${block.startRowIdx + rIdx + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = PaperMutedInk
                    )
                }
            }
        }

        if (frozenColCount > 0) {
            SheetMergeSegmentView(
                rows = block.rows,
                startCol = 0,
                endColExclusive = frozenColCount,
                colWidths = colWidths,
                rowHeights = rowHeights
            )
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .height(totalHeight)
                    .background(PaperAccent.copy(alpha = 0.45f))
            )
        }

        if (frozenColCount < sheet.columnCount) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(totalHeight)
                    .horizontalScroll(horizontalScroll)
            ) {
                SheetMergeSegmentView(
                    rows = block.rows,
                    startCol = frozenColCount,
                    endColExclusive = sheet.columnCount,
                    colWidths = colWidths,
                    rowHeights = rowHeights
                )
            }
        }
    }
}

@Composable
private fun SheetMergeSegmentView(
    rows: List<List<CellData>>,
    startCol: Int,
    endColExclusive: Int,
    colWidths: List<Dp>,
    rowHeights: List<Dp>
) {
    val segCols = (endColExclusive - startCol).coerceAtLeast(0)
    if (segCols <= 0 || rows.isEmpty()) return

    val colOffsets = remember(startCol, endColExclusive, colWidths) {
        val offsets = ArrayList<Dp>(segCols + 1)
        var acc = 0.dp
        offsets.add(acc)
        for (c in startCol until endColExclusive) {
            acc += colWidths[c]
            offsets.add(acc)
        }
        offsets
    }
    val rowOffsets = remember(rowHeights) {
        val offsets = ArrayList<Dp>(rowHeights.size + 1)
        var acc = 0.dp
        offsets.add(acc)
        rowHeights.forEach { h ->
            acc += h
            offsets.add(acc)
        }
        offsets
    }
    val totalWidth = colOffsets.last()
    val totalHeight = rowOffsets.last()

    val coveredByAnchor = remember(rows, startCol, endColExclusive) {
        val covered = mutableSetOf<Pair<Int, Int>>()
        val out = mutableListOf<Triple<Int, Int, CellData>>()
        val rowCount = rows.size
        for (r in 0 until rowCount) {
            val row = rows[r]
            for (c in startCol until endColExclusive) {
                if (covered.contains(r to c)) continue
                val cell = row.getOrNull(c)
                if (cell != null && !cell.isMergedShadow) {
                    val rSpan = cell.rowSpan.coerceIn(1, rowCount - r)
                    val cSpan = cell.colSpan.coerceIn(1, endColExclusive - c)
                    for (rOff in 0 until rSpan) {
                        for (cOff in 0 until cSpan) {
                            covered.add((r + rOff) to (c + cOff))
                        }
                    }
                    out.add(Triple(r, c, cell.copy(rowSpan = rSpan, colSpan = cSpan)))
                }
            }
        }
        Triple(covered, out, rowCount)
    }

    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(totalHeight)
    ) {
        // Uncovered shadow or empty cells (e.g., cross-boundary merges or null holes)
        for (r in rows.indices) {
            val row = rows[r]
            val topDp = rowOffsets[r]
            val hDp = rowHeights[r]
            for (c in startCol until endColExclusive) {
                if (coveredByAnchor.first.contains(r to c)) continue
                val relC = c - startCol
                val leftDp = colOffsets[relC]
                val wDp = colWidths[c]
                val cell = row.getOrNull(c)
                if (cell == null) {
                    Box(
                        modifier = Modifier
                            .offset(x = leftDp, y = topDp)
                            .width(wDp)
                            .height(hDp)
                            .border(0.25.dp, PaperGridBorder)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .offset(x = leftDp, y = topDp)
                            .width(wDp)
                            .height(hDp)
                            .background(cell.style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground)
                            .border(0.25.dp, PaperGridBorder.copy(alpha = 0.3f))
                    )
                }
            }
        }

        // Anchored / merged cells spanning cleanly across rows and columns
        coveredByAnchor.second.forEach { (r, c, cell) ->
            val relC = c - startCol
            val leftDp = colOffsets[relC]
            val topDp = rowOffsets[r]
            val cellW = colOffsets[relC + cell.colSpan] - leftDp
            val cellH = rowOffsets[r + cell.rowSpan] - topDp
            SheetCellBox(
                cell = cell,
                modifier = Modifier
                    .offset(x = leftDp, y = topDp)
                    .width(cellW)
                    .height(cellH)
            )
        }
    }
}

@Composable
private fun SheetRowView(
    rowIdx: Int,
    row: List<CellData>,
    sheet: SheetData,
    colWidths: List<Dp>,
    frozenColCount: Int,
    horizontalScroll: ScrollState
) {
    val minRowHeight = sheet.rowHeightsDp[rowIdx]?.coerceIn(22f, 240f)?.dp ?: 0.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minRowHeight)
            .height(IntrinsicSize.Min)
            .background(PaperBackground)
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight()
                .background(PaperHeaderBg)
                .border(0.25.dp, PaperGridBorder)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = "${rowIdx + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = PaperMutedInk
            )
        }

        if (frozenColCount > 0) {
            SheetCellsSegment(
                row = row,
                startCol = 0,
                endColExclusive = frozenColCount,
                colWidths = colWidths
            )
            Box(
                modifier = Modifier
                    .width(1.5.dp)
                    .fillMaxHeight()
                    .background(PaperAccent.copy(alpha = 0.45f))
            )
        }

        if (frozenColCount < sheet.columnCount) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(horizontalScroll)
            ) {
                SheetCellsSegment(
                    row = row,
                    startCol = frozenColCount,
                    endColExclusive = sheet.columnCount,
                    colWidths = colWidths
                )
            }
        }
    }
}

@Composable
private fun SheetCellsSegment(
    row: List<CellData>,
    startCol: Int,
    endColExclusive: Int,
    colWidths: List<Dp>
) {
    var cIdx = startCol
    while (cIdx < endColExclusive) {
        val cell = row.getOrNull(cIdx)
        if (cell == null) {
            Box(
                modifier = Modifier
                    .width(colWidths[cIdx])
                    .fillMaxHeight()
                    .border(0.25.dp, PaperGridBorder)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            )
            cIdx++
            continue
        }

        if (cell.isMergedShadow) {
            Box(
                modifier = Modifier
                    .width(colWidths[cIdx])
                    .fillMaxHeight()
                    .background(
                        cell.style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground
                    )
                    .border(0.25.dp, PaperGridBorder.copy(alpha = 0.3f))
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            )
            cIdx++
            continue
        }

        val span = cell.colSpan.coerceIn(1, endColExclusive - cIdx)
        var totalWidth = 0.dp
        for (offset in 0 until span) {
            totalWidth += colWidths[cIdx + offset]
        }

        SheetCellBox(
            cell = cell,
            modifier = Modifier
                .width(totalWidth)
                .fillMaxHeight()
        )
        cIdx += span
    }
}

@Composable
private fun SheetCellBox(
    cell: CellData,
    modifier: Modifier = Modifier
) {
    val style = cell.style
    val cellBg = style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground
    val textColor = style.textColorArgb?.let { Color(it) } ?: PaperInk
    val textAlign = mapComposeTextAlign(style.align)

    val cellBoxAlign = when (style.verticalAlign) {
        SlideVerticalAlign.TOP -> when (style.align) {
            DocTextAlign.CENTER -> Alignment.TopCenter
            DocTextAlign.END -> Alignment.TopEnd
            else -> Alignment.TopStart
        }
        SlideVerticalAlign.BOTTOM -> when (style.align) {
            DocTextAlign.CENTER -> Alignment.BottomCenter
            DocTextAlign.END -> Alignment.BottomEnd
            else -> Alignment.BottomStart
        }
        SlideVerticalAlign.CENTER -> when (style.align) {
            DocTextAlign.CENTER -> Alignment.Center
            DocTextAlign.END -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        }
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(cellBg)
            .drawBehind {
                val defaultGrid = PaperGridBorder.copy(alpha = 0.65f)
                val topC = style.borderTopArgb?.let { Color(it) } ?: defaultGrid
                val botC = style.borderBottomArgb?.let { Color(it) } ?: defaultGrid
                val leftC = style.borderLeftArgb?.let { Color(it) } ?: defaultGrid
                val rightC = style.borderRightArgb?.let { Color(it) } ?: defaultGrid
                val topW = if (style.borderTopArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val botW = if (style.borderBottomArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val leftW = if (style.borderLeftArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val rightW = if (style.borderRightArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()

                drawLine(topC, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = topW)
                drawLine(botC, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = botW)
                drawLine(leftC, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = leftW)
                drawLine(rightC, Offset(size.width, 0f), Offset(size.width, size.height), strokeWidth = rightW)
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = cellBoxAlign
    ) {
        val rotationMod = if (style.rotationDeg != 0f) {
            Modifier.graphicsLayer { rotationZ = style.rotationDeg }
        } else {
            Modifier
        }
        Text(
            text = cell.value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = (style.fontSizeSp ?: 13.5f).sp,
                fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (style.underline) TextDecoration.Underline else TextDecoration.None
            ),
            color = textColor,
            textAlign = textAlign,
            softWrap = style.wrapText,
            maxLines = if (style.wrapText) Int.MAX_VALUE else 1,
            overflow = if (style.wrapText) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .then(rotationMod)
        )
    }
}
