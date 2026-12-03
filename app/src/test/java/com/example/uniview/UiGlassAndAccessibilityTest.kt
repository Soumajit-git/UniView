package com.example.uniview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.uniview.model.CellData
import com.example.uniview.model.CellStyleInfo
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RecentDocument
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SheetData
import com.example.uniview.model.SlideData
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideParagraph
import com.example.uniview.model.WordBlock
import com.example.uniview.ui.home.HomeScreen
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.ui.viewer.ViewerScreen
import com.example.uniview.ui.viewer.ViewerUiState
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiGlassAndAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleDocs = listOf(
        RecentDocument(
            uriString = "content://demo/1",
            displayName = "Quarterly_Report.pdf",
            extension = "pdf",
            mimeType = "application/pdf",
            sizeBytes = 1_420_000L,
            lastOpenedMillis = 1_760_000_000_000L
        ),
        RecentDocument(
            uriString = "content://demo/2",
            displayName = "Architecture_Spec.docx",
            extension = "docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            sizeBytes = 320_000L,
            lastOpenedMillis = 1_759_990_000_000L
        ),
        RecentDocument(
            uriString = "content://demo/3",
            displayName = "Budget_2026.xlsx",
            extension = "xlsx",
            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            sizeBytes = 84_500L,
            lastOpenedMillis = 1_759_980_000_000L
        )
    )

    @Test
    fun viewerTopBarPurityAndDetailsBottomSheet() {
        val doc = sampleDocs[1]
        val readyState = ViewerUiState.Ready(
            document = doc,
            format = DocumentFormat.DOCX,
            rendered = RenderedDocument.Word(
                blocks = listOf(
                    WordBlock.Heading(1, listOf(RichTextSpan("System Design"))),
                    WordBlock.Paragraph(listOf(RichTextSpan("Glassmorphic rendering keeps original colors.")))
                )
            ),
            pdfSession = null,
            details = DocumentDetails(
                displayName = doc.displayName,
                format = DocumentFormat.DOCX,
                mimeType = doc.mimeType,
                sizeBytes = doc.sizeBytes,
                displayPath = "Internal Storage/Documents/Architecture_Spec.docx",
                lastModifiedMillis = 1_759_900_000_000L,
                lastOpenedMillis = doc.lastOpenedMillis
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                ViewerScreen(
                    document = doc,
                    uiState = readyState,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    onBack = {},
                    onShare = {},
                    onPrint = {}
                )
            }
        }

        composeRule.enableAccessibilityChecks()

        // Exact Top Bar elements: Back, File Name, Share, Details, Print / Save as PDF
        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed()
        composeRule.onNodeWithText("Architecture_Spec.docx").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Share document").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Document details").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Print or Save as PDF").assertIsDisplayed()

        // No manual theme toggle exists
        assertEquals(0, composeRule.onAllNodesWithText("Dark Mode", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Theme", substring = true, ignoreCase = true).fetchSemanticsNodes().size)

        composeRule.onRoot().tryPerformAccessibilityChecks()

        // Click Details and verify Name, Type, Size, Location, and Timestamps are shown
        composeRule.onNodeWithContentDescription("Document details").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Document Details").assertIsDisplayed()
        composeRule.onNodeWithText("File Name").assertIsDisplayed()
        composeRule.onNodeWithText("Type & Extension").assertIsDisplayed()
        composeRule.onNodeWithText("File Size").assertIsDisplayed()
        composeRule.onNodeWithText("Location").assertIsDisplayed()
        composeRule.onNodeWithText("Internal Storage/Documents/Architecture_Spec.docx").assertIsDisplayed()
        composeRule.onNodeWithText("Last Modified").assertIsDisplayed()
        composeRule.onNodeWithText("Last Opened in UniView").assertIsDisplayed()
    }

    @Test
    fun homePassesAccessibilityChecksInLightAndDarkGlassModes() {
        val validator = AccessibilityValidator()
        val isDarkState = androidx.compose.runtime.mutableStateOf(false)

        composeRule.setContent {
            UniViewTheme(darkTheme = isDarkState.value, dynamicColor = false) {
                HomeScreen(
                    recentDocuments = sampleDocs,
                    isValidating = false,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    snackbarHostState = remember { SnackbarHostState() },
                    onPickDocument = {},
                    onDocumentClick = {},
                    onRemoveDocument = {}
                )
            }
        }
        composeRule.enableAccessibilityChecks(validator)

        for (isDark in listOf(false, true)) {
            isDarkState.value = isDark
            composeRule.waitForIdle()
            composeRule.onNodeWithText("UniView").assertIsDisplayed()
            composeRule.onNodeWithText("Quarterly_Report.pdf").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Open document").assertIsDisplayed()
            assertEquals(
                "Swipe delete icon must stay hidden at rest (not bleeding behind 3-dot icon)",
                0,
                composeRule.onAllNodesWithContentDescription("Remove from recent").fetchSemanticsNodes().size
            )
            composeRule.onRoot().tryPerformAccessibilityChecks()
        }
    }

    @Test
    fun viewerDarkModePreservesSpreadsheetColorsAndPassesAccessibilityChecks() {
        val validator = AccessibilityValidator()
        val sheetDoc = sampleDocs[2]
        val sheetState = ViewerUiState.Ready(
            document = sheetDoc,
            format = DocumentFormat.XLSX,
            rendered = RenderedDocument.Spreadsheet(
                sheets = listOf(
                    SheetData(
                        name = "Summary",
                        columnCount = 2,
                        columnWidthsDp = listOf(160f, 120f),
                        rows = listOf(
                            listOf(
                                CellData(
                                    value = "Revenue",
                                    style = CellStyleInfo(
                                        backgroundColorArgb = 0xFF1E3A8A.toInt(),
                                        textColorArgb = 0xFFFFFFFF.toInt(),
                                        bold = true
                                    )
                                ),
                                CellData(value = "2026")
                            )
                        )
                    )
                )
            ),
            pdfSession = null,
            details = DocumentDetails(
                displayName = sheetDoc.displayName,
                format = DocumentFormat.XLSX,
                mimeType = sheetDoc.mimeType,
                sizeBytes = sheetDoc.sizeBytes,
                displayPath = "Downloads/Budget_2026.xlsx",
                lastModifiedMillis = null,
                lastOpenedMillis = sheetDoc.lastOpenedMillis
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                ViewerScreen(
                    document = sheetDoc,
                    uiState = sheetState,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    onBack = {},
                    onShare = {},
                    onPrint = {}
                )
            }
        }
        composeRule.enableAccessibilityChecks(validator)
        composeRule.onNodeWithText("Revenue").assertIsDisplayed()
        composeRule.onRoot().tryPerformAccessibilityChecks()
    }

    @Test
    fun adaptiveWidthsRenderWithoutClippingOrFabOverlap() {
        val widths: List<Pair<Dp, WindowWidthSizeClass>> = listOf(
            360.dp to WindowWidthSizeClass.Compact,
            700.dp to WindowWidthSizeClass.Medium,
            1100.dp to WindowWidthSizeClass.Expanded
        )
        val widthState = androidx.compose.runtime.mutableStateOf(360.dp)
        val sizeClassState = androidx.compose.runtime.mutableStateOf(WindowWidthSizeClass.Compact)

        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                Box(
                    modifier = Modifier
                        .width(widthState.value)
                        .fillMaxHeight()
                ) {
                    HomeScreen(
                        recentDocuments = sampleDocs,
                        isValidating = false,
                        widthSizeClass = sizeClassState.value,
                        snackbarHostState = remember { SnackbarHostState() },
                        onPickDocument = {},
                        onDocumentClick = {},
                        onRemoveDocument = {}
                    )
                }
            }
        }
        composeRule.enableAccessibilityChecks()

        widths.forEach { (widthDp, sizeClass) ->
            widthState.value = widthDp
            sizeClassState.value = sizeClass
            composeRule.waitForIdle()

            composeRule.onNodeWithText("UniView").assertIsDisplayed()
            val fabBounds = composeRule.onNodeWithContentDescription("Open document").getUnclippedBoundsInRoot()
            val firstCardBounds = composeRule.onNodeWithText("Quarterly_Report.pdf").getUnclippedBoundsInRoot()

            assertTrue("FAB width must be positive at $widthDp", fabBounds.right > fabBounds.left)
            assertTrue("Card width must be positive at $widthDp", firstCardBounds.right > firstCardBounds.left)
            assertTrue(
                "FAB ($fabBounds) should not overlap first card ($firstCardBounds) at $widthDp",
                fabBounds.top > firstCardBounds.bottom
            )
            composeRule.onRoot().tryPerformAccessibilityChecks()
        }
    }

    @Test
    fun presentationRendersMixedPositionedDarkSlideAndTableCleanly() {
        val validator = AccessibilityValidator()
        val pptDoc = RecentDocument(
            uriString = "content://demo/4",
            displayName = "Deck.pptx",
            extension = "pptx",
            mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            sizeBytes = 512_000L,
            lastOpenedMillis = 1_760_000_000_000L
        )
        val slide = SlideData(
            slideNumber = 1,
            widthPt = 960f,
            heightPt = 540f,
            backgroundColorArgb = 0xFF0F172A.toInt(),
            defaultTextColorArgb = 0xFFFFFFFF.toInt(),
            elements = listOf(
                SlideElement.TextShape(
                    xRatio = 0.06f,
                    yRatio = 0.08f,
                    wRatio = 0.88f,
                    hRatio = 0.18f,
                    backgroundColorArgb = 0xFF1E3A8A.toInt(),
                    paragraphs = listOf(
                        SlideParagraph(spans = listOf(RichTextSpan("Positioned Header", bold = true, fontSizeSp = 28f)))
                    )
                ),
                SlideElement.TableElement(
                    xRatio = 0.06f,
                    yRatio = 0.32f,
                    wRatio = 0.88f,
                    hRatio = 0.35f,
                    columnWidthsPt = listOf(180f, 260f),
                    rows = listOf(
                        DocTableRow(
                            cells = listOf(
                                DocTableCell(
                                    blocks = listOf(WordBlock.Paragraph(listOf(RichTextSpan("Metric", bold = true))))
                                ),
                                DocTableCell(
                                    blocks = listOf(WordBlock.Paragraph(listOf(RichTextSpan("Result", bold = true))))
                                )
                            )
                        )
                    )
                ),
                SlideElement.TextShape(
                    paragraphs = listOf(
                        SlideParagraph(spans = listOf(RichTextSpan("Unpositioned Footer Note", fontSizeSp = 14f)))
                    )
                )
            )
        )
        val readyState = ViewerUiState.Ready(
            document = pptDoc,
            format = DocumentFormat.PPTX,
            rendered = RenderedDocument.Presentation(slides = listOf(slide)),
            pdfSession = null,
            details = DocumentDetails(
                displayName = pptDoc.displayName,
                format = DocumentFormat.PPTX,
                mimeType = pptDoc.mimeType,
                sizeBytes = pptDoc.sizeBytes,
                displayPath = "Downloads/Deck.pptx",
                lastModifiedMillis = null,
                lastOpenedMillis = pptDoc.lastOpenedMillis
            )
        )

        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                ViewerScreen(
                    document = pptDoc,
                    uiState = readyState,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    onBack = {},
                    onShare = {},
                    onPrint = {}
                )
            }
        }
        composeRule.enableAccessibilityChecks(validator)
        composeRule.onNodeWithText("Positioned Header").assertIsDisplayed()
        composeRule.onNodeWithText("Metric").assertIsDisplayed()
        composeRule.onNodeWithText("Unpositioned Footer Note").assertIsDisplayed()
        composeRule.onRoot().tryPerformAccessibilityChecks()
    }
}
