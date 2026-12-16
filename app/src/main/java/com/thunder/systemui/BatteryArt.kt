package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Drawing of the Thunder battery styles, used by the page and by SystemUI (hook/BatteryIconView).
 * Ids are stored in Settings.System and are append-only; 0 = the ROM's own battery.
 */
object BatteryArt {
    const val STOCK = 0
    const val THUNDER = 1 // default
    const val HEIGHT = 16f // dp, the whole box; only the upright battery uses all of it
    @Volatile var custom = BatteryCustom()
    private val scale get() = custom.size / 100f
    val height get() = HEIGHT * scale
    private const val BODY = 13f

    private val NAMES = arrayOf("Stock", "Thunder", "iOS", "One UI", "Ring", "Vertical", "HyperOS", "Text", "Dots", "Blocks", "Classic", "Glow Pill", "Squircle", "Hexagon", "Underline", "Segments", "Slant", "Gauge", "Stairs", "Tag", "Liquid", "Orb", "Dot Ring", "Strike", "Bracket")
    val count get() = NAMES.size
    fun name(style: Int): String = NAMES.getOrElse(style) { "Stock" }

    private const val YELLOW = 0xFFFFC400.toInt()

    private val path = Path()
    private val rect = RectF()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    /** Styles with a body that can hold the number; only these show the "Percentage inside" switch. */
    fun canPin(style: Int) = style == 0 || style == 2 || style == 3 || style == 5 || style == 6 ||
        style in 10..13 || style == 16 || style == 19 || style == 20

    private fun outside(style: Int, percent: Boolean, pin: Boolean) = percent &&
        (style == 8 || style == 9 || style == 15 || style == 18 || style == 23 || (!pin && canPin(style)))

    private fun bodyWidth(style: Int, percent: Boolean, pin: Boolean): Float = when (style) {
        1 -> if (percent) 28f else 8.5f
        4, 17, 21, 22 -> BODY
        23 -> 22f
        24 -> 20f
        5 -> if (percent && pin) 10.5f else 9f
        7 -> 29f
        8 -> 22f
        9, 15 -> 20f
        12, 14 -> 18f
        13 -> 20f
        18 -> 16f
        11 -> 26f
        10 -> 23.8f
        else -> 24f
    }

    private fun badge(style: Int, charging: Boolean, fast: Boolean): Float = when {
        !charging -> 0f
        style == THUNDER -> if (fast) 6f else 0f
        fast -> 10f
        else -> 7f
    }

    /** Width in dp the icon needs. */
    fun width(style: Int, charging: Boolean, percent: Boolean, pin: Boolean = true, fast: Boolean = false): Float = baseWidth(style, charging, percent, pin, fast) * scale

    private fun baseWidth(style: Int, charging: Boolean, percent: Boolean, pin: Boolean, fast: Boolean): Float =
        (if (outside(style, percent, pin)) 19f else 0f) + bodyWidth(style, percent, pin) + badge(style, charging, fast)

