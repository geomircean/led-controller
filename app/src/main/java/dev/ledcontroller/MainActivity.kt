package dev.ledcontroller

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.ledcontroller.ui.AppRoot
import dev.ledcontroller.ui.LedTheme
import dev.ledcontroller.ui.hasBluetoothPermissions

class MainActivity : ComponentActivity() {
    private val controller get() = (application as LedApp).controller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LedTheme {
                AppRoot(controller)
            }
        }
    }

    // Stay connected only while the app is visible; this also frees the
    // lights for their official apps when we're in the background.
    override fun onStart() {
        super.onStart()
        if (hasBluetoothPermissions(this)) controller.start()
    }

    override fun onStop() {
        super.onStop()
        controller.stop()
    }
}
