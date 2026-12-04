package com.example.uniview.parser.ooxml

import com.example.uniview.model.ChartSeries
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.SheetChart
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

internal object OoxmlXmlUtils {

    private const val MAX_ENTRY_BYTES = 32 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    val DEFAULT_CLR_MAP = mapOf(
        "bg1" to "lt1",
        "tx1" to "dk1",
        "bg2" to "lt2",
        "tx2" to "dk2",
        "accent1" to "accent1",
        "accent2" to "accent2",
        "accent3" to "accent3",
        "accent4" to "accent4",
        "accent5" to "accent5",
        "accent6" to "accent6",
        "hlink" to "hlink",
        "folHlink" to "folHlink"
    )

    val THEME_COLOR_ORDER = listOf(
        "lt1", "dk1", "lt2", "dk2",
        "accent1", "accent2", "accent3", "accent4", "accent5", "accent6",
        "hlink", "folHlink"
    )

    // Standard ECMA-376 §18.8.27 SpreadsheetML indexed color palette (indices 0..63)
    private val EXCEL_INDEXED_COLORS = intArrayOf(
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
        0xFF0000FF.toInt(), 0xFFFFFF00.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(),
        0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
        0xFF0000FF.toInt(), 0xFFFFFF00.toInt(), 0xFFFF00FF.toInt(), 0xFF00FFFF.toInt(),
        0xFF800000.toInt(), 0xFF008000.toInt(), 0xFF000080.toInt(), 0xFF808000.toInt(),
        0xFF800080.toInt(), 0xFF008080.toInt(), 0xFFC0C0C0.toInt(), 0xFF808080.toInt(),
        0xFF9999FF.toInt(), 0xFF993366.toInt(), 0xFFFFFFCC.toInt(), 0xFFCCFFFF.toInt(),
        0xFF660066.toInt(), 0xFFFF8080.toInt(), 0xFF0066CC.toInt(), 0xFFCCCCFF.toInt(),
        0xFF000080.toInt(), 0xFFFF00FF.toInt(), 0xFFFFFF00.toInt(), 0xFF00FFFF.toInt(),
        0xFF800080.toInt(), 0xFF800000.toInt(), 0xFF008080.toInt(), 0xFF0000FF.toInt(),
        0xFF00CCFF.toInt(), 0xFFCCFFFF.toInt(), 0xFFCCFFCC.toInt(), 0xFFFFFF99.toInt(),
        0xFF99CCFF.toInt(), 0xFFFF99CC.toInt(), 0xFFCC99FF.toInt(), 0xFFFFCC99.toInt(),
        0xFF3366FF.toInt(), 0xFF33CCCC.toInt(), 0xFF99CC00.toInt(), 0xFFFFCC00.toInt(),
        0xFFFF9900.toInt(), 0xFFFF6600.toInt(), 0xFF666699.toInt(), 0xFF969696.toInt(),
        0xFF003366.toInt(), 0xFF339966.toInt(), 0xFF003300.toInt(), 0xFF333300.toInt(),
        0xFF993300.toInt(), 0xFF993366.toInt(), 0xFF333399.toInt(), 0xFF333333.toInt()
    )

    data class RelEntry(
        val id: String,
        val type: String,
        val targetPath: String,
        val rawTarget: String
    )

    fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val headerBuf = ByteArray(8192)
        var headerLen = 0
        while (headerLen < headerBuf.size) {
            val read = inputStream.read(headerBuf, headerLen, headerBuf.size - headerLen)
            if (read == -1) break
            headerLen += read
        }

        if (headerLen == 0) {
            throw CorruptedDocumentException("Document archive is empty or corrupted.")
        }

        if (headerLen >= OLE2_MAGIC.size &&
            OLE2_MAGIC.indices.all { headerBuf[it] == OLE2_MAGIC[it] }
        ) {
            val ascii = String(headerBuf, 0, headerLen, Charsets.ISO_8859_1)
            if (ascii.contains("EncryptedPackage") || ascii.contains("EncryptionInfo")) {
                throw PasswordProtectedDocumentException()
            }
            throw CorruptedDocumentException("File does not match OOXML format.")
        }

