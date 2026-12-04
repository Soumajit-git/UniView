package com.example.uniview

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RecentDocument
import com.example.uniview.print.PrintHelper
import com.example.uniview.ui.home.HomeEvent
import com.example.uniview.ui.home.HomeScreen
import com.example.uniview.ui.home.HomeViewModel
import com.example.uniview.ui.theme.UniViewTheme
import com.example.uniview.ui.viewer.ViewerScreen
import com.example.uniview.ui.viewer.ViewerUiState
import com.example.uniview.ui.viewer.ViewerViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pendingExternalUri by mutableStateOf<Uri?>(null)

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            extractExternalViewUri(intent)?.let { uri ->
                pendingExternalUri = uri
            }
        }

        setContent {
            val widthSizeClass = calculateWindowSizeClass(this).widthSizeClass
            UniViewTheme {
                UniViewApp(
                    widthSizeClass = widthSizeClass,
                    externalViewUri = pendingExternalUri,
                    onExternalUriConsumed = { pendingExternalUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractExternalViewUri(intent)?.let { uri ->
            pendingExternalUri = uri
        }
    }

    private fun extractExternalViewUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        return intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }
}

private val RecentDocumentSaver = Saver<RecentDocument?, List<String>>(
    save = { doc ->
        if (doc == null) emptyList()
        else listOf(
            doc.uriString,
            doc.displayName,
            doc.extension,
            doc.mimeType,
            doc.sizeBytes.toString(),
            doc.lastOpenedMillis.toString()
        )
    },
    restore = { list ->
        if (list.size < 6) null
        else RecentDocument(
            uriString = list[0],
            displayName = list[1],
            extension = list[2],
            mimeType = list[3],
            sizeBytes = list[4].toLongOrNull() ?: -1L,
            lastOpenedMillis = list[5].toLongOrNull() ?: 0L
        )
    }
)

@Composable
private fun UniViewApp(
    widthSizeClass: androidx.compose.material3.windowsizeclass.WindowWidthSizeClass,
    externalViewUri: Uri?,
    onExternalUriConsumed: () -> Unit,
    homeViewModel: HomeViewModel = viewModel(),
    viewerViewModel: ViewerViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val recentDocuments by homeViewModel.recentDocuments.collectAsStateWithLifecycle()
    val isValidating by homeViewModel.isValidating.collectAsStateWithLifecycle()
    val unavailableUris by homeViewModel.unavailableUris.collectAsStateWithLifecycle()
    val viewerUiState by viewerViewModel.uiState.collectAsStateWithLifecycle()

    var activeDocument by rememberSaveable(stateSaver = RecentDocumentSaver) {
        mutableStateOf(null)
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            homeViewModel.onDocumentPicked(uri)
        }
    }

    LaunchedEffect(Unit) {
        homeViewModel.validateRecentFilesIfNeeded()
    }

    LaunchedEffect(externalViewUri) {
        if (externalViewUri != null) {
            homeViewModel.onExternalUriReceived(externalViewUri)
            onExternalUriConsumed()
        }
    }

    LaunchedEffect(activeDocument) {
        val doc = activeDocument
        if (doc != null) {
            viewerViewModel.openDocument(doc)
        }
    }

    LaunchedEffect(homeViewModel) {
        homeViewModel.events.collect { event ->
            when (event) {
                is HomeEvent.OpenViewer -> {
                    activeDocument = event.document
                    viewerViewModel.openDocument(event.document, forceReload = true)
                }
                is HomeEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    val navigateBackToHome = {
        viewerViewModel.closeViewer()
        activeDocument = null
    }

    BackHandler(enabled = activeDocument != null) {
        navigateBackToHome()
    }

    AnimatedContent(
        targetState = activeDocument,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "screen_transition"
    ) { currentDoc ->
        if (currentDoc == null) {
            HomeScreen(
                recentDocuments = recentDocuments,
                isValidating = isValidating,
                widthSizeClass = widthSizeClass,
                snackbarHostState = snackbarHostState,
                onPickDocument = {
                    openDocumentLauncher.launch(DocumentFormat.SUPPORTED_MIME_TYPES)
                },
                onDocumentClick = { doc ->
                    homeViewModel.onRecentDocumentClicked(doc)
                },
                onRemoveDocument = { doc ->
                    homeViewModel.removeFromRecent(doc.uriString)
                },
                unavailableUris = unavailableUris,
                onClearUnavailable = {
                    homeViewModel.clearUnavailable()
                },
                onClearAll = {
                    homeViewModel.clearAllRecent()
                }
            )
        } else {
            ViewerScreen(
                document = currentDoc,
                uiState = viewerUiState,
                widthSizeClass = widthSizeClass,
                onBack = navigateBackToHome,
                onShare = {
                    scope.launch {
                        runCatching {
                            val shareIntent = viewerViewModel.buildShareIntent(currentDoc)
                            context.startActivity(shareIntent)
                        }.onFailure {
                            snackbarHostState.showSnackbar("Unable to share this document.")
                        }
                    }
                },
                onPrint = {
                    val ready = viewerUiState as? ViewerUiState.Ready
                    if (ready != null) {
                        PrintHelper.printDocument(
                            context = context,
                            jobName = currentDoc.displayName,
                            uri = currentDoc.uriString.toUri(),
                            format = ready.format,
                            renderedDocument = ready.rendered,
                            pdfSession = ready.pdfSession
                        )
                    }
                }
            )
        }
    }
}
