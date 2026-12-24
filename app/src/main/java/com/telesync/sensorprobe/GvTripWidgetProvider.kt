package com.telesync.sensorprobe

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.util.Locale

class GvTripWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { updateWidget(context, manager, it) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        updateWidget(context, manager, appWidgetId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE) {
            if (TripEngine.active) {
                if (!TripEngine.autoPaused) TripEngine.togglePause()
            } else if (TripEngine.canStart) {
                TripEngine.startTrip(context.applicationContext)
            }
            refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_TOGGLE = "com.telesync.sensorprobe.WIDGET_TOGGLE"

        fun refresh(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, GvTripWidgetProvider::class.java))
            if (ids.isEmpty()) return
            ids.forEach { updateWidget(app, manager, it) }
        }

        private data class WidgetPalette(
            val dark: Boolean,
            val primaryText: Int,
            val secondaryText: Int,
            val accent: Int,
            val rimTint: Int,
            val surfaceTint: Int
        )

        private fun resolvePalette(context: Context): WidgetPalette {
            val dark = context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            return if (Build.VERSION.SDK_INT >= 31 && GvSettings.matchPhone(context)) {
                val accent = context.getColor(
                    if (dark) android.R.color.system_accent1_200
                    else android.R.color.system_accent1_700
                )
                val rim = context.getColor(
                    if (dark) android.R.color.system_accent1_100
                    else android.R.color.system_accent1_400
                )
                val surface = context.getColor(
                    if (dark) android.R.color.system_accent1_900
                    else android.R.color.system_accent1_100
                )
                val main = context.getColor(
                    if (dark) android.R.color.system_neutral1_50
                    else android.R.color.system_neutral1_900
                )
                val sub = context.getColor(
                    if (dark) android.R.color.system_neutral2_200
                    else android.R.color.system_neutral2_700
                )
                WidgetPalette(dark, main, sub, accent, rim, (surface and 0x00FFFFFF) or 0x80000000.toInt())
            } else {
                val theme = GvTheme.select(GvSettings.accentTheme(context))
                val surface = if (dark) theme.heroDarkTint else theme.heroLightTint
                WidgetPalette(
                    dark = dark,
                    primaryText = if (dark) 0xFFF4F7F4.toInt() else 0xFF10281C.toInt(),
                    secondaryText = if (dark) 0xFFB7CEBE.toInt() else 0xFF365645.toInt(),
                    accent = if (dark) theme.darkAccent else theme.lightAccent,
                    rimTint = if (dark) theme.darkRim else theme.lightRim,
                    surfaceTint = (surface and 0x00FFFFFF) or 0x80000000.toInt()
                )
            }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val options = manager.getAppWidgetOptions(widgetId)
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val portrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val widthDp = options.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
                else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,
                260
            ).coerceAtLeast(110)
            val heightDp = options.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
                120
            ).coerceAtLeast(60)

            // Cap bitmap size so large resizes never hit Binder TransactionTooLargeException.
            val rawW = widthDp * density
            val rawH = heightDp * density
            val capScale = minOf(1f, 880f / rawW, 560f / rawH)
            val bmpW = (rawW * capScale).toInt().coerceAtLeast(180)
            val bmpH = (rawH * capScale).toInt().coerceAtLeast(96)
            val pxDensity = density * capScale

            val trip = TripEngine.trip
            val kmh = TripEngine.liveSpeedKmh
            val speedText = if (kmh == null) "— km/h" else String.format(Locale.US, "%.0f km/h", kmh)
            val timerText = elapsed(trip?.durationMs ?: 0L)
            val distText = String.format(Locale.US, "%.2f km", trip?.distanceKm ?: 0.0)
            val avgText = String.format(Locale.US, "Avg %.1f km/h", trip?.avgSpeedKmh ?: 0.0)
            val peakText = String.format(Locale.US, "Max %.0f km/h", trip?.maxSpeedKmh ?: 0.0)
            val driverName = trip?.driverName ?: DriverRepository.active?.name.orEmpty()
            val state = TripEngine.state
            val connected = VehicleConnection.connected
            val statusText = when {
                !connected -> "Car disconnected"
                TripEngine.autoPaused -> "Auto Paused"
                state == TripEngine.State.RECORDING -> TripEngine.activeAlertBadge ?: "Recording"
                state == TripEngine.State.PAUSED -> "Paused"
                else -> "Ready"
            }
            val actionLabel = when {
                TripEngine.active && !TripEngine.autoPaused -> TripEngine.pauseAction
                TripEngine.canStart -> "Start Trip"
                else -> ""
            }

            val palette = resolvePalette(context)
            val bitmap = renderGlassWidget(
                width = bmpW,
                height = bmpH,
                density = pxDensity,
                widthDp = widthDp,
                heightDp = heightDp,
                palette = palette,
                driver = driverName,
                status = statusText,
                speed = speedText,
                timer = timerText,
                distance = distText,
                avg = avgText,
                peak = peakText,
                actionLabel = actionLabel,
                recording = state == TripEngine.State.RECORDING
            )

            val views = RemoteViews(context.packageName, R.layout.widget_gv_trip)
            views.setImageViewBitmap(R.id.widget_surface, bitmap)
            views.setContentDescription(
                R.id.widget_surface,
                "GV-Connect $statusText. $speedText, $timerText, $distText"
            )

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openApp = PendingIntent.getActivity(
                context,
                widgetId,
                Intent(context, MainActivity::class.java),
                flags
            )
            views.setOnClickPendingIntent(R.id.widget_root, openApp)
            views.setOnClickPendingIntent(R.id.widget_surface, openApp)

            if (actionLabel.isNotEmpty() && heightDp >= 100) {
                val toggleIntent = Intent(context, GvTripWidgetProvider::class.java)
                    .setAction(ACTION_TOGGLE)
                val togglePending = PendingIntent.getBroadcast(context, 900 + widgetId, toggleIntent, flags)
                views.setViewVisibility(R.id.widget_action, View.VISIBLE)
                views.setContentDescription(R.id.widget_action, actionLabel)
                views.setOnClickPendingIntent(R.id.widget_action, togglePending)
            } else {
                views.setViewVisibility(R.id.widget_action, View.GONE)
            }

            manager.updateAppWidget(widgetId, views)
        }

        private fun renderGlassWidget(
            width: Int,
            height: Int,
            density: Float,
            widthDp: Int,
            heightDp: Int,
            palette: WidgetPalette,
            driver: String,
            status: String,
            speed: String,
            timer: String,
            distance: String,
            avg: String,
            peak: String,
            actionLabel: String,
            recording: Boolean
        ): Bitmap {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val w = width.toFloat()
            val h = height.toFloat()
            val stroke = (1.35f * density).coerceIn(1.1f, 2.2f)
            val inset = stroke * 0.6f
            val cardRect = RectF(inset, inset, w - inset, h - inset)
            val chamfer = (20f * density).coerceAtMost(minOf(w, h) * 0.24f)
            val rimAlphaTint = (palette.rimTint and 0x00FFFFFF) or (if (palette.dark) 0x5A000000 else 0x48000000)

            // 50%-opacity app-theme fill inside the 45-degree chamfered glass panel.
            val fillPath = android.graphics.Path()
            GlassCanvas.buildChamferPath(fillPath, cardRect, chamfer)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.surfaceTint }
            canvas.drawPath(fillPath, fillPaint)
            GlassCanvas.drawChamferedPanel(canvas, cardRect, palette.dark, chamfer, stroke, rimAlphaTint)

            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
            val regular = Typeface.create("sans-serif", Typeface.NORMAL)
            val bold = Typeface.create("sans-serif-medium", Typeface.NORMAL)

            fun drawTextLine(
                value: String,
                cx: Float,
                cy: Float,
                size: Float,
                maxWidth: Float,
                color: Int,
                strong: Boolean
            ) {
                if (value.isBlank()) return
                textPaint.typeface = if (strong) bold else regular
                textPaint.textSize = size
                val measured = textPaint.measureText(value)
                if (measured > maxWidth) textPaint.textSize = size * maxWidth / measured
                textPaint.color = color
                canvas.drawText(value, cx, cy - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
            }

            val pad = 16f * density
            val innerW = (w - pad * 2f).coerceAtLeast(40f)
            val compact = heightDp < 105 || widthDp < 200
            val large = heightDp >= 165 && widthDp >= 240
            val dotColor = if (recording) palette.accent else palette.secondaryText

            if (compact) {
                val scale = minOf(innerW / (220f * density), h / (68f * density)).coerceIn(0.65f, 1.4f)
                drawTextLine(speed, w * 0.33f, h * 0.5f, 26f * density * scale, innerW * 0.52f, palette.primaryText, true)
                drawTextLine(timer, w * 0.74f, h * 0.34f, 13f * density * scale, innerW * 0.42f, palette.primaryText, true)
                drawTextLine(distance, w * 0.74f, h * 0.68f, 13f * density * scale, innerW * 0.42f, palette.secondaryText, false)
                dotPaint.color = dotColor
                canvas.drawCircle(pad + 6f * density, h * 0.24f, 3.8f * density, dotPaint)
            } else if (large) {
                val s = minOf(innerW / (260f * density), h / (190f * density)).coerceIn(0.75f, 1.35f)
                drawTextLine(driver, w * 0.30f, h * 0.14f, 13f * density * s, innerW * 0.50f, palette.secondaryText, false)
                drawTextLine(status, w * 0.72f, h * 0.14f, 13f * density * s, innerW * 0.44f,
                    if (recording) palette.accent else palette.secondaryText, recording)
                drawTextLine(speed, w * 0.50f, h * 0.37f, 44f * density * s, innerW * 0.90f, palette.primaryText, true)
                dotPaint.color = dotColor
                canvas.drawCircle(w * 0.50f, h * 0.51f, 3.8f * density * s, dotPaint)
                drawTextLine(timer, w * 0.28f, h * 0.62f, 18f * density * s, innerW * 0.44f, palette.primaryText, true)
                drawTextLine(distance, w * 0.72f, h * 0.62f, 18f * density * s, innerW * 0.44f, palette.primaryText, true)
                drawTextLine(avg, w * 0.28f, h * 0.76f, 14f * density * s, innerW * 0.44f, palette.secondaryText, false)
                drawTextLine(peak, w * 0.72f, h * 0.76f, 14f * density * s, innerW * 0.44f, palette.secondaryText, false)
                if (actionLabel.isNotEmpty()) {
                    drawTextLine(actionLabel, w * 0.50f, h * 0.90f, 14f * density * s, innerW * 0.50f, palette.accent, true)
                }
            } else {
                val s = minOf(innerW / (260f * density), h / (122f * density)).coerceIn(0.7f, 1.3f)
                drawTextLine(driver, w * 0.29f, h * 0.17f, 12.5f * density * s, innerW * 0.48f, palette.secondaryText, false)
                drawTextLine(status, w * 0.73f, h * 0.17f, 12.5f * density * s, innerW * 0.42f,
                    if (recording) palette.accent else palette.secondaryText, recording)
                drawTextLine(speed, w * 0.50f, h * 0.44f, 35f * density * s, innerW * 0.88f, palette.primaryText, true)
                drawTextLine(timer, w * 0.28f, h * 0.70f, 16f * density * s, innerW * 0.44f, palette.primaryText, true)
                drawTextLine(distance, w * 0.72f, h * 0.70f, 16f * density * s, innerW * 0.44f, palette.primaryText, true)
                if (actionLabel.isNotEmpty()) {
                    drawTextLine(actionLabel, w * 0.50f, h * 0.89f, 12.5f * density * s, innerW * 0.46f, palette.accent, true)
                }
            }
            return bitmap
        }
    }
}
