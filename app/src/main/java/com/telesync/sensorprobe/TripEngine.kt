package com.telesync.sensorprobe

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.*
import java.time.Instant
import java.time.ZoneId
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Tunable driving-safety thresholds kept in one place for post-drive calibration. */
internal object SafetyConfig {
    // Scoring source: speed-derived acceleration & jerk only by default (car IMU is optional).
    const val USE_CAR_IMU_FOR_SCORING = false

    // Sampling & rolling ring buffer
    const val BUFFER_WINDOW_MS = 15_000L
    const val GRAVITY_ALPHA = 0.90
    const val ACCEL_SMOOTH_ALPHA = 0.45
    const val MIN_SPEED_GAP_MS = 150L
    const val MAX_SPEED_GAP_MS = 5_000L
    const val MAX_VALID_ACCEL_MPS2 = 12.0
    const val MAX_INTERVAL_MS = 5_000L
    const val MOVING_SPEED_MPS = 1.0 / 3.6

    // Event thresholds (tuned for real-world Grand Vitara speed-derived kinematics)
    const val HARSH_BRAKE_MPS2 = -2.5
    const val HARSH_ACCEL_MPS2 = 2.2
    const val HARSH_JERK_MPS3 = 2.5
    const val ACCEL_SURGE_MPS2 = 3.2
    const val ACCEL_TREND_CONFIRM_MPS2 = 1.2
    const val ABT_SPEED_ACCEL_MPS2 = 2.5
    const val BUMP_ACCEL_MPS2 = 4.0
    const val HARSH_TURN_RAD_S = 0.55
    const val HARSH_TURN_MIN_SPEED_MPS = 10.0 / 3.6
    const val TURN_WINDOW_MS = 4_000L
    const val EVENT_COOLDOWN_MS = 3_000L

    // Sustained & compound events
    const val OSL_HYSTERESIS_KMH = 4.0
    const val FAB_WINDOW_MS = 45_000L
    const val FAB_MIN_EVENTS = 3
    const val FAB_COOLDOWN_MS = 45_000L
    const val PROLONGED_DRIVE_MS = 3L * 3_600_000L
    const val REST_RESET_MS = 15L * 60_000L

    // Offline local time-of-day windows (end hour exclusive)
    const val PEAK_MORNING_START_HR = 8
    const val PEAK_MORNING_END_HR = 11
    const val PEAK_EVENING_START_HR = 17
    const val PEAK_EVENING_END_HR = 21

    // Score formula & eligibility
    const val MIN_SCORE_DISTANCE_KM = 0.2
    const val SHORT_TRIP_FILTER_KM = 1.0
    const val PEAK_EVENT_MULTIPLIER = 1.25
    const val PENALTY_HB = 8.0
    const val PENALTY_HA = 6.0
    const val PENALTY_HT = 5.0
    const val PENALTY_ABT = 7.0
    const val PENALTY_BAT = 7.0
    const val PENALTY_OSL = 6.0
    const val PENALTY_OSL_PER_MIN = 3.0
    const val PENALTY_FAB = 9.0
    const val PENALTY_BUMP = 1.5
    const val PENALTY_JERK = 2.0
    const val DISTANCE_NORM_FLOOR_KM = 2.0
    const val DISTANCE_NORM_REF_KM = 10.0

    // Rating bands
    const val BAND_EXCELLENT_MIN = 85
    const val BAND_GOOD_MIN = 68
    const val BAND_FAIR_MIN = 50

    // Default user settings
    const val DEFAULT_SPEED_LIMIT_KMH = 80
    val speedLimitOptions = listOf(0, 60, 80, 90, 100, 120)
}

fun elapsed(ms: Long) = String.format(Locale.US, "%02d:%02d:%02d",
    ms / 3600000, ms / 60000 % 60, ms / 1000 % 60)

internal fun smoothness(brake: Int, accel: Int, corner: Int, bump: Int) =
    (100 - 8L * brake - 6L * accel - 4L * corner - 3L * bump).coerceIn(0, 100).toInt()

