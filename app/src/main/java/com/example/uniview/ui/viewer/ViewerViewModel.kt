package com.example.uniview.ui.viewer

import android.app.Application
import android.content.Intent
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.uniview.data.DocumentMetadataResolver
import com.example.uniview.data.RecentDocumentsRepository
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.PasswordProtectedDocumentException
import com.example.uniview.model.RecentDocument
import com.example.uniview.model.RenderedDocument
import com.example.uniview.model.UnsupportedDocumentException
import com.example.uniview.parser.DocumentLoader
import com.example.uniview.parser.PdfSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.FileNotFoundException

sealed interface ViewerUiState {
    data class Loading(val document: RecentDocument) : ViewerUiState

    data class Ready(
        val document: RecentDocument,
        val format: DocumentFormat,
        val rendered: RenderedDocument,
        val pdfSession: PdfSessionManager?,
        val details: DocumentDetails
    ) : ViewerUiState

    data class Error(
        val document: RecentDocument,
        val title: String,
        val message: String,
        val isPermissionOrMissing: Boolean = false
    ) : ViewerUiState
}

class ViewerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RecentDocumentsRepository(application.applicationContext)

    private val _uiState = MutableStateFlow<ViewerUiState?>(null)
    val uiState: StateFlow<ViewerUiState?> = _uiState.asStateFlow()

    private var activePdfSession: PdfSessionManager? = null
    private var loadJob: Job? = null
    private var activeUriString: String? = null

    fun openDocument(document: RecentDocument, forceReload: Boolean = false) {
        if (!forceReload && activeUriString == document.uriString && _uiState.value != null) {
            return
        }
        activeUriString = document.uriString
        loadJob?.cancel()
        closePdfSession()

        _uiState.value = ViewerUiState.Loading(document)

        loadJob = viewModelScope.launch {
            val context = getApplication<Application>()
            val uri = runCatching { document.uriString.toUri() }.getOrNull()
            if (uri == null) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Invalid File Reference",
                    message = "The document link could not be parsed.",
                    isPermissionOrMissing = true
                )
                return@launch
            }

            val format = document.format
            if (format == null) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Unsupported File",
                    message = "This file format is not supported by UniView."
                )
                return@launch
            }

            var openedSession: PdfSessionManager? = null
            try {
                val result = DocumentLoader.load(context, uri, format)
                openedSession = result.pdfSession
                activePdfSession = result.pdfSession
                val details = DocumentMetadataResolver.resolveDocumentDetails(context, document)

                _uiState.value = ViewerUiState.Ready(
                    document = document,
                    format = format,
                    rendered = result.document,
                    pdfSession = result.pdfSession,
                    details = details
                )
            } catch (ce: CancellationException) {
                if (activePdfSession === openedSession) {
                    activePdfSession = null
                }
                openedSession?.close()
                throw ce
            } catch (e: PasswordProtectedDocumentException) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Password Protected",
                    message = e.message ?: "This document is encrypted and requires a password."
                )
            } catch (e: CorruptedDocumentException) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Unable to Open Document",
                    message = e.message ?: "This file appears to be corrupted or damaged."
                )
            } catch (_: UnsupportedDocumentException) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Unsupported Format",
                    message = "This document format cannot be rendered."
                )
            } catch (_: SecurityException) {
                repository.removeDocument(document.uriString)
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Permission Revoked",
                    message = "Read access to this file was revoked. It has been removed from Recent Files.",
                    isPermissionOrMissing = true
                )
            } catch (_: FileNotFoundException) {
                repository.removeDocument(document.uriString)
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "File Not Found",
                    message = "This file was moved or deleted externally and was removed from Recent Files.",
                    isPermissionOrMissing = true
                )
            } catch (e: Exception) {
                _uiState.value = ViewerUiState.Error(
                    document = document,
                    title = "Could Not Load File",
                    message = e.message ?: "An unexpected error occurred while opening this document."
                )
            }
        }
    }

    suspend fun buildShareIntent(document: RecentDocument): Intent {
        val context = getApplication<Application>()
        val sourceUri = document.uriString.toUri()
        val shareUri = DocumentMetadataResolver.getShareableUri(
            context = context,
            uri = sourceUri,
            displayName = document.displayName
        )
        val mimeType = document.mimeType.ifBlank {
            document.format?.primaryMimeType ?: "*/*"
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, document.displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = android.content.ClipData.newRawUri(document.displayName, shareUri)
        }
        return Intent.createChooser(sendIntent, "Share ${document.displayName}").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun closeViewer() {
        loadJob?.cancel()
        closePdfSession()
        activeUriString = null
        _uiState.value = null
    }

    private fun closePdfSession() {
        activePdfSession?.close()
        activePdfSession = null
    }

    override fun onCleared() {
        super.onCleared()
        loadJob?.cancel()
        closePdfSession()
    }
}
