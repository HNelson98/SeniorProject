@file:OptIn(ExperimentalMaterial3Api::class)

package com.henrynelson.urbansafe.ui.emergency

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.henrynelson.urbansafe.appContainer
import com.henrynelson.urbansafe.storage.EmergencyCategory
import com.henrynelson.urbansafe.storage.EmergencyEntry
import com.henrynelson.urbansafe.ui.theme.EmergencyRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** R-20, R-21: five tabs; each entry has a "Show in Quick Access" switch. */
@Composable
fun EmergencyEditorScreen(onBack: () -> Unit, onQuickAccess: () -> Unit) {
    val repo = LocalContext.current.appContainer.emergency
    val entries by repo.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<EmergencyEntry?>(null) }
    val category = EmergencyCategory.entries[tab]

    fun save(entry: EmergencyEntry) = scope.launch(Dispatchers.IO) { repo.upsert(entry) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Emergency info") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        TextButton(onClick = onQuickAccess) { Text("Preview Quick Access") }
                    },
                )
                ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                    EmergencyCategory.entries.forEachIndexed { i, c ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(c.label) })
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = EmergencyEntry(repo.newId(), category, "", "", inQuickAccess = true) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add ${category.singular}") },
            )
        },
    ) { padding ->
        val inTab = entries.filter { it.category == category }
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 12.dp,
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (inTab.isEmpty()) {
                item {
                    Text(
                        "No ${category.label.lowercase()} yet. Entries are encrypted with your vault key.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(inTab, key = { it.id }) { entry ->
                Card(onClick = { editing = entry }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.label, style = MaterialTheme.typography.titleMedium)
                            Text(entry.value, style = MaterialTheme.typography.bodyMedium)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Switch(
                                checked = entry.inQuickAccess,
                                onCheckedChange = { save(entry.copy(inQuickAccess = it)) },
                            )
                            Text("Quick Access", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    editing?.let { entry ->
        EntryDialog(
            entry = entry,
            isNew = entries.none { it.id == entry.id },
            onDismiss = { editing = null },
            onSave = {
                editing = null
                save(it)
            },
            onDelete = {
                editing = null
                scope.launch(Dispatchers.IO) { repo.delete(entry.id) }
            },
        )
    }
}

@Composable
private fun EntryDialog(
    entry: EmergencyEntry,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (EmergencyEntry) -> Unit,
    onDelete: () -> Unit,
) {
    var label by remember { mutableStateOf(entry.label) }
    var value by remember { mutableStateOf(entry.value) }
    var quick by remember { mutableStateOf(entry.inQuickAccess) }
    val (labelHint, valueHint) = when (entry.category) {
        EmergencyCategory.INSURANCE -> "Plan (e.g. Blue Cross PPO)" to "Member / group ID"
        EmergencyCategory.CONTACTS -> "Name and relationship" to "Phone number"
        EmergencyCategory.CONDITIONS -> "Condition" to "Notes for responders"
        EmergencyCategory.ALLERGIES -> "Allergen" to "Reaction and severity"
        EmergencyCategory.MEDICATIONS -> "Medication" to "Dose and schedule"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Add ${entry.category.singular}" else "Edit ${entry.category.singular}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(200) },
                    label = { Text(labelHint) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(1000) },
                    label = { Text(valueHint) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show in Quick Access", modifier = Modifier.weight(1f))
                    Switch(checked = quick, onCheckedChange = { quick = it })
                }
                if (!isNew) {
                    TextButton(onClick = onDelete) { Text("Delete entry", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(entry.copy(label = label.trim(), value = value.trim(), inQuickAccess = quick)) },
                enabled = label.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * R-21 to R-23: every selected item on one high-contrast, large-text screen. Reached from
 * the lock screen in one tap plus authentication.
 */
@Composable
fun QuickAccessScreen(onClose: () -> Unit, onEdit: () -> Unit) {
    val entries by LocalContext.current.appContainer.emergency.entries.collectAsStateWithLifecycle()
    val selected = entries.filter { it.inQuickAccess }
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text("Emergency information", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                },
                actions = { TextButton(onClick = onEdit) { Text("Edit", color = Color.White) } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = EmergencyRed,
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 12.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            modifier = Modifier.fillMaxSize().background(Color.Black),
        ) {
            if (selected.isEmpty()) {
                item {
                    Text(
                        "Nothing is selected for Quick Access yet. Tap Edit to add insurance IDs, contacts, " +
                            "conditions, allergies and medications.",
                        color = Color.White,
                        fontSize = 22.sp,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            EmergencyCategory.entries.forEach { category ->
                val group = selected.filter { it.category == category }
                if (group.isNotEmpty()) {
                    item(key = category.name) {
                        Column {
                            Row(Modifier.padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Favorite, contentDescription = null, tint = EmergencyRed)
                                Text(
                                    category.label.uppercase(),
                                    color = Color(0xFFFFCDD2),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                            HorizontalDivider(color = Color(0xFF5C1A1A))
                        }
                    }
                    items(group, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 10.dp)) {
                            Text(entry.label, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            if (entry.value.isNotBlank()) {
                                Text(entry.value, color = Color(0xFFE0E0E0), fontSize = 22.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
