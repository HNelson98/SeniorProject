package com.henrynelson.urbansafe.ui.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.henrynelson.urbansafe.AppContainer
import com.henrynelson.urbansafe.crypto.Authenticator
import com.henrynelson.urbansafe.service.BackupService
import com.henrynelson.urbansafe.service.StagedRestore
import com.henrynelson.urbansafe.service.UnlockResult
import com.henrynelson.urbansafe.storage.BackupHeader
import com.henrynelson.urbansafe.ui.vault.Busy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface BackupDialog {
    data class ExportPassphrase(val target: Uri) : BackupDialog
    data class RestorePassphrase(val source: Uri, val header: BackupHeader) : BackupDialog
    data class ConfirmReplace(val staged: StagedRestore, val existingDocuments: Int) : BackupDialog
    data object ConfirmErase : BackupDialog
}

data class Notice(val text: String, val isError: Boolean)

class BackupViewModel(private val c: AppContainer) : ViewModel() {

    private val _dialog = MutableStateFlow<BackupDialog?>(null)
    val dialog: StateFlow<BackupDialog?> = _dialog.asStateFlow()

    private val _busy = MutableStateFlow<Busy?>(null)
    val busy: StateFlow<Busy?> = _busy.asStateFlow()

    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice.asStateFlow()

    fun keySecurityLevel() = c.vault.keySecurityLevel().label

    fun dismissDialog() {
        _dialog.value = null
    }

    fun askErase() {
        _dialog.value = BackupDialog.ConfirmErase
    }

    fun onExportTarget(uri: Uri) {
        _notice.value = null
        _dialog.value = BackupDialog.ExportPassphrase(uri)
    }

    /** The picker already created an empty file; remove it if the user backs out. */
    fun cancelExport(target: Uri) {
        _dialog.value = null
        c.backup.discardExportTarget(target)
    }

    /** R-24, R-45 */
    fun export(target: Uri, passphrase: CharArray) = viewModelScope.launch {
        _dialog.value = null
        _busy.value = Busy("Checking your recovery passphrase…")
        try {
            c.backup.export(target, passphrase) { msg, p -> _busy.value = Busy(msg, p) }
            _notice.value = Notice(
                "Backup saved. It's encrypted with your recovery passphrase. Keep it somewhere other " +
                    "than this phone, like a USB drive or another device.",
                isError = false,
            )
        } catch (e: Exception) {
            _notice.value = Notice("Export failed. " + BackupService.mapError(e), isError = true)
        } finally {
            _busy.value = null
        }
    }

    /** R-43: version checked from the plaintext header before asking for the passphrase. */
    fun onRestoreSource(uri: Uri) = viewModelScope.launch {
        _notice.value = null
        try {
            _dialog.value = BackupDialog.RestorePassphrase(uri, c.backup.inspect(uri))
        } catch (e: Exception) {
            _notice.value = Notice(BackupService.mapError(e), isError = true)
        }
    }

    /** R-25, R-26: decrypt into staging; the live vault is untouched until confirmed. */
    fun stage(source: Uri, passphrase: CharArray, auth: Authenticator, onFinished: (UnlockResult) -> Unit) =
        viewModelScope.launch {
            _dialog.value = null
            _busy.value = Busy("Deriving the backup key…")
            try {
                val staged = c.backup.stage(source, passphrase) { msg, p -> _busy.value = Busy(msg, p) }
                _busy.value = null
                if (c.vault.vaultExists()) {
                    _dialog.value = BackupDialog.ConfirmReplace(staged, c.backup.existingDocumentCount())
                } else {
                    commit(staged, auth, onFinished)
                }
            } catch (e: Exception) {
                _notice.value = Notice("Restore failed. " + BackupService.mapError(e), isError = true)
            } finally {
                _busy.value = null
            }
        }

    /** R-44 */
    fun confirmReplace(staged: StagedRestore, auth: Authenticator, onFinished: (UnlockResult) -> Unit) =
        viewModelScope.launch {
            _dialog.value = null
            commit(staged, auth, onFinished)
        }

    fun declineReplace(staged: StagedRestore) {
        _dialog.value = null
        c.backup.discard(staged)
        _notice.value = Notice("Restore canceled. Your vault was not changed.", isError = false)
    }

    private suspend fun commit(staged: StagedRestore, auth: Authenticator, onFinished: (UnlockResult) -> Unit) {
        _busy.value = Busy("Installing the restored vault…")
        try {
            val result = c.backup.commit(staged, auth)
            _busy.value = null
            onFinished(result)
        } catch (e: Exception) {
            c.backup.discard(staged)
            _notice.value = Notice("Restore failed. " + BackupService.mapError(e), isError = true)
        } finally {
            _busy.value = null
        }
    }
}
