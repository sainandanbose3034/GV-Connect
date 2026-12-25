package com.telesync.sensorprobe

import android.animation.ValueAnimator
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.transition.MaterialSharedAxis
import androidx.transition.TransitionManager
import java.text.DateFormat
import java.util.Date

class MainActivity : AppCompatActivity() {
    private enum class Page(val label: String, val shortLabel: String = label) {
        LIVE("Live Trip", "Live"),
        HISTORY("History"),
        REPORTS("Reports"),
        FLEET("Fleet"),
        DRIVERS("Drivers"),
        SETTINGS("Settings")
    }

    private val carSpeed = "com.google.android.gms.permission.CAR_SPEED"
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        TripEngine.setRouteRecordingEnabled(true, this)
        when (page) {
            Page.LIVE -> updateLive()
            Page.SETTINGS -> showPage()
            else -> Unit
        }
    }
    private lateinit var content: FrameLayout
    private lateinit var tabs: GlassSliderTabBar
    private lateinit var appPalette: AppPalette
    private var driverDialog: androidx.appcompat.app.AlertDialog? = null
    private var page = Page.LIVE
    private var historyFilter: String? = null
    private var reportFilter: String? = null
    private var reportRange = 3
    private var reportByTrip = false
    private var reportExcludeShort = false
    private var history: List<Trip>? = null
    private var historyLoaded = false
    private var live: LiveViews? = null
    private var historyList: TripAdapter? = null
    private var historyStatus: TextView? = null
    private var historyChips: ChipGroup? = null
    private var fleetLiveBox: LinearLayout? = null
    private var fleetHistoryBox: LinearLayout? = null
    private var resumed = false
    private var lastFleetRequestMs = 0L
    private val wide get() = resources.configuration.screenWidthDp >= 600 &&
        resources.configuration.fontScale <= 1.3f
    private val shortWindow get() = resources.configuration.screenHeightDp < 460
    private val driverChanged: () -> Unit = {
        when (page) {
            Page.LIVE -> updateLive()
            Page.HISTORY, Page.REPORTS, Page.DRIVERS -> showPage()
            Page.FLEET, Page.SETTINGS -> Unit
        }
        maybePromptDriver()
    }
    private val historyChanged: () -> Unit = { loadHistory() }
    private val fleetChanged: () -> Unit = { if (page == Page.FLEET) updateFleetViews() }
    private val ticker = object : Runnable {
        override fun run() {
            updateLive()
            if (page == Page.FLEET) {
                maybeRequestFleet()
                updateFleetViews()
            }
            Disk.main.postDelayed(this, 1000)
        }
    }

    private lateinit var updates: UpdateUi

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates = UpdateUi(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        page = Page.entries[savedInstanceState?.getInt("page") ?: 0]
        historyFilter = savedInstanceState?.getString("historyFilter")
        reportFilter = savedInstanceState?.getString("reportFilter")
        reportRange = savedInstanceState?.getInt("range", 3) ?: 3
        reportByTrip = savedInstanceState?.getBoolean("byTrip") ?: false
        reportExcludeShort = savedInstanceState?.getBoolean("excludeShort") ?: false
        content = FrameLayout(this)
        appPalette = resolveAppPalette(dark)
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = appPalette.surface
            window.navigationBarColor = appPalette.surface
        }
        window.decorView.setBackgroundColor(appPalette.surface)
        tabs = GlassSliderTabBar(
            context = this,
            labels = Page.entries.map { it.shortLabel },
            initialIndex = page.ordinal,
            dark = dark,
            trackBaseColor = appPalette.surfaceContainer,
            pillColor = appPalette.primary,
            activeTextColor = appPalette.onPrimary,
            mutedTextColor = appPalette.onSurfaceMuted
        ) { index ->
            val forward = index > page.ordinal
            page = Page.entries[index]
            showPage(animate = true, forward = forward)
        }
        val root = column(0).apply {
            clipChildren = false
            clipToPadding = false
            setBackgroundColor(appPalette.surface)
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(if (shortWindow) 4 else 10), dp(18), dp(if (shortWindow) 2 else 6))
                addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) },
                    LinearLayout.LayoutParams(dp(if (shortWindow) 26 else 34), dp(if (shortWindow) 26 else 34)))
                addView(label("GV-Connect", if (shortWindow) 20f else 25f).apply {
                    setPadding(dp(10), 0, 0, 0)
                    setTextColor(appPalette.onSurface)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    ViewCompat.setAccessibilityHeading(this, true)
                })
            })
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(tabs, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            })
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val platformInsets = insets.toWindowInsets()
            val cornerInset = if (Build.VERSION.SDK_INT >= 31 && platformInsets != null) {
                // Put the content rectangle inside the reported corner arcs.
                val radius = (0..3).maxOf { platformInsets.getRoundedCorner(it)?.radius ?: 0 }
                kotlin.math.ceil(radius * (1.0 - 1.0 / kotlin.math.sqrt(2.0))).toInt()
            } else 0
            view.updatePadding(left = maxOf(bars.left, cornerInset), top = maxOf(bars.top, cornerInset),
                right = maxOf(bars.right, cornerInset), bottom = maxOf(bars.bottom, ime.bottom, cornerInset))
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        showPage()
        VehicleConnection.state.observe(this) { state ->
            if (page == Page.LIVE) showPage()
            if (state == CarConnectionState.DISCONNECTED) {
                driverDialog?.dismiss()
                driverDialog = null
            } else {
                maybePromptDriver()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page.ordinal)
        outState.putString("historyFilter", historyFilter)
        outState.putString("reportFilter", reportFilter)
        outState.putInt("range", reportRange)
        outState.putBoolean("byTrip", reportByTrip)
        outState.putBoolean("excludeShort", reportExcludeShort)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        DriverRepository.listeners.add(driverChanged)
        TripStore.listeners.add(historyChanged)
        FleetManager.listeners.add(fleetChanged)
        driverChanged()
        loadHistory()
        Disk.main.post(ticker)
    }

    override fun onPause() {
        resumed = false
        driverDialog?.dismiss()
        driverDialog = null
        Disk.main.removeCallbacks(ticker)
        DriverRepository.listeners.remove(driverChanged)
        TripStore.listeners.remove(historyChanged)
        FleetManager.listeners.remove(fleetChanged)
        super.onPause()
    }

    private fun loadHistory() {
        TripStore.load {
            if (isDestroyed || !resumed) return@load
            history = it
            historyLoaded = true
            if (page == Page.HISTORY) {
                bindHistoryFilters()
                updateHistory()
            }
            if (page == Page.REPORTS) showPage()
        }
    }

    private fun showPage(animate: Boolean = false, forward: Boolean = true) {
        live?.stopAnimations()
        live = null
        historyList = null
        historyStatus = null
        historyChips = null
        fleetLiveBox = null
        fleetHistoryBox = null
        val view = when (page) {
            Page.LIVE -> scroll(if (VehicleConnection.connected) livePage() else disconnectedPage())
            Page.HISTORY -> historyPage()
            Page.REPORTS -> scroll(reportPage())
            Page.FLEET -> {
                maybeRequestFleet(force = true)
                scroll(fleetPage())
            }
            Page.DRIVERS -> scroll(driversPage())
            Page.SETTINGS -> scroll(settingsPage())
        }
        if (animate) {
            TransitionManager.beginDelayedTransition(content, MaterialSharedAxis(MaterialSharedAxis.X, forward)
                .apply { duration = 220 })
        }
        content.removeAllViews()
        val maxWidth = dp(if (page == Page.LIVE) 1024 else 840)
        val availableWidth = content.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        content.addView(view, FrameLayout.LayoutParams(minOf(maxWidth, availableWidth), -1, Gravity.CENTER_HORIZONTAL))
        content.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                        oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                content.removeOnLayoutChangeListener(this)
                val width = minOf(maxWidth, r - l)
                if (width > 0 && view.layoutParams.width != width) {
                    view.layoutParams = FrameLayout.LayoutParams(width, -1, Gravity.CENTER_HORIZONTAL)
                }
            }
        })
    }

    private class Metric(val view: TextView, private val precision: Int, private val unit: String) {
        private var value: Double? = null
        private var target: Double? = null
        private var animation: ValueAnimator? = null

        fun show(next: Double?, missing: String = "—") {
            if (next == null) {
                cancel()
                value = null
                target = null
                if (view.text != missing) view.text = missing
                return
            }
            if (target == next) return
            cancel()
            target = next
            val previous = value
            if (previous == null || !view.isShown) {
                render(next)
            } else {
                animation = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 240
                    addUpdateListener { render(previous + (next - previous) * it.animatedFraction) }
                    start()
                }
            }
        }

        private fun render(number: Double) {
            value = number
            val text = String.format(java.util.Locale.getDefault(), "%.${precision}f%s", number, unit)
            if (view.text != text) view.text = text
        }

        fun cancel() { animation?.cancel() }
    }

    private fun disconnectedPage() = column().apply {
        val awaitingApp = VehicleConnection.state.value == CarConnectionState.WAITING_FOR_APP
        addView(card(column(22).apply {
            val title = if (awaitingApp) "Open GV-Connect on car screen" else "Connect to car"
            addView(label(title, 24f).apply { ViewCompat.setAccessibilityHeading(this, true) })
            val message = if (awaitingApp) "Tap GV-Connect in Android Auto to start."
            else "Plug into Android Auto to start a trip."
            addView(label(message, 15f).apply { setTextColor(appPalette.onSurfaceMuted) })
        }).apply {
            setCardBackgroundColor(appPalette.heroSurface)
        })
    }

    private data class LiveViews(
        val driver: Chip, val status: Chip, val motion: TextView,
        val distance: Metric, val average: Metric, val max: Metric, val smoothness: Metric,
        val toggle: MaterialButton, val resumePrevious: MaterialButton,
        val routePreview: RoutePreviewView, val routeLabel: TextView, val locationBtn: MaterialButton
    ) {
        fun stopAnimations() {
            listOf(distance, average, max, smoothness).forEach(Metric::cancel)
        }
    }

    private fun isDarkMode() =
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private fun livePage(): LinearLayout = column().apply {
        val dark = isDarkMode()
        val glassText = appPalette.onSurface
        val driverChip = Chip(this@MainActivity).apply {
            chipIcon = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.ic_driver)
            chipIconTint = ColorStateList.valueOf(glassText)
            chipBackgroundColor = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            chipStrokeWidth = 0f
            elevation = 0f
            stateListAnimator = null
            setEnsureMinTouchTargetSize(false)
            setTextColor(glassText)
            setOnClickListener { pickDriver() }
        }
        val status = Chip(this@MainActivity).apply {
            isClickable = false
            isFocusable = false
            chipBackgroundColor = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            chipStrokeWidth = 0f
            elevation = 0f
            stateListAnimator = null
            setEnsureMinTouchTargetSize(false)
            setTextColor(glassText)
        }
        val motion = label("", 14f).apply { setTextColor(glassText) }
        val distance = Metric(numericLabel(25f), 3, " km")
        val average = Metric(numericLabel(25f), 1, " km/h")
        val maximum = Metric(numericLabel(25f), 1, " km/h")
        val smoothness = Metric(numericLabel(25f), 0, " / 100")
        val toggle = button("Start Trip") {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (TripEngine.active) TripEngine.togglePause()
            else TripEngine.startTrip(this@MainActivity)
            updateLive()
        }.apply {
            minHeight = dp(if (shortWindow) 50 else 56)
            textSize = 18f
            cornerRadius = dp(18)
        }

        val resumePrevious = button("Resume Previous Trip") {
            TripEngine.startTrip(this@MainActivity, resumePrevious = true)
            updateLive()
        }
        val heroColor = appPalette.heroSurface
        val surfaceColor = appPalette.surfaceContainer
        val chamfer = dp(20).toFloat()
        val stroke = dp(1).coerceAtLeast(1).toFloat() * 1.25f
        val primary = column(if (shortWindow) 16 else 20).apply {
            background = GlassChamferDrawable(dark, chamfer, stroke, heroColor)
            addView(driverChip, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
            addView(status, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
            addView(motion)
            addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(resumePrevious, LinearLayout.LayoutParams(-1, -2))
        }
        val tripMetrics = column(if (shortWindow) 12 else 16).apply {
            background = GlassChamferDrawable(dark, chamfer, stroke, surfaceColor)
            addView(metricRow("Distance", distance.view, "Smoothness", smoothness.view))
            addView(metricRow("Average speed", average.view, "Peak speed", maximum.view))
        }
        val hero = card(primary).apply {
            setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        val metrics = card(tripMetrics).apply {
            setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        val routeLabel = label("Live map", 13f).apply { setTextColor(appPalette.onSurfaceMuted) }
        val locationBtn = button("Enable location") {
            permissions.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ))
        }.apply {
            cornerRadius = dp(12)
            visibility = View.GONE
        }
        val routePreview = RoutePreviewView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(if (shortWindow) 120 else 160)).apply { topMargin = dp(6) }
            setOnClickListener {
                val activeTrip = TripEngine.trip ?: return@setOnClickListener
                val pts = RouteStore.activePreview(activeTrip.id, maxPoints = 500)
                if (pts.isEmpty()) return@setOnClickListener
                val key = "live-${activeTrip.id}"
                RouteStore.putTransient(key, pts)
                val scoreText = activeTrip.smoothnessScore?.let { "$it (${safetyBand(it)})" } ?: "N/A"
                startActivity(Intent(this@MainActivity, RouteMapActivity::class.java)
                    .putExtra(RouteMapActivity.EXTRA_TRANSIENT_KEY, key)
                    .putExtra(RouteMapActivity.EXTRA_TITLE, "Live route · ${activeTrip.driverName}")
                    .putExtra(RouteMapActivity.EXTRA_SUBTITLE, "${decimal(activeTrip.distanceKm)} km · ${elapsed(activeTrip.durationMs)} · Score $scoreText"))
            }
        }
        val routeCard = card(column(12).apply {
            addView(routeLabel)
            addView(locationBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(routePreview)
        })

        if (wide) addView(LinearLayout(this@MainActivity).apply {
            isBaselineAligned = false
            addView(hero, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
            addView(metrics, LinearLayout.LayoutParams(0, -2, 1f))
        }) else {
            addView(hero)
            addView(metrics)
        }
        addView(routeCard)
        live = LiveViews(driverChip, status, motion, distance, average, maximum, smoothness,
            toggle, resumePrevious, routePreview, routeLabel, locationBtn)
        updateLive()
    }

    private fun metricRow(left: String, leftValue: TextView, right: String, rightValue: TextView) =
        LinearLayout(this).apply {
            isBaselineAligned = false
            val metrics = listOf(left to leftValue, right to rightValue)
            metrics.forEach { (title, value) ->
                addView(column(6).apply {
                    addView(label(title, 13f))
                    addView(value)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }

    private fun numericLabel(size: Float) = label("", size).apply {
        fontFeatureSettings = "tnum"
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }

    private fun updateLive() {
        val ui = live ?: return
        val trip = TripEngine.trip
        val recording = TripEngine.state == TripEngine.State.RECORDING
        val selected = DriverRepository.active
        setText(ui.driver, if (TripEngine.active) "Driver · ${trip?.driverName}" else selected?.let { "Driver · ${it.name}" }
            ?: if (DriverRepository.error) "Could not load drivers" else "Loading drivers")
        ui.driver.isEnabled = selected != null
        setText(ui.status, "${TripEngine.state} · ${elapsed(trip?.durationMs ?: 0)}")
        val alert = TripEngine.activeAlertBadge?.let { " · $it" }.orEmpty()
        setText(ui.motion, TripEngine.motionText + alert + if (TripEngine.saveFailed) " · Save failed" else "")
        ui.distance.show(trip?.distanceKm ?: 0.0)
        ui.average.show(trip?.avgSpeedKmh ?: 0.0)
        ui.max.show(trip?.maxSpeedKmh ?: 0.0)
        ui.smoothness.show(trip?.smoothnessScore?.toDouble(), missing = "—")
        val target = when (TripEngine.state) {
            TripEngine.State.RECORDING, TripEngine.State.PAUSED -> TripEngine.pauseAction
            TripEngine.State.IDLE -> "Start Trip"
        }
        ui.resumePrevious.visibility = if (!TripEngine.active && TripEngine.previousTrip != null) View.VISIBLE else View.GONE
        if (ui.toggle.text != target || ui.toggle.tag == null) {
            ui.toggle.tag = recording
            ui.status.chipBackgroundColor = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            ui.status.setTextColor(if (recording) appPalette.accent else appPalette.onSurface)
            setText(ui.toggle, target)
            ui.toggle.backgroundTintList = ColorStateList.valueOf(
                if (recording) 0xFFC65D4E.toInt() else appPalette.primary)
            ui.toggle.setTextColor(if (recording) 0xFFFFFFFF.toInt() else appPalette.onPrimary)
            if (ui.toggle.isShown) {
                ui.toggle.animate().cancel()
                ui.toggle.scaleX = .97f
                ui.toggle.scaleY = .94f
                ui.toggle.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            }
        }
        ui.toggle.isEnabled = !TripEngine.autoPaused && (TripEngine.active || TripEngine.canStart)
        ui.resumePrevious.isEnabled = TripEngine.canStart

        val hasLoc = granted(Manifest.permission.ACCESS_FINE_LOCATION) ||
            granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        ui.locationBtn.visibility = if (hasLoc) View.GONE else View.VISIBLE
        val pts = if (trip != null && TripEngine.active) RouteStore.activePreview(trip.id, maxPoints = 120) else emptyList()
        ui.routePreview.setPoints(pts, showLiveMarker = true)
        setText(ui.routeLabel, when {
            !hasLoc -> "Live map · location needed"
            pts.isNotEmpty() -> "Live map · tap to expand"
            TripEngine.active -> "Live map · waiting for GPS…"
            else -> "Live map"
        })
    }

    private fun maybePromptDriver() {
        if (!resumed || driverDialog != null) return
        val connected = VehicleConnection.state.value != CarConnectionState.DISCONNECTED
        if (!DriverPrompt.shouldPrompt(connected, TripEngine.active)) return
        val drivers = DriverRepository.profiles
        if (drivers.isEmpty()) return
        val names = drivers.map { it.name }.toTypedArray()
        driverDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Choose driver")
            .setSingleChoiceItems(names, drivers.indexOfFirst { it.isActive }) { dialog, index ->
                DriverRepository.select(drivers[index].id)
                DriverPrompt.markPicked()
                dialog.dismiss()
                if (page != Page.LIVE) {
                    tabs.selectTab(Page.LIVE.ordinal)
                } else {
                    updateLive()
                }
            }
            .setOnCancelListener { DriverPrompt.markPicked() }
            .setOnDismissListener { driverDialog = null }
            .show()
    }

    private fun pickDriver() {
        val drivers = DriverRepository.profiles
        val names = drivers.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(this).setTitle("Active driver")
            .setSingleChoiceItems(names, drivers.indexOfFirst { it.isActive }) { dialog, index ->
                DriverRepository.select(drivers[index].id)
                DriverPrompt.markPicked()
                if (TripEngine.state == TripEngine.State.RECORDING) notice("Driver changed for the next trip")
                dialog.dismiss()
            }.show()
    }

    private fun maybeRequestFleet(force: Boolean = false) {
        if (!resumed || page != Page.FLEET || !FleetSettings.enabled(this)) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastFleetRequestMs < 5_000L) return
        lastFleetRequestMs = now
        FleetManager.requestUpdate(this)
    }

    private fun fleetPage() = column(16).apply {
        val joined = FleetSettings.enabled(this@MainActivity)
        val strokeColors = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(appPalette.primary, appPalette.onSurfaceMuted)
        )
        val codeInput = com.google.android.material.textfield.TextInputEditText(this@MainActivity).apply {
            setTextColor(appPalette.onSurface)
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            setText(FleetSettings.code(context))
            isEnabled = !joined
        }
        val codeField = com.google.android.material.textfield.TextInputLayout(this@MainActivity).apply {
            hint = "Fleet Code"
            boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
            setBoxStrokeColorStateList(strokeColors)
            defaultHintTextColor = strokeColors
            hintTextColor = ColorStateList.valueOf(appPalette.primary)
            addView(codeInput, LinearLayout.LayoutParams(-1, -2))
        }
        val joinButton = button(if (joined) "Leave" else "Join") {
            if (FleetSettings.enabled(this@MainActivity)) {
                FleetSettings.setEnabled(this@MainActivity, false)
                showPage()
            } else {
                val normalized = FleetCrypto.normalizeCode(codeInput.text?.toString().orEmpty())
                if (normalized.length < 4) {
                    codeField.error = "Enter at least 4 characters"
                } else {
                    codeField.error = null
                    FleetSettings.setCode(this@MainActivity, normalized)
                    FleetSettings.setEnabled(this@MainActivity, true)
                    maybeRequestFleet(force = true)
                    Disk.main.postDelayed({ if (!isDestroyed) maybeRequestFleet(force = true) }, 1500L)
                    showPage()
                }
            }
        }.apply {
            cornerRadius = dp(14)
            minHeight = dp(52)
        }
        val setupCard = column(16).apply {
            addView(codeField, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
            addView(joinButton, LinearLayout.LayoutParams(-1, -2))
        }
        addView(card(setupCard))

        val liveBox = column(0).also { fleetLiveBox = it }
        addView(liveBox)
        val histBox = column(0).also { fleetHistoryBox = it }
        addView(histBox)

        updateFleetViews()
    }

    private fun updateFleetViews() {
        val liveBox = fleetLiveBox ?: return
        val histBox = fleetHistoryBox ?: return
        liveBox.removeAllViews()
        histBox.removeAllViews()
        if (!FleetSettings.enabled(this)) return

        val now = System.currentTimeMillis()
        FleetManager.peers.forEach { s ->
            val ageSec = ((now - s.updatedAtMs) / 1000L).coerceAtLeast(0L)
            val online = (now - s.updatedAtMs) <= FleetManager.PEER_STALE_MS
            val seenText = if (online) "Last seen ${ageSec}s ago" else "Offline (${ageSec}s ago)"
            val scoreText = s.safetyScore?.let { "$it (${s.ratingBand})" } ?: "N/A"
            val alerts = if (s.activeAlerts.isNotEmpty()) " · ${s.activeAlerts.joinToString(" · ")}" else ""
            val startText = if (s.startTimeMs > 0L) {
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.startTimeMs))
            } else "—"
            val inner = column(14).apply {
                addView(label("${s.driverName} · ${s.deviceName}", 17f))
                addView(label("${s.state}$alerts · $seenText", 13f).apply { setTextColor(appPalette.onSurfaceMuted) })
                addView(label("${decimal(s.distanceKm)} km · ${elapsed(s.durationMs)} · Started $startText", 15f))
                addView(label("Avg ${decimal(s.avgSpeedKmh)} km/h · Peak ${decimal(s.maxSpeedKmh)} km/h · Score $scoreText", 14f))
                if (s.routePreview.isNotEmpty()) {
                    addView(RoutePreviewView(this@MainActivity).apply {
                        setPoints(s.routePreview)
                        layoutParams = LinearLayout.LayoutParams(-1, dp(124)).apply { topMargin = dp(8) }
                        setOnClickListener { openFleetRoute(s) }
                    })
                }
                setOnClickListener { showFleetDetail(s) }
            }
            liveBox.addView(card(inner))
        }

        FleetManager.completedTrips.take(30).forEach { s ->
            val date = if (s.startTimeMs > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.startTimeMs))
            } else "Completed trip"
            val scoreText = s.safetyScore?.let { "$it (${s.ratingBand})" } ?: "N/A"
            val inner = column(14).apply {
                addView(label("$date · ${s.driverName} (${s.deviceName})", 15f))
                addView(label("${decimal(s.distanceKm)} km · ${elapsed(s.durationMs)} · Avg ${decimal(s.avgSpeedKmh)} · Max ${decimal(s.maxSpeedKmh)} · Score $scoreText", 13f).apply {
                    setTextColor(appPalette.onSurfaceMuted)
                })
                if (s.routePreview.isNotEmpty()) {
                    addView(RoutePreviewView(this@MainActivity).apply {
                        setPoints(s.routePreview)
                        layoutParams = LinearLayout.LayoutParams(-1, dp(124)).apply { topMargin = dp(8) }
                        setOnClickListener { openFleetRoute(s) }
                    })
                }
                setOnClickListener { showFleetDetail(s) }
            }
            histBox.addView(card(inner))
        }
    }

    private fun openFleetRoute(s: FleetSnapshot) {
        val key = "fleet-${s.deviceId}-${s.tripId ?: s.updatedAtMs}"
        RouteStore.putTransient(key, s.routePreview)
        val scoreText = s.safetyScore?.let { "$it (${s.ratingBand})" } ?: "N/A"
        startActivity(Intent(this, RouteMapActivity::class.java)
            .putExtra(RouteMapActivity.EXTRA_TRANSIENT_KEY, key)
            .putExtra(RouteMapActivity.EXTRA_TITLE, "${s.driverName} · ${s.deviceName}")
            .putExtra(RouteMapActivity.EXTRA_SUBTITLE, "${decimal(s.distanceKm)} km · ${elapsed(s.durationMs)} · Score $scoreText"))
    }

    private fun showFleetDetail(s: FleetSnapshot) {
        val scoreText = s.safetyScore?.let { "$it (${s.ratingBand})" } ?: "N/A"
        val alerts = if (s.activeAlerts.isNotEmpty()) s.activeAlerts.joinToString(" · ") else "None"
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("${s.driverName} · ${s.deviceName}")
            .setMessage(
                "State: ${s.state} · Alerts: $alerts\n" +
                "Distance ${decimal(s.distanceKm)} km · Duration ${elapsed(s.durationMs)}\n" +
                "Avg ${decimal(s.avgSpeedKmh)} km/h · Peak ${decimal(s.maxSpeedKmh)} km/h\n" +
                "Safety score: $scoreText\n\n" +
                "HB ${s.harshBrakeCount} · HA ${s.rapidAccelCount} · HT ${s.sharpCornerCount} · Bumps ${s.bumpCount}\n" +
                "ABT ${s.accelBeforeTurnCount} · BAT ${s.brakeAfterTurnCount} · FAB ${s.frequentAccelBrakeCount}\n" +
                "OSL ${s.overSpeedCount} (${elapsed(s.overSpeedMs)}) · PD ${s.prolongedDrivingCount}\n" +
                "Peak hrs: ${s.peakHoursEventCount} · Leisure hrs: ${s.leisureHoursEventCount}"
            )
            .setPositiveButton("Done", null)
        if (s.routePreview.isNotEmpty()) {
            builder.setNeutralButton("View route") { _, _ -> openFleetRoute(s) }
        }
        builder.show()
    }

    private fun driversPage() = column().apply {
        addView(button("Add Driver") { editDriver(null) })
        if (DriverRepository.error) addView(label("Could not save or load driver profiles"))
        DriverRepository.profiles.forEach { driver ->
            val box = column()
            val color = when (driver.avatarColor) {
                "Forest" -> 0xFF305747
                "Moss" -> 0xFF52623A
                "Slate" -> 0xFF455D6A
                else -> 0xFF527261
            }.toInt()
            box.addView(Chip(this@MainActivity).apply {
                text = driver.initials
                isClickable = false
                setTextColor(android.graphics.Color.WHITE)
                chipBackgroundColor = android.content.res.ColorStateList.valueOf(color)
            })
            box.addView(label(driver.name + if (driver.isActive) " · Active" else "", 19f))
            box.addView(button(if (driver.isActive) "Active driver" else "Switch to driver") {
                DriverRepository.select(driver.id)
                if (TripEngine.state == TripEngine.State.RECORDING) notice("Driver changed for the next trip")
            }.apply { isEnabled = !driver.isActive })
            box.addView(button("Rename") { editDriver(driver) })
            box.addView(button("Delete") {
                MaterialAlertDialogBuilder(this@MainActivity).setTitle("Delete ${driver.name}?")
                    .setMessage("Their trips will stay in history.").setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ -> DriverRepository.delete(driver.id) }.show()
            }.apply { isEnabled = DriverRepository.profiles.size > 1 })
            addView(card(box))
        }
    }

    private fun editDriver(driver: Driver?) {
        val fields = column()
        val name = com.google.android.material.textfield.TextInputEditText(this).apply {
            hint = "Driver name"
            setTextColor(appPalette.onSurface)
            setHintTextColor(appPalette.onSurfaceMuted)
            backgroundTintList = ColorStateList.valueOf(appPalette.accent)
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(60))
            setText(driver?.name.orEmpty())
        }
        fields.addView(name)
        var color = DriverRepository.colors.first()
        if (driver == null) fields.addView(selector(DriverRepository.colors, 0) { color = DriverRepository.colors[it] })
        val dialog = MaterialAlertDialogBuilder(this).setTitle(if (driver == null) "Add driver" else "Rename driver")
            .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Save", null).show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = name.text.toString().trim()
            if (value.isEmpty()) name.error = "Enter a name"
            else {
                if (driver == null) DriverRepository.add(value, color) else DriverRepository.rename(driver.id, value)
                dialog.dismiss()
            }
        }
    }

    private fun driverOptions(): Map<String, String> {
        val names = linkedMapOf<String, String>()
        DriverRepository.profiles.forEach { names[it.id] = it.name }
        history.orEmpty().forEach { names.putIfAbsent(it.driverId, it.driverName) }
        return names
    }

    private fun driverFilter(current: String?, changed: (String?) -> Unit): View {
        val names = driverOptions()
        val ids = listOf<String?>(null) + names.keys
        return selector(listOf("All Drivers") + names.values, ids.indexOf(current).coerceAtLeast(0)) {
            changed(ids[it])
        }
    }

    private fun historyPage(): View = column().apply {
        addView(label("Trip history", 23f))
        val filters = ChipGroup(this@MainActivity).apply {
            isSingleLine = true
            isSingleSelection = true
            isSelectionRequired = true
        }
        historyChips = filters
        addView(HorizontalScrollView(this@MainActivity).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        })
        bindHistoryFilters()
        historyStatus = label("")
        addView(historyStatus)
        val adapter = TripAdapter()
        historyList = adapter
        addView(RecyclerView(this@MainActivity).apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        updateHistory()
    }

    private fun bindHistoryFilters() {
        val filters = historyChips ?: return
        val options = driverOptions()
        if (historyFilter != null && historyFilter !in options) historyFilter = null
        val labels = listOf(null to "All Drivers") + options.toList()
        if (filters.childCount == labels.size && labels.indices.all {
            val chip = filters.getChildAt(it) as Chip
            chip.text == labels[it].second && chip.tag == labels[it].first
        }) return
        filters.removeAllViews()
        labels.forEach { (driverId, name) ->
            val chipColors = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(appPalette.primary, appPalette.surfaceContainer)
            )
            val chipTextColors = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(appPalette.onPrimary, appPalette.onSurface)
            )
            filters.addView(Chip(android.view.ContextThemeWrapper(this, R.style.ThemeOverlay_GvConnect_FilterChip)).apply {
                id = View.generateViewId()
                tag = driverId
                text = name
                isCheckable = true
                isChecked = driverId == historyFilter
                chipBackgroundColor = chipColors
                setTextColor(chipTextColors)
                chipStrokeWidth = 0f
                setOnClickListener { historyFilter = driverId; updateHistory() }
            })
        }
    }

    private fun updateHistory() {
        val rows = filterTrips(history.orEmpty(), historyFilter, null)
        historyStatus?.text = when {
            !historyLoaded -> "Loading trips"
            history == null -> "Could not read saved trips"
            rows.isEmpty() -> "No trips for this driver"
            else -> "${rows.size} saved trips"
        }
        historyList?.submitList(rows)
    }

    private inner class RoutePreviewView(context: android.content.Context) : View(context) {
        private val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val gridPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = dp(1).coerceAtLeast(1).toFloat() * 0.7f
        }
        private val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        private val dotPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val dotStroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(1).coerceAtLeast(1).toFloat() * 1.2f
            color = android.graphics.Color.WHITE
        }
        private val path = android.graphics.Path()
        private val rect = android.graphics.RectF()
        private var points: List<RoutePoint> = emptyList()
        private var liveMarker = false

        fun setPoints(list: List<RoutePoint>, showLiveMarker: Boolean = false) {
            points = list
            liveMarker = showLiveMarker
            invalidate()
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val radius = dp(14).toFloat()
            rect.set(0f, 0f, w, h)
            bgPaint.color = appPalette.surface
            canvas.drawRoundRect(rect, radius, radius, bgPaint)

            // Subtle map grid backdrop.
            gridPaint.color = (appPalette.onSurfaceMuted and 0x00FFFFFF) or (if (appPalette.dark) 0x26000000 else 0x1E000000)
            val step = dp(24).toFloat().coerceAtLeast(16f)
            var gx = step
            while (gx < w - dp(4)) {
                canvas.drawLine(gx, dp(4).toFloat(), gx, h - dp(4).toFloat(), gridPaint)
                gx += step
            }
            var gy = step
            while (gy < h - dp(4)) {
                canvas.drawLine(dp(4).toFloat(), gy, w - dp(4).toFloat(), gy, gridPaint)
                gy += step
            }

            if (points.isEmpty()) return
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            var minLng = Double.POSITIVE_INFINITY
            var maxLng = Double.NEGATIVE_INFINITY
            points.forEach { p ->
                if (p.lat < minLat) minLat = p.lat
                if (p.lat > maxLat) maxLat = p.lat
                if (p.lng < minLng) minLng = p.lng
                if (p.lng > maxLng) maxLng = p.lng
            }
            val midLatRad = Math.toRadians((minLat + maxLat) * 0.5)
            val cosLat = kotlin.math.cos(midLatRad).coerceAtLeast(0.1)
            val spanX = ((maxLng - minLng) * cosLat).coerceAtLeast(1e-6)
            val spanY = (maxLat - minLat).coerceAtLeast(1e-6)
            val pad = dp(14).toFloat()
            val drawW = (w - pad * 2f).coerceAtLeast(1f)
            val drawH = (h - pad * 2f).coerceAtLeast(1f)
            val scale = minOf(drawW / spanX, drawH / spanY)
            val offsetX = (w - spanX * scale).toFloat() * 0.5f
            val offsetY = (h - spanY * scale).toFloat() * 0.5f

            fun px(p: RoutePoint): Float = offsetX + (((p.lng - minLng) * cosLat) * scale).toFloat()
            fun py(p: RoutePoint): Float = offsetY + ((maxLat - p.lat) * scale).toFloat()

            if (points.size > 1) {
                path.reset()
                path.moveTo(px(points.first()), py(points.first()))
                for (i in 1 until points.size) {
                    path.lineTo(px(points[i]), py(points[i]))
                }
                linePaint.color = appPalette.primary
                canvas.drawPath(path, linePaint)
            }

            // Safety event dots along the preview path.
            points.forEach { p ->
                val ev = p.event ?: return@forEach
                dotPaint.color = when (ev) {
                    "HB" -> 0xFFE53935.toInt()
                    "HA" -> 0xFFF59E0B.toInt()
                    "JERK" -> 0xFFA855F7.toInt()
                    "OSL" -> 0xFFD81B60.toInt()
                    else -> appPalette.accent
                }
                val x = px(p)
                val y = py(p)
                val r = dp(3).toFloat()
                canvas.drawCircle(x, y, r, dotPaint)
                canvas.drawCircle(x, y, r, dotStroke)
            }

            // Start & End markers.
            val sr = dp(4).toFloat() + 1f
            val sx = px(points.first())
            val sy = py(points.first())
            dotPaint.color = 0xFF2E9E62.toInt()
            canvas.drawCircle(sx, sy, sr, dotPaint)
            canvas.drawCircle(sx, sy, sr, dotStroke)

            if (points.size > 1) {
                val ex = px(points.last())
                val ey = py(points.last())
                if (liveMarker) {
                    // Subtle outer halo + crisp blue/accent dot for live current position.
                    dotPaint.color = (appPalette.accent and 0x00FFFFFF) or 0x44000000
                    canvas.drawCircle(ex, ey, sr + dp(5), dotPaint)
                    dotPaint.color = appPalette.accent
                    canvas.drawCircle(ex, ey, sr + dp(1), dotPaint)
                    canvas.drawCircle(ex, ey, sr + dp(1), dotStroke)
                } else {
                    dotPaint.color = 0xFFC65D4E.toInt()
                    canvas.drawCircle(ex, ey, sr, dotPaint)
                    canvas.drawCircle(ex, ey, sr, dotStroke)
                }
            } else if (liveMarker && points.size == 1) {
                val ex = px(points.first())
                val ey = py(points.first())
                dotPaint.color = (appPalette.accent and 0x00FFFFFF) or 0x44000000
                canvas.drawCircle(ex, ey, sr + dp(5), dotPaint)
                dotPaint.color = appPalette.accent
                canvas.drawCircle(ex, ey, sr + dp(1), dotPaint)
                canvas.drawCircle(ex, ey, sr + dp(1), dotStroke)
            }
        }
    }

    private inner class TripAdapter : ListAdapter<Trip, TripHolder>(object : DiffUtil.ItemCallback<Trip>() {
        override fun areItemsTheSame(oldItem: Trip, newItem: Trip) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: Trip, newItem: Trip) = oldItem == newItem
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TripHolder {
            val container = column(12)
            val body = label("", 16f).apply { setPadding(dp(2), 0, dp(2), dp(2)) }
            val preview = RoutePreviewView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(124)).apply { topMargin = dp(8) }
                visibility = View.GONE
            }
            container.addView(body)
            container.addView(preview)
            val item = card(container).apply { layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = dp(10) } }
            return TripHolder(item, body, preview)
        }

        override fun onBindViewHolder(holder: TripHolder, position: Int) {
            val t = getItem(position)
            val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t.startTimeMs))
            val scoreText = t.smoothnessScore?.let { "$it (${safetyBand(it)})" } ?: "—"
            val pdBadge = if (t.prolongedDrivingCount > 0) " · Long drive" else ""
            holder.body.text = "$date · ${t.driverName}\n" +
                "${decimal(t.distanceKm)} km · ${elapsed(t.durationMs)}$pdBadge\n" +
                "Avg ${decimal(t.avgSpeedKmh)} · Max ${decimal(t.maxSpeedKmh)} km/h · Score $scoreText"

            val openMap: () -> Unit = {
                startActivity(Intent(this@MainActivity, RouteMapActivity::class.java)
                    .putExtra(RouteMapActivity.EXTRA_TRIP_ID, t.id)
                    .putExtra(RouteMapActivity.EXTRA_TITLE, "$date · ${t.driverName}")
                    .putExtra(RouteMapActivity.EXTRA_SUBTITLE, "${decimal(t.distanceKm)} km · ${elapsed(t.durationMs)} · Score $scoreText"))
            }

            holder.preview.tag = t.id
            holder.preview.visibility = View.GONE
            if (RouteStore.exists(t.id)) {
                RouteStore.load(t.id) { pts ->
                    if (holder.preview.tag == t.id && pts.isNotEmpty()) {
                        holder.preview.setPoints(pts)
                        holder.preview.visibility = View.VISIBLE
                    }
                }
                holder.preview.setOnClickListener { openMap() }
            } else {
                holder.preview.setOnClickListener(null)
            }

            holder.itemView.setOnClickListener {
                val builder = MaterialAlertDialogBuilder(this@MainActivity).setTitle(date)
                    .setMessage(
                        "Score: $scoreText\n" +
                        "Moving ${elapsed(t.movingTimeMs)} · Idle ${elapsed(t.idleTimeMs)} · Stops ${t.stopsCount}\n\n" +
                        "Hard brakes: ${t.harshBrakeCount}\n" +
                        "Rapid accel: ${t.rapidAccelCount}\n" +
                        "Jerks: ${t.jerkCount}\n" +
                        "Speed limit alerts: ${t.overSpeedCount} (${elapsed(t.overSpeedMs)})" +
                        (if (t.prolongedDrivingCount > 0) "\nLong drive alerts: ${t.prolongedDrivingCount}" else "")
                    )
                    .setPositiveButton("Done", null)
                if (RouteStore.exists(t.id)) {
                    builder.setNeutralButton("Open map") { _, _ -> openMap() }
                }
                builder.show()
            }
        }
    }

    private class TripHolder(view: View, val body: TextView, val preview: RoutePreviewView) : RecyclerView.ViewHolder(view)

    private fun reportPage() = column().apply {
        addView(selector(listOf("Today", "This Week", "This Month", "All Time"), reportRange) { reportRange = it; showPage() })
        addView(driverFilter(reportFilter) { reportFilter = it; showPage() })
        addView(themedSwitch("Exclude trips < 1 km", reportExcludeShort) { checked ->
            reportExcludeShort = checked; showPage()
        })
        val trips = filterTrips(history.orEmpty(), reportFilter, rangeStart(reportRange), reportExcludeShort)
        val report = Report(trips)
        if (history == null) addView(label(if (historyLoaded) "Could not read saved trips" else "Loading trips"))
        val scoreLabel = report.smoothness?.let { "${decimal(it)} / 100 (${report.band})" } ?: "N/A"
        val summaries = listOf(
            summary("Distance & drive time", "${decimal(report.distance)} km", report.time),
            summary("Average & peak speed", "${decimal(report.average)} km/h", "Peak ${decimal(report.peak)} km/h"),
            summary("Trips & safety score", "${trips.size}", "Score $scoreLabel")
        )
        if (wide) addView(LinearLayout(this@MainActivity).apply {
            isBaselineAligned = false
            summaries.forEachIndexed { index, summary ->
                addView(summary, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index < summaries.lastIndex) marginEnd = dp(10)
                    bottomMargin = dp(10)
                })
            }
        }) else summaries.forEach { addView(it) }
        if (trips.isNotEmpty()) {
            addView(card(column().apply {
                addView(label("Driving events", 19f))
                addView(label("Hard brakes ${report.hb} · Rapid accel ${report.ha} · Jerks ${report.jerk}"))
                addView(label("Speed limit ${report.oslCount} (${elapsed(report.oslMs)})" +
                    if (report.pd > 0) " · Long drives ${report.pd}" else ""))
            }))
            val bars = if (reportByTrip) trips.take(14).asReversed().map { dateLabel(it.day()) to it.distanceKm }
            else trips.groupBy { it.day() }.toSortedMap().entries.toList().takeLast(14)
                .map { dateLabel(it.key) to it.value.sumOf(Trip::distanceKm) }
            addView(card(column().apply {
                addView(selector(listOf("Distance per day", "Distance per trip"), if (reportByTrip) 1 else 0) {
                    reportByTrip = it == 1
                    showPage()
                })
                addView(ReportChart(this@MainActivity, bars.map { it.second },
                    bars.map { "${it.first} · ${decimal(it.second)} km" }, ReportChart.Mode.BARS,
                    appPalette.primary, appPalette.heroSurface, appPalette.onSurface), LinearLayout.LayoutParams(-1, dp(100)))
                addView(label("${bars.first().first} – ${bars.last().first}"))
            }))
            val observed = report.moving + report.idle
            if (observed > 0) addView(card(column().apply {
                val text = "Moving ${elapsed(report.moving)} · Idle ${elapsed(report.idle)}"
                addView(label(text))
                addView(ReportChart(this@MainActivity, listOf(report.moving.toDouble() / observed),
                    listOf(text), ReportChart.Mode.RATIO,
                    appPalette.primary, appPalette.heroSurface, appPalette.onSurface), LinearLayout.LayoutParams(-1, dp(14)))
            }))
            val trend = trips.take(20).asReversed().mapNotNull { it.smoothnessScore?.toDouble() }
            if (trend.isNotEmpty()) addView(card(column().apply {
                addView(label("Smoothness trend", 19f))
                addView(ReportChart(this@MainActivity, trend, trend.map(::decimal), ReportChart.Mode.TREND,
                    appPalette.primary, appPalette.heroSurface, appPalette.onSurface),
                    LinearLayout.LayoutParams(-1, dp(72)))
            }))
            if (reportFilter == null) {
                val names = DriverRepository.profiles.associate { it.id to it.name }
                addView(card(column().apply {
                    addView(label("Driver comparison", 19f))
                    trips.groupBy { it.driverId }.values.map(::Report).sortedByDescending { it.distance }.forEach {
                        val driver = it.trips.first()
                        addView(label("${names[driver.driverId] ?: driver.driverName} · ${it.trips.size} trips\n" +
                            "${decimal(it.distance)} km · Avg ${decimal(it.average)} km/h · Smoothness ${it.smoothness?.let(::decimal) ?: "—"}"))
                    }
                }))
            }
        }
        addView(button("Export filtered CSV") { shareReport(trips) }.apply { isEnabled = trips.isNotEmpty() })
    }

    private fun shareReport(trips: List<Trip>) {
        val context = applicationContext
        Disk.execute {
            val result = runCatching { csvReport(context, trips) }
            Disk.main.post {
                if (isDestroyed) return@post
                val file = result.getOrNull()
                if (file == null) notice("Could not create the report")
                else {
                    val uri = FileProvider.getUriForFile(this, "$packageName.reports", file)
                    val intent = Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(Intent.createChooser(intent, "Share GV-Connect report"))
                }
            }
        }
    }

    private fun settingsPage() = column().apply {
        addView(card(column(16).apply {
            addView(label("Appearance", 19f))
            addView(themedSwitch("Match phone colors", GvSettings.matchPhone(this@MainActivity)) { enabled ->
                GvSettings.set(this@MainActivity, "dynamic", enabled); recreate()
            }.apply { isEnabled = Build.VERSION.SDK_INT >= 31 })
            val themeNames = GvTheme.presets.map { it.name }
            val currentTheme = themeNames.indexOf(GvSettings.accentTheme(this@MainActivity)).coerceAtLeast(0)
            addView(selector(themeNames, currentTheme) { index ->
                GvSettings.setAccentTheme(this@MainActivity, themeNames[index])
                recreate()
            })
        }))

        addView(card(column(16).apply {
            addView(label("Driving", 19f))
            addView(themedSwitch("Pick driver on connect", GvSettings.promptDriver(this@MainActivity)) { enabled ->
                GvSettings.setPromptDriver(this@MainActivity, enabled)
            })
            addView(themedSwitch("Auto-start above 15 km/h", GvSettings.autoStart(this@MainActivity)) { enabled ->
                GvSettings.setAutoStart(this@MainActivity, enabled)
            })
            addView(themedSwitch("Peak hours weighting", GvSettings.peakWeighting(this@MainActivity)) { enabled ->
                GvSettings.setPeakWeighting(this@MainActivity, enabled)
            })
            addView(label("Speed limit alert", 13f).apply { setTextColor(appPalette.onSurfaceMuted) })
            val limitValues = SafetyConfig.speedLimitOptions
            val limitLabels = limitValues.map { if (it == 0) "Off" else "$it km/h" }
            val currentLimit = limitValues.indexOf(GvSettings.speedLimitKmh(this@MainActivity)).coerceAtLeast(0)
            addView(selector(limitLabels, currentLimit) { index ->
                GvSettings.setSpeedLimitKmh(this@MainActivity, limitValues[index])
                showPage()
            })
            addView(label("Auto-pause", 13f).apply { setTextColor(appPalette.onSurfaceMuted) })
            val autoPauseValues = GvSettings.autoPauseOptions
            val autoPauseLabels = autoPauseValues.map { seconds ->
                when (seconds) {
                    0 -> "Off"
                    60 -> "1 minute"
                    120 -> "2 minutes"
                    else -> "$seconds seconds"
                }
            }
            val currentAutoPause = autoPauseValues.indexOf(GvSettings.autoPauseSeconds(this@MainActivity)).coerceAtLeast(0)
            addView(selector(autoPauseLabels, currentAutoPause) { index ->
                GvSettings.setAutoPauseSeconds(this@MainActivity, autoPauseValues[index])
                showPage()
            })
        }))

        val needSpeed = !granted(carSpeed)
        val needLoc = !granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val needNotif = Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)
        if (needSpeed || needLoc || needNotif) {
            addView(card(column(16).apply {
                addView(label("Permissions", 19f))
                if (needSpeed) addView(button("Allow car speed") {
                    permissions.launch(arrayOf(carSpeed))
                })
                if (needLoc) addView(button("Allow location (live map)") {
                    permissions.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ))
                })
                if (needNotif) addView(button("Allow notifications") {
                    permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                })
            }))
        }

        addView(card(column(16).apply {
            addView(label("App", 19f))
            addView(button("Check for updates") { updates.check() })
            addView(button("Clear all saved trips") {
                MaterialAlertDialogBuilder(this@MainActivity).setTitle("Clear all saved trips?")
                    .setMessage("Trips and routes from every driver will be deleted.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        TripStore.clear { notice(if (it) "Trips cleared" else "Could not clear trips") }
                    }.show()
            })
        }))
    }

    private fun resolveAppPalette(dark: Boolean): AppPalette {
        if (Build.VERSION.SDK_INT >= 31 && GvSettings.matchPhone(this)) {
            val primary = themeColor(com.google.android.material.R.attr.colorPrimary)
            val onPrimary = themeColor(com.google.android.material.R.attr.colorOnPrimary)
            val surface = themeColor(com.google.android.material.R.attr.colorSurface)
            val card = themeColor(com.google.android.material.R.attr.colorSurfaceContainer)
            val hero = themeColor(com.google.android.material.R.attr.colorPrimaryContainer)
            val onSurface = themeColor(com.google.android.material.R.attr.colorOnSurface)
            return AppPalette(
                dark = dark,
                surface = surface,
                surfaceContainer = card,
                heroSurface = hero,
                primary = primary,
                onPrimary = onPrimary,
                onSurface = onSurface,
                onSurfaceMuted = (onSurface and 0x00FFFFFF) or 0xA6000000.toInt(),
                accent = primary,
                rim = (primary and 0x00FFFFFF) or (if (dark) 0x55000000 else 0x44000000)
            )
        }
        return GvTheme.select(GvSettings.accentTheme(this)).resolve(dark)
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun notice(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun themeColor(attribute: Int) = MaterialColors.getColor(content, attribute)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun column(padding: Int = 14) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = dp(padding)
        setPadding(inset, inset, inset, inset)
    }
    private fun scroll(view: View) = ScrollView(this).apply { isFillViewport = true; addView(view) }
    private fun label(value: String, size: Float = 15f) = TextView(this).apply {
        text = value
        textSize = size
        if (::appPalette.isInitialized) setTextColor(appPalette.onSurface)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun setText(view: TextView, value: String) {
        if (view.text != value) view.text = value
    }
    private fun button(title: String, click: MaterialButton.() -> Unit) = MaterialButton(this).apply {
        text = title
        setOnClickListener { click() }
        minHeight = dp(48)
        if (::appPalette.isInitialized) {
            backgroundTintList = ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(appPalette.surfaceContainer, appPalette.primary)
            )
            setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                    intArrayOf(appPalette.onSurfaceMuted, appPalette.onPrimary)
                )
            )
        }
    }
    private fun themedSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        MaterialSwitch(this@MainActivity).apply {
            text = title
            isChecked = checked
            setTextColor(appPalette.onSurface)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(appPalette.primary, appPalette.surfaceContainer)
            )
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(appPalette.onPrimary, appPalette.onSurfaceMuted)
            )
            setOnCheckedChangeListener { _, enabled -> onChange(enabled) }
        }
    private fun card(view: View) = MaterialCardView(this).apply {
        setCardBackgroundColor(if (::appPalette.isInitialized) appPalette.surfaceContainer
            else MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer))
        radius = dp(20).toFloat()
        cardElevation = 0f
        strokeWidth = 0
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        addView(view)
    }
    private fun summary(title: String, value: String, detail: String) = card(column().apply {
        addView(label(title))
        addView(numericLabel(26f).apply { text = value })
        addView(label(detail, 14f))
    })
    private fun selector(values: List<String>, current: Int, changed: (Int) -> Unit) = Spinner(this).apply {
        gravity = Gravity.START
        minimumHeight = dp(48)
        backgroundTintList = ColorStateList.valueOf(appPalette.accent)
        adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_dropdown_item, values) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(appPalette.onSurface)
                }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextColor(appPalette.onSurface)
                    setBackgroundColor(appPalette.surfaceContainer)
                }
        }
        setSelection(current)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (position != current) changed(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
    }
}
