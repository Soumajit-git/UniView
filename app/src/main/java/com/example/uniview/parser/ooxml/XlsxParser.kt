package com.example.uniview.parser.ooxml

import com.example.uniview.model.CellData
import com.example.uniview.model.CellStyleInfo
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SheetData
import com.example.uniview.model.SheetImage
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.attributeLocalOrNs
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findElementsByLocalName
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findFirstChildLocal
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseRelationships
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseThemeColors
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseXml
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.partRelsPath
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.readZipEntries
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.resolveDrawingOrExcelColor
import org.w3c.dom.Element
import java.io.InputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

internal object XlsxParser {

    private data class XlsxFont(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val fontSizeSp: Float? = null,
        val colorArgb: Int? = null
    )

    private val BUILTIN_EXCEL_NUM_FMTS = mapOf(
        0 to "General",
        1 to "0",
        2 to "0.00",
        3 to "#,##0",
        4 to "#,##0.00",
        9 to "0%",
        10 to "0.00%",
        11 to "0.00E+00",
        12 to "# ?/?",
        13 to "# ??/??",
        14 to "mm-dd-yy",
        15 to "d-mmm-yy",
        16 to "d-mmm",
        17 to "mmm-yy",
        18 to "h:mm AM/PM",
        19 to "h:mm:ss AM/PM",
        20 to "h:mm",
        21 to "h:mm:ss",
        22 to "m/d/yy h:mm",
        37 to "#,##0 ;(#,##0)",
        38 to "#,##0 ;[Red](#,##0)",
        39 to "#,##0.00;(#,##0.00)",
        40 to "#,##0.00;[Red](#,##0.00)",
        45 to "mm:ss",
        46 to "[h]:mm:ss",
        47 to "mmss.0",
        48 to "##0.0E+0",
        49 to "@"
    )

    fun parse(inputStream: InputStream): RenderedDocument.Spreadsheet {
        val entries = readZipEntries(inputStream)
        val workbookBytes = entries["xl/workbook.xml"]
            ?: throw CorruptedDocumentException("Invalid XLSX structure: missing xl/workbook.xml")

        val relsMap = entries["xl/_rels/workbook.xml.rels"]
            ?.let { parseRelationships(it, baseDir = "xl") }
            .orEmpty()

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let(::parseXlsxSharedStrings)
            .orEmpty()

        val themeColors = entries["xl/theme/theme1.xml"]
            ?.let(::parseThemeColors)
            .orEmpty()

        val cellStyles = entries["xl/styles.xml"]
            ?.let { parseXlsxStyles(it, themeColors) }
            .orEmpty()

        val workbookDoc = parseXml(workbookBytes)
        val sheetElements = findElementsByLocalName(workbookDoc.documentElement, "sheet")

        val sheets = mutableListOf<SheetData>()
        sheetElements.forEachIndexed { index, sheetEl ->
            val name = sheetEl.getAttribute("name").ifBlank { "Sheet ${index + 1}" }
            val rId = sheetEl.attributeLocalOrNs("id")
            val targetPath = rId?.let { relsMap[it] }
                ?: "xl/worksheets/sheet${index + 1}.xml"

            val sheetBytes = entries[targetPath] ?: return@forEachIndexed
            sheets.add(parseXlsxSheet(name, targetPath, sheetBytes, sharedStrings, cellStyles, entries))
        }

        if (sheets.isEmpty()) {
            entries.keys
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .forEachIndexed { index, path ->
                    val bytes = entries[path] ?: return@forEachIndexed
                    sheets.add(parseXlsxSheet("Sheet ${index + 1}", path, bytes, sharedStrings, cellStyles, entries))
                }
        }

        if (sheets.isEmpty()) {
            throw CorruptedDocumentException("No readable worksheets found in XLSX file.")
        }

        return RenderedDocument.Spreadsheet(sheets = sheets)
    }

    private fun parseXlsxStyles(bytes: ByteArray, themeColors: List<Int>): Map<Int, CellStyleInfo> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val root = doc.documentElement

        val customNumFmts = mutableMapOf<Int, String>()
        findFirstChildLocal(root, "numFmts")?.let { numFmtsEl ->
            for (nf in findElementsByLocalName(numFmtsEl, "numFmt")) {
                val id = nf.getAttribute("numFmtId").toIntOrNull() ?: continue
                val code = nf.getAttribute("formatCode")
                if (code.isNotBlank()) {
                    customNumFmts[id] = code
                }
            }
        }

