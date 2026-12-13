package com.henrynelson.urbansafe.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.henrynelson.urbansafe.AppContainer
import com.henrynelson.urbansafe.service.IntegrityIOException
import com.henrynelson.urbansafe.service.VaultLockedException
import com.henrynelson.urbansafe.storage.Category
import com.henrynelson.urbansafe.storage.DocumentEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ViewerState {
    data object Verifying : ViewerState
    data class Pdf(val pageCount: Int) : ViewerState
    data class Image(val bitmap: Bitmap) : ViewerState
    data object IntegrityError : ViewerState
    data class Error(val message: String) : ViewerState
}

/**
 * Decrypts and displays one document (R-14). Every byte is authenticated before anything
 * is shown (R-19). Images are decoded straight from the decrypting stream, so they never
 * touch disk. PDFs need a seekable file for PdfRenderer; that temp file is deleted when the
 * viewer closes, when the vault locks, and at the next launch (R-15, R-34).
 *
 * Scoped to the viewer's composition (not an Activity-scoped ViewModel), so decrypted
 * bitmaps are released the moment the viewer leaves the screen.
 */
class ViewerController(
    private val c: AppContainer,
    private val documentId: String,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow<ViewerState>(ViewerState.Verifying)
    val state: StateFlow<ViewerState> = _state.asStateFlow()

    val entry: StateFlow<List<DocumentEntry>> = c.documents.documents

    private val pdfMutex = Mutex()
    private var tempFile: File? = null
    private var descriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    fun start() {
        scope.launch { load() }
    }

    private suspend fun load() {
        val doc = c.documents.find(documentId) ?: run {
            _state.value = ViewerState.Error("This document no longer exists.")
            return
        }
        _state.value = try {
            withContext(Dispatchers.IO) {
                if (doc.isPdf) openPdf(doc) else decodeImage(doc)
            }
        } catch (e: IntegrityIOException) {
            close()
            ViewerState.IntegrityError
        } catch (e: VaultLockedException) {
            close()
            ViewerState.Error("The vault is locked.")
        } catch (e: Exception) {
            close()
            ViewerState.Error("This document couldn't be displayed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun openPdf(doc: DocumentEntry): ViewerState {
        val file = c.documents.decryptToTemp(doc) // fully verified once this returns
        tempFile = file
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        descriptor = fd
        val pdf = PdfRenderer(fd)
        renderer = pdf
        return ViewerState.Pdf(pdf.pageCount)
    }

    private fun decodeImage(doc: DocumentEntry): ViewerState {
        c.documents.verify(doc) // authenticate the whole file first
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.documents.openDecrypted(doc).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > MAX_IMAGE_EDGE || bounds.outHeight / sample > MAX_IMAGE_EDGE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = c.documents.openDecrypted(doc).use { BitmapFactory.decodeStream(it, null, options) }
            ?: return ViewerState.Error("The image couldn't be decoded.")
        return ViewerState.Image(bitmap)
    }

    /** Renders one PDF page at [widthPx]. PdfRenderer allows one open page at a time. */
    suspend fun renderPage(index: Int, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        pdfMutex.withLock {
            val pdf = renderer ?: return@withLock null
            runCatching { renderWith(pdf, index, widthPx) }.getOrNull()
        }
    }

    private fun renderWith(pdf: PdfRenderer, index: Int, widthPx: Int): Bitmap =
        pdf.openPage(index).use { page ->
            val width = widthPx.coerceIn(320, 2048)
            val height = (width.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }

    fun rename(name: String, category: Category) = scope.launch(Dispatchers.IO) {
        c.documents.update(documentId, name, category)
    }

    fun delete(onDone: () -> Unit) = scope.launch {
        close()
        withContext(Dispatchers.IO) { c.documents.delete(documentId) }
        onDone()
    }

    /** R-15: called when the viewer leaves the screen. */
    fun close() {
        if (_state.value is ViewerState.Image) _state.value = ViewerState.Verifying
        runCatching { renderer?.close() }
        runCatching { descriptor?.close() }
        renderer = null
        descriptor = null
        tempFile?.delete()
        tempFile = null
    }

    companion object {
        private const val MAX_IMAGE_EDGE = 2048
    }
}
