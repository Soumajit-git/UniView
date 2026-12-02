package com.example.uniview.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.uniview.model.RecentDocument
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private val Context.recentDocsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "uniview_recent_docs"
)

class RecentDocumentsRepository(private val context: Context) {

    private val recentDocsKey = stringPreferencesKey("recent_documents_json")

    val recentDocuments: Flow<List<RecentDocument>> = context.recentDocsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            decodeList(prefs[recentDocsKey])
                .sortedByDescending { it.lastOpenedMillis }
        }

    suspend fun upsertDocument(document: RecentDocument) {
        context.recentDocsDataStore.edit { prefs ->
            val current = decodeList(prefs[recentDocsKey])
                .filterNot { it.uriString == document.uriString }
            val updated = (listOf(document) + current)
                .sortedByDescending { it.lastOpenedMillis }
                .take(MAX_RECENT_DOCUMENTS)
            prefs[recentDocsKey] = encodeList(updated)
        }
    }

    suspend fun removeDocument(uriString: String) {
        context.recentDocsDataStore.edit { prefs ->
            val updated = decodeList(prefs[recentDocsKey])
                .filterNot { it.uriString == uriString }
            prefs[recentDocsKey] = encodeList(updated)
        }
    }

    suspend fun removeDocuments(uriStrings: Set<String>) {
        if (uriStrings.isEmpty()) return
        context.recentDocsDataStore.edit { prefs ->
            val updated = decodeList(prefs[recentDocsKey])
                .filterNot { it.uriString in uriStrings }
            prefs[recentDocsKey] = encodeList(updated)
        }
    }

    private fun decodeList(rawJson: String?): List<RecentDocument> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(rawJson)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val uri = obj.optString("uriString")
                    if (uri.isBlank()) continue
                    add(
                        RecentDocument(
                            uriString = uri,
                            displayName = obj.optString("displayName", "Document"),
                            extension = obj.optString("extension", ""),
                            mimeType = obj.optString("mimeType", ""),
                            sizeBytes = obj.optLong("sizeBytes", -1L),
                            lastOpenedMillis = obj.optLong("lastOpenedMillis", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeList(list: List<RecentDocument>): String {
        val array = JSONArray()
        list.forEach { doc ->
            val obj = JSONObject().apply {
                put("uriString", doc.uriString)
                put("displayName", doc.displayName)
                put("extension", doc.extension)
                put("mimeType", doc.mimeType)
                put("sizeBytes", doc.sizeBytes)
                put("lastOpenedMillis", doc.lastOpenedMillis)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private companion object {
        const val MAX_RECENT_DOCUMENTS = 100
    }
}
