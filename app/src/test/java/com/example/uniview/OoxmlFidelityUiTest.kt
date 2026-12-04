package com.example.uniview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.uniview.model.CellData
import com.example.uniview.model.CellStyleInfo
import com.example.uniview.model.ChartSeries
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.FillStyle
import com.example.uniview.model.GradientStop
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SheetChart
import com.example.uniview.model.SheetData
import com.example.uniview.model.SheetImage
import com.example.uniview.model.SlideAnimationEffect
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideInteractiveTrigger
import com.example.uniview.model.SlideParagraph
import com.example.uniview.model.SlideTransitionType
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.ui.viewer.PresentationDocumentView
import com.example.uniview.ui.viewer.SpreadsheetDocumentView
import com.example.uniview.ui.viewer.WordDocumentView
import com.example.uniview.ui.viewer.renderers.BitmapDecodeCache
import com.example.uniview.ui.viewer.renderers.decodeSampledBitmap
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OoxmlFidelityUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val samplePngBytes: ByteArray by lazy {
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawColor(Color.parseColor("#2563EB"))
        ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun wordViewRendersBackgroundHeadersFootersIndentSuperSubAndRowSpannedTable() {
        val doc = RenderedDocument.Word(
            pageBackgroundColorArgb = 0xFF0F172A.toInt(),
            pageBackgroundFill = FillStyle(
                solidColorArgb = 0xFF0F172A.toInt(),
                gradientStops = listOf(
                    GradientStop(0f, 0xFF0F172A.toInt()),
                    GradientStop(1f, 0xFF1E3A8A.toInt())
                ),
                gradientAngleDeg = 135f
            ),
            headerBlocks = listOf(
                WordBlock.Paragraph(spans = listOf(RichTextSpan("Confidential Header")))
            ),
            footerBlocks = listOf(
                WordBlock.Paragraph(spans = listOf(RichTextSpan("Page 1 Footer")))
            ),
            blocks = listOf(
                WordBlock.Paragraph(
                    spans = listOf(
                        RichTextSpan("Water "),
                        RichTextSpan("H"),
                        RichTextSpan("2", subscript = true),
                        RichTextSpan("O"),
                        RichTextSpan("[1]", superscript = true)
                    ),
                    lineSpacingMultiplier = 1.5f,
                    firstLineIndentDp = 18f
                ),
                WordBlock.Table(
                    columnWidthsPt = listOf(120f, 160f),
                    rows = listOf(
                        DocTableRow(
                            cells = listOf(
                                DocTableCell(
                                    blocks = listOf(WordBlock.Paragraph(listOf(RichTextSpan("Merged RowSpan")))),
                                    backgroundColorArgb = 0xFFE2E8F0.toInt(),
                                    rowSpan = 2,
                                    verticalAlign = SlideVerticalAlign.CENTER
                                ),
                                DocTableCell(
                                    blocks = listOf(WordBlock.Paragraph(listOf(RichTextSpan("Top Right")))),
                                    backgroundColorArgb = 0xFFFFFFFF.toInt()
                                )
                            )
                        ),
                        DocTableRow(
                            cells = listOf(
                                DocTableCell(
                                    blocks = emptyList(),
                                    verticalMergeContinue = true
                                ),
                                DocTableCell(
                                    blocks = listOf(WordBlock.Paragraph(listOf(RichTextSpan("Bottom Right")))),
                                    backgroundColorArgb = 0xFFF8FAFC.toInt(),
                                    verticalAlign = SlideVerticalAlign.BOTTOM
                                )
                            )
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                WordDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Confidential Header").assertIsDisplayed()
        composeRule.onNodeWithText("Water H2O[1]").assertIsDisplayed()
        composeRule.onNodeWithText("Merged RowSpan").assertIsDisplayed()
        composeRule.onNodeWithText("Bottom Right").assertIsDisplayed()
        composeRule.onNodeWithText("Page 1 Footer").assertIsDisplayed()
    }

    @Test
    fun spreadsheetViewRendersFrozenPanesFormattedNumbersRotationAndEmbeddedImages() {
        val sheet = SheetData(
            name = "Summary",
            columnCount = 3,
            frozenRowCount = 1,
            frozenColCount = 1,
            rowHeightsDp = mapOf(0 to 42f, 1 to 48f),
            rows = listOf(
                listOf(
                    CellData("Metric", CellStyleInfo(bold = true, backgroundColorArgb = 0xFF1E3A8A.toInt(), textColorArgb = 0xFFFFFFFF.toInt())),
                    CellData("Revenue", CellStyleInfo(bold = true, align = DocTextAlign.CENTER)),
                    CellData("Growth", CellStyleInfo(bold = true, rotationDeg = 15f, wrapText = false))
                ),
                listOf(
                    CellData("Q1", CellStyleInfo(verticalAlign = SlideVerticalAlign.TOP)),
                    CellData("$1,250.00", CellStyleInfo(align = DocTextAlign.END, numberFormat = "$#,##0.00")),
                    CellData("18.50%", CellStyleInfo(align = DocTextAlign.END, verticalAlign = SlideVerticalAlign.BOTTOM))
                )
            ),
            embeddedImages = listOf(
                SheetImage(bytes = samplePngBytes, col = 0, row = 2, widthDp = 160f, heightDp = 120f)
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                SpreadsheetDocumentView(
                    document = RenderedDocument.Spreadsheet(sheets = listOf(sheet)),
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Metric").assertIsDisplayed()
        composeRule.onNodeWithText("$1,250.00").assertIsDisplayed()
        composeRule.onNodeWithText("18.50%").assertIsDisplayed()
        composeRule.onNodeWithText("Embedded Images & Charts").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Worksheet image").assertIsDisplayed()
    }

    @Test
    fun presentationViewRendersGradientCustomPathAndClickRevealAnimations() {
        val doc = RenderedDocument.Presentation(
            slides = listOf(
                SlideData(
                    slideNumber = 1,
                    backgroundColorArgb = 0xFF0F172A.toInt(),
                    backgroundFill = FillStyle(
                        solidColorArgb = 0xFF0F172A.toInt(),
                        gradientStops = listOf(
                            GradientStop(0f, 0xFF0F172A.toInt()),
                            GradientStop(1f, 0xFF1D4ED8.toInt())
                        ),
                        gradientAngleDeg = 90f
                    ),
                    transitionType = SlideTransitionType.FADE,
                    transitionDurationMs = 500,
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = 0.08f,
                            yRatio = 0.08f,
                            wRatio = 0.84f,
                            hRatio = 0.22f,
                            rotationDeg = 4f,
                            flipH = true,
                            customSvgPathData = "M 0 0 L 1000 0 L 920 1000 L 0 1000 Z",
                            fillStyle = FillStyle(
                                solidColorArgb = 0xFF2563EB.toInt(),
                                gradientStops = listOf(
                                    GradientStop(0f, 0xFF2563EB.toInt()),
                                    GradientStop(1f, 0xFF0EA5E9.toInt())
                                ),
                                gradientAngleDeg = 45f
                            ),
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Always Visible Title", bold = true)))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "2",
                            xRatio = 0.08f,
                            yRatio = 0.38f,
                            wRatio = 0.84f,
                            hRatio = 0.20f,
                            animationStep = 1,
                            animationEffect = SlideAnimationEffect.FLY_IN,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("First Animated Bullet")))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "3",
                            xRatio = 0.08f,
                            yRatio = 0.62f,
                            wRatio = 0.84f,
                            hRatio = 0.20f,
                            animationStep = 2,
                            animationEffect = SlideAnimationEffect.ZOOM_IN,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Second Animated Bullet")))
                            )
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                PresentationDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Always Visible Title").assertIsDisplayed()
        composeRule.onNodeWithText("First Animated Bullet").assertDoesNotExist()
        composeRule.onNodeWithText("Second Animated Bullet").assertDoesNotExist()
        composeRule.onNodeWithText("Step 0 / 2", substring = true).assertIsDisplayed()

        // Tap slide to advance to Step 1
        composeRule.onNodeWithText("Always Visible Title").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Step 1 / 2", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("First Animated Bullet").assertIsDisplayed()
        composeRule.onNodeWithText("Second Animated Bullet").assertDoesNotExist()

        // Tap Show All to reveal remaining animated elements
        composeRule.onNodeWithText("Show All").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Step 2 / 2", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Second Animated Bullet").assertIsDisplayed()

        // Tap Reset to return to Step 0
        composeRule.onNodeWithText("Reset").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Step 0 / 2", substring = true).assertIsDisplayed()
    }

    @Test
    fun bitmapDecodeCacheDownsamplesAndReusesBitmaps() {
        BitmapDecodeCache.clear()
        val hugeBmp = Bitmap.createBitmap(2400, 1600, Bitmap.Config.ARGB_8888)
        Canvas(hugeBmp).drawColor(Color.parseColor("#0EA5E9"))
        val hugePng = ByteArrayOutputStream().use { out ->
            hugeBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            hugeBmp.recycle()
            out.toByteArray()
        }

        val first = decodeSampledBitmap(hugePng, maxDimPx = 1024)
        assertNotNull(first)
        assertTrue("Expected downsampled width <= 1024, was ${first!!.width}", first.width <= 1024)
        assertTrue("Expected downsampled height <= 1024, was ${first.height}", first.height <= 1024)

        val second = decodeSampledBitmap(hugePng, maxDimPx = 1024)
        assertSame("Expected cache hit returning identical Bitmap instance", first, second)
    }

    @Test
    fun spreadsheetViewRendersVerticallyMergedCellsAcrossRows() {
        val sheet = SheetData(
            name = "VerticalMerge",
            columnCount = 2,
            rows = listOf(
                listOf(
                    CellData(
                        value = "Spanning Group",
                        style = CellStyleInfo(bold = true, verticalAlign = SlideVerticalAlign.CENTER),
                        rowSpan = 2
                    ),
                    CellData(value = "Row 1 Item")
                ),
                listOf(
                    CellData(value = "", isMergedShadow = true),
                    CellData(value = "Row 2 Item")
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                SpreadsheetDocumentView(
                    document = RenderedDocument.Spreadsheet(sheets = listOf(sheet)),
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Spanning Group").assertIsDisplayed()
        composeRule.onNodeWithText("Row 1 Item").assertIsDisplayed()
        composeRule.onNodeWithText("Row 2 Item").assertIsDisplayed()
    }

    @Test
    fun presentationViewRendersBleedShapesAndPositionedImages() {
        val doc = RenderedDocument.Presentation(
            slides = listOf(
                SlideData(
                    slideNumber = 1,
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = -0.10f,
                            yRatio = 0.05f,
                            wRatio = 1.20f,
                            hRatio = 0.18f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Bleed Header")))
                            )
                        ),
                        SlideElement.ImageElement(
                            xRatio = 0.25f,
                            yRatio = 0.35f,
                            wRatio = 0.50f,
                            hRatio = 0.45f,
                            bytes = samplePngBytes
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                PresentationDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Bleed Header").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Slide image").assertIsDisplayed()
    }

    @Test
    fun presentationModeEntersFullscreenAndRevealsTimingStepsOnTap() {
        val doc = RenderedDocument.Presentation(
            slides = listOf(
                SlideData(
                    slideNumber = 1,
                    transitionType = SlideTransitionType.FADE,
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = 0.08f,
                            yRatio = 0.08f,
                            wRatio = 0.84f,
                            hRatio = 0.22f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Keynote Title", bold = true)))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "2",
                            xRatio = 0.08f,
                            yRatio = 0.36f,
                            wRatio = 0.84f,
                            hRatio = 0.20f,
                            animationStep = 1,
                            animationEffect = SlideAnimationEffect.FADE_IN,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Step One Point")))
                            )
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                PresentationDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Present").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Slide 1 / 1  •  Step 0 / 1").assertIsDisplayed()
        composeRule.onAllNodesWithText("Step One Point").assertCountEquals(0)

        composeRule.onAllNodesWithText("Keynote Title").onLast().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slide 1 / 1  •  Step 1 / 1").assertIsDisplayed()
        composeRule.onAllNodesWithText("Step One Point").assertCountEquals(1)

        composeRule.onNodeWithContentDescription("Exit presentation mode").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slide 1 of 1").assertIsDisplayed()
    }

    @Test
    fun spreadsheetViewSupportsCellInspectorSearchChartsAndAnnotations() {
        val sheet1 = SheetData(
            name = "Sales",
            tabColorArgb = 0xFF10B981.toInt(),
            columnCount = 2,
            showGridLines = false,
            rows = listOf(
                listOf(
                    CellData(
                        value = "420",
                        formula = "SUM(B1:B2)",
                        comment = "Verified Q1",
                        hyperlinkUrl = "#Details!A1",
                        style = CellStyleInfo(
                            dataBarFraction = 0.85f,
                            dataBarColorArgb = 0xFF2563EB.toInt(),
                            isHyperlink = true
                        )
                    ),
                    CellData(
                        value = "DeprecatedItem",
                        style = CellStyleInfo(strikethrough = true)
                    )
                )
            ),
            charts = listOf(
                SheetChart(
                    title = "Monthly Sales",
                    chartType = "bar",
                    series = listOf(
                        ChartSeries(
                            name = "Units",
                            categories = listOf("Jan", "Feb"),
                            values = listOf(100.0, 200.0),
                            colorArgb = 0xFF2563EB.toInt()
                        )
                    )
                )
            ),
            textAnnotations = listOf("Audit Callout")
        )
        val sheet2 = SheetData(
            name = "Details",
            columnCount = 1,
            rows = listOf(listOf(CellData("Target Detail Row")))
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                SpreadsheetDocumentView(
                    document = RenderedDocument.Spreadsheet(sheets = listOf(sheet1, sheet2)),
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        // Tap cell to inspect formula + comment + internal hyperlink
        composeRule.onNodeWithText("420").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("=SUM(B1:B2)  →  420", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Note: Verified Q1").assertIsDisplayed()

        // Search inside sheet
        composeRule.onNodeWithContentDescription("Search sheet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Find in Sales…").performTextInput("Deprecated")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1/1").assertIsDisplayed()

        // Click Open on internal #Details!A1 link to jump to Details tab
        composeRule.onNodeWithText("Open").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Target Detail Row").assertIsDisplayed()
    }

    @Test
    fun presentationViewRendersChartsDashedShapesHiddenBadgeOverviewAndSearch() {
        val doc = RenderedDocument.Presentation(
            slides = listOf(
                SlideData(
                    slideNumber = 1,
                    isHidden = true,
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = 0.05f,
                            yRatio = 0.05f,
                            wRatio = 0.45f,
                            hRatio = 0.35f,
                            borderColorArgb = 0xFFEF4444.toInt(),
                            isDashed = true,
                            paragraphs = listOf(
                                SlideParagraph(
                                    isBullet = true,
                                    bulletChar = "A.",
                                    bulletColorArgb = 0xFF10B981.toInt(),
                                    spans = listOf(RichTextSpan("First Slide Bullet"))
                                )
                            )
                        ),
                        SlideElement.ChartElement(
                            xRatio = 0.52f,
                            yRatio = 0.05f,
                            wRatio = 0.43f,
                            hRatio = 0.50f,
                            chart = SheetChart(
                                title = "Slide Revenue",
                                chartType = "bar",
                                series = listOf(
                                    ChartSeries(
                                        name = "2026",
                                        categories = listOf("Q1"),
                                        values = listOf(80.0),
                                        colorArgb = 0xFF2563EB.toInt()
                                    )
                                )
                            )
                        )
                    )
                ),
                SlideData(
                    slideNumber = 2,
                    notes = "Secret roadmap target",
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = 0.1f,
                            yRatio = 0.2f,
                            wRatio = 0.8f,
                            hRatio = 0.3f,
                            paragraphs = listOf(SlideParagraph(spans = listOf(RichTextSpan("Second Slide Finale"))))
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                PresentationDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        composeRule.onNodeWithText("Hidden Slide").assertIsDisplayed()
        composeRule.onNodeWithText("First Slide Bullet").assertIsDisplayed()
        composeRule.onNodeWithText("Slide Revenue").assertIsDisplayed()

        // Search slides & notes for slide 2's speaker note and jump to it
        composeRule.onNodeWithContentDescription("Search slides").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Search slides & notes…").performTextInput("roadmap")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1/1").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Next slide match").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slide 2 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Second Slide Finale").assertIsDisplayed()

        // Open Slide Overview and jump back to slide 1
        composeRule.onNodeWithContentDescription("Slide overview").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slide Overview (2)").assertIsDisplayed()
        composeRule.onNodeWithText("Hidden").assertIsDisplayed()
        composeRule.onAllNodesWithText("First Slide Bullet").onLast().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Slide 1 of 2").assertIsDisplayed()
    }

    @Test
    fun portraitPosterSwitchesInteractivePanelsWithoutOverlapping() {
        val doc = RenderedDocument.Presentation(
            slides = listOf(
                SlideData(
                    slideNumber = 1,
                    widthPt = 2383.875f,
                    heightPt = 3344.875f,
                    backgroundColorArgb = 0xFF0A192F.toInt(),
                    elements = listOf(
                        SlideElement.TextShape(
                            spId = "6",
                            xRatio = -0.99f,
                            yRatio = 0.09f,
                            wRatio = 1.37f,
                            hRatio = 0.81f,
                            customSvgPathData = "M 500 0 A 500 500 0 1 1 500 1000 A 500 500 0 1 1 500 0 Z M 500 228 A 272 272 0 1 0 500 772 A 272 272 0 1 0 500 228 Z",
                            paragraphs = emptyList()
                        ),
                        SlideElement.TextShape(
                            spId = "16",
                            xRatio = 0.04f,
                            yRatio = 0.24f,
                            wRatio = 0.24f,
                            hRatio = 0.04f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("ABSTRACT", fontSizeSp = 80f, textColorArgb = 0xFFFFFFFF.toInt())))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "17",
                            xRatio = 0.05f,
                            yRatio = 0.31f,
                            wRatio = 0.24f,
                            hRatio = 0.04f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("INTRODUCTION", fontSizeSp = 80f, textColorArgb = 0xFFFFFFFF.toInt())))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "3",
                            xRatio = 0.40f,
                            yRatio = 0.26f,
                            wRatio = 0.58f,
                            hRatio = 0.49f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("First Panel Content", fontSizeSp = 72f, textColorArgb = 0xFFAFEBFF.toInt())))
                            )
                        ),
                        SlideElement.TextShape(
                            spId = "35",
                            xRatio = 0.40f,
                            yRatio = 0.26f,
                            wRatio = 0.58f,
                            hRatio = 0.49f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("Second Panel Content", fontSizeSp = 72f, textColorArgb = 0xFFAFEBFF.toInt())))
                            )
                        )
                    ),
                    interactiveTriggers = listOf(
                        SlideInteractiveTrigger(
                            triggerSpId = "16",
                            enterSpIds = listOf("3")
                        ),
                        SlideInteractiveTrigger(
                            triggerSpId = "17",
                            enterSpIds = listOf("35"),
                            exitSpIds = listOf("3")
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                PresentationDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        // First interactive panel is visible by default; second overlapping panel is hidden
        composeRule.onNodeWithText("First Panel Content").assertIsDisplayed()
        composeRule.onNodeWithText("Second Panel Content").assertDoesNotExist()

        // Tap the trigger button on the slide (or chip) to switch sections
        composeRule.onAllNodesWithText("INTRODUCTION").onFirst().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Second Panel Content").assertIsDisplayed()
        composeRule.onNodeWithText("First Panel Content").assertDoesNotExist()
    }

    @Test
    fun wordViewRendersPositionedPagesWithWatermarkAndSideBySideColumns() {
        val doc = RenderedDocument.Word(
            pageBackgroundFill = FillStyle(
                imageBytes = samplePngBytes,
                imageAlpha = 0.2f,
                imageFitCenter = true
            ),
            blocks = listOf(
                WordBlock.Paragraph(spans = listOf(RichTextSpan("CONTACT"))),
                WordBlock.Paragraph(spans = listOf(RichTextSpan("SUMMARY")))
            ),
            positionedPages = listOf(
                SlideData(
                    slideNumber = 1,
                    widthPt = 595.3f,
                    heightPt = 841.9f,
                    elements = listOf(
                        SlideElement.TextShape(
                            xRatio = 0f,
                            yRatio = 0.08f,
                            wRatio = 1f,
                            hRatio = 0.16f,
                            backgroundColorArgb = 0xFF8AB8FF.toInt(),
                            paragraphs = emptyList()
                        ),
                        SlideElement.TextShape(
                            xRatio = 0.04f,
                            yRatio = 0.30f,
                            wRatio = 0.30f,
                            hRatio = 0.08f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("CONTACT", fontSizeSp = 14f)))
                            )
                        ),
                        SlideElement.TextShape(
                            xRatio = 0.44f,
                            yRatio = 0.30f,
                            wRatio = 0.50f,
                            hRatio = 0.08f,
                            paragraphs = listOf(
                                SlideParagraph(spans = listOf(RichTextSpan("SUMMARY", fontSizeSp = 14f)))
                            )
                        )
                    )
                )
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                WordDocumentView(
                    document = doc,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    contentPadding = PaddingValues(0.dp)
                )
            }
        }

        val contactBounds = composeRule.onNodeWithText("CONTACT").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val summaryBounds = composeRule.onNodeWithText("SUMMARY").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected SUMMARY (${summaryBounds.left}) to render to the right of CONTACT (${contactBounds.right})",
            summaryBounds.left > contactBounds.right
        )
    }
}
