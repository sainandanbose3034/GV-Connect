package com.telesync.sensorprobe

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

internal data class AppPalette(
    val dark: Boolean,
    val surface: Int,
    val surfaceContainer: Int,
    val heroSurface: Int,
    val primary: Int,
    val onPrimary: Int,
    val onSurface: Int,
    val onSurfaceMuted: Int,
    val accent: Int,
    val rim: Int
)

internal data class HudPalette(
    val name: String,
    val darkTop: Int,
    val darkBottom: Int,
    val darkAccent: Int,
    val darkRim: Int,
    val lightTop: Int,
    val lightBottom: Int,
    val lightAccent: Int,
    val lightRim: Int,
    val heroDarkTint: Int,
    val heroLightTint: Int,
    val darkSurface: Int,
    val darkCard: Int,
    val darkPrimary: Int,
    val darkOnPrimary: Int,
    val lightSurface: Int,
    val lightCard: Int,
    val lightPrimary: Int,
    val lightOnPrimary: Int
) {
    fun resolve(dark: Boolean): AppPalette = if (dark) {
        AppPalette(
            dark = true,
            surface = darkSurface,
            surfaceContainer = darkCard,
            heroSurface = heroDarkTint,
            primary = darkPrimary,
            onPrimary = darkOnPrimary,
            onSurface = 0xFFF2F5F3.toInt(),
            onSurfaceMuted = 0xFFB0BDB6.toInt(),
            accent = darkAccent,
            rim = darkRim
        )
    } else {
        AppPalette(
            dark = false,
            surface = lightSurface,
            surfaceContainer = lightCard,
            heroSurface = heroLightTint,
            primary = lightPrimary,
            onPrimary = lightOnPrimary,
            onSurface = 0xFF141E19.toInt(),
            onSurfaceMuted = 0xFF47574F.toInt(),
            accent = lightAccent,
            rim = lightRim
        )
    }
}

internal object GvTheme {
    val presets = listOf(
        HudPalette(
            "Sage",
            0xFF13221A.toInt(), 0xFF0D1712.toInt(), 0xFF7DC99F.toInt(), 0x3E8AD9B0,
            0xFFDCEDE3.toInt(), 0xFFC7DED1.toInt(), 0xFF2E7D5B.toInt(), 0x342E7D5B,
            0xFF183124.toInt(), 0xFFD4E8DC.toInt(),
            0xFF0F1612.toInt(), 0xFF18241D.toInt(), 0xFF7DC99F.toInt(), 0xFF0B2418.toInt(),
            0xFFF3F8F5.toInt(), 0xFFE3EFE8.toInt(), 0xFF2E7D5B.toInt(), 0xFFFFFFFF.toInt()
        ),
        HudPalette(
            "Ocean",
            0xFF11202A.toInt(), 0xFF0C151C.toInt(), 0xFF76C7E4.toInt(), 0x4276C7E4,
            0xFFD9EBF2.toInt(), 0xFFC3DCE6.toInt(), 0xFF2B6F8A.toInt(), 0x382B6F8A,
            0xFF172D3B.toInt(), 0xFFD1E7F0.toInt(),
            0xFF0D1419.toInt(), 0xFF16222B.toInt(), 0xFF76C7E4.toInt(), 0xFF08222E.toInt(),
            0xFFF2F7FA.toInt(), 0xFFE0ECF2.toInt(), 0xFF2B6F8A.toInt(), 0xFFFFFFFF.toInt()
        ),
        HudPalette(
            "Amber",
            0xFF261C10.toInt(), 0xFF1A130B.toInt(), 0xFFF0B954.toInt(), 0x44F0B954,
            0xFFF6EBD5.toInt(), 0xFFE9D8B8.toInt(), 0xFF9E6B14.toInt(), 0x389E6B14,
            0xFF332615.toInt(), 0xFFF3E4C6.toInt(),
            0xFF17120C.toInt(), 0xFF241C12.toInt(), 0xFFF0B954.toInt(), 0xFF2B1A02.toInt(),
            0xFFFAF6EE.toInt(), 0xFFEFE6D4.toInt(), 0xFF9E6B14.toInt(), 0xFFFFFFFF.toInt()
        ),
        HudPalette(
            "Crimson",
            0xFF261314.toInt(), 0xFF180C0D.toInt(), 0xFFF08A80.toInt(), 0x44F08A80,
            0xFFF4DEDE.toInt(), 0xFFE7C7C7.toInt(), 0xFFA23E3E.toInt(), 0x38A23E3E,
            0xFF33191B.toInt(), 0xFFF1D4D4.toInt(),
            0xFF170E0F.toInt(), 0xFF251718.toInt(), 0xFFF08A80.toInt(), 0xFF310B09.toInt(),
            0xFFFAF2F2.toInt(), 0xFFF0E0E0.toInt(), 0xFFA23E3E.toInt(), 0xFFFFFFFF.toInt()
        ),
        HudPalette(
            "Graphite",
            0xFF1C201E.toInt(), 0xFF121514.toInt(), 0xFFC4D0C9.toInt(), 0x40C4D0C9,
            0xFFE7ECE9.toInt(), 0xFFD5DDD8.toInt(), 0xFF47524C.toInt(), 0x3647524C,
            0xFF252A28.toInt(), 0xFFDFE6E2.toInt(),
            0xFF111312.toInt(), 0xFF1C201E.toInt(), 0xFFC4D0C9.toInt(), 0xFF141816.toInt(),
            0xFFF4F6F5.toInt(), 0xFFE5EAE7.toInt(), 0xFF47524C.toInt(), 0xFFFFFFFF.toInt()
        )
    )

