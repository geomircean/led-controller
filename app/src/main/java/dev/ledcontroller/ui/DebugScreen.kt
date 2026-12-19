@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.ledcontroller.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ledcontroller.LightsController
import dev.ledcontroller.ble.BleLog
import dev.ledcontroller.protocol.Hex
import dev.ledcontroller.protocol.Rgb
import java.time.format.DateTimeFormatter

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

/** Ready-made test sequences, per driver id. Frames are separated by ";". */
private val PRESETS = mapOf(
    // Lotus scene DIY, 2 nodes (red, blue). See docs/protocols.md.
    "melk-symphony" to listOf(
        "DIY static" to "7E 32 06 00 0B 23 FF FF EF; 7E 33 FF 00 00 00 00 FF 01; 7E 34 00 00 32 FF FF FF EF",
        "DIY flow" to "7E 32 06 00 0B 26 FF FF EF; 7E 33 FF 00 00 00 00 FF 01; 7E 34 03 00 32 FF FF FF EF",
    ),
    // Speed probe: the official app only sends 0–100. Do bigger values go slower?
    "leddmx-01" to listOf(
        "Red run" to "7B FF 03 6C FF FF FF FF BF",
        "Speed 0" to "7B FF 02 00 FF 00 FF FF BF",
        "Speed 100" to "7B FF 02 64 FF 00 FF FF BF",
        "Speed 150" to "7B FF 02 96 FF 00 FF FF BF",
        "Speed 200" to "7B FF 02 C8 FF 00 FF FF BF",
        "Speed 254" to "7B FF 02 FE FF 00 FF FF BF",
    ),
)

/** Send raw bytes to a light and watch the traffic. This is how new commands get tested. */
@Composable
fun DebugScreen(controller: LightsController, onBack: () -> Unit) {
    val lights by controller.lights.collectAsStateWithLifecycle()
    val log by controller.log.entries.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf(lights.firstOrNull()?.address) }
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val light = lights.firstOrNull { it.address == selected }
    val names = lights.associate { it.address to it.name }

    fun send() {
        val target = light ?: return
        try {
            // Every frame is queued at once; the connection paces them about
            // 100 ms apart, which is what multi-part uploads like DIY need.
            Hex.parseFrames(text).forEach { controller.sendRaw(target.address, it) }
            error = null
        } catch (e: IllegalArgumentException) {
            error = e.message
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Debug console") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { controller.log.clear() }) { Icon(Icons.Default.Delete, "Clear log") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (lights.isEmpty()) {
                Text("Add a light first.", Modifier.padding(16.dp))
                return@Column
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(lights, key = { it.address }) {
                    FilterChip(
                        selected = it.address == selected,
                        onClick = {
                            // Frames are per protocol: don't carry one light's bytes to another.
                            if (it.address != selected) {
                                text = ""
                                error = null
                            }
                            selected = it.address
                        },
                        label = { Text(it.name) },
                    )
                }
            }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                },
                label = { Text("Bytes (hex)") },
                placeholder = { Text("7B FF 04 01 FF FF FF FF BF") },
                isError = error != null,
                supportingText = { Text(error ?: "Separate frames with ; to send them in one burst") },
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { send() }),
                trailingIcon = {
                    IconButton(onClick = { send() }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val driver = light?.driver
            if (light != null && driver != null) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { text = Hex.format(driver.power(true)) }) { Text("On") }
                    OutlinedButton(onClick = { text = Hex.format(driver.power(false)) }) { Text("Off") }
                    OutlinedButton(onClick = { text = Hex.format(driver.color(Rgb(255, 0, 0))) }) { Text("Red") }
                    // These go out right away: freezing an effect is all about timing.
                    driver.pause(true)?.let { frame ->
                        Button(onClick = { controller.sendRaw(light.address, frame) }) { Text("Pause") }
                    }
                    driver.pause(false)?.let { frame ->
                        Button(onClick = { controller.sendRaw(light.address, frame) }) { Text("Resume") }
                    }
                    PRESETS[driver.id].orEmpty().forEach { (label, frames) ->
                        OutlinedButton(onClick = { text = frames; error = null }) { Text(label) }
                    }
                }
            }
            Text(
                "Traffic",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
            )
            LazyColumn(
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(log.asReversed()) { entry -> LogRow(entry, names[entry.address] ?: entry.address) }
            }
        }
    }
}

@Composable
private fun LogRow(entry: BleLog.Entry, lightName: String) {
    val (arrow, color) = when (entry.kind) {
        BleLog.Kind.SENT -> "→" to MaterialTheme.colorScheme.primary
        BleLog.Kind.RECEIVED -> "←" to MaterialTheme.colorScheme.secondary
        BleLog.Kind.ERROR -> "!" to MaterialTheme.colorScheme.error
        BleLog.Kind.INFO -> "·" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            entry.time.format(TIME),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(arrow, color = color, modifier = Modifier.width(16.dp))
        Column {
            Text(
                entry.text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = if (entry.kind == BleLog.Kind.SENT || entry.kind == BleLog.Kind.RECEIVED) FontFamily.Monospace else FontFamily.Default,
                ),
                color = if (entry.kind == BleLog.Kind.ERROR) color else Color.Unspecified,
            )
            Text(lightName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
