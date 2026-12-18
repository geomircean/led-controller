package dev.ledcontroller.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.ledcontroller.LightsController

val BLUETOOTH_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

fun hasBluetoothPermissions(context: Context) = BLUETOOTH_PERMISSIONS.all {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

/** Screens, as simple string routes so they survive rotation. */
private object Routes {
    const val HOME = "home"
    const val ADD = "add"
    const val DEBUG = "debug"
    const val LIGHT = "light/"
    const val SCHEDULES = "schedules"
    const val SCHEDULE = "schedule/" // + id, or nothing for a new one
}

@Composable
fun AppRoot(controller: LightsController) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasBluetoothPermissions(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.all { it }
        if (granted) controller.start()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!granted) {
            PermissionScreen(onGrant = { launcher.launch(BLUETOOTH_PERMISSIONS) })
            return@Surface
        }

        var route by rememberSaveable { mutableStateOf(Routes.HOME) }
        // The schedule editor goes back to the list; everything else goes home.
        val back = { route = if (route.startsWith(Routes.SCHEDULE)) Routes.SCHEDULES else Routes.HOME }
        BackHandler(enabled = route != Routes.HOME) { back() }
        val goHome = { route = Routes.HOME }

        when {
            route == Routes.SCHEDULES -> SchedulesScreen(
                controller,
                onBack = goHome,
                onEdit = { id -> route = Routes.SCHEDULE + (id ?: "") },
            )
            route.startsWith(Routes.SCHEDULE) -> ScheduleEditScreen(
                controller,
                scheduleId = route.removePrefix(Routes.SCHEDULE).ifEmpty { null },
                onBack = back,
            )
            route == Routes.ADD -> AddLightScreen(controller, onBack = goHome)
            route == Routes.DEBUG -> DebugScreen(controller, onBack = goHome)
            route.startsWith(Routes.LIGHT) ->
                LightScreen(controller, address = route.removePrefix(Routes.LIGHT), onBack = goHome)
            else -> HomeScreen(
                controller,
                onOpenLight = { route = Routes.LIGHT + it },
                onAddLight = { route = Routes.ADD },
                onOpenDebug = { route = Routes.DEBUG },
                onOpenSchedules = { route = Routes.SCHEDULES },
            )
        }
    }
}

@Composable
private fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Find your lights", style = MaterialTheme.typography.headlineSmall)
        Text(
            "The app talks to your lights over Bluetooth, so it needs permission to find and connect to nearby devices. It doesn't use your location.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onGrant) { Text("Allow Bluetooth") }
    }
}
