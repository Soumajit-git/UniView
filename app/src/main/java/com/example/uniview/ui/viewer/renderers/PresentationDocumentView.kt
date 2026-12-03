package com.example.uniview.ui.viewer.renderers

import android.graphics.Matrix
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SlideAnimationEffect
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideTransitionType
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.ui.components.GlassSurface
import kotlinx.coroutines.launch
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
                val transitionModifier = when (slide.transitionType) {
                    SlideTransitionType.NONE,
                    SlideTransitionType.PUSH -> Modifier
                    else -> Modifier.graphicsLayer {
                        val pageOffset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                        val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                        when (slide.transitionType) {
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

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(transitionModifier),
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
    val maxAnimStep = remember(slide.elements) {
        slide.elements.mapNotNull { it.animationStep }.maxOrNull() ?: 0
    }
    var revealedStep by rememberSaveable(slide.slideNumber) { mutableIntStateOf(0) }
    val slideAspect = (slide.widthPt / slide.heightPt).coerceIn(1.1f, 2.2f)
    val slideBgArgb = slide.backgroundFill?.solidColorArgb ?: slide.backgroundColorArgb
    val slideBg = slideBgArgb?.let { Color(it) } ?: PaperBackground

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

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = slideBg,
            shadowElevation = 3.dp,
            border = BorderStroke(0.5.dp, PaperGridBorder),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(slideAspect)
                .then(tapAdvanceMod)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                if (slide.backgroundFill != null) {
                    FillStyleBackground(
                        fill = slide.backgroundFill,
                        fallbackColor = slideBg,
                        modifier = Modifier.matchParentSize()
                    )
                }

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
                        AnimatedSlideElementWrapper(
                            element = element,
                            revealedStep = revealedStep
                        ) {
                            SlideElementContent(
                                element = element,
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
                                horizontal = (20f * fontScale).coerceIn(8f, 28f).dp,
                                vertical = (16f * fontScale).coerceIn(8f, 24f).dp
                            ),
                        verticalArrangement = Arrangement.spacedBy((8f * fontScale).coerceIn(4f, 12f).dp)
                    ) {
                        unpositioned.forEach { element ->
                            AnimatedSlideElementWrapper(
                                element = element,
                                revealedStep = revealedStep
                            ) {
                                SlideElementContent(
                                    element = element,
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
private fun AnimatedSlideElementWrapper(
    element: SlideElement,
    revealedStep: Int,
    content: @Composable () -> Unit
) {
    val step = element.animationStep
    if (step == null) {
        content()
        return
    }
    val enter = when (element.animationEffect) {
        SlideAnimationEffect.FLY_IN -> fadeIn(tween(280)) + slideInVertically(tween(320)) { it / 3 }
        SlideAnimationEffect.ZOOM_IN -> fadeIn(tween(280)) + scaleIn(tween(320), initialScale = 0.78f)
        SlideAnimationEffect.WIPE_IN -> fadeIn(tween(260)) + expandHorizontally(tween(320))
        SlideAnimationEffect.FADE_IN,
        SlideAnimationEffect.NONE -> fadeIn(tween(320))
    }
    AnimatedVisibility(
        visible = revealedStep >= step,
        enter = enter
    ) {
        content()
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
            val effectiveFillArgb = element.fillStyle?.solidColorArgb ?: element.backgroundColorArgb
            val shapeBg = effectiveFillArgb?.let { Color(it) } ?: Color.Transparent
            val borderMod = element.borderColorArgb?.let {
                Modifier.border(
                    width = (element.borderWidthDp * fontScale).coerceIn(0.5f, 6f).dp,
                    color = Color(it),
                    shape = shape
                )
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

            val padL = (element.paddingLeftPt * fontScale).coerceIn(1f, 32f).dp
            val padR = (element.paddingRightPt * fontScale).coerceIn(1f, 32f).dp
            val padT = (element.paddingTopPt * fontScale).coerceIn(1f, 32f).dp
            val padB = (element.paddingBottomPt * fontScale).coerceIn(1f, 32f).dp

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
                            .drawBehind {
                                if (size.width > 0f && size.height > 0f) {
                                    val matrix = Matrix().apply {
                                        setScale(size.width / 1000f, size.height / 1000f)
                                    }
                                    val scaled = android.graphics.Path(customPath).apply {
                                        transform(matrix)
                                    }
                                    val composePath = scaled.asComposePath()
                                    val fill = element.fillStyle
                                    if (customFillBitmap != null && !customFillBitmap.isRecycled) {
                                        clipPath(composePath) {
                                            drawImage(
                                                image = customFillBitmap.asImageBitmap(),
                                                dstSize = IntSize(
                                                    size.width.roundToInt().coerceAtLeast(1),
                                                    size.height.roundToInt().coerceAtLeast(1)
                                                )
                                            )
                                        }
                                    } else if (fill != null && fill.gradientStops.isNotEmpty()) {
                                        buildFillBrush(fill, size)?.let { brush ->
                                            drawPath(path = composePath, brush = brush, style = Fill)
                                        }
                                    } else if (shapeBg != Color.Transparent) {
                                        drawPath(path = composePath, color = shapeBg, style = Fill)
                                    }
                                    element.borderColorArgb?.let { borderArgb ->
                                        drawPath(
                                            path = composePath,
                                            color = Color(borderArgb),
                                            style = Stroke(
                                                width = (element.borderWidthDp * fontScale)
                                                    .coerceIn(0.5f, 6f)
                                                    .dp
                                                    .toPx()
                                            )
                                        )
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
    }
}
