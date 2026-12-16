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
    const val HEIGHT = 12.3f // dp

    private val NAMES = arrayOf("Stock", "Thunder", "iOS", "One UI", "Ring", "Vertical", "HyperOS", "Text", "Dots", "Blocks", "Classic", "Glow Pill", "Squircle", "Hexagon", "Underline")
    val count get() = NAMES.size
    fun name(style: Int): String = NAMES.getOrElse(style) { "Stock" }

    private const val GREEN = 0xFF30D158.toInt()
    private const val RED = 0xFFFF453A.toInt()
    private const val YELLOW = 0xFFFFC400.toInt()

    private val path = Path()
    private val rect = RectF()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    private fun labelOutside(style: Int) = style == 5 || style == 6 || style == 8 || style == 9

    private fun boxed(style: Int, percent: Boolean, pin: Boolean) = pin && percent && (style == 5 || style == 6)

    private fun bodyWidth(style: Int, percent: Boolean, pin: Boolean): Float = when (style) {
        12 -> 18f
        13 -> 20f
        14 -> 18f
        1 -> if (percent) 28f else 8.5f
        4 -> HEIGHT
        5 -> if (boxed(style, percent, pin)) 16f else 7.5f
        7 -> 29f
        8 -> 22f
        9 -> 20f
        10 -> 23.8f
        11 -> 26f
        else -> 24f
    }

    /** Styles whose body can hold an icon (charging bolt, saver plus, low warning). */
    private fun holdsIcon(style: Int) = style == 0 || style in 2..6 || style in 10..13

    /** Width in dp the icon needs. */
    fun width(style: Int, charging: Boolean, percent: Boolean, inside: Boolean = false, pin: Boolean = true): Float =
        (if (labelOutside(style) && percent && !boxed(style, percent, pin)) 19f else 0f) + bodyWidth(style, percent, pin) + (if (charging && style != THUNDER && !(inside && holdsIcon(style))) 7f else 0f)

    /** Draws into (0,0)-(width(..) * d, HEIGHT * d); [d] = pixels per dp, [level] 0..100. */
    fun draw(c: Canvas, style: Int, level: Int, charging: Boolean, saver: Boolean, percent: Boolean, d: Float, color: Int, p: Paint, inside: Boolean = false, pin: Boolean = true) {
        val lv = level.coerceIn(0, 100)
        val h = HEIGHT * d
        val f = lv / 100f
        val accent = when {
            charging -> GREEN
            saver -> YELLOW
            lv <= 15 -> RED
            else -> color
        }
        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.35f).toInt()) shl 24)
        p.reset()
        p.isAntiAlias = true
        p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        var x = 0f
        if (labelOutside(style) && percent && !boxed(style, percent, pin)) {
            text(c, lv.toString(), 17f * d, h / 2f, h * 0.78f, color, Paint.Align.RIGHT, p)
            x = 19f * d
        }
        val w = bodyWidth(style, percent, pin) * d
        val glyph = if (!inside || !holdsIcon(style)) 0 else if (charging) 1 else if (saver) 2 else if (lv <= 15) 3 else 0
        c.save()
        c.translate(x, 0f)
        when (style) {
            1 -> { // a bolt that fills with the level, number next to it
                bolt(0f, 0f, 8.5f * d, h)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, h - h * f, w, h)
                fill(c, accent, p)
                c.restore()
                if (percent) text(c, lv.toString(), 9.8f * d, h / 2f, h * 0.8f, color, Paint.Align.LEFT, p)
            }
            4 -> {
                val sw = h * 0.14f
                rect.set(sw / 2f, sw / 2f, h - sw / 2f, h - sw / 2f)
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.color = dim
                c.drawOval(rect, p)
                p.color = accent
                p.strokeCap = Paint.Cap.ROUND
                c.drawArc(rect, -90f, 360f * f, false, p)
                p.style = Paint.Style.FILL
                if (percent) text(c, lv.toString(), h / 2f, h / 2f, h * (if (lv == 100) 0.36f else 0.48f), color, Paint.Align.CENTER, p)
                else if (glyph != 0) {
                    glyphPath(glyph, h / 2f, h * 0.22f, h * 0.56f)
                    fill(c, color, p)
                }
            }
            5, 6 -> if (boxed(style, percent, pin) || (style == 5 && glyph != 0)) {
                val body = w - 2f * d
                val layer = c.saveLayer(0f, 0f, w, h, null)
                rect.set(0f, 0f, body, h)
                p.color = dim
                c.drawRoundRect(rect, h * 0.22f, h * 0.22f, p)
                c.save()
                if (style == 5) c.clipRect(0f, h - h * f, body, h) else c.clipRect(0f, 0f, body * f, h)
                p.color = accent
                c.drawRoundRect(rect, h * 0.22f, h * 0.22f, p)
                c.restore()
                inner(c, lv, boxed(style, percent, pin), glyph, body, h, d, p)
                c.restoreToCount(layer)
                p.color = dim
                rect.set(body + 0.5f * d, h * 0.32f, w, h * 0.68f)
                c.drawRoundRect(rect, d, d, p)
            } else if (style == 5) {
                p.color = color
                c.drawRect(w * 0.3f, 0f, w * 0.7f, h * 0.1f, p)
                rect.set(0f, h * 0.1f, w, h)
                p.color = dim
                c.drawRoundRect(rect, w * 0.22f, w * 0.22f, p)
                c.save()
                c.clipRect(0f, h - h * 0.9f * f, w, h)
                p.color = accent
                c.drawRoundRect(rect, w * 0.22f, w * 0.22f, p)
                c.restore()
            } else { // thin outline with an inner fill
                val sw = d
                val body = w - 3f * d
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.color = dim
                rect.set(sw / 2f, sw / 2f, body - sw / 2f, h - sw / 2f)
                c.drawRoundRect(rect, h * 0.3f, h * 0.3f, p)
                p.style = Paint.Style.FILL
                rect.set(2f * d, 2f * d, 2f * d + (body - 4f * d) * f, h - 2f * d)
                p.color = accent
                c.drawRoundRect(rect, h * 0.15f, h * 0.15f, p)
                cap(c, body, d, h, dim, p)
                if (glyph != 0) {
                    glyphPath(glyph, body / 2f, h * 0.14f, h * 0.72f)
                    fill(c, color, p)
                }
            }
            7 -> text(c, "$lv%", w / 2f, h / 2f, h * 0.85f, accent, Paint.Align.CENTER, p)
            8 -> for (i in 0 until 5) {
                p.color = if (lv > i * 20) accent else dim
                c.drawCircle(2f * d + i * 4.5f * d, h / 2f, 1.9f * d, p)
            }
            9 -> for (i in 0 until 5) {
                p.color = if (lv > i * 20) accent else dim
                rect.set(i * 4.1f * d, h * 0.14f, i * 4.1f * d + 3.2f * d, h * 0.86f)
                c.drawRoundRect(rect, d, d, p)
            }
            10 -> { // the old Thunder smali style 5: pill, small cap, number cut out
                val body = w - h / 6f
                val layer = c.saveLayer(0f, 0f, w, h, null)
                rect.set(0f, 0f, body, h)
                p.color = dim
                c.drawRoundRect(rect, h * 0.4f, h * 0.4f, p)
                c.save()
                c.clipRect(0f, 0f, body * f, h)
                p.color = accent
                c.drawRoundRect(rect, h * 0.4f, h * 0.4f, p)
                c.restore()
                inner(c, lv, percent, glyph, body, h, d, p)
                c.restoreToCount(layer)
                p.color = if (lv == 100) accent else dim
                rect.set(body + h * 0.056f, h * 0.292f, w, h * 0.708f)
                c.drawRoundRect(rect, h, h, p)
            }
            11 -> { // full capsule with a soft glow behind the fill
                val layer = c.saveLayer(0f, 0f, w, h, null)
                rect.set(0f, 0f, w, h)
                p.color = dim
                c.drawRoundRect(rect, h / 2f, h / 2f, p)
                p.color = (accent and 0x00FFFFFF) or 0x66000000
                rect.set(0f, 0f, (w * f + 2f * d).coerceAtMost(w), h)
                c.drawRoundRect(rect, h / 2f, h / 2f, p)
                p.color = accent
                rect.set(0f, 0f, w * f, h)
                c.drawRoundRect(rect, h / 2f, h / 2f, p)
                inner(c, lv, percent, glyph, w, h, d, p)
                c.restoreToCount(layer)
            }
            12, 13 -> {
                path.reset()
                if (style == 13) {
                    path.moveTo(0f, h / 2f); path.lineTo(h * 0.35f, 0f); path.lineTo(w - h * 0.35f, 0f)
                    path.lineTo(w, h / 2f); path.lineTo(w - h * 0.35f, h); path.lineTo(h * 0.35f, h)
                    path.close()
                } else {
                    rect.set(0f, 0f, w, h)
                    path.addRoundRect(rect, h * 0.38f, h * 0.38f, Path.Direction.CW)
                }
                val layer = c.saveLayer(0f, 0f, w, h, null)
                fill(c, dim, p)
                c.save()
                c.clipRect(0f, 0f, w * f, h)
                fill(c, accent, p)
                c.restore()
                inner(c, lv, percent, glyph, w, h, d, p)
                c.restoreToCount(layer)
            }
            14 -> {
                if (percent) text(c, lv.toString(), w / 2f, h * 0.37f, h * 0.76f, color, Paint.Align.CENTER, p)
                p.color = dim
                rect.set(0f, h * 0.8f, w, h)
                c.drawRoundRect(rect, d, d, p)
                p.color = accent
                rect.set(0f, h * 0.8f, w * f, h)
                c.drawRoundRect(rect, d, d, p)
            }
            else -> { // Stock preview, iOS (with cap), One UI (capsule): number cut out of the body
                val capped = style != 3
                val body = if (capped) w - 3f * d else w
                val r = if (style == 3) h / 2f else h * 0.3f
                val layer = c.saveLayer(0f, 0f, w, h, null)
                rect.set(0f, 0f, body, h)
                p.color = dim
                c.drawRoundRect(rect, r, r, p)
                c.save()
                c.clipRect(0f, 0f, body * f, h)
                p.color = accent
                c.drawRoundRect(rect, r, r, p)
                c.restore()
                inner(c, lv, percent, glyph, body, h, d, p)
                c.restoreToCount(layer)
                if (capped) cap(c, body, d, h, dim, p)
            }
        }
        c.restore()
        if (charging && style != THUNDER && glyph == 0) {
            bolt(x + w + 1.2f * d, h * 0.1f, 5.4f * d, h * 0.8f)
            fill(c, color, p)
        }
    }

    /** Number and/or icon cut out of the body (call inside a saveLayer). */
    private fun inner(c: Canvas, lv: Int, percent: Boolean, glyph: Int, body: Float, h: Float, d: Float, p: Paint) {
        p.xfermode = clear
        val both = percent && glyph != 0
        if (percent) text(c, lv.toString(), if (both) body * 0.38f else body / 2f, h / 2f, h * (if (both) 0.74f else 0.86f), -1, Paint.Align.CENTER, p)
        if (glyph != 0) {
            glyphPath(glyph, if (both) body * 0.78f else body / 2f, h * 0.12f, h * 0.76f)
            fill(c, -1, p)
        }
        p.xfermode = null
    }

    /** 1 = charging bolt, 2 = saver plus, 3 = low "!"; centred on [cx]. */
    private fun glyphPath(glyph: Int, cx: Float, y: Float, s: Float) {
        if (glyph == 1) {
            bolt(cx - s * 0.33f, y, s * 0.66f, s)
            return
        }
        path.reset()
        if (glyph == 2) {
            path.addRect(cx - s * 0.12f, y + s * 0.08f, cx + s * 0.12f, y + s * 0.92f, Path.Direction.CW)
            path.addRect(cx - s * 0.42f, y + s * 0.38f, cx + s * 0.42f, y + s * 0.62f, Path.Direction.CW)
        } else {
            path.addRect(cx - s * 0.12f, y + s * 0.04f, cx + s * 0.12f, y + s * 0.66f, Path.Direction.CW)
            path.addRect(cx - s * 0.12f, y + s * 0.76f, cx + s * 0.12f, y + s, Path.Direction.CW)
        }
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

    private fun text(c: Canvas, s: String, x: Float, cy: Float, size: Float, color: Int, align: Paint.Align, p: Paint) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.textAlign = align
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
