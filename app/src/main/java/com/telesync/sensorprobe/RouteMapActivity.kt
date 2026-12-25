package com.telesync.sensorprobe

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import org.osmdroid.config.Configuration as OsmConfig
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class RouteMapActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_TRIP_ID = "trip_id"
        const val EXTRA_TRANSIENT_KEY = "transient_route_key"
        const val EXTRA_TITLE = "trip_title"
        const val EXTRA_SUBTITLE = "trip_subtitle"
    }

    private var mapView: MapView? = null
    private lateinit var appPalette: AppPalette

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appPalette = resolvePalette(dark, root)
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = appPalette.surface
            window.navigationBarColor = appPalette.surface
        }
        root.setBackgroundColor(appPalette.surface)

        OsmConfig.getInstance().apply {
            userAgentValue = "$packageName/1.1.6"
            osmdroidBasePath = File(cacheDir, "osmdroid").apply { mkdirs() }
            osmdroidTileCache = File(osmdroidBasePath, "tiles").apply { mkdirs() }
        }

        val tripId = intent.getStringExtra(EXTRA_TRIP_ID).orEmpty()
        val titleText = intent.getStringExtra(EXTRA_TITLE) ?: "Trip route"
        val subtitleText = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()

        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(appPalette.surfaceContainer)
            addView(MaterialButton(this@RouteMapActivity).apply {
                text = "Back"
                minHeight = dp(42)
                cornerRadius = dp(12)
                backgroundTintList = ColorStateList.valueOf(appPalette.primary)
                setTextColor(appPalette.onPrimary)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
            addView(LinearLayout(this@RouteMapActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = titleText
                    textSize = 16f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(appPalette.onSurface)
                })
                if (subtitleText.isNotEmpty()) {
                    addView(TextView(context).apply {
                        text = subtitleText
                        textSize = 13f
                        setTextColor(appPalette.onSurfaceMuted)
                    })
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }

        val mapContainer = FrameLayout(this)
        val statusText = TextView(this).apply {
            text = "Loading route…"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(appPalette.onSurfaceMuted)
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            if (dark) {
                // Soft dark invert filter so OSM tiles blend cleanly with dark app themes.
                overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    -0.88f, 0f, 0f, 0f, 232f,
                    0f, -0.88f, 0f, 0f, 232f,
                    0f, 0f, -0.88f, 0f, 236f,
                    0f, 0f, 0f, 1f, 0f
                ))))
            }
            visibility = View.INVISIBLE
        }
        mapView = map
        mapContainer.addView(map, FrameLayout.LayoutParams(-1, -1))
        mapContainer.addView(statusText, FrameLayout.LayoutParams(-1, -1))

        val legend = TextView(this).apply {
            text = "● Start   ● End   ● HB   ● HA   ● Jerk   ● OSL"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(appPalette.surfaceContainer)
            setTextColor(appPalette.onSurfaceMuted)
            text = android.text.SpannableString("● Start   ● End   ● HB   ● HA   ● Jerk   ● OSL").apply {
                val colors = listOf(
                    0xFF2E9E62.toInt(),
                    0xFFC65D4E.toInt(),
                    0xFFE53935.toInt(),
                    0xFFF59E0B.toInt(),
                    0xFFA855F7.toInt(),
                    0xFFD81B60.toInt()
                )
                var pos = 0
                colors.forEach { color ->
                    val idx = indexOf('●', pos)
                    if (idx >= 0) {
                        setSpan(android.text.style.ForegroundColorSpan(color), idx, idx + 1, 0)
                        pos = idx + 1
                    }
                }
            }
        }

        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        root.addView(mapContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(legend, LinearLayout.LayoutParams(-1, -2))

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)

        val transientKey = intent.getStringExtra(EXTRA_TRANSIENT_KEY)
        val transientPoints = transientKey?.let { RouteStore.takeTransient(it) }
        if (transientPoints != null) {
            if (transientPoints.isEmpty()) {
                statusText.text = "No route preview available for this trip."
            } else {
                renderRoute(map, transientPoints)
                statusText.visibility = View.GONE
                map.visibility = View.VISIBLE
            }
        } else {
            RouteStore.load(tripId) { points ->
                if (isDestroyed) return@load
                if (points.isEmpty()) {
                    statusText.text = "No route saved for this trip."
                    return@load
                }
                renderRoute(map, points)
                statusText.visibility = View.GONE
                map.visibility = View.VISIBLE
            }
        }
    }

    private fun renderRoute(map: MapView, points: List<RoutePoint>) {
        val geoPoints = points.map { GeoPoint(it.lat, it.lng) }
        val line = Polyline(map).apply {
            setPoints(geoPoints)
            outlinePaint.color = appPalette.primary
            outlinePaint.strokeWidth = dp(5).toFloat()
            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
            outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
        }
        map.overlays.add(line)

        // Start & end markers.
        addPin(map, points.first(), 0xFF2E9E62.toInt(), 14, "Start")
        if (points.size > 1) {
            addPin(map, points.last(), 0xFFC65D4E.toInt(), 14, "End")
        }

        // Safety event pins along the route.
        points.forEach { p ->
            val ev = p.event ?: return@forEach
            val color = when (ev) {
                "HB" -> 0xFFE53935.toInt()
                "HA" -> 0xFFF59E0B.toInt()
                "JERK" -> 0xFFA855F7.toInt()
                "OSL" -> 0xFFD81B60.toInt()
                else -> appPalette.accent
            }
            addPin(map, p, color, 11, ev)
        }

        val box = BoundingBox.fromGeoPointsSafe(geoPoints)
        map.post {
            if (geoPoints.size == 1) {
                map.controller.setZoom(16.0)
                map.controller.setCenter(geoPoints.first())
            } else {
                map.zoomToBoundingBox(box, false, dp(52))
            }
            map.invalidate()
        }
    }

    private fun addPin(map: MapView, point: RoutePoint, color: Int, sizeDp: Int, label: String) {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(point.tMs))
        val kmh = String.format(Locale.US, "%.1f km/h", point.speedMps * 3.6)
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), Color.WHITE)
            setSize(dp(sizeDp), dp(sizeDp))
        }
        val marker = Marker(map).apply {
            position = GeoPoint(point.lat, point.lng)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = dot
            title = label
            snippet = "$time · $kmh"
        }
        map.overlays.add(marker)
    }

    private fun resolvePalette(dark: Boolean, anchor: View): AppPalette {
        if (Build.VERSION.SDK_INT >= 31 && GvSettings.matchPhone(this)) {
            val primary = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorPrimary)
            val onPrimary = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnPrimary)
            val surface = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorSurface)
            val card = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorSurfaceContainer)
            val hero = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorPrimaryContainer)
            val onSurface = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurface)
            return AppPalette(
                dark = dark, surface = surface, surfaceContainer = card, heroSurface = hero,
                primary = primary, onPrimary = onPrimary, onSurface = onSurface,
                onSurfaceMuted = (onSurface and 0x00FFFFFF) or 0xA6000000.toInt(),
                accent = primary, rim = (primary and 0x00FFFFFF) or (if (dark) 0x55000000 else 0x44000000)
            )
        }
        return GvTheme.select(GvSettings.accentTheme(this)).resolve(dark)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
    }

    override fun onPause() {
        mapView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mapView?.onDetach()
        mapView = null
        super.onDestroy()
    }
}
