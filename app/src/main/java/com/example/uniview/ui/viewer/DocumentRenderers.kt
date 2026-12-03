package com.example.uniview.ui.viewer

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.uniview.model.RenderedDocument
import com.example.uniview.parser.PdfSessionManager
import com.example.uniview.ui.viewer.renderers.CsvDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.EpubDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.PdfDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.PlainTextDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.PresentationDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.SpreadsheetDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.WordDocumentViewImpl
import com.example.uniview.ui.viewer.renderers.XpsDocumentViewImpl

@Composable
fun PdfDocumentView(
    pageCount: Int,
    pdfSession: PdfSessionManager,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    PdfDocumentViewImpl(
        pageCount = pageCount,
        pdfSession = pdfSession,
        widthSizeClass = widthSizeClass,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun WordDocumentView(
    document: RenderedDocument.Word,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    WordDocumentViewImpl(
        document = document,
        widthSizeClass = widthSizeClass,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun CsvDocumentView(
    document: RenderedDocument.Csv,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    CsvDocumentViewImpl(
        document = document,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun SpreadsheetDocumentView(
    document: RenderedDocument.Spreadsheet,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    SpreadsheetDocumentViewImpl(
        document = document,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun PresentationDocumentView(
    document: RenderedDocument.Presentation,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    PresentationDocumentViewImpl(
        document = document,
        widthSizeClass = widthSizeClass,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun PlainTextDocumentView(
    document: RenderedDocument.PlainText,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    PlainTextDocumentViewImpl(
        document = document,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun EpubDocumentView(
    document: RenderedDocument.Epub,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    EpubDocumentViewImpl(
        document = document,
        widthSizeClass = widthSizeClass,
        contentPadding = contentPadding,
        modifier = modifier
    )
}

@Composable
fun XpsDocumentView(
    document: RenderedDocument.Xps,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    XpsDocumentViewImpl(
        document = document,
        widthSizeClass = widthSizeClass,
        contentPadding = contentPadding,
        modifier = modifier
    )
}
