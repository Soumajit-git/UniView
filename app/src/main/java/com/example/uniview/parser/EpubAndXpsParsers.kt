package com.example.uniview.parser

import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocFontFamily
import com.example.uniview.model.EpubChapter
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.RichTextSpan
import com.example.uniview.model.WordBlock
import com.example.uniview.model.XpsElement
import com.example.uniview.model.XpsPageData
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

object EpubAndXpsParsers {

    private const val MAX_ENTRY_BYTES = 24 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024

    fun parseEpub(inputStream: InputStream): RenderedDocument.Epub {
        val entries = readZipEntries(inputStream)
        if (entries.containsKey("META-INF/encryption.xml")) {
            val encText = String(entries["META-INF/encryption.xml"]!!, StandardCharsets.UTF_8)
            if (encText.contains("EncryptedData", ignoreCase = true) &&
                !encText.contains("font", ignoreCase = true)
            ) {
                throw PasswordProtectedDocumentException("This EPUB is DRM-protected and cannot be opened.")
            }
        }

        val containerBytes = entries["META-INF/container.xml"]
            ?: throw CorruptedDocumentException("Invalid EPUB: missing META-INF/container.xml")
        val containerDoc = parseXml(containerBytes)
        val opfPath = findElementsByLocalName(containerDoc.documentElement, "rootfile")
            .firstOrNull()
            ?.getAttribute("full-path")
            ?.trimStart('/')
            ?: throw CorruptedDocumentException("Invalid EPUB: missing OPF rootfile path")

        val opfBytes = entries[opfPath]
            ?: throw CorruptedDocumentException("Invalid EPUB: missing package file $opfPath")
        val opfDir = opfPath.substringBeforeLast('/', "")
        val opfDoc = parseXml(opfBytes)

        val bookTitle = findElementsByLocalName(opfDoc.documentElement, "title")
            .firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            ?: "EPUB Book"
        val author = findElementsByLocalName(opfDoc.documentElement, "creator")
            .firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }

        val manifest = mutableMapOf<String, Pair<String, String>>() // id -> (path, mediaType)
        for (item in findElementsByLocalName(opfDoc.documentElement, "item")) {
            val id = item.getAttribute("id")
            val href = item.getAttribute("href")
            val mediaType = item.getAttribute("media-type")
            if (id.isNotBlank() && href.isNotBlank()) {
                val resolved = resolveZipPath(opfDir, href.substringBefore('#'))
                manifest[id] = resolved to mediaType
            }
        }

