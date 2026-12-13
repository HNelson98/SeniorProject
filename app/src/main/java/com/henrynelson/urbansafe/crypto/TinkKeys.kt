package com.henrynelson.urbansafe.crypto

import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.streamingaead.StreamingAeadConfig

/**
 * The DEK is a Tink keyset holding one random 256-bit AES-GCM-HKDF streaming key (R-05).
 * Its serialized bytes exist in plaintext only in memory, and only while unlocking.
 */
object TinkKeys {
    private const val DEK_TEMPLATE = "AES256_GCM_HKDF_1MB"

    @Volatile private var registered = false

    fun register() {
        if (registered) return
        synchronized(this) {
            if (!registered) {
                AeadConfig.register()
                StreamingAeadConfig.register()
                registered = true
            }
        }
    }

    fun newDekKeyset(): ByteArray {
        register()
        val handle = KeysetHandle.generateNew(KeyTemplates.get(DEK_TEMPLATE))
        return TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get())
    }

    fun parseDekKeyset(bytes: ByteArray): KeysetHandle {
        register()
        return TinkProtoKeysetFormat.parseKeyset(bytes, InsecureSecretKeyAccess.get())
    }
}

/** Best-effort zeroing; the runtime may still hold copies (SRS 1.6 limitation). */
fun ByteArray.wipe() = fill(0)
fun CharArray.wipe() = fill('\u0000')
