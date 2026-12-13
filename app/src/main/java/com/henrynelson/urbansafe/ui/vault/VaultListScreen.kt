@file:OptIn(ExperimentalMaterial3Api::class)

package com.henrynelson.urbansafe.ui.vault

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.henrynelson.urbansafe.appContainer
import com.henrynelson.urbansafe.storage.Category
import com.henrynelson.urbansafe.storage.DocumentEntry
import com.henrynelson.urbansafe.ui.components.BusyOverlay
import com.henrynelson.urbansafe.ui.components.formatBytes
import com.henrynelson.urbansafe.ui.theme.EmergencyRed
import java.text.DateFormat
import java.util.Date

@Composable
fun VaultListScreen(
    onOpen: (String) -> Unit,
    onQuickAccess: () -> Unit,
    onEmergency: () -> Unit,
    onSettings: () -> Unit,
    onLock: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val vm: VaultListViewModel = viewModel { VaultListViewModel(container, context.contentResolver) }
    val documents by vm.documents.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar by vm.snackbar.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    var showAddSheet by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(snackbar) {
        snackbar?.let {
            // Clear only after showing: clearing first would restart this effect and cancel it.
            snackbarHost.showSnackbar(it, withDismissAction = true, duration = SnackbarDuration.Long)
            vm.snackbarShown()
        }
    }

    // R-09, R-10: Storage Access Framework pickers; no storage permission needed.
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.onPicked(it, fromScanner = false) }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.onPicked(it, fromScanner = false) }
    }
    // R-11: ML Kit Document Scanner returns a PDF in the app cache.
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf?.uri?.let {
                vm.onPicked(it, fromScanner = true)
            }
        }
    }
    fun startScan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(context as Activity)
            .addOnSuccessListener { sender -> scan.launch(IntentSenderRequest.Builder(sender).build()) }
            .addOnFailureListener {
                // R-33
                vm.showMessage(
                    "The document scanner isn't available. It needs Google Play services and a one-time " +
                        "download while online. Importing PDFs and images still works.",
                )
            }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UrbanSafe", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = onLock) { Icon(Icons.Filled.Lock, contentDescription = "Lock now") }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Emergency info") },
                                onClick = { menuOpen = false; onEmergency() },
                            )
                            DropdownMenuItem(
                                text = { Text("Backup, restore & security") },
                                onClick = { menuOpen = false; onSettings() },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddSheet = true }) {
                Icon(Icons.Filled.Add, contentDescription = "Add document")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        val visible = documents.filter { filter == null || it.category == filter }
            .sortedByDescending { it.addedAt }
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Card(
                    onClick = onQuickAccess,
                    colors = CardDefaults.cardColors(containerColor = EmergencyRed),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.onError)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(
                                "Emergency Quick Access",
                                color = MaterialTheme.colorScheme.onError,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Insurance, contacts, conditions, allergies, medications",
                                color = MaterialTheme.colorScheme.onError,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = filter == null, onClick = { vm.setFilter(null) }, label = { Text("All") })
                    }
                    items(Category.entries) { category ->
                        FilterChip(
                            selected = filter == category,
                            onClick = { vm.setFilter(if (filter == category) null else category) },
                            label = { Text(category.label) },
                        )
                    }
                }
            }
            if (visible.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (documents.isEmpty()) "No documents yet" else "Nothing in this category",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "Tap + to import a PDF or image, or scan a paper document.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            items(visible, key = { it.id }) { doc -> DocumentCard(doc, onClick = { onOpen(doc.id) }) }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(onDismissRequest = { showAddSheet = false }) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Text(
                    "Add a document",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text("Import PDF") },
                    supportingContent = { Text("From Files, Downloads or Drive") },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        pickPdf.launch(arrayOf(DocumentEntry.MIME_PDF))
                    },
                )
                ListItem(
                    headlineContent = { Text("Import image") },
                    supportingContent = { Text("JPEG or PNG") },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        pickImage.launch(arrayOf(DocumentEntry.MIME_JPEG, DocumentEntry.MIME_PNG))
                    },
                )
                ListItem(
                    headlineContent = { Text("Scan document") },
                    supportingContent = { Text("Use the camera; pages are saved as one PDF") },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        startScan()
                    },
                )
            }
        }
    }

    pending?.let { item ->
        DocumentDetailsDialog(
            title = if (item.fromScanner) "Save scan" else "Add to vault",
            initialName = item.suggestedName,
            initialCategory = Category.OTHER,
            confirmLabel = "Encrypt & save",
            detail = item.size?.let { "Size: ${formatBytes(it)}" },
            onDismiss = vm::cancelImport,
            onConfirm = vm::confirmImport,
        )
    }

    busy?.let { BusyOverlay(it.message, it.progress) }
}

@Composable
private fun DocumentCard(doc: DocumentEntry, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    doc.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${if (doc.isPdf) "PDF" else "Image"} · ${formatBytes(doc.plainSize)} · " +
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(doc.addedAt)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            AssistChip(onClick = onClick, label = { Text(doc.category.label) })
        }
    }
}

/** R-39 at import, R-40 when editing. */
@Composable
fun DocumentDetailsDialog(
    title: String,
    initialName: String,
    initialCategory: Category,
    confirmLabel: String,
    detail: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, Category) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var category by remember { mutableStateOf(initialCategory) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(120) },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("Category", style = MaterialTheme.typography.labelLarge)
                Category.entries.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = category == option, onClick = { category = option }),
                    ) {
                        RadioButton(selected = category == option, onClick = { category = option })
                        Text(option.label)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, category) }, enabled = name.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
