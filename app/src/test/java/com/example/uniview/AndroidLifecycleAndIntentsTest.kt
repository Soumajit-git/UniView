package com.example.uniview

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import com.example.uniview.data.DocumentMetadataResolver
import com.example.uniview.data.RecentDocumentsRepository
import com.example.uniview.model.RecentDocument
import com.example.uniview.ui.home.HomeEvent
import com.example.uniview.ui.home.HomeViewModel
import com.example.uniview.ui.viewer.ViewerUiState
import com.example.uniview.ui.viewer.ViewerViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidLifecycleAndIntentsTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        DocumentMetadataResolver.clearAllCachedFiles(app)
    }

    @Test
    fun revokedAndDeletedRecentFileUrisAreMarkedUnavailableWithoutAutoWiping() = runTest {
        val repo = RecentDocumentsRepository(app)

        // 1. Deleted file:// URI (both DOCX and PDF)
        val missingDocx = File(app.cacheDir, "deleted_report.docx").apply { delete() }
        val missingPdf = File(app.cacheDir, "deleted_invoice.pdf").apply { delete() }

        val docxDoc = RecentDocument(
            uriString = Uri.fromFile(missingDocx).toString(),
            displayName = "deleted_report.docx",
            extension = "docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            sizeBytes = 1024L,
            lastOpenedMillis = System.currentTimeMillis()
        )
        val pdfDoc = RecentDocument(
            uriString = Uri.fromFile(missingPdf).toString(),
            displayName = "deleted_invoice.pdf",
            extension = "pdf",
            mimeType = "application/pdf",
            sizeBytes = 2048L,
            lastOpenedMillis = System.currentTimeMillis() - 1000L
        )
        repo.upsertDocument(docxDoc)
        repo.upsertDocument(pdfDoc)

        // ViewerViewModel opening a deleted PDF must catch FileNotFoundException, show Error, and NOT delete Recent entry
        val viewerVm = ViewerViewModel(app)
        viewerVm.openDocument(pdfDoc, forceReload = true)
        waitUntilState(viewerVm) { it is ViewerUiState.Error }
        val pdfErr = viewerVm.uiState.value as ViewerUiState.Error
        assertTrue(pdfErr.isPermissionOrMissing)
        assertEquals("File Not Found", pdfErr.title)
        assertTrue(repo.recentDocuments.first().any { it.uriString == pdfDoc.uriString })

        // HomeViewModel startup validation must mark missing URIs unavailable without deleting them
        val homeVm = HomeViewModel(app)
        homeVm.validateRecentFilesIfNeeded()
        waitUntil(timeoutMs = 5_000) {
            homeVm.unavailableUris.value.containsAll(setOf(docxDoc.uriString, pdfDoc.uriString))
        }
        assertTrue(repo.recentDocuments.first().any { it.uriString == docxDoc.uriString })
        assertTrue(repo.recentDocuments.first().any { it.uriString == pdfDoc.uriString })

        // Clicking an unavailable DOCX must keep it in Recent Files and emit ShowMessage
        val emitted = mutableListOf<HomeEvent>()
        val collectJob = launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            homeVm.events.collect { emitted.add(it) }
        }
        homeVm.onRecentDocumentClicked(docxDoc)
        val startMs = System.currentTimeMillis()
        while (emitted.isEmpty() && System.currentTimeMillis() - startMs < 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            kotlinx.coroutines.delay(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        collectJob.cancel()

        assertTrue("Expected ShowMessage event when clicking unavailable file", emitted.isNotEmpty())
        assertTrue(emitted.first() is HomeEvent.ShowMessage)
        assertTrue(repo.recentDocuments.first().any { it.uriString == docxDoc.uriString })

        // Manual clearUnavailable removes unavailable entries
        homeVm.clearUnavailable()
        waitUntil(timeoutMs = 5_000) {
            kotlinx.coroutines.runBlocking { repo.recentDocuments.first().isEmpty() }
        }
        assertTrue(homeVm.unavailableUris.value.isEmpty())

        // 2. Revoked content:// URI throwing SecurityException
        Robolectric.buildContentProvider(RevokedContentProvider::class.java)
            .create("com.example.uniview.revokedprovider")
        val revokedUri = "content://com.example.uniview.revokedprovider/secret/contract.txt"
        val revokedDoc = RecentDocument(
            uriString = revokedUri,
            displayName = "contract.txt",
            extension = "txt",
            mimeType = "text/plain",
            sizeBytes = 512L,
            lastOpenedMillis = System.currentTimeMillis()
        )
        repo.upsertDocument(revokedDoc)

        viewerVm.openDocument(revokedDoc, forceReload = true)
        waitUntilState(viewerVm) { it is ViewerUiState.Error }
        val secErr = viewerVm.uiState.value as ViewerUiState.Error
        assertTrue(secErr.isPermissionOrMissing)
        assertEquals("Permission Revoked", secErr.title)
        assertTrue(repo.recentDocuments.first().any { it.uriString == revokedUri })
    }

    @Test
    fun nonPersistableExternalUriCopiesIntoRecentCacheAndCapsAt15Files() = runTest {
        Robolectric.buildContentProvider(NonPersistableContentProvider::class.java)
            .create("com.example.uniview.externalshare")

        val originalAction = DocumentMetadataResolver.persistUriPermissionAction
        DocumentMetadataResolver.persistUriPermissionAction = { _, uri ->
            throw SecurityException("External URI does not grant persistable permission: $uri")
        }
        try {
            // Open 18 external non-persistable URIs to verify caching + 15-file cap
            var lastResolved: RecentDocument? = null
            for (idx in 1..18) {
                val uri = Uri.parse("content://com.example.uniview.externalshare/doc_$idx.txt")
                val resolved = DocumentMetadataResolver.resolveAndPersistRecentDocument(
                    context = app,
                    uri = uri,
                    openedAtMillis = 1_000L + idx
                )
                assertNotNull(resolved)
                lastResolved = resolved
                assertTrue(
                    "Expected cached file:// URI in recent_cache, got ${resolved!!.uriString}",
                    resolved.uriString.startsWith("file://") && resolved.uriString.contains("recent_cache")
                )
                assertTrue(DocumentMetadataResolver.isUriAccessible(app, Uri.parse(resolved.uriString)))
                Thread.sleep(5)
            }

            val cacheDir = File(app.filesDir, "recent_cache")
            val cachedFiles = cacheDir.listFiles()?.filter { it.isFile && !it.name.startsWith(".tmp_") }.orEmpty()
            assertEquals("recent_cache must be capped at 15 files", 15, cachedFiles.size)
            val latestFile = File(Uri.parse(lastResolved!!.uriString).path!!)
            assertTrue("Most recent cached file must remain intact", latestFile.exists())
        } finally {
            DocumentMetadataResolver.persistUriPermissionAction = originalAction
        }
    }

    @Test
    fun manifestDeclaresActionViewFiltersForSupportedFormats() {
        val pm = app.packageManager
        val mimeChecks = listOf(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.oasis.opendocument.text",
            "application/epub+zip",
            "text/csv",
            "text/markdown",
            "text/plain",
            "application/json"
        )
        for (mime in mimeChecks) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse("content://com.example/doc"), mime)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            val matches = pm.queryIntentActivities(intent, 0)
            assertTrue(
                "Expected UniView MainActivity to resolve ACTION_VIEW for $mime",
                matches.any { it.activityInfo.packageName == app.packageName }
            )
        }
    }

    @Test
    fun externalActionViewColdStartWarmStartAndRotationPreserveViewerState() {
        val mdFile = File(app.cacheDir, "cold_start_notes.md").apply {
            writeText("# Cold Start Doc\n\nOpened via ACTION_VIEW")
        }
        val txtFile = File(app.cacheDir, "warm_start_log.log").apply {
            writeText("INFO Warm start onNewIntent succeeded")
        }

        try {
            val coldIntent = Intent(app, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                setDataAndType(Uri.fromFile(mdFile), "text/markdown")
            }

            val controller = Robolectric.buildActivity(MainActivity::class.java, coldIntent)
                .setup()

            waitUntil(timeoutMs = 5_000) {
                runCatching {
                    val repo = RecentDocumentsRepository(app)
                    kotlinx.coroutines.runBlocking {
                        repo.recentDocuments.first().any { it.displayName == "cold_start_notes.md" }
                    }
                }.getOrDefault(false)
            }

            // Warm start via onNewIntent
            val warmIntent = Intent(app, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                setDataAndType(Uri.fromFile(txtFile), "application/octet-stream")
            }
            controller.newIntent(warmIntent)

            waitUntil(timeoutMs = 5_000) {
                runCatching {
                    val repo = RecentDocumentsRepository(app)
                    kotlinx.coroutines.runBlocking {
                        repo.recentDocuments.first().any { it.displayName == "warm_start_log.log" }
                    }
                }.getOrDefault(false)
            }

            // Simulate configuration change / rotation
            controller.recreate()
            val recreatedActivity = controller.get()
            assertFalse(recreatedActivity.isFinishing)
            controller.pause().stop().destroy()
        } finally {
            mdFile.delete()
            txtFile.delete()
        }
    }

    private suspend fun waitUntilState(
        vm: ViewerViewModel,
        timeoutMs: Long = 5_000,
        predicate: (ViewerUiState?) -> Boolean
    ) {
        val start = System.currentTimeMillis()
        while (!predicate(vm.uiState.value)) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - start > timeoutMs) {
                fail("Timed out waiting for ViewerUiState; current=${vm.uiState.value}")
            }
            kotlinx.coroutines.delay(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
        val start = System.currentTimeMillis()
        while (!predicate()) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() - start > timeoutMs) {
                fail("Timed out waiting for condition")
            }
            Thread.sleep(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private class RevokedContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
            addRow(arrayOf("contract.txt"))
        }

        override fun getType(uri: Uri): String = "text/plain"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            throw SecurityException("Permission Denial: reading $uri requires persistent grant")
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class NonPersistableContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            val name = uri.lastPathSegment ?: "external.txt"
            addRow(arrayOf<Any>(name, 24L))
        }

        override fun getType(uri: Uri): String = "text/plain"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val ctx = context ?: throw IllegalStateException("Context missing")
            val tmp = File(ctx.cacheDir, "provider_${uri.lastPathSegment ?: "doc.txt"}")
            tmp.writeText("External payload for ${uri.lastPathSegment}")
            return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
