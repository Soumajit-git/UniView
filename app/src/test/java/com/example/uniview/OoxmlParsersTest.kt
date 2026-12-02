package com.example.uniview

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.SlideElement
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.OoxmlParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OoxmlParsersTest {

    @Test
    fun parsesDocxHeadingsListsColorsAndTables() {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="Heading1">
                <w:name w:val="heading 1"/>
              </w:style>
            </w:styles>
        """.trimIndent()

        val numberingXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:numbering xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:abstractNum w:abstractNumId="1">
                <w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/></w:lvl>
              </w:abstractNum>
              <w:num w:numId="10"><w:abstractNumId w:val="1"/></w:num>
            </w:numbering>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/><w:jc w:val="center"/></w:pPr>
                  <w:r><w:t>Project Overview</w:t></w:r>
                </w:p>
                <w:p>
                  <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="10"/></w:numPr></w:pPr>
                  <w:r><w:rPr><w:b/><w:color w:val="FF0000"/></w:rPr><w:t>First item</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:tcPr><w:shd w:fill="E2E8F0"/></w:tcPr><w:p><w:r><w:t>Col A</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Col B</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>100</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>200</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val zipBytes = createZip(
            "word/styles.xml" to stylesXml,
            "word/numbering.xml" to numberingXml,
            "word/document.xml" to documentXml
        )

        val result = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        assertEquals(3, result.blocks.size)

        val heading = result.blocks[0] as WordBlock.Heading
        assertEquals(1, heading.level)
        assertEquals(DocTextAlign.CENTER, heading.align)
        assertEquals("Project Overview", heading.spans.joinToString("") { it.text })

        val listPara = result.blocks[1] as WordBlock.Paragraph
        assertEquals("1.", listPara.listMarker)
        assertTrue(listPara.spans.first().bold)
        assertEquals(0xFFFF0000.toInt(), listPara.spans.first().textColorArgb)
        assertEquals("First item", listPara.spans.joinToString("") { it.text })

        val table = result.blocks[2] as WordBlock.Table
        assertEquals(2, table.rows.size)
        assertEquals(0xFFE2E8F0.toInt(), table.rows[0].cells[0].backgroundColorArgb)
        val row0Texts = table.rows[0].cells.map { cell ->
            (cell.blocks.first() as WordBlock.Paragraph).spans.joinToString("") { it.text }
        }
        val row1Texts = table.rows[1].cells.map { cell ->
            (cell.blocks.first() as WordBlock.Paragraph).spans.joinToString("") { it.text }
        }
        assertEquals(listOf("Col A", "Col B"), row0Texts)
        assertEquals(listOf("100", "200"), row1Texts)
    }

    @Test
    fun parsesXlsxSheetsSharedStringsStylesAndMerges() {
        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Revenue" sheetId="1" r:id="rId1"/>
              </sheets>
            </workbook>
        """.trimIndent()

        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()

        val sharedStringsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <si><t>Quarter</t></si>
              <si><t>Amount</t></si>
            </sst>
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

        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s" s="1"><v>0</v></c>
                  <c r="C1" t="s"><v>1</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="inlineStr"><is><t>Q1</t></is></c>
                  <c r="B2" t="b"><v>1</v></c>
                  <c r="C2"><v>4500</v></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val zipBytes = createZip(
            "xl/workbook.xml" to workbookXml,
            "xl/_rels/workbook.xml.rels" to relsXml,
            "xl/sharedStrings.xml" to sharedStringsXml,
            "xl/styles.xml" to stylesXml,
            "xl/worksheets/sheet1.xml" to sheet1Xml
        )

        val result = OoxmlParsers.parseXlsx(ByteArrayInputStream(zipBytes))
        assertEquals(1, result.sheets.size)
        val sheet = result.sheets[0]
        assertEquals("Revenue", sheet.name)
        assertEquals(3, sheet.columnCount)
        assertEquals(listOf("Quarter", "", "Amount"), sheet.rows[0].map { it.value })
        assertTrue(sheet.rows[0][0].style.bold)
        assertEquals(0xFF1E3A8A.toInt(), sheet.rows[0][0].style.backgroundColorArgb)
        assertEquals(listOf("Q1", "TRUE", "4500"), sheet.rows[1].map { it.value })
    }

    @Test
    fun parsesPptxSlidesWithSpatialPositionsAndText() {
        val presentationXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst>
                <p:sldId id="256" r:id="rId1"/>
              </p:sldIdLst>
            </p:presentation>
        """.trimIndent()

        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()

        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="ctrTitle"/></p:nvPr></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="914400" y="457200"/><a:ext cx="7315200" cy="914400"/></a:xfrm>
                    </p:spPr>
                    <p:txBody><a:p><a:r><a:t>Annual Review</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="body"/></p:nvPr></p:nvSpPr>
                    <p:txBody>
                      <a:p><a:pPr lvl="0"/><a:r><a:t>Growth up 24%</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()

        val zipBytes = createZip(
            "ppt/presentation.xml" to presentationXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slide1Xml
        )

        val result = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        assertEquals(1, result.slides.size)
        val slide = result.slides[0]
        assertEquals(2, slide.elements.size)

        val titleShape = slide.elements[0] as SlideElement.TextShape
        assertNotNull(titleShape.xRatio)
        assertEquals(
            "Annual Review",
            titleShape.paragraphs.first().spans.joinToString("") { it.text }
        )

        val bodyShape = slide.elements[1] as SlideElement.TextShape
        assertEquals(
            "Growth up 24%",
            bodyShape.paragraphs.first().spans.joinToString("") { it.text }
        )
    }

    @Test(expected = PasswordProtectedDocumentException::class)
    fun detectsEncryptedOle2Ooxml() {
        val header = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
        ) + "EncryptedPackage".toByteArray(StandardCharsets.ISO_8859_1)

        OoxmlParsers.parseDocx(ByteArrayInputStream(header))
    }

    @Test(expected = CorruptedDocumentException::class)
    fun rejectsCorruptedArchive() {
        OoxmlParsers.parseXlsx(ByteArrayInputStream("not a zip".toByteArray()))
    }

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
