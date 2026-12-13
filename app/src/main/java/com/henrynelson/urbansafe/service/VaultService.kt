package com.henrynelson.urbansafe.service

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.henrynelson.urbansafe.crypto.AuthOutcome
import com.henrynelson.urbansafe.crypto.AuthRequest
import com.henrynelson.urbansafe.crypto.Authenticator
import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.DekManager
import com.henrynelson.urbansafe.crypto.KeySecurityLevel
import com.henrynelson.urbansafe.crypto.KeystoreManager
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.crypto.TinkKeys
import com.henrynelson.urbansafe.crypto.WrongPassphraseException
import com.henrynelson.urbansafe.crypto.wipe
import com.henrynelson.urbansafe.storage.VaultLayout
import com.henrynelson.urbansafe.storage.VaultPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import javax.crypto.Cipher

/** Orchestrates setup, unlock, key recovery and vault deletion (design doc 6.1, 6.2). */
class VaultService(
    private val paths: VaultPaths,
    private val dekManager: DekManager,
    private val keystore: KeystoreManager,
    private val session: SessionManager,
    private val documents: DocumentRepository,
    private val emergency: EmergencyInfoRepository,
) {
    fun vaultExists(): Boolean = dekManager.vaultExists(paths.vault)

    fun keySecurityLevel(): KeySecurityLevel = runCatching { keystore.securityLevel() }
        .getOrDefault(KeySecurityLevel.UNKNOWN)

    /**
     * R-05 to R-08. Generates the DEK, wraps it with the passphrase key, then with a new
     * Keystore key inside BiometricPrompt. Files are written only after both succeed; any
     * failure deletes the Keystore key and leaves no vault behind.
     */
    suspend fun createVault(passphrase: CharArray, auth: Authenticator, onStage: (String) -> Unit): SetupResult {
        if (passphrase.size < PassphraseKdf.MIN_PASSPHRASE_LENGTH) {
            return SetupResult.Error("Passphrase must be at least ${PassphraseKdf.MIN_PASSPHRASE_LENGTH} characters.")
        }
        val layout = paths.vault
        val dek = TinkKeys.newDekKeyset()
        try {
            onStage("Deriving your recovery key…")
            withContext(Dispatchers.Default) {
                layout.root.deleteRecursively()
                layout.create()
                dekManager.createRecoveryFile(layout, dek, passphrase)
            }
            onStage("Protecting the vault key with Android Keystore…")
            val cipher = withContext(Dispatchers.IO) { dekManager.prepareKeystoreWrap(layout) }
            return when (val outcome = auth.authenticate(SETUP_PROMPT, cipher)) {
                is AuthOutcome.Success -> {
                    withContext(Dispatchers.IO) {
                        dekManager.completeKeystoreWrap(layout, outcome.cipher, dek)
                        val crypto = CryptoService(TinkKeys.parseDekKeyset(dek))
                        documents.writeEmptyIndex(crypto, layout.indexFile)
                        emergency.writeEmpty(crypto, layout.emergencyFile)
                        openSession(dek.copyOf())
                    }
                    SetupResult.Created
                }
                else -> {
                    rollback(layout)
                    SetupResult.Error(outcome.describe("Vault creation was canceled. Nothing was saved."))
                }
            }
        } catch (e: Exception) {
            rollback(layout)
            return SetupResult.Error("Vault creation failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            dek.wipe()
            passphrase.wipe()
        }
    }

    private fun rollback(layout: VaultLayout) {
        keystore.deleteKey()
        layout.root.deleteRecursively()
    }

    /** R-01, R-02, R-31. */
    suspend fun unlock(auth: Authenticator): UnlockResult {
        val layout = paths.vault
        val wrapped = withContext(Dispatchers.IO) { runCatching { dekManager.readKeystoreWrapped(layout) }.getOrNull() }
            ?: return UnlockResult.NeedsRecovery(RecoveryReason.KEY_MISSING)
        val cipher: Cipher = try {
            keystore.decryptCipher(wrapped.iv)
        } catch (e: KeyPermanentlyInvalidatedException) {
            return UnlockResult.NeedsRecovery(RecoveryReason.KEY_INVALIDATED)
        } catch (e: GeneralSecurityException) {
            return UnlockResult.NeedsRecovery(RecoveryReason.KEY_MISSING)
        }
        return when (val outcome = auth.authenticate(UNLOCK_PROMPT, cipher)) {
            is AuthOutcome.Success -> try {
                val dek = dekManager.unwrapWithKeystore(outcome.cipher, wrapped)
                withContext(Dispatchers.IO) { openSession(dek) }
                UnlockResult.Unlocked
            } catch (e: GeneralSecurityException) {
                UnlockResult.NeedsRecovery(RecoveryReason.KEY_MISSING)
            }
            AuthOutcome.UsePassphrase -> UnlockResult.NeedsRecovery(RecoveryReason.USER_CHOSE)
            AuthOutcome.Canceled -> UnlockResult.Locked("Authentication canceled. The vault is still locked.")
            is AuthOutcome.Error -> UnlockResult.Locked(outcome.message)
        }
    }

    /**
     * R-31, R-32, R-47: recover the DEK from the passphrase copy, create a new Keystore key,
     * and re-wrap copy 1 so biometric unlock works again with the new enrollment.
     */
    suspend fun recover(passphrase: CharArray, auth: Authenticator, onStage: (String) -> Unit): UnlockResult {
        val layout = paths.vault
        val dek = try {
            onStage("Checking your recovery passphrase…")
            withContext(Dispatchers.Default) { dekManager.recoverWithPassphrase(layout, passphrase) }
        } catch (e: WrongPassphraseException) {
            return UnlockResult.WrongPassphrase
        } catch (e: Exception) {
            return UnlockResult.Locked("The recovery key file could not be read: ${e.message}")
        } finally {
            passphrase.wipe()
        }
        try {
            onStage("Creating a new Keystore key…")
            val cipher = withContext(Dispatchers.IO) { dekManager.prepareKeystoreWrap(layout) }
            return when (val outcome = auth.authenticate(REWRAP_PROMPT, cipher)) {
                is AuthOutcome.Success -> {
                    withContext(Dispatchers.IO) {
                        dekManager.completeKeystoreWrap(layout, outcome.cipher, dek)
                        openSession(dek.copyOf())
                    }
                    UnlockResult.Unlocked
                }
                AuthOutcome.UsePassphrase -> {
                    // Android 9-10 without a usable biometric: unlock for this session only.
                    withContext(Dispatchers.IO) { openSession(dek.copyOf()) }
                    UnlockResult.Unlocked
                }
                else -> UnlockResult.NeedsRecovery(RecoveryReason.KEY_MISSING, outcome.describe("Canceled."))
            }
        } finally {
            dek.wipe()
        }
    }

    /** Shared by unlock, recovery, setup and restore. */
    fun openSession(dek: ByteArray) {
        session.open(dek)
        documents.load()
        emergency.load()
    }

    /** Wraps a restored DEK with a fresh Keystore key (design doc 6.6). */
    suspend fun rewrapAfterRestore(dek: ByteArray, auth: Authenticator): UnlockResult {
        val layout = paths.vault
        try {
            val cipher = withContext(Dispatchers.IO) { dekManager.prepareKeystoreWrap(layout) }
            return when (val outcome = auth.authenticate(REWRAP_PROMPT, cipher)) {
                is AuthOutcome.Success -> {
                    withContext(Dispatchers.IO) {
                        dekManager.completeKeystoreWrap(layout, outcome.cipher, dek)
                        openSession(dek.copyOf())
                    }
                    UnlockResult.Unlocked
                }
                else -> UnlockResult.NeedsRecovery(
                    RecoveryReason.KEY_MISSING,
                    "Backup restored. Enter your passphrase to finish setting up biometric unlock.",
                )
            }
        } finally {
            dek.wipe()
        }
    }

    fun lock() = session.lock()

    /** Erases the vault and its Keystore key. Irreversible; the UI confirms first. */
    fun eraseVault() {
        session.lock()
        keystore.deleteKey()
        paths.vault.root.deleteRecursively()
    }

    private fun AuthOutcome.describe(canceled: String) = when (this) {
        is AuthOutcome.Error -> message
        else -> canceled
    }

    companion object {
        val SETUP_PROMPT = AuthRequest("Protect your vault", "Confirm it's you to create the vault key")
        val UNLOCK_PROMPT = AuthRequest("Unlock UrbanSafe", "Confirm it's you to open your vault")
        val REWRAP_PROMPT = AuthRequest("Set up unlock", "Confirm it's you to protect the vault key")
    }
}

sealed interface SetupResult {
    data object Created : SetupResult
    data class Error(val message: String) : SetupResult
}

enum class RecoveryReason { KEY_INVALIDATED, KEY_MISSING, USER_CHOSE }

sealed interface UnlockResult {
    data object Unlocked : UnlockResult
    data class Locked(val message: String) : UnlockResult
    data class NeedsRecovery(val reason: RecoveryReason, val message: String? = null) : UnlockResult
    data object WrongPassphrase : UnlockResult
}
