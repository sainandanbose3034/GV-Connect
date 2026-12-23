package com.telesync.sensorprobe

import android.content.Context
import android.os.SystemClock
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.*
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

fun elapsed(ms: Long) = String.format(Locale.US, "%02d:%02d:%02d",
    ms / 3600000, ms / 60000 % 60, ms / 1000 % 60)

internal fun smoothness(brake: Int, accel: Int, corner: Int, bump: Int) =
    (100 - 8L * brake - 6L * accel - 4L * corner - 3L * bump).coerceIn(0, 100).toInt()

internal class TripMeter(private val start: Long, private val wallStart: Long,
                         val driver: Driver, private val previous: Trip? = null) {
    private val id = previous?.id ?: UUID.randomUUID().toString()
    private var lastTime: Long? = null
    private var lastSpeed = 0.0
    private var distance = previous?.distanceKm ?: 0.0
    private var moving = previous?.movingTimeMs ?: 0L
    private var idle = previous?.idleTimeMs ?: 0L
    private var peak = previous?.maxSpeedKmh ?: 0.0
    private var count = previous?.sampleCount ?: 0
    private var stops = previous?.stopsCount ?: 0
    private var brake = previous?.harshBrakeCount ?: 0
    private var accel = previous?.rapidAccelCount ?: 0
    private var corner = previous?.sharpCornerCount ?: 0
    private var bump = previous?.bumpCount ?: 0
    private var motionSamples = if (previous?.smoothnessScore != null) 1 else 0
    private var pausedAt: Long? = null
    private var pausedDuration = 0L

    fun pause(now: Long) {
        if (pausedAt != null) return
        val dt = interval(now)
        distance += lastSpeed * dt / 1_000_000
        if (lastSpeed > 1.0 / 3.6) moving += dt else idle += dt
        lastTime = null
        pausedAt = now
    }

    fun resume(now: Long) {
        pausedAt?.let { pausedDuration += now - it }
        pausedAt = null
    }
    private val lastEvents = LongArray(4) { -10_000L }
    private fun interval(now: Long) = (lastTime?.let { now - it } ?: 0L).coerceIn(0, 5000)

    fun sample(now: Long, mps: Double?) {
        val sampleGap = lastTime?.let { now - it } ?: 0L
        val dt = interval(now)
        distance += lastSpeed * dt / 1_000_000
        if (lastSpeed > 1.0 / 3.6) moving += dt else idle += dt
        if (mps == null) {
            lastTime = null
            return
        }
        if (sampleGap in 1..5000 && lastSpeed > 1.0 / 3.6 && mps <= 1.0 / 3.6) stops++
        if (sampleGap in 200..3000) {
            motionSamples++
            val change = (mps - lastSpeed) * 1000 / dt
            if (change <= -3.0 && event(0, now)) brake++
            if (change >= 3.0 && event(1, now)) accel++
        }
        lastTime = now
        lastSpeed = mps
        peak = maxOf(peak, mps * 3.6)
        count++
    }

    private fun event(index: Int, now: Long): Boolean {
        if (now - lastEvents[index] < 3000) return false
        lastEvents[index] = now
        return true
    }

    fun inertial(now: Long, magnitude: Double, gyro: Boolean) {
        motionSamples++
        if (gyro && magnitude >= 0.55 && event(2, now)) corner++
        if (!gyro && abs(magnitude - 9.81) >= 4.0 && event(3, now)) bump++
    }

    fun snapshot(now: Long, end: Long, finish: Boolean = false): Trip {
        val dt = if (finish) interval(now) else 0L
        val km = distance + lastSpeed * dt / 1_000_000
        val duration = (previous?.durationMs ?: 0L) + ((pausedAt ?: now) - start - pausedDuration).coerceAtLeast(0)
        val movingTotal = moving + if (lastSpeed > 1.0 / 3.6) dt else 0
        val idleTotal = idle + if (lastSpeed <= 1.0 / 3.6) dt else 0
        return Trip(id, driver.id, driver.name, wallStart, end, duration, movingTotal, idleTotal,
            km, if (duration > 0) km * 3_600_000 / duration else 0.0,
            if (movingTotal > 0) km * 3_600_000 / movingTotal else 0.0, peak, stops, brake, accel,
            if (motionSamples > 0) smoothness(brake, accel, corner, bump) else null,
            count, corner, bump)
    }
}

internal const val AUTO_START_SPEED_MPS = 15.0 / 3.6