    var current: HudPalette = presets.first()
        private set

    fun select(name: String): HudPalette {
        current = presets.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: presets.first()
        return current
    }
}

internal object GlassCanvas {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val panelPath = Path()
    private val borderPath = Path()
    private val borderRect = RectF()

    /** Builds a rectangle with crisp 45-degree chamfered corners (dx == dy == chamfer). */
    fun buildChamferPath(path: Path, rect: RectF, chamfer: Float) {
        val c = chamfer.coerceIn(0f, minOf(rect.width(), rect.height()) * 0.45f)
        path.reset()
        path.moveTo(rect.left + c, rect.top)
        path.lineTo(rect.right - c, rect.top)
        path.lineTo(rect.right, rect.top + c)
        path.lineTo(rect.right, rect.bottom - c)
        path.lineTo(rect.right - c, rect.bottom)
        path.lineTo(rect.left + c, rect.bottom)
        path.lineTo(rect.left, rect.bottom - c)
        path.lineTo(rect.left, rect.top + c)
        path.close()
    }

    /** Smooth dithered backdrop tinted by the active HUD theme preset. */
    fun drawAmbientBackdrop(canvas: Canvas, width: Float, height: Float, dark: Boolean) {
        if (width <= 0f || height <= 0f) return
        val palette = GvTheme.current
        sheenPaint.shader = LinearGradient(
            0f, 0f, width, height,
            if (dark) intArrayOf(palette.darkTop, palette.darkBottom)
            else intArrayOf(palette.lightTop, palette.lightBottom),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width, height, sheenPaint)
        sheenPaint.shader = null
    }

