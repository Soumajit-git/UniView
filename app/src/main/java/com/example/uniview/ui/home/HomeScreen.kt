package com.example.uniview.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.uniview.R
import com.example.uniview.model.RecentDocument
import com.example.uniview.ui.components.AmbientGlassBackground
import com.example.uniview.ui.components.FileTypeBadge
import com.example.uniview.ui.components.GlassSurface
import com.example.uniview.ui.components.GlassTopBarContainer
import com.example.uniview.ui.components.glassBorderStroke
import com.example.uniview.ui.components.glassContainerColor
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.util.FormatUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recentDocuments: List<RecentDocument>,
    isValidating: Boolean,
    widthSizeClass: WindowWidthSizeClass,
    snackbarHostState: SnackbarHostState,
    onPickDocument: () -> Unit,
    onDocumentClick: (RecentDocument) -> Unit,
    onRemoveDocument: (RecentDocument) -> Unit,
    modifier: Modifier = Modifier,
    unavailableUris: Set<String> = emptySet(),
    onClearUnavailable: () -> Unit = {},
    onClearAll: () -> Unit = {}
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var topMenuExpanded by remember { mutableStateOf(false) }

    AmbientGlassBackground(modifier = modifier) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                GlassTopBarContainer {
                    CenterAlignedTopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        actions = {
                            if (recentDocuments.isNotEmpty()) {
                                Box {
                                    IconButton(onClick = { topMenuExpanded = true }) {
                                        Icon(
                                            imageVector = Icons.Rounded.MoreVert,
                                            contentDescription = "Recent files options",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = topMenuExpanded,
                                        onDismissRequest = { topMenuExpanded = false }
                                    ) {
                                        if (unavailableUris.isNotEmpty()) {
                                            DropdownMenuItem(
                                                text = { Text("Clear unavailable (${unavailableUris.size})") },
                                                onClick = {
                                                    topMenuExpanded = false
                                                    onClearUnavailable()
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text("Clear all recent") },
                                            onClick = {
                                                topMenuExpanded = false
                                                onClearAll()
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent
                        ),
                        scrollBehavior = scrollBehavior
                    )
                }
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = onPickDocument,
                    shape = RoundedCornerShape(18.dp),
                    containerColor = glassContainerColor(
                        elevated = true,
                        baseColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 2.dp,
                        pressedElevation = 4.dp
                    ),
                    modifier = Modifier.border(
                        border = glassBorderStroke(),
                        shape = RoundedCornerShape(18.dp)
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Open document"
                    )
                }
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(innerPadding)
            ) {
                if (recentDocuments.isEmpty()) {
                    EmptyRecentState(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                } else {
                    val baseBottomPadding = innerPadding.calculateBottomPadding() + 88.dp
                    val baseTopPadding = innerPadding.calculateTopPadding() + 12.dp

                    when (widthSizeClass) {
                        WindowWidthSizeClass.Compact -> {
                            val listState = rememberLazyListState()
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = baseTopPadding,
                                    bottom = baseBottomPadding
                                ),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                item(key = "section_header") {
                                    RecentFilesSectionHeader(
                                        count = recentDocuments.size,
                                        unavailableCount = recentDocuments.count { it.uriString in unavailableUris },
                                        onClearUnavailable = onClearUnavailable
                                    )
                                }
                                items(
                                    items = recentDocuments,
                                    key = { it.uriString },
                                    contentType = { "recent_doc" }
                                ) { doc ->
                                    SwipeableRecentDocumentItem(
                                        document = doc,
                                        isUnavailable = doc.uriString in unavailableUris,
                                        onClick = { onDocumentClick(doc) },
                                        onRemove = { onRemoveDocument(doc) },
                                        modifier = Modifier.animateItem()
                                    )
                                }
                            }
                        }

                        WindowWidthSizeClass.Medium, WindowWidthSizeClass.Expanded -> {
                            val gridState = rememberLazyGridState()
                            val columns = if (widthSizeClass == WindowWidthSizeClass.Medium) {
                                GridCells.Fixed(2)
                            } else {
                                GridCells.Adaptive(minSize = 300.dp)
                            }
                            LazyVerticalGrid(
                                columns = columns,
                                state = gridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 24.dp,
                                    end = 24.dp,
                                    top = baseTopPadding,
                                    bottom = baseBottomPadding
                                ),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                items(
                                    items = recentDocuments,
                                    key = { it.uriString },
                                    contentType = { "recent_card" }
                                ) { doc ->
                                    RecentDocumentCard(
                                        document = doc,
                                        isUnavailable = doc.uriString in unavailableUris,
                                        onClick = { onDocumentClick(doc) },
                                        onRemove = { onRemoveDocument(doc) },
                                        modifier = Modifier.animateItem()
                                    )
                                }
                            }
                        }
                    }
                }

                if (isValidating) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = innerPadding.calculateTopPadding())
                            .align(Alignment.TopCenter)
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentFilesSectionHeader(
    count: Int,
    unavailableCount: Int = 0,
    onClearUnavailable: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Recent Files",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (unavailableCount > 0) {
                TextButton(
                    onClick = onClearUnavailable,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text(
                        text = "Clear unavailable",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SwipeableRecentDocumentItem(
    document: RecentDocument,
    isUnavailable: Boolean = false,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dismissState = rememberSwipeToDismissBoxState()

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            onRemove()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            val isSwipingToDelete =
                dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart ||
                    dismissState.currentValue == SwipeToDismissBoxValue.EndToStart ||
                    dismissState.targetValue == SwipeToDismissBoxValue.EndToStart

            if (isSwipingToDelete) {
                val containerColor by animateColorAsState(
                    targetValue = if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.90f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                    },
                    label = "swipe_bg"
                )
                val iconTint = MaterialTheme.colorScheme.onErrorContainer

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(containerColor)
                        .border(glassBorderStroke(), RoundedCornerShape(16.dp))
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove from recent",
                        tint = iconTint
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize())
            }
        }
    ) {
        RecentDocumentCard(
            document = document,
            isUnavailable = isUnavailable,
            onClick = onClick,
            onRemove = onRemove
        )
    }
}

@Composable
private fun RecentDocumentCard(
    document: RecentDocument,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    isUnavailable: Boolean = false
) {
    var menuExpanded by remember { mutableStateOf(false) }

    GlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FileTypeBadge(
                format = document.format,
                extensionFallback = document.extension,
                modifier = if (isUnavailable) Modifier.alpha(0.65f) else Modifier
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(if (isUnavailable) Modifier.alpha(0.75f) else Modifier),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = document.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val sizeText = FormatUtils.formatFileSize(document.sizeBytes)
                val timeText = FormatUtils.formatRelativeTimestamp(document.lastOpenedMillis)
                Text(
                    text = "$sizeText  •  $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isUnavailable) {
                    Text(
                        text = "Unavailable",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Remove from Recent") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemove()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyRecentState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlassSurface(
            shape = CircleShape,
            elevated = true,
            modifier = Modifier.size(112.dp)
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "No recent documents",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Tap + to open a document",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(14.dp))

        GlassSurface(
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = "PDF • Office & OpenDocument • EPUB • XPS • RTF • MD • TXT • JSON • XML • YAML • CSV",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenEmptyPreview() {
    UniViewTheme(darkTheme = false) {
        HomeScreen(
            recentDocuments = emptyList(),
            isValidating = false,
            widthSizeClass = WindowWidthSizeClass.Compact,
            snackbarHostState = remember { SnackbarHostState() },
            onPickDocument = {},
            onDocumentClick = {},
            onRemoveDocument = {}
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPopulatedDarkPreview() {
    val sample = listOf(
        RecentDocument(
            uriString = "content://demo/1",
            displayName = "Q4_Financial_Report_2026.pdf",
            extension = "pdf",
            mimeType = "application/pdf",
            sizeBytes = 1_482_120L,
            lastOpenedMillis = System.currentTimeMillis() - 300_000L
        ),
        RecentDocument(
            uriString = "content://demo/2",
            displayName = "Architecture_Proposal_Final.docx",
            extension = "docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            sizeBytes = 428_500L,
            lastOpenedMillis = System.currentTimeMillis() - 3_600_000L
        ),
        RecentDocument(
            uriString = "content://demo/3",
            displayName = "config.yaml",
            extension = "yaml",
            mimeType = "application/yaml",
            sizeBytes = 4_200L,
            lastOpenedMillis = System.currentTimeMillis() - 86_400_000L
        ),
        RecentDocument(
            uriString = "content://demo/4",
            displayName = "Handbook.epub",
            extension = "epub",
            mimeType = "application/epub+zip",
            sizeBytes = 3_120_000L,
            lastOpenedMillis = System.currentTimeMillis() - 172_800_000L
        )
    )
    UniViewTheme(darkTheme = true) {
        HomeScreen(
            recentDocuments = sample,
            isValidating = false,
            widthSizeClass = WindowWidthSizeClass.Compact,
            snackbarHostState = remember { SnackbarHostState() },
            onPickDocument = {},
            onDocumentClick = {},
            onRemoveDocument = {}
        )
    }
}
