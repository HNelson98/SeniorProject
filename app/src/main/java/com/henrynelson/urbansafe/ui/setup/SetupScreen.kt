package com.henrynelson.urbansafe.ui.setup

import android.content.Intent
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.henrynelson.urbansafe.AuthManager
import com.henrynelson.urbansafe.crypto.PassphraseKdf
import com.henrynelson.urbansafe.ui.AppViewModel
import com.henrynelson.urbansafe.ui.LocalAuthenticator
import com.henrynelson.urbansafe.ui.components.PassphraseField

/** First-time setup: passphrase, warning, then biometric confirmation (R-05 to R-08). */
@Composable
fun SetupScreen(vm: AppViewModel, onRestore: () -> Unit) {
    val auth = LocalAuthenticator.current
    val context = LocalContext.current
    val message by vm.message.collectAsStateWithLifecycle()
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var acknowledged by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Re-check after returning from Settings.
    var availability by remember { mutableIntStateOf(BiometricManager.BIOMETRIC_SUCCESS) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            availability = AuthManager.availability(context as FragmentActivity)
        }
    }

    fun submit() {
        error = when {
            passphrase.length < PassphraseKdf.MIN_PASSPHRASE_LENGTH ->
                "Passphrase must be at least ${PassphraseKdf.MIN_PASSPHRASE_LENGTH} characters."
            passphrase != confirm -> "The passphrases don't match."
            !acknowledged -> "Please confirm you understand the passphrase can't be recovered."
            else -> null
        }
        if (error == null) {
            val chars = passphrase.toCharArray()
            passphrase = ""
            confirm = ""
            vm.createVault(chars, auth)
        }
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
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Text("Create your vault", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(
                "UrbanSafe keeps your emergency documents encrypted on this phone. " +
                    "There's no account and nothing is uploaded. The app has no internet permission.",
                style = MaterialTheme.typography.bodyLarge,
            )

            if (availability != BiometricManager.BIOMETRIC_SUCCESS) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Set up a screen lock first", fontWeight = FontWeight.Bold)
                        Text(
                            "UrbanSafe's vault key only works after you confirm it's you. Add a PIN and " +
                                "a fingerprint in Settings, then come back. (Emulator: Settings › Security; " +
                                "touch the sensor from Extended Controls › Fingerprint.)",
                        )
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        }) { Text("Open Security settings") }
                    }
                }
            }

            Text("Recovery passphrase", style = MaterialTheme.typography.titleMedium)
            Text(
                "You'll need it to restore a backup on a new phone, or if your fingerprint changes. " +
                    "Use a sentence or several words, at least 12 characters.",
                style = MaterialTheme.typography.bodyMedium,
            )
            PassphraseField(
                value = passphrase,
                onValueChange = { passphrase = it; error = null },
                label = "Recovery passphrase",
                showCounter = true,
                imeAction = ImeAction.Next,
            )
            PassphraseField(
                value = confirm,
                onValueChange = { confirm = it; error = null },
                label = "Confirm passphrase",
                onDone = ::submit,
            )

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Warning, contentDescription = null)
                    Text(
                        "If you forget this passphrase and lose this phone, your documents can't be " +
                            "recovered by anyone, including the developer.",
                        modifier = Modifier.padding(start = 12.dp).weight(1f),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = acknowledged, onCheckedChange = { acknowledged = it; error = null })
                Text("I understand", modifier = Modifier.padding(start = 4.dp))
            }

            (error ?: message)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }

            Button(
                onClick = ::submit,
                enabled = availability == BiometricManager.BIOMETRIC_SUCCESS,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Create vault") }
            TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                Text("Restore from a backup instead")
            }
        }
    }
}
