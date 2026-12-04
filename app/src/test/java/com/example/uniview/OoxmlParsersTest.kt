package com.example.uniview

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.SlideAnimationEffect
import com.example.uniview.model.SlideElement
import com.example.uniview.model.SlideTransitionType
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.model.WordBlock
import com.example.uniview.parser.OoxmlParsers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun parsesPptxBackgroundFillsThemeFontsTransformsCustomGeomTransitionsAndTimings() {
        val presentationXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldSz cx="9144000" cy="5143500"/>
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
              <a:themeElements>
                <a:clrScheme name="Studio">
                  <a:dk1><a:srgbClr val="0F172A"/></a:dk1>
                  <a:lt1><a:srgbClr val="FFFFFF"/></a:lt1>
                  <a:accent1><a:srgbClr val="2563EB"/></a:accent1>
                  <a:accent2><a:srgbClr val="10B981"/></a:accent2>
                </a:clrScheme>
                <a:fontScheme name="StudioFonts">
                  <a:majorFont><a:latin typeface="Georgia"/></a:majorFont>
                  <a:minorFont><a:latin typeface="Consolas"/></a:minorFont>
                </a:fontScheme>
              </a:themeElements>
            </a:theme>
        """.trimIndent()

        val masterXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                         xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:cSld>
                <p:bg>
                  <p:bgPr>
                    <a:blipFill><a:blip r:embed="rBgMaster"/></a:blipFill>
                  </p:bgPr>
                </p:bg>
                <p:spTree/>
              </p:cSld>
              <p:clrMap bg1="lt1" tx1="dk1" accent1="accent1" accent2="accent2"/>
            </p:sldMaster>
        """.trimIndent()

        val masterRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rBgMaster" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/master_bg.png"/>
            </Relationships>
        """.trimIndent()

        val layoutXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:cSld><p:spTree/></p:cSld>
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
            </Relationships>
        """.trimIndent()

        val slide1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="10" name="Hero"/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm rot="900000" flipH="1" flipV="0">
                        <a:off x="914400" y="514350"/><a:ext cx="3657600" cy="1543050"/>
                      </a:xfrm>
                      <a:custGeom>
                        <a:pathLst>
                          <a:path w="100" h="100">
                            <a:moveTo><a:pt x="0" y="0"/></a:moveTo>
                            <a:lnTo><a:pt x="100" y="50"/></a:lnTo>
                            <a:lnTo><a:pt x="0" y="100"/></a:lnTo>
                            <a:close/>
                          </a:path>
                        </a:pathLst>
                      </a:custGeom>
                      <a:gradFill>
                        <a:gsLst>
                          <a:gs pos="0"><a:schemeClr val="accent1"/></a:gs>
                          <a:gs pos="100000"><a:schemeClr val="accent2"/></a:gs>
                        </a:gsLst>
                        <a:lin ang="2700000"/>
                      </a:gradFill>
                    </p:spPr>
                    <p:txBody>
                      <a:p><a:r><a:rPr><a:latin typeface="+mj-lt"/></a:rPr><a:t>Major Serif Heading</a:t></a:r></a:p>
                      <a:p><a:r><a:rPr><a:latin typeface="+mn-lt"/></a:rPr><a:t>Minor Mono Body</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="11" name="StepTwo"/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="5000000" y="1000000"/><a:ext cx="3000000" cy="1000000"/></a:xfrm>
                      <a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill>
                    </p:spPr>
                    <p:txBody><a:p><a:r><a:t>Delayed Reveal</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
              <p:transition spd="slow"><p:fade/></p:transition>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" nodeType="tmRoot">
                      <p:childTnLst>
                        <p:seq>
                          <p:cTn id="2" nodeType="mainSeq">
                            <p:childTnLst>
                              <p:par>
                                <p:cTn id="3" presetID="2">
                                  <p:childTnLst><p:set><p:cBhvr><p:tgtEl><p:spTgt spid="10"/></p:tgtEl></p:cBhvr></p:set></p:childTnLst>
                                </p:cTn>
                              </p:par>
                              <p:par>
                                <p:cTn id="4" presetID="23">
                                  <p:childTnLst><p:set><p:cBhvr><p:tgtEl><p:spTgt spid="11"/></p:tgtEl></p:cBhvr></p:set></p:childTnLst>
                                </p:cTn>
                              </p:par>
                            </p:childTnLst>
                          </p:cTn>
                        </p:seq>
                      </p:childTnLst>
                    </p:cTn>
                  </p:par>
                </p:tnLst>
              </p:timing>
            </p:sld>
        """.trimIndent()

        val slide2Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:bg>
                  <p:bgPr>
                    <a:gradFill>
                      <a:gsLst>
                        <a:gs pos="0"><a:srgbClr val="111827"/></a:gs>
                        <a:gs pos="100000"><a:srgbClr val="1E3A8A"/></a:gs>
                      </a:gsLst>
                      <a:lin ang="5400000"/>
                    </a:gradFill>
                  </p:bgPr>
                </p:bg>
                <p:spTree/>
              </p:cSld>
              <p:transition spd="fast"><p:zoom/></p:transition>
            </p:sld>
        """.trimIndent()

        val masterBgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val zipBytes = createZipBytes(
            "ppt/presentation.xml" to presentationXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/_rels/presentation.xml.rels" to presRels.toByteArray(StandardCharsets.UTF_8),
            "ppt/theme/theme1.xml" to themeXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideMasters/slideMaster1.xml" to masterXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to masterRels.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/slide1.xml" to slide1Xml.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/_rels/slide1.xml.rels" to slide1Rels.toByteArray(StandardCharsets.UTF_8),
            "ppt/slides/slide2.xml" to slide2Xml.toByteArray(StandardCharsets.UTF_8),
            "ppt/media/master_bg.png" to masterBgBytes
        )

        val result = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        assertEquals(2, result.slides.size)

        val s1 = result.slides[0]
        assertArrayEquals(masterBgBytes, s1.backgroundFill?.imageBytes)
        assertEquals(SlideTransitionType.FADE, s1.transitionType)
        assertEquals(800, s1.transitionDurationMs)

        val hero = s1.elements.filterIsInstance<SlideElement.TextShape>().first { it.spId == "10" }
        assertEquals(15f, hero.rotationDeg, 0.01f)
        assertTrue(hero.flipH)
        assertFalse(hero.flipV)
        assertEquals(2, hero.fillStyle?.gradientStops?.size)
        assertEquals(45f, hero.fillStyle?.gradientAngleDeg ?: 0f, 0.1f)
        val svgPath = requireNotNull(hero.customSvgPathData)
        assertTrue(svgPath.contains("M ") && svgPath.contains("Z"))
        assertEquals(DocFontFamily.SERIF, hero.paragraphs[0].spans.first().fontFamily)
        assertEquals(DocFontFamily.MONOSPACE, hero.paragraphs[1].spans.first().fontFamily)
        assertEquals(1, hero.animationStep)
        assertEquals(SlideAnimationEffect.FLY_IN, hero.animationEffect)

        val step2 = s1.elements.filterIsInstance<SlideElement.TextShape>().first { it.spId == "11" }
        assertEquals(2, step2.animationStep)
        assertEquals(SlideAnimationEffect.ZOOM_IN, step2.animationEffect)

        val s2 = result.slides[1]
        assertEquals(SlideTransitionType.ZOOM, s2.transitionType)
        assertEquals(250, s2.transitionDurationMs)
        assertEquals(2, s2.backgroundFill?.gradientStops?.size)
        assertEquals(90f, s2.backgroundFill?.gradientAngleDeg ?: 0f, 0.1f)
    }

    @Test
    fun parsesDocxBackgroundHeadersFootersFootnotesHyperlinksFormattingAndTableRowSpan() {
        val themeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <a:themeElements>
                <a:clrScheme name="DocTheme">
                  <a:accent1><a:srgbClr val="2563EB"/></a:accent1>
                  <a:hlink><a:srgbClr val="0369A1"/></a:hlink>
                </a:clrScheme>
              </a:themeElements>
            </a:theme>
        """.trimIndent()

        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="table" w:styleId="GridAccent">
                <w:tblStylePr w:type="firstRow">
                  <w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr>
                  <w:tcPr><w:shd w:fill="1E3A8A"/></w:tcPr>
                </w:tblStylePr>
                <w:tblStylePr w:type="band1Horz">
                  <w:tcPr><w:shd w:fill="F1F5F9"/></w:tcPr>
                </w:tblStylePr>
              </w:style>
            </w:styles>
        """.trimIndent()

        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rHdr" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/header" Target="header1.xml"/>
              <Relationship Id="rFtr" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer" Target="footer1.xml"/>
              <Relationship Id="rBg" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/watermark.png"/>
              <Relationship Id="rInline" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/inline.png"/>
              <Relationship Id="rLink" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://example.com" TargetMode="External"/>
            </Relationships>
        """.trimIndent()

        val headerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                   xmlns:v="urn:schemas-microsoft-com:vml">
              <w:p><w:r><w:t>ACME Annual Report</w:t></w:r></w:p>
              <w:p><w:r><w:pict><v:shape><v:textpath string="CONFIDENTIAL"/></v:shape></w:pict></w:r></w:p>
            </w:hdr>
        """.trimIndent()

        val footerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:p><w:r><w:t>Page 1 Footer</w:t></w:r></w:p>
            </w:ftr>
        """.trimIndent()

        val footnotesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:footnotes xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:footnote w:type="separator" w:id="-1"><w:p/></w:footnote>
              <w:footnote w:id="1"><w:p><w:r><w:t>Audited Q4 figures.</w:t></w:r></w:p></w:footnote>
            </w:footnotes>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
              <w:background w:color="FFFFFF" w:themeColor="accent1" w:themeTint="20"/>
              <w:body>
                <w:p>
                  <w:r>
                    <w:drawing>
                      <wp:anchor behindDoc="1">
                        <wp:extent cx="5715000" cy="7620000"/>
                        <a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed="rBg"/></pic:blipFill></pic:pic></a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing>
                  </w:r>
                </w:p>
                <w:p>
                  <w:pPr>
                    <w:spacing w:line="360" w:lineRule="auto"/>
                    <w:ind w:firstLine="360"/>
                  </w:pPr>
                  <w:r><w:t>H</w:t></w:r>
                  <w:r><w:rPr><w:vertAlign w:val="subscript"/></w:rPr><w:t>2</w:t></w:r>
                  <w:r><w:rPr><w:vertAlign w:val="superscript"/></w:rPr><w:t>O</w:t></w:r>
                  <w:r><w:footnoteReference w:id="1"/></w:r>
                  <w:hyperlink r:id="rLink"><w:r><w:t>Docs</w:t></w:r></w:hyperlink>
                </w:p>
                <w:p>
                  <w:r>
                    <w:drawing>
                      <wp:inline>
                        <wp:extent cx="1270000" cy="635000"/>
                        <a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed="rInline"/></pic:blipFill></pic:pic></a:graphicData></a:graphic>
                      </wp:inline>
                    </w:drawing>
                  </w:r>
                </w:p>
                <w:tbl>
                  <w:tblPr>
                    <w:tblStyle w:val="GridAccent"/>
                    <w:tblLook w:firstRow="1" w:noHBand="0"/>
                  </w:tblPr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>Header A</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Header B</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:tcPr><w:vMerge w:val="restart"/><w:vAlign w:val="center"/></w:tcPr><w:p><w:r><w:t>Span2</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>R1C2</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:tcPr><w:vMerge/></w:tcPr><w:p/></w:tc>
                    <w:tc><w:p><w:r><w:t>R2C2</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val bgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 8, 7)
        val inlineBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 1, 1)
        val zipBytes = createZipBytes(
            "word/theme/theme1.xml" to themeXml.toByteArray(StandardCharsets.UTF_8),
            "word/styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "word/_rels/document.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "word/header1.xml" to headerXml.toByteArray(StandardCharsets.UTF_8),
            "word/footer1.xml" to footerXml.toByteArray(StandardCharsets.UTF_8),
            "word/footnotes.xml" to footnotesXml.toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to documentXml.toByteArray(StandardCharsets.UTF_8),
            "word/media/watermark.png" to bgBytes,
            "word/media/inline.png" to inlineBytes
        )

        val result = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        assertArrayEquals(bgBytes, result.pageBackgroundFill?.imageBytes)
        assertNotNull(result.pageBackgroundColorArgb)

        val headerText = result.headerBlocks.filterIsInstance<WordBlock.Paragraph>()
            .joinToString(" ") { p -> p.spans.joinToString("") { it.text } }
        assertTrue(headerText.contains("ACME Annual Report"))
        assertTrue(headerText.contains("CONFIDENTIAL"))
        assertTrue(result.footerBlocks.isNotEmpty())

        val richPara = result.blocks.filterIsInstance<WordBlock.Paragraph>()
            .first { p -> p.spans.any { it.text == "H" } }
        assertEquals(1.5f, richPara.lineSpacingMultiplier, 0.05f)
        assertEquals(18f, richPara.firstLineIndentDp, 0.5f)
        assertTrue(richPara.spans.any { it.subscript && it.text == "2" })
        assertTrue(richPara.spans.any { it.superscript && it.text == "O" })
        assertTrue(richPara.spans.any { it.superscript && it.text == "[1]" })
        val linkSpan = richPara.spans.first { it.text == "Docs" }
        assertTrue(linkSpan.underline)
        assertEquals(0xFF0369A1.toInt(), linkSpan.textColorArgb)

        // Inline image stays as ImageBlock; behindDoc full-page image was promoted to pageBackgroundFill
        val imageBlocks = result.blocks.filterIsInstance<WordBlock.ImageBlock>()
        assertEquals(1, imageBlocks.size)
        assertArrayEquals(inlineBytes, imageBlocks[0].bytes)

        // Footnote body appended at bottom of document
        val allDocText = result.blocks.filterIsInstance<WordBlock.Paragraph>()
            .joinToString(" ") { p -> p.spans.joinToString("") { it.text } }
        assertTrue(allDocText.contains("Audited Q4 figures."))

        // Table conditional styles & vertical merge rowSpan
        val tbl = result.blocks.filterIsInstance<WordBlock.Table>().first()
        assertEquals(0xFF1E3A8A.toInt(), tbl.rows[0].cells[0].backgroundColorArgb)
        assertEquals(0xFFF1F5F9.toInt(), tbl.rows[1].cells[1].backgroundColorArgb)
        assertEquals(2, tbl.rows[1].cells[0].rowSpan)
        assertEquals(SlideVerticalAlign.CENTER, tbl.rows[1].cells[0].verticalAlign)
        assertTrue(tbl.rows[2].cells[0].verticalMergeContinue)
    }

    @Test
    fun parsesXlsxNumberFormatsFreezePanesRowHeightsRotationWrapAndDrawings() {
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="Ledger" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()
        val wbRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <numFmts count="1">
                <numFmt numFmtId="164" formatCode="${'$'}#,##0.00"/>
              </numFmts>
              <fonts count="1"><font><sz val="11"/></font></fonts>
              <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
              <borders count="1"><border/></borders>
              <cellXfs count="6">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="164" fontId="0" fillId="0" borderId="0" applyAlignment="1">
                  <alignment vertical="top" wrapText="0" textRotation="45"/>
                </xf>
                <xf numFmtId="10" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="14" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="3" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="11" fontId="0" fillId="0" borderId="0"/>
              </cellXfs>
            </styleSheet>
        """.trimIndent()
        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheetViews>
                <sheetView workbookViewId="0">
                  <pane xSplit="1" ySplit="2" state="frozen"/>
                </sheetView>
              </sheetViews>
              <sheetData>
                <row r="1" ht="30" customHeight="1">
                  <c r="A1" s="1"><v>1234.5</v></c>
                  <c r="B1" s="2"><v>0.256</v></c>
                  <c r="C1" s="3"><v>45000</v></c>
                </row>
                <row r="2">
                  <c r="A2" s="4"><v>98765</v></c>
                  <c r="B2" s="5"><v>1250</v></c>
                  <c r="C2" s="3"><v>61</v></c>
                </row>
              </sheetData>
              <drawing r:id="rDrw1"/>
            </worksheet>
        """.trimIndent()
        val sheetRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rDrw1" Target="../drawings/drawing1.xml"/>
            </Relationships>
        """.trimIndent()
        val drawingXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
                      xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <xdr:twoCellAnchor>
                <xdr:from><xdr:col>1</xdr:col><xdr:row>2</xdr:row></xdr:from>
                <xdr:to><xdr:col>3</xdr:col><xdr:row>5</xdr:row></xdr:to>
                <xdr:pic><xdr:blipFill><a:blip r:embed="rImg1"/></xdr:blipFill></xdr:pic>
              </xdr:twoCellAnchor>
            </xdr:wsDr>
        """.trimIndent()
        val drawingRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rImg1" Target="../media/chart1.png"/>
            </Relationships>
        """.trimIndent()

        val chartBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 5, 6, 7)
        val zipBytes = createZipBytes(
            "xl/workbook.xml" to wbXml.toByteArray(StandardCharsets.UTF_8),
            "xl/_rels/workbook.xml.rels" to wbRels.toByteArray(StandardCharsets.UTF_8),
            "xl/styles.xml" to stylesXml.toByteArray(StandardCharsets.UTF_8),
            "xl/worksheets/sheet1.xml" to sheetXml.toByteArray(StandardCharsets.UTF_8),
            "xl/worksheets/_rels/sheet1.xml.rels" to sheetRels.toByteArray(StandardCharsets.UTF_8),
            "xl/drawings/drawing1.xml" to drawingXml.toByteArray(StandardCharsets.UTF_8),
            "xl/drawings/_rels/drawing1.xml.rels" to drawingRels.toByteArray(StandardCharsets.UTF_8),
            "xl/media/chart1.png" to chartBytes
        )

        val result = OoxmlParsers.parseXlsx(ByteArrayInputStream(zipBytes))
        val sheet = result.sheets[0]
        assertEquals(1, sheet.frozenColCount)
        assertEquals(2, sheet.frozenRowCount)
        assertEquals(40.5f, sheet.rowHeightsDp[0] ?: 0f, 0.01f)

        val a1 = sheet.rows[0][0]
        assertEquals("${'$'}1,234.50", a1.value)
        assertEquals(SlideVerticalAlign.TOP, a1.style.verticalAlign)
        assertFalse(a1.style.wrapText)
        assertEquals(-45f, a1.style.rotationDeg, 0.01f)

        assertEquals("25.60%", sheet.rows[0][1].value)
        assertEquals("03-15-23", sheet.rows[0][2].value)
        assertEquals("98,765", sheet.rows[1][0].value)
        assertTrue(sheet.rows[1][1].value.contains("E+"))
        assertEquals("03-01-00", sheet.rows[1][2].value)

        assertEquals(1, sheet.embeddedImages.size)
        assertArrayEquals(chartBytes, sheet.embeddedImages[0].bytes)
        assertEquals(1, sheet.embeddedImages[0].col)
        assertEquals(2, sheet.embeddedImages[0].row)
    }

    @Test
    fun preservesBoundedNegativeAndBleedCoordinatesInPptx() {
        val presentationXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldSz cx="9144000" cy="5143500"/>
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="2" name="BleedBanner"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm>
                        <a:off x="-914400" y="6000000"/>
                        <a:ext cx="10972800" cy="1000000"/>
                      </a:xfrm>
                    </p:spPr>
                    <p:txBody>
                      <a:bodyPr/>
                      <a:p><a:r><a:t>Bleed Ribbon</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()
        val zipBytes = createZip(
            "ppt/presentation.xml" to presentationXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slideXml
        )

        val result = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        val el = result.slides[0].elements.filterIsInstance<SlideElement.TextShape>().first()
        assertEquals(-0.10f, el.xRatio ?: 0f, 0.005f)
        assertEquals(1.1665f, el.yRatio ?: 0f, 0.005f)
        assertEquals(1.20f, el.wRatio ?: 0f, 0.005f)
    }

    @Test
    fun parsesDocxComplexFieldsAndSymbolsWithoutLeakingInstructions() {
        val docXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:r><w:t xml:space="preserve">Visit </w:t></w:r>
                  <w:r><w:fldChar w:fldCharType="begin"/></w:r>
                  <w:r><w:instrText xml:space="preserve"> HYPERLINK "https://example.org" </w:instrText></w:r>
                  <w:r><w:fldChar w:fldCharType="separate"/></w:r>
                  <w:r><w:t>UniView Portal</w:t></w:r>
                  <w:r><w:fldChar w:fldCharType="end"/></w:r>
                  <w:r><w:t xml:space="preserve"> </w:t></w:r>
                  <w:r><w:sym w:font="Wingdings" w:char="F0FC"/></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t xml:space="preserve">Page </w:t></w:r>
                  <w:r><w:fldChar w:fldCharType="begin"/></w:r>
                  <w:r><w:instrText xml:space="preserve"> PAGE </w:instrText></w:r>
                  <w:r><w:fldChar w:fldCharType="separate"/></w:r>
                  <w:r><w:t>4</w:t></w:r>
                  <w:r><w:fldChar w:fldCharType="end"/></w:r>
                  <w:r><w:t xml:space="preserve"> of </w:t></w:r>
                  <w:fldSimple w:instr=" NUMPAGES "><w:r><w:t>12</w:t></w:r></w:fldSimple>
                </w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val zipBytes = createZip("word/document.xml" to docXml)

        val result = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        val p1 = (result.blocks[0] as WordBlock.Paragraph).spans.joinToString("") { it.text }
        val p2 = (result.blocks[1] as WordBlock.Paragraph).spans.joinToString("") { it.text }

        assertTrue("Expected link display text & checkmark, got: $p1", p1.contains("UniView Portal") && p1.contains("✓"))
        assertFalse("Should not leak raw HYPERLINK instrText: $p1", p1.contains("HYPERLINK"))
        assertEquals("Page 4 of 12", p2)
    }

    @Test
    fun parsesXlsxLegacyIndexedPaletteColors() {
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="Indexed" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
        """.trimIndent()
        val wbRels = """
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
                <font><sz val="11"/><color indexed="2"/></font>
              </fonts>
              <fills count="4">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
                <fill><patternFill patternType="solid"><fgColor indexed="12"/></patternFill></fill>
                <fill><patternFill patternType="solid"><fgColor indexed="64"/></patternFill></fill>
              </fills>
              <borders count="1"><border/></borders>
              <cellXfs count="3">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="0" fontId="1" fillId="2" borderId="0" applyFont="1" applyFill="1"/>
                <xf numFmtId="0" fontId="0" fillId="3" borderId="0" applyFill="1"/>
              </cellXfs>
            </styleSheet>
        """.trimIndent()
        val sheetXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" s="1" t="inlineStr"><is><t>RedOnBlue</t></is></c>
                  <c r="B1" s="2" t="inlineStr"><is><t>AutoFill</t></is></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()
        val zipBytes = createZip(
            "xl/workbook.xml" to wbXml,
            "xl/_rels/workbook.xml.rels" to wbRels,
            "xl/styles.xml" to stylesXml,
            "xl/worksheets/sheet1.xml" to sheetXml
        )

        val result = OoxmlParsers.parseXlsx(ByteArrayInputStream(zipBytes))
        val row = result.sheets[0].rows[0]
        assertEquals(0xFFFF0000.toInt(), row[0].style.textColorArgb)
        assertEquals(0xFF0000FF.toInt(), row[0].style.backgroundColorArgb)
        assertNull(row[1].style.backgroundColorArgb)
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

    @Test
    fun parsesPptxAlternateContentMorphGracefullyAndLineSpacingAutofit() {
        val presentationXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006"
                   xmlns:p159="http://schemas.microsoft.com/office/powerpoint/2015/09/main">
              <p:cSld>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="5" name="CodeBox"/><p:nvPr/></p:nvSpPr>
                    <p:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="4000000" cy="2000000"/></a:xfrm></p:spPr>
                    <p:txBody>
                      <a:bodyPr><a:normAutofit fontScale="85000" lnSpcReduction="20000"/></a:bodyPr>
                      <a:p>
                        <a:pPr><a:lnSpc><a:spcPct val="100000"/></a:lnSpc><a:spcAft><a:spcPts val="200"/></a:spcAft></a:pPr>
                        <a:r><a:rPr sz="1200"/><a:t>} while (true);</a:t></a:r>
                      </a:p>
                    </p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
              <mc:AlternateContent>
                <mc:Choice Requires="p159">
                  <p:transition spd="med"><p159:morph option="byObject"/></p:transition>
                </mc:Choice>
                <mc:Fallback>
                  <p:transition spd="med"><p:fade/></p:transition>
                </mc:Fallback>
              </mc:AlternateContent>
            </p:sld>
        """.trimIndent()

        val zipBytes = createZip(
            "ppt/presentation.xml" to presentationXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slideXml
        )
        val result = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        assertEquals(1, result.slides.size)
        val slide = result.slides[0]
        assertEquals(SlideTransitionType.FADE, slide.transitionType)
        val shape = slide.elements.filterIsInstance<SlideElement.TextShape>().first()
        val para = shape.paragraphs.first()
        assertEquals(0.944f, para.lineSpacingMultiplier, 0.05f)
        assertEquals(2f, para.spacingAfterPt, 0.01f)
    }

    @Test
    fun parsesDocxFirstPageColoredBannerHeaderTwoColTcWAndBehindDocWatermark() {
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rFirst" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/header" Target="header1.xml"/>
              <Relationship Id="rWm" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/wm.png"/>
            </Relationships>
        """.trimIndent()
        val firstHeaderXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                   xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:wps="http://schemas.microsoft.com/office/word/2010/wordprocessingShape"
                   xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">
              <w:p>
                <w:r>
                  <mc:AlternateContent>
                    <mc:Choice Requires="wps">
                      <w:drawing>
                        <wp:anchor>
                          <a:graphic><a:graphicData>
                            <wps:wsp>
                              <wps:spPr><a:solidFill><a:srgbClr val="1E3A8A"/></a:solidFill></wps:spPr>
                              <wps:txbx><w:txbxContent>
                                <w:p><w:r><w:rPr><w:color w:val="FFFFFF"/></w:rPr><w:t>Jane Doe Banner</w:t></w:r></w:p>
                              </w:txbxContent></wps:txbx>
                            </wps:wsp>
                          </a:graphicData></a:graphic>
                        </wp:anchor>
                      </w:drawing>
                    </mc:Choice>
                  </mc:AlternateContent>
                </w:r>
              </w:p>
            </w:hdr>
        """.trimIndent()
        val docXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
              <w:body>
                <w:p>
                  <w:r>
                    <w:drawing>
                      <wp:anchor behindDoc="1">
                        <wp:extent cx="2540000" cy="2540000"/>
                        <a:graphic><a:graphicData><pic:pic><pic:blipFill><a:blip r:embed="rWm"/></pic:blipFill></pic:pic></a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing>
                  </w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:tcPr><w:tcW w:w="1800" w:type="pct"/></w:tcPr><w:p><w:r><w:t>Left Col</w:t></w:r></w:p></w:tc>
                    <w:tc><w:tcPr><w:tcW w:w="3200" w:type="pct"/></w:tcPr><w:p><w:r><w:t>Right Col</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
                <w:sectPr>
                  <w:headerReference w:type="first" r:id="rFirst"/>
                  <w:titlePg/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val wmBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 5, 6, 7)
        val zipBytes = createZipBytes(
            "word/_rels/document.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "word/header1.xml" to firstHeaderXml.toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to docXml.toByteArray(StandardCharsets.UTF_8),
            "word/media/wm.png" to wmBytes
        )

        val word = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        val hdrPara = word.headerBlocks.filterIsInstance<WordBlock.Paragraph>().first()
        assertEquals("Jane Doe Banner", hdrPara.spans.joinToString("") { it.text })
        assertEquals(0xFF1E3A8A.toInt(), hdrPara.backgroundColorArgb)

        // Small/medium behindDoc="1" image must become watermark background with 0.2f alpha, not inline ImageBlock
        assertEquals(0, word.blocks.filterIsInstance<WordBlock.ImageBlock>().size)
        assertArrayEquals(wmBytes, word.pageBackgroundFill?.imageBytes)
        assertEquals(0.2f, word.pageBackgroundFill?.imageAlpha ?: 0f, 0.01f)
        assertTrue(word.pageBackgroundFill?.imageFitCenter == true)

        val tbl = word.blocks.filterIsInstance<WordBlock.Table>().first()
        assertEquals(2, tbl.columnWidthsPt.size)
        assertTrue(tbl.columnWidthsPt[1] > tbl.columnWidthsPt[0])
    }

    @Test
    fun parsesXlsxAdvancedFormulasCommentsHyperlinksConditionalFormattingAndCharts() {
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Q1" sheetId="1" r:id="rId1"/>
                <sheet name="SecretSheet" sheetId="2" state="veryHidden" r:id="rId2"/>
              </sheets>
            </workbook>
        """.trimIndent()
        val wbRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
            </Relationships>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2">
                <font><sz val="11"/></font>
                <font><sz val="11"/><strike/></font>
              </fonts>
              <fills count="2">
                <fill><patternFill patternType="none"/></fill>
                <fill><patternFill patternType="gray125"/></fill>
              </fills>
              <borders count="1"><border/></borders>
              <cellXfs count="2">
                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                <xf numFmtId="0" fontId="1" fillId="0" borderId="0" applyFont="1"/>
              </cellXfs>
              <dxfs count="1">
                <dxf>
                  <font><color rgb="FF991B1B"/></font>
                  <fill><patternFill patternType="solid"><bgColor rgb="FFFEE2E2"/></patternFill></fill>
                </dxf>
              </dxfs>
            </styleSheet>
        """.trimIndent()
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheetPr><tabColor rgb="FF10B981"/></sheetPr>
              <sheetViews><sheetView workbookViewId="0" showGridLines="0"/></sheetViews>
              <sheetData>
                <row r="1">
                  <c r="A1" t="n"><v>10</v></c>
                  <c r="B1" t="n"><v>20</v></c>
                  <c r="C1"><f>SUM(A1:B1)</f></c>
                  <c r="D1"><f>IF(C1&gt;25,"High","Low")</f></c>
                </row>
                <row r="2" s="1">
                  <c r="A2" s="1" t="inlineStr"><is><t>Legacy</t></is></c>
                  <c r="B2" t="n"><v>30</v></c>
                  <c r="C2"><f>AVERAGE(A1:B2)</f></c>
                  <c r="D2" t="inlineStr"><is><t>Docs</t></is></c>
                </row>
                <row r="3" hidden="1">
                  <c r="A3" t="inlineStr"><is><t>HiddenRow</t></is></c>
                </row>
              </sheetData>
              <conditionalFormatting sqref="A1:B2">
                <cfRule type="dataBar" priority="1"><dataBar><color rgb="FF2563EB"/></dataBar></cfRule>
                <cfRule type="cellIs" operator="greaterThan" dxfId="0" priority="2"><formula>25</formula></cfRule>
              </conditionalFormatting>
              <hyperlinks>
                <hyperlink ref="D2" r:id="rLink"/>
                <hyperlink ref="A1" location="Q1!C1"/>
              </hyperlinks>
              <drawing r:id="rDraw"/>
            </worksheet>
        """.trimIndent()
        val sheet1Rels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rLink" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="https://example.com/docs" TargetMode="External"/>
              <Relationship Id="rDraw" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing1.xml"/>
              <Relationship Id="rCmt" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments" Target="../comments1.xml"/>
            </Relationships>
        """.trimIndent()
        val commentsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <comments xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <authors><author>Reviewer</author></authors>
              <commentList>
                <comment ref="C1" authorId="0"><text><r><t>Auto-calculated total</t></r></text></comment>
              </commentList>
            </comments>
        """.trimIndent()
        val drawingXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"
                       xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                       xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"
                       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <xdr:twoCellAnchor>
                <xdr:from><xdr:col>0</xdr:col><xdr:row>4</xdr:row></xdr:from>
                <xdr:to><xdr:col>4</xdr:col><xdr:row>10</xdr:row></xdr:to>
                <xdr:graphicFrame><a:graphic><a:graphicData><c:chart r:id="rChart1"/></a:graphicData></a:graphic></xdr:graphicFrame>
              </xdr:twoCellAnchor>
              <xdr:twoCellAnchor>
                <xdr:from><xdr:col>5</xdr:col><xdr:row>4</xdr:row></xdr:from>
                <xdr:to><xdr:col>7</xdr:col><xdr:row>6</xdr:row></xdr:to>
                <xdr:sp><xdr:txBody><a:p><a:r><a:t>Callout Annotation</a:t></a:r></a:p></xdr:txBody></xdr:sp>
              </xdr:twoCellAnchor>
            </xdr:wsDr>
        """.trimIndent()
        val drawingRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rChart1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart1.xml"/>
            </Relationships>
        """.trimIndent()
        val chartXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"
                          xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <c:chart>
                <c:title><c:tx><c:rich><a:p><a:r><a:t>Quarterly Revenue</a:t></a:r></a:p></c:rich></c:tx></c:title>
                <c:plotArea>
                  <c:barChart>
                    <c:ser>
                      <c:tx><c:v>2026</c:v></c:tx>
                      <c:cat><c:strRef><c:strCache><c:pt idx="0"><c:v>Jan</c:v></c:pt><c:pt idx="1"><c:v>Feb</c:v></c:pt></c:strCache></c:strRef></c:cat>
                      <c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>10</c:v></c:pt><c:pt idx="1"><c:v>20</c:v></c:pt></c:numCache></c:numRef></c:val>
                    </c:ser>
                  </c:barChart>
                </c:plotArea>
              </c:chart>
            </c:chartSpace>
        """.trimIndent()

        val zipBytes = createZip(
            "xl/workbook.xml" to wbXml,
            "xl/_rels/workbook.xml.rels" to wbRels,
            "xl/styles.xml" to stylesXml,
            "xl/worksheets/sheet1.xml" to sheet1Xml,
            "xl/worksheets/_rels/sheet1.xml.rels" to sheet1Rels,
            "xl/worksheets/sheet2.xml" to "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData/></worksheet>",
            "xl/comments1.xml" to commentsXml,
            "xl/drawings/drawing1.xml" to drawingXml,
            "xl/drawings/_rels/drawing1.xml.rels" to drawingRels,
            "xl/charts/chart1.xml" to chartXml
        )

        val res = OoxmlParsers.parseXlsx(ByteArrayInputStream(zipBytes))
        assertEquals(1, res.sheets.size) // veryHidden sheet skipped
        val sheet = res.sheets[0]
        assertEquals("Q1", sheet.name)
        assertEquals(0xFF10B981.toInt(), sheet.tabColorArgb)
        assertFalse(sheet.showGridLines)
        assertEquals(0f, sheet.rowHeightsDp[2] ?: -1f, 0.01f)

        // Evaluated formulas without <v>
        assertEquals("30", sheet.rows[0][2].value)
        assertEquals("SUM(A1:B1)", sheet.rows[0][2].formula)
        assertEquals("High", sheet.rows[0][3].value)
        assertEquals("20", sheet.rows[1][2].value) // AVERAGE(10, 20, 30) = 20

        // Comments, hyperlinks, strike, conditional formatting
        assertEquals("Reviewer: Auto-calculated total", sheet.rows[0][2].comment)
        assertEquals("https://example.com/docs", sheet.rows[1][3].hyperlinkUrl)
        assertTrue(sheet.rows[1][3].style.isHyperlink)
        assertEquals("#Q1!C1", sheet.rows[0][0].hyperlinkUrl)
        assertTrue(sheet.rows[1][0].style.strikethrough)
        assertNotNull(sheet.rows[0][1].style.dataBarFraction)
        assertEquals(0xFFFEE2E2.toInt(), sheet.rows[1][1].style.backgroundColorArgb)

        // Charts and annotations
        assertEquals(1, sheet.charts.size)
        assertEquals("Quarterly Revenue", sheet.charts[0].title)
        assertEquals(listOf("Jan", "Feb"), sheet.charts[0].series[0].categories)
        assertEquals(listOf("Callout Annotation"), sheet.textAnnotations)
    }

    @Test
    fun parsesPptxAdvancedFeaturesBlankPotxChartsSmartArtPresetGeomBulletsAndHiddenSlide() {
        // Part A: Zero-slide .potx template layout preview
        val emptyPresXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val masterXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree/></p:cSld>
              <p:clrMap bg1="lt1" tx1="dk1"/>
            </p:sldMaster>
        """.trimIndent()
        val layoutXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="600000" y="300000"/><a:ext cx="10000000" cy="900000"/></a:xfrm></p:spPr>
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
        val potxZip = createZip(
            "ppt/presentation.xml" to emptyPresXml,
            "ppt/slideMasters/slideMaster1.xml" to masterXml,
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml,
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels
        )
        val potxRes = OoxmlParsers.parsePptx(ByteArrayInputStream(potxZip))
        assertEquals(1, potxRes.slides.size)
        assertTrue(potxRes.slides[0].elements.filterIsInstance<SlideElement.TextShape>().isNotEmpty())

        // Part B: Populated PPTX with hidden slide, slidenum field, diamond + dashed shape, buClr/alphaUc, sup/sub, Chart, SmartArt
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                   xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"
                   xmlns:dgm="http://schemas.openxmlformats.org/drawingml/2006/diagram"
                   xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                   show="0">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:spPr>
                    <a:xfrm><a:off x="500000" y="500000"/><a:ext cx="4000000" cy="2000000"/></a:xfrm>
                    <a:prstGeom prst="diamond"/>
                    <a:ln w="25400"><a:solidFill><a:srgbClr val="EF4444"/></a:solidFill><a:prstDash val="dash"/></a:ln>
                  </p:spPr>
                  <p:txBody>
                    <a:p>
                      <a:pPr><a:buClr><a:srgbClr val="10B981"/></a:buClr><a:buAutoNum type="alphaUc"/></a:pPr>
                      <a:r><a:rPr baseline="30000"/><a:t>Sup</a:t></a:r>
                      <a:r><a:rPr baseline="-25000"/><a:t>Sub</a:t></a:r>
                      <a:fld type="slidenum"><a:t>‹#›</a:t></a:fld>
                    </a:p>
                  </p:txBody>
                </p:sp>
                <p:graphicFrame>
                  <p:xfrm><a:off x="5000000" y="500000"/><a:ext cx="5000000" cy="3000000"/></p:xfrm>
                  <a:graphic><a:graphicData><c:chart r:id="rChart"/></a:graphicData></a:graphic>
                </p:graphicFrame>
                <p:graphicFrame>
                  <p:xfrm><a:off x="500000" y="3200000"/><a:ext cx="4000000" cy="2000000"/></p:xfrm>
                  <a:graphic><a:graphicData><dgm:relIds r:dm="rDgm"/></a:graphicData></a:graphic>
                </p:graphicFrame>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val slideRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rChart" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart1.xml"/>
              <Relationship Id="rDgm" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/diagramData" Target="../diagrams/data1.xml"/>
            </Relationships>
        """.trimIndent()
        val chartXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"
                          xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <c:chart>
                <c:title><c:tx><c:rich><a:p><a:r><a:t>Slide KPI Chart</a:t></a:r></a:p></c:rich></c:tx></c:title>
                <c:plotArea><c:barChart><c:ser>
                  <c:tx><c:v>Actuals</c:v></c:tx>
                  <c:cat><c:strRef><c:strCache><c:pt idx="0"><c:v>Q1</c:v></c:pt></c:strCache></c:strRef></c:cat>
                  <c:val><c:numRef><c:numCache><c:pt idx="0"><c:v>42</c:v></c:pt></c:numCache></c:numRef></c:val>
                </c:ser></c:barChart></c:plotArea>
              </c:chart>
            </c:chartSpace>
        """.trimIndent()
        val diagramXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <dgm:dataModel xmlns:dgm="http://schemas.openxmlformats.org/drawingml/2006/diagram"
                           xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <dgm:ptLst>
                <dgm:pt modelId="1"><dgm:t><a:p><a:r><a:t>Plan</a:t></a:r></a:p></dgm:t></dgm:pt>
                <dgm:pt modelId="2"><dgm:t><a:p><a:r><a:t>Build</a:t></a:r></a:p></dgm:t></dgm:pt>
              </dgm:ptLst>
            </dgm:dataModel>
        """.trimIndent()

        val pptxZip = createZip(
            "ppt/presentation.xml" to presXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slideXml,
            "ppt/slides/_rels/slide1.xml.rels" to slideRels,
            "ppt/charts/chart1.xml" to chartXml,
            "ppt/diagrams/data1.xml" to diagramXml
        )

        val res = OoxmlParsers.parsePptx(ByteArrayInputStream(pptxZip))
        val slide = res.slides[0]
        assertTrue(slide.isHidden)
        val diamondShape = slide.elements.filterIsInstance<SlideElement.TextShape>().first()
        assertNotNull(diamondShape.customSvgPathData)
        assertTrue(diamondShape.isDashed)
        val para = diamondShape.paragraphs[0]
        assertEquals(0xFF10B981.toInt(), para.bulletColorArgb)
        assertEquals("A.", para.bulletChar)
        assertTrue(para.spans[0].superscript)
        assertTrue(para.spans[1].subscript)
        assertEquals("1", para.spans[2].text)

        val chartEl = slide.elements.filterIsInstance<SlideElement.ChartElement>().first()
        assertEquals("Slide KPI Chart", chartEl.chart.title)

        val smartArtShape = slide.elements.filterIsInstance<SlideElement.TextShape>().last()
        val smartText = smartArtShape.paragraphs.joinToString(" ") { p -> p.spans.joinToString("") { it.text } }
        assertTrue(smartText.contains("Plan"))
        assertTrue(smartText.contains("Build"))
    }

    @Test
    fun parsesPortraitPosterWithNegativeOffCanvasDonutUseBgFillLargeFontsSpacersAndInteractiveTriggers() {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="30275213" cy="42479913"/>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:spTree>
                  <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                  <p:grpSpPr><a:xfrm/></p:grpSpPr>
                  <p:sp useBgFill="1">
                    <p:nvSpPr><p:cNvPr id="6" name="Selection Panel"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="-30022800" y="3924300"/><a:ext cx="41567100" cy="34544000"/></a:xfrm>
                      <a:prstGeom prst="donut"><a:avLst><a:gd name="adj" fmla="val 22789"/></a:avLst></a:prstGeom>
                      <a:ln><a:noFill/></a:ln>
                    </p:spPr>
                    <p:style><a:fillRef idx="1"><a:srgbClr val="4472C4"/></a:fillRef></p:style>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="12" name="Poster Title"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="8667749" y="1466377"/><a:ext cx="21207414" cy="3046988"/></a:xfrm>
                      <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                      <a:noFill/>
                    </p:spPr>
                    <p:txBody>
                      <a:bodyPr wrap="square"/>
                      <a:p><a:r><a:rPr sz="9600" b="1"/><a:t>Poster Headline</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="16" name="AbstractBtn"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="-916294" y="10123272"/><a:ext cx="7239000" cy="1323439"/></a:xfrm>
                      <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                      <a:noFill/>
                    </p:spPr>
                    <p:txBody><a:bodyPr/><a:p><a:r><a:rPr sz="8000"/><a:t>ABSTRACT</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:cNvPr id="17" name="IntroBtn"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="1428749" y="13133079"/><a:ext cx="7239000" cy="1323439"/></a:xfrm>
                      <a:prstGeom prst="rect"><a:avLst/></a:prstGeom>
                      <a:noFill/>
                    </p:spPr>
                    <p:txBody><a:bodyPr/><a:p><a:r><a:rPr sz="8000"/><a:t>INTRODUCTION</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                  <p:sp useBgFill="1">
                    <p:nvSpPr><p:cNvPr id="3" name="Abstract_Content"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="12079593" y="10834136"/><a:ext cx="17795570" cy="20787828"/></a:xfrm>
                      <a:prstGeom prst="roundRect"><a:avLst/></a:prstGeom>
                      <a:ln><a:noFill/></a:ln>
                      <a:effectLst><a:innerShdw blurRad="1270000"><a:srgbClr val="25C6FF"/></a:innerShdw></a:effectLst>
                    </p:spPr>
                    <p:style><a:fillRef idx="1"><a:srgbClr val="4472C4"/></a:fillRef></p:style>
                    <p:txBody>
                      <a:bodyPr anchor="ctr"/>
                      <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:r><a:rPr sz="7200"/><a:t>Point One</a:t></a:r></a:p>
                      <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:endParaRPr sz="7200"/></a:p>
                      <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:r><a:rPr sz="7200"/><a:t>Point Two</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                  <p:sp useBgFill="1">
                    <p:nvSpPr><p:cNvPr id="35" name="Introduction_Content"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                    <p:spPr>
                      <a:xfrm><a:off x="12079593" y="10834136"/><a:ext cx="17795570" cy="20787828"/></a:xfrm>
                      <a:prstGeom prst="roundRect"><a:avLst/></a:prstGeom>
                      <a:ln><a:noFill/></a:ln>
                    </p:spPr>
                    <p:style><a:fillRef idx="1"><a:srgbClr val="4472C4"/></a:fillRef></p:style>
                    <p:txBody>
                      <a:bodyPr anchor="ctr"/>
                      <a:p><a:r><a:rPr sz="7200"/><a:t>Intro Content</a:t></a:r></a:p>
                    </p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
              <p:timing>
                <p:tnLst>
                  <p:par>
                    <p:cTn id="1" nodeType="tmRoot">
                      <p:childTnLst>
                        <p:seq>
                          <p:cTn id="2" nodeType="interactiveSeq">
                            <p:stCondLst><p:cond evt="onClick"><p:tgtEl><p:spTgt spid="16"/></p:tgtEl></p:cond></p:stCondLst>
                            <p:childTnLst>
                              <p:par><p:cTn id="3" presetClass="entr"><p:childTnLst><p:set><p:cBhvr><p:tgtEl><p:spTgt spid="3"/></p:tgtEl></p:cBhvr></p:set></p:childTnLst></p:cTn></p:par>
                            </p:childTnLst>
                          </p:cTn>
                        </p:seq>
                        <p:seq>
                          <p:cTn id="13" nodeType="interactiveSeq">
                            <p:stCondLst><p:cond evt="onClick"><p:tgtEl><p:spTgt spid="17"/></p:tgtEl></p:cond></p:stCondLst>
                            <p:childTnLst>
                              <p:par>
                                <p:cTn id="14"><p:childTnLst>
                                  <p:par><p:cTn id="16" presetClass="entr"><p:childTnLst><p:set><p:cBhvr><p:tgtEl><p:spTgt spid="35"/></p:tgtEl></p:cBhvr></p:set></p:childTnLst></p:cTn></p:par>
                                  <p:par><p:cTn id="19" presetClass="exit"><p:childTnLst><p:set><p:cBhvr><p:tgtEl><p:spTgt spid="3"/></p:tgtEl></p:cBhvr></p:set></p:childTnLst></p:cTn></p:par>
                                </p:childTnLst></p:cTn>
                              </p:par>
                            </p:childTnLst>
                          </p:cTn>
                        </p:seq>
                      </p:childTnLst>
                    </p:cTn>
                  </p:par>
                </p:tnLst>
                <p:bldLst>
                  <p:bldP spid="3"/>
                  <p:bldP spid="35"/>
                </p:bldLst>
              </p:timing>
            </p:sld>
        """.trimIndent()

        val pptxZip = createZip(
            "ppt/presentation.xml" to presXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slides/slide1.xml" to slideXml
        )

        val res = OoxmlParsers.parsePptx(ByteArrayInputStream(pptxZip))
        val slide = res.slides.single()

        // True portrait A0 dimensions preserved without 1920x1440 clamping
        assertTrue(slide.widthPt > 2380f)
        assertTrue(slide.heightPt > 3340f)
        assertTrue(slide.widthPt < slide.heightPt)

        val shapes = slide.elements.filterIsInstance<SlideElement.TextShape>()
        val donut = shapes.first { it.spId == "6" }
        assertTrue((donut.xRatio ?: 0f) < -0.95f)
        assertTrue((donut.wRatio ?: 0f) > 1.35f)
        assertNull("useBgFill=1 must not fall back to style/fillRef", donut.fillStyle)
        assertNull(donut.backgroundColorArgb)
        val donutPath = requireNotNull(donut.customSvgPathData)
        assertTrue(donutPath.contains("M 500 0") && donutPath.contains(" 0 1 0 "))

        val headline = shapes.first { it.spId == "12" }
        assertEquals(96f, headline.paragraphs.single().spans.single().fontSizeSp ?: 0f, 0.1f)

        val absBtn = shapes.first { it.spId == "16" }
        assertEquals(80f, absBtn.paragraphs.single().spans.single().fontSizeSp ?: 0f, 0.1f)

        val absPanel = shapes.first { it.spId == "3" }
        assertNull("useBgFill=1 panel must stay transparent over background", absPanel.fillStyle)
        assertNotNull("innerShdw on useBgFill panel provides subtle outline", absPanel.borderColorArgb)
        assertEquals(2, absPanel.paragraphs.size)
        assertTrue("Blank spacer paragraph should increase spacingAfterPt", absPanel.paragraphs[0].spacingAfterPt > 20f)
        assertNull("Interactive bldLst target must not become additive mainSeq step", absPanel.animationStep)

        val introPanel = shapes.first { it.spId == "35" }
        assertNull(introPanel.animationStep)

        assertEquals(2, slide.interactiveTriggers.size)
        assertEquals("16", slide.interactiveTriggers[0].triggerSpId)
        assertEquals(listOf("3"), slide.interactiveTriggers[0].enterSpIds)
        assertEquals("17", slide.interactiveTriggers[1].triggerSpId)
        assertEquals(listOf("35"), slide.interactiveTriggers[1].enterSpIds)
        assertEquals(listOf("3"), slide.interactiveTriggers[1].exitSpIds)
    }

    @Test
    fun parsesPptxEmptyTypePlaceholderMasterStyleBlankSpacerAndQuarterScaleAutofit() {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
              <p:sldSz cx="12192000" cy="6858000"/>
            </p:presentation>
        """.trimIndent()
        val presRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/>
            </Relationships>
        """.trimIndent()
        val masterXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldMaster xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree/></p:cSld>
              <p:txStyles>
                <p:bodyStyle>
                  <a:lvl1pPr>
                    <a:lnSpc><a:spcPct val="90000"/></a:lnSpc>
                    <a:spcBef><a:spcPts val="1000"/></a:spcBef>
                    <a:defRPr sz="2400"/>
                  </a:lvl1pPr>
                </p:bodyStyle>
              </p:txStyles>
            </p:sldMaster>
        """.trimIndent()
        val layoutXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sldLayout xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="ContentPH"/><p:cNvSpPr/><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="609600" y="914400"/><a:ext cx="10000000" cy="5000000"/></a:xfrm></p:spPr>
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
        val slideRels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rL" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
            </Relationships>
        """.trimIndent()
        val slideXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="2" name="ContentPH"/><p:cNvSpPr/><p:nvPr><p:ph idx="1"/></p:nvPr></p:nvSpPr>
                  <p:txBody>
                    <a:bodyPr/>
                    <a:p><a:r><a:t>do {</a:t></a:r></a:p>
                    <a:p><a:endParaRPr sz="2200"/></a:p>
                    <a:p><a:r><a:t>Critical Section</a:t></a:r></a:p>
                  </p:txBody>
                </p:sp>
                <p:sp>
                  <p:nvSpPr><p:cNvPr id="3" name="CodeBox"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                  <p:spPr><a:xfrm><a:off x="609600" y="914400"/><a:ext cx="6000000" cy="4000000"/></a:xfrm></p:spPr>
                  <p:txBody>
                    <a:bodyPr><a:normAutofit fontScale="25000"/></a:bodyPr>
                    <a:p><a:r><a:rPr sz="5800"/><a:t>Scaled Code Line</a:t></a:r></a:p>
                  </p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()

        val zipBytes = createZip(
            "ppt/presentation.xml" to presXml,
            "ppt/_rels/presentation.xml.rels" to presRels,
            "ppt/slideMasters/slideMaster1.xml" to masterXml,
            "ppt/slideLayouts/slideLayout1.xml" to layoutXml,
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to layoutRels,
            "ppt/slides/slide1.xml" to slideXml,
            "ppt/slides/_rels/slide1.xml.rels" to slideRels
        )

        val res = OoxmlParsers.parsePptx(ByteArrayInputStream(zipBytes))
        val shapes = res.slides.single().elements.filterIsInstance<SlideElement.TextShape>()

        val ph = shapes.first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "do {" } } }
        assertEquals(24f, ph.paragraphs[0].spans.single().fontSizeSp ?: 0f, 0.2f)
        assertTrue("Blank paragraph should produce full-line gap", ph.paragraphs[0].spacingAfterPt >= 20f)
        assertEquals(10f, ph.paragraphs[1].spacingBeforePt, 0.2f)

        val scaled = shapes.first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "Scaled Code Line" } } }
        assertEquals(14.5f, scaled.paragraphs.single().spans.single().fontSizeSp ?: 0f, 0.2f)
    }

    @Test
    fun parsesDocxPositionedAnchoredLayoutWithBannerWrappedTextTwoColumnsConnectorsAndWatermark() {
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rHdr" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/header" Target="header1.xml"/>
              <Relationship Id="rPic" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/avatar.png"/>
            </Relationships>
        """.trimIndent()
        val hdrRelsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rWm" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/wm.png"/>
            </Relationships>
        """.trimIndent()
        val headerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                   xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                   xmlns:v="urn:schemas-microsoft-com:vml"
                   xmlns:o="urn:schemas-microsoft-com:office:office">
              <w:p>
                <w:r>
                  <w:pict>
                    <v:shape id="WordPictureWatermark1" style="width:595pt;height:842pt">
                      <v:imagedata r:id="rWm" o:title=""/>
                    </v:shape>
                  </w:pict>
                </w:r>
              </w:p>
            </w:hdr>
        """.trimIndent()
        val docXml = """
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
                  <w:r>
                    <mc:AlternateContent><mc:Choice Requires="wps"><w:drawing>
                      <wp:anchor behindDoc="1" relativeHeight="100">
                        <wp:positionH relativeFrom="page"><wp:posOffset>0</wp:posOffset></wp:positionH>
                        <wp:positionV relativeFrom="margin"><wp:posOffset>0</wp:posOffset></wp:positionV>
                        <wp:extent cx="7559040" cy="1866900"/>
                        <a:graphic><a:graphicData>
                          <wps:wsp>
                            <wps:spPr><a:solidFill><a:srgbClr val="8AB8FF"/></a:solidFill><a:ln><a:noFill/></a:ln></wps:spPr>
                          </wps:wsp>
                        </a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing></mc:Choice></mc:AlternateContent>
                  </w:r>
                  <w:r>
                    <w:drawing>
                      <wp:anchor behindDoc="0" relativeHeight="200" distL="114300" distR="114300">
                        <wp:positionH relativeFrom="column"><wp:posOffset>0</wp:posOffset></wp:positionH>
                        <wp:positionV relativeFrom="paragraph"><wp:posOffset>0</wp:posOffset></wp:positionV>
                        <wp:extent cx="1508760" cy="1874520"/>
                        <wp:wrapSquare wrapText="bothSides"/>
                        <a:graphic><a:graphicData>
                          <pic:pic><pic:blipFill><a:blip r:embed="rPic"/></pic:blipFill></pic:pic>
                        </a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing>
                  </w:r>
                  <w:r><w:rPr><w:sz w:val="72"/><w:color w:val="FFFFFF"/></w:rPr><w:t>ALICE SMITH</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r>
                    <mc:AlternateContent><mc:Choice Requires="wps"><w:drawing>
                      <wp:anchor behindDoc="0" relativeHeight="300">
                        <wp:positionH relativeFrom="margin"><wp:posOffset>0</wp:posOffset></wp:positionH>
                        <wp:positionV relativeFrom="page"><wp:posOffset>3122930</wp:posOffset></wp:positionV>
                        <wp:extent cx="2127250" cy="327660"/>
                        <a:graphic><a:graphicData>
                          <wps:wsp>
                            <wps:spPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:ln><a:noFill/></a:ln></wps:spPr>
                            <wps:txbx><w:txbxContent><w:p><w:r><w:t>CONTACT</w:t></w:r></w:p></w:txbxContent></wps:txbx>
                            <wps:bodyPr/>
                          </wps:wsp>
                        </a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing></mc:Choice></mc:AlternateContent>
                  </w:r>
                  <w:r>
                    <mc:AlternateContent><mc:Choice Requires="wps"><w:drawing>
                      <wp:anchor behindDoc="0" relativeHeight="310">
                        <wp:positionH relativeFrom="margin"><wp:posOffset>2679700</wp:posOffset></wp:positionH>
                        <wp:positionV relativeFrom="page"><wp:posOffset>3122930</wp:posOffset></wp:positionV>
                        <wp:extent cx="4602480" cy="323850"/>
                        <a:graphic><a:graphicData>
                          <wps:wsp>
                            <wps:spPr><a:solidFill><a:srgbClr val="FFFFFF"/></a:solidFill><a:ln><a:noFill/></a:ln></wps:spPr>
                            <wps:txbx><w:txbxContent><w:p><w:r><w:t>SUMMARY</w:t></w:r></w:p></w:txbxContent></wps:txbx>
                            <wps:bodyPr/>
                          </wps:wsp>
                        </a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing></mc:Choice></mc:AlternateContent>
                  </w:r>
                  <w:r>
                    <mc:AlternateContent><mc:Choice Requires="wps"><w:drawing>
                      <wp:anchor behindDoc="0" relativeHeight="320">
                        <wp:positionH relativeFrom="margin"><wp:posOffset>0</wp:posOffset></wp:positionH>
                        <wp:positionV relativeFrom="page"><wp:posOffset>3450000</wp:posOffset></wp:positionV>
                        <wp:extent cx="2179320" cy="0"/>
                        <a:graphic><a:graphicData>
                          <wps:wsp>
                            <wps:cNvCnPr/>
                            <wps:spPr><a:prstGeom prst="line"><a:avLst/></a:prstGeom></wps:spPr>
                            <wps:style><a:lnRef idx="1"><a:srgbClr val="4472C4"/></a:lnRef></wps:style>
                            <wps:bodyPr/>
                          </wps:wsp>
                        </a:graphicData></a:graphic>
                      </wp:anchor>
                    </w:drawing></mc:Choice></mc:AlternateContent>
                  </w:r>
                </w:p>
                <w:sectPr>
                  <w:headerReference w:type="default" r:id="rHdr"/>
                  <w:pgSz w:w="11906" w:h="16838"/>
                  <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                  <w:docGrid w:linePitch="435"/>
                </w:sectPr>
              </w:body>
            </w:document>
        """.trimIndent()
        val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        val zipBytes = createZipBytes(
            "word/_rels/document.xml.rels" to relsXml.toByteArray(StandardCharsets.UTF_8),
            "word/_rels/header1.xml.rels" to hdrRelsXml.toByteArray(StandardCharsets.UTF_8),
            "word/header1.xml" to headerXml.toByteArray(StandardCharsets.UTF_8),
            "word/document.xml" to docXml.toByteArray(StandardCharsets.UTF_8),
            "word/media/avatar.png" to imgBytes,
            "word/media/wm.png" to imgBytes
        )

        val word = OoxmlParsers.parseDocx(ByteArrayInputStream(zipBytes))
        assertEquals(1, word.positionedPages.size)
        val page = word.positionedPages.single()
        assertEquals(595.3f, page.widthPt, 0.2f)
        assertEquals(841.9f, page.heightPt, 0.2f)
        assertNotNull(word.pageBackgroundFill?.imageBytes)
        assertEquals(0.2f, word.pageBackgroundFill?.imageAlpha ?: 0f, 0.01f)

        val textShapes = page.elements.filterIsInstance<SlideElement.TextShape>()
        val banner = textShapes.first { it.backgroundColorArgb == 0xFF8AB8FF.toInt() }
        val title = textShapes.first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "ALICE SMITH" } } }
        // Wrapped title must sit to the right of the wrapSquare image (x > 120pt)
        assertTrue((title.xRatio ?: 0f) * page.widthPt > 120f)
        // Banner must be z-ordered before title
        assertTrue(page.elements.indexOf(banner) < page.elements.indexOf(title))

        val contact = textShapes.first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "CONTACT" } } }
        val summary = textShapes.first { it.paragraphs.any { p -> p.spans.any { s -> s.text == "SUMMARY" } } }
        assertNull("Pure white borderless shape over watermark must stay transparent", contact.backgroundColorArgb)
        assertTrue("SUMMARY must sit in right column beside CONTACT", (summary.xRatio ?: 0f) > (contact.xRatio ?: 0f) + 0.25f)

        val connector = textShapes.first { it.paragraphs.isEmpty() && it.backgroundColorArgb == 0xFF4472C4.toInt() }
        assertTrue((connector.hRatio ?: 0f) * page.heightPt >= 1.5f)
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
