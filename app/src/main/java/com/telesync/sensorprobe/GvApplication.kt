package com.telesync.sensorprobe

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.car.app.notification.CarAppExtender
import androidx.car.app.notification.CarPendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.color.DynamicColors
import java.util.Locale

class GvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DriverRepository.initialize(this)
        TripStore.initialize(this)
        VehicleConnection.initialize(this)
        TripEngine.setAutoPauseDelayMs(GvSettings.autoPauseSeconds(this) * 1000L)
        TripEngine.setAutoStartEnabled(GvSettings.autoStart(this))
        TripEngine.setSpeedLimitKmh(GvSettings.speedLimitKmh(this))
        TripEngine.setPeakWeightingEnabled(GvSettings.peakWeighting(this))
        DriverPrompt.setEnabled(GvSettings.promptDriver(this))
        GvTheme.select(GvSettings.accentTheme(this))
        FleetManager.initialize(this)
        DynamicColors.applyToActivitiesIfAvailable(this,
            com.google.android.material.color.DynamicColorsOptions.Builder()
                .setPrecondition { activity, _ -> GvSettings.matchPhone(activity) }.build())
    }
}

object GvSettings {
    val autoPauseOptions = listOf(15, 30, 60, 120, 0)
    const val DEFAULT_AUTO_PAUSE_SECONDS = 120
    private fun prefs(context: Context) = context.getSharedPreferences("gv_settings", Context.MODE_PRIVATE)
    fun matchPhone(context: Context) = prefs(context).getBoolean("dynamic", false)
    fun set(context: Context, key: String, value: Boolean) = prefs(context).edit().putBoolean(key, value).apply()
    fun autoPauseSeconds(context: Context): Int =
        prefs(context).getInt("auto_pause_seconds", DEFAULT_AUTO_PAUSE_SECONDS)
            .takeIf { it in autoPauseOptions } ?: DEFAULT_AUTO_PAUSE_SECONDS
    fun setAutoPauseSeconds(context: Context, seconds: Int) {
        val value = seconds.takeIf { it in autoPauseOptions } ?: DEFAULT_AUTO_PAUSE_SECONDS
        prefs(context).edit().putInt("auto_pause_seconds", value).apply()
        TripEngine.setAutoPauseDelayMs(value * 1000L)
    }
    fun autoStart(context: Context): Boolean = prefs(context).getBoolean("auto_start", false)
    fun setAutoStart(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("auto_start", enabled).apply()
        TripEngine.setAutoStartEnabled(enabled)
    }
    fun promptDriver(context: Context): Boolean = prefs(context).getBoolean("prompt_driver", true)
    fun setPromptDriver(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("prompt_driver", enabled).apply()
        DriverPrompt.setEnabled(enabled)
    }
    fun accentTheme(context: Context): String =
        prefs(context).getString("accent_theme", GvTheme.presets.first().name)
            ?.takeIf { name -> GvTheme.presets.any { it.name == name } } ?: GvTheme.presets.first().name
    fun setAccentTheme(context: Context, name: String) {
        val selected = GvTheme.select(name)
        prefs(context).edit().putString("accent_theme", selected.name).apply()
        GvTripWidgetProvider.refresh(context)
    }
    fun speedLimitKmh(context: Context): Int =
        prefs(context).getInt("speed_limit_kmh", SafetyConfig.DEFAULT_SPEED_LIMIT_KMH)
            .takeIf { it in SafetyConfig.speedLimitOptions } ?: SafetyConfig.DEFAULT_SPEED_LIMIT_KMH
    fun setSpeedLimitKmh(context: Context, limitKmh: Int) {
        val value = limitKmh.takeIf { it in SafetyConfig.speedLimitOptions } ?: SafetyConfig.DEFAULT_SPEED_LIMIT_KMH
        prefs(context).edit().putInt("speed_limit_kmh", value).apply()
        TripEngine.setSpeedLimitKmh(value)
    }
    fun peakWeighting(context: Context): Boolean = prefs(context).getBoolean("peak_weighting", true)
    fun setPeakWeighting(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("peak_weighting", enabled).apply()
        TripEngine.setPeakWeightingEnabled(enabled)
    }
}

class StopTripReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == TripNotification.STOP) TripEngine.togglePause()
    }
}

object TripNotification {
    const val STOP = "com.telesync.sensorprobe.STOP_TRIP"
    const val CHANNEL = "active_trip"
    private const val ID = 81
    private var application: Context? = null
    private val update = object : Runnable {
        override fun run() {
            val context = application ?: return
            publish(context)
            GvTripWidgetProvider.refresh(context)
            Disk.main.postDelayed(this, 5000)
        }
    }

    fun start(context: Context) {
        stop()
        application = context.applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Active trip", NotificationManager.IMPORTANCE_LOW))
        Disk.main.post(update)
    }

    fun stop() {
        Disk.main.removeCallbacks(update)
        application?.getSystemService(NotificationManager::class.java)?.cancel(ID)
        application = null
    }

    @SuppressLint("MissingPermission")
    private fun publish(context: Context) {
        val trip = TripEngine.trip ?: return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val phoneView = PendingIntent.getActivity(context, 80, Intent(context, MainActivity::class.java), flags)
        val stop = PendingIntent.getBroadcast(context, 81, Intent(context, StopTripReceiver::class.java).setAction(STOP), flags)
        val title = if (TripEngine.state == TripEngine.State.PAUSED) "GV-Connect · Paused" else "GV-Connect · Recording"
        val alert = TripEngine.activeAlertBadge
        val details = String.format(Locale.US, "%s · %s · %.2f km",
            elapsed(trip.durationMs), TripEngine.speedText, trip.distanceKm) +
            (alert?.let { " · $it" }.orEmpty())
        val icon = R.drawable.ic_launcher_monochrome
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon).setContentTitle(title).setContentText(details).setOngoing(true)
            .setColor(0xFF527261.toInt())
            .setOnlyAlertOnce(true).setContentIntent(phoneView)
        if (!TripEngine.autoPaused) builder.addAction(icon, TripEngine.pauseAction, stop)
        builder.addAction(icon, "View Trip", phoneView)
        if (VehicleConnection.connected) {
            val view = CarPendingIntent.getCarApp(context, 82, Intent(context, SensorProbeService::class.java), flags)
            val carStop = CarPendingIntent.getCarApp(context, 83,
                Intent(context, SensorProbeService::class.java).setAction(STOP), flags)
            val car = CarAppExtender.Builder().setChannelId(CHANNEL).setSmallIcon(icon)
                .setContentTitle(title).setContentText(details).setContentIntent(view)
            if (!TripEngine.autoPaused) car.addAction(icon, TripEngine.pauseAction, carStop)
            builder.extend(car.addAction(icon, "View Trip", view).build())
        }
        try {
            manager.notify(ID, builder.build())
        } catch (_: SecurityException) {
            // Notification permission can be revoked while recording.
        }
    }
}
