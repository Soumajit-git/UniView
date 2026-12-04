package com.example.uniview.parser.ooxml

import com.example.uniview.model.CellData
import com.example.uniview.model.CellStyleInfo
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocTextAlign
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.SheetChart
import com.example.uniview.model.SheetData
import com.example.uniview.model.SheetImage
import com.example.uniview.model.SlideVerticalAlign
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.DEFAULT_CLR_MAP
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.attributeLocalOrNs
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findElementsByLocalName
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.findFirstChildLocal
import com.example.uniview.parser.ooxml.OoxmlXmlUtils.parseDrawingChartXml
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
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object XlsxParser {

    private data class XlsxFont(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strikethrough: Boolean = false,
        val fontSizeSp: Float? = null,
        val colorArgb: Int? = null
    )

    private data class XlsxDxfStyle(
        val backgroundColorArgb: Int? = null,
        val textColorArgb: Int? = null,
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val underline: Boolean? = null,
        val strikethrough: Boolean? = null
    )

    private data class XlsxStylesResult(
        val cellStyles: Map<Int, CellStyleInfo> = emptyMap(),
        val dxfStyles: List<XlsxDxfStyle> = emptyList()
    )

    private data class XlsxDrawingsResult(
        val images: List<SheetImage> = emptyList(),
        val charts: List<SheetChart> = emptyList(),
        val textAnnotations: List<String> = emptyList()
    )

    private val SCI_FORMAT_REGEX = Regex("[0#]E[+-]", RegexOption.IGNORE_CASE)
    private val BRACKET_CURRENCY_REGEX = Regex("\\[\\$([^-\\]]+)")
    private val QUOTED_LITERAL_REGEX = Regex("\"([^\"]+)\"")
    private val FIXED_FRAC_DENOM_REGEX = Regex("/(\\d+)")
    private val CELL_REF_REGEX = Regex("""\$?[A-Za-z]{1,3}\$?\d{1,5}""")
    private val WHITESPACE_COLLAPSE_REGEX = Regex("\\s+")
    private val US_DECIMAL_SYMBOLS = DecimalFormatSymbols(Locale.US)
    private val decimalFormatCache = ThreadLocal.withInitial { HashMap<String, DecimalFormat>() }

    private fun cachedDecimalFormat(pattern: String): DecimalFormat {
        val cache = decimalFormatCache.get() ?: return DecimalFormat(pattern, US_DECIMAL_SYMBOLS)
        return cache.getOrPut(pattern) { DecimalFormat(pattern, US_DECIMAL_SYMBOLS) }
    }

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

        val stylesResult = entries["xl/styles.xml"]
            ?.let { parseXlsxStyles(it, themeColors) }
            ?: XlsxStylesResult()

        val workbookDoc = parseXml(workbookBytes)
        val allSheetElements = findElementsByLocalName(workbookDoc.documentElement, "sheet")
        val visibleSheetElements = allSheetElements.filter {
            !it.getAttribute("state").equals("veryHidden", ignoreCase = true)
        }.ifEmpty { allSheetElements }

        val sheets = mutableListOf<SheetData>()
        visibleSheetElements.forEachIndexed { index, sheetEl ->
            val name = sheetEl.getAttribute("name").ifBlank { "Sheet ${index + 1}" }
            val rId = sheetEl.attributeLocalOrNs("id")
            val targetPath = rId?.let { relsMap[it] }
                ?: "xl/worksheets/sheet${index + 1}.xml"

            val sheetBytes = entries[targetPath] ?: return@forEachIndexed
            sheets.add(
                parseXlsxSheet(
                    name = name,
                    sheetPath = targetPath,
                    bytes = sheetBytes,
                    sharedStrings = sharedStrings,
                    stylesResult = stylesResult,
                    themeColors = themeColors,
                    entries = entries
                )
            )
        }

        if (sheets.isEmpty()) {
            entries.keys.asSequence()
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .forEachIndexed { index, path ->
                    val bytes = entries[path] ?: return@forEachIndexed
                    sheets.add(
                        parseXlsxSheet(
                            name = "Sheet ${index + 1}",
                            sheetPath = path,
                            bytes = bytes,
                            sharedStrings = sharedStrings,
                            stylesResult = stylesResult,
                            themeColors = themeColors,
                            entries = entries
                        )
                    )
                }
        }

        if (sheets.isEmpty()) {
            throw CorruptedDocumentException("No readable worksheets found in XLSX file.")
        }

        return RenderedDocument.Spreadsheet(sheets = sheets)
    }

    private fun parseXlsxStyles(bytes: ByteArray, themeColors: List<Int>): XlsxStylesResult {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return XlsxStylesResult()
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
                val sEl = findFirstChildLocal(fEl, "strike")
                val strike = sEl != null && sEl.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                val sz = findFirstChildLocal(fEl, "sz")?.getAttribute("val")?.toFloatOrNull()?.coerceIn(8f, 48f)
                val color = findFirstChildLocal(fEl, "color")?.let { resolveDrawingOrExcelColor(it, themeColors) }
                XlsxFont(
                    bold = bold,
                    italic = italic,
                    underline = underline,
                    strikethrough = strike,
                    fontSizeSp = sz,
                    colorArgb = color
                )
            }
        }.orEmpty()

        val fills = findFirstChildLocal(root, "fills")?.let { fillsEl ->
            findElementsByLocalName(fillsEl, "fill").map { fillEl ->
                val patternFill = findFirstChildLocal(fillEl, "patternFill")
                if (patternFill != null) {
                    val patternType = patternFill.getAttribute("patternType")
                    if (patternType == "none" || patternType == "gray125" || patternType.isBlank()) {
                        null
                    } else {
                        findFirstChildLocal(patternFill, "fgColor")
                            ?.let { resolveDrawingOrExcelColor(it, themeColors) }
                    }
                } else {
                    findFirstChildLocal(fillEl, "gradientFill")
                        ?.let { findElementsByLocalName(it, "stop").firstOrNull() }
                        ?.let { findFirstChildLocal(it, "color") }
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

        val dxfStyles = findFirstChildLocal(root, "dxfs")?.let { dxfsEl ->
            findElementsByLocalName(dxfsEl, "dxf").map { dxf ->
                val fEl = findFirstChildLocal(dxf, "font")
                val bold = fEl?.let { findFirstChildLocal(it, "b") }?.let { el ->
                    el.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                }
                val italic = fEl?.let { findFirstChildLocal(it, "i") }?.let { el ->
                    el.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                }
                val underline = fEl?.let { findFirstChildLocal(it, "u") }?.let { el ->
                    el.getAttribute("val") != "none"
                }
                val strike = fEl?.let { findFirstChildLocal(it, "strike") }?.let { el ->
                    el.getAttribute("val").let { it != "0" && !it.equals("false", true) }
                }
                val textColor = fEl?.let { findFirstChildLocal(it, "color") }
                    ?.let { resolveDrawingOrExcelColor(it, themeColors) }
                val fillEl = findFirstChildLocal(dxf, "fill")?.let { findFirstChildLocal(it, "patternFill") }
                val bgColor = fillEl?.let { pf ->
                    findFirstChildLocal(pf, "bgColor")?.let { resolveDrawingOrExcelColor(it, themeColors) }
                        ?: findFirstChildLocal(pf, "fgColor")?.let { resolveDrawingOrExcelColor(it, themeColors) }
                }
                XlsxDxfStyle(
                    backgroundColorArgb = bgColor,
                    textColorArgb = textColor,
                    bold = bold,
                    italic = italic,
                    underline = underline,
                    strikethrough = strike
                )
            }
        }.orEmpty()

        val cellXfsEl = findFirstChildLocal(root, "cellXfs") ?: return XlsxStylesResult(dxfStyles = dxfStyles)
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
                rotationDeg = rotationDeg,
                strikethrough = font?.strikethrough == true
            )
        }
        return XlsxStylesResult(cellStyles = result, dxfStyles = dxfStyles)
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
            val df = cachedDecimalFormat(pattern)
            val formatted = df.format(absNum * 100.0) + "%"
            return if (useParensForNegative) "($formatted)" else formatted
        }

        if (unquoted.contains('/')) {
            return formatExcelFraction(num, unquoted) ?: rawValue
        }

        if (SCI_FORMAT_REGEX.containsMatchIn(unquoted)) {
            val decimals = countFormatDecimals(unquoted.substringBefore('E', unquoted.substringBefore('e')))
            val pattern = buildString {
                append("0")
                if (decimals > 0) {
                    append('.')
                    repeat(decimals) { append('0') }
                }
                append("E00")
            }
            val formatted = cachedDecimalFormat(pattern).format(num)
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
        val df = cachedDecimalFormat(pattern)
        val formattedNumber = df.format(absNum)
        val withCurrency = if (currencySymbol != null) {
            if (isNegative && !useParensForNegative) {
                "-$currencySymbol${formattedNumber.removePrefix("-")}"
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
        val bracketCurrency = BRACKET_CURRENCY_REGEX.find(section)?.groupValues?.getOrNull(1)
        if (!bracketCurrency.isNullOrBlank()) return bracketCurrency
        val quoted = QUOTED_LITERAL_REGEX.find(section)?.groupValues?.getOrNull(1)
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

        val fixedDenom = FIXED_FRAC_DENOM_REGEX.find(unquoted)?.groupValues?.getOrNull(1)?.toIntOrNull()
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
        stylesResult: XlsxStylesResult,
        themeColors: List<Int>,
        entries: Map<String, ByteArray>
    ): SheetData {
        val cellStyles = stylesResult.cellStyles
        val doc = parseXml(bytes)
        val root = doc.documentElement

        val sheetDir = sheetPath.substringBeforeLast('/', "xl/worksheets")
        val sheetRels = entries[partRelsPath(sheetPath)]
            ?.let { parseRelationships(it, baseDir = sheetDir) }
            .orEmpty()

        val tabColorArgb = findFirstChildLocal(root, "sheetPr")
            ?.let { findFirstChildLocal(it, "tabColor") }
            ?.let { resolveDrawingOrExcelColor(it, themeColors) }

        val sheetViewEl = findElementsByLocalName(root, "sheetView").firstOrNull()
        val showGridLines = sheetViewEl?.getAttribute("showGridLines")
            ?.let { it != "0" && !it.equals("false", true) } ?: true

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
            val isHiddenCol = colEl.getAttribute("hidden").let { it == "1" || it.equals("true", true) }
            val wChars = colEl.getAttribute("width").toFloatOrNull() ?: continue
            val dp = if (isHiddenCol) 0f else (wChars * 8.2f + 16f).coerceIn(64f, 300f)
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

        val hyperlinkMap = parseSheetHyperlinks(root, sheetRels)
        val commentMap = parseSheetComments(sheetRels, entries)

        val rowElements = findElementsByLocalName(root, "row")
        val rowMap = linkedMapOf<Int, MutableMap<Int, CellData>>()
        val rawCellValues = mutableMapOf<Pair<Int, Int>, String>()
        val pendingFormulas = mutableMapOf<Pair<Int, Int>, Pair<String, CellStyleInfo>>()
        val rowHeightsDp = mutableMapOf<Int, Float>()
        var maxRow = -1
        var maxCol = -1
        var fallbackRowIdx = 0

        for (rowEl in rowElements) {
            val rAttr = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: fallbackRowIdx
            fallbackRowIdx = rAttr + 1
            if (rAttr > 20_000) continue

            val isHiddenRow = rowEl.getAttribute("hidden").let { it == "1" || it.equals("true", true) }
            if (isHiddenRow) {
                rowHeightsDp[rAttr] = 0f
            } else {
                rowEl.getAttribute("ht").toFloatOrNull()?.let { htPt ->
                    if (htPt > 0f) {
                        rowHeightsDp[rAttr] = (htPt * 1.35f).coerceIn(22f, 320f)
                    }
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
                val baseStyle = styleIdx?.let { cellStyles[it] } ?: CellStyleInfo()
                val linkUrl = hyperlinkMap[rowIdx to colIdx]
                val style = if (linkUrl != null) {
                    baseStyle.copy(
                        isHyperlink = true,
                        underline = true,
                        textColorArgb = baseStyle.textColorArgb ?: 0xFF1D4ED8.toInt()
                    )
                } else {
                    baseStyle
                }
                val formulaText = findFirstChildLocal(cEl, "f")?.textContent?.trim()?.takeIf { it.isNotEmpty() }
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
                if (rawValue.isNotEmpty()) {
                    rawCellValues[rowIdx to colIdx] = rawValue
                } else if (formulaText != null) {
                    pendingFormulas[rowIdx to colIdx] = formulaText to style
                }

                val isNumericCell = type.isBlank() || type == "n"
                val value = if (isNumericCell && rawValue.isNotBlank()) {
                    formatExcelNumber(rawValue, style.numberFormat)
                } else {
                    rawValue
                }

                val span = mergeTopLeft[rowIdx to colIdx]
                val isShadow = (rowIdx to colIdx) in mergeShadows
                val commentText = commentMap[rowIdx to colIdx]
                if (value.isNotEmpty() || formulaText != null || commentText != null || linkUrl != null || style != CellStyleInfo() || span != null) {
                    val targetRowMap = if (rowIdx == rAttr) cellMap else rowMap.getOrPut(rowIdx) { mutableMapOf() }
                    targetRowMap[colIdx] = CellData(
                        value = value,
                        style = style,
                        colSpan = span?.second ?: 1,
                        rowSpan = span?.first ?: 1,
                        isMergedShadow = isShadow,
                        formula = formulaText,
                        comment = commentText,
                        hyperlinkUrl = linkUrl
                    )
                    if (rowIdx > maxRow) maxRow = rowIdx
                    if (colIdx > maxCol) maxCol = colIdx
                }
            }
        }

        // Attach comments or hyperlinks on otherwise unpopulated cells
        (commentMap.keys + hyperlinkMap.keys).forEach { coord ->
            val (rIdx, cIdx) = coord
            if (rIdx <= 20_000 && cIdx <= 499) {
                val targetRowMap = rowMap.getOrPut(rIdx) { mutableMapOf() }
                if (!targetRowMap.containsKey(cIdx)) {
                    val linkUrl = hyperlinkMap[coord]
                    val commentText = commentMap[coord]
                    targetRowMap[cIdx] = CellData(
                        value = "",
                        style = if (linkUrl != null) {
                            CellStyleInfo(isHyperlink = true, underline = true, textColorArgb = 0xFF1D4ED8.toInt())
                        } else CellStyleInfo(),
                        comment = commentText,
                        hyperlinkUrl = linkUrl
                    )
                    if (rIdx > maxRow) maxRow = rIdx
                    if (cIdx > maxCol) maxCol = cIdx
                }
            }
        }

        // Fallback evaluation for uncached formulas (e.g. generated XLSX/XLTX files without <v>)
        if (pendingFormulas.isNotEmpty()) {
            val evalCache = mutableMapOf<Pair<Int, Int>, String>()
            for ((coord, pair) in pendingFormulas) {
                val (formula, style) = pair
                val evaluatedRaw = evaluateFormulaCell(
                    coord = coord,
                    formula = formula,
                    rawValues = rawCellValues,
                    pendingFormulas = pendingFormulas,
                    evalCache = evalCache,
                    visiting = mutableSetOf()
                )
                if (!evaluatedRaw.isNullOrEmpty()) {
                    rawCellValues[coord] = evaluatedRaw
                    val formatted = if (evaluatedRaw.toDoubleOrNull() != null) {
                        formatExcelNumber(evaluatedRaw, style.numberFormat)
                    } else {
                        evaluatedRaw
                    }
                    val targetRowMap = rowMap.getOrPut(coord.first) { mutableMapOf() }
                    val existing = targetRowMap[coord.second]
                    if (existing != null) {
                        targetRowMap[coord.second] = existing.copy(value = formatted)
                    }
                }
            }
        }

        applyConditionalFormatting(
            sheetRoot = root,
            rowMap = rowMap,
            rawValues = rawCellValues,
            dxfStyles = stylesResult.dxfStyles,
            themeColors = themeColors
        )

        val drawingsResult = parseXlsxDrawings(root, sheetRels, themeColors, entries)

        if (maxRow < 0 || maxCol < 0) {
            return SheetData(
                name = name,
                rows = emptyList(),
                columnCount = 0,
                rowHeightsDp = rowHeightsDp,
                frozenRowCount = frozenRowCount,
                frozenColCount = frozenColCount,
                embeddedImages = drawingsResult.images,
                showGridLines = showGridLines,
                tabColorArgb = tabColorArgb,
                charts = drawingsResult.charts,
                textAnnotations = drawingsResult.textAnnotations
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
            embeddedImages = drawingsResult.images,
            showGridLines = showGridLines,
            tabColorArgb = tabColorArgb,
            charts = drawingsResult.charts,
            textAnnotations = drawingsResult.textAnnotations
        )
    }

    private fun parseSheetHyperlinks(
        sheetRoot: Element,
        sheetRels: Map<String, String>
    ): Map<Pair<Int, Int>, String> {
        val linksEl = findFirstChildLocal(sheetRoot, "hyperlinks") ?: return emptyMap()
        val out = mutableMapOf<Pair<Int, Int>, String>()
        for (hl in findElementsByLocalName(linksEl, "hyperlink")) {
            val ref = hl.getAttribute("ref").takeIf { it.isNotBlank() } ?: continue
            val rId = hl.attributeLocalOrNs("id")
            val target = rId?.let { sheetRels[it] }
                ?: hl.getAttribute("location").takeIf { it.isNotBlank() }?.let { "#$it" }
                ?: continue
            for (coord in expandRangeCoords(ref, maxCells = 100)) {
                out[coord] = target
            }
        }
        return out
    }

    private fun parseSheetComments(
        sheetRels: Map<String, String>,
        entries: Map<String, ByteArray>
    ): Map<Pair<Int, Int>, String> {
        val commentPath = sheetRels.values.firstOrNull { it.contains("comments") && it.endsWith(".xml") }
            ?: return emptyMap()
        val bytes = entries[commentPath] ?: return emptyMap()
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val authors = findElementsByLocalName(doc.documentElement, "author").map { it.textContent.orEmpty().trim() }
        val out = mutableMapOf<Pair<Int, Int>, String>()
        for (cEl in findElementsByLocalName(doc.documentElement, "comment")) {
            val ref = cEl.getAttribute("ref").takeIf { it.isNotBlank() } ?: continue
            val authorIdx = cEl.getAttribute("authorId").toIntOrNull()
            val author = authorIdx?.let { authors.getOrNull(it) }?.takeIf { it.isNotBlank() }
            val textEl = findFirstChildLocal(cEl, "text") ?: continue
            val body = findElementsByLocalName(textEl, "t").joinToString("") { it.textContent.orEmpty() }.trim()
            if (body.isNotEmpty()) {
                val (cIdx, rIdx) = parseCellRef(ref, 0, 0)
                out[rIdx to cIdx] = if (author != null) "$author: $body" else body
            }
        }
        return out
    }

    private fun applyConditionalFormatting(
        sheetRoot: Element,
        rowMap: LinkedHashMap<Int, MutableMap<Int, CellData>>,
        rawValues: Map<Pair<Int, Int>, String>,
        dxfStyles: List<XlsxDxfStyle>,
        themeColors: List<Int>
    ) {
        val cfBlocks = findElementsByLocalName(sheetRoot, "conditionalFormatting")
        if (cfBlocks.isEmpty()) return

        for (cf in cfBlocks) {
            val sqref = cf.getAttribute("sqref").trim()
            if (sqref.isEmpty()) continue
            val coords = sqref.split(' ').flatMap { part -> expandRangeCoords(part.trim(), maxCells = 2500) }
            if (coords.isEmpty()) continue

            val rules = findElementsByLocalName(cf, "cfRule")
                .sortedBy { it.getAttribute("priority").toIntOrNull() ?: Int.MAX_VALUE }

            for (rule in rules) {
                val type = rule.getAttribute("type")
                when (type) {
                    "dataBar" -> {
                        val dbEl = findFirstChildLocal(rule, "dataBar") ?: continue
                        val barColor = findFirstChildLocal(dbEl, "color")
                            ?.let { resolveDrawingOrExcelColor(it, themeColors) }
                            ?: 0xFF3B82F6.toInt()
                        val nums = coords.mapNotNull { c -> rawValues[c]?.toDoubleOrNull()?.let { c to it } }
                        if (nums.isEmpty()) continue
                        val minV = minOf(0.0, nums.minOf { it.second })
                        val maxV = nums.maxOf { it.second }.let { if (it <= minV) minV + 1.0 else it }
                        val span = maxV - minV
                        for ((coord, num) in nums) {
                            val cell = rowMap[coord.first]?.get(coord.second) ?: continue
                            val frac = ((num - minV) / span).toFloat().coerceIn(0.03f, 1f)
                            rowMap[coord.first]?.set(
                                coord.second,
                                cell.copy(style = cell.style.copy(dataBarFraction = frac, dataBarColorArgb = barColor))
                            )
                        }
                    }
                    "colorScale" -> {
                        val csEl = findFirstChildLocal(rule, "colorScale") ?: continue
                        val colors = findElementsByLocalName(csEl, "color")
                            .mapNotNull { resolveDrawingOrExcelColor(it, themeColors) }
                        if (colors.size < 2) continue
                        val nums = coords.mapNotNull { c -> rawValues[c]?.toDoubleOrNull()?.let { c to it } }
                        if (nums.isEmpty()) continue
                        val minV = nums.minOf { it.second }
                        val maxV = nums.maxOf { it.second }
                        val span = (maxV - minV).takeIf { it > 0.0 } ?: 1.0
                        for ((coord, num) in nums) {
                            val cell = rowMap[coord.first]?.get(coord.second) ?: continue
                            val t = ((num - minV) / span).toFloat().coerceIn(0f, 1f)
                            val cArgb = if (colors.size >= 3) {
                                if (t <= 0.5f) interpolateArgb(colors[0], colors[1], t * 2f)
                                else interpolateArgb(colors[1], colors[2], (t - 0.5f) * 2f)
                            } else {
                                interpolateArgb(colors[0], colors[1], t)
                            }
                            rowMap[coord.first]?.set(
                                coord.second,
                                cell.copy(style = cell.style.copy(backgroundColorArgb = cArgb))
                            )
                        }
                    }
                    "cellIs", "containsText", "notContainsText", "beginsWith", "endsWith",
                    "top10", "duplicateValues", "uniqueValues" -> {
                        val dxfId = rule.getAttribute("dxfId").toIntOrNull() ?: continue
                        val dxf = dxfStyles.getOrNull(dxfId) ?: continue
                        val operator = rule.getAttribute("operator")
                        val formulas = findElementsByLocalName(rule, "formula").map { it.textContent.orEmpty().trim() }
                        val f1Str = formulas.getOrNull(0)?.removeSurrounding("\"")
                        val f2Str = formulas.getOrNull(1)?.removeSurrounding("\"")
                        val f1Num = f1Str?.toDoubleOrNull()
                        val f2Num = f2Str?.toDoubleOrNull()

                        val topSet: Set<Pair<Int, Int>>? = if (type == "top10") {
                            val rank = rule.getAttribute("rank").toIntOrNull()?.coerceAtLeast(1) ?: 10
                            val bottom = rule.getAttribute("bottom").let { it == "1" || it.equals("true", true) }
                            val nums = coords.mapNotNull { c -> rawValues[c]?.toDoubleOrNull()?.let { c to it } }
                            val sorted = if (bottom) nums.sortedBy { it.second } else nums.sortedByDescending { it.second }
                            sorted.take(rank).map { it.first }.toSet()
                        } else null

                        val freqMap: Map<String, Int>? = if (type == "duplicateValues" || type == "uniqueValues") {
                            coords.mapNotNull { rawValues[it]?.takeIf { v -> v.isNotEmpty() } }
                                .groupingBy { it }
                                .eachCount()
                        } else null

                        for (coord in coords) {
                            val cell = rowMap[coord.first]?.get(coord.second) ?: continue
                            val raw = rawValues[coord] ?: cell.value
                            val num = raw.toDoubleOrNull()
                            val matched = when (type) {
                                "cellIs" -> evaluateCellIsRule(operator, raw, num, f1Str, f1Num, f2Num)
                                "containsText" -> f1Str != null && raw.contains(f1Str, ignoreCase = true)
                                "notContainsText" -> f1Str != null && !raw.contains(f1Str, ignoreCase = true)
                                "beginsWith" -> f1Str != null && raw.startsWith(f1Str, ignoreCase = true)
                                "endsWith" -> f1Str != null && raw.endsWith(f1Str, ignoreCase = true)
                                "top10" -> topSet?.contains(coord) == true
                                "duplicateValues" -> (freqMap?.get(raw) ?: 0) > 1
                                "uniqueValues" -> (freqMap?.get(raw) ?: 0) == 1
                                else -> false
                            }
                            if (matched) {
                                val updatedStyle = cell.style.copy(
                                    backgroundColorArgb = dxf.backgroundColorArgb ?: cell.style.backgroundColorArgb,
                                    textColorArgb = dxf.textColorArgb ?: cell.style.textColorArgb,
                                    bold = dxf.bold ?: cell.style.bold,
                                    italic = dxf.italic ?: cell.style.italic,
                                    underline = dxf.underline ?: cell.style.underline,
                                    strikethrough = dxf.strikethrough ?: cell.style.strikethrough
                                )
                                rowMap[coord.first]?.set(coord.second, cell.copy(style = updatedStyle))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun evaluateCellIsRule(
        operator: String,
        raw: String,
        num: Double?,
        f1Str: String?,
        f1Num: Double?,
        f2Num: Double?
    ): Boolean {
        return when (operator) {
            "greaterThan" -> num != null && f1Num != null && num > f1Num
            "lessThan" -> num != null && f1Num != null && num < f1Num
            "greaterThanOrEqual" -> num != null && f1Num != null && num >= f1Num
            "lessThanOrEqual" -> num != null && f1Num != null && num <= f1Num
            "equal" -> if (num != null && f1Num != null) abs(num - f1Num) < 1e-9 else f1Str != null && raw.equals(f1Str, true)
            "notEqual" -> if (num != null && f1Num != null) abs(num - f1Num) >= 1e-9 else f1Str != null && !raw.equals(f1Str, true)
            "between" -> num != null && f1Num != null && f2Num != null && num in minOf(f1Num, f2Num)..maxOf(f1Num, f2Num)
            "notBetween" -> num != null && f1Num != null && f2Num != null && num !in minOf(f1Num, f2Num)..maxOf(f1Num, f2Num)
            else -> false
        }
    }

    private fun interpolateArgb(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (((c1 ushr 24) and 0xFF) + (((c2 ushr 24) and 0xFF) - ((c1 ushr 24) and 0xFF)) * f).roundToInt()
        val r = (((c1 ushr 16) and 0xFF) + (((c2 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF)) * f).roundToInt()
        val g = (((c1 ushr 8) and 0xFF) + (((c2 ushr 8) and 0xFF) - ((c1 ushr 8) and 0xFF)) * f).roundToInt()
        val b = ((c1 and 0xFF) + ((c2 and 0xFF) - (c1 and 0xFF)) * f).roundToInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun expandRangeCoords(ref: String, maxCells: Int = 500): List<Pair<Int, Int>> {
        val clean = ref.replace("$", "").trim()
        if (clean.isEmpty()) return emptyList()
        val parts = clean.split(':')
        val (c1, r1) = parseCellRef(parts[0], -1, -1)
        if (c1 < 0 || r1 < 0) return emptyList()
        if (parts.size == 1) return listOf(r1 to c1)
        val (c2, r2) = parseCellRef(parts[1], c1, r1)
        val out = mutableListOf<Pair<Int, Int>>()
        for (r in minOf(r1, r2)..maxOf(r1, r2)) {
            for (c in minOf(c1, c2)..maxOf(c1, c2)) {
                out.add(r to c)
                if (out.size >= maxCells) return out
            }
        }
        return out
    }

    // region Formula Evaluator Fallback

    private fun evaluateFormulaCell(
        coord: Pair<Int, Int>,
        formula: String,
        rawValues: Map<Pair<Int, Int>, String>,
        pendingFormulas: Map<Pair<Int, Int>, Pair<String, CellStyleInfo>>,
        evalCache: MutableMap<Pair<Int, Int>, String>,
        visiting: MutableSet<Pair<Int, Int>>
    ): String? {
        evalCache[coord]?.let { return it }
        if (!visiting.add(coord)) return null
        val result = try {
            val expr = formula.trim().removePrefix("=")
            if (expr.isEmpty()) null
            else evalFormulaExpr(expr, rawValues, pendingFormulas, evalCache, visiting)
        } catch (_: Exception) {
            null
        } finally {
            visiting.remove(coord)
        }
        if (result != null) {
            evalCache[coord] = result
        }
        return result
    }

    private fun resolveCellRawValue(
        coord: Pair<Int, Int>,
        rawValues: Map<Pair<Int, Int>, String>,
        pendingFormulas: Map<Pair<Int, Int>, Pair<String, CellStyleInfo>>,
        evalCache: MutableMap<Pair<Int, Int>, String>,
        visiting: MutableSet<Pair<Int, Int>>
    ): String {
        rawValues[coord]?.let { return it }
        evalCache[coord]?.let { return it }
        val pending = pendingFormulas[coord] ?: return ""
        return evaluateFormulaCell(coord, pending.first, rawValues, pendingFormulas, evalCache, visiting) ?: ""
    }

    private fun evalFormulaExpr(
        expr: String,
        rawValues: Map<Pair<Int, Int>, String>,
        pendingFormulas: Map<Pair<Int, Int>, Pair<String, CellStyleInfo>>,
        evalCache: MutableMap<Pair<Int, Int>, String>,
        visiting: MutableSet<Pair<Int, Int>>
    ): String? {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return null

        // Unwrap matching outer parentheses
        val clean = unwrapOuterParens(trimmed)

        // String concatenation (&) at top level
        val concatParts = splitTopLevelArgs(clean, '&')
        if (concatParts.size > 1) {
            val joined = concatParts.joinToString("") { part ->
                evalFormulaExpr(part, rawValues, pendingFormulas, evalCache, visiting) ?: ""
            }
            return joined
        }

        // Comparison operators at top level
        for (op in listOf("<=", ">=", "<>", "=", "<", ">")) {
            val idx = findTopLevelOperator(clean, op)
            if (idx > 0) {
                val lhs = evalFormulaExpr(clean.substring(0, idx), rawValues, pendingFormulas, evalCache, visiting) ?: ""
                val rhs = evalFormulaExpr(clean.substring(idx + op.length), rawValues, pendingFormulas, evalCache, visiting) ?: ""
                val ln = lhs.toDoubleOrNull()
                val rn = rhs.toDoubleOrNull()
                val cmp = if (ln != null && rn != null) ln.compareTo(rn) else lhs.compareTo(rhs, ignoreCase = true)
                val boolRes = when (op) {
                    "=" -> if (ln != null && rn != null) abs(ln - rn) < 1e-9 else lhs.equals(rhs, true)
                    "<>" -> if (ln != null && rn != null) abs(ln - rn) >= 1e-9 else !lhs.equals(rhs, true)
                    "<" -> cmp < 0
                    ">" -> cmp > 0
                    "<=" -> cmp <= 0
                    ">=" -> cmp >= 0
                    else -> false
                }
                return if (boolRes) "TRUE" else "FALSE"
            }
        }

        // Quoted literal
        if (clean.length >= 2 && clean.first() == '"' && clean.last() == '"') {
            return clean.substring(1, clean.length - 1).replace("\"\"", "\"")
        }

        // Boolean literal
        if (clean.equals("TRUE", true)) return "TRUE"
        if (clean.equals("FALSE", true)) return "FALSE"

        // Numeric literal
        clean.toDoubleOrNull()?.let { return formatCleanDouble(it) }

        // Function call NAME(args...)
        val openParen = clean.indexOf('(')
        if (openParen > 0 && clean.endsWith(")")) {
            val fnName = clean.substring(0, openParen).trim().uppercase()
            if (fnName.all { it.isLetterOrDigit() || it == '.' }) {
                val inner = clean.substring(openParen + 1, clean.length - 1)
                return evalFormulaFunction(fnName, inner, rawValues, pendingFormulas, evalCache, visiting)
            }
        }

        // Single cell ref (e.g. A1, $B$2)
        if (clean.matches(CELL_REF_REGEX)) {
            val (col, row) = parseCellRef(clean.replace("$", ""), -1, -1)
            if (col >= 0 && row >= 0) {
                return resolveCellRawValue(row to col, rawValues, pendingFormulas, evalCache, visiting)
            }
        }

        // Arithmetic expression (+, -, *, /, ^)
        return evalArithmetic(clean, rawValues, pendingFormulas, evalCache, visiting)?.let(::formatCleanDouble)
    }

    private fun evalFormulaFunction(
        fnName: String,
        rawArgs: String,
        rawValues: Map<Pair<Int, Int>, String>,
        pendingFormulas: Map<Pair<Int, Int>, Pair<String, CellStyleInfo>>,
        evalCache: MutableMap<Pair<Int, Int>, String>,
        visiting: MutableSet<Pair<Int, Int>>
    ): String? {
        val args = if (rawArgs.isBlank()) emptyList() else splitTopLevelArgs(rawArgs, ',')

        fun collectNumericArgs(argList: List<String>): List<Double> {
            val out = mutableListOf<Double>()
            for (arg in argList) {
                val a = arg.trim()
                if (a.contains(':') && !a.startsWith("\"")) {
                    for (coord in expandRangeCoords(a, maxCells = 2000)) {
                        resolveCellRawValue(coord, rawValues, pendingFormulas, evalCache, visiting)
                            .toDoubleOrNull()?.let(out::add)
                    }
                } else {
                    evalFormulaExpr(a, rawValues, pendingFormulas, evalCache, visiting)
                        ?.toDoubleOrNull()?.let(out::add)
                }
            }
            return out
        }

        fun collectNonEmptyArgs(argList: List<String>): List<String> {
            val out = mutableListOf<String>()
            for (arg in argList) {
                val a = arg.trim()
                if (a.contains(':') && !a.startsWith("\"")) {
                    for (coord in expandRangeCoords(a, maxCells = 2000)) {
                        val v = resolveCellRawValue(coord, rawValues, pendingFormulas, evalCache, visiting)
                        if (v.isNotEmpty()) out.add(v)
                    }
                } else {
                    val v = evalFormulaExpr(a, rawValues, pendingFormulas, evalCache, visiting)
                    if (!v.isNullOrEmpty()) out.add(v)
                }
            }
            return out
        }

        return when (fnName) {
            "SUM" -> formatCleanDouble(collectNumericArgs(args).sum())
            "AVERAGE", "AVG" -> {
                val nums = collectNumericArgs(args)
                if (nums.isEmpty()) "#DIV/0!" else formatCleanDouble(nums.average())
            }
            "MIN" -> collectNumericArgs(args).minOrNull()?.let(::formatCleanDouble) ?: "0"
            "MAX" -> collectNumericArgs(args).maxOrNull()?.let(::formatCleanDouble) ?: "0"
            "COUNT" -> collectNumericArgs(args).size.toString()
            "COUNTA" -> collectNonEmptyArgs(args).size.toString()
            "PRODUCT" -> {
                val nums = collectNumericArgs(args)
                if (nums.isEmpty()) "0" else formatCleanDouble(nums.fold(1.0) { acc, v -> acc * v })
            }
            "ABS" -> collectNumericArgs(args.take(1)).firstOrNull()?.let { formatCleanDouble(abs(it)) }
            "SQRT" -> collectNumericArgs(args.take(1)).firstOrNull()?.let {
                if (it < 0) "#NUM!" else formatCleanDouble(sqrt(it))
            }
            "INT" -> collectNumericArgs(args.take(1)).firstOrNull()?.let { formatCleanDouble(floor(it)) }
            "POWER" -> {
                val nums = collectNumericArgs(args.take(2))
                if (nums.size == 2) formatCleanDouble(nums[0].pow(nums[1])) else null
            }
            "MOD" -> {
                val nums = collectNumericArgs(args.take(2))
                if (nums.size == 2 && nums[1] != 0.0) formatCleanDouble(nums[0] % nums[1]) else "#DIV/0!"
            }
            "ROUND", "ROUNDUP", "ROUNDDOWN" -> {
                val nums = collectNumericArgs(args.take(2))
                val valNum = nums.getOrNull(0) ?: return null
                val digits = nums.getOrNull(1)?.roundToInt() ?: 0
                val factor = 10.0.pow(digits.toDouble())
                val rounded = when (fnName) {
                    "ROUNDUP" -> if (valNum >= 0) kotlin.math.ceil(valNum * factor) / factor else floor(valNum * factor) / factor
                    "ROUNDDOWN" -> kotlin.math.truncate(valNum * factor) / factor
                    else -> kotlin.math.round(valNum * factor) / factor
                }
                formatCleanDouble(rounded)
            }
            "IF" -> {
                if (args.size < 2) return null
                val cond = evalFormulaExpr(args[0], rawValues, pendingFormulas, evalCache, visiting)
                val truthy = cond.equals("TRUE", true) || ((cond?.toDoubleOrNull() ?: 0.0) != 0.0)
                if (truthy) evalFormulaExpr(args[1], rawValues, pendingFormulas, evalCache, visiting)
                else args.getOrNull(2)?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) } ?: "FALSE"
            }
            "IFERROR" -> {
                if (args.size < 2) return null
                val primary = evalFormulaExpr(args[0], rawValues, pendingFormulas, evalCache, visiting)
                if (primary == null || primary.startsWith("#")) {
                    evalFormulaExpr(args[1], rawValues, pendingFormulas, evalCache, visiting)
                } else primary
            }
            "AND" -> {
                val ok = args.all { a ->
                    val r = evalFormulaExpr(a, rawValues, pendingFormulas, evalCache, visiting)
                    r.equals("TRUE", true) || ((r?.toDoubleOrNull() ?: 0.0) != 0.0)
                }
                if (ok) "TRUE" else "FALSE"
            }
            "OR" -> {
                val ok = args.any { a ->
                    val r = evalFormulaExpr(a, rawValues, pendingFormulas, evalCache, visiting)
                    r.equals("TRUE", true) || ((r?.toDoubleOrNull() ?: 0.0) != 0.0)
                }
                if (ok) "TRUE" else "FALSE"
            }
            "NOT" -> {
                val r = args.firstOrNull()?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) }
                val truthy = r.equals("TRUE", true) || ((r?.toDoubleOrNull() ?: 0.0) != 0.0)
                if (!truthy) "TRUE" else "FALSE"
            }
            "CONCAT", "CONCATENATE" -> collectNonEmptyArgs(args).joinToString("")
            "LEN" -> (args.firstOrNull()?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) }?.length ?: 0).toString()
            "UPPER" -> args.firstOrNull()?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) }?.uppercase(Locale.US)
            "LOWER" -> args.firstOrNull()?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) }?.lowercase(Locale.US)
            "TRIM" -> args.firstOrNull()?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) }?.trim()?.replace(WHITESPACE_COLLAPSE_REGEX, " ")
            "LEFT" -> {
                val s = args.getOrNull(0)?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) } ?: return null
                val n = args.getOrNull(1)?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting)?.toIntOrNull() } ?: 1
                s.take(n.coerceAtLeast(0))
            }
            "RIGHT" -> {
                val s = args.getOrNull(0)?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting) } ?: return null
                val n = args.getOrNull(1)?.let { evalFormulaExpr(it, rawValues, pendingFormulas, evalCache, visiting)?.toIntOrNull() } ?: 1
                s.takeLast(n.coerceAtLeast(0))
            }
            "TODAY" -> {
                val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.now())
                days.toString()
            }
            "NOW" -> {
                val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.now())
                val sec = LocalTime.now().toSecondOfDay() / 86400.0
                formatCleanDouble(days + sec)
            }
            "COUNTIF", "SUMIF" -> {
                if (args.size < 2) return null
                val rangeCoords = expandRangeCoords(args[0].trim(), maxCells = 2000)
                val criteriaRaw = evalFormulaExpr(args[1], rawValues, pendingFormulas, evalCache, visiting) ?: ""
                val sumCoords = args.getOrNull(2)?.let { expandRangeCoords(it.trim(), maxCells = 2000) } ?: rangeCoords
                var count = 0
                var sum = 0.0
                rangeCoords.forEachIndexed { idx, c ->
                    val cellVal = resolveCellRawValue(c, rawValues, pendingFormulas, evalCache, visiting)
                    if (matchesExcelCriteria(cellVal, criteriaRaw)) {
                        count++
                        val targetC = sumCoords.getOrNull(idx) ?: c
                        resolveCellRawValue(targetC, rawValues, pendingFormulas, evalCache, visiting)
                            .toDoubleOrNull()?.let { sum += it }
                    }
                }
                if (fnName == "COUNTIF") count.toString() else formatCleanDouble(sum)
            }
            else -> null
        }
    }

    private fun matchesExcelCriteria(value: String, criteria: String): Boolean {
        val vNum = value.toDoubleOrNull()
        val (op, target) = when {
            criteria.startsWith(">=") -> ">=" to criteria.substring(2)
            criteria.startsWith("<=") -> "<=" to criteria.substring(2)
            criteria.startsWith("<>") -> "<>" to criteria.substring(2)
            criteria.startsWith(">") -> ">" to criteria.substring(1)
            criteria.startsWith("<") -> "<" to criteria.substring(1)
            criteria.startsWith("=") -> "=" to criteria.substring(1)
            else -> "=" to criteria
        }
        val tNum = target.toDoubleOrNull()
        return if (vNum != null && tNum != null) {
            when (op) {
                ">" -> vNum > tNum
                "<" -> vNum < tNum
                ">=" -> vNum >= tNum
                "<=" -> vNum <= tNum
                "<>" -> abs(vNum - tNum) >= 1e-9
                else -> abs(vNum - tNum) < 1e-9
            }
        } else {
            when (op) {
                "<>" -> !value.equals(target, ignoreCase = true)
                "=" -> value.equals(target, ignoreCase = true)
                else -> false
            }
        }
    }

    private fun evalArithmetic(
        expr: String,
        rawValues: Map<Pair<Int, Int>, String>,
        pendingFormulas: Map<Pair<Int, Int>, Pair<String, CellStyleInfo>>,
        evalCache: MutableMap<Pair<Int, Int>, String>,
        visiting: MutableSet<Pair<Int, Int>>
    ): Double? {
        val s = expr.replace(" ", "")
        var pos = 0

        lateinit var parseExpressionFn: () -> Double?

        fun parsePrimary(): Double? {
            if (pos >= s.length) return null
            if (s[pos] == '(') {
                pos++
                val inner = parseExpressionFn() ?: return null
                if (pos >= s.length || s[pos] != ')') return null
                pos++
                return inner
            }
            val start = pos
            var parenDepth = 0
            while (pos < s.length) {
                val ch = s[pos]
                if (ch == '(') parenDepth++
                else if (ch == ')') {
                    if (parenDepth == 0) break
                    parenDepth--
                } else if (parenDepth == 0 && (ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == '^' || ch == '%')) {
                    break
                }
                pos++
            }
            val token = s.substring(start, pos)
            if (token.isEmpty()) return null
            return evalFormulaExpr(token, rawValues, pendingFormulas, evalCache, visiting)?.toDoubleOrNull()
        }

        fun parsePower(): Double? {
            var left = parsePrimary() ?: return null
            while (pos < s.length && s[pos] == '^') {
                pos++
                val right = parsePower() ?: return null
                left = left.pow(right)
            }
            return left
        }

        fun parseFactor(): Double? {
            if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                val sign = if (s[pos++] == '-') -1.0 else 1.0
                val inner = parseFactor() ?: return null
                return sign * inner
            }
            var v = parsePower() ?: return null
            while (pos < s.length && s[pos] == '%') {
                pos++
                v /= 100.0
            }
            return v
        }

        fun parseTerm(): Double? {
            var left = parseFactor() ?: return null
            while (pos < s.length && (s[pos] == '*' || s[pos] == '/')) {
                val op = s[pos++]
                val right = parseFactor() ?: return null
                left = if (op == '*') left * right else {
                    if (right == 0.0) return null else left / right
                }
            }
            return left
        }

        parseExpressionFn = {
            val left = parseTerm()
            if (left != null) {
                var acc: Double = left
                var ok = true
                while (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                    val op = s[pos++]
                    val right = parseTerm()
                    if (right == null) {
                        ok = false
                        break
                    }
                    acc = if (op == '+') acc + right else acc - right
                }
                if (ok) acc else null
            } else {
                null
            }
        }

        val value = parseExpressionFn()
        return if (pos == s.length) value else null
    }

    private fun unwrapOuterParens(s: String): String {
        var cur = s.trim()
        while (cur.startsWith("(") && cur.endsWith(")")) {
            var depth = 0
            var inQuotes = false
            var wrapsAll = true
            for (i in cur.indices) {
                val ch = cur[i]
                if (ch == '"') inQuotes = !inQuotes
                if (!inQuotes) {
                    if (ch == '(') depth++
                    else if (ch == ')') {
                        depth--
                        if (depth == 0 && i < cur.lastIndex) {
                            wrapsAll = false
                            break
                        }
                    }
                }
            }
            if (wrapsAll && depth == 0) cur = cur.substring(1, cur.length - 1).trim()
            else break
        }
        return cur
    }

    private fun splitTopLevelArgs(input: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var inQuotes = false
        var start = 0
        for (i in input.indices) {
            val ch = input[i]
            if (ch == '"') inQuotes = !inQuotes
            if (!inQuotes) {
                when (ch) {
                    '(' -> depth++
                    ')' -> if (depth > 0) depth--
                    delimiter -> if (depth == 0) {
                        out.add(input.substring(start, i))
                        start = i + 1
                    }
                }
            }
        }
        out.add(input.substring(start))
        return out
    }

    private fun findTopLevelOperator(input: String, op: String): Int {
        var depth = 0
        var inQuotes = false
        for (i in 0..(input.length - op.length)) {
            val ch = input[i]
            if (ch == '"') inQuotes = !inQuotes
            if (!inQuotes) {
                if (ch == '(') depth++
                else if (ch == ')') depth--
                else if (depth == 0 && input.startsWith(op, startIndex = i)) {
                    // Avoid matching single '<' or '>' when part of '<=', '>=', '<>'
                    if (op.length == 1 && (op == "<" || op == ">") && i + 1 < input.length) {
                        val next = input[i + 1]
                        if (next == '=' || next == '>') continue
                    }
                    return i
                }
            }
        }
        return -1
    }

    private fun formatCleanDouble(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "#NUM!"
        val longVal = v.toLong()
        return if (abs(v - longVal) < 1e-10 && abs(v) < 1e15) {
            longVal.toString()
        } else {
            String.format(Locale.US, "%.10g", v).trimEnd('0').trimEnd('.')
        }
    }

    // endregion

    private fun parseXlsxDrawings(
        sheetRoot: Element,
        sheetRels: Map<String, String>,
        themeColors: List<Int>,
        entries: Map<String, ByteArray>
    ): XlsxDrawingsResult {
        val drawingEls = findElementsByLocalName(sheetRoot, "drawing")
        if (drawingEls.isEmpty() || sheetRels.isEmpty()) return XlsxDrawingsResult()

        val themeMap = buildMap {
            val names = listOf("dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4", "accent5", "accent6")
            names.forEachIndexed { idx, n -> themeColors.getOrNull(idx)?.let { put(n, it) } }
        }

        val images = mutableListOf<SheetImage>()
        val charts = mutableListOf<SheetChart>()
        val annotations = mutableListOf<String>()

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
                findElementsByLocalName(drawingDoc.documentElement, "oneCellAnchor") +
                findElementsByLocalName(drawingDoc.documentElement, "absoluteAnchor")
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

                val chartRef = findElementsByLocalName(anchor, "chart").firstOrNull()
                if (chartRef != null) {
                    val cRelId = chartRef.attributeLocalOrNs("id")
                    val chartPath = cRelId?.let { drawingRels[it] }
                    val chartBytes = chartPath?.let { entries[it] }
                    chartBytes?.let { parseDrawingChartXml(it, themeMap, DEFAULT_CLR_MAP) }?.let(charts::add)
                }

                for (sp in findElementsByLocalName(anchor, "sp")) {
                    val txBody = findFirstChildLocal(sp, "txBody") ?: continue
                    val txt = findElementsByLocalName(txBody, "t")
                        .joinToString("") { it.textContent.orEmpty() }
                        .trim()
                    if (txt.isNotEmpty()) annotations.add(txt)
                }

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
        return XlsxDrawingsResult(images = images, charts = charts, textAnnotations = annotations)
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
