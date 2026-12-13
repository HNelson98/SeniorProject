package com.henrynelson.urbansafe.storage

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.crypto.wipe
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException

/**
 * The backup file format (R-24, R-42, R-46): [BackupHeader] followed by one Tink Streaming
 * AEAD ciphertext, keyed by PBKDF2(passphrase, header.salt). The payload is a record stream:
 *
 *   int  payload magic "USPL"
 *   DEK  : the serialized DEK keyset
 *   IDX  : index.enc exactly as stored (already encrypted with the DEK)
 *   EMG  : emergency.enc exactly as stored
 *   DOC* : each document's stored ciphertext, with its id
 *   END
 *
 * Everything is streamed in 64 KB chunks, so a 1 GB vault never sits in memory.
 * A wrong passphrase, a modified byte, or a truncated file fails before the staged
 * vault is ever used (R-26).
 */
object BackupCodec {
    private const val PAYLOAD_MAGIC = 0x5553504C // "USPL"
    private const val REC_END = 0
    private const val REC_DEK = 1
    private const val REC_INDEX = 2
    private const val REC_EMERGENCY = 3
    private const val REC_DOC = 4
    private const val SEGMENT_SIZE = 1 shl 20
    private const val MAX_TOTAL = 1_200L * 1024 * 1024 // 1 GB vault + headroom
    private const val MAX_SMALL = 16 * 1024 * 1024

    fun export(
        out: OutputStream,
        passphrase: CharArray,
        kdf: PassphraseKdf,
        dekKeyset: ByteArray,
        source: VaultLayout,
        documentIds: List<String>,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        val salt = kdf.newSalt()
        val header = BackupHeader(BackupHeader.SUPPORTED_VERSION, kdf.iterations, salt, BackupHeader.ALGORITHM_ID)
        val headerBytes = header.encode()
        val key = kdf.deriveKey(passphrase, salt)
        try {
            out.write(headerBytes)
            val total = documentIds.sumOf { source.docFile(it).length() } +
                source.indexFile.length() + source.emergencyFile.length()
            var done = 0L
            val encrypting = streaming(key).newEncryptingStream(NonClosing(out), headerBytes)
            DataOutputStream(encrypting.buffered(CHUNK)).use { data ->
                data.writeInt(PAYLOAD_MAGIC)
                data.writeByte(REC_DEK)
                data.writeInt(dekKeyset.size)
                data.write(dekKeyset)
                for ((type, file) in listOf(REC_INDEX to source.indexFile, REC_EMERGENCY to source.emergencyFile)) {
                    if (file.exists()) {
                        data.writeByte(type)
                        data.writeLong(file.length())
                        file.inputStream().use { it.copyTo(data, CHUNK) }
                        done += file.length()
                        onProgress(done, total)
                    }
                }
                for (id in documentIds) {
                    val file = source.docFile(id)
                    data.writeByte(REC_DOC)
                    data.writeUTF(id)
                    data.writeLong(file.length())
                    file.inputStream().use { input ->
                        val buf = ByteArray(CHUNK)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            data.write(buf, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                data.writeByte(REC_END)
            }
            out.flush()
        } finally {
            key.wipe()
        }
    }

    /**
     * Decrypts [input] (positioned just after the header) into [staging].
     * @return the DEK keyset from the backup.
     * @throws BackupAuthenticationException for a wrong passphrase or modified/truncated file.
     */
    fun restore(
        input: InputStream,
        header: BackupHeader,
        headerBytes: ByteArray,
        passphrase: CharArray,
        kdf: PassphraseKdf,
        staging: VaultLayout,
        totalBytes: Long,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ): ByteArray {
        val key = try {
            kdf.deriveKey(passphrase, header.salt, header.iterations)
        } catch (e: IllegalArgumentException) {
            throw NotABackupException()
        }
        staging.root.deleteRecursively()
        staging.create()
        var dek: ByteArray? = null
        try {
            val counting = CountingInputStream(input) { onProgress(it, totalBytes) }
            val decrypting = streaming(key).newDecryptingStream(counting, headerBytes)
            DataInputStream(decrypting.buffered(CHUNK)).use { data ->
                if (data.readInt() != PAYLOAD_MAGIC) throw BackupAuthenticationException()
                var written = 0L
                loop@ while (true) {
                    when (data.readUnsignedByte()) {
                        REC_END -> break@loop

                        REC_DEK -> {
                            val size = data.readInt()
                            if (size !in 1..MAX_SMALL) throw BackupAuthenticationException()
                            dek = ByteArray(size).also { data.readFully(it) }
                        }

                        REC_INDEX -> written += copyRecord(data, staging.indexFile, MAX_SMALL.toLong())

                        REC_EMERGENCY -> written += copyRecord(data, staging.emergencyFile, MAX_SMALL.toLong())

                        REC_DOC -> {
                            val id = data.readUTF()
                            if (!VaultLayout.isValidDocId(id)) throw BackupAuthenticationException()
                            written += copyRecord(data, staging.docFile(id), MAX_TOTAL - written)
                        }

                        else -> throw BackupAuthenticationException()
                    }
                }
                // Reading to the end forces verification of the final segment (no truncation).
                if (data.read() != -1) throw BackupAuthenticationException()
            }
            return dek ?: throw BackupAuthenticationException()
        } catch (e: IOException) {
            staging.root.deleteRecursively()
            dek?.wipe()
            throw if (e is BackupAuthenticationException) e else BackupAuthenticationException(e)
        } catch (e: GeneralSecurityException) {
            staging.root.deleteRecursively()
            dek?.wipe()
            throw BackupAuthenticationException(e)
        } finally {
            key.wipe()
        }
    }

    private fun copyRecord(data: DataInputStream, target: File, limit: Long): Long {
        val size = data.readLong()
        if (size < 0 || size > limit) throw BackupAuthenticationException()
        target.parentFile?.mkdirs()
        target.outputStream().use { out ->
            val buf = ByteArray(CHUNK)
            var remaining = size
            while (remaining > 0) {
                val n = data.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                if (n < 0) throw BackupAuthenticationException()
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        return size
    }

    private fun streaming(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", 32, SEGMENT_SIZE, 0)

    private const val CHUNK = 64 * 1024

    /** Lets the encrypting stream finish its last segment without closing the caller's stream. */
    private class NonClosing(private val target: OutputStream) : OutputStream() {
        override fun write(b: Int) = target.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = target.write(b, off, len)
        override fun flush() = target.flush()
        override fun close() = target.flush()
    }

    private class CountingInputStream(input: InputStream, private val onRead: (Long) -> Unit) :
        FilterInputStream(input) {
        private var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) onRead(++count) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it > 0) {
                count += it
                onRead(count)
            }
        }
    }
}

class BackupAuthenticationException(cause: Throwable? = null) :
    IOException("Wrong passphrase, or the backup file was modified or damaged", cause)
