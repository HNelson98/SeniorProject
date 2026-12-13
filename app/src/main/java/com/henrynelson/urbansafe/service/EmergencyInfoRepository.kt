package com.henrynelson.urbansafe.service

import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.storage.EmergencyEntry
import com.henrynelson.urbansafe.storage.VaultJson
import com.henrynelson.urbansafe.storage.VaultPaths
import com.henrynelson.urbansafe.storage.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/** Emergency information, encrypted at rest with the DEK (R-18, R-20, R-21). */
class EmergencyInfoRepository(
    private val paths: VaultPaths,
    private val session: SessionManager,
) {
    private val mutex = Mutex()
    private val _entries = MutableStateFlow<List<EmergencyEntry>>(emptyList())
    val entries: StateFlow<List<EmergencyEntry>> = _entries.asStateFlow()

    init {
        session.addLockListener { _entries.value = emptyList() }
    }

    fun load() {
        val crypto = session.requireCrypto()
        val file = paths.vault.emergencyFile
        _entries.value = if (file.exists()) {
            VaultJson.decodeEmergency(crypto.decryptBytes(file.readBytes(), CryptoService.AD_EMERGENCY))
        } else {
            emptyList()
        }
    }

    suspend fun upsert(entry: EmergencyEntry) = mutex.withLock {
        val current = _entries.value
        val updated = if (current.any { it.id == entry.id }) {
            current.map { if (it.id == entry.id) entry else it }
        } else {
            current + entry
        }
        save(updated)
    }

    suspend fun delete(id: String) = mutex.withLock { save(_entries.value.filterNot { it.id == id }) }

    fun newId(): String = UUID.randomUUID().toString()

    fun writeEmpty(crypto: CryptoService, target: File) {
        target.parentFile?.mkdirs()
        target.writeAtomically(crypto.encryptBytes(VaultJson.encodeEmergency(emptyList()), CryptoService.AD_EMERGENCY))
    }

    private fun save(entries: List<EmergencyEntry>) {
        val crypto = session.requireCrypto()
        paths.vault.emergencyFile.writeAtomically(
            crypto.encryptBytes(VaultJson.encodeEmergency(entries), CryptoService.AD_EMERGENCY),
        )
        _entries.value = entries
    }
}
