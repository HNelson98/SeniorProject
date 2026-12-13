package com.henrynelson.urbansafe.crypto

import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.StreamingAead
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException

/**
 * All encryption with the DEK goes through here (R-12, R-18).
 *
 * Uses Tink Streaming AEAD (AES-256-GCM-HKDF, 1 MB segments): every segment carries its
 * own GCM tag, so a 100 MB file is processed in fixed memory (R-36) and any modified byte
 * fails verification when its segment is read (R-19). Associated data binds each
 * ciphertext to its purpose and file name, so files cannot be swapped undetected.
 */
class CryptoService(handle: KeysetHandle) {

    @Suppress("DEPRECATION")
    private val streaming: StreamingAead = handle.getPrimitive(StreamingAead::class.java)

    fun encryptingStream(out: OutputStream, associatedData: ByteArray): OutputStream =
        streaming.newEncryptingStream(out, associatedData)

    fun decryptingStream(input: InputStream, associatedData: ByteArray): InputStream =
        streaming.newDecryptingStream(input, associatedData)

    fun encryptBytes(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream(plaintext.size + 64)
        encryptingStream(buffer, associatedData).use { it.write(plaintext) }
        return buffer.toByteArray()
    }

    /** @throws IntegrityException if the ciphertext was modified or the key is wrong. */
    fun decryptBytes(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = try {
        decryptingStream(ByteArrayInputStream(ciphertext), associatedData).use { it.readBytes() }
    } catch (e: IOException) {
        throw IntegrityException(e)
    } catch (e: GeneralSecurityException) {
        throw IntegrityException(e)
    }

    companion object {
        fun associatedDataForDocument(id: String) = "urbansafe:doc:v1:$id".toByteArray()
        val AD_INDEX = "urbansafe:index:v1".toByteArray()
        val AD_EMERGENCY = "urbansafe:emergency:v1".toByteArray()
    }
}

/** Raised when an authentication tag does not verify: modified, truncated, or wrong key. */
class IntegrityException(cause: Throwable? = null) : Exception("Integrity check failed", cause)
