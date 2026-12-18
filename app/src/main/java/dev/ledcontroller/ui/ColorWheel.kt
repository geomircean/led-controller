package dev.ledcontroller.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import dev.ledcontroller.protocol.Rgb
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Hue around the edge, saturation from the white center outwards. Brightness
 * is a separate slider because the lights have their own brightness command.
 */
@Composable
fun ColorWheel(color: Rgb, onColorChange: (Rgb) -> Unit, modifier: Modifier = Modifier) {
    // Hue and saturation of the marker. Kept locally so a drag across the white
    // center doesn't lose the hue.
    var hs by remember { mutableStateOf(hueSat(color)) }
    // A color set from elsewhere (a preset swatch) moves the marker.
    LaunchedEffect(color) {
        if (hsvToRgb(hs.first, hs.second) != color) hs = hueSat(color)
    }

    fun pick(position: Offset, width: Float, height: Float) {
        val center = Offset(width / 2, height / 2)
        val radius = min(width, height) / 2
        val dx = position.x - center.x
        val dy = position.y - center.y
        val hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360) % 360).toFloat()
        val sat = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
        hs = hue to sat
        onColorChange(hsvToRgb(hue, sat))
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .pointerInput(Unit) {
                detectTapGestures { pick(it, size.width.toFloat(), size.height.toFloat()) }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pick(it, size.width.toFloat(), size.height.toFloat()) },
                    onDrag = { change, _ -> pick(change.position, size.width.toFloat(), size.height.toFloat()) },
                )
            },
    ) {
        val radius = size.minDimension / 2
        // Compose's sweep starts at 3 o'clock and runs clockwise, like hue does here.
        drawCircle(Brush.sweepGradient(RainbowColors, center), radius, center)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.Transparent), center, radius), radius, center)

        val angle = Math.toRadians(hs.first.toDouble())
        val marker = Offset(
            center.x + (cos(angle) * hs.second * radius).toFloat(),
            center.y + (sin(angle) * hs.second * radius).toFloat(),
        )
        drawCircle(hsvToRgb(hs.first, hs.second).toColor(), 14f * density, marker)
        drawCircle(Color.White, 14f * density, marker, style = Stroke(3f * density))
    }
}

private fun hueSat(rgb: Rgb): Pair<Float, Float> {
    val hsv = FloatArray(3)
    AndroidColor.RGBToHSV(rgb.r, rgb.g, rgb.b, hsv)
    return hsv[0] to hsv[1]
}

private fun hsvToRgb(hue: Float, sat: Float): Rgb {
    val c = AndroidColor.HSVToColor(floatArrayOf(hue, sat, 1f))
    return Rgb(AndroidColor.red(c), AndroidColor.green(c), AndroidColor.blue(c))
}
