package com.example.uniview.ui.viewer.renderers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.WordBlock

@Composable
internal fun WordDocumentViewImpl(
    document: RenderedDocument.Word,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (!document.hasAnyContent) {
        EmptyRenderedDocumentMessage("This document has no readable content.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    val maxPaneWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp
    val paperBgArgb = document.pageBackgroundFill?.solidColorArgb ?: document.pageBackgroundColorArgb
    val paperBg = paperBgArgb?.let { Color(it) } ?: PaperBackground
    val sheetInkColor = paperBgArgb?.let(::contrastingTextColor) ?: PaperInk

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
                verticalArrangement = if (document.positionedPages.isNotEmpty()) {
                    Arrangement.spacedBy(12.dp)
                } else {
                    Arrangement.Top
                },
                contentPadding = PaddingValues(
                    start = if (widthSizeClass == WindowWidthSizeClass.Compact) 10.dp else 24.dp,
                    end = if (widthSizeClass == WindowWidthSizeClass.Compact) 10.dp else 24.dp,
                    top = contentPadding.calculateTopPadding() + 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 32.dp
                )
            ) {
                if (document.positionedPages.isNotEmpty()) {
                    if (document.headerBlocks.isNotEmpty()) {
                        item(key = "positioned_header") {
                            Surface(
                                color = paperBg,
                                shape = RoundedCornerShape(10.dp),
                                shadowElevation = 1.dp,
                                border = BorderStroke(0.5.dp, PaperGridBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    document.headerBlocks.forEach { block ->
                                        WordBlockItem(
                                            block = block,
                                            defaultInkColor = sheetInkColor.copy(alpha = 0.78f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    itemsIndexed(
                        items = document.positionedPages,
                        key = { _, page -> "page_${page.slideNumber}" }
                    ) { _, page ->
                        val pageAspect = (page.widthPt / page.heightPt).coerceIn(0.4f, 3.0f)
                        SlideCanvasSurface(
                            slide = page,
                            revealedStep = Int.MAX_VALUE,
                            backgroundFillOverride = document.pageBackgroundFill,
                            shapeCornerDp = 10.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(pageAspect)
                        )
                    }

                    if (document.footerBlocks.isNotEmpty()) {
                        item(key = "positioned_footer") {
                            Surface(
                                color = paperBg,
                                shape = RoundedCornerShape(10.dp),
                                shadowElevation = 1.dp,
                                border = BorderStroke(0.5.dp, PaperGridBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    document.footerBlocks.forEach { block ->
                                        WordBlockItem(
                                            block = block,
                                            defaultInkColor = sheetInkColor.copy(alpha = 0.78f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item(key = "paper_sheet_container") {
                        Surface(
                            color = paperBg,
                            shape = RoundedCornerShape(10.dp),
                            shadowElevation = 2.dp,
                            border = BorderStroke(0.5.dp, PaperGridBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                if (document.pageBackgroundFill != null) {
                                    FillStyleBackground(
                                        fill = document.pageBackgroundFill,
                                        fallbackColor = paperBg,
                                        modifier = Modifier.matchParentSize()
                                    )
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            horizontal = if (widthSizeClass == WindowWidthSizeClass.Compact) 18.dp else 36.dp,
                                            vertical = 24.dp
                                        ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (document.headerBlocks.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            document.headerBlocks.forEach { block ->
                                                WordBlockItem(
                                                    block = block,
                                                    defaultInkColor = sheetInkColor.copy(alpha = 0.78f)
                                                )
                                            }
                                        }
                                        HorizontalDivider(
                                            thickness = 0.5.dp,
                                            color = PaperGridBorder.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(bottom = 4.dp)
                                        )
                                    }

                                    document.blocks.forEach { block ->
                                        WordBlockItem(
                                            block = block,
                                            defaultInkColor = sheetInkColor
                                        )
                                    }

                                    if (document.footerBlocks.isNotEmpty()) {
                                        HorizontalDivider(
                                            thickness = 0.5.dp,
                                            color = PaperGridBorder.copy(alpha = 0.75f),
                                            modifier = Modifier.padding(top = 6.dp)
                                        )
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            document.footerBlocks.forEach { block ->
                                                WordBlockItem(
                                                    block = block,
                                                    defaultInkColor = sheetInkColor.copy(alpha = 0.78f)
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
    }
}

@Composable
private fun WordBlockItem(
    block: WordBlock,
    defaultInkColor: Color = PaperInk
) {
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
            val fallbackInk = block.backgroundColorArgb?.let { contrastingTextColor(it) } ?: defaultInkColor
            val annotated = remember(block.spans) { buildRichAnnotatedString(block.spans) }
            Text(
                text = annotated,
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
                Modifier
                    .drawBehind {
                        drawRect(
                            color = Color(colorArgb),
                            topLeft = Offset.Zero,
                            size = Size(3.dp.toPx(), size.height)
                        )
                    }
                    .padding(start = 12.dp)
            } ?: Modifier

            val scrollMod = if (block.isCodeBlock) {
                Modifier.horizontalScroll(rememberScrollState())
            } else {
                Modifier
            }
            val fallbackInk = block.backgroundColorArgb?.let { contrastingTextColor(it) } ?: defaultInkColor
            val lineHeightSp = (15f * block.lineSpacingMultiplier.coerceIn(0.85f, 3.0f)).sp
            val textIndent = when {
                block.firstLineIndentDp > 0.5f -> TextIndent(
                    firstLine = block.firstLineIndentDp.coerceAtMost(72f).sp,
                    restLine = 0.sp
                )
                block.firstLineIndentDp < -0.5f && block.listMarker == null -> TextIndent(
                    firstLine = 0.sp,
                    restLine = (-block.firstLineIndentDp).coerceAtMost(48f).sp
                )
                else -> null
            }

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
                val annotated = remember(block.spans) { buildRichAnnotatedString(block.spans) }
                Text(
                    text = annotated,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = lineHeightSp,
                        fontFamily = if (block.isCodeBlock) FontFamily.Monospace else FontFamily.Default,
                        textIndent = textIndent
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
            val maxCols = block.rows.maxOfOrNull { row ->
                row.cells.sumOf { it.colSpan.coerceAtLeast(1) }
            } ?: 1
            EmbeddedRichTableCard(
                rows = block.rows,
                columnWidthsPt = block.columnWidthsPt,
                fitToContainerWidth = maxCols <= 6,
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
