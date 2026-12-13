package com.henrynelson.urbansafe.storage

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream

/**
 * Plaintext header at the start of every backup file (R-42). Readable in a hex viewer:
 *
 *   offset 0   4 bytes  magic "USBK"
 *   offset 4   2 bytes  format version (big-endian)       <- edit this for the R-43 test
 *   offset 6   4 bytes  PBKDF2 iteration count
 *   offset 10  1 byte   salt length (16)
 *   offset 11  16 bytes salt
 *   offset 27  1 byte   algorithm id length
 *   offset 28  n bytes  algorithm id, ASCII
 *
 * The exact header bytes are the associated data of the encrypted payload, so changing
 * any header field (other than to an unsupported version, which is refused first) makes
 * decryption fail.
 */
data class BackupHeader(
    val version: Int,
    val iterations: Int,
    val salt: ByteArray,
    val algorithmId: String,
) {
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeInt(MAGIC)
            it.writeShort(version)
            it.writeInt(iterations)
            it.writeByte(salt.size)
            it.write(salt)
            val alg = algorithmId.toByteArray(Charsets.US_ASCII)
            it.writeByte(alg.size)
            it.write(alg)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAGIC = 0x5553424B // "USBK"
        const val SUPPORTED_VERSION = 1
        const val ALGORITHM_ID = "PBKDF2-HMAC-SHA256/AES256-GCM-HKDF-1MB"

        /**
         * Reads and validates the header, consuming exactly its bytes from [input].
         * @throws NotABackupException, UnsupportedBackupVersionException
         */
        fun read(input: InputStream): Pair<BackupHeader, ByteArray> {
            val data = DataInputStream(input)
            try {
                if (data.readInt() != MAGIC) throw NotABackupException()
                val version = data.readUnsignedShort()
                if (version != SUPPORTED_VERSION) throw UnsupportedBackupVersionException(version)
                val iterations = data.readInt()
                val salt = ByteArray(data.readUnsignedByte()).also { data.readFully(it) }
                val alg = ByteArray(data.readUnsignedByte()).also { data.readFully(it) }
                val header = BackupHeader(version, iterations, salt, String(alg, Charsets.US_ASCII))
                if (header.algorithmId != ALGORITHM_ID || salt.size != 16) throw NotABackupException()
                return header to header.encode()
            } catch (e: EOFException) {
                throw NotABackupException()
            }
        }
    }

    override fun equals(other: Any?) = other is BackupHeader && encode().contentEquals(other.encode())
    override fun hashCode() = encode().contentHashCode()
}

class NotABackupException : Exception("This file is not an UrbanSafe backup")
class UnsupportedBackupVersionException(val found: Int) :
    Exception("Unsupported backup version $found. This app reads version ${BackupHeader.SUPPORTED_VERSION}.")