internal fun shouldAutoPause(stationarySince: Long?, now: Long, delayMs: Long): Boolean =
    delayMs > 0L && stationarySince != null && now - stationarySince >= delayMs

internal fun shouldAutoStart(enabled: Boolean, active: Boolean, canStart: Boolean,
                             previousSpeedMps: Double?, currentSpeedMps: Double): Boolean =
    enabled && !active && canStart &&
        currentSpeedMps > AUTO_START_SPEED_MPS &&
        (previousSpeedMps == null || previousSpeedMps <= AUTO_START_SPEED_MPS)

object TripEngine {
    enum class State { IDLE, RECORDING, PAUSED }
    private var manualPause = false
    private var parked = false
    private var stationarySince: Long? = null
    private var autoPauseDelayMs = 120_000L
    private var autoStartEnabled = false
    private var appContext: Context? = null
    private var lastCheckpoint: Long? = null
    val autoPaused get() = active && parked && !manualPause
    val pauseAction get() = when {
        autoPaused -> "Auto Paused"
        state == State.PAUSED -> "Resume Trip"
        else -> "Pause Trip"
    }
    val active get() = meter != null
    val previousTrip get() = TripStore.saved.firstOrNull { it.driverId == DriverRepository.active?.id }
    private var meter: TripMeter? = null
    private var completed: Trip? = null
    private val disconnect = mutableListOf<() -> Unit>()
    private var carGeneration = 0
    private var reading: Double? = null
    private var received = 0L
    private var status = "Waiting for vehicle speed"
    private var finalizing = false
    val canStart get() = !active && !finalizing && !saveFailed && VehicleConnection.connected && DriverRepository.active != null
    var saveFailed = false
        private set
    val state get() = when {
        !active -> State.IDLE
        parked || manualPause -> State.PAUSED
        else -> State.RECORDING
    }
    val trip get() = meter?.snapshot(SystemClock.elapsedRealtime(), System.currentTimeMillis(), true) ?: completed
    val tripDriver get() = meter?.driver ?: DriverRepository.active
    private val freshSpeed get() = reading?.takeIf { SystemClock.elapsedRealtime() - received <= 5000 }
    val liveSpeedKmh get() = freshSpeed?.times(3.6)
    val motionText get() = freshSpeed?.let { if (it > 1.0 / 3.6) "Moving" else "Stationary" } ?: "Motion unknown"
    val speedText get() = freshSpeed?.let { String.format(Locale.US, "%.1f km/h", it * 3.6) }
        ?: if (reading != null) "Speed unavailable" else status

    fun startTrip(context: Context, resumePrevious: Boolean = false) {
        if (!canStart) return
        val driver = DriverRepository.active ?: return
        val previous = if (resumePrevious) previousTrip ?: return else null
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        manualPause = false
        completed = null
        meter = TripMeter(now, previous?.startTimeMs ?: wall, driver, previous)
        if (parked) meter?.pause(now) else freshSpeed?.let { meter?.sample(now, it) }
        saveFailed = false
        checkpoint(now, force = true)
        TripNotification.start(context)
        GvTripWidgetProvider.refresh(context)
    }

    fun togglePause() {
        if (!active || autoPaused) return
        manualPause = !manualPause
        applyPause(SystemClock.elapsedRealtime())
    }

    private fun applyPause(now: Long) {
        val current = meter ?: return
        if (parked || manualPause) current.pause(now) else current.resume(now)
        checkpoint(now, force = true)
        appContext?.let { GvTripWidgetProvider.refresh(it) }
    }

    private fun checkpoint(now: Long, force: Boolean = false) {
        val current = meter ?: return
        if (!force && lastCheckpoint?.let { now - it < 5000 } == true) return
        lastCheckpoint = now
        TripStore.checkpoint(current.snapshot(now, System.currentTimeMillis(), true))
    }

    fun setAutoPauseDelayMs(delayMs: Long) {
        autoPauseDelayMs = delayMs.coerceAtLeast(0L)
        if (!active) return
        val now = SystemClock.elapsedRealtime()
        val stationary = autoPauseDelayMs > 0L && reading != null &&
            now - received <= 5000 && shouldAutoPause(stationarySince, now, autoPauseDelayMs)
        if (parked != stationary && (autoPauseDelayMs == 0L || stationary)) {
            parked = stationary
            applyPause(now)
        }
    }

    fun setAutoStartEnabled(enabled: Boolean) {
        autoStartEnabled = enabled
    }

