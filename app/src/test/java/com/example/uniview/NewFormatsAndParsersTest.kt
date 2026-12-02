package com.example.uniview

import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.SlideElement
import com.example.uniview.model.WordBlock
import com.example.uniview.model.XpsElement
import com.example.uniview.parser.CsvParser
import com.example.uniview.parser.EpubAndXpsParsers
import com.example.uniview.parser.OpenDocumentParsers
import com.example.uniview.parser.PlainTextAndMarkdownParsers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NewFormatsAndParsersTest {

    @Test
    fun parsesPlainTextAndTsv() {
        val json = """{"app":"UniView","ok":true}"""
        val parsedJson = PlainTextAndMarkdownParsers.parsePlainText(
            ByteArrayInputStream(json.toByteArray(StandardCharsets.UTF_8)),
            PlainTextKind.JSON
        )
        assertEquals(PlainTextKind.JSON, parsedJson.kind)
        assertEquals(listOf(json), parsedJson.lines)

        val tsv = "Col1\tCol2\nAlpha\t10\n"
        val parsedTsv = CsvParser.parse(
            ByteArrayInputStream(tsv.toByteArray(StandardCharsets.UTF_8)),
            delimiter = '\t'
        )
        assertEquals(listOf("Col1", "Col2"), parsedTsv.headers)
        assertEquals(listOf("Alpha", "10"), parsedTsv.rows[0])
    }

    @Test
    fun parsesMarkdownHeadingsListsTablesAndCodeBlocks() {
        val md = """
            # Release Notes
            
            - **Fast** rendering
            - *Clean* UI
            
            | Feature | Status |
            | --- | --- |
            | Glass | Ready |
            
            ```kotlin
            val x = 1
            ```
        """.trimIndent()

        val parsed = PlainTextAndMarkdownParsers.parseMarkdown(
            ByteArrayInputStream(md.toByteArray(StandardCharsets.UTF_8))
        )

        val heading = parsed.blocks[0] as WordBlock.Heading
        assertEquals(1, heading.level)
        assertEquals("Release Notes", heading.spans.joinToString("") { it.text })

        val bullet1 = parsed.blocks[1] as WordBlock.Paragraph
        assertEquals("•", bullet1.listMarker)
        assertTrue(bullet1.spans.first().bold)

        val table = parsed.blocks.filterIsInstance<WordBlock.Table>().first()
        assertEquals(2, table.rows.size)

        val code = parsed.blocks.last() as WordBlock.Paragraph
        assertTrue(code.isCodeBlock)
        assertTrue(code.spans.first().text.contains("val x = 1"))
    }

    @Test
    fun parsesRtfFormattingAndColorTable() {
        val rtf = """
            {\rtf1\ansi{\colortbl;\red255\green0\blue0;}{\fonttbl{\f0 Arial;}}
            \qc\b\cf1 Alert Title\b0\par
            \ql\cf0 Normal body text.\par}
        """.trimIndent()

        val parsed = PlainTextAndMarkdownParsers.parseRtf(
            ByteArrayInputStream(rtf.toByteArray(StandardCharsets.US_ASCII))
        )
        assertEquals(2, parsed.blocks.size)
        val first = parsed.blocks[0] as WordBlock.Paragraph
        assertEquals(DocTextAlign.CENTER, first.align)
        assertTrue(first.spans.first().bold)
        assertEquals(0xFFFF0000.toInt(), first.spans.first().textColorArgb)
        assertEquals("Alert Title", first.spans.joinToString("") { it.text }.trim())
    }

    @Test
    fun parsesOdtOdsAndOdp() {
        val odtContent = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0">
              <office:automatic-styles>
                <style:style style:name="P1" style:family="paragraph">
                  <style:text-properties fo:font-weight="bold" fo:color="#112233"/>
                </style:style>
              </office:automatic-styles>
              <office:body>
                <office:text>
                  <text:h text:outline-level="1">ODT Heading</text:h>
                  <text:p text:style-name="P1">Styled ODT Text</text:p>
                </office:text>
              </office:body>
            </office:document-content>
        """.trimIndent()

        val odt = OpenDocumentParsers.parseOdt(ByteArrayInputStream(createZip("content.xml" to odtContent)))
        assertEquals(2, odt.blocks.size)
        assertEquals("ODT Heading", (odt.blocks[0] as WordBlock.Heading).spans.first().text)
        val odtPara = odt.blocks[1] as WordBlock.Paragraph
        assertTrue(odtPara.spans.first().bold)
        assertEquals(0xFF112233.toInt(), odtPara.spans.first().textColorArgb)

        val odsContent = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body>
                <office:spreadsheet>
                  <table:table table:name="Summary">
                    <table:table-row>
                      <table:table-cell><text:p>Item</text:p></table:table-cell>
                      <table:table-cell><text:p>Qty</text:p></table:table-cell>
                    </table:table-row>
                    <table:table-row>
                      <table:table-cell><text:p>Book</text:p></table:table-cell>
                      <table:table-cell table:number-columns-repeated="2"><text:p>5</text:p></table:table-cell>
                    </table:table-row>
                  </table:table>
                </office:spreadsheet>
              </office:body>
            </office:document-content>
        """.trimIndent()

        val ods = OpenDocumentParsers.parseOds(ByteArrayInputStream(createZip("content.xml" to odsContent)))
        assertEquals(1, ods.sheets.size)
        assertEquals("Summary", ods.sheets[0].name)
        assertEquals(listOf("Book", "5", "5"), ods.sheets[0].rows[1].map { it.value })

        val odpContent = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0">
              <office:body>
                <office:presentation>
                  <draw:page draw:name="page1">
                    <draw:frame svg:x="2cm" svg:y="2cm" svg:width="20cm" svg:height="4cm">
                      <draw:text-box><text:p>Slide Title</text:p></draw:text-box>
                    </draw:frame>
                  </draw:page>
                </office:presentation>
              </office:body>
            </office:document-content>
        """.trimIndent()

        val odp = OpenDocumentParsers.parseOdp(ByteArrayInputStream(createZip("content.xml" to odpContent)))
        assertEquals(1, odp.slides.size)
        val el = odp.slides[0].elements[0] as SlideElement.TextShape
        assertEquals("Slide Title", el.paragraphs.first().spans.first().text)
    }

    @Test
    fun parsesEpubAndXps() {
        val containerXml = """
            <?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()
        val opfXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Sample Book</dc:title>
                <dc:creator>Ada</dc:creator>
              </metadata>
              <manifest>
                <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="ch1"/></spine>
            </package>
        """.trimIndent()
        val ch1Html = """
            <html><head><title>Chapter One</title></head><body><h1>Chapter One</h1><p>Hello eBook</p></body></html>
        """.trimIndent()

        val epub = EpubAndXpsParsers.parseEpub(
            ByteArrayInputStream(
                createZip(
                    "META-INF/container.xml" to containerXml,
                    "OEBPS/content.opf" to opfXml,
                    "OEBPS/ch1.xhtml" to ch1Html
                )
            )
        )
        assertEquals("Sample Book", epub.bookTitle)
        assertEquals("Ada", epub.author)
        assertEquals(1, epub.chapters.size)
        assertEquals("Chapter One", epub.chapters[0].title)
        assertTrue(epub.chapters[0].htmlContent.contains("Hello eBook"))

        val fds = """<FixedDocumentSequence><DocumentReference Source="/Documents/1/FixedDocument.fdoc"/></FixedDocumentSequence>"""
        val fdoc = """<FixedDocument><PageContent Source="Pages/1.fpage"/></FixedDocument>"""
        val fpage = """
            <FixedPage Width="800" Height="1000">
              <Path Data="M 10,10 L 100,10 L 100,50 Z" Fill="#FFEEEEEE"/>
              <Glyphs UnicodeString="XPS Header" OriginX="20" OriginY="40" FontRenderingEmSize="18" Fill="#FF000000"/>
            </FixedPage>
        """.trimIndent()

        val xps = EpubAndXpsParsers.parseXps(
            ByteArrayInputStream(
                createZip(
                    "FixedDocumentSequence.fdseq" to fds,
                    "Documents/1/FixedDocument.fdoc" to fdoc,
                    "Documents/1/Pages/1.fpage" to fpage
                )
            )
        )
        assertEquals(1, xps.pages.size)
        assertEquals(2, xps.pages[0].elements.size)
        assertTrue(xps.pages[0].elements[0] is XpsElement.PathElement)
        val glyph = xps.pages[0].elements[1] as XpsElement.GlyphsElement
        assertEquals("XPS Header", glyph.unicodeString)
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
