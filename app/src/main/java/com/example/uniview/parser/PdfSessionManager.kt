package com.example.uniview.parser

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.uniview.model.CorruptedDocumentException
import com.example.uniview.model.PasswordProtectedDocumentException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

class PdfSessionManager private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val tempFile: File?
) : Closeable {

    private val mutex = Mutex()
    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    val pageCount: Int
        get() = renderer.pageCount

    @Volatile
    private var isClosed = false

    suspend fun getPageAspectRatio(pageIndex: Int): Float = withContext(Dispatchers.IO) {
        if (isClosed) return@withContext 0.707f
        mutex.withLock {
            if (isClosed || pageIndex !in 0 until renderer.pageCount) return@withLock 0.707f
            renderer.openPage(pageIndex).use { page ->
                if (page.height > 0) page.width.toFloat() / page.height.toFloat() else 0.707f
            }
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (isClosed) return@withContext null
        val clampedWidth = targetWidthPx.coerceIn(240, 2800)
        val cacheKey = "${pageIndex}_$clampedWidth"
        cache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        mutex.withLock {
            if (isClosed || pageIndex !in 0 until renderer.pageCount) return@withLock null
            cache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

            renderer.openPage(pageIndex).use { page ->
                val aspect = if (page.width > 0) page.height.toFloat() / page.width.toFloat() else 1.414f
                val targetHeight = (clampedWidth * aspect).toInt().coerceIn(240, 4000)

                val bitmap = Bitmap.createBitmap(clampedWidth, targetHeight, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(cacheKey, bitmap)
                bitmap
            }
        }
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { cache.evictAll() }
        runCatching { renderer.close() }
        runCatching { pfd.close() }
        runCatching { tempFile?.delete() }
    }

    companion object {
        private const val MAX_CACHE_BYTES = 24 * 1024 * 1024

        suspend fun open(context: Context, uri: Uri): PdfSessionManager = withContext(Dispatchers.IO) {
            var directPfd: ParcelFileDescriptor? = null
            var tempCopy: File? = null

            try {
                // Attempt direct seekable FD first; if provider returns a pipe/non-seekable FD,
                // PdfRenderer throws IOException, so we fall back to copying into private cache.
                directPfd = if (uri.scheme == ContentResolver.SCHEME_FILE) {
                    val file = uri.path?.let { File(it) }
                        ?: throw IOException("Invalid file URI")
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                } else {
                    context.contentResolver.openFileDescriptor(uri, "r")
                }

                if (directPfd != null) {
                    try {
                        if (directPfd.statSize == 0L) {
                            runCatching { directPfd.close() }
                            throw CorruptedDocumentException("Unable to render PDF. The file is empty.")
                        }
                        val renderer = PdfRenderer(directPfd)
                        if (renderer.pageCount <= 0) {
                            runCatching { renderer.close() }
                            runCatching { directPfd.close() }
                            throw CorruptedDocumentException("Unable to render PDF. The file contains no readable pages.")
                        }
                        return@withContext PdfSessionManager(directPfd, renderer, null)
                    } catch (sec: SecurityException) {
                        runCatching { directPfd.close() }
                        throw PasswordProtectedDocumentException("This PDF is password-protected and cannot be opened.")
                    } catch (corrupt: CorruptedDocumentException) {
                        throw corrupt
                    } catch (io: IOException) {
                        runCatching { directPfd.close() }
                        directPfd = null
                        if (uri.scheme == ContentResolver.SCHEME_FILE) {
                            throw CorruptedDocumentException("Unable to render PDF. The file may be corrupted.", io)
                        }
                        // Might be non-seekable pipe FD from content provider; try local cache copy
                    }
                }

                val cacheDir = File(context.cacheDir, "pdf_cache").apply { mkdirs() }
                tempCopy = File.createTempFile("uniview_", ".pdf", cacheDir)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempCopy.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw FileNotFoundException("Unable to open PDF input stream.")

                if (tempCopy.length() == 0L) {
                    runCatching { tempCopy.delete() }
                    throw CorruptedDocumentException("Unable to render PDF. The file is empty.")
                }

                val filePfd = ParcelFileDescriptor.open(tempCopy, ParcelFileDescriptor.MODE_READ_ONLY)
                return@withContext try {
                    val renderer = PdfRenderer(filePfd)
                    if (renderer.pageCount <= 0) {
                        runCatching { renderer.close() }
                        runCatching { filePfd.close() }
                        runCatching { tempCopy.delete() }
                        throw CorruptedDocumentException("Unable to render PDF. The file contains no readable pages.")
                    }
                    PdfSessionManager(filePfd, renderer, tempCopy)
                } catch (sec: SecurityException) {
                    runCatching { filePfd.close() }
                    runCatching { tempCopy.delete() }
                    throw PasswordProtectedDocumentException("This PDF is password-protected and cannot be opened.")
                } catch (corrupt: CorruptedDocumentException) {
                    throw corrupt
                } catch (io: IOException) {
                    runCatching { filePfd.close() }
                    runCatching { tempCopy.delete() }
                    throw CorruptedDocumentException("Unable to render PDF. The file may be corrupted.", io)
                }
            } catch (e: PasswordProtectedDocumentException) {
                throw e
            } catch (e: CorruptedDocumentException) {
                throw e
            } catch (e: FileNotFoundException) {
                runCatching { directPfd?.close() }
                runCatching { tempCopy?.delete() }
                throw e
            } catch (e: SecurityException) {
                runCatching { directPfd?.close() }
                runCatching { tempCopy?.delete() }
                throw e
            } catch (e: Exception) {
                runCatching { directPfd?.close() }
                runCatching { tempCopy?.delete() }
                throw CorruptedDocumentException("Unable to open PDF document.", e)
            }
        }
    }
}
