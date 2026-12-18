package dev.ledcontroller.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Dark by default: the app mostly gets used in dim rooms. */
private val Colors = darkColorScheme(
    primary = Color(0xFF4FB3A9),
    onPrimary = Color(0xFF00201D),
    primaryContainer = Color(0xFF2D4F4B),
    onPrimaryContainer = Color(0xFFBFEDE7),
    secondary = Color(0xFFF2C46D),
    background = Color(0xFF121214),
    onBackground = Color(0xFFECECEE),
    surface = Color(0xFF121214),
    onSurface = Color(0xFFECECEE),
    surfaceVariant = Color(0xFF2A2A30),
    onSurfaceVariant = Color(0xFF9A9AA2),
    surfaceContainer = Color(0xFF1E1E22),
    surfaceContainerHigh = Color(0xFF25252A),
    surfaceContainerHighest = Color(0xFF2E2E34),
    outline = Color(0xFF55555C),
    error = Color(0xFFF2B8B5),
)

object StatusColors {
    val ready = Color(0xFF4FB3A9)
    val connecting = Color(0xFFE0A030)
    val off = Color(0xFF6B6B73)
}

@Composable
fun LedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