    /**
     * Draws one completely transparent glass rectangle with 45-degree chamfered corners,
     * a subtle diagonal sheen, and a crisp specular hairline rim.
     */
    fun drawChamferedPanel(
        canvas: Canvas,
        rect: RectF,
        dark: Boolean,
        chamfer: Float,
        strokeWidth: Float,
        rimBottomColor: Int? = null
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        buildChamferPath(panelPath, rect, chamfer)

        // Transparent clear-glass fill.
        fillPaint.color = if (dark) 0x0AFFFFFF else 0x16FFFFFF
        canvas.drawPath(panelPath, fillPaint)

        // Subtle clipped diagonal glass reflection (keeps center clear and crisp).
        canvas.save()
        canvas.clipPath(panelPath)
        sheenPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right * 0.72f, rect.bottom * 0.68f,
            intArrayOf(
                if (dark) 0x1EFFFFFF else 0x36FFFFFF,
                if (dark) 0x05FFFFFF else 0x0CFFFFFF,
                0x00FFFFFF
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, sheenPaint)
        sheenPaint.shader = null
        canvas.restore()

        // Single sharp 45-degree specular bevel border.
        val stroke = strokeWidth.coerceIn(1f, 2.2f)
        val half = stroke * 0.5f
        borderRect.set(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half)
        buildChamferPath(borderPath, borderRect, (chamfer - half).coerceAtLeast(0f))
        strokePaint.strokeWidth = stroke
        val bottomRim = rimBottomColor ?: if (dark) GvTheme.current.darkRim else GvTheme.current.lightRim
        strokePaint.shader = LinearGradient(
            borderRect.left, borderRect.top, borderRect.right, borderRect.bottom,
            intArrayOf(
                if (dark) 0x70FFFFFF else 0x96FFFFFF.toInt(),
                if (dark) 0x18FFFFFF else 0x1A10281C,
                bottomRim
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(borderPath, strokePaint)
        strokePaint.shader = null
    }
}

internal class GlassChamferDrawable(
    private val dark: Boolean,
    private val chamferPx: Float,
    private val strokePx: Float,
    private val baseColor: Int? = null
) : Drawable() {
    private val rect = RectF()
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        if (baseColor != null) {
            GlassCanvas.buildChamferPath(path, rect, chamferPx)
            basePaint.color = baseColor
            canvas.drawPath(path, basePaint)
        }
        GlassCanvas.drawChamferedPanel(canvas, rect, dark, chamferPx, strokePx)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int =
        if (baseColor != null) PixelFormat.OPAQUE else PixelFormat.TRANSLUCENT
}

/**
 * Bottom navigation bar styled as a 45-degree chamfered glass strip with an
 * overflowing translucent glass slider pebble that glides smoothly across tabs.
 */
internal class GlassSliderTabBar(
    context: android.content.Context,
    private val labels: List<String>,
    initialIndex: Int,
    private val dark: Boolean,
    private val trackBaseColor: Int,
    private val textColor: Int,
    private val mutedTextColor: Int,
    private val accentColor: Int,
    private val rimColor: Int,
    private val onSelect: (Int) -> Unit
) : android.view.View(context) {
    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val trackPath = Path()
    private val trackRect = RectF()
    private val pebbleRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val regular = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    private val medium = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)

    private var selectedIndex = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    private var sliderPos = selectedIndex.toFloat()
    private var animator: android.animation.ValueAnimator? = null
    private var lastTouchX = 0f

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Navigation tabs"
        // Allow the glass slider pebble to visually overflow above and below the bar.
        setPadding(0, 0, 0, 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (60f * density).toInt()
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec))
    }

    fun selectTab(index: Int, notify: Boolean = true) {
        if (labels.isEmpty()) return
        val target = index.coerceIn(0, labels.lastIndex)
        if (target == selectedIndex && sliderPos == target.toFloat()) return
        selectedIndex = target
        animator?.cancel()
        val from = sliderPos
        animator = android.animation.ValueAnimator.ofFloat(from, target.toFloat()).apply {
            duration = 280L
            interpolator = android.view.animation.OvershootInterpolator(0.85f)
            addUpdateListener {
                sliderPos = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        if (notify) onSelect(target)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (labels.isEmpty() || width <= 0) return super.onTouchEvent(event)
        val padX = 10f * density
        val tabWidth = ((width - padX * 2f) / labels.size).coerceAtLeast(1f)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                animator?.cancel()
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                lastTouchX = event.x
                sliderPos = ((event.x - padX) / tabWidth - 0.5f).coerceIn(0f, labels.lastIndex.toFloat())
                invalidate()
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val idx = ((event.x - padX) / tabWidth).toInt().coerceIn(0, labels.lastIndex)
                val changed = idx != selectedIndex
                if (changed) {
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                }
                selectTab(idx, notify = changed)
                if (event.actionMasked == android.view.MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        val padX = 10f * density
        val overflowY = 7f * density // Pebble extends 7dp above and below the bar!
        val trackTop = overflowY
        val trackBottom = h - overflowY
        val trackChamfer = 14f * density
        val stroke = (1.15f * density).coerceIn(1f, 1.8f)

        // 1. Flat translucent chamfered bar track (no gradient).
        trackRect.set(padX, trackTop, w - padX, trackBottom)
        GlassCanvas.buildChamferPath(trackPath, trackRect, trackChamfer)
        fillPaint.color = (trackBaseColor and 0x00FFFFFF) or (if (dark) 0xE6000000.toInt() else 0xEC000000.toInt())
        canvas.drawPath(trackPath, fillPaint)
        rimPaint.shader = null
        rimPaint.strokeWidth = stroke
        rimPaint.color = rimColor
        canvas.drawPath(trackPath, rimPaint)

        val tabCount = labels.size
        val tabW = trackRect.width() / tabCount

        // 2. Inactive tab labels underneath the glass pebble.
        val baseSize = 11.5f * density
        val maxLabelW = (tabW - 6f * density).coerceAtLeast(16f)
        val centerY = trackRect.centerY()
        for (i in labels.indices) {
            val cx = trackRect.left + (i + 0.5f) * tabW
            val distance = kotlin.math.abs(sliderPos - i).coerceIn(0f, 1f)
            if (distance < 0.35f) continue
            textPaint.typeface = regular
            textPaint.textSize = baseSize
            val measured = textPaint.measureText(labels[i])
            if (measured > maxLabelW) textPaint.textSize = baseSize * maxLabelW / measured
            textPaint.color = mutedTextColor
            canvas.drawText(labels[i], cx, centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
        }

        // 3. Overflowing flat translucent glass slider pebble (zero gradient).
        val pebbleOverflowX = 3f * density
        val pLeft = trackRect.left + sliderPos * tabW - pebbleOverflowX
        val pRight = pLeft + tabW + pebbleOverflowX * 2f
        val pTop = 1.5f * density
        val pBottom = h - 1.5f * density
        pebbleRect.set(pLeft, pTop, pRight, pBottom)
        val pRadius = pebbleRect.height() * 0.5f

        shadowPaint.color = if (dark) 0x38000000 else 0x1E000000
        pebbleRect.offset(0f, 1.5f * density)
        canvas.drawRoundRect(pebbleRect, pRadius, pRadius, shadowPaint)
        pebbleRect.offset(0f, -1.5f * density)

        fillPaint.color = if (dark) 0x22FFFFFF else 0x52FFFFFF
        canvas.drawRoundRect(pebbleRect, pRadius, pRadius, fillPaint)

        val rimStroke = (1.3f * density).coerceIn(1.1f, 1.9f)
        val half = rimStroke * 0.5f
        val innerP = RectF(pebbleRect.left + half, pebbleRect.top + half, pebbleRect.right - half, pebbleRect.bottom - half)
        val innerR = (innerP.height() * 0.5f).coerceAtLeast(0f)
        rimPaint.shader = null
        rimPaint.strokeWidth = rimStroke
        rimPaint.color = (accentColor and 0x00FFFFFF) or (if (dark) 0x99000000.toInt() else 0x80000000.toInt())
        canvas.drawRoundRect(innerP, innerR, innerR, rimPaint)

        // 4. Magnified active tab label inside the overflowing glass pebble.
        val activeIdx = sliderPos.toInt().coerceIn(0, labels.lastIndex)
        val nextIdx = (activeIdx + 1).coerceIn(0, labels.lastIndex)
        val candidates = if (activeIdx == nextIdx) listOf(activeIdx) else listOf(activeIdx, nextIdx)
        for (i in candidates) {
            val proximity = (1f - kotlin.math.abs(sliderPos - i)).coerceIn(0f, 1f)
            if (proximity <= 0.35f) continue
            val cx = trackRect.left + (i + 0.5f) * tabW
            val mag = 1f + 0.10f * proximity
            textPaint.typeface = medium
            textPaint.textSize = baseSize * mag
            val measured = textPaint.measureText(labels[i])
            if (measured > maxLabelW * 1.06f) {
                textPaint.textSize = textPaint.textSize * (maxLabelW * 1.06f) / measured
            }
            textPaint.color = textColor
            canvas.drawText(labels[i], cx, centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint)
        }
    }
}
