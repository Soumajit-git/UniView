package com.example.uniview.ui.viewer.renderers

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.uniview.model.PlainTextKind
import com.example.uniview.model.RenderedDocument

@Composable
internal fun PlainTextDocumentViewImpl(
    document: RenderedDocument.PlainText,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.lines.isEmpty()) {
        EmptyRenderedDocumentMessage("This file is empty.", modifier.padding(contentPadding))
        return
    }

    val listState = rememberLazyListState()
    val horizontalScroll = rememberScrollState()
    val gutterDigits = document.lines.size.toString().length.coerceAtLeast(3)
    val gutterWidth = (gutterDigits * 9 + 18).dp

    ZoomableDocumentViewport(
        modifier = modifier.background(PaperBackground)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding())
                .horizontalScroll(horizontalScroll),
            contentPadding = PaddingValues(
                top = 12.dp,
                bottom = contentPadding.calculateBottomPadding() + 28.dp
            )
        ) {
            itemsIndexed(document.lines) { idx, line ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        ),
                        color = PaperMutedInk,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .width(gutterWidth)
                            .padding(end = 12.dp)
                    )
                    Text(
                        text = highlightStructuredLine(line, document.kind),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = PaperInk,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private fun highlightStructuredLine(line: String, kind: PlainTextKind): AnnotatedString {
    if (kind == PlainTextKind.PLAIN || line.isBlank() || line.length > 16_384) {
        return AnnotatedString(line)
    }
    return buildAnnotatedString {
        append(line)
        when (kind) {
            PlainTextKind.JSON -> {
                Regex("\"([^\"\\\\]|\\\\.)*\"\\s*:").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.Medium), m.range.first, m.range.last)
                }
                Regex(":\\s*(\"([^\"\\\\]|\\\\.)*\")").findAll(line).forEach { m ->
                    val g = m.groups[1] ?: return@forEach
                    addStyle(SpanStyle(color = Color(0xFF047857)), g.range.first, g.range.last + 1)
                }
                Regex("\\b(true|false|null)\\b").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF7C3AED), fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
            }
            PlainTextKind.XML -> {
                Regex("</?[\\w:-]+").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
                Regex("\"[^\"]*\"").findAll(line).forEach { m ->
                    addStyle(SpanStyle(color = Color(0xFF047857)), m.range.first, m.range.last + 1)
                }
            }
            PlainTextKind.YAML -> {
                val trimmed = line.trimStart()
                if (trimmed.startsWith("#")) {
                    addStyle(SpanStyle(color = PaperMutedInk, fontStyle = FontStyle.Italic), 0, line.length)
                } else {
                    Regex("^\\s*([\\w.-]+)\\s*:").find(line)?.groups?.get(1)?.let { g ->
                        addStyle(SpanStyle(color = Color(0xFF1D4ED8), fontWeight = FontWeight.SemiBold), g.range.first, g.range.last + 1)
                    }
                }
            }
            PlainTextKind.LOG -> {
                when {
                    line.contains("ERROR", true) || line.contains("FATAL", true) || line.contains("Exception") -> {
                        addStyle(SpanStyle(color = Color(0xFFB42318), fontWeight = FontWeight.Medium), 0, line.length)
                    }
                    line.contains("WARN", true) -> {
                        addStyle(SpanStyle(color = Color(0xFFB54708)), 0, line.length)
                    }
                }
            }
            else -> Unit
        }
    }
}
