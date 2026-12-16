package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * The drawing of every Thunder signal / Wi-Fi icon. Pure Canvas code, no resources: used by the Settings page and by
 * the drawable SystemUI shows in the status bar (hook/ThunderIconDrawable).
 *
 * Signal and Wi-Fi have their OWN style lists (same ids 0..COUNT-1, different looks):
 *
 *  id | Signal (cellular)        | Wi-Fi
 *  ---|--------------------------|---------------------------
 *  0  | Stock  (AOSP wedge)      | Stock  (AOSP fan)
 *  1  | iOS    (round bars)      | iOS    (filled segments)
 *  2  | One UI (square steps)    | Pixel  (filled wedge)
 *  3  | HyperOS (slim bars)      | One UI (thin arcs)
 *  4  | Dots   (rising dots)     | HyperOS (bold arcs)
 *  5  | Nothing (dot matrix)     | Nothing (dotted arcs)
 *
 * An icon always has 4 levels: [level] 0..4 (0 = no signal, 4 = full).
 */
object SignalArt {
    const val STOCK = 0
    const val COUNT = 6
    const val LEVELS = 4

    private val SIGNAL_NAMES = arrayOf("Stock", "iOS", "One UI", "HyperOS", "Dots", "Nothing")
    private val WIFI_NAMES = arrayOf("Stock", "iOS", "Pixel", "One UI", "HyperOS", "Nothing")

    fun name(style: Int, mobile: Boolean): String {
        val names = if (mobile) SIGNAL_NAMES else WIFI_NAMES
        return names.getOrElse(style) { "Stock" }
    }

    private val path = Path()
    private val rect = RectF()

