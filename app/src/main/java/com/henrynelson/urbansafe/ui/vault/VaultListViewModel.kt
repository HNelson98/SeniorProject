package com.henrynelson.urbansafe.ui.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.henrynelson.urbansafe.AppContainer
import com.henrynelson.urbansafe.service.ImportException
import com.henrynelson.urbansafe.service.VaultLockedException
import com.henrynelson.urbansafe.storage.Category
import com.henrynelson.urbansafe.storage.DocumentEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A picked or scanned file waiting for the user to name and categorize it (R-39). */
data class PendingImport(
    val uri: Uri,
    val suggestedName: String,
    val size: Long?,
    val fromScanner: Boolean,
)

data class Busy(val message: String, val progress: Float? = null)

class VaultListViewModel(private val c: AppContainer, private val resolver: ContentResolver) : ViewModel() {

    val documents: StateFlow<List<DocumentEntry>> = c.documents.documents

    private val _pending = MutableStateFlow<PendingImport?>(null)
    val pending: StateFlow<PendingImport?> = _pending.asStateFlow()

    private val _busy = MutableStateFlow<Busy?>(null)
    val busy: StateFlow<Busy?> = _busy.asStateFlow()

    private val _snackbar = MutableStateFlow<String?>(null)
    val snackbar: StateFlow<String?> = _snackbar.asStateFlow()

    private val _filter = MutableStateFlow<Category?>(null)
    val filter: StateFlow<Category?> = _filter.asStateFlow()

    fun setFilter(category: Category?) {
        _filter.value = category
    }

    fun snackbarShown() {
        _snackbar.value = null
    }

    fun showMessage(text: String) {
        _snackbar.value = text
    }

    fun onPicked(uri: Uri, fromScanner: Boolean) = viewModelScope.launch {
        val (name, size) = withContext(Dispatchers.IO) { describe(uri) }
        val suggested = when {
            fromScanner -> "Scanned document"
            else -> name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Document"
        }
        if (size != null && size > com.henrynelson.urbansafe.service.DocumentRepository.MAX_DOCUMENT) {
            // R-37: refuse before asking for a name.
            _snackbar.value = "This file is larger than 100 MB, the limit for one document."
            if (fromScanner) cleanupScan(uri)
            return@launch
        }
        _pending.value = PendingImport(uri, suggested, size, fromScanner)
    }

    fun cancelImport() {
        _pending.value?.let { if (it.fromScanner) cleanupScan(it.uri) }
        _pending.value = null
    }

    fun confirmImport(name: String, category: Category) {
        val item = _pending.value ?: return
        _pending.value = null
        viewModelScope.launch {
            _busy.value = Busy("Encrypting…", 0f)
            try {
                withContext(Dispatchers.IO) {
                    val input = resolver.openInputStream(item.uri) ?: throw ImportException("Couldn't open the file.")
                    c.documents.import(input, item.size, name, category) { done ->
                        val total = item.size
                        _busy.value = Busy(
                            "Encrypting… no plaintext copy is written",
                            if (total != null && total > 0) (done.toFloat() / total).coerceAtMost(1f) else null,
                        )
                    }
                }
                // R-35 (import) / R-13 (scan)
                _snackbar.value = if (item.fromScanner) {
                    "Scan encrypted. The scanner's temporary copy was deleted."
                } else {
                    "Encrypted and saved. The original file is still on your device. " +
                        "Delete it from your Files app if you no longer need it."
                }
            } catch (e: ImportException) {
                _snackbar.value = e.message
            } catch (e: VaultLockedException) {
                _snackbar.value = "The vault locked before the import finished. Nothing was saved."
            } catch (e: Exception) {
                _snackbar.value = "Import failed. Nothing was saved."
            } finally {
                if (item.fromScanner) cleanupScan(item.uri)
                _busy.value = null
            }
        }
    }

    /** R-13: delete the scanner's plaintext PDF and its cache folder. */
    private fun cleanupScan(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            if (uri.scheme == ContentResolver.SCHEME_FILE) uri.path?.let { File(it).delete() }
            c.tempFiles.purgeCache()
        }
    }

    private fun describe(uri: Uri): Pair<String?, Long?> {
        var name: String? = null
        var size: Long? = null
        try {
            if (uri.scheme == ContentResolver.SCHEME_FILE) {
                val f = File(requireNotNull(uri.path))
                name = f.name
                size = f.length()
            } else {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            name = cursor.getString(0)
                            size = if (cursor.isNull(1)) null else cursor.getLong(1)
                        }
                    }
            }
        } catch (e: Exception) {
            // Unknown name and size: the import still enforces the limits while streaming.
        }
        return name to size
    }
}
