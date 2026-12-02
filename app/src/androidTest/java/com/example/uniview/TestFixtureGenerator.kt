package com.example.uniview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class FormatFixture(
    val extension: String,
    val primaryMimeType: String,
    val file: File,
    val expectedContentMarkers: List<String>
)

object TestFixtureGenerator {

    fun generateAll(context: Context): List<FormatFixture> {
        val dir = File(context.cacheDir, "shared_docs/smoke_fixtures").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val testContext = InstrumentationRegistry.getInstrumentation().context

        return listOf(
            writeFixture(dir, "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "sample.docx", buildDocxBytes(), listOf("UniView Smoke DOCX", "AlphaRow")),
            writeFixture(dir, "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "sample.xlsx", buildXlsxBytes(), listOf("Finance", "Q1 Revenue")),
            writeFixture(dir, "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "sample.pptx", buildPptxBytes(), listOf("Slide 1 of 2", "Quarterly Deck")),
            writeFixture(dir, "doc", "application/msword", "sample.doc", buildWord97DocBytes("UniView Legacy Word 97 Fixture\rSecond Paragraph Line\r"), listOf("UniView Legacy Word 97 Fixture")),
            writeFixture(dir, "xls", "application/vnd.ms-excel", "sample.xls", testContext.assets.open("sample.xls").use { it.readBytes() }, listOf("Inventory", "Laptop")),
            writeFixture(dir, "ppt", "application/vnd.ms-powerpoint", "sample.ppt", buildPptBytes(), listOf("Slide 1 of 2", "Legacy Deck Title")),
            writeFixture(dir, "odt", "application/vnd.oasis.opendocument.text", "sample.odt", buildOdtBytes(), listOf("OpenDocument Text Smoke")),
            writeFixture(dir, "ods", "application/vnd.oasis.opendocument.spreadsheet", "sample.ods", buildOdsBytes(), listOf("Expenses", "Travel")),
            writeFixture(dir, "odp", "application/vnd.oasis.opendocument.presentation", "sample.odp", buildOdpBytes(), listOf("Slide 1 of 1", "ODP Presentation Smoke")),
            writeFixture(dir, "epub", "application/epub+zip", "sample.epub", buildEpubBytes(), listOf("Chapter 1 of 2", "Chapter One")),
            writeFixture(dir, "pdf", "application/pdf", "sample.pdf", buildPdfBytes(), listOf("Page 1 of 1")),
            writeFixture(dir, "csv", "text/csv", "sample.csv", "Name,Score\nAlice,98\nBob,91\n".toByteArray(StandardCharsets.UTF_8), listOf("Alice", "98")),
            writeFixture(dir, "tsv", "text/tab-separated-values", "sample.tsv", "Region\tTotal\nWest\t420\n".toByteArray(StandardCharsets.UTF_8), listOf("West", "420")),
            writeFixture(dir, "txt", "text/plain", "sample.txt", "UniView Plain Text Line 1\nLine 2\n".toByteArray(StandardCharsets.UTF_8), listOf("UniView Plain Text Line 1")),
            writeFixture(dir, "md", "text/markdown", "sample.md", "# Markdown Smoke\n\n- **Verified** bullet\n".toByteArray(StandardCharsets.UTF_8), listOf("Markdown Smoke", "Verified")),
            writeFixture(dir, "json", "application/json", "sample.json", """{"service":"UniView","minified":true}""".toByteArray(StandardCharsets.UTF_8), listOf("UniView", "minified")),
            writeFixture(dir, "xml", "application/xml", "sample.xml", "<config><app>UniViewXmlSmoke</app></config>".toByteArray(StandardCharsets.UTF_8), listOf("UniViewXmlSmoke")),
            writeFixture(dir, "rtf", "application/rtf", "sample.rtf", """{\rtf1\ansi{\colortbl;\red30\green58\blue138;}\b\cf1 RTF Smoke Heading\b0\par Body paragraph.\par}""".toByteArray(StandardCharsets.US_ASCII), listOf("RTF Smoke Heading"))
        )
    }

    private fun writeFixture(
        dir: File,
        extension: String,
        primaryMimeType: String,
        fileName: String,
        bytes: ByteArray,
        markers: List<String>
    ): FormatFixture {
        val file = File(dir, fileName)
        file.writeBytes(bytes)
        return FormatFixture(
            extension = extension,
            primaryMimeType = primaryMimeType,
            file = file,
            expectedContentMarkers = markers
        )
    }

    private fun buildDocxBytes(): ByteArray {
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style>
            </w:styles>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
        """.trimIndent()
        val docXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:rPr><w:b/><w:color w:val="1E3A8A"/></w:rPr><w:t>UniView Smoke DOCX</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:tcPr><w:shd w:fill="E2E8F0"/></w:tcPr><w:p><w:r><w:t>AlphaRow</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>Passed</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()
        return createZip(
            "[Content_Types].xml" to """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""",
            "word/styles.xml" to stylesXml,
            "word/_rels/document.xml.rels" to relsXml,
            "word/document.xml" to docXml
        )
    }

    private fun buildXlsxBytes(): ByteArray {
        val wbXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="Finance" sheetId="1" r:id="rId1"/>
                <sheet name="Summary" sheetId="2" r:id="rId2"/>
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
              <si><t>Q1 Revenue</t></si>
              <si><t>Totals</t></si>
            </sst>
        """.trimIndent()
        val stylesXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2"><font><sz val="11"/></font><font><b/><color rgb="FFFFFFFF"/></font></fonts>
              <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/></patternFill></fill></fills>
              <borders count="1"><border/></borders>
              <cellXfs count="2"><xf fontId="0" fillId="0" borderId="0"/><xf fontId="1" fillId="2" borderId="0"/></cellXfs>
            </styleSheet>
        """.trimIndent()
        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1"><c r="A1" t="s" s="1"><v>0</v></c><c r="B1"><v>1200</v></c></row>
                <row r="2"><c r="A2"><f>SUM(B1:B1)</f><v>1200</v></c></row>
              </sheetData>
              <mergeCells count="1"><mergeCell ref="A1:A1"/></mergeCells>
            </worksheet>
        """.trimIndent()
        val sheet2Xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData><row r="1"><c r="A1" t="s"><v>1</v></c></row></sheetData>
            </worksheet>
        """.trimIndent()
        return createZip(
            "xl/workbook.xml" to wbXml,
            "xl/_rels/workbook.xml.rels" to relsXml,
            "xl/sharedStrings.xml" to sstXml,
            "xl/styles.xml" to stylesXml,
            "xl/worksheets/sheet1.xml" to sheet1Xml,
            "xl/worksheets/sheet2.xml" to sheet2Xml
        )
    }

    private fun buildPptxBytes(): ByteArray {
        val presXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <p:sldIdLst>
                <p:sldId id="256" r:id="rId1"/>
                <p:sldId id="257" r:id="rId2"/>
              </p:sldIdLst>
            </p:presentation>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Target="slides/slide1.xml"/>
              <Relationship Id="rId2" Target="slides/slide2.xml"/>
            </Relationships>
        """.trimIndent()
        fun slideXml(title: String, bullet: String) = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld>
                <p:bg><p:bgPr><a:solidFill><a:srgbClr val="F8FAFC"/></a:solidFill></p:bgPr></p:bg>
                <p:spTree>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="ctrTitle"/></p:nvPr></p:nvSpPr>
                    <p:spPr><a:xfrm><a:off x="914400" y="457200"/><a:ext cx="7315200" cy="914400"/></a:xfrm></p:spPr>
                    <p:txBody><a:p><a:r><a:rPr b="1"/><a:t>$title</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                  <p:sp>
                    <p:nvSpPr><p:nvPr><p:ph type="body"/></p:nvPr></p:nvSpPr>
                    <p:txBody><a:p><a:pPr lvl="0"/><a:r><a:t>$bullet</a:t></a:r></a:p></p:txBody>
                  </p:sp>
                </p:spTree>
              </p:cSld>
            </p:sld>
        """.trimIndent()
        return createZip(
            "ppt/presentation.xml" to presXml,
            "ppt/_rels/presentation.xml.rels" to relsXml,
            "ppt/slides/slide1.xml" to slideXml("Quarterly Deck", "Key metric bullet"),
            "ppt/slides/slide2.xml" to slideXml("Next Steps", "Release rollout")
        )
    }

    private fun buildPptBytes(): ByteArray {
        fun record(verInst: Int, type: Int, payload: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            buf.putShort(verInst.toShort())
            buf.putShort(type.toShort())
            buf.putInt(payload.size)
            buf.put(payload)
            return buf.array()
        }
        val persist = record(0, 0x03F3, ByteArray(20))
        val hdrTitle = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array()
        val hdrBody = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()
        val slide1 = persist +
            record(0, 0x0F9F, hdrTitle) +
            record(0, 0x0FA0, "Legacy Deck Title".toByteArray(StandardCharsets.UTF_16LE)) +
            record(0, 0x0F9F, hdrBody) +
            record(0, 0x0FA0, "Slide one bullet".toByteArray(StandardCharsets.UTF_16LE))
        val slide2 = persist +
            record(0, 0x0F9F, hdrTitle) +
            record(0, 0x0FA0, "Legacy Slide Two".toByteArray(StandardCharsets.UTF_16LE))
        val slideList = record(0x000F, 0x0FF0, slide1 + slide2)
        val docRecord = record(0x000F, 0x03E8, slideList)
        return buildOle2Container(listOf("PowerPoint Document" to docRecord))
    }

    private fun buildWord97DocBytes(text: String): ByteArray {
        val textBytes = text.toByteArray(StandardCharsets.UTF_16LE)
        val fcMin = 0x0400
        val fcMac = fcMin + textBytes.size
        val chpFkpPage = 3 // 0x0600
        val papFkpPage = 4 // 0x0800

        // Build 1Table stream: StyleSheet + SectionTable + PlcfbteChpx + PlcfbtePapx + FontTable + DOP + CLX
        val tableOut = ByteArrayOutputStream()

        // StyleSheet: cbStshi=18 (short) + 18 zero bytes
        val stshfOffset = tableOut.size()
        val stshf = ByteArray(20)
        ByteBuffer.wrap(stshf).order(ByteOrder.LITTLE_ENDIAN).putShort(0, 18)
        tableOut.write(stshf)
        val stshfLen = tableOut.size() - stshfOffset

        // SectionTable (PlexOfCps with 1 SED entry: 2 CPs [0, text.length] + 12B SED)
        val sedOffset = tableOut.size()
        val sedBuf = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        sedBuf.putInt(0)
        sedBuf.putInt(text.length)
        sedBuf.putShort(0) // fn
        sedBuf.putInt(-1) // fcSepx = -1 (no SEP sprms)
        sedBuf.putShort(0) // fnMpr
        sedBuf.putInt(0) // fcMpr
        tableOut.write(sedBuf.array())
        val sedLen = tableOut.size() - sedOffset

        // PlcfbteChpx (FIB index 12): 2 FCs + 1 int pn -> 12 bytes
        val plcfChpOffset = tableOut.size()
        val chpBte = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        chpBte.putInt(fcMin)
        chpBte.putInt(fcMac)
        chpBte.putInt(chpFkpPage)
        tableOut.write(chpBte.array())
        val plcfChpLen = tableOut.size() - plcfChpOffset

        // PlcfbtePapx (FIB index 13): 2 FCs + 1 int pn -> 12 bytes
        val plcfPapOffset = tableOut.size()
        val papBte = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        papBte.putInt(fcMin)
        papBte.putInt(fcMac)
        papBte.putInt(papFkpPage)
        tableOut.write(papBte.array())
        val plcfPapLen = tableOut.size() - plcfPapOffset

        // FontTable: stringCount=0, extraDataSz=0
        val fontOffset = tableOut.size()
        tableOut.write(ByteArray(4))
        val fontLen = tableOut.size() - fontOffset

        // DOP (DocumentProperties): 500 zero bytes (DOPAbstractType.getSize() == 500)
        val dopOffset = tableOut.size()
        tableOut.write(ByteArray(500))
        val dopLen = tableOut.size() - dopOffset

        // ComplexFileTable (CLX): clxt=2 (1B) + lcb=20 (4B) + PlexOfCps(2 CPs + 1 PieceDescriptor(8B))
        val clxOffset = tableOut.size()
        val clxBuf = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN)
        clxBuf.put(2.toByte())
        clxBuf.putInt(20)
        clxBuf.putInt(0)
        clxBuf.putInt(text.length)
        clxBuf.putShort(0) // descriptor
        clxBuf.putInt(fcMin) // UTF-16LE file offset (bit 30 = 0)
        clxBuf.putShort(0) // prm
        tableOut.write(clxBuf.array())
        val clxLen = tableOut.size() - clxOffset

        val tableBytes = tableOut.toByteArray()

        // Build WordDocument stream: 5 x 512B pages (FIB + text + CHPX FKP + PAPX FKP)
        val mainBytes = ByteArray(5 * 512)
        val fib = ByteBuffer.wrap(mainBytes).order(ByteOrder.LITTLE_ENDIAN)
        fib.putShort(0x00, 0xA5EC.toShort()) // wIdent
        fib.putShort(0x02, 0x00C1.toShort()) // nFib (Word 97)
        fib.putShort(0x0A, 0x0200.toShort()) // fWhichTblStm = 1 ("1Table")
        fib.putInt(0x18, fcMin)
        fib.putInt(0x1C, fcMac)
        fib.putShort(0x20, 14.toShort()) // csw
        fib.putShort(0x3E, 22.toShort()) // cslw
        fib.putInt(0x40, mainBytes.size) // cbMac
        fib.putInt(0x4C, text.length) // ccpText
        fib.putShort(0x98, 93.toShort()) // cbRgFcLcb
        // FibRgFcLcb97 offsets (pair N is at 0x9A + N * 8)
        fib.putInt(0xA2, stshfOffset); fib.putInt(0xA6, stshfLen) // index 1: Stshf
        fib.putInt(0xCA, sedOffset); fib.putInt(0xCE, sedLen) // index 6: Plcfsed
        fib.putInt(0xFA, plcfChpOffset); fib.putInt(0xFE, plcfChpLen) // index 12: PlcfbteChpx
        fib.putInt(0x102, plcfPapOffset); fib.putInt(0x106, plcfPapLen) // index 13: PlcfbtePapx
        fib.putInt(0x112, fontOffset); fib.putInt(0x116, fontLen) // index 15: Sttbfffn
        fib.putInt(0x192, dopOffset); fib.putInt(0x196, dopLen) // index 31: Dop
        fib.putInt(0x1A2, clxOffset); fib.putInt(0x1A6, clxLen) // index 33: Clx

        System.arraycopy(textBytes, 0, mainBytes, fcMin, textBytes.size)

        // Page 3 (0x0600): CHPX FKP with 1 bold run [fcMin..fcMac]
        val chpBase = chpFkpPage * 512
        fib.putInt(chpBase + 0, fcMin)
        fib.putInt(chpBase + 4, fcMac)
        mainBytes[chpBase + 8] = 128.toByte() // word offset 128 -> byte offset 256
        mainBytes[chpBase + 256] = 3
        mainBytes[chpBase + 257] = 0x35
        mainBytes[chpBase + 258] = 0x08
        mainBytes[chpBase + 259] = 0x01
        mainBytes[chpBase + 511] = 1

        // Page 4 (0x0800): PAPX FKP with 1 default paragraph run [fcMin..fcMac]
        val papBase = papFkpPage * 512
        fib.putInt(papBase + 0, fcMin)
        fib.putInt(papBase + 4, fcMac)
        mainBytes[papBase + 8] = 0
        mainBytes[papBase + 511] = 1

        return buildOle2Container(
            listOf(
                "WordDocument" to mainBytes,
                "1Table" to tableBytes
            )
        )
    }

    /**
     * Minimal pure-Kotlin OLE2 Compound Binary File (CFBF v3, 512-byte sectors) writer.
     * Pads streams >= 4096 bytes so no MiniFAT/MiniStream is needed and avoids touching
     * org.apache.poi writer APIs from androidTest against the R8-shrunk host APK.
     */
    private fun buildOle2Container(streams: List<Pair<String, ByteArray>>): ByteArray {
        require(streams.size in 1..3) { "Supports 1 to 3 streams per single directory sector" }
        val sectorSize = 512
        val paddedStreams = streams.map { (name, raw) ->
            val targetLen = maxOf(raw.size, 4096)
            name to raw.copyOf(targetLen)
        }
        val sectorCounts = paddedStreams.map { (_, data) -> (data.size + sectorSize - 1) / sectorSize }
        val startSectors = IntArray(paddedStreams.size)
        var nextSector = 2 // 0 = FAT, 1 = Directory
        for (i in paddedStreams.indices) {
            startSectors[i] = nextSector
            nextSector += sectorCounts[i]
        }
        val totalSectors = nextSector
        require(totalSectors <= 128) { "Single FAT sector supports up to 128 sectors" }

        val out = ByteArray((1 + totalSectors) * sectorSize) // header + sectors
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

        // Header (512 bytes)
        byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            .copyInto(out, 0)
        buf.putShort(0x18, 0x003E.toShort())
        buf.putShort(0x1A, 0x0003.toShort())
        buf.putShort(0x1C, 0xFFFE.toShort())
        buf.putShort(0x1E, 9.toShort()) // 512B sectors
        buf.putShort(0x20, 6.toShort()) // 64B mini sectors
        buf.putInt(0x2C, 1) // 1 FAT sector
        buf.putInt(0x30, 1) // first Directory sector
        buf.putInt(0x38, 4096) // mini stream cutoff
        buf.putInt(0x3C, -2) // first MiniFAT sector = ENDOFCHAIN
        buf.putInt(0x40, 0)
        buf.putInt(0x44, -2) // first DIFAT sector = ENDOFCHAIN
        buf.putInt(0x48, 0)
        buf.putInt(0x4C, 0) // DIFAT[0] = sector 0
        for (i in 1 until 109) {
            buf.putInt(0x4C + i * 4, -1)
        }

        // Sector 0 (offset 512): FAT
        val fatBase = sectorSize
        for (i in 0 until 128) buf.putInt(fatBase + i * 4, -1)
        buf.putInt(fatBase + 0 * 4, -3) // FATSECT
        buf.putInt(fatBase + 1 * 4, -2) // Directory ENDOFCHAIN
        for (i in paddedStreams.indices) {
            val s0 = startSectors[i]
            val cnt = sectorCounts[i]
            for (k in 0 until cnt - 1) {
                buf.putInt(fatBase + (s0 + k) * 4, s0 + k + 1)
            }
            buf.putInt(fatBase + (s0 + cnt - 1) * 4, -2)
        }

        // Sector 1 (offset 1024): Directory (4 x 128B entries)
        fun writeDirEntry(
            entryIndex: Int,
            name: String,
            type: Byte,
            left: Int,
            right: Int,
            child: Int,
            startSector: Int,
            streamSize: Int
        ) {
            val base = sectorSize * 2 + entryIndex * 128
            val nameWithNull = "$name\u0000".toByteArray(StandardCharsets.UTF_16LE)
            nameWithNull.copyInto(out, base)
            buf.putShort(base + 0x40, nameWithNull.size.toShort())
            out[base + 0x42] = type
            out[base + 0x43] = 1 // black
            buf.putInt(base + 0x44, left)
            buf.putInt(base + 0x48, right)
            buf.putInt(base + 0x4C, child)
            buf.putInt(base + 0x74, startSector)
            buf.putInt(base + 0x78, streamSize)
        }

        writeDirEntry(0, "Root Entry", 5, -1, -1, 1, -2, 0)
        // Sort stream indices by CFBF name order (shorter length first, then uppercase lexicographical)
        val sortedIndices = paddedStreams.indices.sortedWith(
            compareBy<Int>({ paddedStreams[it].first.length }, { paddedStreams[it].first.uppercase() })
        )
        // Store in balanced/chain BST rooted at sortedIndices.size / 2 -> assign entry 1 = root of tree
        val mid = sortedIndices.size / 2
        val ordered = mutableListOf(sortedIndices[mid])
        for (i in sortedIndices.indices) if (i != mid) ordered += sortedIndices[i]
        val leftChild = if (paddedStreams.size >= 2) 2 else -1
        val rightChild = if (paddedStreams.size >= 3) 3 else -1

        val firstIdx = ordered[0]
        writeDirEntry(
            entryIndex = 1,
            name = paddedStreams[firstIdx].first,
            type = 2,
            left = leftChild,
            right = rightChild,
            child = -1,
            startSector = startSectors[firstIdx],
            streamSize = paddedStreams[firstIdx].second.size
        )
        for (pos in 1 until ordered.size) {
            val sIdx = ordered[pos]
            writeDirEntry(
                entryIndex = pos + 1,
                name = paddedStreams[sIdx].first,
                type = 2,
                left = -1,
                right = -1,
                child = -1,
                startSector = startSectors[sIdx],
                streamSize = paddedStreams[sIdx].second.size
            )
        }

        // Write stream sector data
        for (i in paddedStreams.indices) {
            val dataOffset = (1 + startSectors[i]) * sectorSize
            paddedStreams[i].second.copyInto(out, dataOffset)
        }

        return out
    }

    private fun buildOdtBytes(): ByteArray {
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:text>
                <text:h text:outline-level="1">OpenDocument Text Smoke</text:h>
                <text:p>Paragraph body verified.</text:p>
              </office:text></office:body>
            </office:document-content>
        """.trimIndent()
        return createZip(
            "mimetype" to "application/vnd.oasis.opendocument.text",
            "content.xml" to contentXml
        )
    }

    private fun buildOdsBytes(): ByteArray {
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:spreadsheet>
                <table:table table:name="Expenses">
                  <table:table-row>
                    <table:table-cell><text:p>Travel</text:p></table:table-cell>
                    <table:table-cell><text:p>350</text:p></table:table-cell>
                  </table:table-row>
                </table:table>
              </office:spreadsheet></office:body>
            </office:document-content>
        """.trimIndent()
        return createZip(
            "mimetype" to "application/vnd.oasis.opendocument.spreadsheet",
            "content.xml" to contentXml
        )
    }

    private fun buildOdpBytes(): ByteArray {
        val contentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <office:document-content
                xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
                xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0">
              <office:body><office:presentation>
                <draw:page draw:name="page1">
                  <draw:frame svg:x="2cm" svg:y="2cm" svg:width="20cm" svg:height="4cm">
                    <draw:text-box><text:p>ODP Presentation Smoke</text:p></draw:text-box>
                  </draw:frame>
                </draw:page>
              </office:presentation></office:body>
            </office:document-content>
        """.trimIndent()
        return createZip(
            "mimetype" to "application/vnd.oasis.opendocument.presentation",
            "content.xml" to contentXml
        )
    }

    private fun buildEpubBytes(): ByteArray {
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
                <dc:title>UniView EPUB Smoke</dc:title>
                <dc:creator>QA</dc:creator>
              </metadata>
              <manifest>
                <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="ch1"/><itemref idref="ch2"/></spine>
            </package>
        """.trimIndent()
        return createZip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to containerXml,
            "OEBPS/content.opf" to opfXml,
            "OEBPS/ch1.xhtml" to "<html><head><title>Chapter One</title></head><body><h1>Chapter One</h1><p>EPUB verified.</p></body></html>",
            "OEBPS/ch2.xhtml" to "<html><head><title>Chapter Two</title></head><body><p>Second chapter.</p></body></html>"
        )
    }

    private fun buildPdfBytes(): ByteArray {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas: Canvas = page.canvas
        val bgPaint = Paint().apply { color = Color.parseColor("#EEF2FF") }
        canvas.drawRect(36f, 36f, 559f, 140f, bgPaint)
        val textPaint = Paint().apply {
            color = Color.parseColor("#1E3A8A")
            textSize = 24f
            isAntiAlias = true
        }
        canvas.drawText("UniView Minified PDF Smoke", 56f, 96f, textPaint)
        doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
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
