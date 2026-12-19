package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import java.util.Locale

/**
 * Live network speed in the status bar, the OEM way: one number over a small unit ("0.00" over "KB/S"), no arrows,
 * download + upload together. Used by the page preview ([SpeedPreviewView]) and by the signal icon in SystemUI (`OemSignalDrawable`),
 * so both always look the same.
 */
internal object NetSpeedArt {
    private val MED: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)

    private const val NUM = 10.5f   // dp
    private const val UNIT = 6.8f

    private fun num(v: Double) = when {
        v < 10 -> String.format(Locale.US, "%.2f", v)
        v < 100 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.0f", v)
    }

    /** Number and unit of a speed in bytes per second: KB/S up to 999, then MB/S, then GB/S. At most 4 characters. */
    fun fmt(bps: Long): Pair<String, String> {
        val kb = bps / 1024.0
        return when {
            kb < 999.5 -> num(kb) to "KB/S"
            kb / 1024 < 999.5 -> num(kb / 1024) to "MB/S"
            else -> num(kb / 1024 / 1024) to "GB/S"
        }
    }

    private fun cap(ts: Float) = ts * 0.72f
    private fun alpha(color: Int, a: Float) = (color and 0x00FFFFFF) or ((Color.alpha(color) * a).toInt() shl 24)

    /** Fixed width (the widest text), so the icons next to it never jump. */
    fun width(d: Float, p: Paint): Float {
        p.style = Paint.Style.FILL
        p.typeface = BOLD; p.textSize = NUM * d
        val a = p.measureText("0.00")
        p.typeface = MED; p.textSize = UNIT * d
        return maxOf(a, p.measureText("MB/S")) // no side padding: the gap to the network type is set by the caller
    }

    /** [down] / [up] in bytes per second, [color] opaque (the caller applies the bar tint alpha). */
    fun draw(c: Canvas, down: Long, up: Long, w: Float, h: Float, d: Float, color: Int, p: Paint) {
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        val (n, u) = fmt(down + up)
        val ns = NUM * d
        val us = UNIT * d
        val gap = 1.2f * d
        val top = (h - (cap(ns) + gap + cap(us))) / 2f
        p.textAlign = Paint.Align.CENTER
        p.typeface = BOLD; p.textSize = ns; p.color = color
        c.drawText(n, w / 2f, top + cap(ns), p)
        p.typeface = MED; p.textSize = us; p.color = alpha(color, 0.8f)
        c.drawText(u, w / 2f, top + cap(ns) + gap + cap(us), p)
        p.textAlign = Paint.Align.LEFT
    }
}

/** The page preview of the speed (demo value: 1.2 MB/S). */
internal class SpeedPreviewView(ctx: Context) : View(ctx) {
    private val paint = Paint()
    var color = Color.WHITE
        set(v) { field = v; invalidate() }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension(NetSpeedArt.width(d, paint).toInt() + 1, resolveSize((26 * d).toInt(), hSpec))
    }

    override fun onDraw(c: Canvas) {
        NetSpeedArt.draw(c, 1258291L, 0L, width.toFloat(), height.toFloat(), resources.displayMetrics.density, color, paint)
    }
}
