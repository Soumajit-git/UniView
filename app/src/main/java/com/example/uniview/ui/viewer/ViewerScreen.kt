package com.example.uniview.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.RecentDocument
import com.example.uniview.model.RenderedDocument
import com.example.uniview.ui.components.AmbientGlassBackground
import com.example.uniview.ui.components.FileTypeBadge
import com.example.uniview.ui.components.GlassSurface
import com.example.uniview.ui.components.GlassTopBarContainer
import com.example.uniview.ui.theme.LocalGlassTokens
import com.example.uniview.util.FormatUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    document: RecentDocument,
    uiState: ViewerUiState?,
    widthSizeClass: WindowWidthSizeClass,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onPrint: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDetailsSheet by rememberSaveable { mutableStateOf(false) }
    val readyState = uiState as? ViewerUiState.Ready

    AmbientGlassBackground(modifier = modifier) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            topBar = {
                GlassTopBarContainer {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back"
                                )
                            }
                        },
                        title = {
                            Text(
                                text = document.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = onShare,
                                enabled = readyState != null
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share document"
                                )
                            }
                            IconButton(
                                onClick = { showDetailsSheet = true },
                                enabled = readyState != null
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = "Document details"
                                )
                            }
                            IconButton(
                                onClick = onPrint,
                                enabled = readyState != null
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Print,
                                    contentDescription = "Print or Save as PDF"
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent
                        )
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(innerPadding)
            ) {
                when (uiState) {
                    null, is ViewerUiState.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding),
                            contentAlignment = Alignment.Center
                        ) {
                            GlassSurface(
                                shape = RoundedCornerShape(20.dp),
                                elevated = true
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CircularProgressIndicator()
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Text(
                                        text = "Opening document...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    is ViewerUiState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            GlassSurface(
                                modifier = Modifier
                                    .widthIn(max = 460.dp)
                                    .fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp),
                                elevated = true
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.errorContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }

                                    Text(
                                        text = uiState.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center
                                    )

                                    Text(
                                        text = uiState.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )

                                    Spacer(modifier = Modifier.height(4.dp))

                                    Button(onClick = onBack) {
                                        Text("Back to Recent Files")
                                    }
                                }
                            }
                        }
                    }

                    is ViewerUiState.Ready -> {
                        when (val rendered = uiState.rendered) {
                            is RenderedDocument.Pdf -> {
                                val session = uiState.pdfSession
                                if (session != null) {
                                    PdfDocumentView(
                                        pageCount = rendered.pageCount,
                                        pdfSession = session,
                                        widthSizeClass = widthSizeClass,
                                        contentPadding = innerPadding
                                    )
                                }
                            }

                            is RenderedDocument.Word -> {
                                WordDocumentView(
                                    document = rendered,
                                    widthSizeClass = widthSizeClass,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.Csv -> {
                                CsvDocumentView(
                                    document = rendered,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.Spreadsheet -> {
                                SpreadsheetDocumentView(
                                    document = rendered,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.Presentation -> {
                                PresentationDocumentView(
                                    document = rendered,
                                    widthSizeClass = widthSizeClass,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.PlainText -> {
                                PlainTextDocumentView(
                                    document = rendered,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.Epub -> {
                                EpubDocumentView(
                                    document = rendered,
                                    widthSizeClass = widthSizeClass,
                                    contentPadding = innerPadding
                                )
                            }

                            is RenderedDocument.Xps -> {
                                XpsDocumentView(
                                    document = rendered,
                                    widthSizeClass = widthSizeClass,
                                    contentPadding = innerPadding
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDetailsSheet && readyState != null) {
        DocumentDetailsBottomSheet(
            details = readyState.details,
            onDismiss = { showDetailsSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentDetailsBottomSheet(
    details: DocumentDetails,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalGlassTokens.current
    val sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
        alpha = if (tokens.isDark) 0.95f else 0.97f
    )
    val sheetCardColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
        alpha = if (tokens.isDark) 0.92f else 0.95f
    )
    val scrimColor = Color.Black.copy(alpha = if (tokens.isDark) 0.58f else 0.42f)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetContainerColor,
        scrimColor = scrimColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                FileTypeBadge(
                    format = details.format,
                    extensionFallback = details.format.extension
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Document Details",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = details.format.displayTypeName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = sheetCardColor,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DetailRow(label = "File Name", value = details.displayName)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    DetailRow(
                        label = "Type & Extension",
                        value = ".${details.format.extension}  (${details.mimeType})"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    DetailRow(
                        label = "File Size",
                        value = FormatUtils.formatFileSizeDetailed(details.sizeBytes)
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    DetailRow(label = "Location", value = details.displayPath)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    DetailRow(
                        label = "Last Modified",
                        value = FormatUtils.formatFullDateTime(details.lastModifiedMillis)
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    DetailRow(
                        label = "Last Opened in UniView",
                        value = FormatUtils.formatFullDateTime(details.lastOpenedMillis)
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
