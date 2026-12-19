package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import java.util.Locale

/**
 * Live network speed in the status bar, drawn the OEM way: small, tabular, aligned. Used by the page preview
 * ([SpeedPreviewView]) and by SystemUI (`hook/NetSpeedView`), so both always look the same.
 *
 *  - [NUMBER]: one big number over a small unit (HyperOS / ColorOS look), download + upload together.
 *  - [UPDOWN]: two rows, upload on top, download below, each with its own chevron (lit while that way moves data).
 *  - [LINE]: one row, download only.
 * The arrows are the same chevrons as the data arrows on the signal icon (OemArt), one scale for both sides.
 */
internal object NetSpeedArt {
    const val NUMBER = 0
    const val UPDOWN = 1
    const val LINE = 2
    const val count = 3
    val names = listOf("Number", "Up / down", "One line")

    private val MED: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val path = Path()

    private const val NUM = 11.5f   // dp
    private const val UNIT = 7.2f

    /** Number and unit of a speed in bytes per second: KB/s up to 999, then MB/s, then GB/s. */
    fun fmt(bps: Long): Pair<String, String> {
        val kb = bps / 1024.0
        return when {
            kb < 1 -> "0" to "KB/s"
            kb < 10 -> String.format(Locale.US, "%.1f", kb) to "KB/s"
            kb < 1000 -> kb.toInt().toString() to "KB/s"
            kb < 10 * 1024 -> String.format(Locale.US, "%.1f", kb / 1024) to "MB/s"
            kb < 1000 * 1024 -> (kb / 1024).toInt().toString() to "MB/s"
            else -> String.format(Locale.US, "%.1f", kb / 1024 / 1024) to "GB/s"
        }
    }

    private fun cap(ts: Float) = ts * 0.72f
    private fun alpha(color: Int, a: Float) = (color and 0x00FFFFFF) or ((Color.alpha(color) * a).toInt() shl 24)

    /** Fixed width per style (the widest text it can show), so the icons next to it never jump. */
    fun width(style: Int, d: Float, p: Paint): Float {
        p.style = Paint.Style.FILL
        return when (style) {
            NUMBER -> {
                p.typeface = BOLD; p.textSize = NUM * d
                val a = p.measureText("99.9")
                p.typeface = MED; p.textSize = UNIT * d
                maxOf(a, p.measureText("MB/s")) + 2 * d
            }
            UPDOWN -> { p.typeface = MED; p.textSize = 8.5f * d; p.measureText("888 KB/s") + 7f * d }
            else -> { p.typeface = MED; p.textSize = 10f * d; p.measureText("888 KB/s") + 8f * d }
        }
    }

    /** [down] / [up] in bytes per second, [color] opaque (the caller applies the bar tint alpha). */
    fun draw(c: Canvas, style: Int, down: Long, up: Long, w: Float, h: Float, d: Float, color: Int, p: Paint) {
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        when (style) {
            NUMBER -> {
                val (n, u) = fmt(down + up)
                val ns = NUM * d
                val us = UNIT * d
                val gap = 1.6f * d
                val top = (h - (cap(ns) + gap + cap(us))) / 2f
                p.textAlign = Paint.Align.CENTER
                p.typeface = BOLD; p.textSize = ns; p.color = color
                c.drawText(n, w / 2f, top + cap(ns), p)
                p.typeface = MED; p.textSize = us; p.color = alpha(color, 0.65f)
                c.drawText(u, w / 2f, top + cap(ns) + gap + cap(us), p)
            }
            UPDOWN -> {
                val ts = 8.5f * d
                val gap = 2.4f * d
                val top = (h - (cap(ts) * 2 + gap)) / 2f
                row(c, true, up, top + cap(ts), ts, w, color, p)
                row(c, false, down, top + cap(ts) * 2 + gap, ts, w, color, p)
            }
            else -> {
                val ts = 10f * d
                row(c, false, down, (h + cap(ts)) / 2f, ts, w, color, p)
            }
        }
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.LEFT
    }

    private fun row(c: Canvas, isUp: Boolean, bps: Long, base: Float, ts: Float, w: Float, color: Int, p: Paint) {
        val (n, u) = fmt(bps)
        p.style = Paint.Style.FILL
        p.typeface = MED; p.textSize = ts; p.textAlign = Paint.Align.RIGHT; p.color = color
        c.drawText("$n $u", w, base, p)
        // chevron: arms 1.155 wide, 1.25 high, stroke 1.0 (the reference vector), one scale
        val s = ts * 0.19f
        val cx = s * 2.2f
        val cy = base - cap(ts) / 2f
        val hw = 1.155f * s
        val a = 0.625f * s * (if (isUp) 1f else -1f)
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = s
        p.color = if (bps > 0) color else alpha(color, 0.30f)
        path.reset()
        path.moveTo(cx - hw, cy + a); path.lineTo(cx, cy - a); path.lineTo(cx + hw, cy + a)
        c.drawPath(path, p)
    }
}

/** The page preview of the speed (demo values: 1.2 MB/s down, 48 KB/s up). */
internal class SpeedPreviewView(ctx: Context) : View(ctx) {
    private val paint = Paint()
    var style = NetSpeedArt.NUMBER
        set(v) { field = v; requestLayout(); invalidate() }
    var color = Color.WHITE
        set(v) { field = v; invalidate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension(NetSpeedArt.width(style, d, paint).toInt() + 1, resolveSize((26 * d).toInt(), hSpec))
    }

    override fun onDraw(c: Canvas) {
        NetSpeedArt.draw(c, style, 1258291L, 49152L, width.toFloat(), height.toFloat(), resources.displayMetrics.density, color, paint)
    }
}
