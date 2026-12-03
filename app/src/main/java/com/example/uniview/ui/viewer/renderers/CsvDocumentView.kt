package com.example.uniview.ui.viewer.renderers

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.uniview.model.RenderedDocument

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CsvDocumentViewImpl(
    document: RenderedDocument.Csv,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.headers.isEmpty() && document.rows.isEmpty()) {
        EmptyRenderedDocumentMessage("This delimited file is empty.", modifier.padding(contentPadding))
        return
    }

    val colWidths = remember(document) {
        computeColumnWidths(
            columnCount = document.columnCount,
            headers = document.headers,
            sampleRows = document.rows.take(40)
        )
    }

    val horizontalScroll = rememberScrollState()
    val listState = rememberLazyListState()

    ZoomableDocumentViewport(modifier = modifier.background(PaperBackground)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding())
                .horizontalScroll(horizontalScroll),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 24.dp)
        ) {
            if (document.headers.isNotEmpty()) {
                stickyHeader(key = "csv_header") {
                    Column(modifier = Modifier.background(PaperHeaderBg)) {
                        Row {
                            Box(
                                modifier = Modifier
                                    .width(52.dp)
                                    .border(0.5.dp, PaperGridBorder)
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                Text(
                                    text = "#",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PaperMutedInk
                                )
                            }
                            document.headers.forEachIndexed { idx, header ->
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[idx])
                                        .border(0.5.dp, PaperGridBorder)
                                        .padding(horizontal = 10.dp, vertical = 12.dp)
                                ) {
                                    Text(
                                        text = header.ifBlank { "Column ${idx + 1}" },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = PaperInk,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        HorizontalDivider(thickness = 1.dp, color = PaperGridBorder)
                    }
                }
            }

            itemsIndexed(document.rows) { rowIdx, row ->
                val rowBg = if (rowIdx % 2 == 0) PaperBackground else PaperAltRow
                Row(modifier = Modifier.background(rowBg)) {
                    Box(
                        modifier = Modifier
                            .width(52.dp)
                            .background(PaperHeaderBg)
                            .border(0.25.dp, PaperGridBorder)
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Text(
                            text = "${rowIdx + 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = PaperMutedInk
                        )
                    }
                    for (cIdx in 0 until document.columnCount) {
                        val cellValue = row.getOrElse(cIdx) { "" }
                        Box(
                            modifier = Modifier
                                .width(colWidths[cIdx])
                                .border(0.25.dp, PaperGridBorder)
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = cellValue,
                                style = MaterialTheme.typography.bodyMedium,
                                color = PaperInk
                            )
                        }
                    }
                }
            }
        }
    }
}
