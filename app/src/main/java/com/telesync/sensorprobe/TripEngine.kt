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
                         val driver: Driver) {
    private val id = UUID.randomUUID().toString()
    private var lastTime: Long? = null
    private var lastSpeed = 0.0
    private var distance = 0.0
    private var moving = 0L
    private var idle = 0L
    private var peak = 0.0
    private var count = 0
    private var stops = 0
    private var brake = 0
    private var accel = 0
    private var corner = 0
    private var bump = 0
    private var motionSamples = 0
    private val lastEvents = LongArray(4) { -10_000L }
    private fun interval(now: Long) = (lastTime?.let { now - it } ?: 0L).takeIf { it in 1..5000 } ?: 0L

    fun sample(now: Long, mps: Double?) {
        if (mps == null) {
            lastTime = null
            return
        }
        val dt = interval(now)
        distance += lastSpeed * dt / 1_000_000
        if (lastSpeed > 1.0 / 3.6) moving += dt else idle += dt
        if (dt > 0 && lastSpeed > 1.0 / 3.6 && mps <= 1.0 / 3.6) stops++
        if (dt in 200..3000) {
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
        val duration = (now - start).coerceAtLeast(0)
        val movingTotal = moving + if (lastSpeed > 1.0 / 3.6) dt else 0
        val idleTotal = idle + if (lastSpeed <= 1.0 / 3.6) dt else 0
        return Trip(id, driver.id, driver.name, wallStart, end, duration, movingTotal, idleTotal,
            km, if (duration > 0) km * 3_600_000 / duration else 0.0,
            if (movingTotal > 0) km * 3_600_000 / movingTotal else 0.0, peak, stops, brake, accel,
            if (motionSamples > 0) smoothness(brake, accel, corner, bump) else null,
            count, corner, bump)
    }
}

object TripEngine {
    enum class State { IDLE, RECORDING }
    private var meter: TripMeter? = null
    private var completed: Trip? = null
    private val disconnect = mutableListOf<() -> Unit>()
    private var carGeneration = 0
    private var reading: Double? = null
    private var received = 0L
    private var status = "Waiting for vehicle speed"
    var saveFailed = false
        private set
    val state get() = if (meter == null) State.IDLE else State.RECORDING
    val trip get() = meter?.snapshot(SystemClock.elapsedRealtime(), System.currentTimeMillis()) ?: completed
    val tripDriver get() = meter?.driver ?: DriverRepository.active
    private val freshSpeed get() = reading?.takeIf { SystemClock.elapsedRealtime() - received <= 5000 }
    val liveSpeedKmh get() = freshSpeed?.times(3.6)
    val motionText get() = freshSpeed?.let { if (it > 1.0 / 3.6) "Moving" else "Stationary" } ?: "Motion unknown"
    val speedText get() = freshSpeed?.let { String.format(Locale.US, "%.1f km/h", it * 3.6) }
        ?: if (reading != null) "Speed unavailable" else status

    fun startTrip(context: Context) {
        if (meter != null || !VehicleConnection.connected) return
        val driver = DriverRepository.active ?: return
        meter = TripMeter(SystemClock.elapsedRealtime(), System.currentTimeMillis(), driver)
        saveFailed = false
        TripNotification.start(context)
    }

    fun stopTrip() {
        val result = meter?.snapshot(SystemClock.elapsedRealtime(), System.currentTimeMillis(), true) ?: return
        completed = result
        meter = null
        TripNotification.stop()
        TripStore.append(result) { saveFailed = !it }
    }

    private fun speed(now: Long, mps: Double) {
        reading = mps
        received = now
        meter?.sample(now, mps)
    }

    fun onDisconnected() {
        stopTrip()
        reading = null
        status = "Waiting for vehicle speed"
    }

    private fun CarValue<Float>.validSpeed() =
        value?.takeIf { status == CarValue.STATUS_SUCCESS && it.isFinite() }?.let { abs(it.toDouble()) }

    fun attach(context: CarContext) {
        detach()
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
                status = if (raw.status == CarValue.STATUS_UNIMPLEMENTED &&
                    display.status == CarValue.STATUS_UNIMPLEMENTED) "Vehicle speed unsupported"
                    else "Vehicle speed unavailable"
                meter?.sample(now, null)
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
        if (!VehicleConnection.connected || value.status != CarValue.STATUS_SUCCESS || freshSpeed?.let { it > 1 } != true) return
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
        disconnect.forEach { runCatching(it) }
        disconnect.clear()
        reading = null
        status = "Waiting for vehicle speed"
        meter?.sample(SystemClock.elapsedRealtime(), null)
    }
}
