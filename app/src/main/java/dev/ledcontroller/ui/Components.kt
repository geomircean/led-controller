package dev.ledcontroller.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.ledcontroller.ble.LightConnection
import dev.ledcontroller.data.LightState
import dev.ledcontroller.protocol.Rgb
import kotlin.math.roundToInt

fun Rgb.toColor() = Color(r, g, b)

val RainbowColors = listOf(
    Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red,
)

/** A circle showing the light's color, or a rainbow while it runs an effect. */
@Composable
fun LightSwatch(state: LightState, size: Dp = 28.dp) {
    val base = Modifier.size(size).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
    val fill = when {
        !state.power -> Modifier.background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
        state.effectId != null -> Modifier.background(Brush.sweepGradient(RainbowColors), CircleShape)
        else -> Modifier.background(state.color.toColor(), CircleShape)
    }
    Box(base.then(fill))
}

@Composable
fun StatusDot(state: LightConnection.State?) {
    val color = when (state) {
        LightConnection.State.READY -> StatusColors.ready
        LightConnection.State.CONNECTING -> StatusColors.connecting
        else -> StatusColors.off
    }
    Box(Modifier.size(8.dp).background(color, CircleShape))
}

fun statusText(state: LightConnection.State?) = when (state) {
    LightConnection.State.READY -> "Connected"
    LightConnection.State.CONNECTING -> "Connecting…"
    else -> "Not connected"
}

@Composable
fun StatusLine(driverName: String, state: LightConnection.State?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(state)
        Spacer(Modifier.width(6.dp))
        Text(
            "$driverName · ${statusText(state)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A slider with a label and the current value, reporting whole numbers. */
@Composable
fun LabeledSlider(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    range: IntRange = 0..100,
    suffix: String = "%",
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(
                "$value$suffix",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}