    private fun speed(now: Long, mps: Double) {
        val previousSpeed = reading
        if (mps > 1.0 / 3.6 || now - received > 5000 || reading == null) stationarySince = null
        if (mps <= 1.0 / 3.6 && stationarySince == null) stationarySince = now
        reading = mps
        received = now
        var autoStarted = false
        if (shouldAutoStart(autoStartEnabled, active, canStart, previousSpeed, mps)) {
            appContext?.let {
                parked = false
                startTrip(it)
                autoStarted = active
            }
        }
        val stationary = shouldAutoPause(stationarySince, now, autoPauseDelayMs)
        if (parked != stationary) {
            parked = stationary
            applyPause(now)
        }
        if (!autoStarted && state == State.RECORDING) meter?.sample(now, mps)
        checkpoint(now)
    }

    fun onDisconnected() {
        meter?.snapshot(SystemClock.elapsedRealtime(), System.currentTimeMillis(), true)?.let { result ->
            completed = result
            meter = null
            finalizing = true
            TripStore.checkpoint(result)
            TripStore.append(result) {
                finalizing = false
                saveFailed = !it
            }
            TripNotification.stop()
            appContext?.let { GvTripWidgetProvider.refresh(it) }
        }
        reading = null
        parked = false
        stationarySince = null
        status = "Waiting for vehicle speed"
        appContext?.let { GvTripWidgetProvider.refresh(it) }
    }

    private fun CarValue<Float>.validSpeed() =
        value?.takeIf { status == CarValue.STATUS_SUCCESS && it.isFinite() }?.let { abs(it.toDouble()) }

    fun attach(context: CarContext) {
        detach()
        appContext = context.applicationContext
        val generation = carGeneration
        val hardware = context.getCarService(CarHardwareManager::class.java)
        val info = hardware.carInfo
        val sensors = hardware.carSensors
        val executor = context.mainExecutor
        val rate = CarSensors.UPDATE_RATE_UI
        val speedListener = OnCarDataAvailableListener<Speed> {
            if (generation != carGeneration || !VehicleConnection.connected) return@OnCarDataAvailableListener
            val raw = it.rawSpeedMetersPerSecond
            val display = it.displaySpeedMetersPerSecond
            val value = raw.validSpeed() ?: display.validSpeed()
            val now = SystemClock.elapsedRealtime()
            if (value != null) speed(now, value)
            else {
                reading = null
                stationarySince = null
                status = if (raw.status == CarValue.STATUS_UNIMPLEMENTED &&
                    display.status == CarValue.STATUS_UNIMPLEMENTED) "Vehicle speed unsupported"
                    else "Vehicle speed unavailable"
                meter?.sample(now, null)
                checkpoint(now, force = true)
            }
        }
        val accelerometer = OnCarDataAvailableListener<Accelerometer> {
            if (generation == carGeneration) inertial(it.forces, false)
        }
        val gyroscope = OnCarDataAvailableListener<Gyroscope> {
            if (generation == carGeneration) inertial(it.rotations, true)
        }
        register({ info.addSpeedListener(executor, speedListener) }, { info.removeSpeedListener(speedListener) })
        register({ sensors.addAccelerometerListener(rate, executor, accelerometer) }, { sensors.removeAccelerometerListener(accelerometer) })
        register({ sensors.addGyroscopeListener(rate, executor, gyroscope) }, { sensors.removeGyroscopeListener(gyroscope) })
    }

    private fun inertial(value: CarValue<List<Float>>, gyro: Boolean) {
        if (state != State.RECORDING || !VehicleConnection.connected || value.status != CarValue.STATUS_SUCCESS || freshSpeed?.let { it > 1 } != true) return
        val axes = value.value ?: return
        if (axes.size < 3 || axes.take(3).any { !it.isFinite() }) return
        val magnitude = sqrt(axes.take(3).sumOf { it.toDouble() * it })
        meter?.inertial(SystemClock.elapsedRealtime(), magnitude, gyro)
    }

    private fun register(add: () -> Unit, remove: () -> Unit) {
        try {
            add()
            disconnect.add(remove)
        } catch (_: SecurityException) {
            // The host can grant each sensor permission independently.
        } catch (_: UnsupportedOperationException) {
            // Older hosts may omit individual sensors.
        }
    }

    fun detach() {
        carGeneration++
        appContext = null
        disconnect.forEach { runCatching(it) }
        disconnect.clear()
        reading = null
        stationarySince = null
        status = "Waiting for vehicle speed"
        val now = SystemClock.elapsedRealtime()
        meter?.sample(now, null)
        checkpoint(now, force = true)
    }
}
