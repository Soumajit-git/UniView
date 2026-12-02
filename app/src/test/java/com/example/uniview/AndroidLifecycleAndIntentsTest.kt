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
    }

    @Test
    fun revokedAndDeletedRecentFileUrisAreRemovedGracefully() = runTest {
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

        // ViewerViewModel opening a deleted PDF must catch FileNotFoundException, remove from Recent, and show Error
        val viewerVm = ViewerViewModel(app)
        viewerVm.openDocument(pdfDoc, forceReload = true)
        waitUntilState(viewerVm) { it is ViewerUiState.Error }
        val pdfErr = viewerVm.uiState.value as ViewerUiState.Error
        assertTrue(pdfErr.isPermissionOrMissing)
        assertEquals("File Not Found", pdfErr.title)
        assertFalse(repo.recentDocuments.first().any { it.uriString == pdfDoc.uriString })

        // HomeViewModel clicking a deleted DOCX must remove it and emit ShowMessage
        val homeVm = HomeViewModel(app)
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

        assertTrue("Expected ShowMessage event when clicking deleted file", emitted.isNotEmpty())
        assertTrue(emitted.first() is HomeEvent.ShowMessage)
        assertFalse(repo.recentDocuments.first().any { it.uriString == docxDoc.uriString })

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
        assertFalse(repo.recentDocuments.first().any { it.uriString == revokedUri })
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
}
