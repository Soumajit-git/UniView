package com.example.uniview.model

import androidx.compose.runtime.Immutable

@Immutable
data class RecentDocument(
    val uriString: String,
    val displayName: String,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastOpenedMillis: Long
) {
    val format: DocumentFormat?
        get() = DocumentFormat.resolve(mimeType, displayName.ifBlank { "file.$extension" })
}

@Immutable
data class DocumentDetails(
    val displayName: String,
    val format: DocumentFormat,
    val mimeType: String,
    val sizeBytes: Long,
    val displayPath: String,
    val lastModifiedMillis: Long?,
    val lastOpenedMillis: Long
)
