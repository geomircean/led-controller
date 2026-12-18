@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.ledcontroller.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ledcontroller.LightsController
import dev.ledcontroller.ble.ScanHit
import dev.ledcontroller.protocol.Drivers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private const val SCAN_SECONDS = 15L

@Composable
fun AddLightScreen(controller: LightsController, onBack: () -> Unit) {
    val saved by controller.lights.collectAsStateWithLifecycle()
    val hits = remember { mutableStateMapOf<String, ScanHit>() }
    var scanRound by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<ScanHit?>(null) }

    LaunchedEffect(scanRound) {
        scanning = true
        error = null
        try {
            withTimeoutOrNull(SCAN_SECONDS * 1000) {
                controller.scanner.scan().collect { hits[it.address] = it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Scan failed"
        }
        scanning = false
    }

    val supported = hits.values
        .filter { Drivers.forAdvertisedName(it.name) != null }
        .sortedByDescending { it.rssi }
    val others = hits.size - supported.size
    val savedAddresses = saved.map { it.address }.toSet()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add a light") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (scanning) {
                        Box(Modifier.padding(12.dp)) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                    } else {
                        IconButton(onClick = { scanRound++ }) { Icon(Icons.Default.Refresh, "Scan again") }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    when {
                        error != null -> error!!
                        scanning && supported.isEmpty() -> "Looking for lights nearby…"
                        supported.isEmpty() -> "No supported lights found. Check the light is plugged in and that no other app is connected to it, then scan again."
                        else -> "Tap a light to add it."
                    },
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(supported, key = { it.address }) { hit ->
                val driver = Drivers.forAdvertisedName(hit.name)!!
                val added = hit.address in savedAddresses
                ListItem(
                    headlineContent = { Text(hit.name ?: hit.address) },
                    supportingContent = { Text("${driver.displayName} · ${hit.address} · ${hit.rssi} dBm") },
                    trailingContent = {
                        Text(
                            if (added) "Added" else "Add",
                            color = if (added) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                    modifier = Modifier.clickable(enabled = !added) { naming = hit },
                )
            }
            if (others > 0) {
                item {
                    Text(
                        "$others other Bluetooth ${if (others == 1) "device isn't a" else "devices aren't"} supported light${if (others == 1) "" else "s"}.",
                        Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    naming?.let { hit ->
        val driver = Drivers.forAdvertisedName(hit.name)!!
        NameDialog(
            title = "Name this light",
            initial = driver.displayName,
            confirmLabel = "Add light",
            onDismiss = { naming = null },
            onConfirm = { name ->
                controller.add(hit.address, name, driver)
                naming = null
                onBack()
            },
        )
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
