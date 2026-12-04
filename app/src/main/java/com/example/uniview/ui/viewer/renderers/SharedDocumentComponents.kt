package com.example.uniview.ui.viewer.renderers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.collection.MutableLongSet
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.packInts
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.FillStyle
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.ui.components.GlassSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// True-to-source paper palette (preserved regardless of app Light/Dark mode)
internal val PaperBackground = Color(0xFFFFFFFF)
internal val PaperAltRow = Color(0xFFF8FAFC)
internal val PaperHeaderBg = Color(0xFFF1F5F9)
internal val PaperInk = Color(0xFF1A1C20)
internal val PaperMutedInk = Color(0xFF64748B)
internal val PaperGridBorder = Color(0xFFD1D5DB)
internal val PaperAccent = Color(0xFF3F51B5)

private const val DEFAULT_MAX_BITMAP_DIM_PX = 2048
private const val SYNC_DECODE_BYTE_THRESHOLD = 65_536

internal data class BitmapCacheKey(
    val contentHash: Int,
    val byteCount: Int,
    val maxDimPx: Int
)

internal object BitmapDecodeCache {
    private val maxCacheKb: Int = run {
        val maxMemKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt().coerceAtLeast(32 * 1024)
        (maxMemKb / 8).coerceIn(8 * 1024, 48 * 1024)
    }

    private val lru = object : LruCache<BitmapCacheKey, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: BitmapCacheKey, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    fun get(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        val key = BitmapCacheKey(bytes.contentHashCode(), bytes.size, maxDimPx)
        val cached = lru.get(key) ?: return null
        if (cached.isRecycled) {
            lru.remove(key)
            return null
        }
        return cached
    }

    fun put(bytes: ByteArray, maxDimPx: Int, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val key = BitmapCacheKey(bytes.contentHashCode(), bytes.size, maxDimPx)
        lru.put(key, bitmap)
    }

    fun clear() {
        lru.evictAll()
    }
}

internal fun decodeSampledBitmap(
    bytes: ByteArray,
    maxDimPx: Int = DEFAULT_MAX_BITMAP_DIM_PX
): Bitmap? {
    if (bytes.isEmpty()) return null
    val cappedMax = maxDimPx.coerceIn(64, DEFAULT_MAX_BITMAP_DIM_PX)
    BitmapDecodeCache.get(bytes, cappedMax)?.let { return it }

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    var sampleSize = 1
    val rawW = bounds.outWidth
    val rawH = bounds.outHeight
    if (rawW > 0 && rawH > 0) {
        while ((rawW / sampleSize) > cappedMax || (rawH / sampleSize) > cappedMax) {
            sampleSize *= 2
        }
    }
    val decoded = try {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: OutOfMemoryError) {
        runCatching {
            val fallbackOpts = BitmapFactory.Options().apply {
                inSampleSize = (sampleSize * 2).coerceAtLeast(2)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, fallbackOpts)
        }.getOrNull()
    } catch (_: Throwable) {
        null
    }

    if (decoded != null && !decoded.isRecycled) {
        BitmapDecodeCache.put(bytes, cappedMax, decoded)
    }
    return decoded
}

@Composable
internal fun rememberDecodedBitmap(
    bytes: ByteArray?,
    maxDimPx: Int = DEFAULT_MAX_BITMAP_DIM_PX
): Bitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    val cappedMax = maxDimPx.coerceIn(64, DEFAULT_MAX_BITMAP_DIM_PX)
    val cachedHit = remember(bytes, cappedMax) {
        BitmapDecodeCache.get(bytes, cappedMax)
    }
    if (cachedHit != null && !cachedHit.isRecycled) {
        return cachedHit
    }

    val decodeSynchronously = remember(bytes) {
        bytes.size <= SYNC_DECODE_BYTE_THRESHOLD ||
            Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
    }
    if (decodeSynchronously) {
        return remember(bytes, cappedMax) {
            decodeSampledBitmap(bytes, cappedMax)
        }
    }

    val decoded by produceState<Bitmap?>(initialValue = null, bytes, cappedMax) {
        value = withContext(Dispatchers.IO) {
            decodeSampledBitmap(bytes, cappedMax)
        }
    }
    return decoded
}

