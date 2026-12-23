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
    val heroLightTint: Int
)

internal object GvTheme {
    val presets = listOf(
        HudPalette(
            "Sage",
            0xFF13221A.toInt(), 0xFF0D1712.toInt(), 0xFF7DC99F.toInt(), 0x3E8AD9B0,
            0xFFDCEDE3.toInt(), 0xFFC7DED1.toInt(), 0xFF2E7D5B.toInt(), 0x342E7D5B,
            0xFF183124.toInt(), 0xFFD4E8DC.toInt()
        ),
        HudPalette(
            "Ocean",
            0xFF11202A.toInt(), 0xFF0C151C.toInt(), 0xFF76C7E4.toInt(), 0x4276C7E4,
            0xFFD9EBF2.toInt(), 0xFFC3DCE6.toInt(), 0xFF2B6F8A.toInt(), 0x382B6F8A,
            0xFF172D3B.toInt(), 0xFFD1E7F0.toInt()
        ),
        HudPalette(
            "Amber",
            0xFF261C10.toInt(), 0xFF1A130B.toInt(), 0xFFF0B954.toInt(), 0x44F0B954,
            0xFFF6EBD5.toInt(), 0xFFE9D8B8.toInt(), 0xFF9E6B14.toInt(), 0x389E6B14,
            0xFF332615.toInt(), 0xFFF3E4C6.toInt()
        ),
        HudPalette(
            "Crimson",
            0xFF261314.toInt(), 0xFF180C0D.toInt(), 0xFFF08A80.toInt(), 0x44F08A80,
            0xFFF4DEDE.toInt(), 0xFFE7C7C7.toInt(), 0xFFA23E3E.toInt(), 0x38A23E3E,
            0xFF33191B.toInt(), 0xFFF1D4D4.toInt()
        ),
        HudPalette(
            "Graphite",
            0xFF1C201E.toInt(), 0xFF121514.toInt(), 0xFFC4D0C9.toInt(), 0x40C4D0C9,
            0xFFE7ECE9.toInt(), 0xFFD5DDD8.toInt(), 0xFF47524C.toInt(), 0x3647524C,
            0xFF252A28.toInt(), 0xFFDFE6E2.toInt()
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
