package com.example.uniview.ui.viewer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.model.XpsElement
import com.example.uniview.model.XpsPageData
import com.example.uniview.parser.PdfSessionManager
import com.example.uniview.ui.components.GlassSurface
import com.example.uniview.ui.components.glassContainerColor
import com.example.uniview.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

// True-to-source paper palette (preserved regardless of app Light/Dark mode)
private val PaperBackground = Color(0xFFFFFFFF)
private val PaperAltRow = Color(0xFFF8FAFC)
private val PaperHeaderBg = Color(0xFFF1F5F9)
private val PaperInk = Color(0xFF1A1C20)
private val PaperMutedInk = Color(0xFF64748B)
private val PaperGridBorder = Color(0xFFD1D5DB)
private val PaperAccent = Color(0xFF3F51B5)

// region Pinch-to-Zoom & Pan Wrapper

@Composable
private fun ZoomableDocumentViewport(
    modifier: Modifier = Modifier,
    minScale: Float = 1f,
    maxScale: Float = 4f,
    onScaleChanged: (Float) -> Unit = {},
    overlayContent: @Composable BoxScope.(scale: Float) -> Unit = {},
    content: @Composable () -> Unit,
) {
    var scale by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(scale) {
        onScaleChanged(scale)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val viewportWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val viewportHeightPx = with(LocalDensity.current) { maxHeight.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.15f) {
                                scale = 1f
                                panX = 0f
                                panY = 0f
                            } else {
                                scale = 2.1f
                            }
                        }
                    )
                }
                .pointerInput(viewportWidthPx, viewportHeightPx) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var zoomGesture = false
                        do {
                            val event = awaitPointerEvent()
                            val pointerCount = event.changes.count { it.pressed }
                            if (pointerCount >= 2) {
                                zoomGesture = true
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val newScale = (scale * zoomChange).coerceIn(minScale, maxScale)
                                scale = newScale
                                if (newScale > 1.01f) {
                                    val maxPanX = (viewportWidthPx * (newScale - 1f)) / 2f
                                    val maxPanY = (viewportHeightPx * (newScale - 1f)) / 2f
                                    panX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                    panY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                } else {
                                    panX = 0f
                                    panY = 0f
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (pointerCount == 1 && scale > 1.05f && !zoomGesture) {
                                val panChange = event.calculatePan()
                                if (abs(panChange.x) > 0.5f || abs(panChange.y) > 0.5f) {
                                    val maxPanX = (viewportWidthPx * (scale - 1f)) / 2f
                                    val maxPanY = (viewportHeightPx * (scale - 1f)) / 2f
                                    val nextX = (panX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                    val nextY = (panY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                    val changed = nextX != panX || nextY != panY
                                    panX = nextX
                                    panY = nextY
                                    if (changed) {
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = panX
                        translationY = panY
                    }
            ) {
                content()
            }
            overlayContent(scale)
        }
    }
}

// endregion

// region PDF Renderer View

@Composable
fun PdfDocumentView(
    pageCount: Int,
    pdfSession: PdfSessionManager,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (pageCount <= 0) {
        EmptyRenderedDocumentMessage("This PDF contains no pages.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    var currentScale by remember { mutableFloatStateOf(1f) }

    val currentPageNumber by remember {
        derivedStateOf {
            (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount)
        }
    }

    val renderZoomMultiplier = when {
        currentScale >= 2.5f -> 2.5f
        currentScale >= 1.5f -> 1.75f
        else -> 1.35f
    }

    val paneMaxWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp

    ZoomableDocumentViewport(
        modifier = modifier,
        onScaleChanged = { currentScale = it },
        overlayContent = { scale ->
            GlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = contentPadding.calculateBottomPadding() + 16.dp),
                shape = RoundedCornerShape(24.dp),
                elevated = true
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Page $currentPageNumber of $pageCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (scale > 1.05f) {
                        Text(
                            text = "${(scale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val listWidthModifier = if (paneMaxWidth != Dp.Unspecified) {
                Modifier.widthIn(max = paneMaxWidth).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            }

            LazyColumn(
                state = listState,
                modifier = listWidthModifier,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = contentPadding.calculateTopPadding() + 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 72.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(count = pageCount, key = { it }) { pageIndex ->
                    PdfPageCard(
                        pageIndex = pageIndex,
                        pdfSession = pdfSession,
                        zoomMultiplier = renderZoomMultiplier
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    pageIndex: Int,
    pdfSession: PdfSessionManager,
    zoomMultiplier: Float
) {
    var aspectRatio by remember(pageIndex) { mutableFloatStateOf(0.707f) }
    var bitmap by remember(pageIndex, zoomMultiplier) { mutableStateOf<Bitmap?>(null) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(8.dp))
            .background(PaperBackground)
            .border(
                width = 0.5.dp,
                color = PaperGridBorder,
                shape = RoundedCornerShape(8.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        val targetWidthPx = with(LocalDensity.current) {
            (maxWidth.toPx() * zoomMultiplier).roundToInt()
        }

        LaunchedEffect(pageIndex, targetWidthPx) {
            aspectRatio = pdfSession.getPageAspectRatio(pageIndex)
            bitmap = pdfSession.renderPage(pageIndex, targetWidthPx)
        }

        val currentBitmap = bitmap
        if (currentBitmap != null && !currentBitmap.isRecycled) {
            Image(
                bitmap = currentBitmap.asImageBitmap(),
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = PaperAccent
            )
        }
    }
}

// endregion

// region Word / RTF / ODT / Markdown View (True-to-Source Paper Surface)

@Composable
fun WordDocumentView(
    document: RenderedDocument.Word,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.isEmpty) {
        EmptyRenderedDocumentMessage("This document has no readable content.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    val maxPaneWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp
    val paperBg = document.pageBackgroundColorArgb?.let { Color(it) } ?: PaperBackground

    ZoomableDocumentViewport(modifier = modifier) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val widthMod = if (maxPaneWidth != Dp.Unspecified) {
                Modifier.widthIn(max = maxPaneWidth).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            }

            LazyColumn(
                state = listState,
                modifier = widthMod,
                contentPadding = PaddingValues(
                    start = if (widthSizeClass == WindowWidthSizeClass.Compact) 10.dp else 24.dp,
                    end = if (widthSizeClass == WindowWidthSizeClass.Compact) 10.dp else 24.dp,
                    top = contentPadding.calculateTopPadding() + 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 32.dp
                )
            ) {
                item(key = "paper_sheet_container") {
                    Surface(
                        color = paperBg,
                        shape = RoundedCornerShape(10.dp),
                        shadowElevation = 2.dp,
                        border = androidx.compose.foundation.BorderStroke(0.5.dp, PaperGridBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (widthSizeClass == WindowWidthSizeClass.Compact) 18.dp else 36.dp,
                                    vertical = 24.dp
                                ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            document.blocks.forEach { block ->
                                WordBlockItem(block = block)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WordBlockItem(block: WordBlock) {
    when (block) {
        is WordBlock.Heading -> {
            val baseSize = when (block.level) {
                1 -> 24.sp
                2 -> 20.sp
                3 -> 17.sp
                else -> 15.sp
            }
            val bgMod = block.backgroundColorArgb?.let {
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(it))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            } ?: Modifier
            val fallbackInk = block.backgroundColorArgb?.let { contrastingTextColor(it) } ?: PaperInk
            Text(
                text = buildRichAnnotatedString(block.spans),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = baseSize,
                    lineHeight = baseSize * 1.3f,
                    fontWeight = FontWeight.Bold
                ),
                color = fallbackInk,
                textAlign = mapComposeTextAlign(block.align),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = block.spacingBeforeDp.dp, bottom = block.spacingAfterDp.dp)
                    .then(bgMod)
            )
        }

        is WordBlock.Paragraph -> {
            val bgMod = block.backgroundColorArgb?.let {
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(it))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            } ?: Modifier

            val borderMod = block.leftBorderColorArgb?.let { colorArgb ->
                Modifier.drawBehind {
                    drawRect(
                        color = Color(colorArgb),
                        topLeft = Offset.Zero,
                        size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)
                    )
                }.padding(start = 12.dp)
            } ?: Modifier

            val scrollMod = if (block.isCodeBlock) {
                Modifier.horizontalScroll(rememberScrollState())
            } else {
                Modifier
            }
            val fallbackInk = block.backgroundColorArgb?.let { contrastingTextColor(it) } ?: PaperInk

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = (block.indentLevel * 18).dp,
                        top = block.spacingBeforeDp.dp,
                        bottom = block.spacingAfterDp.dp
                    )
                    .then(bgMod)
                    .then(borderMod)
                    .then(scrollMod)
            ) {
                if (block.listMarker != null) {
                    Text(
                        text = block.listMarker,
                        style = MaterialTheme.typography.bodyLarge,
                        color = fallbackInk,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .widthIn(min = 24.dp)
                            .padding(end = 6.dp)
                    )
                }
                Text(
                    text = buildRichAnnotatedString(block.spans),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        fontFamily = if (block.isCodeBlock) FontFamily.Monospace else FontFamily.Default
                    ),
                    color = fallbackInk,
                    textAlign = mapComposeTextAlign(block.align),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        is WordBlock.ImageBlock -> {
            EmbeddedByteImage(
                bytes = block.bytes,
                align = block.align,
                widthPt = block.widthPt,
                heightPt = block.heightPt,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }

        is WordBlock.Table -> {
            EmbeddedRichTableCard(
                rows = block.rows,
                columnWidthsPt = block.columnWidthsPt,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        }

        is WordBlock.HorizontalRule -> {
            HorizontalDivider(
                thickness = 1.dp,
                color = PaperGridBorder,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun EmbeddedByteImage(
    bytes: ByteArray,
    align: DocTextAlign,
    modifier: Modifier = Modifier,
    widthPt: Float? = null,
    heightPt: Float? = null
) {
    val bitmap = remember(bytes) {
        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
    } ?: return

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

@Composable
private fun EmbeddedRichTableCard(
    rows: List<DocTableRow>,
    modifier: Modifier = Modifier,
    columnWidthsPt: List<Float> = emptyList(),
    fontScale: Float = 1f,
    fitToContainerWidth: Boolean = false
) {
    if (rows.isEmpty()) return
    val maxCols = rows.maxOf { row -> row.cells.sumOf { it.colSpan } }.coerceAtLeast(1)
    val hasAnyBorders = remember(rows) {
        rows.any { row ->
            row.cells.any { c ->
                c.borderTopArgb != null || c.borderBottomArgb != null ||
                    c.borderLeftArgb != null || c.borderRightArgb != null ||
                    c.borderColorArgb != null
            }
        }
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
    val useWeightedFit = fitToContainerWidth || (maxCols <= 5 && totalDesired <= 520f)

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

    Column(
        modifier = outerModifier.then(scrollModifier)
    ) {
        rows.forEachIndexed { rowIdx, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
            ) {
                var colCursor = 0
                row.cells.forEach { cell ->
                    val span = cell.colSpan.coerceAtLeast(1)
                    var spanDesired = 0f
                    for (offset in 0 until span) {
                        spanDesired += desiredColWidths.getOrElse(colCursor + offset) { 120f * fontScale }
                    }
                    colCursor += span

                    val cellBg = cell.backgroundColorArgb?.let { Color(it) }
                        ?: if (hasAnyBorders && rowIdx == 0 && rows.size > 1) PaperHeaderBg else Color.Transparent
                    val fallbackCellInk = cell.backgroundColorArgb?.let { contrastingTextColor(it) } ?: PaperInk

                    val topBorderColor = cell.borderTopArgb
                    val bottomBorderColor = cell.borderBottomArgb
                    val leftBorderColor = cell.borderLeftArgb
                    val rightBorderColor = cell.borderRightArgb

                    val widthMod = if (useWeightedFit) {
                        Modifier.weight(spanDesired.coerceAtLeast(1f))
                    } else {
                        Modifier.width(spanDesired.dp)
                    }

                    Column(
                        modifier = widthMod
                            .fillMaxHeight()
                            .background(cellBg)
                            .drawBehind {
                                val stroke = 0.75.dp.toPx()
                                topBorderColor?.let {
                                    drawLine(
                                        color = Color(it),
                                        start = Offset(0f, 0f),
                                        end = Offset(size.width, 0f),
                                        strokeWidth = stroke
                                    )
                                }
                                bottomBorderColor?.let {
                                    drawLine(
                                        color = Color(it),
                                        start = Offset(0f, size.height),
                                        end = Offset(size.width, size.height),
                                        strokeWidth = stroke
                                    )
                                }
                                leftBorderColor?.let {
                                    drawLine(
                                        color = Color(it),
                                        start = Offset(0f, 0f),
                                        end = Offset(0f, size.height),
                                        strokeWidth = stroke
                                    )
                                }
                                rightBorderColor?.let {
                                    drawLine(
                                        color = Color(it),
                                        start = Offset(size.width, 0f),
                                        end = Offset(size.width, size.height),
                                        strokeWidth = stroke
                                    )
                                }
                            }
                            .padding(horizontal = cellPadH, vertical = cellPadV),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        cell.blocks.forEach { b ->
                            when (b) {
                                is WordBlock.Paragraph -> {
                                    Text(
                                        text = buildRichAnnotatedString(b.spans, fontScale = fontScale),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = baseFontSize,
                                            lineHeight = baseLineHeight
                                        ),
                                        color = fallbackCellInk,
                                        textAlign = mapComposeTextAlign(b.align),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                is WordBlock.Heading -> {
                                    Text(
                                        text = buildRichAnnotatedString(b.spans, fontScale = fontScale),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = baseFontSize,
                                            lineHeight = baseLineHeight
                                        ),
                                        color = fallbackCellInk,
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
                if (colCursor < maxCols) {
                    for (missingIdx in colCursor until maxCols) {
                        val missingDesired = desiredColWidths.getOrElse(missingIdx) { 120f * fontScale }
                        val missingMod = if (useWeightedFit) {
                            Modifier.weight(missingDesired.coerceAtLeast(1f))
                        } else {
                            Modifier.width(missingDesired.dp)
                        }
                        Box(
                            modifier = missingMod.fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

// endregion

// region CSV / TSV Viewer (Faithful Paper Surface + Sticky Header + Zoom)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CsvDocumentView(
    document: RenderedDocument.Csv,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.headers.isEmpty() && document.rows.isEmpty()) {
        EmptyRenderedDocumentMessage("This delimited file is empty.", modifier.padding(contentPadding))
        return
    }

    val colWidths = remember(document) {
        computeColumnWidths(
            columnCount = document.columnCount,
            headers = document.headers,
            sampleRows = document.rows.take(40)
        )
    }

    val horizontalScroll = rememberScrollState()
    val listState = rememberLazyListState()

    ZoomableDocumentViewport(modifier = modifier.background(PaperBackground)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding())
                .horizontalScroll(horizontalScroll),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)
        ) {
            if (document.headers.isNotEmpty()) {
                stickyHeader(key = "csv_header") {
                    Column(modifier = Modifier.background(PaperHeaderBg)) {
                        Row {
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .border(0.5.dp, PaperGridBorder)
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Text(
                                    text = "#",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PaperMutedInk
                                )
                            }
                            document.headers.forEachIndexed { idx, header ->
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[idx])
                                        .border(0.5.dp, PaperGridBorder)
                                        .padding(horizontal = 10.dp, vertical = 12.dp)
                                ) {
                                    Text(
                                        text = header.ifBlank { "Column ${idx + 1}" },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = PaperInk,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)
                    }
                }
            }

            itemsIndexed(document.rows) { rowIdx, row ->
                val rowBg = if (rowIdx % 2 == 0) PaperBackground else PaperAltRow
                Row(modifier = Modifier.background(rowBg)) {
                    Box(
                        modifier = Modifier
                            .width(52.dp)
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
                    for (cIdx in 0 until document.columnCount) {
                        val cellValue = row.getOrElse(cIdx) { "" }
                        Box(
                            modifier = Modifier
                                .width(colWidths[cIdx])
                                .border(0.25.dp, PaperGridBorder)
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = cellValue,
                                style = MaterialTheme.typography.bodyMedium,
                                color = PaperInk
                            )
                        }
                    }
                }
            }
        }
    }
}

// endregion

// region Spreadsheet Viewer (.xls / .xlsx / .xlsm / .ods)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpreadsheetDocumentView(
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
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(horizontalScroll),
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)
                ) {
                    stickyHeader(key = "sheet_${safeIndex}_header") {
                        Column(modifier = Modifier.background(PaperHeaderBg)) {
                            Row {
                                Box(
                                    modifier = Modifier
                                        .width(52.dp)
                                        .border(0.25.dp, PaperGridBorder)
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(text = "", style = MaterialTheme.typography.labelMedium)
                                }
                                for (cIdx in 0 until activeSheet.columnCount) {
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
                            HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)
                        }
                    }

                    itemsIndexed(activeSheet.rows) { rowIdx, row ->
                        Row(
                            modifier = Modifier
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

                            var cIdx = 0
                            while (cIdx < activeSheet.columnCount) {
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

                                val span = cell.colSpan.coerceIn(1, activeSheet.columnCount - cIdx)
                                var totalWidth = 0.dp
                                for (offset in 0 until span) {
                                    totalWidth += colWidths[cIdx + offset]
                                }

                                val style = cell.style
                                val cellBg = style.backgroundColorArgb?.let { Color(it) } ?: PaperBackground
                                val textColor = style.textColorArgb?.let { Color(it) } ?: PaperInk
                                val textAlign = mapComposeTextAlign(style.align)

                                val cellBoxAlign = when (style.align) {
                                    DocTextAlign.CENTER -> Alignment.Center
                                    DocTextAlign.END -> Alignment.CenterEnd
                                    else -> Alignment.CenterStart
                                }

                                Box(
                                    modifier = Modifier
                                        .width(totalWidth)
                                        .fillMaxHeight()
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
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                cIdx += span
                            }
                        }
                    }
                }
            }
        }
    }
}

// endregion

// region Presentation Viewer (.ppt / .pptx / .ppsx / .odp)

@Composable
fun PresentationDocumentView(
    document: RenderedDocument.Presentation,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.slides.isEmpty()) {
        EmptyRenderedDocumentMessage("This presentation has no slides.", modifier.padding(contentPadding))
        return
    }

    val pagerState = rememberPagerState(pageCount = { document.slides.size })
    val scope = rememberCoroutineScope()
    val maxPaneWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 960.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        ZoomableDocumentViewport(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val slide = document.slides[pageIndex]
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val widthMod = if (maxPaneWidth != Dp.Unspecified) {
                        Modifier.widthIn(max = maxPaneWidth).fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth()
                    }
                    TrueFidelitySlideView(
                        slide = slide,
                        modifier = widthMod.padding(
                            horizontal = if (widthSizeClass == WindowWidthSizeClass.Compact) 14.dp else 32.dp,
                            vertical = 14.dp
                        )
                    )
                }
            }
        }

        // Glassmorphic slide navigation bar
        GlassSurface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 6.dp
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                        }
                    },
                    enabled = pagerState.currentPage > 0
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous slide"
                    )
                }

                Text(
                    text = "Slide ${pagerState.currentPage + 1} of ${document.slides.size}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )

                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(
                                (pagerState.currentPage + 1).coerceAtMost(document.slides.lastIndex)
                            )
                        }
                    },
                    enabled = pagerState.currentPage < document.slides.lastIndex
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next slide"
                    )
                }
            }
        }
    }
}

@Composable
private fun TrueFidelitySlideView(
    slide: SlideData,
    modifier: Modifier = Modifier
) {
    var notesExpanded by rememberSaveable(slide.slideNumber) { mutableStateOf(false) }
    val slideAspect = (slide.widthPt / slide.heightPt).coerceIn(1.1f, 2.2f)
    val slideBg = slide.backgroundColorArgb?.let { Color(it) } ?: PaperBackground

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = slideBg,
            shadowElevation = 3.dp,
            border = androidx.compose.foundation.BorderStroke(0.5.dp, PaperGridBorder),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(slideAspect)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                val canvasW = maxWidth
                val canvasH = maxHeight
                // Scale fonts proportionally to actual slide width in points
                val fontScale = (canvasW.value / slide.widthPt.coerceAtLeast(360f)).coerceIn(0.30f, 1.5f)

                val positioned = slide.elements.filter {
                    it.xRatio != null && it.yRatio != null && it.wRatio != null && it.hRatio != null
                }
                val unpositioned = slide.elements.filterNot {
                    it.xRatio != null && it.yRatio != null && it.wRatio != null && it.hRatio != null
                }

                positioned.forEach { element ->
                    val x = canvasW * (element.xRatio ?: 0f)
                    val y = canvasH * (element.yRatio ?: 0f)
                    val w = canvasW * (element.wRatio ?: 0.5f)
                    val h = canvasH * (element.hRatio ?: 0.3f)

                    Box(
                        modifier = Modifier
                            .offset(x = x, y = y)
                            .width(w)
                            .height(h)
                    ) {
                        SlideElementContent(
                            element = element,
                            fontScale = fontScale,
                            isPositioned = true,
                            slideBackgroundColorArgb = slide.backgroundColorArgb,
                            slideDefaultTextColorArgb = slide.defaultTextColorArgb
                        )
                    }
                }

                if (unpositioned.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                horizontal = (20f * fontScale).coerceIn(8f, 28f).dp,
                                vertical = (16f * fontScale).coerceIn(8f, 24f).dp
                            ),
                        verticalArrangement = Arrangement.spacedBy((8f * fontScale).coerceIn(4f, 12f).dp)
                    ) {
                        unpositioned.forEach { element ->
                            SlideElementContent(
                                element = element,
                                fontScale = fontScale,
                                isPositioned = false,
                                slideBackgroundColorArgb = slide.backgroundColorArgb,
                                slideDefaultTextColorArgb = slide.defaultTextColorArgb
                            )
                        }
                    }
                }
            }
        }

        if (!slide.notes.isNullOrBlank()) {
            GlassSurface(
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { notesExpanded = !notesExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Speaker Notes",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (notesExpanded) {
                                Icons.Outlined.ExpandLess
                            } else {
                                Icons.Outlined.ExpandMore
                            },
                            contentDescription = null
                        )
                    }
                    AnimatedVisibility(visible = notesExpanded) {
                        Text(
                            text = slide.notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideElementContent(
    element: SlideElement,
    fontScale: Float,
    isPositioned: Boolean,
    slideBackgroundColorArgb: Int?,
    slideDefaultTextColorArgb: Int?
) {
    when (element) {
        is SlideElement.TextShape -> {
            val shape = if (element.isOval) {
                CircleShape
            } else {
                RoundedCornerShape((element.cornerRadiusDp * fontScale).coerceAtLeast(0f).dp)
            }
            val shapeBg = element.backgroundColorArgb?.let { Color(it) } ?: Color.Transparent
            val borderMod = element.borderColorArgb?.let {
                Modifier.border(
                    width = (element.borderWidthDp * fontScale).coerceIn(0.5f, 6f).dp,
                    color = Color(it),
                    shape = shape
                )
            } ?: Modifier

            val fallbackTextColor = when {
                element.backgroundColorArgb != null -> contrastingTextColor(element.backgroundColorArgb)
                slideDefaultTextColorArgb != null -> Color(slideDefaultTextColorArgb)
                slideBackgroundColorArgb != null -> contrastingTextColor(slideBackgroundColorArgb)
                else -> PaperInk
            }

            val vAlignment = when (element.verticalAlign) {
                SlideVerticalAlign.TOP -> Alignment.Top
                SlideVerticalAlign.CENTER -> Alignment.CenterVertically
                SlideVerticalAlign.BOTTOM -> Alignment.Bottom
            }

            val padL = (element.paddingLeftPt * fontScale).coerceIn(1f, 32f).dp
            val padR = (element.paddingRightPt * fontScale).coerceIn(1f, 32f).dp
            val padT = (element.paddingTopPt * fontScale).coerceIn(1f, 32f).dp
            val padB = (element.paddingBottomPt * fontScale).coerceIn(1f, 32f).dp

            val containerMod = if (isPositioned) {
                Modifier
                    .fillMaxSize()
                    .background(shapeBg, shape)
                    .then(borderMod)
                    .clip(shape)
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier
                    .fillMaxWidth()
                    .background(shapeBg, shape)
                    .then(borderMod)
                    .clip(shape)
            }

            Column(
                modifier = containerMod.padding(start = padL, end = padR, top = padT, bottom = padB),
                verticalArrangement = Arrangement.spacedBy(2.dp, vAlignment)
            ) {
                element.paragraphs.forEach { para ->
                    val baseSize = (para.spans.firstOrNull()?.fontSizeSp ?: 16f) * fontScale
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (para.indentLevel * 12f * fontScale).dp)
                    ) {
                        if (para.isBullet) {
                            Text(
                                text = para.bulletChar,
                                fontSize = baseSize.coerceIn(6f, 36f).sp,
                                color = para.spans.firstOrNull()?.textColorArgb?.let { Color(it) } ?: fallbackTextColor,
                                modifier = Modifier.padding(end = (5f * fontScale).coerceIn(2f, 8f).dp)
                            )
                        }
                        Text(
                            text = buildRichAnnotatedString(para.spans, fontScale = fontScale),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = baseSize.coerceIn(6f, 36f).sp,
                                lineHeight = (baseSize * 1.2f).coerceIn(8f, 44f).sp
                            ),
                            color = fallbackTextColor,
                            textAlign = mapComposeTextAlign(para.align),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        is SlideElement.ImageElement -> {
            val bitmap = remember(element.bytes) {
                runCatching { BitmapFactory.decodeByteArray(element.bytes, 0, element.bytes.size) }.getOrNull()
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Slide image",
                    contentScale = ContentScale.Fit,
                    modifier = if (isPositioned) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    }
                )
            }
        }

        is SlideElement.TableElement -> {
            EmbeddedRichTableCard(
                rows = element.rows,
                columnWidthsPt = element.columnWidthsPt,
                fontScale = fontScale,
                fitToContainerWidth = true,
                modifier = if (isPositioned) {
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth()
                }
            )
        }
    }
}

// endregion

// region Plain Text & Code Viewer (.txt, .log, .json, .xml, .yaml, .yml)

@Composable
fun PlainTextDocumentView(
    document: RenderedDocument.PlainText,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.lines.isEmpty()) {
        EmptyRenderedDocumentMessage("This file is empty.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val gutterDigits = document.lines.size.toString().length.coerceAtLeast(3)
    val gutterWidth = (gutterDigits * 9 + 18).dp

    ZoomableDocumentViewport(
        modifier = modifier.background(PaperBackground)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding())
                .horizontalScroll(horizontalScroll),
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 28.dp
            )
        ) {
            itemsIndexed(document.lines) { idx, line ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        ),
                        color = PaperMutedInk,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .width(gutterWidth)
                            .padding(end = 12.dp)
                    )
                    Text(
                        text = highlightStructuredLine(line, document.kind),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = PaperInk,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private fun highlightStructuredLine(line: String, kind: PlainTextKind): AnnotatedString {
    if (kind == PlainTextKind.PLAIN || line.isBlank() || line.length > 16_384) {
        return AnnotatedString(line)
    }
    return buildAnnotatedString {
        append(line)
        when (kind) {
            PlainTextKind.JSON -> {
                Regex("\"([^\"\\\\]|\\\\.)*\"\\s*:").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.Medium), m.range.first, m.range.last)
                }
                Regex(":\\s*(\"([^\"\\\\]|\\\\.)*\")").findAll(line).forEach { m ->
                    val g = m.groups[1] ?: return@forEach
                    addStyle(SpanStyle(color = Color(0xFF047857)), g.range.first, g.range.last + 1)
                }
                Regex("\\b(true|false|null)\\b").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF7C3AED), fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
            }
            PlainTextKind.XML -> {
                Regex("</?[\\w:-]+").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
                Regex("\"[^\"]*\"").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF047857)), m.range.first, m.range.last + 1)
                }
            }
            PlainTextKind.YAML -> {
                val trimmed = line.trimStart()
                if (trimmed.startsWith("#")) {
                    addStyle(SpanStyle(color = PaperMutedInk, fontStyle = FontStyle.Italic), 0, line.length)
                } else {
                    Regex("^\\s*([\\w.-]+)\\s*:").find(line)?.groups?.get(1)?.let { g ->
                        addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold), g.range.first, g.range.last + 1)
                    }
                }
            }
            PlainTextKind.LOG -> {
                when {
                    line.contains("ERROR", true) || line.contains("FATAL", true) || line.contains("Exception") -> {
                        addStyle(SpanStyle(color = Color(0xFFB42318), fontWeight = FontWeight.Medium), 0, line.length)
                    }
                    line.contains("WARN", true) -> {
                        addStyle(SpanStyle(color = Color(0xFFB54708)), 0, line.length)
                    }
                }
            }
            else -> Unit
        }
    }
}

// endregion

// region EPUB Reader View

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EpubDocumentView(
    document: RenderedDocument.Epub,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.chapters.isEmpty()) {
        EmptyRenderedDocumentMessage("This EPUB has no readable chapters.", modifier.padding(contentPadding))
        return
    }

    var chapterIndex by rememberSaveable { mutableIntStateOf(0) }
    val safeIndex = chapterIndex.coerceIn(0, document.chapters.lastIndex)
    val chapter = document.chapters[safeIndex]
    val maxPaneWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val widthMod = if (maxPaneWidth != Dp.Unspecified) {
                Modifier.widthIn(max = maxPaneWidth).fillMaxSize()
            } else {
                Modifier.fillMaxSize()
            }

            Surface(
                color = PaperBackground,
                modifier = widthMod
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = false
                            setBackgroundColor(android.graphics.Color.WHITE)
                        }
                    },
                    update = { webView ->
                        webView.loadDataWithBaseURL(
                            null,
                            chapter.htmlContent,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Glassmorphic chapter bar
        GlassSurface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 6.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { chapterIndex = (safeIndex - 1).coerceAtLeast(0) },
                    enabled = safeIndex > 0
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous chapter"
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Chapter ${safeIndex + 1} of ${document.chapters.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { chapterIndex = (safeIndex + 1).coerceAtMost(document.chapters.lastIndex) },
                    enabled = safeIndex < document.chapters.lastIndex
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next chapter"
                    )
                }
            }
        }
    }
}

