package com.telesync.sensorprobe

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

class ProbeService : CarAppService() {
    override fun createHostValidator() = HostValidator.Builder(this)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = ProbeScreen(carContext)
    }
}

private class ProbeScreen(context: CarContext) : Screen(context) {
    private val info = context.getCarService(CarHardwareManager::class.java).carInfo
    private var speed = "Waiting for vehicle speed"
    private var subscribed = false
    private val handler = Handler(Looper.getMainLooper())
    private var redrawQueued = false
    private val redraw = Runnable { redrawQueued = false; invalidate() }
    private val listener = OnCarDataAvailableListener<Speed> { reading ->
        val raw = reading.rawSpeedMetersPerSecond
        val display = reading.displaySpeedMetersPerSecond
        val value = raw.validSpeed() ?: display.validSpeed()
        speed = when {
            value != null -> String.format(Locale.US, "%.1f km/h", kotlin.math.abs(value) * 3.6)
            raw.status == CarValue.STATUS_UNIMPLEMENTED && display.status == CarValue.STATUS_UNIMPLEMENTED -> "Unsupported"
            raw.status == CarValue.STATUS_UNKNOWN && display.status == CarValue.STATUS_UNKNOWN -> "Unknown"
            else -> "Unavailable"
        }
        if (subscribed && !redrawQueued) {
            redrawQueued = true
            handler.postDelayed(redraw, 1000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                try {
                    info.addSpeedListener(context.mainExecutor, listener)
                    subscribed = true
                } catch (_: SecurityException) {
                    speed = "Grant CAR_SPEED on the phone"
                    invalidate()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                handler.removeCallbacks(redraw)
                redrawQueued = false
                if (subscribed) runCatching { info.removeSpeedListener(listener) }
                subscribed = false
            }
        })
    }

    override fun onGetTemplate(): ListTemplate = ListTemplate.Builder()
        .setTitle("SensorProbe").setHeaderAction(Action.APP_ICON)
        .setSingleList(ItemList.Builder()
            .addItem(Row.Builder().setTitle("Vehicle speed").addText(speed).build())
            .addItem(Row.Builder().setTitle("Host theme").addText(if (carContext.isDarkMode) "Night" else "Day").build())
            .build()).build()

    private fun CarValue<Float>.validSpeed() = value?.takeIf { status == CarValue.STATUS_SUCCESS && it.isFinite() }
}
