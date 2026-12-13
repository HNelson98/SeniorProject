package com.henrynelson.urbansafe.service

import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.IntegrityException
import com.henrynelson.urbansafe.storage.Category
import com.henrynelson.urbansafe.storage.DocumentEntry
import com.henrynelson.urbansafe.storage.TempFileManager
import com.henrynelson.urbansafe.storage.VaultJson
import com.henrynelson.urbansafe.storage.VaultPaths
import com.henrynelson.urbansafe.storage.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom

/**
 * Encrypted documents and their encrypted index (R-09 to R-19, R-36 to R-40).
 * All methods are blocking; call them from Dispatchers.IO.
 */
class DocumentRepository(
    private val paths: VaultPaths,
    private val session: SessionManager,
    private val tempFiles: TempFileManager,
) {
    private val mutex = Mutex()
    private val random = SecureRandom()
    private val _documents = MutableStateFlow<List<DocumentEntry>>(emptyList())
    val documents: StateFlow<List<DocumentEntry>> = _documents.asStateFlow()

    init {
        session.addLockListener { _documents.value = emptyList() }
    }

    private val layout get() = paths.vault

    fun load() {
        val crypto = session.requireCrypto()
        val file = layout.indexFile
        _documents.value = if (file.exists()) {
            VaultJson.decodeDocuments(crypto.decryptBytes(file.readBytes(), CryptoService.AD_INDEX))
        } else {
            emptyList()
        }
    }

    fun find(id: String): DocumentEntry? = _documents.value.firstOrNull { it.id == id }

    fun vaultBytes(): Long = _documents.value.sumOf { it.storedSize }

    /**
     * Streams [source] through AES-256-GCM into a new random-named file (R-12).
     * Nothing plaintext is written. Limits are enforced while streaming, not just from the
     * declared size, so a lying content provider cannot exceed them (R-37, R-38).
     */
    suspend fun import(
        source: InputStream,
        declaredSize: Long?,
        name: String,
        category: Category,
        onProgress: (Long) -> Unit = {},
    ): DocumentEntry = mutex.withLock {
        val crypto = session.requireCrypto()
        if (declaredSize != null) checkLimits(declaredSize)
        val input = BufferedInputStream(source, CHUNK)
        val mime = sniffType(input) ?: throw ImportException(
            "UrbanSafe stores PDF, JPEG and PNG files. This file is a different type.",
        )
        val id = newId()
        val target = layout.docFile(id)
        layout.docsDir.mkdirs()
        var plainSize = 0L
        try {
            crypto.encryptingStream(target.outputStream(), CryptoService.associatedDataForDocument(id)).use { out ->
                val buf = ByteArray(CHUNK)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    plainSize += n
                    if (plainSize > MAX_DOCUMENT) throw ImportException(tooLargeMessage())
                    out.write(buf, 0, n)
                    onProgress(plainSize)
                }
            }
            if (plainSize == 0L) throw ImportException("The file is empty.")
            checkLimits(plainSize)
            val entry = DocumentEntry(
                id = id,
                name = name.trim().ifEmpty { "Untitled" },
                category = category,
                mimeType = mime,
                plainSize = plainSize,
                storedSize = target.length(),
                addedAt = System.currentTimeMillis(),
            )
            saveIndex(crypto, _documents.value + entry)
            entry
        } catch (e: Throwable) {
            target.delete()
            throw e
        } finally {
            input.close()
        }
    }

    private fun checkLimits(size: Long) {
        if (size > MAX_DOCUMENT) throw ImportException(tooLargeMessage())
        if (vaultBytes() + size > MAX_VAULT) {
            throw ImportException("This file would make the vault larger than 1 GB. Delete documents to make room.")
        }
    }

    private fun tooLargeMessage() = "This file is larger than 100 MB, the limit for one document."

    /** Reads and verifies every segment; nothing is rendered unless this succeeds (R-19). */
    fun verify(entry: DocumentEntry) {
        openDecrypted(entry).use { input ->
            val buf = ByteArray(CHUNK)
            while (input.read(buf) >= 0) Unit
        }
    }

    fun openDecrypted(entry: DocumentEntry): InputStream {
        val crypto = session.requireCrypto()
        return IntegrityMappingStream(
            crypto.decryptingStream(
                layout.docFile(entry.id).inputStream(),
                CryptoService.associatedDataForDocument(entry.id),
            ),
        )
    }

    /** For the PDF viewer only. The caller deletes the file when the viewer closes (R-15). */
    fun decryptToTemp(entry: DocumentEntry): File {
        val temp = tempFiles.createViewTemp()
        try {
            openDecrypted(entry).use { input -> temp.outputStream().use { input.copyTo(it, CHUNK) } }
            return temp
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }

    suspend fun update(id: String, name: String, category: Category) = mutex.withLock {
        val crypto = session.requireCrypto()
        saveIndex(
            crypto,
            _documents.value.map {
                if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, category = category) else it
            },
        )
    }

    /** R-17: removes the index entry first, then the ciphertext file. */
    suspend fun delete(id: String) = mutex.withLock {
        val crypto = session.requireCrypto()
        saveIndex(crypto, _documents.value.filterNot { it.id == id })
        layout.docFile(id).delete()
    }

    fun writeEmptyIndex(crypto: CryptoService, target: File) {
        target.parentFile?.mkdirs()
        target.writeAtomically(crypto.encryptBytes(VaultJson.encodeDocuments(emptyList()), CryptoService.AD_INDEX))
    }

    private fun saveIndex(crypto: CryptoService, entries: List<DocumentEntry>) {
        layout.indexFile.writeAtomically(crypto.encryptBytes(VaultJson.encodeDocuments(entries), CryptoService.AD_INDEX))
        _documents.value = entries
    }

    private fun newId(): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Identify by file signature, not by the name or the provider's MIME type. */
    private fun sniffType(input: BufferedInputStream): String? {
        input.mark(8)
        val head = ByteArray(8)
        val n = input.read(head)
        input.reset()
        if (n < 4) return null
        return when {
            head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
                head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte() -> DocumentEntry.MIME_PDF
            head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> DocumentEntry.MIME_JPEG
            head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() &&
                head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte() -> DocumentEntry.MIME_PNG
            else -> null
        }
    }

    /** Tink reports a bad tag as an IOException; surface it as an integrity error. */
    private class IntegrityMappingStream(private val inner: InputStream) : InputStream() {
        override fun read(): Int = guard { inner.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = guard { inner.read(b, off, len) }
        override fun close() = inner.close()
        private inline fun <T> guard(block: () -> T): T = try {
            block()
        } catch (e: IOException) {
            throw IntegrityIOException(IntegrityException(e))
        } catch (e: GeneralSecurityException) {
            throw IntegrityIOException(IntegrityException(e))
        }
    }

    companion object {
        const val MAX_DOCUMENT = 100L * 1024 * 1024 // R-36, R-37
        const val MAX_VAULT = 1024L * 1024 * 1024 // R-38
        private const val CHUNK = 64 * 1024
    }
}

class ImportException(message: String) : Exception(message)

/** An IOException carrying an [IntegrityException], so streams can propagate it. */
class IntegrityIOException(val integrity: IntegrityException) : IOException(integrity.message, integrity)
