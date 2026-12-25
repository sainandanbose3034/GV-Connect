package com.telesync.sensorprobe

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.*
import androidx.car.app.model.*
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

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
                    DriverPrompt.onDisconnected()
                    VehicleConnection.sessionStarted(owner)
                    TripEngine.attach(carContext)
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    if (VehicleConnection.sessionEnded(owner)) TripEngine.detach()
                }
            })
        }

        override fun onCreateScreen(intent: Intent): Screen {
            val fromNotification = intent.action == TripNotification.STOP
            if (fromNotification) TripEngine.togglePause()
            val promptEnabled = GvSettings.promptDriver(carContext)
            val tripActive = TripEngine.active
            val showPickerFirst = !fromNotification && promptEnabled && !tripActive
            android.util.Log.i("GV-Connect",
                "onCreateScreen fromNotif=$fromNotification promptEnabled=$promptEnabled tripActive=$tripActive profiles=${DriverRepository.profiles.size} -> showPickerFirst=$showPickerFirst")
            return if (showPickerFirst) {
                CarDriversScreen(carContext, pickOnConnect = true) { next ->
                    screen = next
                }
            } else {
                SensorProbeScreen(carContext, allowDriverPrompt = false).also { screen = it }
            }
        }

        override fun onNewIntent(intent: Intent) {
            if (intent.action == TripNotification.STOP) TripEngine.togglePause()
            screen?.invalidate()
        }

        override fun onCarConfigurationChanged(newConfiguration: Configuration) {
            screen?.invalidate()
        }
    }
}

class SensorProbeScreen(context: CarContext, private val allowDriverPrompt: Boolean = true) : Screen(context) {
    private var driverPromptShown = false
    private val update = object : Runnable {
        override fun run() {
            invalidate()
            Disk.main.postDelayed(this, 2000)
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                Disk.main.post(update)
                if (allowDriverPrompt && !driverPromptShown &&
                    DriverPrompt.shouldPrompt(VehicleConnection.connected, TripEngine.active)) {
                    driverPromptShown = true
                    screenManager.push(CarDriversScreen(carContext, pickOnConnect = true))
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                Disk.main.removeCallbacks(update)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val state = TripEngine.state
        val trip = TripEngine.trip
        val driverName = trip?.driverName ?: DriverRepository.active?.name ?: "Driver"
        val summary = when (state) {
            TripEngine.State.IDLE -> "Ready · auto-starts above 15 km/h"
            TripEngine.State.PAUSED -> "Paused · ${elapsed(trip?.durationMs ?: 0)}"
            TripEngine.State.RECORDING -> String.format(
                Locale.US,
                "Recording · %s · %.2f km",
                elapsed(trip?.durationMs ?: 0),
                trip?.distanceKm ?: 0.0
            )
        }
        val toggle = Action.Builder()
            .setTitle(when (state) {
                TripEngine.State.RECORDING, TripEngine.State.PAUSED -> TripEngine.pauseAction
                TripEngine.State.IDLE -> "Start Trip"
            })
            .setEnabled(!TripEngine.autoPaused && (TripEngine.active || TripEngine.canStart))
            .setOnClickListener {
                if (TripEngine.active) TripEngine.togglePause()
                else TripEngine.startTrip(carContext)
                invalidate()
            }
            .build()
        val switchDriver = Action.Builder()
            .setTitle("Driver")
            .setOnClickListener { screenManager.push(CarDriversScreen(carContext)) }
            .build()
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle(driverName).addText(summary).build())
            .addAction(toggle)
            .addAction(switchDriver)
            .build()
        return PaneTemplate.Builder(pane)
            .setTitle("GV-Connect")
            .build()
    }
}

private class CarDriversScreen(
    context: CarContext,
    private val pickOnConnect: Boolean = false,
    private val onRootReplaced: ((SensorProbeScreen) -> Unit)? = null
) : Screen(context) {
    private val driverChanged: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                DriverRepository.listeners.add(driverChanged)
            }

            override fun onStop(owner: LifecycleOwner) {
                DriverRepository.listeners.remove(driverChanged)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val profiles = DriverRepository.profiles
        val headerAction = if (pickOnConnect) Action.APP_ICON else Action.BACK
        if (profiles.isEmpty()) {
            return ListTemplate.Builder()
                .setTitle(if (pickOnConnect) "Choose driver" else "Drivers")
                .setHeaderAction(headerAction)
                .setLoading(true)
                .build()
        }
        val limit = carContext.getCarService(androidx.car.app.constraints.ConstraintManager::class.java)
            .getContentLimit(androidx.car.app.constraints.ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        val items = ItemList.Builder()
        profiles.sortedByDescending { it.isActive }.take(limit).forEach { driver ->
            items.addItem(Row.Builder().setTitle(driver.name).addText(if (driver.isActive) "Active" else "Switch driver")
                .setOnClickListener {
                    android.util.Log.i("GV-Connect", "Driver picked: ${driver.name} (pickOnConnect=$pickOnConnect)")
                    DriverRepository.select(driver.id)
                    DriverPrompt.markPicked()
                    if (onRootReplaced != null) {
                        val home = SensorProbeScreen(carContext, allowDriverPrompt = false)
                        onRootReplaced.invoke(home)
                        screenManager.push(home)
                        screenManager.remove(this)
                    } else {
                        finish()
                    }
                    switchToGoogleMaps()
                }.build())
        }
        return ListTemplate.Builder()
            .setTitle(if (pickOnConnect) "Choose driver" else "Drivers")
            .setHeaderAction(headerAction)
            .setSingleList(items.build()).build()
    }

    private fun switchToGoogleMaps() {
        val candidates = listOf(
            Intent(CarContext.ACTION_NAVIGATE, android.net.Uri.parse("geo:0,0"))
                .setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q="))
                .setPackage("com.google.android.apps.maps"),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0"))
        )
        for (intent in candidates) {
            try {
                carContext.startCarApp(intent)
                android.util.Log.i("GV-Connect", "startCarApp OK: ${intent.action} ${intent.data} pkg=${intent.`package`}")
                return
            } catch (e: Exception) {
                android.util.Log.w("GV-Connect", "startCarApp failed: ${intent.action} ${intent.data} pkg=${intent.`package`} -> ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        android.util.Log.w("GV-Connect", "All switchToGoogleMaps intents rejected by host")
    }
}
