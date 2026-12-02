package com.example.uniview.parser

import android.content.Context
import android.net.Uri
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.UnsupportedDocumentException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

data class LoadedDocumentResult(
    val document: RenderedDocument,
    val pdfSession: PdfSessionManager? = null
)

object DocumentLoader {

    suspend fun load(
        context: Context,
        uri: Uri,
        format: DocumentFormat
    ): LoadedDocumentResult = withContext(Dispatchers.IO) {
        if (format == DocumentFormat.PDF) {
            val session = PdfSessionManager.open(context, uri)
            return@withContext LoadedDocumentResult(
                document = RenderedDocument.Pdf(pageCount = session.pageCount),
                pdfSession = session
            )
        }

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw FileNotFoundException("Unable to open document stream.")

        inputStream.use { stream ->
            val rendered = when (format) {
                DocumentFormat.CSV -> CsvParser.parse(stream, delimiter = ',')
                DocumentFormat.TSV -> CsvParser.parse(stream, delimiter = '\t')
                DocumentFormat.DOCX, DocumentFormat.DOTX -> OoxmlParsers.parseDocx(stream)
                DocumentFormat.XLSX, DocumentFormat.XLSM -> OoxmlParsers.parseXlsx(stream)
                DocumentFormat.PPTX, DocumentFormat.PPSX -> OoxmlParsers.parsePptx(stream)
                DocumentFormat.DOC -> LegacyOfficeParsers.parseDoc(stream)
                DocumentFormat.XLS -> LegacyOfficeParsers.parseXls(stream)
                DocumentFormat.PPT -> LegacyOfficeParsers.parsePpt(stream)
                DocumentFormat.ODT -> OpenDocumentParsers.parseOdt(stream)
                DocumentFormat.ODS -> OpenDocumentParsers.parseOds(stream)
                DocumentFormat.ODP -> OpenDocumentParsers.parseOdp(stream)
                DocumentFormat.RTF -> PlainTextAndMarkdownParsers.parseRtf(stream)
                DocumentFormat.MD -> PlainTextAndMarkdownParsers.parseMarkdown(stream)
                DocumentFormat.TXT -> PlainTextAndMarkdownParsers.parsePlainText(stream, PlainTextKind.PLAIN)
                DocumentFormat.LOG -> PlainTextAndMarkdownParsers.parsePlainText(stream, PlainTextKind.LOG)
                DocumentFormat.JSON -> PlainTextAndMarkdownParsers.parsePlainText(stream, PlainTextKind.JSON)
                DocumentFormat.XML -> PlainTextAndMarkdownParsers.parsePlainText(stream, PlainTextKind.XML)
                DocumentFormat.YAML, DocumentFormat.YML ->
                    PlainTextAndMarkdownParsers.parsePlainText(stream, PlainTextKind.YAML)
                DocumentFormat.EPUB -> EpubAndXpsParsers.parseEpub(stream)
                DocumentFormat.XPS, DocumentFormat.OXPS -> EpubAndXpsParsers.parseXps(stream)
                DocumentFormat.PDF -> throw UnsupportedDocumentException()
            }
            LoadedDocumentResult(document = rendered, pdfSession = null)
        }
    }
}
