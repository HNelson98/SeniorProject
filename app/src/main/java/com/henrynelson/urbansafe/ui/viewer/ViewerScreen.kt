@file:OptIn(ExperimentalMaterial3Api::class)

package com.henrynelson.urbansafe.ui.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henrynelson.urbansafe.appContainer
import com.henrynelson.urbansafe.ui.vault.DocumentDetailsDialog

@Composable
fun ViewerScreen(documentId: String, onClose: () -> Unit) {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    val vm = remember(documentId) { ViewerController(container, documentId, scope) }
    val state by vm.state.collectAsStateWithLifecycle()
    val documents by vm.entry.collectAsStateWithLifecycle()
    val doc = documents.firstOrNull { it.id == documentId }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    // R-15: drop the decrypted temp file as soon as the viewer leaves the screen.
    DisposableEffect(vm) {
        vm.start()
        onDispose { vm.close() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(doc?.name ?: "Document", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close")
                    }
                },
                actions = {
                    if (doc != null) {
                        IconButton(onClick = { editing = true }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Rename or change category")
                        }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            when (val s = state) {
                ViewerState.Verifying -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("Decrypting and verifying…", modifier = Modifier.padding(top = 16.dp))
                }
                is ViewerState.Pdf -> PdfPages(vm, s.pageCount)
                is ViewerState.Image -> ZoomableImage(s)
                ViewerState.IntegrityError -> IntegrityErrorPanel()
                is ViewerState.Error -> Text(s.message, modifier = Modifier.padding(24.dp), textAlign = TextAlign.Center)
            }
        }
    }

    if (editing && doc != null) {
        DocumentDetailsDialog(
            title = "Edit document",
            initialName = doc.name,
            initialCategory = doc.category,
            confirmLabel = "Save",
            detail = null,
            onDismiss = { editing = false },
            onConfirm = { name, category ->
                editing = false
                vm.rename(name, category)
            },
        )
    }
    if (confirmDelete) {
        // R-17: permanent delete only after confirmation.
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this document?") },
            text = { Text("\"${doc?.name}\" will be permanently removed from the vault. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete(onClose)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PdfPages(vm: ViewerController, pageCount: Int) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pageCount) { index ->
                val bitmap by produceState<android.graphics.Bitmap?>(null, index, widthPx) {
                    value = vm.renderPage(index, widthPx)
                }
                val image = bitmap
                if (image == null) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.77f).background(Color.White))
                } else {
                    Image(
                        bitmap = image.asImageBitmap(),
                        contentDescription = "Page ${index + 1} of $pageCount",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableImage(state: ViewerState.Image) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offsetX += pan.x
        offsetY += pan.y
    }
    Image(
        bitmap = state.bitmap.asImageBitmap(),
        contentDescription = "Document image",
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .transformable(transform)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = if (scale > 1f) offsetX else 0f
                translationY = if (scale > 1f) offsetY else 0f
            },
    )
}

/** R-19 */
@Composable
private fun IntegrityErrorPanel() {
    Column(
        Modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(56.dp),
        )
        Text(
            "Integrity check failed",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            "This document's stored bytes were modified or damaged, so its authentication tag " +
                "doesn't match. UrbanSafe refused to open it. Restore it from a backup if you have one.",
            textAlign = TextAlign.Center,
        )
        Box(Modifier.height(8.dp))
    }
}