internal fun safetyBand(score: Int?): String = when {
    score == null -> "N/A"
    score >= SafetyConfig.BAND_EXCELLENT_MIN -> "Excellent"
    score >= SafetyConfig.BAND_GOOD_MIN -> "Good"
    score >= SafetyConfig.BAND_FAIR_MIN -> "Fair"
    else -> "Needs Focus"
}

internal fun isPeakHour(wallTimeMs: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    val hour = Instant.ofEpochMilli(wallTimeMs).atZone(zone).hour
    return hour in SafetyConfig.PEAK_MORNING_START_HR until SafetyConfig.PEAK_MORNING_END_HR ||
        hour in SafetyConfig.PEAK_EVENING_START_HR until SafetyConfig.PEAK_EVENING_END_HR
}

internal fun safetyScore(
    distanceKm: Double,
    brake: Int,
    accel: Int,
    turn: Int,
    bump: Int,
    accelBeforeTurn: Int,
    brakeAfterTurn: Int,
    overSpeedCount: Int,
    overSpeedMs: Long,
    frequentAccelBrake: Int,
    peakHoursEventCount: Int,
    peakWeightingEnabled: Boolean,
    jerkCount: Int = 0
): Int? {
    if (distanceKm < SafetyConfig.MIN_SCORE_DISTANCE_KM) return null
    val rawPenalty =
        SafetyConfig.PENALTY_HB * brake +
        SafetyConfig.PENALTY_HA * accel +
        SafetyConfig.PENALTY_HT * turn +
        SafetyConfig.PENALTY_ABT * accelBeforeTurn +
        SafetyConfig.PENALTY_BAT * brakeAfterTurn +
        SafetyConfig.PENALTY_OSL * overSpeedCount +
        SafetyConfig.PENALTY_OSL_PER_MIN * (overSpeedMs / 60_000.0) +
        SafetyConfig.PENALTY_FAB * frequentAccelBrake +
        SafetyConfig.PENALTY_BUMP * bump +
        SafetyConfig.PENALTY_JERK * jerkCount
    val totalEvents = brake + accel + turn + accelBeforeTurn + brakeAfterTurn +
        overSpeedCount + frequentAccelBrake + bump + jerkCount
    val peakShare = if (peakWeightingEnabled && totalEvents > 0) {
        (peakHoursEventCount.toDouble() / totalEvents).coerceIn(0.0, 1.0)
    } else 0.0
    val multiplier = 1.0 + peakShare * (SafetyConfig.PEAK_EVENT_MULTIPLIER - 1.0)
    val normFactor = (SafetyConfig.DISTANCE_NORM_REF_KM /
        maxOf(distanceKm, SafetyConfig.DISTANCE_NORM_FLOOR_KM)).coerceIn(0.25, 1.0)
    return (100.0 - rawPenalty * multiplier * normFactor).roundToInt().coerceIn(0, 100)
}

internal data class SpeedSample(val timeMs: Long, val mps: Double, val accelMps2: Double?)
internal data class ImuSample(
    val timeMs: Long,
    val x: Double,
    val y: Double,
    val z: Double,
    val gyro: Boolean,
    val dynamicMag: Double
)