        val spinePaths = findElementsByLocalName(opfDoc.documentElement, "itemref")
            .mapNotNull { ref -> manifest[ref.getAttribute("idref")]?.first }
            .ifEmpty {
                entries.keys.filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) }.sorted()
            }

        if (spinePaths.isEmpty()) {
            throw CorruptedDocumentException("No readable chapters found in EPUB.")
        }

        // Collect all CSS stylesheets to embed inline for faithful styling
        val globalCss = entries.filterKeys { it.endsWith(".css", true) }
            .values
            .joinToString("\n") { String(it, StandardCharsets.UTF_8) }

        val chapters = spinePaths.mapIndexedNotNull { idx, chapterPath ->
            val rawBytes = entries[chapterPath] ?: return@mapIndexedNotNull null
            val rawHtml = String(rawBytes, StandardCharsets.UTF_8)
            val chapterDir = chapterPath.substringBeforeLast('/', "")

            val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(rawHtml)
            val hMatch = Regex("<h[1-3][^>]*>(.*?)</h[1-3]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(rawHtml)
            val rawTitle = (hMatch?.groupValues?.get(1) ?: titleMatch?.groupValues?.get(1))
                ?.replace(Regex("<[^>]+>"), "")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "Chapter ${idx + 1}"

            val inlinedHtml = inlineHtmlAssets(
                html = rawHtml,
                chapterDir = chapterDir,
                entries = entries,
                fallbackCss = globalCss
            )
            val plainBlocks = extractPlainBlocksFromHtml(rawHtml)

            EpubChapter(
                title = rawTitle,
                htmlContent = inlinedHtml,
                printBlocks = plainBlocks
            )
        }

        if (chapters.isEmpty()) {
            throw CorruptedDocumentException("Unable to extract readable content from EPUB.")
        }

        return RenderedDocument.Epub(
            bookTitle = bookTitle,
            author = author,
            chapters = chapters
        )
    }

    fun parseXps(inputStream: InputStream): RenderedDocument.Xps {
        val entries = readZipEntries(inputStream)

        val fdseqPath = entries.keys.firstOrNull {
            it.equals("FixedDocumentSequence.fdseq", ignoreCase = true) || it.endsWith(".fdseq", ignoreCase = true)
        }
        val fdocPaths = if (fdseqPath != null) {
            val fdseqDoc = parseXml(entries[fdseqPath]!!)
            val fdseqDir = fdseqPath.substringBeforeLast('/', "")
            findElementsByLocalName(fdseqDoc.documentElement, "DocumentReference")
                .mapNotNull { el ->
                    el.getAttribute("Source").takeIf { it.isNotBlank() }?.let { resolveZipPath(fdseqDir, it) }
                }
        } else {
            entries.keys.filter { it.endsWith(".fdoc", ignoreCase = true) }.sorted()
        }

        val pagePaths = mutableListOf<String>()
        for (fdocPath in fdocPaths) {
            val fdocBytes = entries[fdocPath] ?: entries.entries.firstOrNull { it.key.equals(fdocPath, true) }?.value
                ?: continue
            val fdocDoc = parseXml(fdocBytes)
            val fdocDir = fdocPath.substringBeforeLast('/', "")
            for (pc in findElementsByLocalName(fdocDoc.documentElement, "PageContent")) {
                val src = pc.getAttribute("Source")
                if (src.isNotBlank()) {
                    pagePaths.add(resolveZipPath(fdocDir, src))
                }
            }
        }

        if (pagePaths.isEmpty()) {
            pagePaths.addAll(
                entries.keys.filter { it.endsWith(".fpage", ignoreCase = true) }.sorted()
            )
        }

        if (pagePaths.isEmpty()) {
            throw CorruptedDocumentException("No FixedPage entries found in XPS/OXPS document.")
        }

        val pages = pagePaths.mapIndexedNotNull { idx, pagePath ->
            val pageBytes = entries[pagePath]
                ?: entries.entries.firstOrNull { it.key.equals(pagePath, true) }?.value
                ?: return@mapIndexedNotNull null
            val pageDoc = parseXml(pageBytes)
            val root = pageDoc.documentElement
            val width = root.getAttribute("Width").toFloatOrNull()?.coerceIn(100f, 4000f) ?: 816f
            val height = root.getAttribute("Height").toFloatOrNull()?.coerceIn(100f, 4000f) ?: 1056f
            val pageDir = pagePath.substringBeforeLast('/', "")

            val elements = mutableListOf<XpsElement>()
            collectXpsElements(
                container = root,
                pageDir = pageDir,
                entries = entries,
                offsetX = 0f,
                offsetY = 0f,
                out = elements
            )

            XpsPageData(
                pageNumber = idx + 1,
                widthPx = width,
                heightPx = height,
                elements = elements
            )
        }

        if (pages.isEmpty()) {
            throw CorruptedDocumentException("Unable to parse pages in XPS/OXPS document.")
        }

        return RenderedDocument.Xps(pages = pages)
    }

    private fun collectXpsElements(
        container: Element,
        pageDir: String,
        entries: Map<String, ByteArray>,
        offsetX: Float,
        offsetY: Float,
        out: MutableList<XpsElement>
    ) {
        val children = container.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            val local = el.localName ?: el.nodeName.substringAfter(':')
            val (tx, ty) = parseRenderTransformOffset(el.getAttribute("RenderTransform"))
            val curX = offsetX + tx
            val curY = offsetY + ty

            when (local) {
                "Canvas" -> {
                    collectXpsElements(el, pageDir, entries, curX, curY, out)
                }
                "Path" -> {
                    val data = el.getAttribute("Data").takeIf { it.isNotBlank() }
                        ?: findElementsByLocalName(el, "PathGeometry").firstOrNull()?.let(::pathGeometryToSvg)
                        ?: ""
                    val fillColor = parseXpsColor(el.getAttribute("Fill"))
                    val strokeColor = parseXpsColor(el.getAttribute("Stroke"))
                    val strokeWidth = el.getAttribute("StrokeThickness").toFloatOrNull() ?: 1f

                    // Check for ImageBrush inside Path.Fill
                    val imgBrush = findElementsByLocalName(el, "ImageBrush").firstOrNull()
                    if (imgBrush != null) {
                        val imgSrc = imgBrush.getAttribute("ImageSource")
                        val imgPath = resolveZipPath(pageDir, imgSrc)
                        val imgBytes = entries[imgPath]
                            ?: entries.entries.firstOrNull { it.key.equals(imgPath, true) }?.value
                        val viewBox = imgBrush.getAttribute("Viewport")
                            .split(',', ' ')
                            .mapNotNull { it.toFloatOrNull() }
                        if (imgBytes != null && viewBox.size >= 4) {
                            out.add(
                                XpsElement.ImageElement(
                                    x = curX + viewBox[0],
                                    y = curY + viewBox[1],
                                    width = viewBox[2],
                                    height = viewBox[3],
                                    bytes = imgBytes
                                )
                            )
                        }
                    } else if (data.isNotBlank()) {
                        out.add(
                            XpsElement.PathElement(
                                pathData = data,
                                fillColorArgb = fillColor,
                                strokeColorArgb = strokeColor,
                                strokeWidth = strokeWidth,
                                offsetX = curX,
                                offsetY = curY
                            )
                        )
                    }
                }
                "Glyphs" -> {
                    val text = el.getAttribute("UnicodeString")
                    if (text.isNotEmpty()) {
                        val ox = (el.getAttribute("OriginX").toFloatOrNull() ?: 0f) + curX
                        val oy = (el.getAttribute("OriginY").toFloatOrNull() ?: 0f) + curY
                        val emSize = el.getAttribute("FontRenderingEmSize").toFloatOrNull()?.coerceIn(4f, 200f) ?: 14f
                        val fill = parseXpsColor(el.getAttribute("Fill")) ?: 0xFF000000.toInt()
                        val styleSim = el.getAttribute("StyleSimulations")
                        val fontUri = el.getAttribute("FontUri").lowercase()
                        val isBold = styleSim.contains("Bold", true) || fontUri.contains("bold")
                        val isItalic = styleSim.contains("Italic", true) || fontUri.contains("italic")
                        out.add(
                            XpsElement.GlyphsElement(
                                unicodeString = text,
                                originX = ox,
                                originY = oy,
                                fontSize = emSize,
                                fillColorArgb = fill,
                                isBold = isBold,
                                isItalic = isItalic,
                                fontFamily = DocFontFamily.DEFAULT
                            )
                        )
                    }
                }
            }
        }
    }

    private fun parseRenderTransformOffset(attr: String): Pair<Float, Float> {
        if (attr.isBlank()) return 0f to 0f
        val nums = attr.split(',', ' ').mapNotNull { it.trim().toFloatOrNull() }
        return if (nums.size >= 6) nums[4] to nums[5] else 0f to 0f
    }

    private fun pathGeometryToSvg(pg: Element): String {
        val sb = StringBuilder()
        for (fig in findElementsByLocalName(pg, "PathFigure")) {
            val start = fig.getAttribute("StartPoint").replace(',', ' ')
            if (start.isNotBlank()) sb.append("M ").append(start).append(' ')
            val children = fig.childNodes
            for (i in 0 until children.length) {
                val seg = children.item(i) as? Element ?: continue
                when (seg.localName ?: seg.nodeName.substringAfter(':')) {
                    "PolyLineSegment" -> {
                        seg.getAttribute("Points").trim().split(' ').forEach { pt ->
                            sb.append("L ").append(pt.replace(',', ' ')).append(' ')
                        }
                    }
                    "PolyBezierSegment" -> {
                        val pts = seg.getAttribute("Points").trim().split(' ')
                        var j = 0
                        while (j + 2 < pts.size) {
                            sb.append("C ")
                                .append(pts[j].replace(',', ' ')).append(' ')
                                .append(pts[j + 1].replace(',', ' ')).append(' ')
                                .append(pts[j + 2].replace(',', ' ')).append(' ')
                            j += 3
                        }
                    }
                }
            }
            if (fig.getAttribute("IsClosed").equals("true", true)) {
                sb.append("Z ")
            }
        }
        return sb.toString().trim()
    }

    private fun parseXpsColor(raw: String): Int? {
        val v = raw.trim()
        if (!v.startsWith("#")) return null
        val hex = v.substring(1)
        return when (hex.length) {
            6 -> runCatching { (0xFF shl 24) or hex.toInt(16) }.getOrNull()
            8 -> runCatching { hex.toLong(16).toInt() }.getOrNull()
            else -> null
        }
    }

    private fun inlineHtmlAssets(
        html: String,
        chapterDir: String,
        entries: Map<String, ByteArray>,
        fallbackCss: String
    ): String {
        var processed = html.replace(
            Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)),
            ""
        )

        // Inline <img src="..."> as base64 data URIs
        val imgRegex = Regex("(<img[^>]*src\\s*=\\s*[\"'])([^\"']+)([\"'][^>]*>)", RegexOption.IGNORE_CASE)
        processed = imgRegex.replace(processed) { match ->
            val prefix = match.groupValues[1]
            val src = match.groupValues[2]
            val suffix = match.groupValues[3]
            if (src.startsWith("data:", true) || src.startsWith("http", true)) {
                match.value
            } else {
                val resolved = resolveZipPath(chapterDir, src)
                val imgBytes = entries[resolved]
                    ?: entries.entries.firstOrNull { it.key.equals(resolved, true) }?.value
                if (imgBytes != null) {
                    val mime = when {
                        resolved.endsWith(".png", true) -> "image/png"
                        resolved.endsWith(".gif", true) -> "image/gif"
                        resolved.endsWith(".svg", true) -> "image/svg+xml"
                        resolved.endsWith(".webp", true) -> "image/webp"
                        else -> "image/jpeg"
                    }
                    val b64 = java.util.Base64.getEncoder().encodeToString(imgBytes)
                    "$prefix" + "data:$mime;base64,$b64" + suffix
                } else {
                    match.value
                }
            }
        }

        val injectedStyle = """
            <style>
                html, body {
                    background-color: #FFFFFF !important;
                    color: #1A1C20 !important;
                    margin: 0;
                    padding: 16px 20px 32px 20px;
                    line-height: 1.65;
                    font-size: 16px;
                    word-wrap: break-word;
                }
                img { max-width: 100%; height: auto; }
                table { border-collapse: collapse; max-width: 100%; }
                td, th { border: 1px solid #CBD5E1; padding: 6px 8px; }
                $fallbackCss
            </style>
        """.trimIndent()

        return if (processed.contains("</head>", ignoreCase = true)) {
            processed.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$injectedStyle</head>")
        } else {
            "<html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"/>$injectedStyle</head><body>$processed</body></html>"
        }
    }

    private fun extractPlainBlocksFromHtml(html: String): List<WordBlock> {
        val bodyOnly = html
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<(p|div|h[1-6]|li|tr|br)[^>]*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")

        return bodyOnly.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line -> WordBlock.Paragraph(spans = listOf(RichTextSpan(line))) }
    }

    private fun resolveZipPath(baseDir: String, target: String): String {
        val clean = target.trimStart('/')
        if (target.startsWith("/")) return clean
        val combined = if (baseDir.isEmpty()) clean else "$baseDir/$clean"
        val stack = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        return stack.joinToString("/")
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var totalRead = 0
        try {
            ZipInputStream(inputStream).use { zis ->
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
                            if (entryRead > MAX_ENTRY_BYTES || totalRead > MAX_TOTAL_BYTES) break
                            out.write(buffer, 0, len)
                            len = zis.read(buffer)
                        }
                        result[name] = out.toByteArray()
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            throw CorruptedDocumentException("Unable to unpack archive.", e)
        }
        if (result.isEmpty()) {
            throw CorruptedDocumentException("Archive is empty or corrupted.")
        }
        return result
    }

    private fun parseXml(bytes: ByteArray): Document {
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            throw CorruptedDocumentException("Malformed XML inside document.", e)
        }
    }

    private fun findElementsByLocalName(root: Element, localName: String): List<Element> {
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
}
