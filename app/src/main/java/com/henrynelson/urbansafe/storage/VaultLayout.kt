package com.henrynelson.urbansafe.storage

import java.io.File
import java.io.IOException

/**
 * Where vault files live in app-private storage (SRS 3.3). The same layout is used for the
 * live vault and for the restore staging area, so a restore is a directory swap.
 *
 *   vault/keys/dek.keystore   DEK copy 1, wrapped by the Keystore key
 *   vault/keys/dek.recovery   DEK copy 2, wrapped by the passphrase key (+ salt, iterations)
 *   vault/index.enc           names, categories, sizes (encrypted with the DEK)
 *   vault/emergency.enc       emergency information (encrypted with the DEK)
 *   vault/docs/<random>.bin   one ciphertext file per document, random name
 */
class VaultLayout(val root: File) {
    val keysDir = File(root, "keys")
    val keystoreWrappedDek = File(keysDir, "dek.keystore")
    val recoveryWrappedDek = File(keysDir, "dek.recovery")
    val indexFile = File(root, "index.enc")
    val emergencyFile = File(root, "emergency.enc")
    val docsDir = File(root, "docs")

    fun docFile(id: String): File {
        require(isValidDocId(id)) { "Invalid document id" }
        return File(docsDir, "$id.bin")
    }

    fun create() {
        keysDir.mkdirs()
        docsDir.mkdirs()
    }

    companion object {
        private val DOC_ID = Regex("^[0-9a-f]{32}$")
        fun isValidDocId(id: String) = DOC_ID.matches(id)
    }
}

class VaultPaths(filesDir: File, val cacheDir: File) {
    val vault = VaultLayout(File(filesDir, "vault"))
    val staging = VaultLayout(File(filesDir, "restore-staging"))
    val previous = File(filesDir, "vault-previous")
    val viewTempDir = File(cacheDir, "view")

    /** R-44: swap the staged vault in, all or nothing. */
    fun replaceVaultWithStaging() {
        previous.deleteRecursively()
        if (vault.root.exists() && !vault.root.renameTo(previous)) throw IOException("Could not move old vault")
        if (!staging.root.renameTo(vault.root)) {
            previous.renameTo(vault.root) // roll back
            throw IOException("Could not install restored vault")
        }
        previous.deleteRecursively()
    }
}

/** Write to a sibling temp file, then rename, so a crash never leaves a half-written file. */
fun File.writeAtomically(bytes: ByteArray) {
    val tmp = File(parentFile, "$name.tmp")
    tmp.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }
    if (!tmp.renameTo(this)) {
        tmp.delete()
        throw IOException("Could not save $name")
    }
}
