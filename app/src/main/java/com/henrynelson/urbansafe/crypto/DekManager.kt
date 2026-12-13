package com.henrynelson.urbansafe.crypto

import com.henrynelson.urbansafe.storage.VaultLayout
import com.henrynelson.urbansafe.storage.writeAtomically
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import javax.crypto.Cipher

/**
 * The only component that sees both DEK wrappers (design doc 5.2).
 *
 * DEK copy 1: wrapped by the Keystore key inside BiometricPrompt (R-06).
 * DEK copy 2: wrapped by the PBKDF2 passphrase key (R-07), used for R-31 recovery and restore.
 */
class DekManager(
    private val keystore: KeystoreManager,
    private val kdf: PassphraseKdf,
) {
    data class KeystoreWrapped(val iv: ByteArray, val ciphertext: ByteArray)

    fun vaultExists(layout: VaultLayout): Boolean = layout.recoveryWrappedDek.exists()

    fun readKeystoreWrapped(layout: VaultLayout): KeystoreWrapped? {
        val file = layout.keystoreWrappedDek
        if (!file.exists()) return null
        val input = DataInputStream(ByteArrayInputStream(file.readBytes()))
        if (input.readUnsignedByte() != KEYSTORE_FILE_VERSION) throw IOException("Unknown key file version")
        val iv = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        return KeystoreWrapped(iv, input.readBytes())
    }

    /** Creates a fresh Keystore key and returns its encrypt cipher, ready for BiometricPrompt. */
    fun prepareKeystoreWrap(layout: VaultLayout): Cipher {
        layout.keystoreWrappedDek.delete()
        keystore.createKey()
        return keystore.encryptCipher()
    }

    /** Call with the cipher returned by a successful BiometricPrompt. */
    fun completeKeystoreWrap(layout: VaultLayout, authenticatedCipher: Cipher, dek: ByteArray) {
        authenticatedCipher.updateAAD(KEYSTORE_AD)
        val ciphertext = authenticatedCipher.doFinal(dek)
        val iv = authenticatedCipher.iv
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeByte(KEYSTORE_FILE_VERSION)
            it.writeByte(iv.size)
            it.write(iv)
            it.write(ciphertext)
        }
        layout.keysDir.mkdirs()
        layout.keystoreWrappedDek.writeAtomically(out.toByteArray())
    }

    fun unwrapWithKeystore(authenticatedCipher: Cipher, wrapped: KeystoreWrapped): ByteArray {
        authenticatedCipher.updateAAD(KEYSTORE_AD)
        return authenticatedCipher.doFinal(wrapped.ciphertext)
    }

    fun createRecoveryFile(layout: VaultLayout, dek: ByteArray, passphrase: CharArray) {
        val bytes = RecoveryKeyFile.create(dek, passphrase, kdf)
        layout.keysDir.mkdirs()
        layout.recoveryWrappedDek.writeAtomically(bytes)
    }

    /** @throws WrongPassphraseException */
    fun recoverWithPassphrase(layout: VaultLayout, passphrase: CharArray): ByteArray =
        RecoveryKeyFile.open(layout.recoveryWrappedDek.readBytes(), passphrase, kdf)

    companion object {
        private const val KEYSTORE_FILE_VERSION = 1
        private val KEYSTORE_AD = "urbansafe:dek-keystore:v1".toByteArray()
    }
}
