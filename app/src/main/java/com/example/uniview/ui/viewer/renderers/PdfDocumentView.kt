package com.example.uniview.ui.viewer.renderers

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.uniview.parser.PdfSessionManager
import com.example.uniview.ui.components.GlassSurface
import kotlin.math.roundToInt

@Composable
internal fun PdfDocumentViewImpl(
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
