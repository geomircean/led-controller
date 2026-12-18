package dev.ledcontroller

import android.app.Application

class LedApp : Application() {
    lateinit var controller: LightsController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = LightsController(this)
    }
}