        val combinedStream = SequenceInputStream(
            ByteArrayInputStream(headerBuf, 0, headerLen),
            inputStream
        )

        val result = LinkedHashMap<String, ByteArray>()
        var totalRead = 0
        try {
            ZipInputStream(combinedStream).use { zis ->
                var entry = zis.nextEntry
                val buffer = ByteArray(8192)
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.trimStart('/')
                        val out = ByteArrayOutputStream()
                        var entryRead = 0
                        var len = zis.read(buffer)
                        while (len != -1) {
                            entryRead += len
                            totalRead += len
                            if (totalRead > MAX_TOTAL_BYTES) {
                                throw CorruptedDocumentException(
                                    "Document archive exceeds maximum allowed uncompressed size."
                                )
                            }
                            if (entryRead > MAX_ENTRY_BYTES) {
                                throw CorruptedDocumentException(
                                    "Document entry \"$name\" exceeds maximum allowed size."
                                )
                            }
                            out.write(buffer, 0, len)
                            len = zis.read(buffer)
                        }
                        result[name] = out.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: PasswordProtectedDocumentException) {
            throw e
        } catch (e: CorruptedDocumentException) {
            throw e
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to unpack document archive.", e)
        }

        if (result.isEmpty()) {
            throw CorruptedDocumentException("Document archive is empty or corrupted.")
        }
        return result
    }

    private val xmlFactoryThreadLocal: ThreadLocal<DocumentBuilderFactory> = ThreadLocal.withInitial {
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
    }

    fun parseXml(bytes: ByteArray): Document {
        return try {
            val factory = xmlFactoryThreadLocal.get() ?: DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            throw CorruptedDocumentException("Malformed XML inside document.", e)
        }
    }

    fun partRelsPath(partPath: String): String {
        val dir = partPath.substringBeforeLast('/', "")
        val name = partPath.substringAfterLast('/')
        return if (dir.isBlank()) "_rels/$name.rels" else "$dir/_rels/$name.rels"
    }

