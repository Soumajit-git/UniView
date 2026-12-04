package com.example.uniview.ui.viewer.renderers

import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.PathParser
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.FillStyle
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SlideAnimationEffect
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideTransitionType
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.ui.components.GlassSurface
import com.example.uniview.ui.components.glassContainerColor
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun PresentationDocumentViewImpl(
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
    var isPresentationMode by rememberSaveable { mutableStateOf(false) }
    var showOverview by rememberSaveable { mutableStateOf(false) }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeMatchIdx by rememberSaveable { mutableIntStateOf(0) }
    var viewportScale by remember { mutableFloatStateOf(1f) }
    val pagerScrollEnabled by remember { derivedStateOf { viewportScale <= 1.02f } }

    val searchMatches = remember(document.slides, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            emptyList()
        } else {
            document.slides.indices.filter { idx ->
                slideMatchesQuery(document.slides[idx], q)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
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
                        placeholder = { Text("Search slides & notes…") },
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
                            scope.launch { pagerState.animateScrollToPage(searchMatches[next]) }
                        }
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous slide match")
                    }
                    IconButton(
                        enabled = searchMatches.isNotEmpty(),
                        onClick = {
                            val next = (activeMatchIdx + 1) % searchMatches.size
                            activeMatchIdx = next
                            scope.launch { pagerState.animateScrollToPage(searchMatches[next]) }
                        }
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next slide match")
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        ZoomableDocumentViewport(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            maxScale = 6f,
            onScaleChanged = { viewportScale = it }
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pagerScrollEnabled,
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val slide = document.slides[pageIndex]
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .slideTransitionGraphicsLayer(
                            pagerState = pagerState,
                            pageIndex = pageIndex,
                            slide = slide,
                            fallbackCrossfade = false
                        ),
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
                        start = 4.dp,
                        end = 4.dp,
                        top = 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 6.dp
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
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
                    IconButton(
                        onClick = {
                            searchVisible = !searchVisible
                            if (!searchVisible) searchQuery = ""
                        }
                    ) {
                        Icon(
                            imageVector = if (searchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = if (searchVisible) "Close slide search" else "Search slides"
                        )
                    }
                }

                Text(
                    text = "Slide ${pagerState.currentPage + 1} of ${document.slides.size}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    IconButton(onClick = { showOverview = true }) {
                        Icon(
                            imageVector = Icons.Rounded.GridView,
                            contentDescription = "Slide overview"
                        )
                    }
                    TextButton(
                        onClick = { isPresentationMode = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "Present",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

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

    if (showOverview) {
        SlideOverviewDialog(
            slides = document.slides,
            currentSlideIndex = pagerState.currentPage,
            widthSizeClass = widthSizeClass,
            onSelectSlide = { index ->
                showOverview = false
                scope.launch { pagerState.animateScrollToPage(index) }
            },
            onDismiss = { showOverview = false }
        )
    }

    if (isPresentationMode) {
        PresentationSlideshowDialog(
            document = document,
            initialPage = pagerState.currentPage,
            onDismiss = { finalPage ->
                isPresentationMode = false
                scope.launch {
                    pagerState.scrollToPage(finalPage.coerceIn(0, document.slides.lastIndex))
                }
            }
        )
    }
}

private fun extractSlideSummaryText(slide: SlideData): String {
    for (el in slide.elements) {
        when (el) {
            is SlideElement.TextShape -> {
                val txt = el.paragraphs.joinToString(" ") { p ->
                    p.spans.joinToString("") { it.text }
                }.trim()
                if (txt.isNotEmpty()) return txt
            }
            is SlideElement.ChartElement -> {
                if (el.chart.title.isNotBlank()) return el.chart.title
            }
            is SlideElement.TableElement -> {
                val txt = el.rows.firstOrNull()?.cells?.firstOrNull()?.blocks
                    ?.filterIsInstance<WordBlock.Paragraph>()
                    ?.firstOrNull()?.spans?.joinToString("") { it.text }?.trim().orEmpty()
                if (txt.isNotEmpty()) return txt
            }
            is SlideElement.ImageElement -> Unit
        }
    }
    return "Slide ${slide.slideNumber}"
}

private fun slideMatchesQuery(slide: SlideData, query: String): Boolean {
    if (slide.notes?.contains(query, ignoreCase = true) == true) return true
    return slide.elements.any { el ->
        when (el) {
            is SlideElement.TextShape -> el.paragraphs.any { p ->
                p.spans.any { it.text.contains(query, ignoreCase = true) }
            }
            is SlideElement.ChartElement -> el.chart.title.contains(query, ignoreCase = true) ||
                el.chart.series.any { s ->
                    s.name.contains(query, ignoreCase = true) ||
                        s.categories.any { it.contains(query, ignoreCase = true) }
                }
            is SlideElement.TableElement -> el.rows.any { row ->
                row.cells.any { cell ->
                    cell.blocks.any { blk ->
                        when (blk) {
                            is WordBlock.Paragraph -> blk.spans.any { it.text.contains(query, ignoreCase = true) }
                            is WordBlock.Heading -> blk.spans.any { it.text.contains(query, ignoreCase = true) }
                            else -> false
                        }
                    }
                }
            }
            is SlideElement.ImageElement -> false
        }
    }
}

@Composable
private fun SlideOverviewDialog(
    slides: List<SlideData>,
    currentSlideIndex: Int,
    widthSizeClass: WindowWidthSizeClass,
    onSelectSlide: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Slide Overview (${slides.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close slide overview")
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                val columns = if (widthSizeClass == WindowWidthSizeClass.Compact) 2 else 3
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(
                        items = slides,
                        key = { _, slide -> slide.slideNumber },
                        contentType = { _, _ -> "slide_thumb" }
                    ) { index, slide ->
                        val isCurrent = index == currentSlideIndex
                        val summary = remember(slide) { extractSlideSummaryText(slide) }
                        val bgColor = (slide.backgroundFill?.solidColorArgb ?: slide.backgroundColorArgb)
                            ?.let { Color(it) } ?: PaperBackground
                        val inkColor = (slide.backgroundFill?.solidColorArgb ?: slide.backgroundColorArgb)
                            ?.let { contrastingTextColor(it) } ?: PaperInk

                        val thumbAspect = (slide.widthPt / slide.heightPt).coerceIn(0.6f, 2.2f)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = bgColor,
                            border = BorderStroke(
                                width = if (isCurrent) 2.5.dp else 1.dp,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else PaperGridBorder
                            ),
                            shadowElevation = if (isCurrent) 4.dp else 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(thumbAspect)
                                .clickable { onSelectSlide(index) }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (isCurrent) MaterialTheme.colorScheme.primary else inkColor.copy(alpha = 0.12f)
                                    ) {
                                        Text(
                                            text = "${index + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else inkColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    if (slide.isHidden) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color(0xFFF59E0B).copy(alpha = 0.22f)
                                        ) {
                                            Text(
                                                text = "Hidden",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = inkColor,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = inkColor,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.slideTransitionGraphicsLayer(
    pagerState: PagerState,
    pageIndex: Int,
    slide: SlideData,
    fallbackCrossfade: Boolean
): Modifier {
    val effectiveType = if (fallbackCrossfade && slide.transitionType == SlideTransitionType.NONE) {
        SlideTransitionType.FADE
    } else {
        slide.transitionType
    }
    if (effectiveType == SlideTransitionType.NONE || effectiveType == SlideTransitionType.PUSH) {
        return this
    }
    return this.graphicsLayer {
        val pageOffset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
        val absOffset = abs(pageOffset).coerceIn(0f, 1f)
        when (effectiveType) {
            SlideTransitionType.FADE -> {
                alpha = 1f - absOffset * 0.85f
                translationX = pageOffset * size.width * 0.15f
            }
            SlideTransitionType.ZOOM -> {
                val s = 1f - absOffset * 0.22f
                scaleX = s
                scaleY = s
                alpha = 1f - absOffset * 0.5f
            }
            SlideTransitionType.WIPE -> {
                alpha = 1f - absOffset * 0.35f
                scaleX = 1f - absOffset * 0.12f
            }
            SlideTransitionType.SPLIT -> {
                scaleY = 1f - absOffset * 0.2f
                alpha = 1f - absOffset * 0.45f
            }
            SlideTransitionType.COVER -> {
                val s = 1f - absOffset * 0.08f
                scaleX = s
                scaleY = s
                alpha = 1f - absOffset * 0.3f
            }
            else -> Unit
        }
    }
}

@Composable
private fun PresentationSlideshowDialog(
    document: RenderedDocument.Presentation,
    initialPage: Int,
    onDismiss: (Int) -> Unit
) {
    val slideshowPagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(0, document.slides.lastIndex),
        pageCount = { document.slides.size }
    )
    val scope = rememberCoroutineScope()
    val stepBySlide = remember { mutableStateMapOf<Int, Int>() }
    val activeTriggerBySlide = remember { mutableStateMapOf<Int, String?>() }

    Dialog(
        onDismissRequest = { onDismiss(slideshowPagerState.currentPage) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler {
            onDismiss(slideshowPagerState.currentPage)
        }

        val activeSlide = document.slides[slideshowPagerState.currentPage]
        val activeMaxStep = remember(activeSlide.elements) {
            activeSlide.elements.mapNotNull { it.animationStep }.maxOrNull() ?: 0
        }
        val activeStep = stepBySlide[activeSlide.slideNumber] ?: 0

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0D14))
        ) {
            HorizontalPager(
                state = slideshowPagerState,
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val slide = document.slides[pageIndex]
                val maxAnimStep = remember(slide.elements) {
                    slide.elements.mapNotNull { it.animationStep }.maxOrNull() ?: 0
                }
                val revealedStep = stepBySlide[slide.slideNumber] ?: 0
                val slideAspect = (slide.widthPt / slide.heightPt).coerceIn(0.4f, 3.0f)
                val activeTriggerId = if (activeTriggerBySlide.containsKey(slide.slideNumber)) {
                    activeTriggerBySlide[slide.slideNumber]
                } else {
                    slide.interactiveTriggers.firstOrNull()?.triggerSpId
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .slideTransitionGraphicsLayer(
                            pagerState = slideshowPagerState,
                            pageIndex = pageIndex,
                            slide = slide,
                            fallbackCrossfade = true
                        )
                        .pointerInput(slide.slideNumber, maxAnimStep, pageIndex) {
                            detectTapGestures { offset ->
                                val currentRevealed = stepBySlide[slide.slideNumber] ?: 0
                                if (offset.x < size.width * 0.22f) {
                                    if (currentRevealed > 0) {
                                        stepBySlide[slide.slideNumber] = currentRevealed - 1
                                    } else if (pageIndex > 0) {
                                        val prevSlide = document.slides[pageIndex - 1]
                                        scope.launch {
                                            slideshowPagerState.animateScrollToPage(
                                                page = pageIndex - 1,
                                                animationSpec = tween(
                                                    prevSlide.transitionDurationMs.coerceIn(220, 900)
                                                )
                                            )
                                        }
                                    }
                                } else {
                                    if (currentRevealed < maxAnimStep) {
                                        stepBySlide[slide.slideNumber] = currentRevealed + 1
                                    } else if (pageIndex < document.slides.lastIndex) {
                                        val nextSlide = document.slides[pageIndex + 1]
                                        stepBySlide[nextSlide.slideNumber] = 0
                                        scope.launch {
                                            slideshowPagerState.animateScrollToPage(
                                                page = pageIndex + 1,
                                                animationSpec = tween(
                                                    nextSlide.transitionDurationMs.coerceIn(220, 900)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        val containerAspect = if (maxHeight > 0.dp) maxWidth / maxHeight else slideAspect
                        val canvasModifier = if (containerAspect > slideAspect) {
                            Modifier
                                .height(maxHeight)
                                .aspectRatio(slideAspect)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(slideAspect)
                        }

                        SlideCanvasSurface(
                            slide = slide,
                            revealedStep = revealedStep,
                            activeInteractiveTriggerId = activeTriggerId,
                            onInteractiveTriggerClick = { clickedId ->
                                activeTriggerBySlide[slide.slideNumber] = clickedId
                            },
                            modifier = canvasModifier
                        )
                    }
                }
            }

            // Subtle presentation HUD
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.18f))
                ) {
                    val label = if (activeMaxStep > 0) {
                        "Slide ${slideshowPagerState.currentPage + 1} / ${document.slides.size}  •  Step $activeStep / $activeMaxStep"
                    } else {
                        "Slide ${slideshowPagerState.currentPage + 1} / ${document.slides.size}"
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.18f))
                ) {
                    IconButton(onClick = { onDismiss(slideshowPagerState.currentPage) }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit presentation mode",
                            tint = Color.White
                        )
                    }
                }
            }

            Text(
                text = "Tap right to advance • Tap left to go back",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.55f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            )
        }
    }
}

@Composable
private fun TrueFidelitySlideView(
    slide: SlideData,
    modifier: Modifier = Modifier
) {
    var notesExpanded by rememberSaveable(slide.slideNumber) { mutableStateOf(false) }
    val maxAnimStep = remember(slide.elements) {
        slide.elements.mapNotNull { it.animationStep }.maxOrNull() ?: 0
    }
    var revealedStep by rememberSaveable(slide.slideNumber) { mutableIntStateOf(0) }
    var activeInteractiveTriggerId by rememberSaveable(slide.slideNumber) {
        mutableStateOf(slide.interactiveTriggers.firstOrNull()?.triggerSpId)
    }

    val interactiveTabs = remember(slide.elements, slide.interactiveTriggers) {
        if (slide.interactiveTriggers.isEmpty()) {
            emptyList()
        } else {
            val textBySpId = slide.elements
                .filterIsInstance<SlideElement.TextShape>()
                .mapNotNull { el ->
                    val id = el.spId ?: return@mapNotNull null
                    val label = el.paragraphs.joinToString(" ") { p ->
                        p.spans.joinToString("") { it.text }
                    }.trim().replace(Regex("\\s+"), " ")
                    id to label
                }
                .toMap()
            slide.interactiveTriggers.mapIndexed { idx, trigger ->
                val raw = textBySpId[trigger.triggerSpId].orEmpty()
                val label = raw.ifBlank { "Section ${idx + 1}" }
                trigger.triggerSpId to label
            }
        }
    }

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val tapAdvanceMod = if (maxAnimStep > 0) {
            Modifier.pointerInput(slide.slideNumber, maxAnimStep) {
                detectTapGestures(
                    onTap = {
                        revealedStep = if (revealedStep < maxAnimStep) revealedStep + 1 else 0
                    }
                )
            }
        } else {
            Modifier
        }

        val slideAspect = (slide.widthPt / slide.heightPt).coerceIn(0.4f, 3.0f)
        SlideCanvasSurface(
            slide = slide,
            revealedStep = revealedStep,
            activeInteractiveTriggerId = activeInteractiveTriggerId,
            onInteractiveTriggerClick = { clickedId ->
                activeInteractiveTriggerId = clickedId
            },
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(slideAspect)
                .then(tapAdvanceMod)
        )

        if (interactiveTabs.isNotEmpty()) {
            GlassSurface(shape = RoundedCornerShape(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    interactiveTabs.forEach { (triggerId, label) ->
                        FilterChip(
                            selected = activeInteractiveTriggerId == triggerId,
                            onClick = { activeInteractiveTriggerId = triggerId },
                            label = {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }

        if (slide.isHidden) {
            GlassSurface(shape = RoundedCornerShape(10.dp)) {
                Text(
                    text = "Hidden Slide",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (maxAnimStep > 0) {
            GlassSurface(shape = RoundedCornerShape(12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Step $revealedStep / $maxAnimStep • Tap slide to advance",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            revealedStep = if (revealedStep >= maxAnimStep) 0 else maxAnimStep
                        }
                    ) {
                        Text(if (revealedStep >= maxAnimStep) "Reset" else "Show All")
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
internal fun SlideCanvasSurface(
    slide: SlideData,
    revealedStep: Int,
    modifier: Modifier = Modifier,
    activeInteractiveTriggerId: String? = null,
    onInteractiveTriggerClick: (String) -> Unit = {},
    backgroundFillOverride: FillStyle? = null,
    shapeCornerDp: Dp = 12.dp
) {
    val effectiveBackgroundFill = backgroundFillOverride ?: slide.backgroundFill
    val slideBgArgb = effectiveBackgroundFill?.solidColorArgb ?: slide.backgroundColorArgb
    val slideBg = slideBgArgb?.let { Color(it) } ?: PaperBackground

    val allInteractiveTargetIds = remember(slide.interactiveTriggers) {
        slide.interactiveTriggers.flatMap { it.enterSpIds }.toSet()
    }
    val triggerSpIds = remember(slide.interactiveTriggers) {
        slide.interactiveTriggers.map { it.triggerSpId }.toSet()
    }
    val visibleInteractiveTargetIds = remember(slide.interactiveTriggers, activeInteractiveTriggerId) {
        if (slide.interactiveTriggers.isEmpty()) {
            emptySet()
        } else {
            val active = activeInteractiveTriggerId ?: slide.interactiveTriggers.first().triggerSpId
            slide.interactiveTriggers
                .firstOrNull { it.triggerSpId == active }
                ?.enterSpIds
                ?.toSet()
                .orEmpty()
        }
    }

    Surface(
        shape = RoundedCornerShape(shapeCornerDp),
        color = slideBg,
        shadowElevation = 3.dp,
        border = BorderStroke(0.5.dp, PaperGridBorder),
        modifier = modifier
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
        ) {
            if (effectiveBackgroundFill != null) {
                FillStyleBackground(
                    fill = effectiveBackgroundFill,
                    fallbackColor = slideBg,
                    modifier = Modifier.matchParentSize()
                )
            }

            val density = LocalDensity.current
            val canvasW = maxWidth
            val canvasH = maxHeight
            // Scale proportionally to fixed slide coordinates while neutralizing OS font-boost inflation.
            val rawScale = (canvasW.value / slide.widthPt.coerceAtLeast(360f)).coerceIn(0.06f, 2.5f)
            val fontScale = rawScale / density.fontScale.coerceAtLeast(0.5f)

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
                val elementSpId = element.spId
                val isTrigger = elementSpId != null && elementSpId in triggerSpIds
                val triggerClickMod = if (isTrigger) {
                    Modifier.clickable { onInteractiveTriggerClick(elementSpId) }
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .offset(x = x, y = y)
                        .wrapContentSize(align = Alignment.TopStart, unbounded = true)
                        .width(w)
                        .height(h)
                        .clipToBounds()
                        .then(triggerClickMod)
                ) {
                    AnimatedSlideElementWrapper(
                        element = element,
                        revealedStep = revealedStep,
                        allInteractiveTargetIds = allInteractiveTargetIds,
                        visibleInteractiveTargetIds = visibleInteractiveTargetIds
                    ) {
                        SlideElementContent(
                            element = element,
                            rawScale = rawScale,
                            fontScale = fontScale,
                            isPositioned = true,
                            slideBackgroundColorArgb = slideBgArgb,
                            slideDefaultTextColorArgb = slide.defaultTextColorArgb
                        )
                    }
                }
            }

            if (unpositioned.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            horizontal = (20f * rawScale).coerceIn(8f, 28f).dp,
                            vertical = (16f * rawScale).coerceIn(8f, 24f).dp
                        ),
                    verticalArrangement = Arrangement.spacedBy((8f * rawScale).coerceIn(4f, 12f).dp)
                ) {
                    unpositioned.forEach { element ->
                        AnimatedSlideElementWrapper(
                            element = element,
                            revealedStep = revealedStep,
                            allInteractiveTargetIds = allInteractiveTargetIds,
                            visibleInteractiveTargetIds = visibleInteractiveTargetIds
                        ) {
                            SlideElementContent(
                                element = element,
                                rawScale = rawScale,
                                fontScale = fontScale,
                                isPositioned = false,
                                slideBackgroundColorArgb = slideBgArgb,
                                slideDefaultTextColorArgb = slide.defaultTextColorArgb
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedSlideElementWrapper(
    element: SlideElement,
    revealedStep: Int,
    allInteractiveTargetIds: Set<String> = emptySet(),
    visibleInteractiveTargetIds: Set<String> = emptySet(),
    content: @Composable () -> Unit
) {
    val spId = element.spId
    val isInteractiveControlled = spId != null && spId in allInteractiveTargetIds
    val interactiveVisible = !isInteractiveControlled || spId in visibleInteractiveTargetIds
    val step = element.animationStep
    if (step == null && !isInteractiveControlled) {
        content()
        return
    }
    val stepVisible = step == null || revealedStep >= step
    val enter = when (element.animationEffect) {
        SlideAnimationEffect.FLY_IN -> fadeIn(tween(280)) + slideInVertically(tween(320)) { it / 3 }
        SlideAnimationEffect.ZOOM_IN -> fadeIn(tween(280)) + scaleIn(tween(320), initialScale = 0.78f)
        SlideAnimationEffect.WIPE_IN -> fadeIn(tween(260)) + expandHorizontally(tween(320))
        SlideAnimationEffect.FADE_IN,
        SlideAnimationEffect.NONE -> fadeIn(tween(240))
    }
    AnimatedVisibility(
        visible = interactiveVisible && stepVisible,
        enter = enter
    ) {
        content()
    }
}

@Composable
private fun SlideElementContent(
    element: SlideElement,
    rawScale: Float,
    fontScale: Float,
    isPositioned: Boolean,
    slideBackgroundColorArgb: Int?,
    slideDefaultTextColorArgb: Int?
) {
    when (element) {
        is SlideElement.TextShape -> {
            val cornerDp = (element.cornerRadiusDp * rawScale).coerceAtLeast(0f).dp
            val shape = if (element.isOval) {
                CircleShape
            } else {
                RoundedCornerShape(cornerDp)
            }
            val effectiveFillArgb = element.fillStyle?.solidColorArgb ?: element.backgroundColorArgb
            val shapeBg = effectiveFillArgb?.let { Color(it) } ?: Color.Transparent
            val borderStrokeDp = (element.borderWidthDp * rawScale).coerceIn(0.5f, 6f).dp
            val borderMod = element.borderColorArgb?.let { borderArgb ->
                if (element.isDashed) {
                    Modifier.drawWithCache {
                        val strokePx = borderStrokeDp.toPx()
                        val dash = PathEffect.dashPathEffect(floatArrayOf(strokePx * 4f, strokePx * 2.5f), 0f)
                        val stroke = Stroke(width = strokePx, pathEffect = dash)
                        val color = Color(borderArgb)
                        val rPx = cornerDp.toPx()
                        val cornerRadius = CornerRadius(rPx, rPx)
                        onDrawBehind {
                            if (element.isOval) {
                                drawOval(color = color, style = stroke)
                            } else {
                                drawRoundRect(
                                    color = color,
                                    cornerRadius = cornerRadius,
                                    style = stroke
                                )
                            }
                        }
                    }
                } else {
                    Modifier.border(
                        width = borderStrokeDp,
                        color = Color(borderArgb),
                        shape = shape
                    )
                }
            } ?: Modifier

            val fallbackTextColor = when {
                effectiveFillArgb != null -> contrastingTextColor(effectiveFillArgb)
                slideDefaultTextColorArgb != null -> Color(slideDefaultTextColorArgb)
                slideBackgroundColorArgb != null -> contrastingTextColor(slideBackgroundColorArgb)
                else -> PaperInk
            }

            val vAlignment = when (element.verticalAlign) {
                SlideVerticalAlign.TOP -> Alignment.Top
                SlideVerticalAlign.CENTER -> Alignment.CenterVertically
                SlideVerticalAlign.BOTTOM -> Alignment.Bottom
            }

            val padL = (element.paddingLeftPt * rawScale).coerceIn(0f, 32f).dp
            val padR = (element.paddingRightPt * rawScale).coerceIn(0f, 32f).dp
            val padT = (element.paddingTopPt * rawScale).coerceIn(0f, 32f).dp
            val padB = (element.paddingBottomPt * rawScale).coerceIn(0f, 32f).dp

            val rotateMod = if (element.rotationDeg != 0f) {
                Modifier.graphicsLayer { rotationZ = element.rotationDeg }
            } else {
                Modifier
            }
            val flipBgMod = if (element.flipH || element.flipV) {
                Modifier.graphicsLayer {
                    scaleX = if (element.flipH) -1f else 1f
                    scaleY = if (element.flipV) -1f else 1f
                }
            } else {
                Modifier
            }
            val outerSizeMod = (if (isPositioned) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .then(rotateMod)
            val contentScrollMod = if (isPositioned) {
                val textScrollState = rememberScrollState()
                Modifier
                    .fillMaxSize()
                    .verticalScroll(
                        state = textScrollState,
                        enabled = textScrollState.maxValue in 1 until Int.MAX_VALUE
                    )
            } else {
                Modifier.fillMaxWidth()
            }

            val customPath = remember(element.customSvgPathData) {
                element.customSvgPathData?.let { runCatching { PathParser.createPathFromPathData(it) }.getOrNull() }
            }
            val customFillBitmap = rememberDecodedBitmap(
                bytes = if (customPath != null) element.fillStyle?.imageBytes else null,
                maxDimPx = 1280
            )

            val boxMod = if (customPath != null) {
                outerSizeMod
            } else {
                outerSizeMod
                    .clip(shape)
                    .then(borderMod)
            }

            Box(modifier = boxMod) {
                if (customPath != null) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .then(flipBgMod)
                            .drawWithCache {
                                val hasSize = size.width > 0f && size.height > 0f
                                val composePath = if (hasSize) {
                                    val matrix = Matrix().apply {
                                        setScale(size.width / 1000f, size.height / 1000f)
                                    }
                                    android.graphics.Path(customPath).apply {
                                        transform(matrix)
                                    }.asComposePath()
                                } else {
                                    null
                                }
                                val fill = element.fillStyle
                                val gradientBrush = if (composePath != null && fill != null && fill.gradientStops.isNotEmpty()) {
                                    buildFillBrush(fill, size)
                                } else {
                                    null
                                }
                                val borderColor = element.borderColorArgb?.let { Color(it) }
                                val borderStroke = if (borderColor != null) {
                                    val strokePx = borderStrokeDp.toPx()
                                    val dash = if (element.isDashed) {
                                        PathEffect.dashPathEffect(floatArrayOf(strokePx * 4f, strokePx * 2.5f), 0f)
                                    } else {
                                        null
                                    }
                                    Stroke(width = strokePx, pathEffect = dash)
                                } else {
                                    null
                                }
                                val imgDstSize = IntSize(
                                    size.width.roundToInt().coerceAtLeast(1),
                                    size.height.roundToInt().coerceAtLeast(1)
                                )
                                onDrawBehind {
                                    if (composePath != null) {
                                        if (customFillBitmap != null && !customFillBitmap.isRecycled) {
                                            clipPath(composePath) {
                                                drawImage(
                                                    image = customFillBitmap.asImageBitmap(),
                                                    dstSize = imgDstSize
                                                )
                                            }
                                        } else if (gradientBrush != null) {
                                            drawPath(path = composePath, brush = gradientBrush, style = Fill)
                                        } else if (shapeBg != Color.Transparent) {
                                            drawPath(path = composePath, color = shapeBg, style = Fill)
                                        }
                                        if (borderColor != null && borderStroke != null) {
                                            drawPath(
                                                path = composePath,
                                                color = borderColor,
                                                style = borderStroke
                                            )
                                        }
                                    }
                                }
                            }
                    )
                } else {
                    FillStyleBackground(
                        fill = element.fillStyle,
                        fallbackColor = shapeBg,
                        modifier = Modifier
                            .matchParentSize()
                            .then(flipBgMod)
                    )
                }

                Column(
                    modifier = contentScrollMod.padding(start = padL, end = padR, top = padT, bottom = padB),
                    verticalArrangement = Arrangement.spacedBy(0.dp, vAlignment)
                ) {
                    element.paragraphs.forEach { para ->
                        val metricAdjustedSpans = remember(para.spans) {
                            para.spans.map { sp ->
                                val factor = if (sp.fontFamily == DocFontFamily.MONOSPACE) 0.92f else 0.94f
                                if (sp.fontSizeSp != null) {
                                    sp.copy(fontSizeSp = sp.fontSizeSp * factor)
                                } else {
                                    sp
                                }
                            }
                        }
                        val firstSpanSize = metricAdjustedSpans.firstOrNull()?.fontSizeSp ?: (14f * 0.94f)
                        val baseSize = firstSpanSize * fontScale
                        val topSpace = (para.spacingBeforePt * rawScale).coerceIn(0f, 48f).dp
                        val bottomSpace = (para.spacingAfterPt * rawScale).coerceIn(0f, 48f).dp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = (para.indentLevel * 12f * rawScale).dp,
                                    top = topSpace,
                                    bottom = bottomSpace
                                )
                        ) {
                            if (para.isBullet) {
                                Text(
                                    text = para.bulletChar,
                                    fontSize = baseSize.coerceIn(1.5f, 120f).sp,
                                    color = para.bulletColorArgb?.let { Color(it) }
                                        ?: metricAdjustedSpans.firstOrNull()?.textColorArgb?.let { Color(it) }
                                        ?: fallbackTextColor,
                                    modifier = Modifier.padding(end = (5f * rawScale).coerceIn(2f, 8f).dp)
                                )
                            }
                            val annotated = remember(metricAdjustedSpans, fontScale) {
                                buildRichAnnotatedString(
                                    spans = metricAdjustedSpans,
                                    fontScale = fontScale,
                                    minFontSizeSp = 1.5f
                                )
                            }
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = baseSize.coerceIn(1.5f, 120f).sp,
                                    lineHeight = (baseSize * para.lineSpacingMultiplier).coerceIn(1.8f, 144f).sp,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                ),
                                color = fallbackTextColor,
                                textAlign = mapComposeTextAlign(para.align),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }

        is SlideElement.ImageElement -> {
            val bitmap = rememberDecodedBitmap(bytes = element.bytes, maxDimPx = 1440)
            val transformMod = if (element.rotationDeg != 0f || element.flipH || element.flipV) {
                Modifier.graphicsLayer {
                    rotationZ = element.rotationDeg
                    scaleX = if (element.flipH) -1f else 1f
                    scaleY = if (element.flipV) -1f else 1f
                }
            } else {
                Modifier
            }
            if (bitmap != null && !bitmap.isRecycled) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Slide image",
                    contentScale = if (isPositioned) ContentScale.FillBounds else ContentScale.Fit,
                    modifier = (if (isPositioned) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    }).then(transformMod)
                )
            }
        }

        is SlideElement.TableElement -> {
            val rotateMod = if (element.rotationDeg != 0f) {
                Modifier.graphicsLayer { rotationZ = element.rotationDeg }
            } else {
                Modifier
            }
            val tableMod = if (isPositioned) {
                val tableScrollState = rememberScrollState()
                Modifier
                    .fillMaxSize()
                    .verticalScroll(
                        state = tableScrollState,
                        enabled = tableScrollState.maxValue in 1 until Int.MAX_VALUE
                    )
            } else {
                Modifier.fillMaxWidth()
            }
            EmbeddedRichTableCard(
                rows = element.rows,
                columnWidthsPt = element.columnWidthsPt,
                fontScale = fontScale,
                fitToContainerWidth = true,
                modifier = tableMod.then(rotateMod)
            )
        }

        is SlideElement.ChartElement -> {
            val rotateMod = if (element.rotationDeg != 0f) {
                Modifier.graphicsLayer { rotationZ = element.rotationDeg }
            } else {
                Modifier
            }
            val containerMod = (if (isPositioned) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .then(rotateMod)
            SlideChartBox(
                element = element,
                rawScale = rawScale,
                fontScale = fontScale,
                isPositioned = isPositioned,
                modifier = containerMod
            )
        }
    }
}

@Composable
private fun SlideChartBox(
    element: SlideElement.ChartElement,
    rawScale: Float,
    fontScale: Float,
    isPositioned: Boolean,
    modifier: Modifier = Modifier
) {
    val chart = element.chart
    val effectiveBgArgb = element.fillStyle?.solidColorArgb
    val bgColor = effectiveBgArgb?.let { Color(it) } ?: Color.White.copy(alpha = 0.94f)
    val inkColor = effectiveBgArgb?.let { contrastingTextColor(it) } ?: PaperInk
    val allVals = remember(chart) { chart.series.flatMap { it.values } }
    val maxVal = remember(allVals) { allVals.maxOfOrNull { abs(it) }?.takeIf { it > 0.0 } ?: 1.0 }
    val categories = remember(chart) { chart.series.firstOrNull()?.categories.orEmpty().take(8) }
    val titleSize = (13f * fontScale).coerceIn(6f, 22f).sp
    val labelSize = (9.5f * fontScale).coerceIn(4.5f, 14f).sp
    val padDp = (8f * rawScale).coerceIn(4f, 16f).dp
    val barH = (7f * rawScale).coerceIn(3f, 12f).dp

    Surface(
        shape = RoundedCornerShape((6f * rawScale).coerceIn(2f, 10f).dp),
        color = bgColor,
        border = BorderStroke(0.5.dp, PaperGridBorder),
        modifier = modifier
    ) {
        val scrollMod = if (isPositioned) {
            val s = rememberScrollState()
            Modifier
                .fillMaxSize()
                .verticalScroll(s, enabled = s.maxValue in 1 until Int.MAX_VALUE)
        } else {
            Modifier.fillMaxWidth()
        }
        Column(
            modifier = scrollMod.padding(padDp),
            verticalArrangement = Arrangement.spacedBy((4f * rawScale).coerceIn(2f, 8f).dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = chart.title,
                    fontSize = titleSize,
                    fontWeight = FontWeight.SemiBold,
                    color = inkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = chart.chartType.uppercase(Locale.US),
                    fontSize = labelSize,
                    color = PaperMutedInk
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy((6f * rawScale).coerceIn(3f, 10f).dp)
            ) {
                chart.series.take(4).forEach { ser ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size((6f * rawScale).coerceIn(4f, 10f).dp)
                                .clip(CircleShape)
                                .background(Color(ser.colorArgb ?: 0xFF2563EB.toInt()))
                        )
                        Text(
                            text = ser.name,
                            fontSize = labelSize,
                            color = PaperMutedInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            categories.forEachIndexed { catIdx, catLabel ->
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = catLabel,
                        fontSize = labelSize,
                        color = inkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    chart.series.take(3).forEach { ser ->
                        val v = ser.values.getOrNull(catIdx) ?: 0.0
                        val frac = (abs(v) / maxVal).toFloat().coerceIn(0.03f, 1f)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(barH)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFFE2E8F0))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(frac)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Color(ser.colorArgb ?: 0xFF2563EB.toInt()))
                                )
                            }
                            Text(
                                text = if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.1f", v),
                                fontSize = labelSize,
                                color = PaperMutedInk
                            )
                        }
                    }
                }
            }
        }
    }
}
