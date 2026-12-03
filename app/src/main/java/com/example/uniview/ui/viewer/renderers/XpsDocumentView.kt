package com.example.uniview.ui.viewer.renderers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.XpsElement
import com.example.uniview.model.XpsPageData
import com.example.uniview.ui.components.GlassSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun XpsDocumentViewImpl(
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
                val img = decodeSampledBitmap(el.bytes, maxDimPx = 1440)
                if (img != null && !img.isRecycled) {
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
