@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.ledcontroller.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ledcontroller.LightsController
import dev.ledcontroller.ble.LightConnection
import dev.ledcontroller.data.SavedLight

@Composable
fun HomeScreen(
    controller: LightsController,
    onOpenLight: (String) -> Unit,
    onAddLight: () -> Unit,
    onOpenDebug: () -> Unit,
    onOpenSchedules: () -> Unit,
) {
    val lights by controller.lights.collectAsStateWithLifecycle()
    val states by controller.connectionStates.collectAsStateWithLifecycle()
    val bluetoothOn by controller.bluetoothOn.collectAsStateWithLifecycle()
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Lights") },
                actions = {
                    IconButton(onClick = onOpenSchedules) { Icon(Icons.Default.DateRange, "Schedules") }
                    IconButton(onClick = onOpenDebug) { Icon(Icons.Default.Build, "Debug console") }
                    IconButton(onClick = onAddLight) { Icon(Icons.Default.Add, "Add a light") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!bluetoothOn) {
                item {
                    Notice(
                        text = "Bluetooth is off, so the app can't reach your lights.",
                        action = "Turn on",
                        onAction = { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                    )
                }
            }
            if (lights.isEmpty()) {
                item { EmptyState(onAddLight) }
            } else {
                item {
                    AllLightsCard(
                        lights = lights,
                        onPower = { on -> controller.setPower(lights.map { it.address }, on) },
                        onBrightness = { b -> controller.setBrightness(lights.map { it.address }, b) },
                    )
                }
                items(lights, key = { it.address }) { light ->
                    LightCard(
                        light = light,
                        state = states[light.address],
                        onClick = { onOpenLight(light.address) },
                        onPower = { on -> controller.setPower(listOf(light.address), on) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AllLightsCard(lights: List<SavedLight>, onPower: (Boolean) -> Unit, onBrightness: (Int) -> Unit) {
    val onCount = lights.count { it.state.power }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("All lights", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "$onCount of ${lights.size} on",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = onCount > 0, onCheckedChange = onPower)
            }
            Spacer(Modifier.height(8.dp))
            LabeledSlider(
                label = "Brightness",
                value = lights.maxOf { it.state.brightness },
                onValueChange = onBrightness,
                range = 1..100,
            )
        }
    }
}

@Composable
private fun LightCard(
    light: SavedLight,
    state: LightConnection.State?,
    onClick: () -> Unit,
    onPower: (Boolean) -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            LightSwatch(light.state)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(light.name, style = MaterialTheme.typography.titleMedium)
                StatusLine(light.driver?.displayName ?: "Unknown type", state)
            }
            Switch(checked = light.state.power, onCheckedChange = onPower)
        }
    }
}

@Composable
private fun EmptyState(onAddLight: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Add your first light", style = MaterialTheme.typography.titleLarge)
        Text(
            "Make sure the light is plugged in and its official app is closed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onAddLight) { Text("Find lights") }
    }
}

@Composable
fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onPrimaryContainer)
            if (action != null) OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}
