package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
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

    private val NAMES = arrayOf("Stock", "Thunder", "iOS", "One UI", "Ring", "Vertical", "HyperOS", "Text", "Dots", "Blocks", "Classic", "Glow Pill", "Squircle", "Hexagon", "Underline", "Segments", "Slant", "Gauge", "Stairs", "Tag", "Liquid", "Orb", "Dot Ring", "Strike", "Bracket", "Glass", "Knob", "Ticks", "Drop", "Heart", "Star", "Eye", "Pac-Man")
    val count get() = NAMES.size
    fun name(style: Int): String = NAMES.getOrElse(style) { "Stock" }

    private const val YELLOW = 0xFFFFC400.toInt()

    private val path = Path()
    private val rect = RectF()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    /** Styles with a body that can hold the number; only these show the "Percentage inside" switch. */
    fun canPin(style: Int) = style == 0 || style == 2 || style == 3 || style == 6 ||
        style == 5 || style in 10..13 || style == 16 || style == 19 || style == 20 || style == 25 || style == 28 || style == 29

    private fun outside(style: Int, percent: Boolean, pin: Boolean) = percent &&
        (style == 8 || style == 9 || style == 15 || style == 18 || style == 23 || style == 26 || style == 27 || style == 30 || (!pin && canPin(style)))

    private fun bodyWidth(style: Int, percent: Boolean, pin: Boolean): Float = when (style) {
        1 -> if (percent) 28f else 8.5f
        4, 17, 21, 22 -> BODY
        23 -> 22f
        24 -> 20f
        25 -> 25f
        26, 27 -> 22f
        28 -> 12f
        29, 30 -> 14f
        31 -> 22f
        32 -> 28f
        5 -> if (percent && pin) 11f else 9f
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

    private fun badge(style: Int, charging: Boolean, fast: Boolean, inside: Boolean): Float = when {
        !charging || inside -> 0f
        style == THUNDER -> if (fast) 6f else 0f
        fast -> 10f
        else -> 7f
    }

    /** Width in dp the icon needs. */
    fun width(style: Int, charging: Boolean, percent: Boolean, pin: Boolean = true, fast: Boolean = false): Float = baseWidth(style, charging, percent, pin, fast) * scale

    private fun baseWidth(style: Int, charging: Boolean, percent: Boolean, pin: Boolean, fast: Boolean): Float =
        (if (outside(style, percent, pin)) 19f else 0f) + bodyWidth(style, percent, pin) + badge(style, charging, fast, style == 5 && !(percent && pin))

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
            5 -> { // the ColorOS vertical battery (8 x 16 shape), enlarged to fill the whole 16 dp box
                val top = 1.5f * d // cap on top, body below
                val bot = h - 0.3f * d
                path.reset()
                rect.set(0f, top, w, bot)
                val cr = minOf(w * 0.34f, 3.4f * d)
                path.addRoundRect(rect, cr, cr, Path.Direction.CW)
                rect.set(w * 0.3f, 0.2f * d, w * 0.7f, top + d)
                path.addRoundRect(rect, d, d, Path.Direction.CW)
                val fillTop = if (lv >= 100) 0.2f * d else bot - (bot - top) * f
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, fillTop, w, h)
                fill(c, accent, p)
                c.restore()
                p.color = accent
                if (inNum) number(c, lv, w / 2f, (top + bot) / 2f, w * 0.78f, w - 1.0f * d, 0f, fillTop, w, h, colored, ink, p)
                else if (charging) { // the bolt sits inside the body: white on a coloured fill, cut out of a plain one
                    osBolt(fast, d)
                    c.save()
                    c.translate(w / 2f - 4f * d, (top + bot) / 2f - 8.2f * d)
                    p.style = Paint.Style.FILL
                    if (colored) p.color = -1 else p.xfermode = clear
                    c.drawPath(path, p)
                    p.xfermode = null
                    c.restore()
                }
                c.restoreToCount(layer)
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
            7 -> text(c, "$lv%", w / 2f, h / 2f, h * 0.85f, if (charging) ink else accent, Paint.Align.CENTER, p, w)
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
            25 -> { // glass: gradient fill with a gloss on the upper half and a thin rim
                val body = w - 3f * d
                val r = h * 0.34f
                rect.set(0f, 0f, body, h)
                path.reset()
                path.addRoundRect(rect, r, r, Path.Direction.CW)
                val layer = c.saveLayer(0f, 0f, body, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, 0f, body * f, h)
                p.shader = LinearGradient(0f, 0f, 0f, h, mix(accent, -1, 0.32f), accent, Shader.TileMode.CLAMP)
                p.style = Paint.Style.FILL
                c.drawPath(path, p)
                p.shader = null
                c.restore()
                c.save()
                c.clipPath(path)
                p.style = Paint.Style.FILL
                p.color = 0x26FFFFFF
                rect.set(0f, 0f, body, h * 0.46f)
                c.drawRect(rect, p)
                c.restore()
                p.style = Paint.Style.STROKE
                p.strokeWidth = d * 0.8f
                p.color = (ink and 0x00FFFFFF) or 0x40000000
                rect.set(d * 0.4f, d * 0.4f, body - d * 0.4f, h - d * 0.4f)
                c.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.FILL
                p.color = accent
                if (inNum) number(c, lv, body / 2f, h / 2f, h * 0.86f, body * 0.8f, 0f, 0f, body * f, h, colored, ink, p)
                c.restoreToCount(layer)
                cap(c, body, d, h, dim, p)
            }
            26 -> { // knob: a thin track with a round knob at the level
                val trackH = h * 0.34f
                val top = (h - trackH) / 2f
                val kr = h * 0.42f
                val x0 = kr
                val x1 = w - kr
                val kx = x0 + (x1 - x0) * f
                p.color = dim
                rect.set(0f, top, w, top + trackH)
                c.drawRoundRect(rect, trackH, trackH, p)
                p.color = accent
                rect.set(0f, top, kx, top + trackH)
                c.drawRoundRect(rect, trackH, trackH, p)
                p.color = 0x33000000
                c.drawCircle(kx, h / 2f + d * 0.4f, kr, p)
                p.color = if (colored) -1 else ink
                c.drawCircle(kx, h / 2f, kr - d * 0.4f, p)
                p.color = accent
                c.drawCircle(kx, h / 2f, kr * 0.38f, p)
            }
            27 -> for (i in 0 until 10) { // ten ticks, like a volume scale
                p.color = if (lv > i * 10) accent else dim
                val tx = i * 2.2f * d
                val up = h * (0.46f + 0.054f * i)
                rect.set(tx, h - up, tx + 1.5f * d, h)
                c.drawRoundRect(rect, d * 0.75f, d * 0.75f, p)
            }
            28 -> { // a drop filling from the bottom
                path.reset()
                path.moveTo(w / 2f, 0f)
                path.cubicTo(w * 0.5f, h * 0.18f, 0f, h * 0.42f, 0f, h * 0.68f)
                path.cubicTo(0f, h * 0.88f, w * 0.22f, h, w / 2f, h)
                path.cubicTo(w * 0.78f, h, w, h * 0.88f, w, h * 0.68f)
                path.cubicTo(w, h * 0.42f, w * 0.5f, h * 0.18f, w / 2f, 0f)
                path.close()
                val t = h - h * f
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, t, w, h)
                p.shader = LinearGradient(0f, t, 0f, h, mix(accent, -1, 0.28f), accent, Shader.TileMode.CLAMP)
                c.drawPath(path, p)
                p.shader = null
                c.restore()
                p.color = accent
                if (inNum) number(c, lv, w / 2f, h * 0.66f, h * 0.5f, w * 0.86f, 0f, t, w, h, colored, ink, p)
                c.restoreToCount(layer)
            }
            29 -> { // heart filling from the bottom
                path.reset()
                path.moveTo(w / 2f, h * 0.3f)
                path.cubicTo(w * 0.42f, h * 0.05f, 0f, 0f, 0f, h * 0.34f)
                path.cubicTo(0f, h * 0.62f, w * 0.42f, h * 0.8f, w / 2f, h)
                path.cubicTo(w * 0.58f, h * 0.8f, w, h * 0.62f, w, h * 0.34f)
                path.cubicTo(w, 0f, w * 0.58f, h * 0.05f, w / 2f, h * 0.3f)
                path.close()
                val t = h - h * f
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, t, w, h)
                p.shader = LinearGradient(0f, t, 0f, h, mix(accent, -1, 0.25f), accent, Shader.TileMode.CLAMP)
                c.drawPath(path, p)
                p.shader = null
                c.restore()
                p.color = accent
                if (inNum) number(c, lv, w / 2f, h * 0.46f, h * 0.46f, w * 0.7f, 0f, t, w, h, colored, ink, p)
                c.restoreToCount(layer)
            }
            30 -> { // five-point star filling from the bottom
                path.reset()
                val R = h / 2f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) R else R * 0.45f
                    val a = Math.toRadians(i * 36.0 - 90.0)
                    val px = w / 2f + r * Math.cos(a).toFloat()
                    val py = h * 0.53f + r * Math.sin(a).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                val t = h - h * f
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, t, w, h)
                p.shader = LinearGradient(0f, t, 0f, h, mix(accent, -1, 0.25f), accent, Shader.TileMode.CLAMP)
                c.drawPath(path, p)
                p.shader = null
                c.restore()
            }
            31 -> { // an eye: the almond fills left to right, the pupil is cut out
                val layer = c.saveLayer(0f, 0f, w, h, null)
                path.reset()
                path.moveTo(0f, h / 2f)
                path.quadTo(w / 2f, -h / 2f, w, h / 2f)
                path.quadTo(w / 2f, h * 1.5f, 0f, h / 2f)
                path.close()
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, 0f, w * f, h)
                fill(c, accent, p)
                c.restore()
                p.color = ink
                c.drawCircle(w / 2f, h / 2f, h * 0.27f, p)
                p.xfermode = clear
                c.drawCircle(w / 2f, h / 2f, h * 0.12f, p)
                p.xfermode = null
                c.restoreToCount(layer)
            }
            32 -> { // Pac-Man eats the dots, the level is what is left
                rect.set(0f, 0f, h, h)
                p.style = Paint.Style.FILL
                p.color = accent
                c.drawArc(rect, 35f, 290f, true, p)
                for (i in 0 until 4) {
                    p.color = if (lv > (3 - i) * 25) accent else dim
                    c.drawCircle(h + 2.5f * d + i * 3.8f * d, h / 2f, 1.3f * d, p)
                }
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
        if (charging && (style != THUNDER || fast) && (style != 5 || (percent && pin))) {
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

    /** [a] moved [t] of the way towards [b]; the alpha of [a] stays. */
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(sh: Int) = ((a shr sh and 255) + ((b shr sh and 255) - (a shr sh and 255)) * t).toInt().coerceIn(0, 255)
        return (a and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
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

    /** ColorOS charging bolts; [fast] is the two-prong one. */
    private fun osBolt(fast: Boolean, d: Float) {
        path.reset()
        val o = -2f
        fun x(v: Float) = (v + o) * d
        fun y(v: Float) = v * d
        if (fast) {
            path.moveTo(x(3.443f), y(7.723f))
            path.cubicTo(x(3.354f), y(7.723f), x(3.315f), y(7.612f), x(3.383f), y(7.556f))
            path.lineTo(x(8.377f), y(3.477f))
            path.cubicTo(x(8.461f), y(3.409f), x(8.575f), y(3.513f), x(8.515f), y(3.603f))
            path.lineTo(x(6.626f), y(6.395f))
            path.lineTo(x(8.606f), y(6.395f))
            path.cubicTo(x(8.688f), y(6.395f), x(8.731f), y(6.493f), x(8.674f), y(6.553f))
            path.lineTo(x(6.745f), y(8.607f))
            path.lineTo(x(8.389f), y(8.607f))
            path.cubicTo(x(8.478f), y(8.607f), x(8.517f), y(8.718f), x(8.449f), y(8.774f))
            path.lineTo(x(3.454f), y(12.852f))
            path.cubicTo(x(3.371f), y(12.921f), x(3.256f), y(12.817f), x(3.317f), y(12.727f))
            path.lineTo(x(5.249f), y(9.872f))
            path.lineTo(x(3.488f), y(9.872f))
            path.cubicTo(x(3.407f), y(9.872f), x(3.364f), y(9.776f), x(3.419f), y(9.715f))
            path.lineTo(x(5.213f), y(7.723f))
        } else {
            path.moveTo(x(3.529f), y(9.072f))
            path.cubicTo(x(3.504f), y(9.129f), x(3.546f), y(9.193f), x(3.608f), y(9.193f))
            path.lineTo(x(5.999f), y(9.193f))
            path.lineTo(x(5.999f), y(12.579f))
            path.cubicTo(x(5.999f), y(12.673f), x(6.129f), y(12.699f), x(6.165f), y(12.612f))
            path.lineTo(x(8.472f), y(7.018f))
            path.cubicTo(x(8.495f), y(6.962f), x(8.453f), y(6.899f), x(8.392f), y(6.899f))
            path.lineTo(x(5.999f), y(6.899f))
            path.lineTo(x(5.999f), y(3.751f))
            path.cubicTo(x(5.999f), y(3.658f), x(5.871f), y(3.631f), x(5.834f), y(3.717f))
        }
        path.close()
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
