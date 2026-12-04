package com.example.uniview.ui.home

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.uniview.data.DocumentMetadataResolver
import com.example.uniview.data.RecentDocumentsRepository
import com.example.uniview.model.RecentDocument
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface HomeEvent {
    data class OpenViewer(val document: RecentDocument) : HomeEvent
    data class ShowMessage(val message: String) : HomeEvent
}

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RecentDocumentsRepository(application.applicationContext)

    val recentDocuments: StateFlow<List<RecentDocument>> = repository.recentDocuments
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val _isValidating = MutableStateFlow(false)
    val isValidating: StateFlow<Boolean> = _isValidating.asStateFlow()

    private val _unavailableUris = MutableStateFlow<Set<String>>(emptySet())
    val unavailableUris: StateFlow<Set<String>> = _unavailableUris.asStateFlow()

    private val _events = MutableSharedFlow<HomeEvent>()
    val events = _events.asSharedFlow()

    private var hasValidatedOnStartup = false

    fun validateRecentFilesIfNeeded() {
        if (hasValidatedOnStartup) return
        hasValidatedOnStartup = true
        viewModelScope.launch {
            val current = repository.recentDocuments.first()
            if (current.isEmpty()) return@launch
            val context = getApplication<Application>()
            val missingUris = mutableSetOf<String>()
            for (doc in current) {
                val uri = runCatching { Uri.parse(doc.uriString) }.getOrNull()
                val accessible = uri != null && DocumentMetadataResolver.isUriAccessible(context, uri)
                if (!accessible) {
                    missingUris.add(doc.uriString)
                }
            }
            _unavailableUris.value = missingUris
        }
    }

    fun onDocumentPicked(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val resolved = DocumentMetadataResolver.resolveAndPersistRecentDocument(context, uri)
            if (resolved == null) {
                _events.emit(
                    HomeEvent.ShowMessage("Unsupported file format. Please choose a supported document or text file.")
                )
                return@launch
            }
            _unavailableUris.value = _unavailableUris.value - resolved.uriString
            repository.upsertDocument(resolved)
            _events.emit(HomeEvent.OpenViewer(resolved))
        }
    }

    fun onExternalUriReceived(uri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val resolved = DocumentMetadataResolver.resolveAndPersistRecentDocument(context, uri)
            if (resolved == null) {
                _events.emit(
                    HomeEvent.ShowMessage("This file format is not supported by UniView.")
                )
                return@launch
            }
            _unavailableUris.value = _unavailableUris.value - resolved.uriString
            repository.upsertDocument(resolved)
            _events.emit(HomeEvent.OpenViewer(resolved))
        }
    }

    fun onRecentDocumentClicked(document: RecentDocument) {
        viewModelScope.launch {
            _isValidating.value = true
            try {
                val context = getApplication<Application>()
                val uri = runCatching { Uri.parse(document.uriString) }.getOrNull()
                val accessible = uri != null && DocumentMetadataResolver.isUriAccessible(context, uri)
                if (!accessible) {
                    _unavailableUris.value = _unavailableUris.value + document.uriString
                    _events.emit(
                        HomeEvent.ShowMessage("\"${document.displayName}\" is currently unavailable. Tap More to remove it.")
                    )
                    return@launch
                }

                _unavailableUris.value = _unavailableUris.value - document.uriString
                val refreshed = DocumentMetadataResolver.resolveRecentDocument(
                    context = context,
                    uri = uri,
                    openedAtMillis = System.currentTimeMillis()
                ) ?: document.copy(lastOpenedMillis = System.currentTimeMillis())

                repository.upsertDocument(refreshed)
                _events.emit(HomeEvent.OpenViewer(refreshed))
            } finally {
                _isValidating.value = false
            }
        }
    }

    fun removeFromRecent(uriString: String) {
        viewModelScope.launch {
            repository.removeDocument(uriString)
            _unavailableUris.value = _unavailableUris.value - uriString
            DocumentMetadataResolver.deleteCachedFileIfOwned(getApplication(), uriString)
        }
    }

    fun clearUnavailable() {
        viewModelScope.launch {
            val toRemove = _unavailableUris.value
            if (toRemove.isEmpty()) return@launch
            repository.removeDocuments(toRemove)
            toRemove.forEach { uriString ->
                DocumentMetadataResolver.deleteCachedFileIfOwned(getApplication(), uriString)
            }
            _unavailableUris.value = emptySet()
        }
    }

    fun clearAllRecent() {
        viewModelScope.launch {
            val current = repository.recentDocuments.first()
            if (current.isEmpty()) return@launch
            repository.removeDocuments(current.map { it.uriString }.toSet())
            DocumentMetadataResolver.clearAllCachedFiles(getApplication())
            _unavailableUris.value = emptySet()
        }
    }
}
