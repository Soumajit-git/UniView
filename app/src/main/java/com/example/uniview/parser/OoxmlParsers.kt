package com.example.uniview.parser

import com.example.uniview.model.RenderedDocument
import com.example.uniview.parser.ooxml.DocxParser
import com.example.uniview.parser.ooxml.PptxParser
import com.example.uniview.parser.ooxml.XlsxParser
import java.io.InputStream

object OoxmlParsers {

    fun parseDocx(inputStream: InputStream): RenderedDocument.Word = DocxParser.parse(inputStream)

    fun parseXlsx(inputStream: InputStream): RenderedDocument.Spreadsheet = XlsxParser.parse(inputStream)

    fun parsePptx(inputStream: InputStream): RenderedDocument.Presentation = PptxParser.parse(inputStream)
}
