package com.henrynelson.urbansafe.crypto

import com.google.crypto.tink.subtle.AesGcmJce
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * DEK copy 2: the DEK wrapped with the passphrase-derived key (R-07).
 *
 * Layout: magic "USRK" | version (1 byte) | iterations (int) | salt length (1 byte) | salt |
 * AES-256-GCM(kek, dek) from Tink's AesGcmJce (IV and tag included).
 * The salt and iteration count are stored; the passphrase is not.
 */
object RecoveryKeyFile {
    private const val MAGIC = 0x5553524B // "USRK"
    private const val VERSION = 1
    private val AD = "urbansafe:dek-recovery:v1".toByteArray()

    fun create(dek: ByteArray, passphrase: CharArray, kdf: PassphraseKdf): ByteArray {
        val salt = kdf.newSalt()
        val kek = kdf.deriveKey(passphrase, salt)
        try {
            val wrapped = AesGcmJce(kek).encrypt(dek, AD)
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use {
                it.writeInt(MAGIC)
                it.writeByte(VERSION)
                it.writeInt(kdf.iterations)
                it.writeByte(salt.size)
                it.write(salt)
                it.write(wrapped)
            }
            return out.toByteArray()
        } finally {
            kek.wipe()
        }
    }

    /** @throws WrongPassphraseException if the passphrase does not unwrap the DEK. */
    fun open(fileBytes: ByteArray, passphrase: CharArray, kdf: PassphraseKdf): ByteArray {
        val input = DataInputStream(ByteArrayInputStream(fileBytes))
        if (input.readInt() != MAGIC || input.readUnsignedByte() != VERSION) {
            throw IOException("Recovery key file is damaged")
        }
        val iterations = input.readInt()
        val salt = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        val wrapped = input.readBytes()
        val kek = try {
            kdf.deriveKey(passphrase, salt, iterations)
        } catch (e: IllegalArgumentException) {
            throw IOException("Recovery key file is damaged", e)
        }
        try {
            return AesGcmJce(kek).decrypt(wrapped, AD)
        } catch (e: GeneralSecurityException) {
            throw WrongPassphraseException()
        } finally {
            kek.wipe()
        }
    }

    fun iterationsOf(fileBytes: ByteArray): Int =
        DataInputStream(ByteArrayInputStream(fileBytes)).run {
            readInt()
            readUnsignedByte()
            readInt()
        }
}

class WrongPassphraseException : Exception("Incorrect passphrase")