        val fonts = findFirstChildLocal(root, "fonts")?.let { fontsEl ->
            findElementsByLocalName(fontsEl, "font").map { fEl ->
                val bEl = findFirstChildLocal(fEl, "b")
                val bold = bEl != null && bEl.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                val iEl = findFirstChildLocal(fEl, "i")
                val italic = iEl != null && iEl.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                val uEl = findFirstChildLocal(fEl, "u")
                val underline = uEl != null && uEl.getAttribute("val").let { it != "none" }
                val sz = findFirstChildLocal(fEl, "sz")?.getAttribute("val")?.toFloatOrNull()?.coerceIn(8f, 48f)
                val color = findFirstChildLocal(fEl, "color")?.let { resolveDrawingOrExcelColor(it, themeColors) }
                XlsxFont(bold = bold, italic = italic, underline = underline, fontSizeSp = sz, colorArgb = color)
            }
        }.orEmpty()

        val fills = findFirstChildLocal(root, "fills")?.let { fillsEl ->
            findElementsByLocalName(fillsEl, "fill").map { fillEl ->
                val patternFill = findFirstChildLocal(fillEl, "patternFill")
                val patternType = patternFill?.getAttribute("patternType").orEmpty()
                if (patternType == "none" || patternType == "gray125" || patternType.isBlank()) {
                    null
                } else {
                    patternFill?.let { findFirstChildLocal(it, "fgColor") }
                        ?.let { resolveDrawingOrExcelColor(it, themeColors) }
                }
            }
        }.orEmpty()

        val borders = findFirstChildLocal(root, "borders")?.let { bordersEl ->
            findElementsByLocalName(bordersEl, "border").map { bEl ->
                val top = hasExcelBorder(bEl, "top", themeColors)
                val bottom = hasExcelBorder(bEl, "bottom", themeColors)
                val left = hasExcelBorder(bEl, "left", themeColors)
                val right = hasExcelBorder(bEl, "right", themeColors)
                listOf(top, bottom, left, right)
            }
        }.orEmpty()