    /**
     * Draws into the box (0,0)-(w,h). [color] is the lit colour; unused levels are the same colour at 32 % alpha when
     * [dimEmpty] is on, and not drawn at all when it is off.
     */
    fun draw(c: Canvas, style: Int, mobile: Boolean, level: Int, w: Float, h: Float, color: Int, dimEmpty: Boolean, p: Paint) {
        val lv = level.coerceIn(0, LEVELS)
        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.32f).toInt()) shl 24)
        p.isAntiAlias = true
        if (mobile) {
            when (style) {
                1 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.1825f, 0.36f, 0.45f)   // iOS
                2 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.1975f, 0.30f, 0.14f)   // One UI
                3 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.14f, 0.34f, 0.5f)      // HyperOS
                4 -> dots(c, lv, w, h, color, dim, dimEmpty, p)
                5 -> matrix(c, lv, w, h, color, dim, dimEmpty, p)                        // Nothing
                else -> wedge(c, lv, w, h, color, dim, dimEmpty, p)                      // Stock
            }
        } else {
            when (style) {
                1 -> segments(c, lv, w, h, color, dim, dimEmpty, p)                      // iOS
                2 -> pixelWedge(c, lv, w, h, color, dim, dimEmpty, p)                    // Pixel
                3 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.075f, 0.085f, 100f, 1f / 3f) // One UI
                4 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.15f, 0.14f, 90f, 0.42f)       // HyperOS
                5 -> dotArcs(c, lv, w, h, color, dim, dimEmpty, p)                       // Nothing
                else -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.13f, 0.10f, 90f, 1f / 3f)  // Stock
            }
        }
    }

    // ---- cellular --------------------------------------------------------------------------------------------------

    /** 4 rising bars. [bwF] bar width as a fraction of w, [minH] height of the first bar, [radF] corner radius / bar width. */
    private fun bars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint, bwF: Float, minH: Float, radF: Float) {
        p.style = Paint.Style.FILL
        val n = LEVELS
        val bw = w * bwF
        val gap = (w - bw * n) / (n - 1)
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val top = h - h * (minH + (1f - minH) * i / (n - 1))
            val x = i * (bw + gap)
            rect.set(x, top, x + bw, h)
            c.drawRoundRect(rect, bw * radF, bw * radF, p)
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

    /** Nothing style: column i is a stack of i+1 dots, a column lights up per level. */
    private fun matrix(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val n = LEVELS
        val r = minOf(w / (n * 2.4f), h / (n * 2.4f))
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = r + i * (w - 2 * r) / (n - 1)
            for (j in 0..i) {
                val y = h - r - j * (h - 2 * r) / (n - 1)
                c.drawCircle(x, y, r, p)
            }
        }
    }

    // ---- Wi-Fi -----------------------------------------------------------------------------------------------------

    /** Ring sector around (cx, cy) from [rIn] to [rOut]; rIn = 0 gives a pie slice. */
    private fun sector(cx: Float, cy: Float, rIn: Float, rOut: Float, start: Float, sweep: Float) {
        path.reset()
        rect.set(cx - rOut, cy - rOut, cx + rOut, cy + rOut)
        path.arcTo(rect, start, sweep)
        if (rIn <= 0f) {
            path.lineTo(cx, cy)
        } else {
            rect.set(cx - rIn, cy - rIn, cx + rIn, cy + rIn)
            path.arcTo(rect, start + sweep, -sweep, false)
        }
        path.close()
    }

    /** Round-stroked arcs. [ringStart] = radius of the first arc as a fraction of the biggest one (1/3 = evenly spaced). */
    private fun fan(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint, swF: Float, dotF: Float, span: Float, ringStart: Float) {
        val sw = h * swF
        val dot = h * dotF
        val cx = w / 2f
        val cy = h - dot
        val sinH = Math.sin(Math.toRadians(span / 2.0)).toFloat()
        val maxR = minOf(cy - sw / 2f, (w / 2f - sw / 2f) / sinH)
        val start = 270f - span / 2f
        // dot = level 1, arcs = levels 2..4
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, cy, dot, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        val r1 = maxR * ringStart
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = r1 + (maxR - r1) * (k - 1) / 2f
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, start, span, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** iOS style: a small slice and three filled bands, with gaps in between. */
    private fun segments(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val s = h * 0.07f
        val span = 90f
        val cx = w / 2f
        val cy = h - s / 2f
        val sinH = Math.sin(Math.toRadians(span / 2.0)).toFloat()
        val r = minOf(cy, (w / 2f - s / 2f) / sinH)
        val a0 = 0.27f * r
        val g = 0.075f * r
        val bw = (r - a0 - 3 * g) / 3f
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeWidth = s
        p.strokeJoin = Paint.Join.ROUND
        for (k in 0..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val rIn = if (k == 0) 0f else a0 + k * g + (k - 1) * bw
            val rOut = if (k == 0) a0 else a0 + k * g + k * bw
            sector(cx, cy, if (rIn > 0f) rIn + s / 2f else 0f, maxOf(rOut - s / 2f, 0.5f), 270f - span / 2f, span)
            c.drawPath(path, p)
        }
        p.strokeJoin = Paint.Join.MITER
    }

    /** Pixel style: one filled fan, the lit part grows with the level. */
    private fun pixelWedge(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val s = h * 0.08f
        val span = 100f
        val cx = w / 2f
        val cy = h - s / 2f
        val sinH = Math.sin(Math.toRadians(span / 2.0)).toFloat()
        val r = minOf(cy, (w / 2f - s / 2f) / sinH)
        val start = 270f - span / 2f
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeWidth = s
        p.strokeJoin = Paint.Join.ROUND
        if (dimEmpty) {
            p.color = off
            sector(cx, cy, 0f, r - s / 2f, start, span)
            c.drawPath(path, p)
        }
        if (lv > 0) {
            p.color = on
            sector(cx, cy, 0f, maxOf(r * lv / LEVELS - s / 2f, 0.5f), start, span)
            c.drawPath(path, p)
        }
        p.strokeJoin = Paint.Join.MITER
    }

    /** Nothing style: a centre dot and three arcs made of dots (3, 4 and 5 dots). */
    private fun dotArcs(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val span = 90f
        val dr = h * 0.075f
        val cx = w / 2f
        val cy = h - dr
        val sinH = Math.sin(Math.toRadians(span / 2.0)).toFloat()
        val maxR = minOf(cy - dr, (w / 2f - dr) / sinH)
        val start = 270f - span / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, cy, dr * 1.15f, p)
        }
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = maxR * k / 3f
            val n = k + 2
            for (j in 0 until n) {
                val a = Math.toRadians((start + span * j / (n - 1)).toDouble())
                c.drawCircle(cx + r * Math.cos(a).toFloat(), cy + r * Math.sin(a).toFloat(), dr, p)
            }
        }
    }
}
