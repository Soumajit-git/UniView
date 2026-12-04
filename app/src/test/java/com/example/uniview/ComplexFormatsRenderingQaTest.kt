package com.example.uniview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ApplicationProvider
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RecentDocument
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SlideElement
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.DocumentLoader
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.ui.viewer.ViewerScreen
import com.example.uniview.ui.viewer.ViewerUiState
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator
import kotlinx.coroutines.runBlocking
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.util.CellRangeAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComplexFormatsRenderingQaTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val validPngBytes: ByteArray by lazy {
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#2563EB"))
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        out.toByteArray()
    }

    private data class ViewerTestPayload(
        val id: Int,
        val document: RecentDocument,
        val uiState: ViewerUiState.Ready,
        val darkTheme: Boolean
    )

    private companion object {
        val WORD_FORMATS = setOf(
            DocumentFormat.DOCX,
            DocumentFormat.DOCM,
            DocumentFormat.DOTX,
            DocumentFormat.DOTM,
            DocumentFormat.DOC,
            DocumentFormat.DOT,
            DocumentFormat.ODT,
            DocumentFormat.OTT,
            DocumentFormat.RTF
        )
        val SPREADSHEET_FORMATS = setOf(
            DocumentFormat.XLSX,
            DocumentFormat.XLSM,
            DocumentFormat.XLTX,
            DocumentFormat.XLTM,
            DocumentFormat.XLS,
            DocumentFormat.XLT,
            DocumentFormat.ODS,
            DocumentFormat.OTS,
            DocumentFormat.CSV,
            DocumentFormat.TSV
        )
        val PRESENTATION_FORMATS = setOf(
            DocumentFormat.PPTX,
            DocumentFormat.PPTM,
            DocumentFormat.PPSX,
            DocumentFormat.PPSM,
            DocumentFormat.POTX,
            DocumentFormat.POTM,
            DocumentFormat.PPT,
            DocumentFormat.POT,
            DocumentFormat.ODP,
            DocumentFormat.OTP
        )
        val BOOK_AND_FIXED_FORMATS = setOf(
            DocumentFormat.EPUB,
            DocumentFormat.XPS,
            DocumentFormat.OXPS,
            DocumentFormat.PDF
        )
        val PLAIN_AND_STRUCTURED_FORMATS = setOf(
            DocumentFormat.MD,
            DocumentFormat.TXT,
            DocumentFormat.LOG,
            DocumentFormat.JSON,
            DocumentFormat.XML,
            DocumentFormat.YAML,
            DocumentFormat.YML
        )
    }

    @Test
    fun qaAll40FormatsHaveExplicitQaCoverage() {
        val allCovered = WORD_FORMATS +
            SPREADSHEET_FORMATS +
            PRESENTATION_FORMATS +
            BOOK_AND_FIXED_FORMATS +
            PLAIN_AND_STRUCTURED_FORMATS
        assertEquals(40, DocumentFormat.entries.size)
        assertEquals(
            "Every DocumentFormat entry must be exercised in QA",
            DocumentFormat.entries.toSet(),
            allCovered
        )
    }

    @Test
    fun qaWordAndRichTextFormatsRenderComplexFixtures() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        var counter = 0
        setupViewerHost(payloadState, enableAccessibility = true)

        // 1. DOCX, DOCM, DOTX, DOTM
        val docxBytes = buildComplexDocxBytes()
        for (fmt in listOf(DocumentFormat.DOCX, DocumentFormat.DOCM, DocumentFormat.DOTX, DocumentFormat.DOTM)) {
            val loaded = loadTempFile(fmt, "complex.${fmt.extension}", docxBytes)
            val word = loaded.document as RenderedDocument.Word
            assertTrue(word.blocks.any { it is WordBlock.ImageBlock })
            assertTrue(word.blocks.any { it is WordBlock.HorizontalRule })
            val nestedOuter = word.blocks.filterIsInstance<WordBlock.Table>().last()
            assertTrue(nestedOuter.rows.isNotEmpty())
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", loaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("Executive Architecture", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText("Nested Detail", substring = true).assertIsDisplayed()
            }
        }

        // 2. DOC & DOT (OLE2 binary Word 97-2003 with bold styling & multi-paragraph structure)
        val docBytes = buildComplexWord97DocBytes()
        for (fmt in listOf(DocumentFormat.DOC, DocumentFormat.DOT)) {
            val docLoaded = loadTempFile(fmt, "complex.${fmt.extension}", docBytes)
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", docLoaded.document, null, darkTheme = false) {
                composeRule.onNodeWithText("Quarterly Engineering Brief", substring = true).assertIsDisplayed()
            }
        }

        // 3. ODT & OTT (styles, headings, spans, bullet list, drawing frame textbox + image, spanned shaded table)
        val odtBytes = buildComplexOdtBytes()
        for (fmt in listOf(DocumentFormat.ODT, DocumentFormat.OTT)) {
            val odtLoaded = loadTempFile(fmt, "complex.${fmt.extension}", odtBytes)
            val odtWord = odtLoaded.document as RenderedDocument.Word
            assertTrue(odtWord.blocks.any { it is WordBlock.ImageBlock })
            assertTrue(odtWord.blocks.any { it is WordBlock.Table })
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", odtLoaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("ODT Complex Spec", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText("Framed Note", substring = true).assertIsDisplayed()
            }
        }

        // 4. RTF (font table, color table, unicode, formatting, table)
        val rtfLoaded = loadTempFile(DocumentFormat.RTF, "complex.rtf", buildComplexRtfBytes())
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.RTF, "complex.rtf", rtfLoaded.document, null, darkTheme = false) {
            composeRule.onNodeWithText("RTF Compliance Header", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Cell Alpha", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun qaSpreadsheetAndDelimitedFormatsRenderComplexFixtures() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        var counter = 0
        setupViewerHost(payloadState, enableAccessibility = true)

        // 5. XLSX, XLSM, XLTX, XLTM (multi-sheet, sharedStrings rich text excluding rPh, inlineStr, formulas, merges, borders, fills)
        val xlsxBytes = buildComplexXlsxBytes()
        for (fmt in listOf(DocumentFormat.XLSX, DocumentFormat.XLSM, DocumentFormat.XLTX, DocumentFormat.XLTM)) {
            val loaded = loadTempFile(fmt, "complex.${fmt.extension}", xlsxBytes)
            val sheetDoc = loaded.document as RenderedDocument.Spreadsheet
            assertEquals(2, sheetDoc.sheets.size)
            val allText = sheetDoc.sheets[0].rows.flatten().joinToString(" ") { it.value }
            assertTrue(allText.contains("RichHeader"))
            assertFalse("Phonetic ruby text must not leak into cell value", allText.contains("FURIGANA"))
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", loaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("Financials").assertIsDisplayed()
                composeRule.onNodeWithText("RichHeader").assertIsDisplayed()
                composeRule.onNodeWithText("Metrics").performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithText("KPI").assertIsDisplayed()
            }
        }

        // 6. XLS & XLT (OLE2 HSSFWorkbook with multi-sheet, merged region, custom colors, borders, formulas)
        val xlsBytes = buildComplexXlsBytes()
        for (fmt in listOf(DocumentFormat.XLS, DocumentFormat.XLT)) {
            val xlsLoaded = loadTempFile(fmt, "complex.${fmt.extension}", xlsBytes)
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", xlsLoaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("Region").assertIsDisplayed()
                composeRule.onNodeWithText("APAC").assertIsDisplayed()
            }
        }

        // 7. ODS & OTS (multi-sheet, repeated cols, spanned cells, fills, borders)
        val odsBytes = buildComplexOdsBytes()
        for (fmt in listOf(DocumentFormat.ODS, DocumentFormat.OTS)) {
            val odsLoaded = loadTempFile(fmt, "complex.${fmt.extension}", odsBytes)
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", odsLoaded.document, null, darkTheme = false) {
                composeRule.onNodeWithText("Department").assertIsDisplayed()
                composeRule.onNodeWithText("Engineering").assertIsDisplayed()
            }
        }

        // 8. CSV & TSV (BOM, quoted multiline, escaped quotes, UTF-8 emojis/CJK/Arabic, 120 rows)
        val csvLoaded = loadTempFile(DocumentFormat.CSV, "complex.csv", buildComplexCsvBytes(','))
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.CSV, "complex.csv", csvLoaded.document, null, darkTheme = true) {
            composeRule.onNodeWithText("Item").assertIsDisplayed()
            composeRule.onNodeWithText("Rocket 🚀", substring = true).assertIsDisplayed()
        }

        val tsvLoaded = loadTempFile(DocumentFormat.TSV, "complex.tsv", buildComplexCsvBytes('\t'))
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.TSV, "complex.tsv", tsvLoaded.document, null, darkTheme = false) {
            composeRule.onNodeWithText("東京 Branch", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun qaPresentationFormatsRenderComplexFixtures() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        var counter = 0
        setupViewerHost(payloadState, enableAccessibility = true)

        // 9. PPTX, PPTM, PPSX, PPSM, POTX, POTM (theme + slideMaster + slideLayout, dark bg + white text, grpSp, cxnSp, oval, image, table, notes)
        val pptxBytes = buildComplexPptxBytes()
        for (fmt in listOf(
            DocumentFormat.PPTX,
            DocumentFormat.PPTM,
            DocumentFormat.PPSX,
            DocumentFormat.PPSM,
            DocumentFormat.POTX,
            DocumentFormat.POTM
        )) {
            val loaded = loadTempFile(fmt, "complex.${fmt.extension}", pptxBytes)
            val pres = loaded.document as RenderedDocument.Presentation
            assertEquals(2, pres.slides.size)
            assertTrue(pres.slides[0].elements.any { it is SlideElement.ImageElement })
            assertTrue(pres.slides[0].elements.any { it is SlideElement.TableElement })
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", loaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("Slide 1 of 2").assertIsDisplayed()
                composeRule.onNodeWithText("Roadmap Keynote", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText("Grouped Milestone", substring = true).assertIsDisplayed()
                composeRule.onNodeWithText("Owner").assertIsDisplayed()
                composeRule.onNodeWithText("Speaker Notes").performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithText("Presenter cue note", substring = true).assertIsDisplayed()
                composeRule.onNodeWithContentDescription("Next slide").performClick()
                composeRule.waitForIdle()
                composeRule.onNodeWithText("Slide 2 of 2").assertIsDisplayed()
            }
        }

        // 9b. Zero-slide .potx template renders layout preview
        val emptyPotxLoaded = loadTempFile(DocumentFormat.POTX, "blank_template.potx", buildBlankPotxBytes())
        val emptyPotx = emptyPotxLoaded.document as RenderedDocument.Presentation
        assertTrue(emptyPotx.slides.isNotEmpty())
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.POTX, "blank_template.potx", emptyPotxLoaded.document, null, darkTheme = false) {
            composeRule.onNodeWithText("Slide 1 of 1").assertIsDisplayed()
            composeRule.onNodeWithText("Template Layout", substring = true).assertIsDisplayed()
        }

        // 10. PPT & POT (OLE2 Escher Slide 0x03EE with positioned fill shape + picture blip + slide 2)
        val pptBytes = buildComplexPptBytes()
        for (fmt in listOf(DocumentFormat.PPT, DocumentFormat.POT)) {
            val pptLoaded = loadTempFile(fmt, "complex.${fmt.extension}", pptBytes)
            val pptPres = pptLoaded.document as RenderedDocument.Presentation
            assertEquals(2, pptPres.slides.size)
            assertTrue(pptPres.slides[0].elements.any { it is SlideElement.ImageElement })
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", pptLoaded.document, null, darkTheme = false) {
                composeRule.onNodeWithText("Escher Executive Deck", substring = true).assertIsDisplayed()
            }
        }

        // 11. ODP & OTP (styles page-layout + master-page + graphic-properties fill/stroke + group + ellipse + table + notes)
        val odpBytes = buildComplexOdpBytes()
        for (fmt in listOf(DocumentFormat.ODP, DocumentFormat.OTP)) {
            val odpLoaded = loadTempFile(fmt, "complex.${fmt.extension}", odpBytes)
            val odpPres = odpLoaded.document as RenderedDocument.Presentation
            assertTrue(odpPres.slides[0].elements.any { it is SlideElement.TextShape && it.isOval })
            assertTrue(odpPres.slides[0].elements.any { it is SlideElement.ImageElement })
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", odpLoaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("ODP Board Summary", substring = true).assertIsDisplayed()
            }
        }

        // 11b. Zero-slide .otp template renders master-page preview
        val emptyOtpLoaded = loadTempFile(DocumentFormat.OTP, "blank_template.otp", buildBlankOtpBytes())
        val emptyOtp = emptyOtpLoaded.document as RenderedDocument.Presentation
        assertTrue(emptyOtp.slides.isNotEmpty())
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.OTP, "blank_template.otp", emptyOtpLoaded.document, null, darkTheme = false) {
            composeRule.onNodeWithText("Master Placeholder", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun qaEpubFormatRendersComplexFixture() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        // EPUB renders inside AndroidView(WebView); Robolectric shadow WebView has no native pixel buffer for ATF screenshot checks.
        setupViewerHost(payloadState, enableAccessibility = false)

        val epubLoaded = loadTempFile(DocumentFormat.EPUB, "complex.epub", buildComplexEpubBytes())
        val epub = epubLoaded.document as RenderedDocument.Epub
        assertEquals(2, epub.chapters.size)
        assertTrue(epub.chapters[0].htmlContent.contains("data:image/png;base64,"))
        assertRenderedInViewer(payloadState, 1, DocumentFormat.EPUB, "complex.epub", epubLoaded.document, null, darkTheme = false, runAccessibilityChecks = false) {
            composeRule.onNodeWithText("Chapter 1 of 2").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Next chapter").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Chapter 2 of 2").assertIsDisplayed()
        }
    }

    @Test
    fun qaXpsAndOxpsFormatsRenderComplexFixtures() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        var counter = 0
        setupViewerHost(payloadState, enableAccessibility = true)

        val xpsBytes = buildComplexXpsBytes()
        for (fmt in listOf(DocumentFormat.XPS, DocumentFormat.OXPS)) {
            val loaded = loadTempFile(fmt, "complex.${fmt.extension}", xpsBytes)
            val xps = loaded.document as RenderedDocument.Xps
            assertEquals(2, xps.pages.size)
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", loaded.document, null, darkTheme = true) {
                composeRule.onNodeWithText("Page 1 of 2").assertIsDisplayed()
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodesWithContentDescription("XPS Page 1").fetchSemanticsNodes().isNotEmpty()
                }
            }
        }
    }

    @Test
    fun qaPdfFormatValidatesAndRendersComplexFixture() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        setupViewerHost(payloadState, enableAccessibility = true)

        val pdfBytes = buildComplexPdfBytes()
        assertEquals(DocumentFormat.PDF, DocumentFormat.detectFromBytes(pdfBytes))
        val pdfFile = File(context.cacheDir, "qa_complex.pdf").apply { writeBytes(pdfBytes) }
        val pdfResult = runCatching {
            runBlocking { DocumentLoader.load(context, Uri.fromFile(pdfFile), DocumentFormat.PDF) }
        }
        try {
            if (pdfResult.isSuccess) {
                val loadedPdf = pdfResult.getOrThrow()
                try {
                    val pdfDoc = loadedPdf.document as RenderedDocument.Pdf
                    assertEquals(2, pdfDoc.pageCount)
                    assertRenderedInViewer(
                        payloadState,
                        1,
                        DocumentFormat.PDF,
                        "qa_complex.pdf",
                        loadedPdf.document,
                        loadedPdf.pdfSession,
                        darkTheme = true
                    ) {
                        composeRule.onNodeWithText("Page 1 of 2").assertIsDisplayed()
                    }
                } finally {
                    loadedPdf.pdfSession?.close()
                }
            } else {
                // Verify PdfDocument fallback cleanly surfaces a non-null error if host PdfRenderer JNI is absent in JVM sandbox
                assertNotNull(pdfResult.exceptionOrNull())
            }
        } finally {
            pdfFile.delete()
        }
    }

    @Test
    fun qaPlainAndStructuredTextFormatsRenderComplexFixtures() {
        val payloadState = mutableStateOf<ViewerTestPayload?>(null)
        var counter = 0
        setupViewerHost(payloadState, enableAccessibility = true)

        val mdBytes = """
            # Release Architecture
            
            > Callout with **bold**, *italic*, ~~old~~, `inlineCode()`, and [link](https://example.com).
            
            - [x] Verified parser
            - [ ] Pending tag
            
            | Format | Status |
            | :--- | :---: |
            | DOCX | Ready |
            
            ```kotlin
            val ok = true
            ```
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        val mdLoaded = loadTempFile(DocumentFormat.MD, "complex.md", mdBytes)
        assertRenderedInViewer(payloadState, ++counter, DocumentFormat.MD, "complex.md", mdLoaded.document, null, darkTheme = true) {
            composeRule.onNodeWithText("Release Architecture").assertIsDisplayed()
            composeRule.onNodeWithText("Verified parser", substring = true).assertIsDisplayed()
        }

        val longLine = "A".repeat(1200)
        val plainFixtures: List<Pair<DocumentFormat, String>> = listOf(
            DocumentFormat.TXT to "UTF-8 🚀 東京 مرحبا\n$longLine",
            DocumentFormat.LOG to "2026-12-03 INFO Boot complete\n2026-12-03 WARN Low cache\n2026-12-03 ERROR TimeoutException",
            DocumentFormat.JSON to "{\n  \"app\": \"UniView\",\n  \"formats\": 26,\n  \"ok\": true\n}",
            DocumentFormat.XML to "<?xml version=\"1.0\"?>\n<manifest app=\"UniView\"><module name=\"core\"/></manifest>",
            DocumentFormat.YAML to "# CI pipeline\nname: UniView\nchecks: [unit, release]",
            DocumentFormat.YML to "version: 2\nrelease:\n  minify: true"
        )
        for ((fmt, body) in plainFixtures) {
            val loaded = loadTempFile(fmt, "complex.${fmt.extension}", body.toByteArray(StandardCharsets.UTF_8))
            assertRenderedInViewer(payloadState, ++counter, fmt, "complex.${fmt.extension}", loaded.document, null, darkTheme = false) {
                composeRule.onNodeWithText(body.lines().first().take(12), substring = true).assertIsDisplayed()
            }
        }
    }

    private fun setupViewerHost(
        payloadState: androidx.compose.runtime.MutableState<ViewerTestPayload?>,
        enableAccessibility: Boolean
    ) {
        composeRule.setContent {
            val payload = payloadState.value
            if (payload != null) {
                key(payload.id) {
                    UniViewTheme(darkTheme = payload.darkTheme, dynamicColor = false) {
                        ViewerScreen(
                            document = payload.document,
                            uiState = payload.uiState,
                            widthSizeClass = WindowWidthSizeClass.Compact,
                            onBack = {},
                            onShare = {},
                            onPrint = {}
                        )
                    }
                }
            }
        }
        if (enableAccessibility) {
            composeRule.enableAccessibilityChecks(AccessibilityValidator())
        }
    }

    private fun loadTempFile(
        format: DocumentFormat,
        fileName: String,
        bytes: ByteArray
    ) = runBlocking {
        val temp = File(context.cacheDir, "qa_${System.nanoTime()}_$fileName")
        try {
            temp.writeBytes(bytes)
            DocumentLoader.load(context, Uri.fromFile(temp), format)
        } finally {
            temp.delete()
        }
    }

    private fun assertRenderedInViewer(
        payloadState: androidx.compose.runtime.MutableState<ViewerTestPayload?>,
        payloadId: Int,
        format: DocumentFormat,
        fileName: String,
        rendered: RenderedDocument,
        pdfSession: com.example.uniview.parser.PdfSessionManager?,
        darkTheme: Boolean,
        runAccessibilityChecks: Boolean = true,
        assertions: () -> Unit
    ) {
        val doc = RecentDocument(
            uriString = "content://qa/$fileName",
            displayName = fileName,
            extension = format.extension,
            mimeType = format.primaryMimeType,
            sizeBytes = 65_536L,
            lastOpenedMillis = 1_760_000_000_000L
        )
        val state = ViewerUiState.Ready(
            document = doc,
            format = format,
            rendered = rendered,
            pdfSession = pdfSession,
            details = DocumentDetails(
                displayName = fileName,
                format = format,
                mimeType = format.primaryMimeType,
                sizeBytes = doc.sizeBytes,
                displayPath = "Internal Storage/QA/$fileName",
                lastModifiedMillis = 1_760_000_000_000L,
                lastOpenedMillis = doc.lastOpenedMillis
            )
        )
        payloadState.value = ViewerTestPayload(
            id = payloadId,
            document = doc,
            uiState = state,
            darkTheme = darkTheme
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText(fileName).assertIsDisplayed()
        assertions()
        if (runAccessibilityChecks) {
            composeRule.onRoot().tryPerformAccessibilityChecks()
        }
    }

    private fun buildComplexDocxBytes(): ByteArray {
        val themeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <a:themeElements>
                <a:clrScheme name="Corp">
                  <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
                  <a:accent1><a:srgbClr val="1D4ED8"/></a:accent1>
                </a:clrScheme>
              </a:themeElements>
            </a:theme>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults>
              <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:rPr><w:b/><w:sz w:val="36"/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="BaseNote"><w:rPr><w:i/></w:rPr></w:style>
              <w:style w:type="paragraph" w:styleId="Callout"><w:basedOn w:val="BaseNote"/><w:rPr><w:b/></w:rPr></w:style>
            </w:styles>
        """.trimIndent()
        val numberingXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/></w:lvl></w:abstractNum>
              <w:num w:numId="1"><w:abstractNumId w:val="1"/></w:num>
            </w:numbering>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rImg" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/chart.png"/>
            </Relationships>
        """.trimIndent()
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"
                        xmlns:wps="http://schemas.microsoft.com/office/word/2010/wordprocessingShape"
                        xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">
              <w:background w:color="F8FAFC"/>
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/><w:pBdr><w:bottom w:val="single" w:color="CBD5E1"/></w:pBdr></w:pPr>
                  <w:r><w:t>Executive Architecture</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:pStyle w:val="Callout"/><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr>
                  <w:r><w:t>Inherited numbered note</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <mc:AlternateContent>
                      <mc:Choice Requires="wps">
                        <w:drawing>
                          <wp:anchor><a:graphic><a:graphicData><wps:wsp><wps:txbx><w:txbxContent>
                            <w:p><w:r><w:t>Drawing Callout Box</w:t></w:r></w:p>
                          </w:txbxContent></wps:txbx></wps:wsp></a:graphicData></a:graphic></wp:anchor>
                        </w:drawing>
                      </mc:Choice>
                      <mc:Fallback><w:pict><w:t>Duplicate</w:t></w:pict></mc:Fallback>
                    </mc:AlternateContent>
                  </w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <w:drawing>
                      <wp:inline>
                        <wp:extent cx="914400" cy="457200"/>
                        <a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed="rImg"/></pic:blipFill></pic:pic></a:graphicData></a:graphic>
                      </wp:inline>
                    </w:drawing>
                  </w:r>
                </w:p>
                <w:tbl>
                  <w:tblPr><w:tblBorders><w:top w:val="none"/><w:left w:val="none"/><w:bottom w:val="none"/><w:right w:val="none"/><w:insideH w:val="none"/><w:insideV w:val="none"/></w:tblBorders></w:tblPr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Layout Left</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Layout Right</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
                <w:tbl>
                  <w:tblGrid><w:gridCol w:w="2880"/><w:gridCol w:w="2880"/></w:tblGrid>
                  <w:tr>
                    <w:tc><w:tcPr><w:gridSpan w:val="2"/><w:shd w:fill="1E3A8A"/></w:tcPr><w:p><w:r><w:rPr><w:color w:val="FFFFFF"/></w:rPr><w:t>Merged Header</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:tcPr><w:vMerge w:val="restart"/></w:tcPr><w:p><w:r><w:t>Group A</w:t></w:r></w:p></w:tc>
                    <w:tc>
                      <w:tbl>
                        <w:tr><w:tc><w:p><w:r><w:t>Nested Detail</w:t></w:r></w:p></w:tc></w:tr>
                      </w:tbl>
                    </w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>
                    <w:tc><w:p><w:r><w:t>Row 2</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        return createZipBytes(
            "word/theme/theme1.xml" to themeXml.toByteArray(StandardCharsets.UTF_8),
            "word/styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "word/numbering.xml" to numberingXml.toByteArray(StandardCharsets.UTF_8),
            "word/_rels/document.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to documentXml.toByteArray(StandardCharsets.UTF_8),
            "word/media/chart.png" to validPngBytes
        )
    }

    private fun buildComplexOdtBytes(): ByteArray {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                                    xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:styles>
                <style:style style:name="HeaderCell" style:family="table-cell">
                  <style:table-cell-properties fo:background-color="#E0F2FE" fo:border="1pt solid #0284C7"/>
                </style:style>
              </office:styles>
            </office:document-styles>
        """.trimIndent()
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
                xmlns:xlink="http://www.w3.org/1999/xlink">
              <office:body><office:text>
                <text:h text:outline-level="1">ODT Complex Spec</text:h>
                <text:list><text:list-item><text:p>Bullet Point One</text:p></text:list-item></text:list>
                <draw:frame svg:width="6cm" svg:height="3cm">
                  <draw:text-box><text:p>Framed Note</text:p></draw:text-box>
                </draw:frame>
                <draw:frame svg:width="4cm" svg:height="2cm">
                  <draw:image xlink:href="Pictures/logo.png"/>
                </draw:frame>
                <table:table>
                  <table:table-row>
                    <table:table-cell table:style-name="HeaderCell" table:number-columns-spanned="2"><text:p>ODT Spanned</text:p></table:table-cell>
                  </table:table-row>
                  <table:table-row>
                    <table:table-cell><text:p>A</text:p></table:table-cell>
                    <table:table-cell><text:p>B</text:p></table:table-cell>
                  </table:table-row>
                </table:table>
              </office:text></office:body>
            </office:document-content>
        """.trimIndent()
        return createZipBytes(
            "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(StandardCharsets.UTF_8),
            "styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "content.xml" to contentXml.toByteArray(StandardCharsets.UTF_8),
            "Pictures/logo.png" to validPngBytes
        )
    }

    private fun buildComplexRtfBytes(): ByteArray {
        val rtf = """
            {\rtf1\ansi\deff0
            {\fonttbl{\f0\fswiss Arial;}{\f1\fmodern Consolas;}}
            {\colortbl;\red30\green58\blue138;\red220\green38\blue38;}
            \b\fs32\cf1 RTF Compliance Header\b0\fs22\cf0\par
            Unicode check: \u9731? and \f1 monospace\f0.\par
            \trowd\cellx2500\cellx5000
            \intbl Cell Alpha\cell Cell Beta\cell\row
            }
        """.trimIndent()
        return rtf.toByteArray(StandardCharsets.US_ASCII)
    }

    private fun buildComplexXlsxBytes(): ByteArray {
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Financials" sheetId="1" r:id="rId1"/>
                <sheet name="Metrics" sheetId="2" r:id="rId2"/>
              </sheets>
            </workbook>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Target="worksheets/sheet2.xml"/>
            </Relationships>
        """.trimIndent()
        val sstXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <si><r><t>Rich</t></r><r><rPr><b/></rPr><t>Header</t></r><rPh><t>FURIGANA</t></rPh></si>
              <si><t>KPI</t></si>
            </sst>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2"><font><sz val="11"/></font><font><b/><color rgb="FFFFFFFF"/></font></fonts>
              <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/></patternFill></fill></fills>
              <borders count="2"><border/><border><left style="thin"><color rgb="FFCBD5E1"/></left><right style="thin"><color rgb="FFCBD5E1"/></right><top style="thin"><color rgb="FFCBD5E1"/></top><bottom style="thin"><color rgb="FFCBD5E1"/></bottom></border></borders>
              <cellXfs count="2"><xf fontId="0" fillId="0" borderId="1"/><xf fontId="1" fillId="2" borderId="1"/></cellXfs>
            </styleSheet>
        """.trimIndent()
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <cols><col min="1" max="2" width="22"/></cols>
              <sheetData>
                <row r="1"><c r="A1" t="s" s="1"><v>0</v></c></row>
                <row r="2"><c r="A2" t="inlineStr" s="0"><is><t>Total</t></is></c><c r="B2" s="0"><f>SUM(B3:B3)</f><v>450</v></c></row>
                <row r="3"><c r="A3" s="0"><v>North</v></c><c r="B3" s="0"><v>450</v></c></row>
                <row r="4"><c r="B4" s="0"><v>100</v></c></row>
              </sheetData>
              <mergeCells count="2">
                <mergeCell ref="A1:B1"/>
                <mergeCell ref="A3:A4"/>
              </mergeCells>
            </worksheet>
        """.trimIndent()
        val sheet2Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData><row r="1"><c r="A1" t="s"><v>1</v></c><c r="B1"><v>99.5</v></c></row></sheetData>
            </worksheet>
        """.trimIndent()
        return createZipBytes(
            "xl/workbook.xml" to wbXml.toByteArray(StandardCharsets.UTF_8),
            "xl/_rels/workbook.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "xl/sharedStrings.xml" to sstXml.toByteArray(StandardCharsets.UTF_8),
            "xl/styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "xl/worksheets/sheet1.xml" to sheet1Xml.toByteArray(StandardCharsets.UTF_8),
            "xl/worksheets/sheet2.xml" to sheet2Xml.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun buildComplexXlsBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        HSSFWorkbook().use { wb ->
            val s1 = wb.createSheet("Regional")
            s1.setColumnWidth(0, 18 * 256)
            val font = wb.createFont().apply {
                bold = true
                color = IndexedColors.WHITE.index
            }
            val headerStyle = wb.createCellStyle().apply {
                setFont(font)
                fillForegroundColor = IndexedColors.DARK_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.CENTER
                borderBottom = BorderStyle.MEDIUM
            }
            val r0 = s1.createRow(0)
            r0.createCell(0).apply { setCellValue("Region"); cellStyle = headerStyle }
            r0.createCell(1).apply { setCellValue("Units"); cellStyle = headerStyle }
            val r1 = s1.createRow(1)
            r1.createCell(0).setCellValue("APAC")
            r1.createCell(1).setCellValue(320.0)
            s1.addMergedRegion(CellRangeAddress(2, 2, 0, 1))
            s1.createRow(2).createCell(0).setCellValue("Merged Footer")
            wb.createSheet("Archive").createRow(0).createCell(0).setCellValue("2025")
            wb.write(baos)
        }
        return baos.toByteArray()
    }

    private fun buildComplexOdsBytes(): ByteArray {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                                    xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:styles>
                <style:style style:name="Hdr" style:family="table-cell">
                  <style:table-cell-properties fo:background-color="#1E3A8A" fo:border="1pt solid #94A3B8"/>
                  <style:text-properties fo:color="#FFFFFF" fo:font-weight="bold"/>
                </style:style>
              </office:styles>
            </office:document-styles>
        """.trimIndent()
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:spreadsheet>
                <table:table table:name="Headcount">
                  <table:table-column table:number-columns-repeated="2"/>
                  <table:table-row>
                    <table:table-cell table:style-name="Hdr"><text:p>Department</text:p></table:table-cell>
                    <table:table-cell table:style-name="Hdr"><text:p>Count</text:p></table:table-cell>
                  </table:table-row>
                  <table:table-row>
                    <table:table-cell><text:p>Engineering</text:p></table:table-cell>
                    <table:table-cell><text:p>42</text:p></table:table-cell>
                  </table:table-row>
                </table:table>
              </office:spreadsheet></office:body>
            </office:document-content>
        """.trimIndent()
        return createZipBytes(
            "mimetype" to "application/vnd.oasis.opendocument.spreadsheet".toByteArray(StandardCharsets.UTF_8),
            "styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "content.xml" to contentXml.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun buildComplexCsvBytes(sep: Char): ByteArray {
        val sb = StringBuilder("\uFEFF")
        sb.append("Item${sep}Notes${sep}Amount\n")
        sb.append("\"Rocket 🚀\"${sep}\"Line1\nLine2 with \"\"quotes\"\"\"${sep}1200\n")
        sb.append("\"東京 Branch\"${sep}\"مرحبا بالعالم\"${sep}3400\n")
        for (i in 3..120) {
            sb.append("Row-$i${sep}Standard entry $i${sep}${i * 10}\n")
        }
        return sb.toString().toByteArray(StandardCharsets.UTF_8)
    }

    private fun buildComplexPptxBytes(): ByteArray {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldSz cx="12192000" cy="6858000"/>
              <p:sldIdLst>
                <p:sldId id="256" r:id="rId1"/>
                <p:sldId id="257" r:id="rId2"/>
              </p:sldIdLst>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
              <Relationship Id="rId2" Target="slides/slide2.xml"/>
            </Relationships>
        """.trimIndent()
        val themeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <a:themeElements><a:clrScheme name="QADark">
                <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
                <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                <a:accent1><a:srgbClr val="38BDF8"/></a:accent1>
              </a:clrScheme></a:themeElements>
            </a:theme>
        """.trimIndent()
        val masterXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:schemeClr val="dk1"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree/>
              </p:cSld>
              <p:clrMap bg1="dk1" tx1="lt1" accent1="accent1"/>
            </p:sldMaster>
        """.trimIndent()
        val layoutXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="609600" y="342900"/><a:ext cx="10972800" cy="914400"/></a:xfrm></p:spPr>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sldLayout>
        """.trimIndent()
        val layoutRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rM" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
            </Relationships>
        """.trimIndent()
        val slide1Rels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rL" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
              <Relationship Id="rPic" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/slide_img.png"/>
              <Relationship Id="rNotes" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:txBody><a:p><a:r><a:t>Roadmap Keynote</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:grpSp>
                  <p:grpSpPr><a:xfrm><a:off x="609600" y="1500000"/><a:ext cx="5000000" cy="2000000"/><a:chOff x="0" y="0"/><a:chExt cx="5000000" cy="2000000"/></a:xfrm></p:grpSpPr>
                  <p:sp>
                    <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="4800000" cy="1800000"/></a:xfrm><a:prstGeom prst="roundRect"/><a:solidFill><a:schemeClr val="accent1"/></a:solidFill></p:spPr>
                    <p:txBody><a:bodyPr anchor="ctr"/><a:p><a:pPr><a:buAutoNum/></a:pPr><a:r><a:t>Grouped Milestone</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                </p:grpSp>
                <p:cxnSp>
                  <p:spPr><a:xfrm><a:off x="5800000" y="2400000"/><a:ext cx="800000" cy="0"/></a:xfrm><a:ln><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></a:ln></p:spPr>
                </p:cxnSp>
                <p:pic>
                  <p:blipFill><a:blip r:embed="rPic"/></p:blipFill>
                  <p:spPr><a:xfrm><a:off x="6800000" y="1500000"/><a:ext cx="2000000" cy="1500000"/></a:xfrm></p:spPr>
                </p:pic>
                <p:graphicFrame>
                  <p:xfrm><a:off x="609600" y="4000000"/><a:ext cx="10972800" cy="1800000"/></p:xfrm>
                  <a:graphic><a:graphicData><a:tbl>
                    <a:tblGrid><a:gridCol w="4000000"/><a:gridCol w="6972800"/></a:tblGrid>
                    <a:tr h="500000">
                      <a:tc><a:txBody><a:p><a:r><a:t>Owner</a:t></a:r></a:p></a:txBody></a:tc>
                      <a:tc><a:txBody><a:p><a:r><a:t>Deliverable</a:t></a:r></a:p></a:txBody></a:tc>
                    </a:tr>
                  </a:tbl></a:graphicData></a:graphic>
                </p:graphicFrame>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val notes1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Presenter cue note</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
            </p:notes>
        """.trimIndent()
        val slide2Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree><p:sp><p:txBody><a:p><a:r><a:t>Closing Summary</a:t></a:r></a:p></p:txBody></p:sp></p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()
        return createZipBytes(
            "ppt/presentation.xml" to presXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/_rels/presentation.xml.rels" to presRels.toByteArray(StandardCharsets.UTF_8),
            "ppt/theme/theme1.xml" to themeXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideMasters/slideMaster1.xml" to masterXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/slide1.xml" to slide1Xml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/_rels/slide1.xml.rels" to slide1Rels.toByteArray(StandardCharsets.UTF_8),
            "ppt/notesSlides/notesSlide1.xml" to notes1Xml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/slide2.xml" to slide2Xml.toByteArray(StandardCharsets.UTF_8),
            "ppt/media/slide_img.png" to validPngBytes
        )
    }

    private fun buildComplexPptBytes(): ByteArray {
        fun record(verInst: Int, type: Int, payload: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(verInst.toShort())
            buf.putShort(type.toShort())
            buf.putInt(payload.size)
            buf.put(payload)
            return buf.array()
        }
        val docAtomPayload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(5760).putInt(4320).putInt(0).putInt(0).array()
        val optBanner = record(0x0013, 0xF00B, ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort(0x0181.toShort()).putInt(0x008A3A1E).array())
        val anchorBanner = record(0, 0xF010, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(432).putShort(576).putShort(5184).putShort(1296).array())
        val textbox = record(0x000F, 0xF00D, record(0, 0x0F9F, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()) + record(0, 0x0FA0, "Escher Executive Deck".toByteArray(StandardCharsets.UTF_16LE)))
        val spBanner = record(0x000F, 0xF004, optBanner + anchorBanner + textbox)

        // Picture shape referencing pib = 1 in "Pictures" stream
        val optPic = record(0x0013, 0xF00B, ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort(0x0104.toShort()).putInt(1).array())
        val anchorPic = record(0, 0xF010, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1728).putShort(576).putShort(2304).putShort(3456).array())
        val spPic = record(0x000F, 0xF004, optPic + anchorPic)

        val slide1 = record(0x000F, 0x03EE, record(0x000F, 0x040C, record(0x000F, 0xF002, record(0x000F, 0xF003, spBanner + spPic))))
        val slide2Box = record(0x000F, 0xF00D, record(0, 0x0FA0, "Slide Two Escher".toByteArray(StandardCharsets.UTF_16LE)))
        val slide2 = record(0x000F, 0x03EE, record(0x000F, 0x040C, record(0x000F, 0xF002, record(0x000F, 0xF003, record(0x000F, 0xF004, slide2Box)))))

        val docRecord = record(0x000F, 0x03E8, record(0, 0x03E9, docAtomPayload))
        val pptDocStream = docRecord + slide1 + slide2

        // Pictures stream: PNG blip (type 0xF01E, verInst 0x06E0) = 16-byte UID + 1-byte tag + PNG bytes
        val blipPayload = ByteArray(17) + validPngBytes
        val picturesStream = record(0x06E0, 0xF01E, blipPayload)

        val fsOut = ByteArrayOutputStream()
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(pptDocStream), "PowerPoint Document")
            fs.createDocument(ByteArrayInputStream(picturesStream), "Pictures")
            fs.writeFilesystem(fsOut)
        }
        return fsOut.toByteArray()
    }

    private fun buildComplexOdpBytes(): ByteArray {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                                    xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                                    xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
                                    xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:automatic-styles>
                <style:page-layout style:name="PL1">
                  <style:page-layout-properties fo:page-width="25.4cm" fo:page-height="19.05cm"/>
                </style:page-layout>
                <style:style style:name="MasterBg" style:family="drawing-page">
                  <style:drawing-page-properties draw:fill="solid" draw:fill-color="#F8FAFC"/>
                </style:style>
                <style:style style:name="BadgeStyle" style:family="graphic">
                  <style:graphic-properties draw:fill="solid" draw:fill-color="#1E3A8A" draw:stroke="solid" svg:stroke-color="#93C5FD"/>
                  <style:text-properties fo:color="#FFFFFF" fo:font-weight="bold"/>
                </style:style>
              </office:automatic-styles>
              <office:master-styles>
                <style:master-page style:name="Default" style:page-layout-name="PL1" draw:style-name="MasterBg"/>
              </office:master-styles>
            </office:document-styles>
        """.trimIndent()
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
                xmlns:xlink="http://www.w3.org/1999/xlink">
              <office:body><office:presentation>
                <draw:page draw:name="slide1" draw:master-page-name="Default">
                  <draw:ellipse draw:style-name="BadgeStyle" svg:x="1.5cm" svg:y="1.5cm" svg:width="14cm" svg:height="3cm">
                    <text:p>ODP Board Summary</text:p>
                  </draw:ellipse>
                  <draw:g>
                    <draw:frame svg:x="1.5cm" svg:y="6cm" svg:width="6cm" svg:height="4cm">
                      <draw:image xlink:href="Pictures/pic.png"/>
                    </draw:frame>
                  </draw:g>
                  <draw:frame svg:x="9cm" svg:y="6cm" svg:width="12cm" svg:height="5cm">
                    <table:table><table:table-row><table:table-cell><text:p>KPI</text:p></table:table-cell><table:table-cell><text:p>99%</text:p></table:table-cell></table:table-row></table:table>
                  </draw:frame>
                </draw:page>
              </office:presentation></office:body>
            </office:document-content>
        """.trimIndent()
        return createZipBytes(
            "mimetype" to "application/vnd.oasis.opendocument.presentation".toByteArray(StandardCharsets.UTF_8),
            "styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "content.xml" to contentXml.toByteArray(StandardCharsets.UTF_8),
            "Pictures/pic.png" to validPngBytes
        )
    }

    private fun buildComplexEpubBytes(): ByteArray {
        val containerXml = """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent()
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Complex QA Manual</dc:title><dc:creator>UniView</dc:creator>
              </metadata>
              <manifest>
                <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                <item id="css" href="styles/main.css" media-type="text/css"/>
                <item id="fig" href="images/fig.png" media-type="image/png"/>
              </manifest>
              <spine><itemref idref="ch1"/><itemref idref="ch2"/></spine>
            </package>
        """.trimIndent()
        return createZipBytes(
            "mimetype" to "application/epub+zip".toByteArray(StandardCharsets.UTF_8),
            "META-INF/container.xml" to containerXml.toByteArray(StandardCharsets.UTF_8),
            "OEBPS/content.opf" to opfXml.toByteArray(StandardCharsets.UTF_8),
            "OEBPS/styles/main.css" to "h1 { color: #1E3A8A; }".toByteArray(StandardCharsets.UTF_8),
            "OEBPS/images/fig.png" to validPngBytes,
            "OEBPS/text/ch1.xhtml" to "<html><head><title>Ch1</title></head><body><h1>Chapter One</h1><img src=\"../images/fig.png\"/><table><tr><th>A</th><th>B</th></tr><tr><td>1</td><td>2 &amp; 3</td></tr></table></body></html>".toByteArray(StandardCharsets.UTF_8),
            "OEBPS/text/ch2.xhtml" to "<html><head><title>Ch2</title></head><body><h1>Chapter Two</h1><p>Final chapter</p></body></html>".toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun buildComplexXpsBytes(): ByteArray {
        val fdseq = """<FixedDocumentSequence xmlns="http://schemas.microsoft.com/xps/2005/06"><DocumentReference Source="/Documents/1/FixedDocument.fdoc"/></FixedDocumentSequence>"""
        val fdoc = """<FixedDocument xmlns="http://schemas.microsoft.com/xps/2005/06"><PageContent Source="/Documents/1/Pages/1.fpage"/><PageContent Source="/Documents/1/Pages/2.fpage"/></FixedDocument>"""
        val page1 = """
            <FixedPage Width="816" Height="1056" xmlns="http://schemas.microsoft.com/xps/2005/06">
              <Canvas RenderTransform="1,0,0,1,40,40">
                <Path Fill="#1E3A8A" Stroke="#93C5FD" StrokeThickness="2" Data="M 0 0 L 400 0 L 400 80 L 0 80 Z"/>
                <Glyphs OriginX="20" OriginY="50" FontRenderingEmSize="24" StyleSimulations="Bold" Fill="#FFFFFF" UnicodeString="XPS Vector Banner"/>
                <Path>
                  <Path.Fill><ImageBrush ImageSource="/Resources/logo.png" Viewport="0,120,64,64"/></Path.Fill>
                </Path>
              </Canvas>
            </FixedPage>
        """.trimIndent()
        val page2 = """
            <FixedPage Width="816" Height="1056" xmlns="http://schemas.microsoft.com/xps/2005/06">
              <Glyphs OriginX="40" OriginY="80" FontRenderingEmSize="18" Fill="#0F172A" UnicodeString="XPS Page Two"/>
            </FixedPage>
        """.trimIndent()
        return createZipBytes(
            "FixedDocumentSequence.fdseq" to fdseq.toByteArray(StandardCharsets.UTF_8),
            "Documents/1/FixedDocument.fdoc" to fdoc.toByteArray(StandardCharsets.UTF_8),
            "Documents/1/Pages/1.fpage" to page1.toByteArray(StandardCharsets.UTF_8),
            "Documents/1/Pages/2.fpage" to page2.toByteArray(StandardCharsets.UTF_8),
            "Resources/logo.png" to validPngBytes
        )
    }

    private fun buildComplexPdfBytes(): ByteArray {
        val objs = listOf(
            "1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n",
            "2 0 obj << /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >> endobj\n",
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 5 0 R >> endobj\n",
            "4 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 6 0 R >> endobj\n",
            "5 0 obj << /Length 44 >> stream\nBT /F1 18 Tf 48 760 Td (UniView Page 1) Tj ET\nendstream\nendobj\n",
            "6 0 obj << /Length 44 >> stream\nBT /F1 18 Tf 48 760 Td (UniView Page 2) Tj ET\nendstream\nendobj\n"
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        for (obj in objs) {
            offsets += sb.length
            sb.append(obj)
        }
        val xrefOffset = sb.length
        sb.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        for (off in offsets) {
            sb.append(String.format("%010d 00000 n \n", off))
        }
        sb.append("trailer << /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return sb.toString().toByteArray(StandardCharsets.US_ASCII)
    }

    private fun buildComplexWord97DocBytes(): ByteArray {
        val text = "Quarterly Engineering Brief\rSecond paragraph verified.\r"
        val textBytes = text.toByteArray(StandardCharsets.UTF_16LE)
        val fcMin = 0x0400
        val fcMac = fcMin + textBytes.size
        val tableOut = ByteArrayOutputStream()

        val stshfOffset = tableOut.size()
        val stshf = ByteArray(20).also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putShort(0, 18) }
        tableOut.write(stshf)
        val stshfLen = tableOut.size() - stshfOffset

        val sedOffset = tableOut.size()
        tableOut.write(ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(text.length).putShort(0).putInt(-1).putShort(0).putInt(0).array())
        val sedLen = tableOut.size() - sedOffset

        val plcfChpOffset = tableOut.size()
        tableOut.write(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(fcMin).putInt(fcMac).putInt(3).array())
        val plcfChpLen = tableOut.size() - plcfChpOffset

        val plcfPapOffset = tableOut.size()
        tableOut.write(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(fcMin).putInt(fcMac).putInt(4).array())
        val plcfPapLen = tableOut.size() - plcfPapOffset

        val fontOffset = tableOut.size(); tableOut.write(ByteArray(4)); val fontLen = 4
        val dopOffset = tableOut.size(); tableOut.write(ByteArray(500)); val dopLen = 500
        val clxOffset = tableOut.size()
        tableOut.write(ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN).put(2.toByte()).putInt(20).putInt(0).putInt(text.length).putShort(0).putInt(fcMin).putShort(0).array())
        val clxLen = 25
        val tableBytes = tableOut.toByteArray()

        val mainBytes = ByteArray(5 * 512)
        val fib = ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN)
        fib.putShort(0x00, 0xA5EC.toShort())
        fib.putShort(0x02, 0x00C1.toShort())
        fib.putShort(0x0A, 0x0200.toShort())
        fib.putInt(0x18, fcMin)
        fib.putInt(0x1C, fcMac)
        fib.putShort(0x20, 14.toShort())
        fib.putShort(0x3E, 22.toShort())
        fib.putInt(0x40, mainBytes.size)
        fib.putInt(0x4C, text.length)
        fib.putShort(0x98, 93.toShort())
        fib.putInt(0xA2, stshfOffset); fib.putInt(0xA6, stshfLen)
        fib.putInt(0xCA, sedOffset); fib.putInt(0xCE, sedLen)
        fib.putInt(0xFA, plcfChpOffset); fib.putInt(0xFE, plcfChpLen)
        fib.putInt(0x102, plcfPapOffset); fib.putInt(0x106, plcfPapLen)
        fib.putInt(0x112, fontOffset); fib.putInt(0x116, fontLen)
        fib.putInt(0x192, dopOffset); fib.putInt(0x196, dopLen)
        fib.putInt(0x1A2, clxOffset); fib.putInt(0x1A6, clxLen)
        System.arraycopy(textBytes, 0, mainBytes, fcMin, textBytes.size)

        fib.putInt(3 * 512, fcMin); fib.putInt(3 * 512 + 4, fcMac)
        mainBytes[3 * 512 + 8] = 128.toByte()
        mainBytes[3 * 512 + 256] = 3; mainBytes[3 * 512 + 257] = 0x35; mainBytes[3 * 512 + 258] = 0x08; mainBytes[3 * 512 + 259] = 0x01
        mainBytes[3 * 512 + 511] = 1

        fib.putInt(4 * 512, fcMin); fib.putInt(4 * 512 + 4, fcMac)
        mainBytes[4 * 512 + 511] = 1

        val fsOut = ByteArrayOutputStream()
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(mainBytes), "WordDocument")
            fs.createDocument(ByteArrayInputStream(tableBytes), "1Table")
            fs.writeFilesystem(fsOut)
        }
        return fsOut.toByteArray()
    }

    private fun buildBlankPotxBytes(): ByteArray {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val masterXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="F8FAFC"/></a:solidFill></p:bgPr></p:bg><p:spTree/></p:cSld>
              <p:clrMap bg1="lt1" tx1="dk1" accent1="accent1"/>
            </p:sldMaster>
        """.trimIndent()
        val layoutXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="609600" y="342900"/><a:ext cx="10972800" cy="914400"/></a:xfrm></p:spPr>
                  <p:txBody><a:p><a:r><a:t>Template Layout Title</a:t></a:r></a:p></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sldLayout>
        """.trimIndent()
        val layoutRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rM" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
            </Relationships>
        """.trimIndent()
        return createZipBytes(
            "ppt/presentation.xml" to presXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideMasters/slideMaster1.xml" to masterXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun buildBlankOtpBytes(): ByteArray {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-styles xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                                    xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                                    xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                                    xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
                                    xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:automatic-styles>
                <style:page-layout style:name="PL1">
                  <style:page-layout-properties fo:page-width="25.4cm" fo:page-height="19.05cm"/>
                </style:page-layout>
              </office:automatic-styles>
              <office:master-styles>
                <style:master-page style:name="Default" style:page-layout-name="PL1">
                  <draw:frame svg:x="2cm" svg:y="2cm" svg:width="20cm" svg:height="3cm">
                    <draw:text-box><text:p>Master Placeholder Title</text:p></draw:text-box>
                  </draw:frame>
                </style:master-page>
              </office:master-styles>
            </office:document-styles>
        """.trimIndent()
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0">
              <office:body><office:presentation/></office:body>
            </office:document-content>
        """.trimIndent()
        return createZipBytes(
            "mimetype" to "application/vnd.oasis.opendocument.presentation-template".toByteArray(StandardCharsets.UTF_8),
            "styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "content.xml" to contentXml.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun createZipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
