package com.henrynelson.urbansafe.service

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.henrynelson.urbansafe.crypto.Authenticator
import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.DekManager
import com.henrynelson.urbansafe.crypto.KeystoreManager
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.crypto.TinkKeys
import com.henrynelson.urbansafe.crypto.WrongPassphraseException
import com.henrynelson.urbansafe.crypto.wipe
import com.henrynelson.urbansafe.storage.BackupCodec
import com.henrynelson.urbansafe.storage.BackupHeader
import com.henrynelson.urbansafe.storage.VaultJson
import com.henrynelson.urbansafe.storage.VaultPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.IOException

/** Encrypted backup export and restore (R-24 to R-26, R-42 to R-46; design doc 6.5, 6.6). */
class BackupService(
    private val resolver: ContentResolver,
    private val paths: VaultPaths,
    private val dekManager: DekManager,
    private val keystore: KeystoreManager,
    private val kdf: PassphraseKdf,
    private val session: SessionManager,
    private val documents: DocumentRepository,
    private val vault: VaultService,
) {
    /**
     * Verifies the passphrase against the vault's recovery copy (so the backup is always
     * protected by the real recovery passphrase), then streams the backup to [target].
     */
    suspend fun export(target: Uri, passphrase: CharArray, onProgress: (String, Float?) -> Unit) =
        withContext(Dispatchers.IO) {
            session.requireCrypto()
            var dek: ByteArray? = null
            try {
                onProgress("Checking your recovery passphrase…", null)
                val recovered = dekManager.recoverWithPassphrase(paths.vault, passphrase)
                dek = recovered
                onProgress("Deriving the backup key…", null)
                val ids = documents.documents.value.map { it.id }
                val out = resolver.openOutputStream(target, "w") ?: throw IOException("Could not open the file")
                out.use {
                    BackupCodec.export(it, passphrase, kdf, recovered, paths.vault, ids) { done, total ->
                        onProgress("Encrypting backup…", if (total > 0) done.toFloat() / total else null)
                    }
                }
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, target) }
                throw e
            } finally {
                dek?.wipe()
                passphrase.wipe()
            }
        }

    /** Reads only the plaintext header, so the version is checked before asking for anything (R-43). */
    suspend fun inspect(source: Uri): BackupHeader = withContext(Dispatchers.IO) {
        val input = resolver.openInputStream(source) ?: throw IOException("Could not open the file")
        input.use { BackupHeader.read(it).first }
    }

    /**
     * Decrypts the backup into the staging area and verifies it. The live vault is not touched
     * (R-26). Returns a [StagedRestore] that the user must confirm before it replaces anything.
     */
    suspend fun stage(source: Uri, passphrase: CharArray, onProgress: (String, Float?) -> Unit): StagedRestore =
        withContext(Dispatchers.IO) {
            val total = querySize(source)
            var dek: ByteArray? = null
            try {
                onProgress("Deriving the backup key…", null)
                val raw = resolver.openInputStream(source) ?: throw IOException("Could not open the file")
                BufferedInputStream(raw, 64 * 1024).use { input ->
                    val (header, headerBytes) = BackupHeader.read(input)
                    dek = BackupCodec.restore(input, header, headerBytes, passphrase, kdf, paths.staging, total) { d, t ->
                        onProgress("Decrypting and verifying…", if (t > 0) d.toFloat() / t else null)
                    }
                }
                val restoredDek = dek!!
                onProgress("Checking the restored vault…", null)
                val crypto = CryptoService(TinkKeys.parseDekKeyset(restoredDek.copyOf()))
                val docs = if (paths.staging.indexFile.exists()) {
                    VaultJson.decodeDocuments(crypto.decryptBytes(paths.staging.indexFile.readBytes(), CryptoService.AD_INDEX))
                } else {
                    emptyList()
                }
                val missing = docs.filterNot { paths.staging.docFile(it.id).exists() }
                if (missing.isNotEmpty()) throw IOException("The backup is missing ${missing.size} document(s)")
                val entries = if (paths.staging.emergencyFile.exists()) {
                    VaultJson.decodeEmergency(
                        crypto.decryptBytes(paths.staging.emergencyFile.readBytes(), CryptoService.AD_EMERGENCY),
                    ).size
                } else {
                    0
                }
                onProgress("Setting up the recovery key…", null)
                dekManager.createRecoveryFile(paths.staging, restoredDek, passphrase)
                StagedRestore(restoredDek, docs.size, entries)
            } catch (e: Exception) {
                paths.staging.root.deleteRecursively()
                dek?.wipe()
                throw e
            } finally {
                passphrase.wipe()
            }
        }

    fun discard(staged: StagedRestore?) {
        paths.staging.root.deleteRecursively()
        staged?.dek?.wipe()
    }

    /** R-44: called only after the user confirms. Swaps the vault in, then re-wraps the DEK. */
    suspend fun commit(staged: StagedRestore, auth: Authenticator): UnlockResult {
        withContext(Dispatchers.IO) {
            session.lock()
            keystore.deleteKey()
            paths.replaceVaultWithStaging()
        }
        return vault.rewrapAfterRestore(staged.dek, auth)
    }

    fun discardExportTarget(target: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, target) }
    }

    fun existingDocumentCount(): Int = documents.documents.value.size

    private fun querySize(uri: Uri): Long =
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L

    companion object {
        fun mapError(e: Throwable): String = when (e) {
            is WrongPassphraseException -> "That isn't your recovery passphrase."
            is com.henrynelson.urbansafe.storage.BackupAuthenticationException ->
                "Wrong passphrase, or the backup file was modified or damaged. Nothing was changed."
            is com.henrynelson.urbansafe.storage.UnsupportedBackupVersionException -> e.message!!
            is com.henrynelson.urbansafe.storage.NotABackupException -> e.message!!
            is VaultLockedException -> "The vault locked. Unlock and try again."
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}

class StagedRestore(val dek: ByteArray, val documentCount: Int, val emergencyCount: Int)
