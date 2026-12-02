package com.example.uniview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.uniview.model.DocTableCell
import com.example.uniview.model.DocTableRow
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RecentDocument
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.WordBlock
import com.example.uniview.ui.home.HomeScreen
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.ui.viewer.ViewerScreen
import com.example.uniview.ui.viewer.ViewerUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadmeScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val showcaseDocs = listOf(
        RecentDocument(
            uriString = "content://uniview/demo/1",
            displayName = "Q4_Financial_Report.pdf",
            extension = "pdf",
            mimeType = "application/pdf",
            sizeBytes = 2_480_000L,
            lastOpenedMillis = 1_760_000_000_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/2",
            displayName = "Architecture_Spec_v2.docx",
            extension = "docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            sizeBytes = 428_500L,
            lastOpenedMillis = 1_759_996_400_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/3",
            displayName = "Operating_Budget_2026.xlsx",
            extension = "xlsx",
            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            sizeBytes = 194_200L,
            lastOpenedMillis = 1_759_992_800_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/4",
            displayName = "Product_Roadmap_Deck.pptx",
            extension = "pptx",
            mimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            sizeBytes = 3_620_000L,
            lastOpenedMillis = 1_759_989_200_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/5",
            displayName = "Telemetry_Export.csv",
            extension = "csv",
            mimeType = "text/csv",
            sizeBytes = 64_120L,
            lastOpenedMillis = 1_759_985_600_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/6",
            displayName = "Release_Notes.md",
            extension = "md",
            mimeType = "text/markdown",
            sizeBytes = 12_840L,
            lastOpenedMillis = 1_759_982_000_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/7",
            displayName = "System_Manual.epub",
            extension = "epub",
            mimeType = "application/epub+zip",
            sizeBytes = 1_150_000L,
            lastOpenedMillis = 1_759_978_400_000L
        ),
        RecentDocument(
            uriString = "content://uniview/demo/8",
            displayName = "Project_Charter.odt",
            extension = "odt",
            mimeType = "application/vnd.oasis.opendocument.text",
            sizeBytes = 285_000L,
            lastOpenedMillis = 1_759_974_800_000L
        )
    )

    @Test
    fun captureHomeLightPhone() {
        composeRule.setContent {
            UniViewTheme(darkTheme = false, dynamicColor = false) {
                HomeScreen(
                    recentDocuments = showcaseDocs.take(6),
                    isValidating = false,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    snackbarHostState = remember { SnackbarHostState() },
                    onPickDocument = {},
                    onDocumentClick = {},
                    onRemoveDocument = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("UniView").assertIsDisplayed()
        composeRule.onNodeWithText("Q4_Financial_Report.pdf").assertIsDisplayed()

        saveScreenshot("home_light.png", captureAllWindowsBitmap())
    }

    @Test
    fun captureHomeDarkPhone() {
        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                HomeScreen(
                    recentDocuments = showcaseDocs.take(6),
                    isValidating = false,
                    widthSizeClass = WindowWidthSizeClass.Compact,
                    snackbarHostState = remember { SnackbarHostState() },
                    onPickDocument = {},
                    onDocumentClick = {},
                    onRemoveDocument = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("UniView").assertIsDisplayed()
        composeRule.onNodeWithText("Q4_Financial_Report.pdf").assertIsDisplayed()

        saveScreenshot("home_dark.png", captureAllWindowsBitmap())
    }

    @Test
    fun captureViewerWithDetailsSheetLightPhone() {
        val doc = showcaseDocs[1]
        val readyState = ViewerUiState.Ready(
            document = doc,
            format = DocumentFormat.DOCX,
            rendered = RenderedDocument.Word(
                blocks = listOf(
                    WordBlock.Heading(
                        level = 1,
                        spans = listOf(
                            RichTextSpan(
                                text = "UniView Rendering Architecture",
                                bold = true,
                                textColorArgb = 0xFF1E3A8A.toInt()
                            )
                        )
                    ),
                    WordBlock.Paragraph(
                        spans = listOf(
                            RichTextSpan("UniView preserves "),
                            RichTextSpan("true-to-source typography", bold = true),
                            RichTextSpan(", inline cell shading, alignment, and multi-column structure across Office, OpenDocument, PDF, and plain-text formats.")
                        ),
                        spacingAfterDp = 12f
                    ),
                    WordBlock.Table(
                        rows = listOf(
                            DocTableRow(
                                cells = listOf(
                                    DocTableCell(
                                        blocks = listOf(
                                            WordBlock.Paragraph(
                                                spans = listOf(RichTextSpan("Module", bold = true, textColorArgb = 0xFFFFFFFF.toInt())),
                                                spacingAfterDp = 0f
                                            )
                                        ),
                                        backgroundColorArgb = 0xFF1E3A8A.toInt(),
                                        borderColorArgb = 0xFFCBD5E1.toInt()
                                    ),
                                    DocTableCell(
                                        blocks = listOf(
                                            WordBlock.Paragraph(
                                                spans = listOf(RichTextSpan("Engine", bold = true, textColorArgb = 0xFFFFFFFF.toInt())),
                                                spacingAfterDp = 0f
                                            )
                                        ),
                                        backgroundColorArgb = 0xFF1E3A8A.toInt(),
                                        borderColorArgb = 0xFFCBD5E1.toInt()
                                    )
                                )
                            ),
                            DocTableRow(
                                cells = listOf(
                                    DocTableCell(
                                        blocks = listOf(
                                            WordBlock.Paragraph(
                                                spans = listOf(RichTextSpan("DOCX / XLSX / PPTX")),
                                                spacingAfterDp = 0f
                                            )
                                        ),
                                        backgroundColorArgb = 0xFFF8FAFC.toInt(),
                                        borderColorArgb = 0xFFCBD5E1.toInt()
                                    ),
                                    DocTableCell(
                                        blocks = listOf(
                                            WordBlock.Paragraph(
                                                spans = listOf(RichTextSpan("Streaming OOXML", bold = true, textColorArgb = 0xFF0F766E.toInt())),
                                                align = DocTextAlign.START,
                                                spacingAfterDp = 0f
                                            )
                                        ),
                                        backgroundColorArgb = 0xFFF8FAFC.toInt(),
                                        borderColorArgb = 0xFFCBD5E1.toInt()
                                    )
                                )
                            )
                        )
                    )
                )
            ),
            pdfSession = null,
            details = DocumentDetails(
                displayName = doc.displayName,
                format = DocumentFormat.DOCX,
                mimeType = doc.mimeType,
                sizeBytes = doc.sizeBytes,
                displayPath = "Internal Storage/Documents/Architecture_Spec_v2.docx",
                lastModifiedMillis = 1_759_996_200_000L,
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
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Document details").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Document Details").assertIsDisplayed()

        saveScreenshot("viewer_details_light.png", captureAllWindowsBitmap())
    }

    @Test
    @Config(qualifiers = "w1100dp-h750dp-xhdpi")
    fun captureTabletExpandedDark() {
        composeRule.setContent {
            UniViewTheme(darkTheme = true, dynamicColor = false) {
                HomeScreen(
                    recentDocuments = showcaseDocs,
                    isValidating = false,
                    widthSizeClass = WindowWidthSizeClass.Expanded,
                    snackbarHostState = remember { SnackbarHostState() },
                    onPickDocument = {},
                    onDocumentClick = {},
                    onRemoveDocument = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("UniView").assertIsDisplayed()
        composeRule.onNodeWithText("Product_Roadmap_Deck.pptx").assertIsDisplayed()

        saveScreenshot("tablet_expanded_dark.png", captureAllWindowsBitmap())
    }

    private fun captureAllWindowsBitmap(): Bitmap {
        ShadowLooper.idleMainLooper()
        val decorView = composeRule.activity.window.decorView
        val width = decorView.width.coerceAtLeast(1)
        val height = decorView.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val rootViews = collectWindowRootViews(decorView)
        rootViews.forEach { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams
            val isDimmed = lp != null && (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
            if (isDimmed && view !== decorView) {
                val dimAlpha = (lp.dimAmount.coerceIn(0f, 1f) * 255).toInt()
                canvas.drawARGB(dimAlpha, 0, 0, 0)
            }
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            val saveCount = canvas.save()
            canvas.translate(loc[0].toFloat(), loc[1].toFloat())
            view.draw(canvas)
            canvas.restoreToCount(saveCount)
        }
        return bitmap
    }

    @Suppress("UNCHECKED_CAST")
    private fun collectWindowRootViews(fallbackDecorView: View): List<View> {
        return runCatching {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val wmg = wmgClass.getMethod("getInstance").invoke(null)
            val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
            val views = viewsField.get(wmg) as? List<View>
            views?.filter { it.isShown && it.width > 0 && it.height > 0 }?.ifEmpty { listOf(fallbackDecorView) }
                ?: listOf(fallbackDecorView)
        }.getOrElse { listOf(fallbackDecorView) }
    }

    private fun saveScreenshot(fileName: String, bitmap: Bitmap) {
        val outputDir = File(resolveRepoRoot(), "docs/screenshots").apply { mkdirs() }
        val outputFile = File(outputDir, fileName)
        FileOutputStream(outputFile).use { fos ->
            assertTrue(
                "Failed to compress PNG for $fileName",
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            )
        }
        assertTrue(
            "Screenshot file $fileName must exist and be non-empty",
            outputFile.exists() && outputFile.length() > 1024L
        )
    }

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists()) {
                return dir
            }
            dir = dir.parentFile
        }
        return File(".").absoluteFile
    }
}
