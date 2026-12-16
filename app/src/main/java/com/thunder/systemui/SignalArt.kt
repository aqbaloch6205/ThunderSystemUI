package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The drawing of every Thunder signal / Wi-Fi icon. Pure Canvas code, no resources: used by the Settings page and by
 * the drawable SystemUI shows in the status bar (hook/ThunderIconDrawable).
 *
 * An icon always has 4 levels: [level] 0..4 (0 = no signal, 4 = full).
 */
object SignalArt {
    const val STOCK = 0
    const val BARS = 1
    const val WEDGE = 2
    const val FAN = 3
    const val DOTS = 4
    const val COUNT = 5
    const val LEVELS = 4

    /** "Stock" is drawn like AOSP does: a wedge for cellular, a fan for Wi-Fi. */
    fun resolve(style: Int, mobile: Boolean): Int = if (style == STOCK) (if (mobile) WEDGE else FAN) else style

    fun name(style: Int): String = when (style) {
        STOCK -> "Stock"
        BARS -> "Bars"
        WEDGE -> "Wedge"
        FAN -> "Fan"
        DOTS -> "Dots"
        else -> "Stock"
    }

    private val path = Path()
    private val rect = RectF()

    /**
     * Draws into the box (0,0)-(w,h). [color] is the lit colour; unused levels are the same colour at 32 % alpha when
     * [dimEmpty] is on, and not drawn at all when it is off.
     */
    fun draw(c: Canvas, style: Int, mobile: Boolean, level: Int, w: Float, h: Float, color: Int, dimEmpty: Boolean, p: Paint) {
        val s = resolve(style, mobile)
        val lv = level.coerceIn(0, LEVELS)
        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.32f).toInt()) shl 24)
        p.isAntiAlias = true
        when (s) {
            BARS -> bars(c, lv, w, h, color, dim, dimEmpty, p)
            WEDGE -> wedge(c, lv, w, h, color, dim, dimEmpty, p)
            FAN -> fan(c, lv, w, h, color, dim, dimEmpty, p)
            DOTS -> dots(c, lv, w, h, color, dim, dimEmpty, p)
        }
    }

    private fun bars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val n = LEVELS
        val gap = w * 0.09f
        val bw = (w - gap * (n - 1)) / n
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val top = h - h * (0.36f + 0.64f * i / (n - 1))
            val x = i * (bw + gap)
            rect.set(x, top, x + bw, h)
            c.drawRoundRect(rect, bw * 0.45f, bw * 0.45f, p)
        }
    }

    private fun wedge(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.16f
        val i = sw / 2f
        path.reset()
        path.moveTo(i, h - i)
        path.lineTo(w - i, h - i)
        path.lineTo(w - i, i)
        path.close()
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeWidth = sw
        p.strokeJoin = Paint.Join.ROUND
        if (dimEmpty) {
            p.color = off
            c.drawPath(path, p)
        }
        if (lv > 0) {
            c.save()
            c.clipRect(0f, 0f, w * lv / LEVELS, h)
            p.color = on
            c.drawPath(path, p)
            c.restore()
        }
        p.strokeJoin = Paint.Join.MITER
    }

    private fun fan(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.13f
        val dot = h * 0.1f
        val cx = w / 2f
        val cy = h - dot
        val maxR = cy - sw / 2f
        // dot = level 1, arcs = levels 2..4
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, cy, dot, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = maxR * k / 3f
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, 225f, 90f, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    private fun dots(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val n = LEVELS
        val r = minOf(w / (n * 2.3f), h * 0.2f)
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = r + i * (w - 2 * r) / (n - 1)
            val y = h - r - (h - 2 * r) * 0.72f * i / (n - 1)
            c.drawCircle(x, y, r, p)
        }
    }
}