// endregion

// region XPS / OXPS FixedPage Vector & Glyphs Renderer

@Composable
fun XpsDocumentView(
    document: RenderedDocument.Xps,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.pages.isEmpty()) {
        EmptyRenderedDocumentMessage("This XPS document contains no pages.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    var currentScale by remember { mutableFloatStateOf(1f) }
    val currentPageNumber by remember {
        derivedStateOf {
            (listState.firstVisibleItemIndex + 1).coerceIn(1, document.pages.size)
        }
    }

    val paneMaxWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp

    ZoomableDocumentViewport(
        modifier = modifier,
        onScaleChanged = { currentScale = it },
        overlayContent = { scale ->
            GlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = contentPadding.calculateBottomPadding() + 16.dp),
                shape = RoundedCornerShape(24.dp),
                elevated = true
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Page $currentPageNumber of ${document.pages.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (scale > 1.05f) {
                        Text(
                            text = "${(scale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val widthMod = if (paneMaxWidth != Dp.Unspecified) {
                Modifier.widthIn(max = paneMaxWidth).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            }

            LazyColumn(
                state = listState,
                modifier = widthMod,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = contentPadding.calculateTopPadding() + 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 72.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(document.pages) { _, page ->
                    XpsPageCard(page = page, zoomMultiplier = if (currentScale > 1.5f) 2f else 1.35f)
                }
            }
        }
    }
}

@Composable
private fun XpsPageCard(
    page: XpsPageData,
    zoomMultiplier: Float
) {
    val aspect = (page.widthPx / page.heightPx).coerceIn(0.4f, 2.5f)
    var bitmap by remember(page.pageNumber, zoomMultiplier) { mutableStateOf<Bitmap?>(null) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(RoundedCornerShape(8.dp))
            .background(PaperBackground)
            .border(0.5.dp, PaperGridBorder, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center
    ) {
        val targetWidthPx = with(LocalDensity.current) {
            (maxWidth.toPx() * zoomMultiplier).roundToInt().coerceIn(320, 2400)
        }

        LaunchedEffect(page, targetWidthPx) {
            bitmap = withContext(Dispatchers.Default) {
                renderXpsPageToBitmap(page, targetWidthPx)
            }
        }

        val currentBitmap = bitmap
        if (currentBitmap != null && !currentBitmap.isRecycled) {
            Image(
                bitmap = currentBitmap.asImageBitmap(),
                contentDescription = "XPS Page ${page.pageNumber}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = PaperAccent
            )
        }
    }
}

private fun renderXpsPageToBitmap(page: XpsPageData, targetWidthPx: Int): Bitmap {
    val scale = targetWidthPx / page.widthPx.coerceAtLeast(1f)
    val targetHeightPx = (page.heightPx * scale).roundToInt().coerceIn(240, 4000)
    val bmp = createBitmap(targetWidthPx, targetHeightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.scale(scale, scale)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    for (el in page.elements) {
        when (el) {
            is XpsElement.ImageElement -> {
                val img = runCatching {
                    BitmapFactory.decodeByteArray(el.bytes, 0, el.bytes.size)
                }.getOrNull()
                if (img != null) {
                    canvas.drawBitmap(
                        img,
                        null,
                        RectF(el.x, el.y, el.x + el.width, el.y + el.height),
                        null
                    )
                }
            }
            is XpsElement.PathElement -> {
                val path = runCatching { PathParser.createPathFromPathData(el.pathData) }.getOrNull()
                if (path != null) {
                    canvas.withTranslation(el.offsetX, el.offsetY) {
                        el.fillColorArgb?.let {
                            fillPaint.color = it
                            drawPath(path, fillPaint)
                        }
                        el.strokeColorArgb?.let {
                            strokePaint.color = it
                            strokePaint.strokeWidth = el.strokeWidth
                            drawPath(path, strokePaint)
                        }
                    }
                }
            }
            is XpsElement.GlyphsElement -> {
                textPaint.color = el.fillColorArgb ?: android.graphics.Color.BLACK
                textPaint.textSize = el.fontSize
                val style = when {
                    el.isBold && el.isItalic -> Typeface.BOLD_ITALIC
                    el.isBold -> Typeface.BOLD
                    el.isItalic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
                textPaint.typeface = Typeface.create(Typeface.DEFAULT, style)
                canvas.drawText(el.unicodeString, el.originX, el.originY, textPaint)
            }
        }
    }
    return bmp
}

// endregion

// region Shared Formatting Helpers

@Composable
private fun EmptyRenderedDocumentMessage(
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

private fun buildRichAnnotatedString(
    spans: List<RichTextSpan>,
    fontScale: Float = 1f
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
            addStyle(
                style = SpanStyle(
                    fontWeight = if (span.bold) FontWeight.Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    textDecoration = decoration,
                    fontSize = span.fontSizeSp?.let { (it * fontScale).coerceIn(6f, 72f).sp } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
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

private fun contrastingTextColor(backgroundArgb: Int): Color {
    val r = android.graphics.Color.red(backgroundArgb) / 255f
    val g = android.graphics.Color.green(backgroundArgb) / 255f
    val b = android.graphics.Color.blue(backgroundArgb) / 255f
    val luminance = 0.2126f * r + 0.7152f * g + 0.0722f * b
    return if (luminance < 0.45f) Color.White else PaperInk
}

private fun mapComposeTextAlign(align: DocTextAlign): TextAlign {
    return when (align) {
        DocTextAlign.START -> TextAlign.Start
        DocTextAlign.CENTER -> TextAlign.Center
        DocTextAlign.END -> TextAlign.End
        DocTextAlign.JUSTIFY -> TextAlign.Justify
    }
}

private fun computeColumnWidths(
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

// endregion
