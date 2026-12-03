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

    @Test
    fun parsesDocxStyleInheritanceTextBoxesAlternateContentAndBorderlessNestedTables() {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:docDefaults>
                <w:rPrDefault><w:rPr><w:sz w:val="22"/><w:color w:val="334155"/></w:rPr></w:rPrDefault>
              </w:docDefaults>
              <w:style w:type="paragraph" w:styleId="BaseBody">
                <w:rPr><w:b/><w:sz w:val="26"/></w:rPr>
              </w:style>
              <w:style w:type="paragraph" w:styleId="CalloutBody">
                <w:basedOn w:val="BaseBody"/>
                <w:rPr><w:color w:val="1D4ED8"/></w:rPr>
              </w:style>
            </w:styles>
        """.trimIndent()

        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rImg1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/logo.png"/>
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
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="CalloutBody"/></w:pPr>
                  <w:r><w:t>Inherited Styled Text</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <mc:AlternateContent>
                      <mc:Choice Requires="wps">
                        <w:drawing>
                          <wp:anchor>
                            <a:graphic>
                              <a:graphicData>
                                <wps:wsp>
                                  <wps:txbx>
                                    <w:txbxContent>
                                      <w:p><w:r><w:t>Choice TextBox</w:t></w:r></w:p>
                                    </w:txbxContent>
                                  </wps:txbx>
                                </wps:wsp>
                              </a:graphicData>
                            </a:graphic>
                          </wp:anchor>
                        </w:drawing>
                      </mc:Choice>
                      <mc:Fallback>
                        <w:pict><w:t>Fallback Duplicate</w:t></w:pict>
                      </mc:Fallback>
                    </mc:AlternateContent>
                  </w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <w:drawing>
                      <wp:inline>
                        <wp:extent cx="1270000" cy="635000"/>
                        <a:graphic>
                          <a:graphicData>
                            <pic:pic>
                              <pic:blipFill><a:blip r:embed="rImg1"/></pic:blipFill>
                            </pic:pic>
                          </a:graphicData>
                        </a:graphic>
                      </wp:inline>
                    </w:drawing>
                  </w:r>
                </w:p>
                <w:tbl>
                  <w:tblPr>
                    <w:tblBorders>
                      <w:top w:val="none"/><w:left w:val="none"/>
                      <w:bottom w:val="none"/><w:right w:val="none"/>
                      <w:insideH w:val="none"/><w:insideV w:val="none"/>
                    </w:tblBorders>
                  </w:tblPr>
                  <w:tr>
                    <w:tc>
                      <w:p><w:r><w:t>Outer Cell</w:t></w:r></w:p>
                      <w:tbl>
                        <w:tr><w:tc><w:p><w:r><w:t>Nested Cell</w:t></w:r></w:p></w:tc></w:tr>
                      </w:tbl>
                    </w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val zipBytes = createZipBytes(
            "word/styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "word/_rels/document.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to documentXml.toByteArray(StandardCharsets.UTF_8),
            "word/media/logo.png" to fakePng
        )

        val result = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        val styledPara = result.blocks.filterIsInstance<WordBlock.Paragraph>()
            .first { it.spans.any { s -> s.text.contains("Inherited Styled Text") } }
        val styledSpan = styledPara.spans.first()
        assertTrue(styledSpan.bold)
        assertEquals(13f, styledSpan.fontSizeSp ?: 0f, 0.01f)
        assertEquals(0xFF1D4ED8.toInt(), styledSpan.textColorArgb)

        val allTexts = result.blocks.filterIsInstance<WordBlock.Paragraph>()
            .joinToString(" ") { p -> p.spans.joinToString("") { it.text } }
        assertTrue(allTexts.contains("Choice TextBox"))
        assertTrue(!allTexts.contains("Fallback Duplicate"))

        val imgBlock = result.blocks.filterIsInstance<WordBlock.ImageBlock>().first()
        assertEquals(100f, imgBlock.widthPt ?: 0f, 0.5f)
        assertEquals(50f, imgBlock.heightPt ?: 0f, 0.5f)

        val outerTable = result.blocks.filterIsInstance<WordBlock.Table>().first()
        val outerCell = outerTable.rows[0].cells[0]
        assertEquals(null, outerCell.borderTopArgb)
        assertEquals(null, outerCell.borderBottomArgb)
        assertEquals(null, outerCell.borderLeftArgb)
        assertEquals(null, outerCell.borderRightArgb)
        assertTrue(outerCell.blocks.any { it is WordBlock.Table })
    }

    @Test
    fun parsesPptxMasterLayoutInheritanceGroupShapesConnectorsAndTables() {
        val presentationXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldSz cx="12192000" cy="6858000"/>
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

        val themeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <a:themeElements>
                <a:clrScheme name="Custom">
                  <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
                  <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                  <a:accent1><a:srgbClr val="38BDF8"/></a:accent1>
                </a:clrScheme>
              </a:themeElements>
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
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="609600" y="342900"/><a:ext cx="10972800" cy="1028700"/></a:xfrm>
                    </p:spPr>
                  </p:sp>
                </p:spTree>
              </p:cSld>
            </p:sldLayout>
        """.trimIndent()

        val layoutRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdMaster" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
            </Relationships>
        """.trimIndent()

        val slideRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdLayout" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            </Relationships>
        """.trimIndent()

        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                    <p:txBody><a:p><a:r><a:t>Dark Deck Title</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                  <p:grpSp>
                    <p:grpSpPr>
                      <a:xfrm>
                        <a:off x="1219200" y="1714500"/>
                        <a:ext cx="6096000" cy="3429000"/>
                        <a:chOff x="0" y="0"/>
                        <a:chExt cx="6096000" cy="3429000"/>
                      </a:xfrm>
                    </p:grpSpPr>
                    <p:sp>
                      <p:spPr>
                        <a:xfrm><a:off x="3048000" y="0"/><a:ext cx="3048000" cy="1714500"/></a:xfrm>
                        <a:solidFill><a:schemeClr val="accent1"/></a:solidFill>
                      </p:spPr>
                      <p:txBody><a:p><a:r><a:t>Grouped Card</a:t></a:r></a:p></p:txBody>
                    </p:sp>
                  </p:grpSp>
                  <p:cxnSp>
                    <p:spPr>
                      <a:xfrm><a:off x="609600" y="2000000"/><a:ext cx="609600" cy="0"/></a:xfrm>
                      <a:ln w="25400"><a:solidFill><a:srgbClr val="38BDF8"/></a:solidFill></a:ln>
                    </p:spPr>
                  </p:cxnSp>
                  <p:graphicFrame>
                    <p:xfrm><a:off x="1219200" y="5200000"/><a:ext cx="6096000" cy="1000000"/></p:xfrm>
                    <a:graphic>
                      <a:graphicData>
                        <a:tbl>
                          <a:tblGrid>
                            <a:gridCol w="2032000"/><a:gridCol w="4064000"/>
                          </a:tblGrid>
                          <a:tr h="400000">
                            <a:tc><a:txBody><a:p><a:r><a:t>Key</a:t></a:r></a:p></a:txBody></a:tc>
                            <a:tc><a:txBody><a:p><a:r><a:t>Value</a:t></a:r></a:p></a:txBody></a:tc>
                          </a:tr>
                        </a:tbl>
                      </a:graphicData>
                    </a:graphic>
                  </p:graphicFrame>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()

        val zipBytes = createZip(
            "ppt/presentation.xml" to presentationXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/theme/theme1.xml" to themeXml,
            "ppt/slideMasters/slideMaster1.xml" to masterXml,
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml,
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels,
            "ppt/slides/slide1.xml" to slide1Xml,
            "ppt/slides/_rels/slide1.xml.rels" to slideRels
        )

        val result = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        assertEquals(1, result.slides.size)
        val slide = result.slides[0]
        assertEquals(0xFF0F172A.toInt(), slide.backgroundColorArgb)
        assertEquals(0xFFFFFFFF.toInt(), slide.defaultTextColorArgb)

        val title = slide.elements.filterIsInstance<SlideElement.TextShape>()
            .first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "Dark Deck Title" } } }
        assertNotNull(title.xRatio)
        assertEquals(0.05f, title.xRatio ?: 0f, 0.01f)

        val grouped = slide.elements.filterIsInstance<SlideElement.TextShape>()
            .first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "Grouped Card" } } }
        assertEquals(0.35f, grouped.xRatio ?: 0f, 0.01f)
        assertEquals(0xFF38BDF8.toInt(), grouped.backgroundColorArgb)

        val connector = slide.elements.filterIsInstance<SlideElement.TextShape>()
            .first { it.paragraphs.isEmpty() && it.backgroundColorArgb == 0xFF38BDF8.toInt() }
        assertNotNull(connector.hRatio)

        val table = slide.elements.filterIsInstance<SlideElement.TableElement>().first()
        assertEquals(2, table.columnWidthsPt.size)
        assertTrue(table.columnWidthsPt[1] > table.columnWidthsPt[0])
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
        return createZipBytes(*entries.map { it.first to it.second.toByteArray(StandardCharsets.UTF_8) }.toTypedArray())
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
