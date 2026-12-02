package com.example.uniview.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.example.uniview.model.DocumentDetails
import com.example.uniview.model.DocumentFormat
import com.example.uniview.model.RecentDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object DocumentMetadataResolver {

    fun takePersistableReadPermission(context: Context, uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Some external content providers (e.g. third-party ACTION_VIEW intents) do not grant persistable permissions.
        } catch (_: UnsupportedOperationException) {
            // Ignored when provider does not support persistable permissions.
        } catch (_: IllegalArgumentException) {
            // Ignored for invalid/non-persistable URIs.
        }
    }

    suspend fun isUriAccessible(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            when (uri.scheme) {
                ContentResolver.SCHEME_FILE -> {
                    val path = uri.path ?: return@withContext false
                    val file = File(path)
                    file.exists() && file.isFile && file.canRead()
                }
                ContentResolver.SCHEME_CONTENT -> {
                    val docFile = DocumentFile.fromSingleUri(context, uri)
                    if (docFile != null && !docFile.exists()) {
                        return@withContext false
                    }
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                }
                else -> false
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    suspend fun resolveRecentDocument(
        context: Context,
        uri: Uri,
        openedAtMillis: Long = System.currentTimeMillis()
    ): RecentDocument? = withContext(Dispatchers.IO) {
        var displayName: String? = null
        var sizeBytes = -1L

        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let { File(it) }
            if (file != null && file.exists()) {
                displayName = file.name
                sizeBytes = file.length()
            }
        } else if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            sizeBytes = cursor.getLong(sizeIdx)
                        }
                    }
                }
            } catch (_: Exception) {
                // Fallback to DocumentFile / URI segment below
            }

            if (displayName.isNullOrBlank()) {
                displayName = runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull()
            }
            if (sizeBytes < 0L) {
                sizeBytes = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                }.getOrDefault(-1L)
            }
        }

        val resolvedName = displayName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Document"

        val contentMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val format = DocumentFormat.resolve(contentMime, resolvedName)
            ?: runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    DocumentFormat.sniffFromStream(contentMime, resolvedName, stream)
                }
            }.getOrNull()
            ?: return@withContext null

        val normalizedName = if (resolvedName.contains('.')) {
            resolvedName
        } else {
            "$resolvedName.${format.extension}"
        }

        val resolvedMime = if (!DocumentFormat.isGenericMimeType(contentMime) && !contentMime.isNullOrBlank()) {
            contentMime
        } else {
            format.primaryMimeType
        }

        RecentDocument(
            uriString = uri.toString(),
            displayName = normalizedName,
            extension = format.extension,
            mimeType = resolvedMime,
            sizeBytes = sizeBytes,
            lastOpenedMillis = openedAtMillis
        )
    }

    suspend fun resolveDocumentDetails(
        context: Context,
        document: RecentDocument
    ): DocumentDetails = withContext(Dispatchers.IO) {
        val uri = Uri.parse(document.uriString)
        val format = document.format ?: DocumentFormat.PDF
        var resolvedSize = document.sizeBytes
        var lastModified: Long? = null

        when (uri.scheme) {
            ContentResolver.SCHEME_FILE -> {
                val file = uri.path?.let { File(it) }
                if (file != null && file.exists()) {
                    resolvedSize = file.length()
                    lastModified = file.lastModified().takeIf { it > 0L }
                }
            }
            ContentResolver.SCHEME_CONTENT -> {
                try {
                    context.contentResolver.query(
                        uri,
                        arrayOf(
                            OpenableColumns.SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED
                        ),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                resolvedSize = cursor.getLong(sizeIdx)
                            }
                            val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                            if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                                lastModified = cursor.getLong(modIdx).takeIf { it > 0L }
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Some providers do not expose COLUMN_LAST_MODIFIED; try DocumentFile fallback
                }

                if (lastModified == null) {
                    lastModified = runCatching {
                        DocumentFile.fromSingleUri(context, uri)?.lastModified()?.takeIf { it > 0L }
                    }.getOrNull()
                }
            }
        }

        val displayPath = resolveDisplayPath(context, uri, document.displayName)

        DocumentDetails(
            displayName = document.displayName,
            format = format,
            mimeType = document.mimeType.ifBlank { format.primaryMimeType },
            sizeBytes = resolvedSize,
            displayPath = displayPath,
            lastModifiedMillis = lastModified,
            lastOpenedMillis = document.lastOpenedMillis
        )
    }

    private fun resolveDisplayPath(context: Context, uri: Uri, fallbackName: String): String {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            return uri.path ?: fallbackName
        }

        val docFileName = runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull()

        if (DocumentsContract.isDocumentUri(context, uri)) {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            if (!docId.isNullOrBlank()) {
                val authority = uri.authority.orEmpty()
                return when {
                    docId.startsWith("primary:", ignoreCase = true) -> {
                        "Internal Storage/${docId.substringAfter(':')}"
                    }
                    docId.startsWith("raw:", ignoreCase = true) -> {
                        docId.substringAfter(':')
                    }
                    docId.contains(':') -> {
                        val volume = docId.substringBefore(':')
                        val rel = docId.substringAfter(':')
                        if (authority.contains("downloads", ignoreCase = true)) {
                            "Downloads/${docFileName ?: rel}"
                        } else {
                            "$volume/$rel"
                        }
                    }
                    authority.contains("downloads", ignoreCase = true) -> {
                        "Downloads/${docFileName ?: fallbackName}"
                    }
                    else -> {
                        "${authority.ifBlank { "Content Provider" }} / ${docFileName ?: docId}"
                    }
                }
            }
        }

        val authority = uri.authority?.takeIf { it.isNotBlank() }
        val decodedPath = uri.path?.takeIf { it.isNotBlank() }
        return when {
            authority != null && decodedPath != null -> "$authority$decodedPath"
            authority != null -> "$authority/${docFileName ?: fallbackName}"
            else -> uri.toString()
        }
    }

    suspend fun getShareableUri(context: Context, uri: Uri, displayName: String): Uri =
        withContext(Dispatchers.IO) {
            if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                return@withContext uri
            }
            if (uri.scheme == ContentResolver.SCHEME_FILE) {
                val source = uri.path?.let { File(it) }
                if (source != null && source.exists()) {
                    val shareDir = File(context.cacheDir, "shared_docs").apply { mkdirs() }
                    val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val target = File(shareDir, safeName)
                    source.inputStream().use { input ->
                        target.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    return@withContext FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        target
                    )
                }
            }
            uri
        }
}