internal class TripMeter(
    private val start: Long,
    private val wallStart: Long,
    val driver: Driver,
    private val previous: Trip? = null,
    private var speedLimitKmh: Int = 0,
    private var peakWeightingEnabled: Boolean = true,
    private val timeZone: ZoneId = ZoneId.systemDefault()
) {
    private val id = previous?.id ?: UUID.randomUUID().toString()
    val tripId: String get() = id
    var onEvent: ((String) -> Unit)? = null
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
    private var accelBeforeTurn = previous?.accelBeforeTurnCount ?: 0
    private var brakeAfterTurn = previous?.brakeAfterTurnCount ?: 0
    private var overSpeedCount = previous?.overSpeedCount ?: 0
    private var overSpeedMs = previous?.overSpeedMs ?: 0L
    private var frequentAccelBrake = previous?.frequentAccelBrakeCount ?: 0
    private var prolongedDriving = previous?.prolongedDrivingCount ?: 0
    private var peakEvents = previous?.peakHoursEventCount ?: 0
    private var jerkCount = previous?.jerkCount ?: 0
    private var lastAccelMps2: Double? = null
    private var smoothedAccelMps2: Double? = null
    val currentAccelMps2: Double? get() = smoothedAccelMps2
    private var hasSpeedSample = (previous?.sampleCount ?: 0) > 0
    private var hasAccelSample = false
    private var hasGyroSample = false
    private val previousImu = previous?.carImuAvailable == true

    private var pausedAt: Long? = null
    private var pausedDuration = 0L
    private var segmentStartMs = start
    private var continuousDriveMs = 0L
    private var prolongedFlagged = false
    var inOverSpeed: Boolean = false
        private set
    val isProlongedDriving: Boolean get() = prolongedFlagged
    val carImuAvailable: Boolean get() = hasAccelSample || hasGyroSample || previousImu

    // Orientation-agnostic low-pass gravity baseline for the car accelerometer.
    private var gravityReady = false
    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0

    // Rolling 15 s ring buffers for compound-event detection.
    private val speedBuffer = ArrayDeque<SpeedSample>()
    private val imuBuffer = ArrayDeque<ImuSample>()
    private val fabEvents = ArrayDeque<Long>()

    private var lastAccelEventMs: Long? = null
    private var lastTurnEventMs: Long? = null
    private var lastFabEventMs = -SafetyConfig.FAB_COOLDOWN_MS

    // Cooldown slots: 0=HB, 1=HA, 2=HT, 3=Bump, 4=ABT, 5=BAT, 6=Jerk
    private val lastEvents = LongArray(7) { -10_000L }

    fun setSpeedLimitKmh(limitKmh: Int) {
        speedLimitKmh = limitKmh.coerceAtLeast(0)
        if (speedLimitKmh == 0) inOverSpeed = false
    }

    fun setPeakWeightingEnabled(enabled: Boolean) {
        peakWeightingEnabled = enabled
    }

    fun pause(now: Long) {
        if (pausedAt != null) return
        val dt = interval(now)
        distance += lastSpeed * dt / 1_000_000
        if (lastSpeed > SafetyConfig.MOVING_SPEED_MPS) moving += dt else idle += dt
        if (inOverSpeed) overSpeedMs += dt
        continuousDriveMs += (now - segmentStartMs).coerceAtLeast(0L)
        lastTime = null
        lastAccelMps2 = null
        smoothedAccelMps2 = null
        pausedAt = now
    }

    fun resume(now: Long) {
        pausedAt?.let { paused ->
            val restMs = (now - paused).coerceAtLeast(0L)
            pausedDuration += restMs
            if (restMs >= SafetyConfig.REST_RESET_MS) {
                continuousDriveMs = 0L
                prolongedFlagged = false
            }
        }
        segmentStartMs = now
        pausedAt = null
    }

    private fun interval(now: Long) =
        (lastTime?.let { now - it } ?: 0L).coerceIn(0, SafetyConfig.MAX_INTERVAL_MS)

    private fun pruneBuffers(now: Long) {
        val cutoff = now - SafetyConfig.BUFFER_WINDOW_MS
        while (speedBuffer.isNotEmpty() && speedBuffer.peekFirst()!!.timeMs < cutoff) speedBuffer.removeFirst()
        while (imuBuffer.isNotEmpty() && imuBuffer.peekFirst()!!.timeMs < cutoff) imuBuffer.removeFirst()
        val fabCutoff = now - SafetyConfig.FAB_WINDOW_MS
        while (fabEvents.isNotEmpty() && fabEvents.peekFirst()!! < fabCutoff) fabEvents.removeFirst()
    }

    private fun recordPeakIfNeeded(wallTimeMs: Long) {
        if (isPeakHour(wallTimeMs, timeZone)) peakEvents++
    }

    private fun recordFabCheck(now: Long, wallTimeMs: Long) {
        fabEvents.addLast(now)
        val fabCutoff = now - SafetyConfig.FAB_WINDOW_MS
        while (fabEvents.isNotEmpty() && fabEvents.peekFirst()!! < fabCutoff) fabEvents.removeFirst()
        if (fabEvents.size >= SafetyConfig.FAB_MIN_EVENTS &&
            now - lastFabEventMs >= SafetyConfig.FAB_COOLDOWN_MS) {
            lastFabEventMs = now
            frequentAccelBrake++
            recordPeakIfNeeded(wallTimeMs)
        }
    }

    private fun triggerBrake(now: Long, wallTimeMs: Long) {
        if (!event(0, now)) return
        brake++
        onEvent?.invoke("HB")
        recordPeakIfNeeded(wallTimeMs)
        recordFabCheck(now, wallTimeMs)
        val turnMs = lastTurnEventMs
        if (turnMs != null && now - turnMs in 1..SafetyConfig.TURN_WINDOW_MS && event(5, now)) {
            brakeAfterTurn++
            recordPeakIfNeeded(wallTimeMs)
        }
    }

    private fun triggerAccel(now: Long, wallTimeMs: Long) {
        if (!event(1, now)) return
        accel++
        lastAccelEventMs = now
        onEvent?.invoke("HA")
        recordPeakIfNeeded(wallTimeMs)
        recordFabCheck(now, wallTimeMs)
    }

    private fun checkAccelBeforeTurn(now: Long, wallTimeMs: Long) {
        val recentAccelEvent = lastAccelEventMs?.let { now - it in 1..SafetyConfig.TURN_WINDOW_MS } == true
        val recentSpeedAccel = speedBuffer.any { s ->
            val age = now - s.timeMs
            age in 1..SafetyConfig.TURN_WINDOW_MS && (s.accelMps2 ?: 0.0) >= SafetyConfig.ABT_SPEED_ACCEL_MPS2
        }
        if ((recentAccelEvent || recentSpeedAccel) && event(4, now)) {
            accelBeforeTurn++
            recordPeakIfNeeded(wallTimeMs)
        }
    }

    private fun checkProlongedDriving(now: Long, wallTimeMs: Long) {
        val activeDrive = if (pausedAt != null) continuousDriveMs
        else continuousDriveMs + (now - segmentStartMs).coerceAtLeast(0L)
        if (activeDrive > SafetyConfig.PROLONGED_DRIVE_MS && !prolongedFlagged) {
            prolongedFlagged = true
            prolongedDriving++
            recordPeakIfNeeded(wallTimeMs)
        }
    }

    fun sample(now: Long, mps: Double?, wallTimeMs: Long = wallStart + (now - start)) {
        val sampleGap = lastTime?.let { now - it } ?: 0L
        val dt = interval(now)
        distance += lastSpeed * dt / 1_000_000
        if (lastSpeed > SafetyConfig.MOVING_SPEED_MPS) moving += dt else idle += dt
        if (inOverSpeed) overSpeedMs += dt
        checkProlongedDriving(now, wallTimeMs)
        if (mps == null) {
            lastTime = null
            lastAccelMps2 = null
            smoothedAccelMps2 = null
            return
        }
        hasSpeedSample = true
        if (sampleGap in 1..SafetyConfig.MAX_INTERVAL_MS &&
            lastSpeed > SafetyConfig.MOVING_SPEED_MPS && mps <= SafetyConfig.MOVING_SPEED_MPS) stops++
        var accelMps2: Double? = null
        if (sampleGap in SafetyConfig.MIN_SPEED_GAP_MS..SafetyConfig.MAX_SPEED_GAP_MS && dt > 0L) {
            val change = (mps - lastSpeed) * 1000.0 / dt
            if (change.isFinite() && abs(change) <= SafetyConfig.MAX_VALID_ACCEL_MPS2) {
                accelMps2 = change
                val prevSmooth = smoothedAccelMps2
                smoothedAccelMps2 = if (prevSmooth == null) change
                else SafetyConfig.ACCEL_SMOOTH_ALPHA * change + (1.0 - SafetyConfig.ACCEL_SMOOTH_ALPHA) * prevSmooth
                if (change <= SafetyConfig.HARSH_BRAKE_MPS2) triggerBrake(now, wallTimeMs)
                if (change >= SafetyConfig.HARSH_ACCEL_MPS2) triggerAccel(now, wallTimeMs)
                val prevAccel = lastAccelMps2
                if (prevAccel != null &&
                    (lastSpeed > SafetyConfig.HARSH_TURN_MIN_SPEED_MPS || mps > SafetyConfig.HARSH_TURN_MIN_SPEED_MPS)) {
                    val jerk = (change - prevAccel) * 1000.0 / dt
                    if (abs(jerk) >= SafetyConfig.HARSH_JERK_MPS3 && event(6, now)) {
                        jerkCount++
                        onEvent?.invoke("JERK")
                        recordPeakIfNeeded(wallTimeMs)
                    }
                }
                lastAccelMps2 = change
            }
        } else if (sampleGap > SafetyConfig.MAX_SPEED_GAP_MS) {
            lastAccelMps2 = null
            smoothedAccelMps2 = null
        }
        val kmh = mps * 3.6
        if (speedLimitKmh > 0) {
            if (!inOverSpeed && kmh > speedLimitKmh) {
                inOverSpeed = true
                overSpeedCount++
                onEvent?.invoke("OSL")
                recordPeakIfNeeded(wallTimeMs)
            } else if (inOverSpeed && kmh <= speedLimitKmh - SafetyConfig.OSL_HYSTERESIS_KMH) {
                inOverSpeed = false
            }
        }
        speedBuffer.addLast(SpeedSample(now, mps, accelMps2))
        pruneBuffers(now)
        lastTime = now
        lastSpeed = mps
        peak = maxOf(peak, kmh)
        count++
    }

    private fun event(index: Int, now: Long): Boolean {
        if (now - lastEvents[index] < SafetyConfig.EVENT_COOLDOWN_MS) return false
        lastEvents[index] = now
        return true
    }

    /** Processes full 3-axis car-sensor accelerometer or gyroscope readings. */
    fun inertial(now: Long, x: Double, y: Double, z: Double, gyro: Boolean,
                 wallTimeMs: Long = wallStart + (now - start)) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        if (gyro) {
            hasGyroSample = true
            val yawRateMag = sqrt(x * x + y * y + z * z)
            imuBuffer.addLast(ImuSample(now, x, y, z, true, yawRateMag))
            pruneBuffers(now)
            if (yawRateMag >= SafetyConfig.HARSH_TURN_RAD_S &&
                lastSpeed > SafetyConfig.HARSH_TURN_MIN_SPEED_MPS) {
                if (event(2, now)) {
                    corner++
                    recordPeakIfNeeded(wallTimeMs)
                    checkAccelBeforeTurn(now, wallTimeMs)
                }
                lastTurnEventMs = now
            }
        } else {
            hasAccelSample = true
            val rawMag = sqrt(x * x + y * y + z * z)
            if (!gravityReady) {
                val scale = if (rawMag > 0.1) 9.81 / rawMag else 1.0
                gx = x * scale
                gy = y * scale
                gz = z * scale
                gravityReady = true
            }
            val gMag = sqrt(gx * gx + gy * gy + gz * gz)
            val lx = x - gx
            val ly = y - gy
            val lz = z - gz
            val dynSq = lx * lx + ly * ly + lz * lz
            val proj = if (gMag > 0.1) (lx * gx + ly * gy + lz * gz) / gMag else 0.0
            val horizMag = sqrt((dynSq - proj * proj).coerceAtLeast(0.0))

            // Update rolling gravity baseline after evaluating current sample against prior baseline.
            val a = SafetyConfig.GRAVITY_ALPHA
            gx = a * gx + (1.0 - a) * x
            gy = a * gy + (1.0 - a) * y
            gz = a * gz + (1.0 - a) * z

            imuBuffer.addLast(ImuSample(now, x, y, z, false, horizMag))
            pruneBuffers(now)

            if (abs(rawMag - gMag) >= SafetyConfig.BUMP_ACCEL_MPS2 && event(3, now)) {
                bump++
                recordPeakIfNeeded(wallTimeMs)
            }
            // Orientation-safe surge corroboration using recent speed trend sign (never guesses axis sign).
            if (horizMag >= SafetyConfig.ACCEL_SURGE_MPS2 &&
                lastSpeed > SafetyConfig.HARSH_TURN_MIN_SPEED_MPS) {
                val recentTrend = speedBuffer.lastOrNull { now - it.timeMs <= SafetyConfig.MAX_SPEED_GAP_MS && it.accelMps2 != null }?.accelMps2
                if (recentTrend != null) {
                    if (recentTrend <= -SafetyConfig.ACCEL_TREND_CONFIRM_MPS2) triggerBrake(now, wallTimeMs)
                    else if (recentTrend >= SafetyConfig.ACCEL_TREND_CONFIRM_MPS2) triggerAccel(now, wallTimeMs)
                }
            }
        }
    }

    /** Convenience overload for legacy magnitude-only callers. */
    fun inertial(now: Long, magnitude: Double, gyro: Boolean) {
        if (gyro) inertial(now, 0.0, 0.0, magnitude, true)
        else inertial(now, 0.0, 0.0, magnitude, false)
    }

    fun snapshot(now: Long, end: Long, finish: Boolean = false): Trip {
        val dt = if (finish) interval(now) else 0L
        val km = distance + lastSpeed * dt / 1_000_000
        val duration = (previous?.durationMs ?: 0L) + ((pausedAt ?: now) - start - pausedDuration).coerceAtLeast(0)
        val movingTotal = moving + if (lastSpeed > SafetyConfig.MOVING_SPEED_MPS) dt else 0
        val idleTotal = idle + if (lastSpeed <= SafetyConfig.MOVING_SPEED_MPS) dt else 0
        val overSpeedTotal = overSpeedMs + if (inOverSpeed) dt else 0L
        val score = safetyScore(
            distanceKm = km,
            brake = brake,
            accel = accel,
            turn = corner,
            bump = bump,
            accelBeforeTurn = accelBeforeTurn,
            brakeAfterTurn = brakeAfterTurn,
            overSpeedCount = overSpeedCount,
            overSpeedMs = overSpeedTotal,
            frequentAccelBrake = frequentAccelBrake,
            peakHoursEventCount = peakEvents,
            peakWeightingEnabled = peakWeightingEnabled,
            jerkCount = jerkCount
        )
        return Trip(
            id = id,
            driverId = driver.id,
            driverName = driver.name,
            startTimeMs = wallStart,
            endTimeMs = end,
            durationMs = duration,
            movingTimeMs = movingTotal,
            idleTimeMs = idleTotal,
            distanceKm = km,
            avgSpeedKmh = if (duration > 0) km * 3_600_000 / duration else 0.0,
            movingAvgSpeedKmh = if (movingTotal > 0) km * 3_600_000 / movingTotal else 0.0,
            maxSpeedKmh = peak,
            stopsCount = stops,
            harshBrakeCount = brake,
            rapidAccelCount = accel,
            smoothnessScore = score,
            sampleCount = count,
            sharpCornerCount = corner,
            bumpCount = bump,
            accelBeforeTurnCount = accelBeforeTurn,
            brakeAfterTurnCount = brakeAfterTurn,
            overSpeedCount = overSpeedCount,
            overSpeedMs = overSpeedTotal,
            frequentAccelBrakeCount = frequentAccelBrake,
            prolongedDrivingCount = prolongedDriving,
            peakHoursEventCount = peakEvents,
            carImuAvailable = carImuAvailable,
            jerkCount = jerkCount
        )
    }

    internal fun hasValidSpeed(): Boolean = hasSpeedSample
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
    private var speedLimitKmh = SafetyConfig.DEFAULT_SPEED_LIMIT_KMH
    private var peakWeightingEnabled = true
    private var routeRecordingEnabled = true
    private var lastCarFixMs = 0L
    private var phoneLocationListener: LocationListener? = null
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
    val liveAccelMps2 get() = if (freshSpeed != null) meter?.currentAccelMps2 else null
    val motionText get() = freshSpeed?.let { if (it > SafetyConfig.MOVING_SPEED_MPS) "Moving" else "Stationary" } ?: "Motion unknown"
    val speedText get() = freshSpeed?.let { String.format(Locale.US, "%.1f km/h", it * 3.6) }
        ?: if (reading != null) "Speed unavailable" else status
    val isOverSpeedActive get() = meter?.inOverSpeed == true
    val isProlongedDrivingActive get() = meter?.isProlongedDriving == true
    val activeAlertBadge: String?
        get() = listOfNotNull(
            if (isOverSpeedActive) "OSL" else null,
            if (isProlongedDrivingActive) "PD 3h+" else null
        ).joinToString(" · ").takeIf { it.isNotEmpty() }
    val carImuActive get() = meter?.carImuAvailable == true

    fun startTrip(context: Context, resumePrevious: Boolean = false) {
        if (!canStart) return
        val driver = DriverRepository.active ?: return
        val previous = if (resumePrevious) previousTrip ?: return else null
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        manualPause = false
        completed = null
        meter = TripMeter(now, previous?.startTimeMs ?: wall, driver, previous,
            speedLimitKmh = speedLimitKmh, peakWeightingEnabled = peakWeightingEnabled).apply {
            onEvent = { tag -> if (routeRecordingEnabled) RouteStore.tagEvent(tag) }
        }
        RouteStore.begin(meter!!.tripId, loadExisting = resumePrevious)
        if (parked) meter?.pause(now) else {
            freshSpeed?.let { meter?.sample(now, it, wall) }
            startPhoneLocationIfEnabled(context)
        }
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
        if (parked || manualPause) {
            current.pause(now)
            stopPhoneLocation()
        } else {
            current.resume(now)
            appContext?.let { startPhoneLocationIfEnabled(it) }
        }
        checkpoint(now, force = true)
        appContext?.let { GvTripWidgetProvider.refresh(it) }
    }

    private fun checkpoint(now: Long, force: Boolean = false) {
        val current = meter ?: return
        if (!force && lastCheckpoint?.let { now - it < 5000 } == true) return
        lastCheckpoint = now
        TripStore.checkpoint(current.snapshot(now, System.currentTimeMillis(), true))
        RouteStore.checkpoint(current.tripId, force = force)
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

    fun setSpeedLimitKmh(limitKmh: Int) {
        speedLimitKmh = limitKmh.coerceAtLeast(0)
        meter?.setSpeedLimitKmh(speedLimitKmh)
    }

    fun setPeakWeightingEnabled(enabled: Boolean) {
        peakWeightingEnabled = enabled
        meter?.setPeakWeightingEnabled(enabled)
    }

    fun setRouteRecordingEnabled(enabled: Boolean, context: Context? = null) {
        routeRecordingEnabled = true
        val ctx = context?.applicationContext ?: appContext
        if (ctx != null && state == State.RECORDING) startPhoneLocationIfEnabled(ctx)
    }

    private fun hasLocationPermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun recordLocationFix(loc: Location, fromCar: Boolean) {
        if (state != State.RECORDING || !routeRecordingEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (fromCar) {
            lastCarFixMs = now
        } else if (now - lastCarFixMs <= 6_000L) {
            // Prefer car GPS whenever it is fresh.
            return
        }
        val acc = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null
        val spd = freshSpeed ?: if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
        val wall = loc.time.takeIf { it > 0L } ?: System.currentTimeMillis()
        RouteStore.recordFix(wall, loc.latitude, loc.longitude, spd, acc)
    }

    @SuppressLint("MissingPermission")
    private fun startPhoneLocationIfEnabled(context: Context) {
        if (!routeRecordingEnabled || phoneLocationListener != null || !hasLocationPermission(context)) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val listener = LocationListener { loc -> recordLocationFix(loc, fromCar = false) }
        var registered = false
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (manager.isProviderEnabled(provider)) {
                    manager.requestLocationUpdates(provider, 2_000L, 5f, listener, Looper.getMainLooper())
                    registered = true
                }
            }
        }
        if (registered) phoneLocationListener = listener
    }

    private fun stopPhoneLocation() {
        val listener = phoneLocationListener ?: return
        val ctx = appContext
        phoneLocationListener = null
        if (ctx != null) {
            runCatching { ctx.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
        }
    }

    private fun speed(now: Long, mps: Double) {
        val previousSpeed = reading
        if (mps > SafetyConfig.MOVING_SPEED_MPS || now - received > 5000 || reading == null) stationarySince = null
        if (mps <= SafetyConfig.MOVING_SPEED_MPS && stationarySince == null) stationarySince = now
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
        if (!autoStarted && state == State.RECORDING) meter?.sample(now, mps, System.currentTimeMillis())
        checkpoint(now)
    }

    fun onDisconnected() {
        stopPhoneLocation()
        meter?.snapshot(SystemClock.elapsedRealtime(), System.currentTimeMillis(), true)?.let { result ->
            val preview = RouteStore.finish(result.id)
            completed = result
            meter = null
            finalizing = true
            TripStore.checkpoint(result)
            TripStore.append(result) {
                finalizing = false
                saveFailed = !it
            }
            TripNotification.stop()
            FleetManager.publishCompleted(result, preview)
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
        val rate = CarSensors.UPDATE_RATE_NORMAL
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
                meter?.sample(now, null, System.currentTimeMillis())
                checkpoint(now, force = true)
            }
        }
        val accelerometer = OnCarDataAvailableListener<Accelerometer> {
            if (generation == carGeneration) inertial(it.forces, false)
        }
        val gyroscope = OnCarDataAvailableListener<Gyroscope> {
            if (generation == carGeneration) inertial(it.rotations, true)
        }
        val carLocation = OnCarDataAvailableListener<CarHardwareLocation> {
            if (generation != carGeneration || !routeRecordingEnabled) return@OnCarDataAvailableListener
            val carVal = it.location
            val loc = carVal.value?.takeIf { carVal.status == CarValue.STATUS_SUCCESS } ?: return@OnCarDataAvailableListener
            recordLocationFix(loc, fromCar = true)
        }
        register({ info.addSpeedListener(executor, speedListener) }, { info.removeSpeedListener(speedListener) })
        register({ sensors.addCarHardwareLocationListener(rate, executor, carLocation) }, { sensors.removeCarHardwareLocationListener(carLocation) })
        if (SafetyConfig.USE_CAR_IMU_FOR_SCORING) {
            register({ sensors.addAccelerometerListener(rate, executor, accelerometer) }, { sensors.removeAccelerometerListener(accelerometer) })
            register({ sensors.addGyroscopeListener(rate, executor, gyroscope) }, { sensors.removeGyroscopeListener(gyroscope) })
        }
    }

    private fun inertial(value: CarValue<List<Float>>, gyro: Boolean) {
        if (state != State.RECORDING || !VehicleConnection.connected || value.status != CarValue.STATUS_SUCCESS) return
        val axes = value.value ?: return
        if (axes.size < 3 || axes.take(3).any { !it.isFinite() }) return
        meter?.inertial(
            SystemClock.elapsedRealtime(),
            axes[0].toDouble(),
            axes[1].toDouble(),
            axes[2].toDouble(),
            gyro,
            System.currentTimeMillis()
        )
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
        stopPhoneLocation()
        appContext = null
        lastCarFixMs = 0L
        disconnect.forEach { runCatching(it) }
        disconnect.clear()
        reading = null
        stationarySince = null
        status = "Waiting for vehicle speed"
        val now = SystemClock.elapsedRealtime()
        meter?.sample(now, null, System.currentTimeMillis())
        checkpoint(now, force = true)
    }
}