internal fun buildFillBrush(fill: FillStyle, size: Size): Brush? {
    if (fill.gradientStops.isEmpty() || size.width <= 0f || size.height <= 0f) return null
    val sorted = fill.gradientStops.sortedBy { it.position }
    val stops = if (sorted.size == 1) {
        val c = Color(sorted.first().colorArgb)
        arrayOf(0f to c, 1f to c)
    } else {
        sorted.map { it.position.coerceIn(0f, 1f) to Color(it.colorArgb) }.toTypedArray()
    }
    val rad = fill.gradientAngleDeg * PI / 180.0
    val dx = cos(rad).toFloat()
    val dy = sin(rad).toFloat()
    val cx = size.width / 2f
    val cy = size.height / 2f
    val hx = size.width / 2f
    val hy = size.height / 2f
    return Brush.linearGradient(
        colorStops = stops,
        start = Offset(cx - dx * hx, cy - dy * hy),
        end = Offset(cx + dx * hx, cy + dy * hy)
    )
}

@Composable
internal fun FillStyleBackground(
    fill: FillStyle?,
    fallbackColor: Color,
    modifier: Modifier = Modifier
) {
    if (fill == null) {
        if (fallbackColor != Color.Transparent) {
            Box(modifier = modifier.background(fallbackColor))
        }
        return
    }
    val baseColor = fill.solidColorArgb?.let { Color(it) } ?: fallbackColor
    val bgBitmap = rememberDecodedBitmap(bytes = fill.imageBytes, maxDimPx = 1600)
    Box(
        modifier = modifier
            .then(if (baseColor != Color.Transparent) Modifier.background(baseColor) else Modifier)
            .then(
                if (fill.gradientStops.isNotEmpty()) {
                    Modifier.drawWithCache {
                        val brush = buildFillBrush(fill, size)
                        onDrawBehind {
                            brush?.let { drawRect(brush = it) }
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        if (bgBitmap != null && !bgBitmap.isRecycled) {
            Image(
                bitmap = bgBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = if (fill.imageFitCenter) ContentScale.Fit else ContentScale.Crop,
                alpha = fill.imageAlpha.coerceIn(0f, 1f),
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

@Composable
internal fun EmptyRenderedDocumentMessage(
    message: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        GlassSurface(shape = RoundedCornerShape(16.dp)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp)
            )
        }
    }
}

@Composable
internal fun EmbeddedByteImage(
    bytes: ByteArray,
    align: DocTextAlign,
    modifier: Modifier = Modifier,
    widthPt: Float? = null,
    heightPt: Float? = null
) {
    val bitmap = rememberDecodedBitmap(bytes = bytes, maxDimPx = 1440) ?: return
    if (bitmap.isRecycled) return

    val alignment = when (align) {
        DocTextAlign.CENTER -> Alignment.Center
        DocTextAlign.END -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }

    val aspect = remember(bitmap, widthPt, heightPt) {
        if (widthPt != null && heightPt != null && widthPt > 0f && heightPt > 0f) {
            (widthPt / heightPt).coerceIn(0.15f, 8f)
        } else if (bitmap.width > 0 && bitmap.height > 0) {
            (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.15f, 8f)
        } else {
            1f
        }
    }

    val targetMaxDp = remember(bitmap, widthPt) {
        if (widthPt != null && widthPt > 0f) {
            widthPt.coerceIn(24f, 560f).dp
        } else {
            (bitmap.width / 2f).coerceIn(48f, 560f).dp
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = alignment
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Embedded document image",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = targetMaxDp)
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

private data class PositionedTableCell(
    val rowIdx: Int,
    val colIdx: Int,
    val rowSpan: Int,
    val colSpan: Int,
    val cell: DocTableCell,
    val resolvedBg: Color,
    val fallbackCellInk: Color
)

private data class TableCellDrawSpec(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val bg: Color,
    val borderTopArgb: Int?,
    val borderBottomArgb: Int?,
    val borderLeftArgb: Int?,
    val borderRightArgb: Int?
)

private class TableCellDrawCache {
    val rects = mutableListOf<TableCellDrawSpec>()
}

@Composable
internal fun EmbeddedRichTableCard(
    rows: List<DocTableRow>,
    modifier: Modifier = Modifier,
    columnWidthsPt: List<Float> = emptyList(),
    fontScale: Float = 1f,
    fitToContainerWidth: Boolean = false
) {
    if (rows.isEmpty()) return

    val hasAnyBorders = remember(rows) {
        rows.any { row ->
            row.cells.any { c ->
                c.borderTopArgb != null || c.borderBottomArgb != null ||
                    c.borderLeftArgb != null || c.borderRightArgb != null ||
                    c.borderColorArgb != null
            }
        }
    }

    val positionedCells = remember(rows, hasAnyBorders) {
        val occupied = MutableLongSet()
        val out = mutableListOf<PositionedTableCell>()
        val rowCount = rows.size
        rows.forEachIndexed { rowIdx, row ->
            var colCursor = 0
            row.cells.forEach { cell ->
                val cSpan = cell.colSpan.coerceAtLeast(1)
                if (cell.verticalMergeContinue) {
                    colCursor += cSpan
                } else {
                    while (occupied.contains(packInts(rowIdx, colCursor))) {
                        colCursor++
                    }
                    val rSpan = cell.rowSpan.coerceIn(1, (rowCount - rowIdx).coerceAtLeast(1))
                    for (rOff in 0 until rSpan) {
                        for (cOff in 0 until cSpan) {
                            occupied.add(packInts(rowIdx + rOff, colCursor + cOff))
                        }
                    }
                    val cellBg = cell.backgroundColorArgb?.let { Color(it) }
                        ?: if (hasAnyBorders && rowIdx == 0 && rowCount > 1) PaperHeaderBg else Color.Transparent
                    val fallbackInk = cell.backgroundColorArgb?.let { contrastingTextColor(it) } ?: PaperInk
                    out.add(
                        PositionedTableCell(
                            rowIdx = rowIdx,
                            colIdx = colCursor,
                            rowSpan = rSpan,
                            colSpan = cSpan,
                            cell = cell,
                            resolvedBg = cellBg,
                            fallbackCellInk = fallbackInk
                        )
                    )
                    colCursor += cSpan
                }
            }
        }
        out
    }
    if (positionedCells.isEmpty()) return

    val maxCols = remember(rows, positionedCells) {
        maxOf(
            rows.maxOf { row -> row.cells.sumOf { it.colSpan.coerceAtLeast(1) } },
            positionedCells.maxOf { it.colIdx + it.colSpan }
        ).coerceAtLeast(1)
    }

    val desiredColWidths = remember(columnWidthsPt, maxCols, fontScale) {
        List(maxCols) { idx ->
            val raw = columnWidthsPt.getOrNull(idx)
            if (raw != null && raw > 0f) {
                (raw * fontScale).coerceIn(36f, 480f)
            } else {
                (140f * fontScale).coerceIn(48f, 220f)
            }
        }
    }
    val totalDesired = desiredColWidths.sum().coerceAtLeast(1f)
    val useWeightedFit = fitToContainerWidth || (maxCols <= 6 && totalDesired <= 620f)

    val outerModifier = if (hasAnyBorders) {
        modifier
            .fillMaxWidth()
            .border(0.75.dp, PaperGridBorder, RoundedCornerShape(4.dp))
            .clip(RoundedCornerShape(4.dp))
    } else {
        modifier.fillMaxWidth()
    }
    val scrollModifier = if (useWeightedFit) {
        Modifier
    } else {
        Modifier.horizontalScroll(rememberScrollState())
    }

    val cellPadH = (8f * fontScale).coerceIn(3f, 12f).dp
    val cellPadV = (6f * fontScale).coerceIn(2f, 10f).dp
    val baseFontSize = (13f * fontScale).coerceIn(6.5f, 18f).sp
    val baseLineHeight = (17f * fontScale).coerceIn(9f, 24f).sp
    val drawCache = remember { TableCellDrawCache() }
    val density = LocalDensity.current

    Box(modifier = outerModifier.then(scrollModifier)) {
        Layout(
            modifier = Modifier
                .then(if (useWeightedFit) Modifier.fillMaxWidth() else Modifier)
                .drawBehind {
                    val stroke = 0.75.dp.toPx()
                    drawCache.rects.forEach { spec ->
                        if (spec.bg != Color.Transparent) {
                            drawRect(
                                color = spec.bg,
                                topLeft = Offset(spec.left, spec.top),
                                size = Size(spec.width, spec.height)
                            )
                        }
                        val right = spec.left + spec.width
                        val bottom = spec.top + spec.height
                        spec.borderTopArgb?.let {
                            drawLine(
                                color = Color(it),
                                start = Offset(spec.left, spec.top),
                                end = Offset(right, spec.top),
                                strokeWidth = stroke
                            )
                        }
                        spec.borderBottomArgb?.let {
                            drawLine(
                                color = Color(it),
                                start = Offset(spec.left, bottom),
                                end = Offset(right, bottom),
                                strokeWidth = stroke
                            )
                        }
                        spec.borderLeftArgb?.let {
                            drawLine(
                                color = Color(it),
                                start = Offset(spec.left, spec.top),
                                end = Offset(spec.left, bottom),
                                strokeWidth = stroke
                            )
                        }
                        spec.borderRightArgb?.let {
                            drawLine(
                                color = Color(it),
                                start = Offset(right, spec.top),
                                end = Offset(right, bottom),
                                strokeWidth = stroke
                            )
                        }
                    }
                },
            content = {
                positionedCells.forEach { entry ->
                    val cell = entry.cell
                    Column(
                        modifier = Modifier.padding(horizontal = cellPadH, vertical = cellPadV),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        cell.blocks.forEach { b ->
                            when (b) {
                                is WordBlock.Paragraph -> {
                                    val annotated = remember(b.spans, fontScale) {
                                        buildRichAnnotatedString(b.spans, fontScale = fontScale)
                                    }
                                    Text(
                                        text = annotated,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = baseFontSize,
                                            lineHeight = baseLineHeight
                                        ),
                                        color = entry.fallbackCellInk,
                                        textAlign = mapComposeTextAlign(b.align),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                is WordBlock.Heading -> {
                                    val annotated = remember(b.spans, fontScale) {
                                        buildRichAnnotatedString(b.spans, fontScale = fontScale)
                                    }
                                    Text(
                                        text = annotated,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = baseFontSize,
                                            lineHeight = baseLineHeight
                                        ),
                                        color = entry.fallbackCellInk,
                                        textAlign = mapComposeTextAlign(b.align),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                is WordBlock.ImageBlock -> {
                                    EmbeddedByteImage(
                                        bytes = b.bytes,
                                        align = b.align,
                                        widthPt = b.widthPt,
                                        heightPt = b.heightPt
                                    )
                                }
                                is WordBlock.Table -> {
                                    EmbeddedRichTableCard(
                                        rows = b.rows,
                                        columnWidthsPt = b.columnWidthsPt,
                                        fontScale = fontScale,
                                        fitToContainerWidth = true
                                    )
                                }
                                is WordBlock.HorizontalRule -> {
                                    HorizontalDivider(thickness = 0.75.dp, color = PaperGridBorder)
                                }
                            }
                        }
                    }
                }
            }
        ) { measurables, constraints ->
            val colWidthsPx = if (useWeightedFit && constraints.hasBoundedWidth) {
                val totalW = constraints.maxWidth.coerceAtLeast(1)
                val sumDesired = desiredColWidths.sum().coerceAtLeast(1f)
                var allocated = 0
                IntArray(maxCols) { idx ->
                    if (idx == maxCols - 1) {
                        (totalW - allocated).coerceAtLeast(1)
                    } else {
                        val w = ((desiredColWidths[idx] / sumDesired) * totalW).roundToInt().coerceAtLeast(1)
                        allocated += w
                        w
                    }
                }
            } else {
                IntArray(maxCols) { idx ->
                    with(density) { desiredColWidths[idx].dp.roundToPx().coerceAtLeast(1) }
                }
            }
            val tableWidthPx = colWidthsPx.sum().coerceAtLeast(1)
            val colStartX = IntArray(maxCols + 1)
            for (c in 0 until maxCols) {
                colStartX[c + 1] = colStartX[c] + colWidthsPx[c]
            }

            val placeables = measurables.mapIndexed { idx, measurable ->
                val p = positionedCells[idx]
                val endCol = (p.colIdx + p.colSpan).coerceAtMost(maxCols)
                val cellW = (colStartX[endCol] - colStartX[p.colIdx]).coerceAtLeast(1)
                measurable.measure(Constraints(minWidth = cellW, maxWidth = cellW))
            }

            val rowCount = rows.size
            val rowHeightsPx = IntArray(rowCount)
            positionedCells.forEachIndexed { idx, p ->
                if (p.rowSpan == 1) {
                    rowHeightsPx[p.rowIdx] = maxOf(rowHeightsPx[p.rowIdx], placeables[idx].height)
                }
            }
            positionedCells.forEachIndexed { idx, p ->
                if (p.rowSpan > 1) {
                    val lastRow = (p.rowIdx + p.rowSpan - 1).coerceAtMost(rowCount - 1)
                    var spanHeight = 0
                    for (r in p.rowIdx..lastRow) spanHeight += rowHeightsPx[r]
                    val needed = placeables[idx].height
                    if (needed > spanHeight) {
                        rowHeightsPx[lastRow] += (needed - spanHeight)
                    }
                }
            }

            val rowTopY = IntArray(rowCount + 1)
            for (r in 0 until rowCount) {
                rowTopY[r + 1] = rowTopY[r] + rowHeightsPx[r]
            }
            val tableHeightPx = rowTopY[rowCount].coerceAtLeast(1)

            drawCache.rects.clear()
            positionedCells.forEach { p ->
                val endCol = (p.colIdx + p.colSpan).coerceAtMost(maxCols)
                val endRow = (p.rowIdx + p.rowSpan).coerceAtMost(rowCount)
                val cellLeft = colStartX[p.colIdx].toFloat()
                val cellWidth = (colStartX[endCol] - colStartX[p.colIdx]).toFloat()
                val cellTop = rowTopY[p.rowIdx].toFloat()
                val cellHeight = (rowTopY[endRow] - rowTopY[p.rowIdx]).toFloat()
                drawCache.rects.add(
                    TableCellDrawSpec(
                        left = cellLeft,
                        top = cellTop,
                        width = cellWidth,
                        height = cellHeight,
                        bg = p.resolvedBg,
                        borderTopArgb = p.cell.borderTopArgb,
                        borderBottomArgb = p.cell.borderBottomArgb,
                        borderLeftArgb = p.cell.borderLeftArgb,
                        borderRightArgb = p.cell.borderRightArgb
                    )
                )
            }

            layout(tableWidthPx, tableHeightPx) {
                positionedCells.forEachIndexed { idx, p ->
                    val endRow = (p.rowIdx + p.rowSpan).coerceAtMost(rowCount)
                    val cellX = colStartX[p.colIdx]
                    val cellTop = rowTopY[p.rowIdx]
                    val cellHeight = rowTopY[endRow] - cellTop
                    val placeable = placeables[idx]
                    val alignedY = when (p.cell.verticalAlign) {
                        SlideVerticalAlign.TOP -> cellTop
                        SlideVerticalAlign.CENTER -> cellTop + ((cellHeight - placeable.height) / 2).coerceAtLeast(0)
                        SlideVerticalAlign.BOTTOM -> cellTop + (cellHeight - placeable.height).coerceAtLeast(0)
                    }
                    placeable.placeRelative(x = cellX, y = alignedY)
                }
            }
        }
    }
}

internal fun buildRichAnnotatedString(
    spans: List<RichTextSpan>,
    fontScale: Float = 1f,
    minFontSizeSp: Float = 6f
): AnnotatedString {
    return buildAnnotatedString {
        spans.forEach { span ->
            val start = length
            append(span.text)
            val end = length
            val decoration = when {
                span.underline && span.strikethrough ->
                    TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                span.underline -> TextDecoration.Underline
                span.strikethrough -> TextDecoration.LineThrough
                else -> null
            }
            val fontFamily = when (span.fontFamily) {
                DocFontFamily.SERIF -> FontFamily.Serif
                DocFontFamily.SANS_SERIF -> FontFamily.SansSerif
                DocFontFamily.MONOSPACE -> FontFamily.Monospace
                DocFontFamily.DEFAULT -> null
            }
            val resolvedFontSize = when {
                span.superscript || span.subscript -> {
                    val base = (span.fontSizeSp ?: 15f) * fontScale
                    (base * 0.72f).coerceIn(minFontSizeSp, 52f).sp
                }
                span.fontSizeSp != null -> (span.fontSizeSp * fontScale).coerceIn(minFontSizeSp, 72f).sp
                else -> TextUnit.Unspecified
            }
            val baselineShift = when {
                span.superscript -> BaselineShift.Superscript
                span.subscript -> BaselineShift.Subscript
                else -> null
            }
            addStyle(
                style = SpanStyle(
                    fontWeight = if (span.bold) FontWeight.Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    textDecoration = decoration,
                    fontSize = resolvedFontSize,
                    baselineShift = baselineShift,
                    color = span.textColorArgb?.let { Color(it) } ?: Color.Unspecified,
                    background = span.highlightColorArgb?.let { Color(it) } ?: Color.Unspecified,
                    fontFamily = fontFamily
                ),
                start = start,
                end = end
            )
        }
    }
}

internal fun contrastingTextColor(backgroundArgb: Int): Color {
    val r = android.graphics.Color.red(backgroundArgb) / 255f
    val g = android.graphics.Color.green(backgroundArgb) / 255f
    val b = android.graphics.Color.blue(backgroundArgb) / 255f
    val luminance = 0.2126f * r + 0.7152f * g + 0.0722f * b
    return if (luminance < 0.45f) Color.White else PaperInk
}

internal fun mapComposeTextAlign(align: DocTextAlign): TextAlign {
    return when (align) {
        DocTextAlign.START -> TextAlign.Start
        DocTextAlign.CENTER -> TextAlign.Center
        DocTextAlign.END -> TextAlign.End
        DocTextAlign.JUSTIFY -> TextAlign.Justify
    }
}

internal fun computeColumnWidths(
    columnCount: Int,
    headers: List<String>,
    sampleRows: List<List<String>>
): List<Dp> {
    return List(columnCount) { cIdx ->
        var maxChars = headers.getOrElse(cIdx) { "" }.length
        for (row in sampleRows) {
            val len = row.getOrElse(cIdx) { "" }.length
            if (len > maxChars) maxChars = len
        }
        val estimatedDp = (maxChars * 8 + 28).coerceIn(104, 260)
        estimatedDp.dp
    }
}