    fun parseRelationshipsWithTypes(bytes: ByteArray, baseDir: String): Map<String, RelEntry> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        val map = mutableMapOf<String, RelEntry>()
        for (rel in findElementsByLocalName(doc.documentElement, "Relationship")) {
            val id = rel.getAttribute("Id")
            val type = rel.getAttribute("Type")
            val target = rel.getAttribute("Target")
            val targetMode = rel.getAttribute("TargetMode")
            if (id.isNotBlank() && target.isNotBlank()) {
                val resolved = if (targetMode.equals("External", ignoreCase = true)) {
                    target
                } else {
                    resolveZipRelativePath(baseDir, target)
                }
                map[id] = RelEntry(id = id, type = type, targetPath = resolved, rawTarget = target)
            }
        }
        return map
    }

    fun parseRelationships(bytes: ByteArray, baseDir: String): Map<String, String> {
        return parseRelationshipsWithTypes(bytes, baseDir).mapValues { it.value.targetPath }
    }

    fun resolveZipRelativePath(baseDir: String, target: String): String {
        if (target.startsWith("/")) return target.trimStart('/')
        val combined = "$baseDir/$target".split('/')
        val stack = ArrayDeque<String>()
        for (part in combined) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    fun directChildrenUnwrapped(parent: Element): List<Element> {
        val out = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            val name = el.localName ?: el.nodeName.substringAfter(':')
            if (name == "AlternateContent") {
                val chosen = findFirstChildLocal(el, "Choice")
                    ?: findFirstChildLocal(el, "Fallback")
                if (chosen != null) {
                    out.addAll(directChildrenUnwrapped(chosen))
                }
            } else {
                out.add(el)
            }
        }
        return out
    }

    fun findFirstChildLocal(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                val name = el.localName ?: el.nodeName.substringAfter(':')
                if (name == localName) return el
            }
        }
        return null
    }

    fun findElementsByLocalName(root: Element, localName: String): List<Element> {
        val result = mutableListOf<Element>()
        fun traverse(el: Element) {
            val children = el.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val childEl = child as Element
                    val name = childEl.localName ?: childEl.nodeName.substringAfter(':')
                    if (name == localName) result.add(childEl)
                    traverse(childEl)
                }
            }
        }
        traverse(root)
        return result
    }

    fun Element.attributeLocalOrNs(localName: String): String? {
        val direct = getAttribute(localName)
        if (direct.isNotEmpty()) return direct
        val attrs = attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val attrLocal = attr.localName ?: attr.nodeName.substringAfter(':')
            if (attrLocal == localName) return attr.nodeValue
        }
        return null
    }

    fun mergeAdjacentSpans(spans: List<RichTextSpan>): List<RichTextSpan> {
        if (spans.size <= 1) return spans
        val merged = mutableListOf<RichTextSpan>()
        for (span in spans) {
            val prev = merged.lastOrNull()
            if (prev != null &&
                prev.bold == span.bold &&
                prev.italic == span.italic &&
                prev.underline == span.underline &&
                prev.strikethrough == span.strikethrough &&
                prev.fontSizeSp == span.fontSizeSp &&
                prev.textColorArgb == span.textColorArgb &&
                prev.highlightColorArgb == span.highlightColorArgb &&
                prev.fontFamily == span.fontFamily &&
                prev.superscript == span.superscript &&
                prev.subscript == span.subscript
            ) {
                merged[merged.lastIndex] = prev.copy(text = prev.text + span.text)
            } else {
                merged.add(span)
            }
        }
        return merged
    }

    fun extractTrailingNumber(path: String): Int {
        val digits = path.substringAfterLast('/').filter { it.isDigit() }
        return digits.toIntOrNull() ?: Int.MAX_VALUE
    }

    fun classifyFontFamily(fontName: String?): DocFontFamily {
        val f = fontName?.lowercase().orEmpty()
        return when {
            f.contains("mono") || f.contains("courier") || f.contains("consolas") || f.contains("code") ->
                DocFontFamily.MONOSPACE
            f.contains("times") || f.contains("georgia") || f.contains("garamond") || f.contains("serif") || f.contains("cambria") ->
                DocFontFamily.SERIF
            f.isNotBlank() -> DocFontFamily.SANS_SERIF
            else -> DocFontFamily.DEFAULT
        }
    }

    // region Color & Theme utilities

    fun parseClrMap(clrMapEl: Element?): Map<String, String> {
        if (clrMapEl == null) return DEFAULT_CLR_MAP
        val map = DEFAULT_CLR_MAP.toMutableMap()
        DEFAULT_CLR_MAP.keys.forEach { key ->
            val mapped = clrMapEl.getAttribute(key)
            if (mapped.isNotBlank()) map[key] = mapped
        }
        return map
    }

    fun parseClrMapOverride(clrMapOvrEl: Element?, base: Map<String, String>): Map<String, String> {
        if (clrMapOvrEl == null) return base
        val overrideEl = findFirstChildLocal(clrMapOvrEl, "overrideClrMapping") ?: return base
        val map = base.toMutableMap()
        DEFAULT_CLR_MAP.keys.forEach { key ->
            val mapped = overrideEl.getAttribute(key)
            if (mapped.isNotBlank()) map[key] = mapped
        }
        return map
    }

    fun parseThemeColors(bytes: ByteArray): List<Int> {
        val map = parseThemeColorMap(bytes)
        if (map.isEmpty()) return emptyList()
        return THEME_COLOR_ORDER.map { tag ->
            map[tag] ?: when (tag) {
                "lt1" -> 0xFFFFFFFF.toInt()
                "dk1" -> 0xFF000000.toInt()
                else -> 0xFF3F51B5.toInt()
            }
        }
    }

    fun parseThemeColorMap(bytes: ByteArray): Map<String, Int> {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return emptyMap()
        return parseThemeColorMapFromDoc(doc)
    }

    fun parseThemeColorMapFromDoc(doc: Document): Map<String, Int> {
        val clrScheme = findElementsByLocalName(doc.documentElement, "clrScheme").firstOrNull()
            ?: return emptyMap()
        val result = mutableMapOf<String, Int>()
        for (tag in THEME_COLOR_ORDER) {
            val el = findFirstChildLocal(clrScheme, tag)
            val srgb = el?.let { findFirstChildLocal(it, "srgbClr") }?.getAttribute("val")
            val sysClr = el?.let { findFirstChildLocal(it, "sysClr") }?.getAttribute("lastClr")
            val resolved = parseRgbHex(srgb ?: sysClr) ?: when (tag) {
                "lt1" -> 0xFFFFFFFF.toInt()
                "dk1" -> 0xFF000000.toInt()
                else -> 0xFF3F51B5.toInt()
            }
            result[tag] = resolved
        }
        result["light1"] = result["lt1"] ?: 0xFFFFFFFF.toInt()
        result["dark1"] = result["dk1"] ?: 0xFF000000.toInt()
        result["light2"] = result["lt2"] ?: 0xFFF1F5F9.toInt()
        result["dark2"] = result["dk2"] ?: 0xFF1E293B.toInt()
        result["background1"] = result["light1"]!!
        result["text1"] = result["dark1"]!!
        result["background2"] = result["light2"]!!
        result["text2"] = result["dark2"]!!
        result["hyperlink"] = result["hlink"] ?: 0xFF2563EB.toInt()
        result["followedHyperlink"] = result["folHlink"] ?: 0xFF7C3AED.toInt()
        return result
    }

    fun resolveSchemeColor(
        schemeName: String,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        val mapped = clrMap[schemeName] ?: schemeName
        return themeMap[mapped] ?: themeMap[schemeName] ?: when (mapped) {
            "lt1", "bg1" -> 0xFFFFFFFF.toInt()
            "dk1", "tx1" -> 0xFF000000.toInt()
            else -> null
        }
    }

    fun ensureContrastingTextColor(textColorArgb: Int?, bgColorArgb: Int?): Int? {
        if (bgColorArgb == null) return textColorArgb
        val bgLum = relativeLuminance(bgColorArgb)
        val candidate = textColorArgb ?: 0xFF1A1C20.toInt()
        val txtLum = relativeLuminance(candidate)
        val brighter = maxOf(bgLum, txtLum)
        val darker = minOf(bgLum, txtLum)
        val contrast = (brighter + 0.05) / (darker + 0.05)
        if (contrast >= 2.2) return textColorArgb
        return if (bgLum < 0.35) 0xFFFFFFFF.toInt() else 0xFF1A1C20.toInt()
    }

    private fun relativeLuminance(argb: Int): Double {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun parseWordColorElement(colorEl: Element, themeColorMap: Map<String, Int>): Int? {
        parseWordHexColor(colorEl.attributeLocalOrNs("val"))?.let { return it }
        return resolveWordThemeAttribute(colorEl, "themeColor", "themeTint", "themeShade", themeColorMap)
    }

    fun resolveWordThemeAttribute(
        el: Element,
        colorAttr: String,
        tintAttr: String,
        shadeAttr: String,
        themeColorMap: Map<String, Int>
    ): Int? {
        val themeKey = el.attributeLocalOrNs(colorAttr) ?: return null
        val base = themeColorMap[themeKey] ?: return null
        val tintHex = el.attributeLocalOrNs(tintAttr)
        val shadeHex = el.attributeLocalOrNs(shadeAttr)
        if (tintHex != null) {
            val tVal = tintHex.toIntOrNull(16)
            if (tVal != null) {
                val tint = (1.0 - tVal / 255.0).coerceIn(0.0, 1.0)
                return applyColorTint(base, tint)
            }
        }
        if (shadeHex != null) {
            val sVal = shadeHex.toIntOrNull(16)
            if (sVal != null) {
                val shade = -(1.0 - sVal / 255.0).coerceIn(0.0, 1.0)
                return applyColorTint(base, shade)
            }
        }
        return base
    }

    fun resolveDrawingOrExcelColor(colorEl: Element, themeColors: List<Int>): Int? {
        val rgb = colorEl.getAttribute("rgb")
        if (rgb.isNotBlank()) {
            return parseArgbOrRgbHex(rgb)
        }
        val themeIdx = colorEl.getAttribute("theme").toIntOrNull()
        if (themeIdx != null) {
            val base = themeColors.getOrElse(themeIdx) {
                when (themeIdx) {
                    0 -> 0xFFFFFFFF.toInt()
                    1 -> 0xFF000000.toInt()
                    else -> return null
                }
            }
            val tint = colorEl.getAttribute("tint").toDoubleOrNull() ?: 0.0
            return applyColorTint(base, tint)
        }
        val indexed = colorEl.getAttribute("indexed").toIntOrNull()
        if (indexed != null) {
            val base = EXCEL_INDEXED_COLORS.getOrNull(indexed) ?: return null
            val tint = colorEl.getAttribute("tint").toDoubleOrNull() ?: 0.0
            return applyColorTint(base, tint)
        }
        return null
    }

    fun extractDrawingSolidColor(
        solidFillEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String> = DEFAULT_CLR_MAP
    ): Int? {
        return extractColorContainer(solidFillEl, themeMap, clrMap)
    }

    fun extractColorContainer(
        containerEl: Element,
        themeMap: Map<String, Int>,
        clrMap: Map<String, String>
    ): Int? {
        findFirstChildLocal(containerEl, "srgbClr")?.let { srgb ->
            val base = parseRgbHex(srgb.getAttribute("val")) ?: return null
            return applyDrawingColorModifiers(base, srgb)
        }
        findFirstChildLocal(containerEl, "schemeClr")?.let { scheme ->
            val valName = scheme.getAttribute("val")
            if (valName == "phClr") return null
            val base = resolveSchemeColor(valName, themeMap, clrMap) ?: return null
            return applyDrawingColorModifiers(base, scheme)
        }
        findFirstChildLocal(containerEl, "sysClr")?.let { sys ->
            val base = parseRgbHex(sys.getAttribute("lastClr")) ?: return null
            return applyDrawingColorModifiers(base, sys)
        }
        findFirstChildLocal(containerEl, "prstClr")?.let { prst ->
            val base = parsePresetColor(prst.getAttribute("val")) ?: return null
            return applyDrawingColorModifiers(base, prst)
        }
        return null
    }

    private fun applyDrawingColorModifiers(baseArgb: Int, colorNode: Element): Int {
        var result = baseArgb
        val lumMod = findFirstChildLocal(colorNode, "lumMod")?.getAttribute("val")?.toDoubleOrNull()
        val lumOff = findFirstChildLocal(colorNode, "lumOff")?.getAttribute("val")?.toDoubleOrNull()
        if (lumMod != null || lumOff != null) {
            val mod = (lumMod ?: 100_000.0) / 100_000.0
            val off = (lumOff ?: 0.0) / 100_000.0
            val r = (((result ushr 16) and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            val g = (((result ushr 8) and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            val b = ((result and 0xFF) * mod + 255.0 * off).roundToInt().coerceIn(0, 255)
            result = (result and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
        val tint = findFirstChildLocal(colorNode, "tint")?.getAttribute("val")?.toDoubleOrNull()
        if (tint != null) {
            val t = (1.0 - tint / 100_000.0).coerceIn(0.0, 1.0)
            result = applyColorTint(result, t)
        }
        val shade = findFirstChildLocal(colorNode, "shade")?.getAttribute("val")?.toDoubleOrNull()
        if (shade != null) {
            val s = -(1.0 - shade / 100_000.0).coerceIn(0.0, 1.0)
            result = applyColorTint(result, s)
        }
        val alpha = findFirstChildLocal(colorNode, "alpha")?.getAttribute("val")?.toIntOrNull()
        if (alpha != null) {
            val aByte = ((alpha / 100_000f) * 255f).roundToInt().coerceIn(0, 255)
            result = (aByte shl 24) or (result and 0x00FFFFFF)
        }
        return result
    }

    private fun parsePresetColor(name: String): Int? {
        return when (name.lowercase()) {
            "white" -> 0xFFFFFFFF.toInt()
            "black" -> 0xFF000000.toInt()
            "red" -> 0xFFFF0000.toInt()
            "green" -> 0xFF008000.toInt()
            "blue" -> 0xFF0000FF.toInt()
            "yellow" -> 0xFFFFFF00.toInt()
            "gray", "grey" -> 0xFF808080.toInt()
            "lightgray", "lightgrey" -> 0xFFD3D3D3.toInt()
            "darkgray", "darkgrey" -> 0xFFA9A9A9.toInt()
            else -> null
        }
    }

    fun applyColorTint(argb: Int, tint: Double): Int {
        if (tint == 0.0) return argb
        val a = (argb ushr 24) and 0xFF
        var r = (argb ushr 16) and 0xFF
        var g = (argb ushr 8) and 0xFF
        var b = argb and 0xFF
        if (tint > 0.0) {
            r = (r + (255 - r) * tint).roundToInt().coerceIn(0, 255)
            g = (g + (255 - g) * tint).roundToInt().coerceIn(0, 255)
            b = (b + (255 - b) * tint).roundToInt().coerceIn(0, 255)
        } else {
            val f = 1.0 + tint
            r = (r * f).roundToInt().coerceIn(0, 255)
            g = (g * f).roundToInt().coerceIn(0, 255)
            b = (b * f).roundToInt().coerceIn(0, 255)
        }
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun parseWordHexColor(value: String?): Int? {
        if (value.isNullOrBlank() || value.equals("auto", ignoreCase = true)) return null
        return parseRgbHex(value)
    }

    fun parseRgbHex(hex: String?): Int? {
        val clean = hex?.trim()?.removePrefix("#") ?: return null
        if (clean.length != 6) return null
        return runCatching { (0xFF shl 24) or clean.toInt(16) }.getOrNull()
    }

    fun parseArgbOrRgbHex(hex: String?): Int? {
        val clean = hex?.trim()?.removePrefix("#") ?: return null
        return when (clean.length) {
            6 -> runCatching { (0xFF shl 24) or clean.toInt(16) }.getOrNull()
            8 -> runCatching { clean.toLong(16).toInt() }.getOrNull()
            else -> null
        }
    }

    fun parseNamedHighlightColor(name: String): Int? {
        return when (name.lowercase()) {
            "yellow" -> 0xFFFEF08A.toInt()
            "green" -> 0xFFBBF7D0.toInt()
            "cyan" -> 0xFFA5F3FC.toInt()
            "magenta" -> 0xFFF5D0FE.toInt()
            "blue" -> 0xFFBFDBFE.toInt()
            "red" -> 0xFFFECACA.toInt()
            "lightgray", "lightGray" -> 0xFFE5E7EB.toInt()
            else -> null
        }
    }

    fun parseDrawingChartXml(
        bytes: ByteArray,
        themeMap: Map<String, Int> = emptyMap(),
        clrMap: Map<String, String> = DEFAULT_CLR_MAP
    ): SheetChart? {
        val doc = runCatching { parseXml(bytes) }.getOrNull() ?: return null
        val root = doc.documentElement
        val plotArea = findElementsByLocalName(root, "plotArea").firstOrNull() ?: return null

        val chartNode = directChildrenUnwrapped(plotArea).firstOrNull { el ->
            val n = el.localName ?: el.nodeName.substringAfter(':')
            n.endsWith("Chart", ignoreCase = true)
        } ?: return null

        val rawType = (chartNode.localName ?: chartNode.nodeName.substringAfter(':'))
            .removeSuffix("3DChart")
            .removeSuffix("Chart")
            .lowercase()
            .ifBlank { "bar" }

        val titleEl = findFirstChildLocal(findElementsByLocalName(root, "chart").firstOrNull() ?: root, "title")
        val titleText = titleEl?.let { t ->
            findElementsByLocalName(t, "t").joinToString("") { it.textContent.orEmpty() }.trim()
        }?.takeIf { it.isNotBlank() } ?: "Chart"

        val paletteFallback = listOf(
            0xFF2563EB.toInt(),
            0xFF16A34A.toInt(),
            0xFFD97706.toInt(),
            0xFFDC2626.toInt(),
            0xFF7C3AED.toInt(),
            0xFF0891B2.toInt()
        )

        val serEls = findElementsByLocalName(chartNode, "ser")
        if (serEls.isEmpty()) return null

        val series = serEls.mapIndexedNotNull { idx, serEl ->
            val txEl = findFirstChildLocal(serEl, "tx")
            val serName = txEl?.let { tx ->
                findElementsByLocalName(tx, "v").firstOrNull()?.textContent?.trim()
                    ?: findElementsByLocalName(tx, "t").joinToString("") { it.textContent.orEmpty() }.trim()
            }?.takeIf { it.isNotBlank() } ?: "Series ${idx + 1}"

            val catEl = findFirstChildLocal(serEl, "cat") ?: findFirstChildLocal(serEl, "xVal")
            val categories = catEl?.let { cat ->
                val ptMap = mutableMapOf<Int, String>()
                for (pt in findElementsByLocalName(cat, "pt")) {
                    val pIdx = pt.getAttribute("idx").toIntOrNull() ?: ptMap.size
                    val v = findFirstChildLocal(pt, "v")?.textContent?.trim().orEmpty()
                    if (v.isNotEmpty()) ptMap[pIdx] = v
                }
                if (ptMap.isNotEmpty()) {
                    val maxI = ptMap.keys.maxOrNull() ?: 0
                    (0..maxI).map { ptMap[it] ?: "${it + 1}" }
                } else {
                    findElementsByLocalName(cat, "v").mapNotNull { it.textContent?.trim()?.takeIf { s -> s.isNotEmpty() } }
                }
            }.orEmpty()

            val valEl = findFirstChildLocal(serEl, "val") ?: findFirstChildLocal(serEl, "yVal")
            val values = valEl?.let { vEl ->
                val ptMap = mutableMapOf<Int, Double>()
                for (pt in findElementsByLocalName(vEl, "pt")) {
                    val pIdx = pt.getAttribute("idx").toIntOrNull() ?: ptMap.size
                    val num = findFirstChildLocal(pt, "v")?.textContent?.trim()?.toDoubleOrNull()
                    if (num != null && !num.isNaN() && !num.isInfinite()) ptMap[pIdx] = num
                }
                if (ptMap.isNotEmpty()) {
                    val maxI = ptMap.keys.maxOrNull() ?: 0
                    (0..maxI).map { ptMap[it] ?: 0.0 }
                } else {
                    findElementsByLocalName(vEl, "v").mapNotNull { it.textContent?.trim()?.toDoubleOrNull() }
                }
            }.orEmpty()

            if (values.isEmpty()) return@mapIndexedNotNull null
            val serColor = findFirstChildLocal(serEl, "spPr")
                ?.let { findFirstChildLocal(it, "solidFill") }
                ?.let { extractColorContainer(it, themeMap, clrMap) }
                ?: paletteFallback[idx % paletteFallback.size]

            val finalCategories = if (categories.size >= values.size) {
                categories.take(values.size)
            } else {
                List(values.size) { cIdx -> categories.getOrElse(cIdx) { "${cIdx + 1}" } }
            }
            ChartSeries(
                name = serName,
                categories = finalCategories,
                values = values,
                colorArgb = serColor
            )
        }

        if (series.isEmpty()) return null
        return SheetChart(
            title = titleText,
            chartType = rawType,
            series = series
        )
    }

    // endregion
}
