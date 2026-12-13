package com.henrynelson.urbansafe.service

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.henrynelson.urbansafe.crypto.CryptoService
import com.henrynelson.urbansafe.crypto.TinkKeys
import com.henrynelson.urbansafe.crypto.wipe
import com.henrynelson.urbansafe.storage.TempFileManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Holds the unlocked DEK in memory and nowhere else, and enforces auto-lock (R-03):
 * 60 seconds in the background, or immediately when the screen turns off.
 */
class SessionManager(private val tempFiles: TempFileManager) {

    private val handler = Handler(Looper.getMainLooper())
    private val lockRunnable = Runnable { lock() }
    private val lockListeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile private var crypto: CryptoService? = null
    private var backgroundedAt: Long? = null

    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    /** Takes ownership of [dekKeyset] and wipes it once parsed. */
    fun open(dekKeyset: ByteArray) {
        try {
            crypto = CryptoService(TinkKeys.parseDekKeyset(dekKeyset))
        } finally {
            dekKeyset.wipe()
        }
        _unlocked.value = true
    }

    fun isUnlocked() = crypto != null

    fun requireCrypto(): CryptoService = crypto ?: throw VaultLockedException()

    fun addLockListener(listener: () -> Unit) {
        lockListeners += listener
    }

    fun lock() {
        handler.removeCallbacks(lockRunnable)
        backgroundedAt = null
        val wasUnlocked = crypto != null
        crypto = null
        tempFiles.purgeViewTemps()
        if (wasUnlocked) lockListeners.forEach { it() }
        _unlocked.value = false
    }

    fun onBackground() {
        if (!isUnlocked()) return
        backgroundedAt = SystemClock.elapsedRealtime()
        handler.removeCallbacks(lockRunnable)
        handler.postDelayed(lockRunnable, AUTO_LOCK_MS)
    }

    fun onForeground() {
        handler.removeCallbacks(lockRunnable)
        val since = backgroundedAt ?: return
        backgroundedAt = null
        if (SystemClock.elapsedRealtime() - since >= AUTO_LOCK_MS) lock()
    }

    fun onScreenOff() = lock()

    companion object {
        const val AUTO_LOCK_MS = 60_000L
    }
}

class VaultLockedException : IllegalStateException("The vault is locked")
