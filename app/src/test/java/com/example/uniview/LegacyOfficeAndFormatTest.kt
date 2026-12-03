package com.example.uniview

import com.example.uniview.model.BadgeCategory
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.SlideElement
import com.example.uniview.parser.LegacyOfficeParsers
import com.example.uniview.util.FormatUtils
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.IndexedColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class LegacyOfficeAndFormatTest {

    @Test
    fun resolvesAllSupportedFormats() {
        assertEquals(DocumentFormat.PDF, DocumentFormat.resolve("application/pdf", "a.pdf"))
        assertEquals(DocumentFormat.DOC, DocumentFormat.resolve("application/msword", "a.doc"))
        assertEquals(
            DocumentFormat.DOCX,
            DocumentFormat.resolve(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "a.docx"
            )
        )
        assertEquals(DocumentFormat.DOTX, DocumentFormat.resolve("application/octet-stream", "template.dotx"))
        assertEquals(DocumentFormat.PPT, DocumentFormat.resolve("application/vnd.ms-powerpoint", "a.ppt"))
        assertEquals(
            DocumentFormat.PPTX,
            DocumentFormat.resolve(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "a.pptx"
            )
        )
        assertEquals(DocumentFormat.PPSX, DocumentFormat.resolve("application/octet-stream", "deck.ppsx"))
        assertEquals(DocumentFormat.XLS, DocumentFormat.resolve("application/vnd.ms-excel", "a.xls"))
        assertEquals(
            DocumentFormat.XLSX,
            DocumentFormat.resolve(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "a.xlsx"
            )
        )
        assertEquals(
            DocumentFormat.XLSM,
            DocumentFormat.resolve("application/vnd.ms-excel.sheet.macroEnabled.12", "macro.xlsm")
        )
        assertEquals(DocumentFormat.CSV, DocumentFormat.resolve("text/csv", "data.csv"))
        assertEquals(DocumentFormat.CSV, DocumentFormat.resolve("text/comma-separated-values", "data.csv"))
        assertEquals(DocumentFormat.TSV, DocumentFormat.resolve("text/plain", "data.tsv"))
        assertEquals(DocumentFormat.TXT, DocumentFormat.resolve("text/plain", "notes.txt"))
        assertEquals(DocumentFormat.MD, DocumentFormat.resolve("text/plain", "README.md"))
        assertEquals(DocumentFormat.LOG, DocumentFormat.resolve("text/plain", "app.log"))
        assertEquals(DocumentFormat.JSON, DocumentFormat.resolve("application/octet-stream", "config.json"))
        assertEquals(DocumentFormat.XML, DocumentFormat.resolve("text/xml", "manifest.xml"))
        assertEquals(DocumentFormat.YAML, DocumentFormat.resolve("application/octet-stream", "ci.yaml"))
        assertEquals(DocumentFormat.YML, DocumentFormat.resolve("text/plain", "docker-compose.yml"))
        assertEquals(DocumentFormat.RTF, DocumentFormat.resolve("application/rtf", "letter.rtf"))
        assertEquals(DocumentFormat.ODT, DocumentFormat.resolve("application/vnd.oasis.opendocument.text", "doc.odt"))
        assertEquals(DocumentFormat.ODS, DocumentFormat.resolve("application/vnd.oasis.opendocument.spreadsheet", "sheet.ods"))
        assertEquals(DocumentFormat.ODP, DocumentFormat.resolve("application/vnd.oasis.opendocument.presentation", "slides.odp"))
        assertEquals(DocumentFormat.EPUB, DocumentFormat.resolve("application/epub+zip", "book.epub"))
        assertEquals(DocumentFormat.XPS, DocumentFormat.resolve("application/vnd.ms-xpsdocument", "doc.xps"))
        assertEquals(DocumentFormat.OXPS, DocumentFormat.resolve("application/octet-stream", "doc.oxps"))
        assertEquals(DocumentFormat.DOCX, DocumentFormat.resolve("application/octet-stream", "notes.docx"))
        assertNull(DocumentFormat.resolve("image/png", "photo.png"))

        assertEquals(BadgeCategory.PDF, DocumentFormat.PDF.category)
        assertEquals(BadgeCategory.WORD, DocumentFormat.DOC.category)
        assertEquals(BadgeCategory.WORD, DocumentFormat.RTF.category)
        assertEquals(BadgeCategory.WORD, DocumentFormat.ODT.category)
        assertEquals(BadgeCategory.SPREADSHEET, DocumentFormat.CSV.category)
        assertEquals(BadgeCategory.SPREADSHEET, DocumentFormat.ODS.category)
        assertEquals(BadgeCategory.PRESENTATION, DocumentFormat.PPTX.category)
        assertEquals(BadgeCategory.PRESENTATION, DocumentFormat.ODP.category)
        assertEquals(BadgeCategory.TEXT, DocumentFormat.MD.category)
        assertEquals(BadgeCategory.TEXT, DocumentFormat.JSON.category)
        assertEquals(BadgeCategory.EBOOK, DocumentFormat.EPUB.category)
        assertEquals(BadgeCategory.EBOOK, DocumentFormat.XPS.category)
    }

    @Test
    fun parsesBinaryXlsWorkbookWithStyling() {
        val baos = ByteArrayOutputStream()
        HSSFWorkbook().use { wb ->
            val sheet = wb.createSheet("Budget")
            val headerFont = wb.createFont().apply {
                bold = true
                color = IndexedColors.WHITE.index
            }
            val headerStyle = wb.createCellStyle().apply {
                setFont(headerFont)
                fillForegroundColor = IndexedColors.LIGHT_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            val row0 = sheet.createRow(0)
            row0.createCell(0).apply {
                setCellValue("Category")
                cellStyle = headerStyle
            }
            row0.createCell(1).setCellValue("Cost")
            val row1 = sheet.createRow(1)
            row1.createCell(0).setCellValue("Cloud")
            row1.createCell(1).setCellValue(125.0)
            wb.write(baos)
        }

        val parsed = LegacyOfficeParsers.parseXls(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(1, parsed.sheets.size)
        assertEquals("Budget", parsed.sheets[0].name)
        assertEquals(listOf("Category", "Cost"), parsed.sheets[0].rows[0].map { it.value })
        assertTrue(parsed.sheets[0].rows[0][0].style.bold)
        assertNotNull(parsed.sheets[0].rows[0][0].style.backgroundColorArgb)
        assertEquals(0xFFFFFFFF.toInt(), parsed.sheets[0].rows[0][0].style.textColorArgb)
        assertEquals(listOf("Cloud", "125"), parsed.sheets[0].rows[1].map { it.value })
    }

    @Test
    fun parsesBinaryPptStream() {
        val titleBytes = "Slide One Title".toByteArray(StandardCharsets.UTF_16LE)
        val bodyBytes = "Bullet A\rBullet B".toByteArray(StandardCharsets.UTF_16LE)

        fun record(verInst: Int, type: Int, payload: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(verInst.toShort())
            buf.putShort(type.toShort())
            buf.putInt(payload.size)
            buf.put(payload)
            return buf.array()
        }

        val textHeaderTitle = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()
        val textHeaderBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()

        val slideListPayload = record(0, 0x03F3, ByteArray(20)) +
            record(0, 0x0F9F, textHeaderTitle) +
            record(0, 0x0FA0, titleBytes) +
            record(0, 0x0F9F, textHeaderBody) +
            record(0, 0x0FA0, bodyBytes)

        val slideListRecord = record(0x000F, 0x0FF0, slideListPayload)
        val docRecord = record(0x000F, 0x03E8, slideListRecord)

        val fsOut = ByteArrayOutputStream()
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(docRecord), "PowerPoint Document")
            fs.writeFilesystem(fsOut)
        }

        val parsed = LegacyOfficeParsers.parsePpt(ByteArrayInputStream(fsOut.toByteArray()))
        assertEquals(1, parsed.slides.size)
        assertEquals(2, parsed.slides[0].elements.size)
        val titleShape = parsed.slides[0].elements[0] as SlideElement.TextShape
        assertEquals("Slide One Title", titleShape.paragraphs.first().spans.joinToString("") { it.text })
        val bodyShape = parsed.slides[0].elements[1] as SlideElement.TextShape
        assertEquals(2, bodyShape.paragraphs.size)
    }

    @Test
    fun parsesBinaryPptEscherPositionedShapeWithFill() {
        fun record(verInst: Int, type: Int, payload: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(verInst.toShort())
            buf.putShort(type.toShort())
            buf.putInt(payload.size)
            buf.put(payload)
            return buf.array()
        }

        val docAtomPayload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(5760)
            .putInt(4320)
            .putInt(0)
            .putInt(0)
            .array()

        // Escher OPT (0xF00B) with 1 property: fillColor (0x0181) = RGB(0x1E, 0x3A, 0x8A)
        val optPayload = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(0x0181.toShort())
            .putInt(0x008A3A1E)
            .array()
        val optRecord = record(0x0013, 0xF00B, optPayload)

        // EscherClientAnchor (0xF010): 8-byte short form (top, left, right, bottom in master units)
        val anchorPayload = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(432)   // top = 10%
            .putShort(576)   // left = 10%
            .putShort(5184)  // right = 90%
            .putShort(1728)  // bottom = 40%
            .array()
        val anchorRecord = record(0x0000, 0xF010, anchorPayload)

        val textHeader = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()
        val textBytes = "Escher Banner".toByteArray(StandardCharsets.UTF_16LE)
        val clientTextbox = record(
            0x000F,
            0xF00D,
            record(0, 0x0F9F, textHeader) + record(0, 0x0FA0, textBytes)
        )

        val spContainer = record(0x000F, 0xF004, optRecord + anchorRecord + clientTextbox)
        val spgrContainer = record(0x000F, 0xF003, spContainer)
        val dgContainer = record(0x000F, 0xF002, spgrContainer)
        val ppDrawing = record(0x000F, 0x040C, dgContainer)
        val slideRecord = record(0x000F, 0x03EE, ppDrawing)

        val docRecord = record(0x000F, 0x03E8, record(0, 0x03E9, docAtomPayload))
        val fullStream = docRecord + slideRecord

        val fsOut = ByteArrayOutputStream()
        POIFSFileSystem().use { fs ->
            fs.createDocument(ByteArrayInputStream(fullStream), "PowerPoint Document")
            fs.writeFilesystem(fsOut)
        }

        val parsed = LegacyOfficeParsers.parsePpt(ByteArrayInputStream(fsOut.toByteArray()))
        assertEquals(1, parsed.slides.size)
        val slide = parsed.slides[0]
        assertEquals(720f, slide.widthPt, 0.5f)
        assertEquals(540f, slide.heightPt, 0.5f)
        val shape = slide.elements.filterIsInstance<SlideElement.TextShape>().first()
        assertEquals("Escher Banner", shape.paragraphs.first().spans.joinToString("") { it.text })
        assertEquals(0xFF1E3A8A.toInt(), shape.backgroundColorArgb)
        assertEquals(0.1f, shape.xRatio ?: 0f, 0.01f)
        assertEquals(0.1f, shape.yRatio ?: 0f, 0.01f)
        assertEquals(0.8f, shape.wRatio ?: 0f, 0.01f)
        assertEquals(0.3f, shape.hRatio ?: 0f, 0.01f)
    }

    @Test
    fun formatsExcelColumnNamesAndFileSizes() {
        assertEquals("A", FormatUtils.excelColumnName(0))
        assertEquals("Z", FormatUtils.excelColumnName(25))
        assertEquals("AA", FormatUtils.excelColumnName(26))
        assertEquals("512 B", FormatUtils.formatFileSize(512))
    }
}
