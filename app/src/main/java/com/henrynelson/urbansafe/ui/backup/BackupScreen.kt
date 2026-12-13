@file:OptIn(ExperimentalMaterial3Api::class)

package com.henrynelson.urbansafe.ui.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.henrynelson.urbansafe.appContainer
import com.henrynelson.urbansafe.service.UnlockResult
import com.henrynelson.urbansafe.ui.LocalAuthenticator
import com.henrynelson.urbansafe.ui.components.BusyOverlay
import com.henrynelson.urbansafe.ui.components.PassphraseField
import java.time.LocalDate

/**
 * Backup, restore and security details (SRS 3.6 Backup/Restore wireframe).
 * With [restoreOnly], this is the "restore on a new phone" path from setup (R-25).
 */
@Composable
fun BackupScreen(
    restoreOnly: Boolean,
    onBack: () -> Unit,
    onRestoreFinished: (UnlockResult) -> Unit,
    onErase: () -> Unit,
) {
    val container = LocalContext.current.appContainer
    val auth = LocalAuthenticator.current
    val vm: BackupViewModel = viewModel { BackupViewModel(container) }
    val dialog by vm.dialog.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> uri?.let(vm::onExportTarget) }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.onRestoreSource(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (restoreOnly) "Restore a backup" else "Backup & security") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            notice?.let {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (it.isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ),
                ) { Text(it.text, modifier = Modifier.padding(16.dp)) }
            }

            if (!restoreOnly) {
                Section("Encrypted backup") {
                    Text(
                        "Saves every document, the document list and your emergency information into one file, " +
                            "encrypted with your recovery passphrase. Without the passphrase the file is unreadable.",
                    )
                    Button(
                        onClick = { exportPicker.launch("urbansafe-backup-${LocalDate.now()}.usbk") },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Export backup") }
                }
            }

            Section(if (restoreOnly) "Restore on this phone" else "Restore") {
                Text(
                    if (restoreOnly) {
                        "Pick your UrbanSafe backup file and enter the recovery passphrase you used when you " +
                            "created the vault. You'll then confirm it's you to set up unlock on this phone."
                    } else {
                        "Restoring replaces everything in this vault with the backup's contents. You'll be " +
                            "asked to confirm before anything changes."
                    },
                )
                OutlinedButton(onClick = { restorePicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose backup file")
                }
            }

            if (!restoreOnly) {
                Section("Security") {
                    InfoRow("Vault key storage", vm.keySecurityLevel())
                    InfoRow("Encryption", "AES-256-GCM (Google Tink), 1 MB authenticated segments")
                    InfoRow("Recovery key", "PBKDF2-HMAC-SHA256, 600,000 iterations, random 16-byte salt")
                    InfoRow("Auto-lock", "After 60 seconds in the background, or when the screen turns off")
                    InfoRow("Network", "No internet permission. Excluded from Android cloud backup and transfer.")
                    InfoRow("Screenshots", "Blocked on every screen")
                }
                Section("Erase vault") {
                    Text("Permanently deletes every document, your emergency information and the vault keys.")
                    TextButton(onClick = vm::askErase) {
                        Text("Erase vault…", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        is BackupDialog.ExportPassphrase -> PassphraseDialog(
            title = "Protect the backup",
            body = "Enter your recovery passphrase. The backup can only be opened with it.",
            confirm = "Export",
            onDismiss = { vm.cancelExport(d.target) },
            onConfirm = { vm.export(d.target, it) },
        )
        is BackupDialog.RestorePassphrase -> PassphraseDialog(
            title = "Unlock the backup",
            body = "Backup format version ${d.header.version}, ${"%,d".format(d.header.iterations)} key " +
                "derivation iterations. Enter the recovery passphrase for this backup.",
            confirm = "Restore",
            onDismiss = vm::dismissDialog,
            onConfirm = { vm.stage(d.source, it, auth, onRestoreFinished) },
        )
        is BackupDialog.ConfirmReplace -> AlertDialog(
            onDismissRequest = { vm.declineReplace(d.staged) },
            title = { Text("Replace this vault?") },
            text = {
                Text(
                    "The backup is valid: ${d.staged.documentCount} document(s) and ${d.staged.emergencyCount} " +
                        "emergency entr${if (d.staged.emergencyCount == 1) "y" else "ies"}. Restoring will erase the " +
                        "${d.existingDocuments} document(s) currently in this vault and replace them. " +
                        "This can't be undone.",
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.confirmReplace(d.staged, auth, onRestoreFinished) }) {
                    Text("Replace vault", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { vm.declineReplace(d.staged) }) { Text("Keep current vault") } },
        )
        BackupDialog.ConfirmErase -> AlertDialog(
            onDismissRequest = vm::dismissDialog,
            title = { Text("Erase the vault?") },
            text = { Text("Every document, all emergency information and both vault keys will be deleted. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissDialog()
                    onErase()
                }) { Text("Erase", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = vm::dismissDialog) { Text("Cancel") } },
        )
        null -> Unit
    }

    busy?.let { BusyOverlay(it.message, it.progress) }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PassphraseDialog(
    title: String,
    body: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    val submit = {
        if (passphrase.isNotEmpty()) {
            val chars = passphrase.toCharArray()
            passphrase = ""
            onConfirm(chars)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(body)
                PassphraseField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = "Recovery passphrase",
                    onDone = submit,
                )
            }
        },
        confirmButton = { TextButton(onClick = submit, enabled = passphrase.isNotEmpty()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
