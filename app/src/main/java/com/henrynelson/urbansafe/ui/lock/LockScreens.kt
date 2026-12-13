package com.henrynelson.urbansafe.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henrynelson.urbansafe.service.RecoveryReason
import com.henrynelson.urbansafe.ui.AppViewModel
import com.henrynelson.urbansafe.ui.Gate
import com.henrynelson.urbansafe.ui.LocalAuthenticator
import com.henrynelson.urbansafe.ui.components.PassphraseField
import com.henrynelson.urbansafe.ui.theme.EmergencyRed

/** Lock screen. Quick Access is one tap plus authentication from here (R-22, R-23). */
@Composable
fun LockScreen(vm: AppViewModel) {
    val auth = LocalAuthenticator.current
    val message by vm.message.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondary) {
        Column(
            modifier = Modifier.safeDrawingPadding().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondary,
                modifier = Modifier.size(72.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "UrbanSafe",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondary,
            )
            Text(
                "Your vault is locked",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondary.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(48.dp))
            Button(
                onClick = { vm.unlock(auth, quickAccess = false) },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Unlock", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { vm.unlock(auth, quickAccess = true) },
                colors = ButtonDefaults.buttonColors(containerColor = EmergencyRed),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(Icons.Filled.Favorite, contentDescription = null)
                Text("  Emergency Quick Access", style = MaterialTheme.typography.titleMedium)
            }
            message?.let {
                Spacer(Modifier.height(24.dp))
                Text(it, color = MaterialTheme.colorScheme.onSecondary, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            TextButton(onClick = vm::usePassphrase) {
                Text("Use recovery passphrase", color = MaterialTheme.colorScheme.onSecondary)
            }
        }
    }
}

/** R-31, R-32: shown when the Keystore key was invalidated, or the user chose the passphrase. */
@Composable
fun RecoveryScreen(vm: AppViewModel, gate: Gate.Recovery) {
    val auth = LocalAuthenticator.current
    val message by vm.message.collectAsStateWithLifecycle()
    var passphrase by remember { mutableStateOf("") }

    fun submit() {
        if (passphrase.isEmpty()) return
        val chars = passphrase.toCharArray()
        passphrase = ""
        vm.recover(chars, auth)
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
            Text(
                when (gate.reason) {
                    RecoveryReason.KEY_INVALIDATED -> "Your unlock method changed"
                    RecoveryReason.KEY_MISSING -> "Finish setting up unlock"
                    RecoveryReason.USER_CHOSE -> "Unlock with passphrase"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                gate.message ?: when (gate.reason) {
                    RecoveryReason.KEY_INVALIDATED ->
                        "A new fingerprint or face was added to this phone, so Android retired the old vault " +
                            "key to protect you. Enter your recovery passphrase to set up a new one. " +
                            "All your documents are safe."
                    RecoveryReason.KEY_MISSING ->
                        "The vault key for biometric unlock isn't set up. Enter your recovery passphrase " +
                            "to create it."
                    RecoveryReason.USER_CHOSE ->
                        "Enter your recovery passphrase. UrbanSafe will also set up a fresh unlock key."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            PassphraseField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = "Recovery passphrase",
                error = message,
                onDone = ::submit,
            )
            Button(onClick = ::submit, enabled = passphrase.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text("Unlock")
            }
            if (gate.reason == RecoveryReason.USER_CHOSE) {
                OutlinedButton(onClick = vm::cancelRecovery, modifier = Modifier.fillMaxWidth()) { Text("Back") }
            }
        }
    }
}
