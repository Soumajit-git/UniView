package com.example.uniview

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.example.uniview.data.DocumentMetadataResolver
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.CsvParser
import com.example.uniview.parser.DocumentLoader
import com.example.uniview.parser.OoxmlParsers
import com.example.uniview.parser.PlainTextAndMarkdownParsers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EdgeCaseParserResilienceTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    // region 1. Generic / Missing MIME Types (WhatsApp / Telegram / Downloads simulation)

    @Test
    fun resolvesGenericAndMissingMimeTypesViaExtensionAndMagicBytes() = runTest {
        val sampleDocx = createSampleDocxBytes("WhatsApp Docx")
        val sampleXlsx = createSampleXlsxBytes(rows = 2)
        val samplePptx = createSamplePptxBytes("Slide Deck")
        val sampleCsv = "Name,Role\nAda,Engineer\n".toByteArray(StandardCharsets.UTF_8)
        val sampleEpub = createSampleEpubBytes()
        val sampleOdt = createSampleOdtBytes()
        val sampleMd = "# Heading\n\n**Bold** text".toByteArray(StandardCharsets.UTF_8)

        val cases = listOf(
            Triple("doc.docx", null, sampleDocx) to RenderedDocument.Word::class.java,
            Triple("sheet.xlsx", "application/octet-stream", sampleXlsx) to RenderedDocument.Spreadsheet::class.java,
            Triple("slides.pptx", "application/octet-stream", samplePptx) to RenderedDocument.Presentation::class.java,
            Triple("export.csv", "text/plain", sampleCsv) to RenderedDocument.Csv::class.java,
            Triple("novel.epub", null, sampleEpub) to RenderedDocument.Epub::class.java,
            Triple("notes.odt", "application/octet-stream", sampleOdt) to RenderedDocument.Word::class.java,
            Triple("README.md", "text/plain", sampleMd) to RenderedDocument.Word::class.java,
            // Extensionless Telegram/Downloads filenames resolved solely via magic bytes + container sniffing
            Triple("DOC-20261202-WA0001", "application/octet-stream", sampleDocx) to RenderedDocument.Word::class.java,
            Triple("SheetExport", null, sampleXlsx) to RenderedDocument.Spreadsheet::class.java,
            Triple("PresentationAttachment", "application/zip", samplePptx) to RenderedDocument.Presentation::class.java,
            Triple("BookAttachment", "application/octet-stream", sampleEpub) to RenderedDocument.Epub::class.java,
            Triple("OdtAttachment", "application/octet-stream", sampleOdt) to RenderedDocument.Word::class.java
        )

        val controller = Robolectric.buildContentProvider(InMemoryDocumentProvider::class.java)
            .create("com.example.uniview.testprovider")
        val registeredProvider = controller.get()

        cases.forEachIndexed { idx, (spec, expectedClass) ->
            val (displayName, mimeType, bytes) = spec
            val uri = Uri.parse("content://com.example.uniview.testprovider/file/$idx")
            registeredProvider.entries[uri.toString()] = ProviderEntry(
                displayName = displayName,
                mimeType = mimeType,
                bytes = bytes
            )

            val recent = DocumentMetadataResolver.resolveRecentDocument(app, uri)
            assertNotNull("Expected metadata resolution for $displayName ($mimeType)", recent)
            val format = recent!!.format
            assertNotNull("Expected DocumentFormat for $displayName", format)

            val loaded = DocumentLoader.load(app, uri, format!!)
            assertTrue(
                "Expected ${expectedClass.simpleName} for $displayName, got ${loaded.document::class.java.simpleName}",
                expectedClass.isInstance(loaded.document)
            )
            assertTrue("Expected non-generic MIME on RecentDocument for $displayName", !DocumentFormat.isGenericMimeType(recent.mimeType))
        }
    }

    // endregion

    // region 2. Corrupted, Empty (0-byte), & Password-Protected Files

    @Test
    fun handlesZeroByteAndTruncatedArchivesWithoutCrashAndClosesStreams() = runTest {
        val shadowCr = Shadows.shadowOf(app.contentResolver)

        // 0-byte structured binary/zip formats must throw CorruptedDocumentException and close stream
        val zeroByteStrictFormats = listOf(
            DocumentFormat.DOCX,
            DocumentFormat.XLSX,
            DocumentFormat.PPTX,
            DocumentFormat.ODT,
            DocumentFormat.ODS,
            DocumentFormat.ODP,
            DocumentFormat.EPUB,
            DocumentFormat.XPS,
            DocumentFormat.DOC,
            DocumentFormat.XLS,
            DocumentFormat.PPT,
            DocumentFormat.RTF
        )

        zeroByteStrictFormats.forEachIndexed { idx, format ->
            val uri = Uri.parse("content://com.example.uniview.corruptprovider/zero/$idx.${format.extension}")
            var closed = false
            val trackedStream = object : FilterInputStream(ByteArrayInputStream(ByteArray(0))) {
                override fun close() {
                    super.close()
                    closed = true
                }
            }
            shadowCr.registerInputStream(uri, trackedStream)
            try {
                DocumentLoader.load(app, uri, format)
                fail("Expected CorruptedDocumentException for 0-byte ${format.extension}")
            } catch (_: CorruptedDocumentException) {
                assertTrue("InputStream must be closed on 0-byte ${format.extension}", closed)
            }
        }

        // 0-byte text / csv / md degrade cleanly to empty rendered documents
        listOf(
            DocumentFormat.CSV,
            DocumentFormat.TXT,
            DocumentFormat.MD
        ).forEachIndexed { idx, format ->
            val uri = Uri.parse("content://com.example.uniview.corruptprovider/emptytext/$idx.${format.extension}")
            var closed = false
            val trackedStream = object : FilterInputStream(ByteArrayInputStream(ByteArray(0))) {
                override fun close() {
                    super.close()
                    closed = true
                }
            }
            shadowCr.registerInputStream(uri, trackedStream)
            val result = DocumentLoader.load(app, uri, format)
            assertNotNull(result.document)
            assertTrue("InputStream must be closed for empty ${format.extension}", closed)
        }

        // Truncated ZIP archive
        val fullDocx = createSampleDocxBytes("Truncated check")
        val truncatedDocx = fullDocx.copyOf(fullDocx.size / 2)
        val truncUri = Uri.parse("content://com.example.uniview.corruptprovider/trunc/bad.docx")
        var truncClosed = false
        val truncStream = object : FilterInputStream(ByteArrayInputStream(truncatedDocx)) {
            override fun close() {
                super.close()
                truncClosed = true
            }
        }
        shadowCr.registerInputStream(truncUri, truncStream)
        try {
            DocumentLoader.load(app, truncUri, DocumentFormat.DOCX)
            fail("Expected CorruptedDocumentException for truncated DOCX")
        } catch (_: CorruptedDocumentException) {
            assertTrue("Truncated stream must be closed", truncClosed)
        }

        // 0-byte PDF file -> CorruptedDocumentException (not crash)
        val zeroPdf = File(app.cacheDir, "empty_test.pdf").apply { writeBytes(ByteArray(0)) }
        try {
            DocumentLoader.load(app, Uri.fromFile(zeroPdf), DocumentFormat.PDF)
            fail("Expected CorruptedDocumentException for 0-byte PDF")
        } catch (_: CorruptedDocumentException) {
            // Expected
        } finally {
            zeroPdf.delete()
        }
    }

    @Test
    fun detectsEncryptedDocxAndCorruptedPdfGracefully() = runTest {
        val encryptedOle2 = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        ) + "EncryptedPackage".toByteArray(StandardCharsets.ISO_8859_1)

        try {
            OoxmlParsers.parseDocx(ByteArrayInputStream(encryptedOle2))
            fail("Expected PasswordProtectedDocumentException for encrypted DOCX")
        } catch (_: PasswordProtectedDocumentException) {
            // Expected
        }

        // Encrypted PDF signature bytes (in Robolectric PdfRenderer throws IOException/SecurityException)
        val fakeEncryptedPdf = File(app.cacheDir, "protected.pdf").apply {
            writeBytes("%PDF-1.7\n1 0 obj\n<< /Encrypt 2 0 R >>\nendobj\n%%EOF".toByteArray())
        }
        try {
            DocumentLoader.load(app, Uri.fromFile(fakeEncryptedPdf), DocumentFormat.PDF)
            fail("Expected PasswordProtectedDocumentException or CorruptedDocumentException")
        } catch (_: PasswordProtectedDocumentException) {
            // Expected
        } catch (_: CorruptedDocumentException) {
            // Robolectric's ShadowPdfRenderer throws IOException for synthetic PDF payloads
        } finally {
            fakeEncryptedPdf.delete()
        }
    }

    // endregion

    // region 3. Large & Complex Document Stress Cases (10,000-row CSV & XLSX)

    @Test
    fun parsesTenThousandRowCsvWithoutOom() {
        val sb = StringBuilder(600_000)
        sb.append("ID,Department,Budget,Notes\n")
        for (i in 1..10_000) {
            sb.append("$i,\"Engineering & R&D\",${i * 12.5},\"Wide column payload row #$i with details\"\n")
        }
        val parsed = CsvParser.parse(ByteArrayInputStream(sb.toString().toByteArray(StandardCharsets.UTF_8)))
        assertEquals(4, parsed.columnCount)
        assertEquals(10_000, parsed.rows.size)
        assertEquals("1", parsed.rows.first()[0])
        assertEquals("10000", parsed.rows.last()[0])
    }

    @Test
    fun parsesTenThousandRowXlsxPreservingColorsMergedCellsAndWidths() {
        val xlsxBytes = createSampleXlsxBytes(rows = 10_000, includeStyledMergedHeader = true)
        val parsed = OoxmlParsers.parseXlsx(ByteArrayInputStream(xlsxBytes))

        assertEquals(1, parsed.sheets.size)
        val sheet = parsed.sheets[0]
        assertEquals(10_001, sheet.rows.size) // 1 merged header + 10,000 data rows
        assertEquals(4, sheet.columnCount)

        // Verify wide column width preserved
        assertTrue(sheet.columnWidthsDp[0] >= 200f)

        // Verify merged header and original dark-blue fill + white bold text preserved
        val headerCell = sheet.rows[0][0]
        assertEquals("Executive Summary", headerCell.value)
        assertEquals(3, headerCell.colSpan)
        assertTrue(headerCell.style.bold)
        assertEquals(0xFF1E3A8A.toInt(), headerCell.style.backgroundColorArgb)
        assertEquals(0xFFFFFFFF.toInt(), headerCell.style.textColorArgb)
        assertTrue(sheet.rows[0][1].isMergedShadow)
        assertTrue(sheet.rows[0][2].isMergedShadow)

        // Verify 10,000th data row intact
        assertEquals("Row 10000", sheet.rows[10_000][0].value)
    }

    // endregion

    // region 4. Plain Text & Special Encodings (UTF-8 emojis, non-Latin scripts, very long lines)

    @Test
    fun handlesUtf8EmojisNonLatinScriptsAndVeryLongLines() {
        val longSegment = "A".repeat(25_000)
        val multiScriptText = "\uFEFF🚀 UniView Test — 日本語テスト — مرحبا بالعالم — नमस्ते दुनिया — Привет мир\n$longSegment\nEnd"

        val txtDoc = PlainTextAndMarkdownParsers.parsePlainText(
            ByteArrayInputStream(multiScriptText.toByteArray(StandardCharsets.UTF_8)),
            PlainTextKind.PLAIN
        )
        assertEquals(3, txtDoc.lines.size)
        assertTrue(txtDoc.lines[0].contains("🚀"))
        assertTrue(txtDoc.lines[0].contains("日本語テスト"))
        assertTrue(txtDoc.lines[0].contains("مرحبا"))
        assertTrue(txtDoc.lines[0].contains("नमस्ते"))
        assertEquals(25_000, txtDoc.lines[1].length)

        val jsonPayload = """{"emoji":"📄✨","long":"$longSegment"}"""
        val jsonDoc = PlainTextAndMarkdownParsers.parsePlainText(
            ByteArrayInputStream(jsonPayload.toByteArray(StandardCharsets.UTF_8)),
            PlainTextKind.JSON
        )
        assertEquals(PlainTextKind.JSON, jsonDoc.kind)
        assertEquals(jsonPayload, jsonDoc.lines.single())

        val xmlPayload = """<?xml version="1.0" encoding="UTF-8"?><doc title="こんにちは 🌍">$longSegment</doc>"""
        val xmlDoc = PlainTextAndMarkdownParsers.parsePlainText(
            ByteArrayInputStream(xmlPayload.toByteArray(StandardCharsets.UTF_8)),
            PlainTextKind.XML
        )
        assertEquals(PlainTextKind.XML, xmlDoc.kind)
        assertTrue(xmlDoc.lines.single().contains("こんにちは 🌍"))

        val mdPayload = "# 🌍 Unicode Markdown\n\n$longSegment"
        val mdDoc = PlainTextAndMarkdownParsers.parseMarkdown(
            ByteArrayInputStream(mdPayload.toByteArray(StandardCharsets.UTF_8))
        )
        val h1 = mdDoc.blocks[0] as WordBlock.Heading
        assertEquals("🌍 Unicode Markdown", h1.spans.joinToString("") { it.text })
        val p = mdDoc.blocks[1] as WordBlock.Paragraph
        assertEquals(25_000, p.spans.joinToString("") { it.text }.length)
    }

    // endregion

    // region Fixtures & Mock ContentProvider

    private class ProviderEntry(
        val displayName: String,
        val mimeType: String?,
        val bytes: ByteArray
    )

    private class InMemoryDocumentProvider : ContentProvider() {
        val entries = mutableMapOf<String, ProviderEntry>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            val entry = entries[uri.toString()] ?: return null
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val cursor = MatrixCursor(cols)
            val row = cols.map<String, Any?> { col ->
                when (col) {
                    OpenableColumns.DISPLAY_NAME -> entry.displayName
                    OpenableColumns.SIZE -> entry.bytes.size.toLong()
                    else -> null
                }
            }.toTypedArray()
            cursor.addRow(row)
            return cursor
        }

        override fun getType(uri: Uri): String? = entries[uri.toString()]?.mimeType

        override fun openAssetFile(uri: Uri, mode: String): android.content.res.AssetFileDescriptor? {
            val entry = entries[uri.toString()] ?: return null
            val tmp = File.createTempFile("provider_", ".bin", context!!.cacheDir)
            tmp.writeBytes(entry.bytes)
            val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
            return android.content.res.AssetFileDescriptor(pfd, 0, entry.bytes.size.toLong())
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun createSampleDocxBytes(text: String): ByteArray = createZip(
        "word/document.xml" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>$text</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
    )

    private fun createSampleXlsxBytes(rows: Int, includeStyledMergedHeader: Boolean = false): ByteArray {
        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2">
                <font><sz val="11"/></font>
                <font><b/><sz val="12"/><color rgb="FFFFFFFF"/></font>
              </fonts>
              <fills count="3">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
                <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/></patternFill></fill>
              </fills>
              <borders count="1"><border/></borders>
              <cellXfs count="2">
                <xf fontId="0" fillId="0" borderId="0"/>
                <xf fontId="1" fillId="2" borderId="0"/>
              </cellXfs>
            </styleSheet>
        """.trimIndent()

        val sb = StringBuilder(rows * 120)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<cols><col min="1" max="1" width="28" customWidth="1"/></cols>""")
        sb.append("<sheetData>")
        var rowStart = 1
        if (includeStyledMergedHeader) {
            sb.append("""<row r="1"><c r="A1" t="inlineStr" s="1"><is><t>Executive Summary</t></is></c><c r="D1"><v>2026</v></c></row>""")
            rowStart = 2
        }
        for (i in 1..rows) {
            val rNum = if (includeStyledMergedHeader) i + 1 else i
            sb.append("""<row r="$rNum"><c r="A$rNum" t="inlineStr"><is><t>Row $i</t></is></c><c r="B$rNum"><v>$i</v></c></row>""")
        }
        sb.append("</sheetData>")
        if (includeStyledMergedHeader) {
            sb.append("""<mergeCells count="1"><mergeCell ref="A1:C1"/></mergeCells>""")
        }
        sb.append("</worksheet>")

        return createZip(
            "xl/workbook.xml" to workbookXml,
            "xl/_rels/workbook.xml.rels" to relsXml,
            "xl/styles.xml" to stylesXml,
            "xl/worksheets/sheet1.xml" to sb.toString()
        )
    }

    private fun createSamplePptxBytes(title: String): ByteArray = createZip(
        "ppt/presentation.xml" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
            </p:presentation>
        """.trimIndent(),
        "ppt/_rels/presentation.xml.rels" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent(),
        "ppt/slides/slide1.xml" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>$title</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
    )

    private fun createSampleEpubBytes(): ByteArray = createZip(
        "META-INF/container.xml" to """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent(),
        "content.opf" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>EPUB Test</dc:title></metadata>
              <manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest>
              <spine><itemref idref="c1"/></spine>
            </package>
        """.trimIndent(),
        "c1.xhtml" to "<html><body><h1>Ch 1</h1><p>Content</p></body></html>"
    )

    private fun createSampleOdtBytes(): ByteArray = createZip(
        "mimetype" to "application/vnd.oasis.opendocument.text",
        "content.xml" to """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:text><text:p>ODT Paragraph</text:p></office:text></office:body>
            </office:document-content>
        """.trimIndent()
    )

    private fun createZip(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
