package com.telesync.sensorprobe

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.*
import androidx.car.app.model.*
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.car.app.navigation.model.NavigationTemplate

class SensorProbeService : CarAppService() {
    override fun createHostValidator() = if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    } else {
        HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    }

    override fun onCreateSession(): Session = object : Session() {
        private var screen: SensorProbeScreen? = null

        init {
            lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onCreate(owner: LifecycleOwner) {
                    TripEngine.attach(carContext)
                    VehicleConnection.sessionStarted(owner)
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    if (VehicleConnection.sessionEnded(owner)) TripEngine.detach()
                }
            })
        }

        override fun onCreateScreen(intent: Intent): Screen {
            if (intent.action == TripNotification.STOP) TripEngine.stopTrip()
            return SensorProbeScreen(carContext).also { screen = it }
        }

        override fun onNewIntent(intent: Intent) {
            if (intent.action == TripNotification.STOP) TripEngine.stopTrip()
            screen?.invalidate()
        }

        override fun onCarConfigurationChanged(newConfiguration: Configuration) {
            screen?.refreshHud()
        }
    }
}

class SensorProbeScreen(context: CarContext) : Screen(context) {
    private val hud = CarHud(context)
    private val appManager = context.getCarService(AppManager::class.java)
    private var lastControlState: Pair<Boolean, Boolean>? = null
    private val update = object : Runnable {
        override fun run() {
            refreshHud()
            Disk.main.postDelayed(this, 1000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                appManager.setSurfaceCallback(hud)
                Disk.main.post(update)
            }

            override fun onStop(owner: LifecycleOwner) {
                Disk.main.removeCallbacks(update)
                appManager.setSurfaceCallback(null)
                hud.close()
            }
        })
    }

    internal fun refreshHud() {
        hud.update()
        val next = controlState()
        if (lastControlState != next) invalidate()
    }

    private fun controlState() = (TripEngine.state == TripEngine.State.RECORDING) to
        (VehicleConnection.connected && DriverRepository.active != null)

    override fun onGetTemplate(): Template {
        val (recording, canStart) = controlState().also { lastControlState = it }
        val toggle = Action.Builder().setTitle(if (recording) "Stop Trip" else "Start Trip")
            .setEnabled(recording || canStart)
            .setOnClickListener {
                if (TripEngine.state == TripEngine.State.RECORDING) TripEngine.stopTrip()
                else TripEngine.startTrip(carContext)
                refreshHud()
            }.build()
        val driver = Action.Builder().setIcon(CarIcon.Builder(
            IconCompat.createWithResource(carContext, R.drawable.ic_driver)).setTint(CarColor.DEFAULT).build())
            .setOnClickListener { screenManager.push(CarDriversScreen(carContext)) }.build()
        return NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(toggle).addAction(driver).build())
            .build()
    }
}

private class CarDriversScreen(context: CarContext) : Screen(context) {
    override fun onGetTemplate(): Template {
        val limit = carContext.getCarService(androidx.car.app.constraints.ConstraintManager::class.java)
            .getContentLimit(androidx.car.app.constraints.ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val items = ItemList.Builder()
        DriverRepository.profiles.sortedByDescending { it.isActive }.take(limit).forEach { driver ->
            items.addItem(Row.Builder().setTitle(driver.name).addText(if (driver.isActive) "Active" else "Switch driver")
                .setOnClickListener { DriverRepository.select(driver.id); finish() }.build())
        }
        return ListTemplate.Builder().setTitle("Drivers").setHeaderAction(Action.BACK)
            .setSingleList(items.build()).build()
    }
}
