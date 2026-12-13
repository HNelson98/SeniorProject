package com.henrynelson.urbansafe.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.henrynelson.urbansafe.appContainer
import com.henrynelson.urbansafe.crypto.Authenticator
import com.henrynelson.urbansafe.ui.backup.BackupScreen
import com.henrynelson.urbansafe.ui.components.BusyOverlay
import com.henrynelson.urbansafe.ui.emergency.EmergencyEditorScreen
import com.henrynelson.urbansafe.ui.emergency.QuickAccessScreen
import com.henrynelson.urbansafe.ui.lock.LockScreen
import com.henrynelson.urbansafe.ui.lock.RecoveryScreen
import com.henrynelson.urbansafe.ui.setup.SetupScreen
import com.henrynelson.urbansafe.ui.vault.VaultListScreen
import com.henrynelson.urbansafe.ui.viewer.ViewerScreen

val LocalAuthenticator = staticCompositionLocalOf<Authenticator> { error("No Authenticator") }

/** Single-activity navigation. The gate is checked first, so vault screens need a session. */
@Composable
fun AppRoot() {
    val container = LocalContext.current.appContainer
    val vm: AppViewModel = viewModel { AppViewModel(container) }
    val gate by vm.gate.collectAsStateWithLifecycle()
    val dest by vm.dest.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize()) {
        when (val g = gate) {
            Gate.Setup -> if (dest == Dest.Restore) {
                BackHandler { vm.navigate(Dest.Home) }
                BackupScreen(
                    restoreOnly = true,
                    onBack = { vm.navigate(Dest.Home) },
                    onRestoreFinished = vm::restoreFinished,
                    onErase = {},
                )
            } else {
                SetupScreen(vm, onRestore = { vm.navigate(Dest.Restore) })
            }
            Gate.Locked -> LockScreen(vm)
            is Gate.Recovery -> RecoveryScreen(vm, g)
            Gate.Unlocked -> UnlockedContent(vm, dest)
        }
        busy?.let { BusyOverlay(it) }
    }
}

@Composable
private fun UnlockedContent(vm: AppViewModel, dest: Dest) {
    val home = { vm.navigate(Dest.Home) }
    if (dest != Dest.Home) BackHandler(onBack = home)
    when (dest) {
        Dest.Home, Dest.Restore -> VaultListScreen(
            onOpen = { vm.navigate(Dest.Viewer(it)) },
            onQuickAccess = { vm.navigate(Dest.QuickAccess) },
            onEmergency = { vm.navigate(Dest.Emergency) },
            onSettings = { vm.navigate(Dest.Settings) },
            onLock = vm::lock,
        )
        is Dest.Viewer -> ViewerScreen(documentId = dest.documentId, onClose = home)
        Dest.Emergency -> EmergencyEditorScreen(onBack = home, onQuickAccess = { vm.navigate(Dest.QuickAccess) })
        Dest.QuickAccess -> QuickAccessScreen(onClose = home, onEdit = { vm.navigate(Dest.Emergency) })
        Dest.Settings -> BackupScreen(
            restoreOnly = false,
            onBack = home,
            onRestoreFinished = vm::restoreFinished,
            onErase = vm::eraseVault,
        )
    }
}
