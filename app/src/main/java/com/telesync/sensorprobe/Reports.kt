package com.telesync.sensorprobe

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.google.android.material.color.MaterialColors
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal fun filterTrips(
    trips: List<Trip>,
    driverId: String?,
    since: Long?,
    excludeShort: Boolean = false
) = trips.filter {
    (driverId == null || it.driverId == driverId) &&
        (since == null || it.startTimeMs >= since) &&
        (!excludeShort || it.distanceKm >= SafetyConfig.SHORT_TRIP_FILTER_KM)
}

internal fun Trip.day() = Instant.ofEpochMilli(startTimeMs).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun rangeStart(index: Int): Long? {
    val today = LocalDate.now()
    val start = when (index) {
        0 -> today
        1 -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        2 -> today.withDayOfMonth(1)
        else -> return null
    }
    return start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

internal data class Report(val trips: List<Trip>) {
    val distance = trips.sumOf { it.distanceKm }
    val duration = trips.sumOf { it.durationMs }
    val moving = trips.sumOf { it.movingTimeMs }
    val idle = trips.sumOf { it.idleTimeMs }
    val average = if (duration > 0) distance * 3_600_000 / duration else 0.0
    val peak = trips.maxOfOrNull { it.maxSpeedKmh } ?: 0.0
    val smoothness = trips.mapNotNull { it.smoothnessScore }.average().takeIf { it.isFinite() }
    val band = safetyBand(smoothness?.toInt())
    val hb = trips.sumOf { it.harshBrakeCount }
    val ha = trips.sumOf { it.rapidAccelCount }
    val ht = trips.sumOf { it.sharpCornerCount }
    val abt = trips.sumOf { it.accelBeforeTurnCount }
    val bat = trips.sumOf { it.brakeAfterTurnCount }
    val oslCount = trips.sumOf { it.overSpeedCount }
    val oslMs = trips.sumOf { it.overSpeedMs }
    val fab = trips.sumOf { it.frequentAccelBrakeCount }
    val pd = trips.sumOf { it.prolongedDrivingCount }
    val jerk = trips.sumOf { it.jerkCount }
    val peakEvents = trips.sumOf { it.peakHoursEventCount }
    val totalEvents = hb + ha + ht + abt + bat + oslCount + fab + trips.sumOf { it.bumpCount } + pd + jerk
    val time get() = "${duration / 3600000}h ${duration / 60000 % 60}m"
}

internal fun csvReport(context: Context, trips: List<Trip>): File {
    val directory = File(context.cacheDir, "reports").apply { mkdirs() }
    val file = File.createTempFile("GV-Connect-", ".csv", directory)
    file.writeText(formatCsv(trips))
    return file
}

internal fun formatCsv(trips: List<Trip>): String {
    fun csv(value: String): String {
        val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$value" else value
        return "\"${safe.replace("\"", "\"\"")}\""
    }
    return buildString {
        appendLine("Trip ID,Driver ID,Driver,Start UTC,End UTC,Duration (ms),Moving (ms),Idle (ms),Distance (km),Average (km/h),Moving average (km/h),Peak (km/h),Stops,Harsh brakes,Rapid accelerations,Sharp corners,Bumps,Smoothness,ABT (Accel before turn),BAT (Brake after turn),OSL count,OSL duration (ms),FAB count,PD count,Peak hour events,Car IMU,Rating band,Jerk count")
        trips.forEach { t ->
            appendLine(listOf(csv(t.id), csv(t.driverId), csv(t.driverName),
                Instant.ofEpochMilli(t.startTimeMs), Instant.ofEpochMilli(t.endTimeMs),
                t.durationMs, t.movingTimeMs, t.idleTimeMs, t.distanceKm, t.avgSpeedKmh,
                t.movingAvgSpeedKmh, t.maxSpeedKmh, t.stopsCount, t.harshBrakeCount,
                t.rapidAccelCount, t.sharpCornerCount, t.bumpCount, t.smoothnessScore ?: "",
                t.accelBeforeTurnCount, t.brakeAfterTurnCount, t.overSpeedCount, t.overSpeedMs,
                t.frequentAccelBrakeCount, t.prolongedDrivingCount, t.peakHoursEventCount,
                t.carImuAvailable, csv(safetyBand(t.smoothnessScore)), t.jerkCount).joinToString(","))
        }
    }
}

