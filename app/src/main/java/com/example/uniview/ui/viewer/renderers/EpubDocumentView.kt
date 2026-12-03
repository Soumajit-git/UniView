package com.example.uniview.ui.viewer.renderers

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.uniview.model.RenderedDocument
import com.example.uniview.ui.components.GlassSurface

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun EpubDocumentViewImpl(
    document: RenderedDocument.Epub,
    widthSizeClass: WindowWidthSizeClass,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (document.chapters.isEmpty()) {
        EmptyRenderedDocumentMessage("This EPUB has no readable chapters.", modifier.padding(contentPadding))
        return
    }

    var chapterIndex by rememberSaveable { mutableIntStateOf(0) }
    val safeIndex = chapterIndex.coerceIn(0, document.chapters.lastIndex)
    val chapter = document.chapters[safeIndex]
    val maxPaneWidth = if (widthSizeClass == WindowWidthSizeClass.Compact) Dp.Unspecified else 900.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val widthMod = if (maxPaneWidth != Dp.Unspecified) {
                Modifier.widthIn(max = maxPaneWidth).fillMaxSize()
            } else {
                Modifier.fillMaxSize()
            }

            Surface(
                color = PaperBackground,
                modifier = widthMod
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = false
                            setBackgroundColor(android.graphics.Color.WHITE)
                        }
                    },
                    update = { webView ->
                        webView.loadDataWithBaseURL(
                            null,
                            chapter.htmlContent,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Glassmorphic chapter bar
        GlassSurface(
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            elevated = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 6.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { chapterIndex = (safeIndex - 1).coerceAtLeast(0) },
                    enabled = safeIndex > 0
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = "Previous chapter"
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Chapter ${safeIndex + 1} of ${document.chapters.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { chapterIndex = (safeIndex + 1).coerceAtMost(document.chapters.lastIndex) },
                    enabled = safeIndex < document.chapters.lastIndex
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Next chapter"
                    )
                }
            }
        }
    }
}
