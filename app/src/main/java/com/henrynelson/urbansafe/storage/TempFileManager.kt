package com.henrynelson.urbansafe.storage

import java.io.File
import java.util.UUID

/**
 * Plaintext only ever touches disk in [VaultPaths.viewTempDir] (PDF viewing needs a seekable
 * file) and briefly in the scanner's cache. Both are removed on close, on lock and at
 * every launch (R-13, R-15, R-34).
 */
class TempFileManager(private val paths: VaultPaths) {

    fun createViewTemp(): File {
        paths.viewTempDir.mkdirs()
        return File(paths.viewTempDir, UUID.randomUUID().toString())
    }

    fun delete(file: File?) {
        file?.delete()
    }

    fun purgeViewTemps() {
        paths.viewTempDir.deleteRecursively()
    }

    /** Removes everything in the app cache: viewer temps and the ML Kit scanner's output. */
    fun purgeCache() {
        paths.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    /** At launch: leftovers from a force-stop, and any interrupted restore. */
    fun purgeAll() {
        purgeCache()
        paths.staging.root.deleteRecursively()
        paths.previous.deleteRecursively()
    }
}