internal class ReportChart(
    context: Context,
    private val values: List<Double>,
    private val labels: List<String>,
    private val mode: Mode,
    primaryColor: Int? = null,
    trackColor: Int? = null,
    tooltipTextColor: Int? = null
) : View(context) {
    enum class Mode { BARS, RATIO, TREND }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val primary = primaryColor ?: MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary)
    private val track = trackColor ?: MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer)
    private val tooltipText = tooltipTextColor ?: MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer)
    private val max = when (mode) {
        Mode.TREND -> 100.0
        Mode.RATIO -> 1.0
        Mode.BARS -> values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    }
    private var progress = 1f
    private var chosen = -1
    private var animation: ValueAnimator? = null

    init {
        contentDescription = labels.joinToString(", ")
        isClickable = mode == Mode.BARS && values.isNotEmpty()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animation?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        val rounding = 6 * density
        paint.color = primary
        when (mode) {
            Mode.BARS -> {
                val step = w / values.size
                val chartHeight = (h - 26 * density).coerceAtLeast(0f)
                values.forEachIndexed { index, value ->
                    paint.color = if (chosen < 0 || index == chosen) primary else track
                    val left = step * (index + .16f)
                    val barHeight = ((value / max).toFloat() * chartHeight * progress)
                        .coerceAtLeast(if (progress > 0f) density else 0f)
                    val top = h - barHeight
                    canvas.drawRoundRect(left, top, left + step * .68f, h, rounding, rounding, paint)
                }
                labels.getOrNull(chosen)?.let { text ->
                    paint.textSize = 13 * density
                    val padding = 8 * density
                    val bubbleWidth = (paint.measureText(text) + padding * 2).coerceAtMost(w)
                    val left = (step * (chosen + .5f) - bubbleWidth / 2).coerceIn(0f, w - bubbleWidth)
                    paint.color = track
                    canvas.drawRoundRect(left, 0f, left + bubbleWidth, 22 * density, rounding, rounding, paint)
                    paint.color = tooltipText
                    canvas.drawText(text, left + padding, 15 * density, paint)
                }
            }
            Mode.RATIO -> {
                paint.color = track
                canvas.drawRoundRect(0f, 0f, w, h, rounding, rounding, paint)
                paint.color = primary
                canvas.drawRoundRect(0f, 0f, w * values.first().toFloat() * progress, h, rounding, rounding, paint)
            }
            Mode.TREND -> {
                val step = if (values.size > 1) (w - 12 * density) / (values.size - 1) else 0f
                paint.strokeWidth = 2 * density
                var previousX = 0f
                var previousY = h
                values.forEachIndexed { index, value ->
                    val x = 6 * density + step * index
                    val y = h - 6 * density - (value / max).toFloat() * (h - 12 * density) * progress
                    if (index > 0) canvas.drawLine(previousX, previousY, x, y, paint)
                    canvas.drawCircle(x, y, 3 * density, paint)
                    previousX = x
                    previousY = y
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isClickable) return super.onTouchEvent(event)
        if (event.action == MotionEvent.ACTION_UP) {
            chosen = (event.x / width * values.size).toInt().coerceIn(values.indices)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        labels.getOrNull(chosen)?.let { contentDescription = it }
        invalidate()
        return true
    }
}

internal fun decimal(value: Double) = String.format(Locale.getDefault(), "%.1f", value)
internal fun dateLabel(day: LocalDate) = day.format(DateTimeFormatter.ofPattern("MMM d"))
