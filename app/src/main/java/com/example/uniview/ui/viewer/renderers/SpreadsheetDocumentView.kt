package com.example.uniview.ui.viewer.renderers

import android.content.Intent
import androidx.collection.LongSet
import androidx.collection.MutableLongSet
import androidx.collection.emptyLongSet
import androidx.core.net.toUri
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.packInts
import com.example.uniview.model.CellData
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SheetChart
import com.example.uniview.model.SheetData
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.ui.components.glassContainerColor
import com.example.uniview.util.FormatUtils
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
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

    var selectedCoord by remember(safeIndex) { mutableStateOf<Pair<Int, Int>?>(null) }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by remember(safeIndex) { mutableStateOf("") }
    var activeMatchIdx by remember(safeIndex) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val searchMatches = remember(activeSheet, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            emptyList()
        } else {
            buildList {
                activeSheet.rows.forEachIndexed { rIdx, row ->
                    row.forEachIndexed { cIdx, cell ->
                        if (!cell.isMergedShadow &&
                            (cell.value.contains(q, ignoreCase = true) ||
                                cell.formula?.contains(q, ignoreCase = true) == true ||
                                cell.comment?.contains(q, ignoreCase = true) == true)
                        ) {
                            add(rIdx to cIdx)
                        }
                    }
                }
            }
        }
    }
    val matchSet: LongSet = remember(searchMatches) {
        if (searchMatches.isEmpty()) {
            emptyLongSet()
        } else {
            MutableLongSet(searchMatches.size).apply {
                searchMatches.forEach { (r, c) -> add(packInts(r, c)) }
            }
        }
    }
    val activeMatchCoord = searchMatches.getOrNull(activeMatchIdx.coerceIn(0, (searchMatches.size - 1).coerceAtLeast(0)))

    val frozenRowCount = activeSheet.frozenRowCount.coerceIn(0, minOf(12, activeSheet.rows.size))
    val frozenColCount = activeSheet.frozenColCount.coerceIn(0, minOf(6, activeSheet.columnCount))
    val frozenBlocks = remember(activeSheet, frozenRowCount) {
        partitionSheetRows(activeSheet.rows.take(frozenRowCount), baseRowIdx = 0)
    }
    val bodyBlocks = remember(activeSheet, frozenRowCount) {
        partitionSheetRows(activeSheet.rows.drop(frozenRowCount), baseRowIdx = frozenRowCount)
    }
    val listState = rememberLazyListState()

    fun scrollToMatch(coord: Pair<Int, Int>?) {
        if (coord == null) return
        val blockIdx = bodyBlocks.indexOfFirst { blk ->
            coord.first in blk.startRowIdx until (blk.startRowIdx + blk.rows.size)
        }
        if (blockIdx >= 0) {
            scope.launch {
                listState.animateScrollToItem(blockIdx + 1)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(glassContainerColor(elevated = document.sheets.size > 1)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (document.sheets.size > 1) {
                PrimaryScrollableTabRow(
                    selectedTabIndex = safeIndex,
                    containerColor = Color.Transparent,
                    edgePadding = 12.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    document.sheets.forEachIndexed { idx, sheet ->
                        Tab(
                            selected = idx == safeIndex,
                            onClick = { selectedSheetIndex = idx },
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    sheet.tabColorArgb?.let { tabArgb ->
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(Color(tabArgb))
                                        )
                                    }
                                    Text(
                                        text = sheet.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    activeSheet.tabColorArgb?.let { tabArgb ->
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(tabArgb))
                        )
                    }
                    Text(
                        text = activeSheet.name,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = {
                    searchVisible = !searchVisible
                    if (!searchVisible) searchQuery = ""
                }
            ) {
                Icon(
                    imageVector = if (searchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                    contentDescription = if (searchVisible) "Close sheet search" else "Search sheet"
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        if (searchVisible) {
            Surface(
                color = glassContainerColor(elevated = true),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            activeMatchIdx = 0
                        },
                        placeholder = { Text("Find in ${activeSheet.name}…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (searchMatches.isEmpty()) "0" else "${activeMatchIdx.coerceIn(0, searchMatches.lastIndex) + 1}/${searchMatches.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        enabled = searchMatches.isNotEmpty(),
                        onClick = {
                            val next = (activeMatchIdx - 1 + searchMatches.size) % searchMatches.size
                            activeMatchIdx = next
                            val target = searchMatches[next]
                            selectedCoord = target
                            scrollToMatch(target)
                        }
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match")
                    }
                    IconButton(
                        enabled = searchMatches.isNotEmpty(),
                        onClick = {
                            val next = (activeMatchIdx + 1) % searchMatches.size
                            activeMatchIdx = next
                            val target = searchMatches[next]
                            selectedCoord = target
                            scrollToMatch(target)
                        }
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match")
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        val selectedCell = selectedCoord?.let { (r, c) ->
            activeSheet.rows.getOrNull(r)?.getOrNull(c)
        }
        if (selectedCoord != null && selectedCell != null) {
            val coord = selectedCoord!!
            val address = "${FormatUtils.excelColumnName(coord.second)}${coord.first + 1}"
            Surface(
                color = glassContainerColor(elevated = true),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = address,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val primaryText = buildString {
                            if (!selectedCell.formula.isNullOrBlank()) {
                                append("=${selectedCell.formula}")
                                if (selectedCell.value.isNotEmpty()) append("  →  ${selectedCell.value}")
                            } else {
                                append(selectedCell.value.ifEmpty { "(empty)" })
                            }
                        }
                        Text(
                            text = primaryText,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!selectedCell.comment.isNullOrBlank()) {
                            Text(
                                text = "Note: ${selectedCell.comment}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFB45309),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    val linkUrl = selectedCell.hyperlinkUrl
                    if (!linkUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                if (linkUrl.startsWith("#")) {
                                    val targetSheetName = linkUrl.removePrefix("#").substringBefore('!').trim('\'')
                                    val targetIdx = document.sheets.indexOfFirst {
                                        it.name.equals(targetSheetName, ignoreCase = true)
                                    }
                                    if (targetIdx >= 0) selectedSheetIndex = targetIdx
                                } else if (linkUrl.startsWith("http://", true) || linkUrl.startsWith("https://", true)) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, linkUrl.toUri()))
                                    }
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Open")
                        }
                    }
                    IconButton(onClick = { selectedCoord = null }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Dismiss cell bar", modifier = Modifier.size(16.dp))
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        if (activeSheet.rows.isEmpty() || activeSheet.columnCount == 0) {
            if (activeSheet.charts.isEmpty() && activeSheet.embeddedImages.isEmpty() && activeSheet.textAnnotations.isEmpty()) {
                EmptyRenderedDocumentMessage(
                    message = "Worksheet \"${activeSheet.name}\" is empty.",
                    modifier = Modifier
                        .weight(1f)
                        .background(PaperBackground)
                        .padding(bottom = contentPadding.calculateBottomPadding())
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(PaperBackground),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(
                        items = activeSheet.charts,
                        key = { idx, _ -> "empty_chart_$idx" },
                        contentType = { _, _ -> "chart" }
                    ) { _, chart ->
                        SheetChartCard(chart = chart)
                    }
                    itemsIndexed(
                        items = activeSheet.textAnnotations,
                        key = { idx, _ -> "empty_note_$idx" },
                        contentType = { _, _ -> "annotation" }
                    ) { _, text ->
                        SheetAnnotationCard(text = text)
                    }
                }
            }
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

            val horizontalScroll = rememberScrollState()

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
                                        if (colWidths[cIdx] <= 0.dp) continue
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
                                            if (colWidths[cIdx] <= 0.dp) continue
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
                                        horizontalScroll = horizontalScroll,
                                        selectedCoord = selectedCoord,
                                        matchSet = matchSet,
                                        activeMatchCoord = activeMatchCoord,
                                        onCellClick = { r, c -> selectedCoord = r to c }
                                    )
                                }
                                HorizontalDivider(thickness = 1.5.dp, color = PaperAccent.copy(alpha = 0.45f))
                            }
                        }
                    }

                    itemsIndexed(
                        items = bodyBlocks,
                        key = { _, block -> "sheet_${safeIndex}_row_${block.startRowIdx}" },
                        contentType = { _, block -> if (block.hasVerticalMerge) "merged_block" else "row_block" }
                    ) { _, block ->
                        SheetBlockView(
                            block = block,
                            sheet = activeSheet,
                            colWidths = colWidths,
                            frozenColCount = frozenColCount,
                            horizontalScroll = horizontalScroll,
                            selectedCoord = selectedCoord,
                            matchSet = matchSet,
                            activeMatchCoord = activeMatchCoord,
                            onCellClick = { r, c -> selectedCoord = r to c }
                        )
                    }

                    if (activeSheet.embeddedImages.isNotEmpty() || activeSheet.charts.isNotEmpty() || activeSheet.textAnnotations.isNotEmpty()) {
                        item(key = "sheet_${safeIndex}_extras") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)
                                Text(
                                    text = if (activeSheet.textAnnotations.isEmpty()) {
                                        "Embedded Images & Charts"
                                    } else {
                                        "Embedded Images, Charts & Callouts"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PaperMutedInk
                                )
                                activeSheet.charts.forEach { chart ->
                                    SheetChartCard(chart = chart)
                                }
                                activeSheet.textAnnotations.forEach { note ->
                                    SheetAnnotationCard(text = note)
                                }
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
internal fun SheetChartCard(
    chart: SheetChart,
    modifier: Modifier = Modifier
) {
    val allVals = remember(chart) { chart.series.flatMap { it.values } }
    val maxVal = remember(allVals) { allVals.maxOfOrNull { abs(it) }?.takeIf { it > 0.0 } ?: 1.0 }
    val categories = remember(chart) {
        chart.series.firstOrNull()?.categories.orEmpty().take(12)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color.White,
        border = androidx.compose.foundation.BorderStroke(0.75.dp, PaperGridBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = chart.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PaperInk
                )
                Text(
                    text = chart.chartType.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = PaperMutedInk
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                chart.series.take(6).forEach { ser ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(ser.colorArgb ?: 0xFF2563EB.toInt()))
                        )
                        Text(
                            text = ser.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = PaperMutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            categories.forEachIndexed { catIdx, catLabel ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = catLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = PaperInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    chart.series.take(4).forEach { ser ->
                        val v = ser.values.getOrNull(catIdx) ?: 0.0
                        val frac = (abs(v) / maxVal).toFloat().coerceIn(0.02f, 1f)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color(0xFFF1F5F9))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(frac)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color(ser.colorArgb ?: 0xFF2563EB.toInt()))
                                )
                            }
                            Text(
                                text = if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v),
                                style = MaterialTheme.typography.labelSmall,
                                color = PaperMutedInk,
                                modifier = Modifier.widthIn(min = 42.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetAnnotationCard(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFFFEFCE8),
        border = androidx.compose.foundation.BorderStroke(0.75.dp, Color(0xFFFDE047)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = PaperInk,
            modifier = Modifier.padding(10.dp)
        )
    }
}

@Composable
private fun SheetBlockView(
    block: SheetRowBlock,
    sheet: SheetData,
    colWidths: List<Dp>,
    frozenColCount: Int,
    horizontalScroll: ScrollState,
    selectedCoord: Pair<Int, Int>?,
    matchSet: LongSet,
    activeMatchCoord: Pair<Int, Int>?,
    onCellClick: (Int, Int) -> Unit
) {
    if (!block.hasVerticalMerge) {
        if (sheet.rowHeightsDp[block.startRowIdx] == 0f) return
        SheetRowView(
            rowIdx = block.startRowIdx,
            row = block.rows.first(),
            sheet = sheet,
            colWidths = colWidths,
            frozenColCount = frozenColCount,
            horizontalScroll = horizontalScroll,
            selectedCoord = selectedCoord,
            matchSet = matchSet,
            activeMatchCoord = activeMatchCoord,
            onCellClick = onCellClick
        )
    } else {
        SheetMergedBlockView(
            block = block,
            sheet = sheet,
            colWidths = colWidths,
            frozenColCount = frozenColCount,
            horizontalScroll = horizontalScroll,
            selectedCoord = selectedCoord,
            matchSet = matchSet,
            activeMatchCoord = activeMatchCoord,
            onCellClick = onCellClick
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
    horizontalScroll: ScrollState,
    selectedCoord: Pair<Int, Int>?,
    matchSet: LongSet,
    activeMatchCoord: Pair<Int, Int>?,
    onCellClick: (Int, Int) -> Unit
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
                baseRowIdx = block.startRowIdx,
                rows = block.rows,
                startCol = 0,
                endColExclusive = frozenColCount,
                colWidths = colWidths,
                rowHeights = rowHeights,
                showGridLines = sheet.showGridLines,
                selectedCoord = selectedCoord,
                matchSet = matchSet,
                activeMatchCoord = activeMatchCoord,
                onCellClick = onCellClick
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
                    baseRowIdx = block.startRowIdx,
                    rows = block.rows,
                    startCol = frozenColCount,
                    endColExclusive = sheet.columnCount,
                    colWidths = colWidths,
                    rowHeights = rowHeights,
                    showGridLines = sheet.showGridLines,
                    selectedCoord = selectedCoord,
                    matchSet = matchSet,
                    activeMatchCoord = activeMatchCoord,
                    onCellClick = onCellClick
                )
            }
        }
    }
}

@Composable
private fun SheetMergeSegmentView(
    baseRowIdx: Int,
    rows: List<List<CellData>>,
    startCol: Int,
    endColExclusive: Int,
    colWidths: List<Dp>,
    rowHeights: List<Dp>,
    showGridLines: Boolean,
    selectedCoord: Pair<Int, Int>?,
    matchSet: LongSet,
    activeMatchCoord: Pair<Int, Int>?,
    onCellClick: (Int, Int) -> Unit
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
        val covered = MutableLongSet()
        val out = mutableListOf<Triple<Int, Int, CellData>>()
        val rowCount = rows.size
        for (r in 0 until rowCount) {
            val row = rows[r]
            for (c in startCol until endColExclusive) {
                if (covered.contains(packInts(r, c))) continue
                val cell = row.getOrNull(c)
                if (cell != null && !cell.isMergedShadow) {
                    val rSpan = cell.rowSpan.coerceIn(1, rowCount - r)
                    val cSpan = cell.colSpan.coerceIn(1, endColExclusive - c)
                    for (rOff in 0 until rSpan) {
                        for (cOff in 0 until cSpan) {
                            covered.add(packInts(r + rOff, c + cOff))
                        }
                    }
                    out.add(Triple(r, c, cell.copy(rowSpan = rSpan, colSpan = cSpan)))
                }
            }
        }
        covered to out
    }

    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(totalHeight)
    ) {
        for (r in rows.indices) {
            val row = rows[r]
            val topDp = rowOffsets[r]
            val hDp = rowHeights[r]
            for (c in startCol until endColExclusive) {
                if (coveredByAnchor.first.contains(packInts(r, c))) continue
                val relC = c - startCol
                val leftDp = colOffsets[relC]
                val wDp = colWidths[c]
                if (wDp <= 0.dp || hDp <= 0.dp) continue
                val cell = row.getOrNull(c)
                if (cell == null) {
                    Box(
                        modifier = Modifier
                            .offset(x = leftDp, y = topDp)
                            .width(wDp)
                            .height(hDp)
                            .then(if (showGridLines) Modifier.border(0.25.dp, PaperGridBorder) else Modifier)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .offset(x = leftDp, y = topDp)
                            .width(wDp)
                            .height(hDp)
                            .background(cell.style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground)
                            .then(if (showGridLines) Modifier.border(0.25.dp, PaperGridBorder.copy(alpha = 0.3f)) else Modifier)
                    )
                }
            }
        }

        coveredByAnchor.second.forEach { (r, c, cell) ->
            val relC = c - startCol
            val leftDp = colOffsets[relC]
            val topDp = rowOffsets[r]
            val cellW = colOffsets[relC + cell.colSpan] - leftDp
            val cellH = rowOffsets[r + cell.rowSpan] - topDp
            if (cellW <= 0.dp || cellH <= 0.dp) return@forEach
            val absRow = baseRowIdx + r
            SheetCellBox(
                cell = cell,
                showGridLines = showGridLines,
                isSelected = selectedCoord != null && selectedCoord.first == absRow && selectedCoord.second == c,
                isSearchMatch = packInts(absRow, c) in matchSet,
                isActiveMatch = activeMatchCoord != null && activeMatchCoord.first == absRow && activeMatchCoord.second == c,
                onClick = { onCellClick(absRow, c) },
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
    horizontalScroll: ScrollState,
    selectedCoord: Pair<Int, Int>?,
    matchSet: LongSet,
    activeMatchCoord: Pair<Int, Int>?,
    onCellClick: (Int, Int) -> Unit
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
                rowIdx = rowIdx,
                row = row,
                startCol = 0,
                endColExclusive = frozenColCount,
                colWidths = colWidths,
                showGridLines = sheet.showGridLines,
                selectedCoord = selectedCoord,
                matchSet = matchSet,
                activeMatchCoord = activeMatchCoord,
                onCellClick = onCellClick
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
                    rowIdx = rowIdx,
                    row = row,
                    startCol = frozenColCount,
                    endColExclusive = sheet.columnCount,
                    colWidths = colWidths,
                    showGridLines = sheet.showGridLines,
                    selectedCoord = selectedCoord,
                    matchSet = matchSet,
                    activeMatchCoord = activeMatchCoord,
                    onCellClick = onCellClick
                )
            }
        }
    }
}

@Composable
private fun SheetCellsSegment(
    rowIdx: Int,
    row: List<CellData>,
    startCol: Int,
    endColExclusive: Int,
    colWidths: List<Dp>,
    showGridLines: Boolean,
    selectedCoord: Pair<Int, Int>?,
    matchSet: LongSet,
    activeMatchCoord: Pair<Int, Int>?,
    onCellClick: (Int, Int) -> Unit
) {
    var cIdx = startCol
    while (cIdx < endColExclusive) {
        val cell = row.getOrNull(cIdx)
        if (cell == null) {
            if (colWidths[cIdx] > 0.dp) {
                Box(
                    modifier = Modifier
                        .width(colWidths[cIdx])
                        .fillMaxHeight()
                        .then(if (showGridLines) Modifier.border(0.25.dp, PaperGridBorder) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                )
            }
            cIdx++
            continue
        }

        if (cell.isMergedShadow) {
            if (colWidths[cIdx] > 0.dp) {
                Box(
                    modifier = Modifier
                        .width(colWidths[cIdx])
                        .fillMaxHeight()
                        .background(
                            cell.style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground
                        )
                        .then(if (showGridLines) Modifier.border(0.25.dp, PaperGridBorder.copy(alpha = 0.3f)) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                )
            }
            cIdx++
            continue
        }

        val span = cell.colSpan.coerceIn(1, endColExclusive - cIdx)
        var totalWidth = 0.dp
        for (offset in 0 until span) {
            totalWidth += colWidths[cIdx + offset]
        }

        if (totalWidth > 0.dp) {
            val capturedCol = cIdx
            SheetCellBox(
                cell = cell,
                showGridLines = showGridLines,
                isSelected = selectedCoord != null && selectedCoord.first == rowIdx && selectedCoord.second == capturedCol,
                isSearchMatch = packInts(rowIdx, capturedCol) in matchSet,
                isActiveMatch = activeMatchCoord != null && activeMatchCoord.first == rowIdx && activeMatchCoord.second == capturedCol,
                onClick = { onCellClick(rowIdx, capturedCol) },
                modifier = Modifier
                    .width(totalWidth)
                    .fillMaxHeight()
            )
        }
        cIdx += span
    }
}

@Composable
private fun SheetCellBox(
    cell: CellData,
    modifier: Modifier = Modifier,
    showGridLines: Boolean = true,
    isSelected: Boolean = false,
    isSearchMatch: Boolean = false,
    isActiveMatch: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val style = cell.style
    val baseBg = style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground
    val cellBg = when {
        isActiveMatch -> Color(0xFFFDE047).copy(alpha = 0.65f)
        isSearchMatch -> Color(0xFFFEF08A).copy(alpha = 0.55f)
        else -> baseBg
    }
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

    val decoration = remember(style.underline, style.strikethrough) {
        val parts = buildList {
            if (style.underline) add(TextDecoration.Underline)
            if (style.strikethrough) add(TextDecoration.LineThrough)
        }
        if (parts.isEmpty()) TextDecoration.None else TextDecoration.combine(parts)
    }

    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    val selMod = if (isSelected) Modifier.border(1.75.dp, PaperAccent) else Modifier
    val hasComment = !cell.comment.isNullOrBlank()

    Box(
        modifier = modifier
            .clipToBounds()
            .background(cellBg)
            .then(clickMod)
            .drawWithCache {
                val barFrac = style.dataBarFraction
                val barColor = if (barFrac != null && barFrac > 0f) {
                    Color(style.dataBarColorArgb ?: 0xFF3B82F6.toInt()).copy(alpha = 0.28f)
                } else {
                    Color.Transparent
                }
                val barWidth = if (barFrac != null && barFrac > 0f) {
                    (size.width - 4f) * barFrac.coerceIn(0f, 1f)
                } else {
                    0f
                }
                val barHeight = (size.height - 4f).coerceAtLeast(1f)

                val defaultGrid = if (showGridLines) PaperGridBorder.copy(alpha = 0.65f) else Color.Transparent
                val topC = style.borderTopArgb?.let { Color(it) } ?: defaultGrid
                val botC = style.borderBottomArgb?.let { Color(it) } ?: defaultGrid
                val leftC = style.borderLeftArgb?.let { Color(it) } ?: defaultGrid
                val rightC = style.borderRightArgb?.let { Color(it) } ?: defaultGrid
                val topW = if (style.borderTopArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val botW = if (style.borderBottomArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val leftW = if (style.borderLeftArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()
                val rightW = if (style.borderRightArgb != null) 1.5.dp.toPx() else 0.5.dp.toPx()

                val commentPath = if (hasComment) {
                    val tri = 7.dp.toPx()
                    Path().apply {
                        moveTo(size.width - tri, 0f)
                        lineTo(size.width, 0f)
                        lineTo(size.width, tri)
                        close()
                    }
                } else {
                    null
                }

                onDrawBehind {
                    if (barWidth > 0f) {
                        drawRect(
                            color = barColor,
                            topLeft = Offset(2f, 2f),
                            size = Size(barWidth, barHeight)
                        )
                    }
                    if (topC != Color.Transparent) drawLine(topC, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = topW)
                    if (botC != Color.Transparent) drawLine(botC, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = botW)
                    if (leftC != Color.Transparent) drawLine(leftC, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = leftW)
                    if (rightC != Color.Transparent) drawLine(rightC, Offset(size.width, 0f), Offset(size.width, size.height), strokeWidth = rightW)
                    commentPath?.let { drawPath(it, color = Color(0xFFD97706)) }
                }
            }
            .then(selMod)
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
                textDecoration = decoration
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
