package com.henrynelson.urbansafe.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.henrynelson.urbansafe.AppContainer
import com.henrynelson.urbansafe.crypto.Authenticator
import com.henrynelson.urbansafe.service.RecoveryReason
import com.henrynelson.urbansafe.service.SetupResult
import com.henrynelson.urbansafe.service.UnlockResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Which top-level gate is showing. Nothing inside the vault renders unless Unlocked (R-01). */
sealed interface Gate {
    data object Setup : Gate
    data object Locked : Gate
    data class Recovery(val reason: RecoveryReason, val message: String? = null) : Gate
    data object Unlocked : Gate
}

sealed interface Dest {
    data object Home : Dest
    data class Viewer(val documentId: String) : Dest
    data object Emergency : Dest
    data object QuickAccess : Dest
    data object Settings : Dest
    data object Restore : Dest // from Setup, before any vault exists
}

class AppViewModel(private val c: AppContainer) : ViewModel() {

    private val _gate = MutableStateFlow(initialGate())
    val gate: StateFlow<Gate> = _gate.asStateFlow()

    private val _dest = MutableStateFlow<Dest>(Dest.Home)
    val dest: StateFlow<Dest> = _dest.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var openQuickAccessAfterUnlock = false

    init {
        // Auto-lock (R-03) can happen at any time; fall back to the lock screen when it does.
        viewModelScope.launch {
            c.session.unlocked.drop(1).collect { unlocked ->
                if (!unlocked) {
                    _dest.value = Dest.Home
                    if (_gate.value is Gate.Unlocked) _gate.value = initialGate()
                }
            }
        }
    }

    private fun initialGate(): Gate = when {
        !c.vault.vaultExists() -> Gate.Setup
        c.session.isUnlocked() -> Gate.Unlocked
        else -> Gate.Locked
    }

    fun clearMessage() {
        _message.value = null
    }

    fun createVault(passphrase: CharArray, auth: Authenticator) = viewModelScope.launch {
        _message.value = null
        try {
            when (val r = c.vault.createVault(passphrase, auth) { _busy.value = it }) {
                SetupResult.Created -> enterVault()
                is SetupResult.Error -> _message.value = r.message
            }
        } finally {
            _busy.value = null
        }
    }

    fun unlock(auth: Authenticator, quickAccess: Boolean) = viewModelScope.launch {
        _message.value = null
        openQuickAccessAfterUnlock = quickAccess
        handle(c.vault.unlock(auth))
    }

    fun recover(passphrase: CharArray, auth: Authenticator) = viewModelScope.launch {
        _message.value = null
        try {
            handle(c.vault.recover(passphrase, auth) { _busy.value = it })
        } finally {
            _busy.value = null
        }
    }

    fun handle(result: UnlockResult) {
        when (result) {
            UnlockResult.Unlocked -> enterVault()
            is UnlockResult.Locked -> {
                _gate.value = Gate.Locked
                _message.value = result.message
            }
            is UnlockResult.NeedsRecovery -> _gate.value = Gate.Recovery(result.reason, result.message)
            UnlockResult.WrongPassphrase -> _message.value = "That passphrase is incorrect. The vault is still locked."
        }
    }

    private fun enterVault() {
        _gate.value = Gate.Unlocked
        _dest.value = if (openQuickAccessAfterUnlock) Dest.QuickAccess else Dest.Home
        openQuickAccessAfterUnlock = false
    }

    fun usePassphrase() {
        _message.value = null
        _gate.value = Gate.Recovery(RecoveryReason.USER_CHOSE)
    }

    fun cancelRecovery() {
        _message.value = null
        _gate.value = if (c.vault.vaultExists()) Gate.Locked else Gate.Setup
    }

    fun navigate(dest: Dest) {
        _dest.value = dest
    }

    fun lock() = c.vault.lock()

    fun eraseVault() {
        c.vault.eraseVault()
        _dest.value = Dest.Home
        _gate.value = Gate.Setup
    }

    fun restoreFinished(result: UnlockResult) {
        _dest.value = Dest.Home
        handle(result)
    }
}
