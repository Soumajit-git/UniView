package com.example.uniview.model

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

enum class BadgeCategory {
    PDF,
    WORD,
    SPREADSHEET,
    PRESENTATION,
    TEXT,
    EBOOK
}

enum class DocumentFormat(
    val extension: String,
    val badgeLabel: String,
    val displayTypeName: String,
    val primaryMimeType: String,
    val mimeTypes: List<String>,
    val category: BadgeCategory
) {
    // Books & Archival
    PDF(
        extension = "pdf",
        badgeLabel = "PDF",
        displayTypeName = "PDF Document",
        primaryMimeType = "application/pdf",
        mimeTypes = listOf("application/pdf"),
        category = BadgeCategory.PDF
    ),
    EPUB(
        extension = "epub",
        badgeLabel = "EPUB",
        displayTypeName = "EPUB eBook",
        primaryMimeType = "application/epub+zip",
        mimeTypes = listOf("application/epub+zip"),
        category = BadgeCategory.EBOOK
    ),
    XPS(
        extension = "xps",
        badgeLabel = "XPS",
        displayTypeName = "XPS Fixed Document",
        primaryMimeType = "application/vnd.ms-xpsdocument",
        mimeTypes = listOf("application/vnd.ms-xpsdocument"),
        category = BadgeCategory.EBOOK
    ),
    OXPS(
        extension = "oxps",
        badgeLabel = "OXPS",
        displayTypeName = "OpenXPS Document",
        primaryMimeType = "application/oxps",
        mimeTypes = listOf("application/oxps"),
        category = BadgeCategory.EBOOK
    ),

    // Word & Rich Text / OpenDocument Text
    DOC(
        extension = "doc",
        badgeLabel = "DOC",
        displayTypeName = "Microsoft Word 97-2003",
        primaryMimeType = "application/msword",
        mimeTypes = listOf("application/msword"),
        category = BadgeCategory.WORD
    ),
    DOT(
        extension = "dot",
        badgeLabel = "DOT",
        displayTypeName = "Microsoft Word 97-2003 Template",
        primaryMimeType = "application/msword",
        mimeTypes = listOf("application/msword-template"),
        category = BadgeCategory.WORD
    ),
    DOCX(
        extension = "docx",
        badgeLabel = "DOCX",
        displayTypeName = "Microsoft Word Document",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        category = BadgeCategory.WORD
    ),
    DOCM(
        extension = "docm",
        badgeLabel = "DOCM",
        displayTypeName = "Word Macro-Enabled Document",
        primaryMimeType = "application/vnd.ms-word.document.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-word.document.macroEnabled.12",
            "application/vnd.ms-word.document.macroenabled.12"
        ),
        category = BadgeCategory.WORD
    ),
    DOTX(
        extension = "dotx",
        badgeLabel = "DOTX",
        displayTypeName = "Microsoft Word Template",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.template"),
        category = BadgeCategory.WORD
    ),
    DOTM(
        extension = "dotm",
        badgeLabel = "DOTM",
        displayTypeName = "Word Macro-Enabled Template",
        primaryMimeType = "application/vnd.ms-word.template.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-word.template.macroEnabled.12",
            "application/vnd.ms-word.template.macroenabled.12"
        ),
        category = BadgeCategory.WORD
    ),
    ODT(
        extension = "odt",
        badgeLabel = "ODT",
        displayTypeName = "OpenDocument Text",
        primaryMimeType = "application/vnd.oasis.opendocument.text",
        mimeTypes = listOf("application/vnd.oasis.opendocument.text"),
        category = BadgeCategory.WORD
    ),
    OTT(
        extension = "ott",
        badgeLabel = "OTT",
        displayTypeName = "OpenDocument Text Template",
        primaryMimeType = "application/vnd.oasis.opendocument.text-template",
        mimeTypes = listOf("application/vnd.oasis.opendocument.text-template"),
        category = BadgeCategory.WORD
    ),
    RTF(
        extension = "rtf",
        badgeLabel = "RTF",
        displayTypeName = "Rich Text Format",
        primaryMimeType = "application/rtf",
        mimeTypes = listOf("application/rtf", "text/rtf"),
        category = BadgeCategory.WORD
    ),

    // Spreadsheets & Delimited Data
    XLS(
        extension = "xls",
        badgeLabel = "XLS",
        displayTypeName = "Microsoft Excel 97-2003",
        primaryMimeType = "application/vnd.ms-excel",
        mimeTypes = listOf("application/vnd.ms-excel"),
        category = BadgeCategory.SPREADSHEET
    ),
    XLT(
        extension = "xlt",
        badgeLabel = "XLT",
        displayTypeName = "Microsoft Excel 97-2003 Template",
        primaryMimeType = "application/vnd.ms-excel",
        mimeTypes = listOf("application/vnd.ms-excel-template"),
        category = BadgeCategory.SPREADSHEET
    ),
    XLSX(
        extension = "xlsx",
        badgeLabel = "XLSX",
        displayTypeName = "Microsoft Excel Spreadsheet",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        category = BadgeCategory.SPREADSHEET
    ),
    XLSM(
        extension = "xlsm",
        badgeLabel = "XLSM",
        displayTypeName = "Excel Macro-Enabled Sheet",
        primaryMimeType = "application/vnd.ms-excel.sheet.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-excel.sheet.macroEnabled.12",
            "application/vnd.ms-excel.sheet.macroenabled.12"
        ),
        category = BadgeCategory.SPREADSHEET
    ),
    XLTX(
        extension = "xltx",
        badgeLabel = "XLTX",
        displayTypeName = "Microsoft Excel Template",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.template"),
        category = BadgeCategory.SPREADSHEET
    ),
    XLTM(
        extension = "xltm",
        badgeLabel = "XLTM",
        displayTypeName = "Excel Macro-Enabled Template",
        primaryMimeType = "application/vnd.ms-excel.template.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-excel.template.macroEnabled.12",
            "application/vnd.ms-excel.template.macroenabled.12"
        ),
        category = BadgeCategory.SPREADSHEET
    ),
    ODS(
        extension = "ods",
        badgeLabel = "ODS",
        displayTypeName = "OpenDocument Spreadsheet",
        primaryMimeType = "application/vnd.oasis.opendocument.spreadsheet",
        mimeTypes = listOf("application/vnd.oasis.opendocument.spreadsheet"),
        category = BadgeCategory.SPREADSHEET
    ),
    OTS(
        extension = "ots",
        badgeLabel = "OTS",
        displayTypeName = "OpenDocument Spreadsheet Template",
        primaryMimeType = "application/vnd.oasis.opendocument.spreadsheet-template",
        mimeTypes = listOf("application/vnd.oasis.opendocument.spreadsheet-template"),
        category = BadgeCategory.SPREADSHEET
    ),
    CSV(
        extension = "csv",
        badgeLabel = "CSV",
        displayTypeName = "Comma-Separated Values",
        primaryMimeType = "text/csv",
        mimeTypes = listOf("text/csv", "text/comma-separated-values"),
        category = BadgeCategory.SPREADSHEET
    ),
    TSV(
        extension = "tsv",
        badgeLabel = "TSV",
        displayTypeName = "Tab-Separated Values",
        primaryMimeType = "text/tab-separated-values",
        mimeTypes = listOf("text/tab-separated-values"),
        category = BadgeCategory.SPREADSHEET
    ),

    // Presentations
    PPT(
        extension = "ppt",
        badgeLabel = "PPT",
        displayTypeName = "Microsoft PowerPoint 97-2003",
        primaryMimeType = "application/vnd.ms-powerpoint",
        mimeTypes = listOf("application/vnd.ms-powerpoint"),
        category = BadgeCategory.PRESENTATION
    ),
    POT(
        extension = "pot",
        badgeLabel = "POT",
        displayTypeName = "Microsoft PowerPoint 97-2003 Template",
        primaryMimeType = "application/vnd.ms-powerpoint",
        mimeTypes = listOf("application/vnd.ms-powerpoint-template"),
        category = BadgeCategory.PRESENTATION
    ),
    PPTX(
        extension = "pptx",
        badgeLabel = "PPTX",
        displayTypeName = "Microsoft PowerPoint Presentation",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
        category = BadgeCategory.PRESENTATION
    ),
    PPTM(
        extension = "pptm",
        badgeLabel = "PPTM",
        displayTypeName = "PowerPoint Macro-Enabled Presentation",
        primaryMimeType = "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
            "application/vnd.ms-powerpoint.presentation.macroenabled.12"
        ),
        category = BadgeCategory.PRESENTATION
    ),
    PPSX(
        extension = "ppsx",
        badgeLabel = "PPSX",
        displayTypeName = "PowerPoint Slide Show",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.presentationml.slideshow"),
        category = BadgeCategory.PRESENTATION
    ),
    PPSM(
        extension = "ppsm",
        badgeLabel = "PPSM",
        displayTypeName = "PowerPoint Macro-Enabled Show",
        primaryMimeType = "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
            "application/vnd.ms-powerpoint.slideshow.macroenabled.12"
        ),
        category = BadgeCategory.PRESENTATION
    ),
    POTX(
        extension = "potx",
        badgeLabel = "POTX",
        displayTypeName = "Microsoft PowerPoint Template",
        primaryMimeType = "application/vnd.openxmlformats-officedocument.presentationml.template",
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.presentationml.template"),
        category = BadgeCategory.PRESENTATION
    ),
    POTM(
        extension = "potm",
        badgeLabel = "POTM",
        displayTypeName = "PowerPoint Macro-Enabled Template",
        primaryMimeType = "application/vnd.ms-powerpoint.template.macroEnabled.12",
        mimeTypes = listOf(
            "application/vnd.ms-powerpoint.template.macroEnabled.12",
            "application/vnd.ms-powerpoint.template.macroenabled.12"
        ),
        category = BadgeCategory.PRESENTATION
    ),
    ODP(
        extension = "odp",
        badgeLabel = "ODP",
        displayTypeName = "OpenDocument Presentation",
        primaryMimeType = "application/vnd.oasis.opendocument.presentation",
        mimeTypes = listOf("application/vnd.oasis.opendocument.presentation"),
        category = BadgeCategory.PRESENTATION
    ),
    OTP(
        extension = "otp",
        badgeLabel = "OTP",
        displayTypeName = "OpenDocument Presentation Template",
        primaryMimeType = "application/vnd.oasis.opendocument.presentation-template",
        mimeTypes = listOf("application/vnd.oasis.opendocument.presentation-template"),
        category = BadgeCategory.PRESENTATION
    ),

    // Plain Text & Structured Text
    TXT(
        extension = "txt",
        badgeLabel = "TXT",
        displayTypeName = "Plain Text File",
        primaryMimeType = "text/plain",
        mimeTypes = listOf("text/plain"),
        category = BadgeCategory.TEXT
    ),
    MD(
        extension = "md",
        badgeLabel = "MD",
        displayTypeName = "Markdown Document",
        primaryMimeType = "text/markdown",
        mimeTypes = listOf("text/markdown", "text/x-markdown"),
        category = BadgeCategory.TEXT
    ),
    LOG(
        extension = "log",
        badgeLabel = "LOG",
        displayTypeName = "Log File",
        primaryMimeType = "text/plain",
        mimeTypes = listOf("text/x-log"),
        category = BadgeCategory.TEXT
    ),
    JSON(
        extension = "json",
        badgeLabel = "JSON",
        displayTypeName = "JSON Data File",
        primaryMimeType = "application/json",
        mimeTypes = listOf("application/json", "text/json"),
        category = BadgeCategory.TEXT
    ),
    XML(
        extension = "xml",
        badgeLabel = "XML",
        displayTypeName = "XML Document",
        primaryMimeType = "application/xml",
        mimeTypes = listOf("application/xml", "text/xml"),
        category = BadgeCategory.TEXT
    ),
    YAML(
        extension = "yaml",
        badgeLabel = "YAML",
        displayTypeName = "YAML Configuration",
        primaryMimeType = "application/yaml",
        mimeTypes = listOf("application/yaml", "text/yaml", "text/x-yaml", "application/x-yaml"),
        category = BadgeCategory.TEXT
    ),
    YML(
        extension = "yml",
        badgeLabel = "YML",
        displayTypeName = "YAML Configuration",
        primaryMimeType = "application/yaml",
        mimeTypes = listOf("application/yaml", "text/yaml", "text/x-yaml", "application/x-yaml"),
        category = BadgeCategory.TEXT
    );

    companion object {
        val SUPPORTED_MIME_TYPES: Array<String> = arrayOf(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-word.document.macroEnabled.12",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/vnd.ms-word.template.macroEnabled.12",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.ms-powerpoint.slideshow.macroEnabled.12",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
            "application/vnd.ms-powerpoint.template.macroEnabled.12",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel.sheet.macroEnabled.12",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.ms-excel.template.macroEnabled.12",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.text-template",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.spreadsheet-template",
            "application/vnd.oasis.opendocument.presentation",
            "application/vnd.oasis.opendocument.presentation-template",
            "application/epub+zip",
            "application/vnd.ms-xpsdocument",
            "application/oxps",
            "application/rtf",
            "text/rtf",
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
            "text/plain",
            "text/markdown",
            "text/x-markdown",
            "application/json",
            "application/xml",
            "text/xml",
            "application/yaml",
            "text/yaml",
            "text/x-yaml",
            "application/x-yaml",
            "application/octet-stream"
        )

        private val GENERIC_MIME_TYPES = setOf(
            "application/octet-stream",
            "binary/octet-stream",
            "application/zip",
            "application/x-zip-compressed"
        )

        fun isGenericMimeType(mimeType: String?): Boolean {
            val normalized = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return true
            return normalized.isBlank() || normalized in GENERIC_MIME_TYPES
        }

        fun fromExtension(ext: String?): DocumentFormat? {
            val normalized = ext?.trim()?.trimStart('.')?.lowercase() ?: return null
            return entries.firstOrNull { it.extension == normalized }
        }

        fun fromMimeType(mimeType: String?): DocumentFormat? {
            val normalized = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return null
            if (normalized in GENERIC_MIME_TYPES) return null
            return entries.firstOrNull { format ->
                format.mimeTypes.any { it.equals(normalized, ignoreCase = true) }
            }
        }

        fun resolve(mimeType: String?, fileName: String?): DocumentFormat? {
            val ext = fileName?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() && it != fileName }
            val byExt = fromExtension(ext)
            val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase()

            // When MIME type is generic (e.g. text/plain for .log/.md/.csv/.yaml or octet-stream from WhatsApp/Telegram),
            // trust the file extension first!
            if (byExt != null && (normalizedMime == null || normalizedMime in GENERIC_MIME_TYPES || normalizedMime == "text/plain")) {
                return byExt
            }
            return fromMimeType(mimeType) ?: byExt
        }

        /**
         * Resolves format from MIME type and filename, falling back to magic-byte & container
         * inspection when extension is missing or MIME is generic (e.g. WhatsApp/Telegram/Downloads).
         */
        fun sniffFromStream(
            mimeType: String?,
            fileName: String?,
            inputStream: InputStream
        ): DocumentFormat? {
            resolve(mimeType, fileName)?.let { return it }

            val bytes = runCatching {
                val buf = ByteArray(1024 * 256)
                var total = 0
                while (total < buf.size) {
                    val read = inputStream.read(buf, total, buf.size - total)
                    if (read <= 0) break
                    total += read
                }
                buf.copyOf(total)
            }.getOrNull() ?: return null

            return detectFromBytes(bytes)
        }

        fun detectFromBytes(bytes: ByteArray): DocumentFormat? {
            if (bytes.isEmpty()) return null

            // %PDF-
            if (bytes.size >= 5 &&
                bytes[0] == 0x25.toByte() &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x44.toByte() &&
                bytes[3] == 0x46.toByte() &&
                bytes[4] == 0x2D.toByte()
            ) {
                return PDF
            }

            // {\rtf
            val headerAscii = String(bytes.copyOfRange(0, minOf(bytes.size, 64)), StandardCharsets.ISO_8859_1)
            if (headerAscii.trimStart().startsWith("{\\rtf")) {
                return RTF
            }

            // ZIP container (OOXML, ODF, EPUB, XPS)
            if (bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte())
            ) {
                detectFromZipBytes(bytes)?.let { return it }
            }

            // OLE2 Compound Binary (.doc / .xls / .ppt)
            if (bytes.size >= 8 &&
                bytes[0] == 0xD0.toByte() &&
                bytes[1] == 0xCF.toByte() &&
                bytes[2] == 0x11.toByte() &&
                bytes[3] == 0xE0.toByte()
            ) {
                val probe = String(bytes.copyOfRange(0, minOf(bytes.size, 32768)), StandardCharsets.ISO_8859_1)
                return when {
                    probe.contains("WordDocument") || probe.contains("W\u0000o\u0000r\u0000d\u0000D\u0000o\u0000c\u0000u\u0000m\u0000e\u0000n\u0000t") -> DOC
                    probe.contains("Workbook") || probe.contains("W\u0000o\u0000r\u0000k\u0000b\u0000o\u0000o\u0000k") -> XLS
                    probe.contains("PowerPoint Document") || probe.contains("P\u0000o\u0000w\u0000e\u0000r\u0000P\u0000o\u0000i\u0000n\u0000t") -> PPT
                    else -> null
                }
            }

            // Text-based sniffing when extension is absent
            val textSample = headerAscii.trimStart()
            return when {
                textSample.startsWith("<?xml") -> XML
                textSample.startsWith("{") || textSample.startsWith("[") -> JSON
                else -> null
            }
        }

        private fun detectFromZipBytes(bytes: ByteArray): DocumentFormat? {
            return runCatching {
                var mimetypeText: String? = null
                val entryNames = mutableSetOf<String>()
                ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name.trimStart('/')
                        entryNames.add(name)
                        if (name == "mimetype") {
                            val buf = ByteArray(128)
                            val read = zis.read(buf)
                            if (read > 0) {
                                mimetypeText = String(buf, 0, read, StandardCharsets.UTF_8).trim()
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }

                mimetypeText?.let { mime ->
                    fromMimeType(mime)?.let { return@runCatching it }
                }

                when {
                    entryNames.any { it == "word/document.xml" } -> DOCX
                    entryNames.any { it == "xl/workbook.xml" } -> XLSX
                    entryNames.any { it == "ppt/presentation.xml" } -> PPTX
                    entryNames.any { it == "META-INF/container.xml" } -> EPUB
                    entryNames.any { it.equals("FixedDocumentSequence.fdseq", ignoreCase = true) || it.endsWith(".fpage", ignoreCase = true) } -> XPS
                    else -> null
                }
            }.getOrNull()
        }
    }
}
