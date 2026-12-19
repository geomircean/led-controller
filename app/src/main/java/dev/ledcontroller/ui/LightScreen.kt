@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.ledcontroller.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ledcontroller.LightsController
import dev.ledcontroller.R
import dev.ledcontroller.data.SavedLight
import dev.ledcontroller.protocol.ColorOrder
import dev.ledcontroller.protocol.EffectStyle
import dev.ledcontroller.protocol.LightDriver
import dev.ledcontroller.protocol.Palette
import dev.ledcontroller.protocol.Rgb

private val PRESETS = listOf(
    "White" to Rgb(255, 255, 255),
    "Warm" to Rgb(255, 160, 60),
    "Red" to Rgb(255, 0, 0),
    "Orange" to Rgb(255, 90, 0),
    "Yellow" to Rgb(255, 200, 0),
    "Green" to Rgb(0, 255, 0),
    "Cyan" to Rgb(0, 220, 255),
    "Blue" to Rgb(0, 0, 255),
    "Purple" to Rgb(140, 0, 255),
    "Pink" to Rgb(255, 0, 140),
)

@Composable
fun LightScreen(controller: LightsController, address: String, onBack: () -> Unit) {
    val lights by controller.lights.collectAsStateWithLifecycle()
    val states by controller.connectionStates.collectAsStateWithLifecycle()
    val light = lights.firstOrNull { it.address == address }
    val driver = light?.driver
    if (light == null || driver == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    // Open on the tab the light is set from.
    var tab by rememberSaveable { mutableIntStateOf(if (light.state.effectId != null) 1 else 0) }
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var wiring by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val target = listOf(address)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                title = {
                    Column {
                        Text(light.name, style = MaterialTheme.typography.titleMedium)
                        StatusLine(driver.displayName, states[address])
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.Settings, "Light settings") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, onClick = {
                                menuOpen = false
                                renaming = true
                            })
                            // Only for lights that let us set it.
                            if (driver.colorOrder(ColorOrder.RGB) != null) {
                                DropdownMenuItem(text = { Text("Wire order") }, onClick = {
                                    menuOpen = false
                                    wiring = true
                                })
                            }
                            DropdownMenuItem(text = { Text("Remove light") }, onClick = {
                                menuOpen = false
                                deleting = true
                            })
                        }
                    }
                    Switch(
                        checked = light.state.power,
                        onCheckedChange = { controller.setPower(target, it) },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            CurrentSetting(light, driver)
            TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Color") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Effects") })
            }
            when (tab) {
                0 -> ColorTab(light, driver, controller, target)
                else -> EffectsTab(light, driver, controller, target)
            }
        }
    }

    if (renaming) {
        NameDialog(
            title = "Rename light",
            initial = light.name,
            confirmLabel = "Save",
            onDismiss = { renaming = false },
            onConfirm = {
                controller.rename(address, it)
                renaming = false
            },
        )
    }
    if (wiring) {
        WireOrderDialog(
            selected = light.colorOrder,
            onPick = { controller.setColorOrder(address, it) },
            onDismiss = { wiring = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Remove ${light.name}?") },
            text = {
                Text(
                    "The app forgets this light and clears the schedules saved on it, so it stops " +
                        "switching itself. Schedules left with no lights are deleted. You can add it again later.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    controller.remove(address)
                    onBack()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

/** What the light is set to: a color or an effect. The lights can't report it, so this is what we last sent. */
@Composable
private fun CurrentSetting(light: SavedLight, driver: LightDriver) {
    val state = light.state
    val style = driver.catalog.styleOf(state.effectId)
    val paused = if (state.paused) " (paused)" else ""
    val text = when {
        !state.modeKnown -> "Not set from this app yet"
        style != null -> {
            val colors = style.palette.label.takeIf { driver.catalog.palettes(style.motion, style.direction).size > 1 }
            "Effect: " + listOfNotNull(style.motion, style.direction?.label, colors).joinToString(" · ") + paused
        }
        state.effectId != null -> "Effect$paused"
        else -> PRESETS.firstOrNull { it.second == state.color }?.let { "Color: ${it.first}" } ?: "Custom color"
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.modeKnown) LightSwatch(state.copy(power = true), size = 20.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ColorTab(light: SavedLight, driver: LightDriver, controller: LightsController, target: List<String>) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ColorWheel(
            color = light.state.color,
            onColorChange = { controller.setColor(target, it) },
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(PRESETS) { (name, rgb) ->
                val selected = light.state.effectId == null && light.state.color == rgb
                Box(
                    Modifier
                        .size(36.dp)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                        .padding(3.dp)
                        .background(rgb.toColor(), CircleShape)
                        .clickable(onClickLabel = name) { controller.setColor(target, rgb) },
                )
            }
        }
        LabeledSlider(
            label = "Brightness",
            value = light.state.brightness,
            onValueChange = { controller.setBrightness(target, it) },
            range = 1..100,
        )
    }
}

/** Set once per strip, so it lives in the settings menu. Each tap tries an order right away. */
@Composable
private fun WireOrderDialog(selected: ColorOrder?, onPick: (ColorOrder) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wire order") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("If colors come out wrong, try these. Each one goes dark, then shows red, green, blue, and stays blue. Keep the one where you see exactly that. The light remembers it.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ColorOrder.entries.forEach { order ->
                        FilterChip(selected = selected == order, onClick = { onPick(order) }, label = { Text(order.name) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/**
 * Effects as three choices: what moves, which way, and in which colors.
 * Every tap sends an effect right away, so the light previews each choice.
 */
@Composable
private fun EffectsTab(light: SavedLight, driver: LightDriver, controller: LightsController, target: List<String>) {
    val catalog = driver.catalog
    val current = catalog.styleOf(light.state.effectId)
    val pick = { style: EffectStyle -> controller.setEffect(light.address, style.effectId) }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column {
            LabeledSlider(
                label = "Speed",
                value = light.state.speed,
                onValueChange = { controller.setSpeed(target, it) },
            )
            Spacer(Modifier.height(4.dp))
            LabeledSlider(
                label = "Brightness",
                value = light.state.brightness,
                onValueChange = { controller.setBrightness(target, it) },
                range = 1..100,
            )
        }

        if (driver.pauseConfirmed && light.state.effectId != null) {
            PauseButton(light.state.paused) { controller.setPaused(light.address, it) }
        }

        Section("Motion") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                catalog.motions.forEach { motion ->
                    FilterChip(
                        selected = current?.motion == motion,
                        onClick = { pick(catalog.closest(motion, current?.direction, current?.palette?.label)) },
                        label = { Text(motion) },
                    )
                }
            }
        }

        if (current == null) {
            Text(
                "Pick a motion to start an effect.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val directions = catalog.directions(current.motion)
        if (directions.isNotEmpty()) {
            Section("Direction") {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    directions.forEachIndexed { i, direction ->
                        SegmentedButton(
                            selected = current.direction == direction,
                            onClick = { pick(catalog.closest(current.motion, direction, current.palette.label)) },
                            shape = SegmentedButtonDefaults.itemShape(i, directions.size),
                        ) { Text(direction.label) }
                    }
                }
            }
        }

        val palettes = catalog.palettes(current.motion, current.direction)
        if (palettes.size > 1) {
            Section("Colors: ${current.palette.label}") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    palettes.forEach { palette ->
                        PaletteSwatch(palette, selected = palette.label == current.palette.label) {
                            catalog.find(current.motion, current.direction, palette.label)?.let(pick)
                        }
                    }
                }
            }
        }
    }
}

/** Always offers the opposite of what the light is doing now. */
@Composable
private fun PauseButton(paused: Boolean, onChange: (Boolean) -> Unit) {
    FilledTonalButton(
        onClick = { onChange(!paused) },
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val icon = Modifier.size(ButtonDefaults.IconSize)
        // The text next to it says the same, so the icon needs no description.
        if (paused) Icon(Icons.Default.PlayArrow, null, icon)
        else Icon(painterResource(R.drawable.ic_pause), null, icon)
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(if (paused) "Resume" else "Pause")
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

/** A round swatch: [Palette.outer] as pie slices, [Palette.inner] as a dot on top. */
@Composable
private fun PaletteSwatch(palette: Palette, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline
    Canvas(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = palette.label },
    ) {
        val stroke = (if (selected) 3.dp else 1.dp).toPx()
        val gap = 4.dp.toPx()
        val fill = size.minDimension - 2 * gap
        drawSlices(palette.outer, Offset(gap, gap), fill)
        if (palette.inner.isNotEmpty()) {
            val dot = fill * 0.46f
            drawSlices(palette.inner, Offset(center.x - dot / 2, center.y - dot / 2), dot)
        }
        drawCircle(ring, radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
    }
}

private fun DrawScope.drawSlices(colors: List<Rgb>, topLeft: Offset, diameter: Float) {
    val sweep = 360f / colors.size
    colors.forEachIndexed { i, c ->
        drawArc(c.toColor(), -90f + i * sweep, sweep, useCenter = true, topLeft = topLeft, size = Size(diameter, diameter))
    }
}