    /** Draws into (0,0)-(width(..) * d, HEIGHT * d); [d] = pixels per dp, [level] 0..100. */
    fun draw(c: Canvas, style: Int, level: Int, charging: Boolean, saver: Boolean, percent: Boolean, dp: Float, color: Int, p: Paint, pin: Boolean = true, fast: Boolean = false) {
        val lv = level.coerceIn(0, 100)
        val cu = custom
        val d = dp * cu.size / 100f
        fun or(v: Int, def: Int) = if (v != 0) v else def
        val ink = or(cu.text, color)
        val h = (if (style == 5) HEIGHT else BODY) * d
        val f = lv / 100f
        val darkIcons = !light(color) // dark icons: the bar behind them is bright
        val accent = when {
            charging -> or(cu.charge, if (darkIcons) 0xFF1FA85A.toInt() else 0xFF3DDC84.toInt())
            saver -> or(cu.saver, YELLOW)
            lv <= cu.lowAt -> or(cu.low, if (darkIcons) 0xFFE53935.toInt() else 0xFFFF5252.toInt())
            else -> or(cu.fill, color)
        }
        val colored = accent != color
        val dim = or(cu.empty, (color and 0x00FFFFFF) or (if (darkIcons) 0x45000000 else 0x4D000000))
        p.reset()
        p.isAntiAlias = true
        p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        // nothing is ever painted outside the width and height that were measured
        c.save()
        c.clipRect(0f, 0f, baseWidth(style, charging, percent, pin, fast) * d, HEIGHT * d)
        c.translate(0f, (HEIGHT * d - h) / 2f)
        var x = 0f
        val out = outside(style, percent, pin)
        if (out) {
            text(c, lv.toString(), 17f * d, h / 2f, BODY * d * 0.8f, ink, Paint.Align.RIGHT, p, 17f * d)
            x = 19f * d
        }
        val inNum = percent && !out
        val w = bodyWidth(style, percent, pin) * d
        c.save()
        c.translate(x, 0f)
        when (style) {
            1 -> {
                bolt(0f, 0f, 8.5f * d, h)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, h - h * f, w, h)
                fill(c, accent, p)
                c.restore()
                if (percent) text(c, lv.toString(), 9.8f * d, h / 2f, h * 0.8f, ink, Paint.Align.LEFT, p, w - 9.8f * d)
            }
            4, 17 -> { // ring, or an open gauge
                val sw = h * 0.14f
                val start = if (style == 4) -90f else 135f
                val sweep = if (style == 4) 360f else 270f
                rect.set(sw / 2f, sw / 2f, h - sw / 2f, h - sw / 2f)
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.strokeCap = Paint.Cap.ROUND
                p.color = dim
                c.drawArc(rect, start, sweep, false, p)
                p.color = accent
                c.drawArc(rect, start, sweep * f, false, p)
                p.style = Paint.Style.FILL
                if (percent) text(c, lv.toString(), h / 2f, h / 2f, h * 0.5f, ink, Paint.Align.CENTER, p, h * 0.64f)
            }
            5 -> if (inNum) {
                val top = 2f * d
                p.color = dim
                rect.set(w * 0.28f, 0f, w * 0.72f, top + d)
                c.drawRoundRect(rect, d * 0.7f, d * 0.7f, p)
                val fillTop = h - (h - top) * f
                val layer = c.saveLayer(0f, top, w, h, null)
                rect.set(0f, top, w, h)
                p.color = dim
                c.drawRoundRect(rect, 2.6f * d, 2.6f * d, p)
                c.save()
                c.clipRect(0f, fillTop, w, h)
                p.color = accent
                c.drawRoundRect(rect, 2.6f * d, 2.6f * d, p)
                c.restore()
                number(c, lv, w / 2f, (top + h) / 2f, 8.6f * d, w - 1.6f * d, 0f, fillTop, w, h, colored, ink, p)
                c.restoreToCount(layer)
            } else { // upright battery: cap on top, outline, fill from the bottom
                p.color = dim
                rect.set(w * 0.3f, 0f, w * 0.7f, h * 0.16f)
                c.drawRoundRect(rect, d * 0.6f, d * 0.6f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = d
                rect.set(d / 2f, h * 0.12f + d / 2f, w - d / 2f, h - d / 2f)
                c.drawRoundRect(rect, 2f * d, 2f * d, p)
                p.style = Paint.Style.FILL
                p.color = accent
                val bottom = h - 1.7f * d
                val top = h * 0.12f + 1.7f * d
                rect.set(1.7f * d, bottom - (bottom - top) * f, w - 1.7f * d, bottom)
                c.drawRoundRect(rect, d * 0.7f, d * 0.7f, p)
            }
            6 -> if (inNum) pill(c, lv, f, w - 3f * d, h * 0.22f, h, dim, accent, colored, ink, true, p).also { cap(c, w - 3f * d, d, h, dim, p) }
            else {
                val body = w - 3f * d
                p.style = Paint.Style.STROKE
                p.strokeWidth = d
                p.color = dim
                rect.set(d / 2f, d / 2f, body - d / 2f, h - d / 2f)
                c.drawRoundRect(rect, h * 0.3f, h * 0.3f, p)
                p.style = Paint.Style.FILL
                rect.set(2f * d, 2f * d, 2f * d + (body - 4f * d) * f, h - 2f * d)
                p.color = accent
                c.drawRoundRect(rect, h * 0.15f, h * 0.15f, p)
                cap(c, body, d, h, dim, p)
            }
            7 -> text(c, "$lv%", w / 2f, h / 2f, h * 0.85f, accent, Paint.Align.CENTER, p, w)
            8 -> for (i in 0 until 5) {
                p.color = if (lv > i * 20) accent else dim
                c.drawCircle(2f * d + i * 4.5f * d, h / 2f, 1.9f * d, p)
            }
            9 -> for (i in 0 until 5) {
                p.color = if (lv > i * 20) accent else dim
                rect.set(i * 4.1f * d, h * 0.14f, i * 4.1f * d + 3.2f * d, h * 0.86f)
                c.drawRoundRect(rect, d, d, p)
            }
            11 -> pill(c, lv, f, w, h / 2f, h, dim, accent, colored, ink, inNum, p)
            12, 13, 16, 19 -> {
                shape(style, w, h)
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, 0f, w * f, h)
                fill(c, accent, p)
                c.restore()
                if (inNum) number(c, lv, w / 2f, h / 2f, h * 0.86f, w * 0.7f, 0f, 0f, w * f, h, colored, ink, p)
                c.restoreToCount(layer)
            }
            20 -> { // capsule with a wavy liquid surface
                rect.set(0f, 0f, w, h)
                path.reset()
                path.addRoundRect(rect, h * 0.32f, h * 0.32f, Path.Direction.CW)
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.clipPath(path)
                val e = w * f
                val a = if (lv == 100) 0f else 1.6f * d
                path.reset()
                path.moveTo(0f, 0f)
                path.lineTo(e, 0f)
                path.quadTo(e + a, h * 0.25f, e, h * 0.5f)
                path.quadTo(e - a, h * 0.75f, e, h)
                path.lineTo(0f, h)
                path.close()
                fill(c, accent, p)
                if (inNum) number(c, lv, w / 2f, h / 2f, h * 0.86f, w * 0.7f, 0f, 0f, e, h, colored, ink, p)
                c.restoreToCount(layer)
            }
            21 -> { // disc filling from the bottom
                val layer = c.saveLayer(0f, 0f, w, h, null)
                p.color = dim
                c.drawCircle(w / 2f, h / 2f, h / 2f, p)
                val t = h - h * f
                c.save()
                c.clipRect(0f, t, w, h)
                p.color = accent
                c.drawCircle(w / 2f, h / 2f, h / 2f, p)
                c.restore()
                if (percent) number(c, lv, w / 2f, h / 2f, h * 0.58f, w * 0.78f, 0f, t, w, h, colored, ink, p)
                c.restoreToCount(layer)
            }
            22 -> { // twelve dots around the number
                for (i in 0 until 12) {
                    val a = Math.toRadians(i * 30.0 - 90.0)
                    p.color = if (lv > i * 100 / 12) accent else dim
                    c.drawCircle(w / 2f + (w / 2f - d) * Math.cos(a).toFloat(), h / 2f + (h / 2f - d) * Math.sin(a).toFloat(), d * 0.95f, p)
                }
                if (percent) text(c, lv.toString(), w / 2f, h / 2f, h * 0.44f, ink, Paint.Align.CENTER, p, w * 0.6f)
            }
            23 -> for (i in 0 until 5) { // five slanted strokes
                val l = i * 4.4f * d
                path.reset()
                path.moveTo(l + 2f * d, h * 0.08f)
                path.lineTo(l + 4.4f * d, h * 0.08f)
                path.lineTo(l + 2.4f * d, h * 0.92f)
                path.lineTo(l, h * 0.92f)
                path.close()
                fill(c, if (lv > i * 20) accent else dim, p)
            }
            24 -> { // number between brackets that fill from the bottom
                fun brackets(paintColor: Int) {
                    p.color = paintColor
                    for (l in floatArrayOf(0f, w - 1.6f * d)) c.drawRect(l, 0f, l + 1.6f * d, h, p)
                    for (l in floatArrayOf(0f, w - 4f * d)) {
                        c.drawRect(l, 0f, l + 4f * d, 1.4f * d, p)
                        c.drawRect(l, h - 1.4f * d, l + 4f * d, h, p)
                    }
                }
                brackets(dim)
                c.save()
                c.clipRect(0f, h - h * f, w, h)
                brackets(accent)
                c.restore()
                if (percent) text(c, lv.toString(), w / 2f, h / 2f, h * 0.72f, ink, Paint.Align.CENTER, p, w - 6f * d)
            }
            14 -> {
                if (percent) text(c, lv.toString(), w / 2f, h * 0.37f, h * 0.76f, ink, Paint.Align.CENTER, p, w)
                p.color = dim
                rect.set(0f, h * 0.8f, w, h)
                c.drawRoundRect(rect, d, d, p)
                p.color = accent
                rect.set(0f, h * 0.8f, w * f, h)
                c.drawRoundRect(rect, d, d, p)
            }
            15 -> for (i in 0 until 4) { // one capsule cut in four
                p.color = if (lv > i * 25) accent else dim
                c.save()
                c.clipRect(i * 5.1f * d, 0f, i * 5.1f * d + 4.4f * d, h)
                rect.set(0f, h * 0.18f, w, h * 0.82f)
                c.drawRoundRect(rect, h, h, p)
                c.restore()
            }
            18 -> for (i in 0 until 4) { // stairs
                p.color = if (lv > i * 25) accent else dim
                rect.set(i * 4.2f * d, h * (0.6f - 0.2f * i), i * 4.2f * d + 3f * d, h)
                c.drawRoundRect(rect, d, d, p)
            }
            else -> { // Stock preview, iOS, One UI, Classic
                val body = if (style == 3) w else w - (if (style == 10) h / 6f else 3f * d)
                val r = when (style) { 3 -> h / 2f; 10 -> h * 0.4f; else -> h * 0.3f }
                pill(c, lv, f, body, r, h, dim, accent, colored, ink, inNum, p)
                if (style == 10) {
                    p.color = dim
                    rect.set(body + h * 0.056f, h * 0.292f, w, h * 0.708f)
                    c.drawRoundRect(rect, h, h, p)
                } else if (style != 3) cap(c, body, d, h, dim, p)
            }
        }
        c.restore()
        if (charging && (style != THUNDER || fast)) {
            val bx = x + w + 1.2f * d
            if (fast && style != THUNDER) { // two bolts = fast charging
                bolt(bx, h * 0.12f, 5f * d, h * 0.76f)
                fill(c, or(cu.charge, color), p)
                bolt(bx + 3.4f * d, h * 0.12f, 5f * d, h * 0.76f)
                fill(c, or(cu.charge, color), p)
            } else {
                bolt(bx, h * 0.12f, (if (fast) 4.6f else 5.4f) * d, h * 0.76f)
                fill(c, or(cu.charge, color), p)
            }
        }
        c.restore()
    }

    /** Rounded body filled up to the level, with the number inside when [num]. */
    private fun pill(c: Canvas, lv: Int, f: Float, body: Float, r: Float, h: Float, dim: Int, accent: Int, colored: Boolean, color: Int, num: Boolean, p: Paint) {
        val layer = c.saveLayer(0f, 0f, body, h, null)
        rect.set(0f, 0f, body, h)
        p.color = dim
        c.drawRoundRect(rect, r, r, p)
        c.save()
        c.clipRect(0f, 0f, body * f, h)
        p.color = accent
        c.drawRoundRect(rect, r, r, p)
        c.restore()
        if (num) number(c, lv, body / 2f, h / 2f, h * 0.86f, body * 0.84f, 0f, 0f, body * f, h, colored, color, p)
        c.restoreToCount(layer)
    }

    /**
     * The number stays readable at every level: in the text colour over the empty part, and over the
     * fill (the given rectangle) white on a coloured fill or cut out of a plain one.
     */
    private fun number(c: Canvas, lv: Int, cx: Float, cy: Float, size: Float, maxW: Float,
                       l: Float, t: Float, r: Float, b: Float, colored: Boolean, color: Int, p: Paint) {
        val fill = p.color
        c.save()
        c.clipOutRect(l, t, r, b)
        text(c, lv.toString(), cx, cy, size, color, Paint.Align.CENTER, p, maxW)
        c.restore()
        c.save()
        c.clipRect(l, t, r, b)
        if (!colored) p.xfermode = clear
        val onFill = if (light(fill)) 0xFF000000.toInt() else -1
        text(c, lv.toString(), cx, cy, size, onFill, Paint.Align.CENTER, p, maxW)
        p.xfermode = null
        c.restore()
    }

    private fun light(c: Int) = (c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114 > 128000

    private fun shape(style: Int, w: Float, h: Float) {
        path.reset()
        val k = h * 0.35f
        when (style) {
            12 -> { rect.set(0f, 0f, w, h); path.addRoundRect(rect, h * 0.38f, h * 0.38f, Path.Direction.CW); return }
            13 -> { path.moveTo(0f, h / 2f); path.lineTo(k, 0f); path.lineTo(w - k, 0f); path.lineTo(w, h / 2f); path.lineTo(w - k, h); path.lineTo(k, h) }
            16 -> { path.moveTo(k, 0f); path.lineTo(w, 0f); path.lineTo(w - k, h); path.lineTo(0f, h) }
            else -> { path.moveTo(0f, 0f); path.lineTo(w - h / 2f, 0f); path.lineTo(w, h / 2f); path.lineTo(w - h / 2f, h); path.lineTo(0f, h) }
        }
        path.close()
    }

    private fun cap(c: Canvas, body: Float, d: Float, h: Float, color: Int, p: Paint) {
        p.color = color
        rect.set(body + d, h * 0.32f, body + 3f * d, h * 0.68f)
        c.drawRoundRect(rect, d, d, p)
    }

    private fun fill(c: Canvas, color: Int, p: Paint) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawPath(path, p)
    }

    private fun text(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, align: Paint.Align, p: Paint, maxW: Float) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.textAlign = align
        val need = p.measureText(s)
        if (need > maxW) p.textSize = size * maxW / need
        c.drawText(s, x, cy - (p.ascent() + p.descent()) / 2f, p)
    }

    private fun bolt(x: Float, y: Float, w: Float, h: Float) {
        path.reset()
        path.moveTo(x + w * 0.58f, y)
        path.lineTo(x, y + h * 0.58f)
        path.lineTo(x + w * 0.42f, y + h * 0.58f)
        path.lineTo(x + w * 0.30f, y + h)
        path.lineTo(x + w, y + h * 0.38f)
        path.lineTo(x + w * 0.55f, y + h * 0.38f)
        path.lineTo(x + w * 0.80f, y)
        path.close()
    }
}