        val cellXfsEl = findFirstChildLocal(root, "cellXfs") ?: return emptyMap()
        val result = mutableMapOf<Int, CellStyleInfo>()
        findElementsByLocalName(cellXfsEl, "xf").forEachIndexed { idx, xf ->
            val fontIdx = xf.getAttribute("fontId").toIntOrNull() ?: -1
            val fillIdx = xf.getAttribute("fillId").toIntOrNull() ?: -1
            val borderIdx = xf.getAttribute("borderId").toIntOrNull() ?: -1
            val numFmtId = xf.getAttribute("numFmtId").toIntOrNull() ?: 0
            val alignmentEl = findFirstChildLocal(xf, "alignment")

            val font = fonts.getOrNull(fontIdx)
            val fillBg = fills.getOrNull(fillIdx)
            val borderList = borders.getOrNull(borderIdx)

            val align = when (alignmentEl?.getAttribute("horizontal")?.lowercase()) {
                "center", "centercontinuous" -> DocTextAlign.CENTER
                "right" -> DocTextAlign.END
                "justify" -> DocTextAlign.JUSTIFY
                else -> DocTextAlign.START
            }
            val verticalAlign = when (alignmentEl?.getAttribute("vertical")?.lowercase()) {
                "top" -> SlideVerticalAlign.TOP
                "bottom" -> SlideVerticalAlign.BOTTOM
                else -> SlideVerticalAlign.CENTER
            }
            val wrapAttr = alignmentEl?.getAttribute("wrapText").orEmpty()
            val wrapText = !(wrapAttr == "0" || wrapAttr.equals("false", ignoreCase = true))
            val textRot = alignmentEl?.getAttribute("textRotation")?.toIntOrNull() ?: 0
            val rotationDeg = when {
                textRot in 1..90 -> -textRot.toFloat()
                textRot in 91..180 -> (textRot - 90).toFloat()
                else -> 0f
            }

            val formatCode = if (numFmtId == 0) {
                null
            } else {
                customNumFmts[numFmtId] ?: BUILTIN_EXCEL_NUM_FMTS[numFmtId]
            }

            result[idx] = CellStyleInfo(
                backgroundColorArgb = fillBg,
                textColorArgb = font?.colorArgb,
                bold = font?.bold == true,
                italic = font?.italic == true,
                underline = font?.underline == true,
                fontSizeSp = font?.fontSizeSp,
                align = align,
                borderTopArgb = borderList?.getOrNull(0),
                borderBottomArgb = borderList?.getOrNull(1),
                borderLeftArgb = borderList?.getOrNull(2),
                borderRightArgb = borderList?.getOrNull(3),
                wrapText = wrapText,
                verticalAlign = verticalAlign,
                numberFormat = formatCode,
                rotationDeg = rotationDeg
            )
        }
        return result
    }

    private fun formatExcelNumber(rawValue: String, formatCode: String?): String {
        if (formatCode.isNullOrBlank() || formatCode.equals("General", true) || formatCode == "@") {
            return rawValue
        }
        val num = rawValue.toDoubleOrNull() ?: return rawValue

        val sections = splitExcelFormatSections(formatCode)
        val isNegative = num < 0.0
        val activeSection = when {
            isNegative && sections.size >= 2 -> sections[1]
            num == 0.0 && sections.size >= 3 -> sections[2]
            else -> sections.firstOrNull().orEmpty()
        }
        val useParensForNegative = isNegative && sections.size >= 2 &&
            activeSection.contains('(') && activeSection.contains(')')
        val absNum = if (isNegative && sections.size >= 2) abs(num) else num

        val cleaned = stripExcelFormatTags(activeSection)
        if (cleaned.isBlank() || cleaned.equals("General", true)) return rawValue

        val unquoted = stripQuotedLiterals(cleaned)
        if (isExcelDateTimeFormat(unquoted)) {
            return formatExcelDateTime(num, cleaned) ?: rawValue
        }

        if (unquoted.contains('%')) {
            val decimals = countFormatDecimals(unquoted)
            val pattern = buildString {
                append(if (unquoted.contains(',')) "#,##0" else "0")
                if (decimals > 0) {
                    append('.')
                    repeat(decimals) { append('0') }
                }
            }
            val df = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US))
            val formatted = df.format(absNum * 100.0) + "%"
            return if (useParensForNegative) "($formatted)" else formatted
        }

        if (unquoted.contains('/')) {
            return formatExcelFraction(num, unquoted) ?: rawValue
        }

        if (Regex("[0#]E[+-]", RegexOption.IGNORE_CASE).containsMatchIn(unquoted)) {
            val decimals = countFormatDecimals(unquoted.substringBefore('E', unquoted.substringBefore('e')))
            val pattern = buildString {
                append("0")
                if (decimals > 0) {
                    append('.')
                    repeat(decimals) { append('0') }
                }
                append("E00")
            }
            val formatted = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).format(num)
            return if (unquoted.contains("E+", ignoreCase = true) && !formatted.contains("E-")) {
                formatted.replace("E", "E+")
            } else {
                formatted
            }
        }

        val currencySymbol = extractExcelCurrencySymbol(activeSection)
        val decimals = countFormatDecimals(unquoted)
        val hasGrouping = unquoted.contains(',')
        val pattern = buildString {
            append(if (hasGrouping) "#,##0" else "0")
            if (decimals > 0) {
                append('.')
                repeat(decimals) { append('0') }
            }
        }
        val df = DecimalFormat(pattern, DecimalFormatSymbols(Locale.US))
        val formattedNumber = df.format(absNum)
        val withCurrency = if (currencySymbol != null) {
            if (isNegative && !useParensForNegative) {
                "-${currencySymbol}${formattedNumber.removePrefix("-")}"
            } else {
                "$currencySymbol$formattedNumber"
            }
        } else {
            formattedNumber
        }
        return if (useParensForNegative) "($withCurrency)" else withCurrency
    }

    private fun splitExcelFormatSections(code: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in code) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == ';' && !inQuotes -> {
                    result.add(current.toString())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString())
        return result
    }

    private fun stripExcelFormatTags(section: String): String {
        val sb = StringBuilder()
        var i = 0
        var inQuotes = false
        while (i < section.length) {
            val ch = section[i]
            if (ch == '"') {
                inQuotes = !inQuotes
                sb.append(ch)
                i++
            } else if (!inQuotes && ch == '[') {
                val closeIdx = section.indexOf(']', i + 1)
                if (closeIdx > i) {
                    val bracketContent = section.substring(i + 1, closeIdx)
                    if (bracketContent.startsWith("$") && bracketContent.length > 1) {
                        val symbol = bracketContent.substring(1).substringBefore('-')
                        if (symbol.isNotEmpty()) sb.append('"').append(symbol).append('"')
                    } else if (bracketContent.equals("h", ignoreCase = true) ||
                        bracketContent.equals("m", ignoreCase = true) ||
                        bracketContent.equals("s", ignoreCase = true)
                    ) {
                        sb.append(bracketContent)
                    }
                    i = closeIdx + 1
                } else {
                    sb.append(ch)
                    i++
                }
            } else if (!inQuotes && (ch == '_' || ch == '*')) {
                i += 2
            } else if (!inQuotes && ch == '\\') {
                if (i + 1 < section.length) sb.append(section[i + 1])
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString().trim()
    }

    private fun stripQuotedLiterals(s: String): String {
        val sb = StringBuilder()
        var inQuotes = false
        for (ch in s) {
            if (ch == '"') inQuotes = !inQuotes
            else if (!inQuotes) sb.append(ch)
        }
        return sb.toString()
    }

    private fun isExcelDateTimeFormat(unquoted: String): Boolean {
        val lower = unquoted.lowercase(Locale.US)
        if (lower.contains("e+") || lower.contains("e-")) return false
        return lower.any { it == 'y' || it == 'd' || it == 'h' || it == 's' } ||
            lower.contains("am/pm") ||
            (lower.contains("mmm") || lower.contains("mm-"))
    }

    private fun formatExcelDateTime(serial: Double, cleanedFormat: String): String? {
        if (serial < 0.0 || serial > 2_958_465.0) return null
        val wholeDays = floor(serial).toLong()
        val baseDate = if (wholeDays > 59L) {
            LocalDate.of(1899, 12, 30)
        } else {
            LocalDate.of(1899, 12, 31)
        }
        val date = baseDate.plusDays(wholeDays)
        val fraction = (serial - wholeDays).coerceIn(0.0, 0.999999)
        val totalSeconds = (fraction * 86_400.0).roundToInt().coerceIn(0, 86_399)
        val time = LocalTime.ofSecondOfDay(totalSeconds.toLong())

        val hasAmPm = stripQuotedLiterals(cleanedFormat).contains("am/pm", ignoreCase = true)
        val sb = StringBuilder()
        var i = 0
        var inQuotes = false
        var lastTimeUnit = false

        while (i < cleanedFormat.length) {
            val ch = cleanedFormat[i]
            if (ch == '"') {
                inQuotes = !inQuotes
                i++
                continue
            }
            if (inQuotes) {
                sb.append(ch)
                i++
                continue
            }
            val lowerRem = cleanedFormat.substring(i).lowercase(Locale.US)
            when {
                lowerRem.startsWith("am/pm") -> {
                    sb.append(if (time.hour < 12) "AM" else "PM")
                    i += 5
                    lastTimeUnit = true
                }
                lowerRem.startsWith("a/p") -> {
                    sb.append(if (time.hour < 12) "A" else "P")
                    i += 3
                    lastTimeUnit = true
                }
                lowerRem.startsWith("yyyy") -> {
                    sb.append(String.format(Locale.US, "%04d", date.year))
                    i += 4
                    lastTimeUnit = false
                }
                lowerRem.startsWith("yy") -> {
                    sb.append(String.format(Locale.US, "%02d", date.year % 100))
                    i += 2
                    lastTimeUnit = false
                }
                lowerRem.startsWith("mmmm") -> {
                    sb.append(date.month.getDisplayName(TextStyle.FULL, Locale.US))
                    i += 4
                    lastTimeUnit = false
                }
                lowerRem.startsWith("mmm") -> {
                    sb.append(date.month.getDisplayName(TextStyle.SHORT, Locale.US))
                    i += 3
                    lastTimeUnit = false
                }
                lowerRem.startsWith("mm") -> {
                    val isMinute = lastTimeUnit || lowerRem.startsWith("mm:s") || lowerRem.startsWith("mms")
                    val v = if (isMinute) time.minute else date.monthValue
                    sb.append(String.format(Locale.US, "%02d", v))
                    i += 2
                    lastTimeUnit = isMinute
                }
                lowerRem.startsWith("m") -> {
                    val isMinute = lastTimeUnit || lowerRem.startsWith("m:s")
                    val v = if (isMinute) time.minute else date.monthValue
                    sb.append(v)
                    i += 1
                    lastTimeUnit = isMinute
                }
                lowerRem.startsWith("dddd") -> {
                    sb.append(date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US))
                    i += 4
                    lastTimeUnit = false
                }
                lowerRem.startsWith("ddd") -> {
                    sb.append(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US))
                    i += 3
                    lastTimeUnit = false
                }
                lowerRem.startsWith("dd") -> {
                    sb.append(String.format(Locale.US, "%02d", date.dayOfMonth))
                    i += 2
                    lastTimeUnit = false
                }
                lowerRem.startsWith("d") -> {
                    sb.append(date.dayOfMonth)
                    i += 1
                    lastTimeUnit = false
                }
                lowerRem.startsWith("hh") -> {
                    val hr = if (hasAmPm) {
                        val h12 = time.hour % 12
                        if (h12 == 0) 12 else h12
                    } else time.hour
                    sb.append(String.format(Locale.US, "%02d", hr))
                    i += 2
                    lastTimeUnit = true
                }
                lowerRem.startsWith("h") -> {
                    val hr = if (hasAmPm) {
                        val h12 = time.hour % 12
                        if (h12 == 0) 12 else h12
                    } else time.hour
                    sb.append(hr)
                    i += 1
                    lastTimeUnit = true
                }
                lowerRem.startsWith("ss") -> {
                    sb.append(String.format(Locale.US, "%02d", time.second))
                    i += 2
                    lastTimeUnit = true
                }
                lowerRem.startsWith("s") -> {
                    sb.append(time.second)
                    i += 1
                    lastTimeUnit = true
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString().trim()
    }

    private fun countFormatDecimals(unquoted: String): Int {
        val dotIdx = unquoted.indexOf('.')
        if (dotIdx < 0) return 0
        var count = 0
        for (i in (dotIdx + 1) until unquoted.length) {
            val ch = unquoted[i]
            if (ch == '0' || ch == '#') count++
            else if (ch != '?') break
        }
        return count.coerceIn(0, 6)
    }

    private fun extractExcelCurrencySymbol(section: String): String? {
        val bracketCurrency = Regex("\\[\\$([^-\\]]+)").find(section)?.groupValues?.getOrNull(1)
        if (!bracketCurrency.isNullOrBlank()) return bracketCurrency
        val quoted = Regex("\"([^\"]+)\"").find(section)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank() && quoted.any { it in listOf('$', '€', '£', '¥', '₹') }) {
            return quoted
        }
        val unquoted = stripQuotedLiterals(section)
        return listOf("$", "€", "£", "¥", "₹").firstOrNull { unquoted.contains(it) }
    }

    private fun formatExcelFraction(value: Double, unquoted: String): String? {
        val sign = if (value < 0) "-" else ""
        val absVal = abs(value)
        val whole = floor(absVal).toLong()
        val frac = absVal - whole
        if (frac < 1e-6) return "$sign$whole"

        val fixedDenom = Regex("/(\\d+)").find(unquoted)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val (num, den) = if (fixedDenom != null && fixedDenom > 0) {
            (frac * fixedDenom).roundToInt() to fixedDenom
        } else {
            val maxDen = if (unquoted.contains("???")) 999 else if (unquoted.contains("??")) 99 else 9
            bestRationalApprox(frac, maxDen)
        }
        return when {
            num == 0 -> "$sign$whole"
            num == den -> "$sign${whole + 1}"
            whole > 0 -> "$sign$whole $num/$den"
            else -> "$sign$num/$den"
        }
    }

    private fun bestRationalApprox(x: Double, maxDenom: Int): Pair<Int, Int> {
        var bestNum = 1
        var bestDen = 1
        var bestErr = abs(x - 1.0)
        for (d in 1..maxDenom) {
            val n = (x * d).roundToInt()
            val err = abs(x - n.toDouble() / d)
            if (err < bestErr) {
                bestErr = err
                bestNum = n
                bestDen = d
                if (err < 1e-6) break
            }
        }
        return bestNum to bestDen
    }

    private fun hasExcelBorder(borderEl: Element, side: String, themeColors: List<Int>): Int? {
        val sideEl = findFirstChildLocal(borderEl, side) ?: return null
        val style = sideEl.getAttribute("style")
        if (style.isBlank() || style == "none") return null
        val colorEl = findFirstChildLocal(sideEl, "color")
        return colorEl?.let { resolveDrawingOrExcelColor(it, themeColors) } ?: 0xFF94A3B8.toInt()
    }

    private fun parseXlsxSharedStrings(bytes: ByteArray): List<String> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyList()
        return findElementsByLocalName(doc.documentElement, "si").map { si ->
            val sb = StringBuilder()
            val children = si.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.localName ?: node.nodeName.substringAfter(':')) {
                    "t" -> sb.append(node.textContent.orEmpty())
                    "r" -> findFirstChildLocal(node, "t")?.let { sb.append(it.textContent.orEmpty()) }
                }
            }
            sb.toString()
        }
    }

    private fun parseXlsxSheet(
        name: String,
        sheetPath: String,
        bytes: ByteArray,
        sharedStrings: List<String>,
        cellStyles: Map<Int, CellStyleInfo>,
        entries: Map<String, ByteArray>
    ): SheetData {
        val doc = parseXml(bytes)
        val root = doc.documentElement

        var frozenRowCount = 0
        var frozenColCount = 0
        val paneEl = findElementsByLocalName(root, "pane").firstOrNull()
        if (paneEl != null) {
            val state = paneEl.getAttribute("state")
            if (state.equals("frozen", true) || state.equals("frozenSplit", true) || state.isBlank()) {
                frozenColCount = paneEl.getAttribute("xSplit").toDoubleOrNull()?.toInt()?.coerceIn(0, 10) ?: 0
                frozenRowCount = paneEl.getAttribute("ySplit").toDoubleOrNull()?.toInt()?.coerceIn(0, 20) ?: 0
            }
        }

        val colWidthMap = mutableMapOf<Int, Float>()
        for (colEl in findElementsByLocalName(root, "col")) {
            val minC = colEl.getAttribute("min").toIntOrNull()?.minus(1) ?: continue
            val maxC = colEl.getAttribute("max").toIntOrNull()?.minus(1) ?: minC
            val wChars = colEl.getAttribute("width").toFloatOrNull() ?: continue
            val dp = (wChars * 8.2f + 16f).coerceIn(64f, 300f)
            for (c in minC..minOf(maxC, 499)) {
                colWidthMap[c] = dp
            }
        }

        val mergeTopLeft = mutableMapOf<Pair<Int, Int>, Pair<Int, Int>>()
        val mergeShadows = mutableSetOf<Pair<Int, Int>>()
        for (mergeEl in findElementsByLocalName(root, "mergeCell")) {
            val ref = mergeEl.getAttribute("ref")
            val parts = ref.split(':')
            if (parts.size == 2) {
                val (c1, r1) = parseCellRef(parts[0], 0, 0)
                val (c2, r2) = parseCellRef(parts[1], c1, r1)
                val startR = minOf(r1, r2)
                val endR = maxOf(r1, r2)
                val startC = minOf(c1, c2)
                val endC = maxOf(c1, c2)
                val rSpan = (endR - startR + 1).coerceAtLeast(1)
                val cSpan = (endC - startC + 1).coerceAtLeast(1)
                if (rSpan > 1 || cSpan > 1) {
                    mergeTopLeft[startR to startC] = rSpan to cSpan
                    for (rr in startR..endR) {
                        for (cc in startC..endC) {
                            if (rr != startR || cc != startC) {
                                mergeShadows.add(rr to cc)
                            }
                        }
                    }
                }
            }
        }

        val rowElements = findElementsByLocalName(root, "row")
        val rowMap = linkedMapOf<Int, MutableMap<Int, CellData>>()
        val rowHeightsDp = mutableMapOf<Int, Float>()
        var maxRow = -1
        var maxCol = -1
        var fallbackRowIdx = 0

        for (rowEl in rowElements) {
            val rAttr = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: fallbackRowIdx
            fallbackRowIdx = rAttr + 1
            if (rAttr > 20_000) continue

            rowEl.getAttribute("ht").toFloatOrNull()?.let { htPt ->
                if (htPt > 0f) {
                    rowHeightsDp[rAttr] = (htPt * 1.35f).coerceIn(22f, 320f)
                }
            }

            val cellMap = rowMap.getOrPut(rAttr) { mutableMapOf() }
            var fallbackColIdx = 0
            val cellNodes = rowEl.childNodes
            for (i in 0 until cellNodes.length) {
                val cEl = cellNodes.item(i) as? Element ?: continue
                if ((cEl.localName ?: cEl.nodeName.substringAfter(':')) != "c") continue
                val ref = cEl.getAttribute("r")
                val (colIdx, rowIdx) = if (ref.isNotBlank()) {
                    parseCellRef(ref, fallbackColIdx, rAttr)
                } else {
                    fallbackColIdx to rAttr
                }
                fallbackColIdx = colIdx + 1
                if (colIdx > 499) continue

                val type = cEl.getAttribute("t")
                val styleIdx = cEl.getAttribute("s").toIntOrNull()
                val style = styleIdx?.let { cellStyles[it] } ?: CellStyleInfo()
                val vText = findFirstChildLocal(cEl, "v")?.textContent
                val rawValue = when (type) {
                    "s" -> {
                        val idx = vText?.toIntOrNull()
                        if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                    }
                    "inlineStr" -> {
                        val isEl = findFirstChildLocal(cEl, "is")
                        if (isEl != null) {
                            findElementsByLocalName(isEl, "t").joinToString("") { it.textContent }
                        } else ""
                    }
                    "b" -> if (vText == "1" || vText.equals("true", true)) "TRUE" else "FALSE"
                    "str", "e" -> vText.orEmpty()
                    else -> vText ?: ""
                }
                val isNumericCell = type.isBlank() || type == "n"
                val value = if (isNumericCell && rawValue.isNotBlank()) {
                    formatExcelNumber(rawValue, style.numberFormat)
                } else {
                    rawValue
                }

                val span = mergeTopLeft[rowIdx to colIdx]
                val isShadow = (rowIdx to colIdx) in mergeShadows
                if (value.isNotEmpty() || style != CellStyleInfo() || span != null) {
                    val targetRowMap = if (rowIdx == rAttr) cellMap else rowMap.getOrPut(rowIdx) { mutableMapOf() }
                    targetRowMap[colIdx] = CellData(
                        value = value,
                        style = style,
                        colSpan = span?.second ?: 1,
                        rowSpan = span?.first ?: 1,
                        isMergedShadow = isShadow
                    )
                    if (rowIdx > maxRow) maxRow = rowIdx
                    if (colIdx > maxCol) maxCol = colIdx
                }
            }
        }

        val embeddedImages = parseXlsxDrawings(root, sheetPath, entries)

        if (maxRow < 0 || maxCol < 0) {
            return SheetData(
                name = name,
                rows = emptyList(),
                columnCount = 0,
                rowHeightsDp = rowHeightsDp,
                frozenRowCount = frozenRowCount,
                frozenColCount = frozenColCount,
                embeddedImages = embeddedImages
            )
        }

        val colCount = maxCol + 1
        val rows = (0..maxRow).map { rIdx ->
            val cells = rowMap[rIdx]
            List(colCount) { cIdx ->
                cells?.get(cIdx) ?: CellData(
                    value = "",
                    isMergedShadow = (rIdx to cIdx) in mergeShadows
                )
            }
        }

        val colWidths = List(colCount) { cIdx ->
            colWidthMap[cIdx] ?: run {
                var maxLen = 6
                for (r in 0 until minOf(rows.size, 40)) {
                    val len = rows[r][cIdx].value.length
                    if (len > maxLen) maxLen = len
                }
                (maxLen * 8.2f + 24f).coerceIn(88f, 250f)
            }
        }

        return SheetData(
            name = name,
            rows = rows,
            columnCount = colCount,
            columnWidthsDp = colWidths,
            rowHeightsDp = rowHeightsDp,
            frozenRowCount = frozenRowCount,
            frozenColCount = frozenColCount,
            embeddedImages = embeddedImages
        )
    }

    private fun parseXlsxDrawings(
        sheetRoot: Element,
        sheetPath: String,
        entries: Map<String, ByteArray>
    ): List<SheetImage> {
        val drawingEls = findElementsByLocalName(sheetRoot, "drawing")
        if (drawingEls.isEmpty()) return emptyList()
        val sheetDir = sheetPath.substringBeforeLast('/', "xl/worksheets")
        val sheetRels = entries[partRelsPath(sheetPath)]
            ?.let { parseRelationships(it, baseDir = sheetDir) }
            .orEmpty()
        if (sheetRels.isEmpty()) return emptyList()

        val images = mutableListOf<SheetImage>()
        for (drawingEl in drawingEls) {
            val rId = drawingEl.attributeLocalOrNs("id") ?: continue
            val drawingPath = sheetRels[rId] ?: continue
            val drawingBytes = entries[drawingPath] ?: continue
            val drawingDoc = runCatching { parseXml(drawingBytes) }.getOrNull() ?: continue
            val drawingDir = drawingPath.substringBeforeLast('/', "xl/drawings")
            val drawingRels = entries[partRelsPath(drawingPath)]
                ?.let { parseRelationships(it, baseDir = drawingDir) }
                .orEmpty()

            val anchors = findElementsByLocalName(drawingDoc.documentElement, "twoCellAnchor") +
                findElementsByLocalName(drawingDoc.documentElement, "oneCellAnchor")
            for (anchor in anchors) {
                val fromEl = findFirstChildLocal(anchor, "from")
                val toEl = findFirstChildLocal(anchor, "to")
                val extEl = findFirstChildLocal(anchor, "ext")
                val col = fromEl?.let { findFirstChildLocal(it, "col")?.textContent?.trim()?.toIntOrNull() } ?: 0
                val row = fromEl?.let { findFirstChildLocal(it, "row")?.textContent?.trim()?.toIntOrNull() } ?: 0
                val toCol = toEl?.let { findFirstChildLocal(it, "col")?.textContent?.trim()?.toIntOrNull() }
                val toRow = toEl?.let { findFirstChildLocal(it, "row")?.textContent?.trim()?.toIntOrNull() }
                val colSpan = if (toCol != null) (toCol - col + 1).coerceAtLeast(1) else 1
                val rowSpan = if (toRow != null) (toRow - row + 1).coerceAtLeast(1) else 1
                val widthDp = extEl?.getAttribute("cx")?.toFloatOrNull()?.div(9_525f)?.coerceIn(24f, 600f)
                val heightDp = extEl?.getAttribute("cy")?.toFloatOrNull()?.div(9_525f)?.coerceIn(24f, 600f)

                val blip = findElementsByLocalName(anchor, "blip").firstOrNull() ?: continue
                val imgRelId = blip.attributeLocalOrNs("embed") ?: blip.attributeLocalOrNs("link") ?: continue
                val imgPath = drawingRels[imgRelId] ?: continue
                val imgBytes = entries[imgPath] ?: continue
                images.add(
                    SheetImage(
                        bytes = imgBytes,
                        col = col.coerceAtLeast(0),
                        row = row.coerceAtLeast(0),
                        colSpan = colSpan,
                        rowSpan = rowSpan,
                        widthDp = widthDp,
                        heightDp = heightDp
                    )
                )
            }
        }
        return images
    }

    private fun parseCellRef(ref: String, fallbackCol: Int, fallbackRow: Int): Pair<Int, Int> {
        var col = 0
        var row = 0
        var sawLetter = false
        var sawDigit = false
        for (ch in ref) {
            when {
                ch in 'A'..'Z' -> {
                    sawLetter = true
                    col = col * 26 + (ch - 'A' + 1)
                }
                ch in 'a'..'z' -> {
                    sawLetter = true
                    col = col * 26 + (ch - 'a' + 1)
                }
                ch in '0'..'9' -> {
                    sawDigit = true
                    row = row * 10 + (ch - '0')
                }
            }
        }
        val finalCol = if (sawLetter) (col - 1).coerceAtLeast(0) else fallbackCol
        val finalRow = if (sawDigit) (row - 1).coerceAtLeast(0) else fallbackRow
        return finalCol to finalRow
    }
}
