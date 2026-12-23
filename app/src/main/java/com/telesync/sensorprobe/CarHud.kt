package com.telesync.sensorprobe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Surface
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import java.util.Date
import java.util.Locale

internal class CarHud(private val context: CarContext) : SurfaceCallback {
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val strong = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val visible = Rect()
    private val stable = Rect()
    private val bounds = Rect()
    private val clip = Rect()
    private val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
    private var surface: Surface? = null
    private var density = 1f
    private var speed = ""
    private var timer = ""
    private var distance = ""
    private var average = ""
    private var driver = ""
    private var recording = false
    private var tripId: String? = null
    private var lastState = TripEngine.State.IDLE
    private var startLabel = ""
    private var endLabel = ""

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val next = surfaceContainer.surface
        if (surface !== next) {
            surface?.release()
            surface = next
        }
        density = (surfaceContainer.dpi / 160f).coerceAtLeast(.5f)
        update()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visible.set(visibleArea)
        render()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        stable.set(stableArea)
        render()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        val destroyed = surfaceContainer.surface ?: return
        if (surface === destroyed) {
            surface = null
            visible.setEmpty()
            stable.setEmpty()
        }
        destroyed.release()
    }

    fun close() {
        surface?.release()
        surface = null
        visible.setEmpty()
        stable.setEmpty()
    }

    fun update() {
        if (surface == null) return
        val trip = TripEngine.trip
        val kmh = TripEngine.liveSpeedKmh
        speed = if (kmh == null) "— km/h" else String.format(Locale.US, "%.0f km/h", kmh)
        timer = elapsed(trip?.durationMs ?: 0)
        distance = String.format(Locale.US, "%.2f km", trip?.distanceKm ?: 0.0)
        average = String.format(Locale.US, "Avg %.1f km/h", trip?.avgSpeedKmh ?: 0.0)
        val state = TripEngine.state
        recording = state == TripEngine.State.RECORDING
        driver = trip?.driverName ?: TripEngine.tripDriver?.name.orEmpty()
        if (trip?.id != tripId || state != lastState) {
            tripId = trip?.id
            lastState = state
            startLabel = trip?.let { "Started ${timeFormat.format(Date(it.startTimeMs))}" }.orEmpty()
            endLabel = when (state) {
                TripEngine.State.PAUSED -> "Paused"
                TripEngine.State.RECORDING -> ""
                TripEngine.State.IDLE -> trip?.let { "Ended ${timeFormat.format(Date(it.endTimeMs))}" }.orEmpty()
            }
        }
        render()
    }

    private fun render() {
        val target = surface ?: return
        if (!target.isValid) return
        try {
            val canvas = target.lockCanvas(null)
            try {
                draw(canvas)
            } finally {
                target.unlockCanvasAndPost(canvas)
            }
        } catch (_: IllegalArgumentException) {
            // The host may revoke the surface between the validity check and the next frame.
        } catch (_: Surface.OutOfResourcesException) {
            // Retry on the next update.
        }
    }

    private fun draw(canvas: Canvas) {
        val dark = context.isDarkMode
        val background = if (dark) 0xFF101B15.toInt() else 0xFFD4E8DC.toInt()
        val main = if (dark) 0xFFF4F7F4.toInt() else 0xFF10281C.toInt()
        val secondary = if (dark) 0xFFB7CEBE.toInt() else 0xFF365645.toInt()
        canvas.drawColor(background)
        bounds.set(0, 0, canvas.width, canvas.height)
        if (!visible.isEmpty && !bounds.intersect(visible)) return
        if (!stable.isEmpty) {
            clip.set(bounds)
            if (clip.intersect(stable)) bounds.set(clip)
        }
        canvas.save()
        canvas.clipRect(bounds)
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val compact = width / density < 400 || height / density < 240
        val centerX = bounds.exactCenterX()
        val centerY = bounds.exactCenterY()
        val scale = minOf(width / (if (compact) 230f else 370f),
            height / (if (compact) 150f else 250f), density * if (compact) 1.3f else 1.6f)
        val textWidth = width - 16 * scale
        if (compact) {
            drawDot(canvas, centerX, centerY - 63 * scale, scale, dark)
            drawLine(canvas, speed, centerX, centerY - 34 * scale, 40 * scale, textWidth, main, true)
            drawLine(canvas, timer, centerX - width * .23f, centerY + 5 * scale, 20 * scale, width * .44f, main, true)
            drawLine(canvas, distance, centerX + width * .23f, centerY + 5 * scale, 20 * scale, width * .44f, main, true)
            drawLine(canvas, startLabel, centerX, centerY + 34 * scale, 16 * scale, textWidth, secondary, false)
            drawLine(canvas, endLabel, centerX, centerY + 55 * scale, 16 * scale, textWidth, secondary, false)
        } else {
            drawLine(canvas, driver, centerX, centerY - 102 * scale, 18 * scale, textWidth, secondary, false)
            drawLine(canvas, speed, centerX, centerY - 51 * scale, 60 * scale, textWidth, main, true)
            drawDot(canvas, centerX, centerY - 10 * scale, scale, dark)
            drawLine(canvas, timer, centerX - width * .23f, centerY + 22 * scale, 25 * scale, width * .44f, main, true)
            drawLine(canvas, distance, centerX + width * .23f, centerY + 22 * scale, 25 * scale, width * .44f, main, true)
            drawLine(canvas, average, centerX, centerY + 57 * scale, 21 * scale, textWidth, secondary, false)
            val timingWidth = if (endLabel.isEmpty()) textWidth else width * .44f
            val startX = if (endLabel.isEmpty()) centerX else centerX - width * .23f
            drawLine(canvas, startLabel, startX, centerY + 94 * scale, 18 * scale, timingWidth, secondary, false)
            drawLine(canvas, endLabel, centerX + width * .23f, centerY + 94 * scale, 18 * scale, timingWidth, secondary, false)
        }
        canvas.restore()
    }

    private fun drawDot(canvas: Canvas, x: Float, y: Float, scale: Float, dark: Boolean) {
        shape.color = if (recording) {
            if (dark) 0xFF7DC99F.toInt() else 0xFF2E7D5B.toInt()
        } else if (dark) 0xFF82948A.toInt() else 0xFF72877B.toInt()
        canvas.drawCircle(x, y, 4.5f * scale, shape)
    }

    private fun drawLine(canvas: Canvas, value: String, x: Float, y: Float, size: Float,
                         maxWidth: Float, color: Int, bold: Boolean) {
        text.typeface = if (bold) strong else regular
        text.textSize = size
        text.color = color
        val measured = text.measureText(value)
        if (measured > maxWidth) text.textSize = size * maxWidth / measured
        canvas.drawText(value, x, y - (text.ascent() + text.descent()) / 2, text)
    }
}
