package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Network type badge of the mobile icon (5G, 4G, LTE, H+ ...), drawn in the same status bar slot as the stock
 * `ic_*_mobiledata` vector. Used by the page (tiles, preview) and by SystemUI (hook/DataIconDrawable).
 * Style ids are append-only. 0 = stock vector of the ROM.
 */
object DataArt {
    const val STOCK = 0
    const val THUNDER = 6 // default of a fresh install, like the signal / Wi-Fi styles
    const val BOX_H = 12f // dp, height of the badge slot

    private val NAMES = listOf("Stock", "iOS", "One UI", "HyperOS", "Pill", "Outline", "Thunder", "Underline", "Brackets", "Tag")
    val count: Int get() = NAMES.size
    fun name(style: Int): String = NAMES.getOrElse(style) { "Stock" }

    private val path = Path()
    private val rect = RectF()
    private val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    /** Badge text for a stock resource entry name (`ic_5g_plus_mobiledata` -> "5G+"), or null = not a data badge. */
    fun label(entry: String): String? {
        val i = entry.indexOf("_mobiledata")
        if (!entry.startsWith("ic_") || i < 4) return null
        return when (entry.substring(3, i)) {
            "5g" -> "5G"
            "5g_plus" -> "5G+"
            "lte" -> "LTE"
            "lte_plus" -> "LTE+"
            "4g" -> "4G"
            "4g_plus" -> "4G+"
            "3g" -> "3G"
            "2g" -> "2G"
            "h" -> "H"
            "h_plus" -> "H+"
            "e" -> "E"
            "g" -> "G"
            "1x" -> "1X"
            else -> null
        }
    }

    const val LABEL_ROM = 0
    const val LABEL_NUMBERS = 1
    const val LABEL_LETTERS = 2

    /**
     * Name of the network type as the person wants it: [LABEL_NUMBERS] = E / G / 1X -> 2G, H -> 3G, H+ -> 3G+, LTE -> 4G,
     * [LABEL_LETTERS] = 2G -> E, 3G -> H, 3G+ -> H+, 4G -> LTE. 5G and everything else stay as they are.
     */
    fun relabel(label: String, mode: Int): String = when (mode) {
        LABEL_NUMBERS -> when (label) {
            "E", "G", "1X" -> "2G"
            "H" -> "3G"
            "H+" -> "3G+"
            "LTE" -> "4G"
            "LTE+" -> "4G+"
            else -> label
        }
        LABEL_LETTERS -> when (label) {
            "2G" -> "E"
            "3G" -> "H"
            "3G+" -> "H+"
            "4G" -> "LTE"
            "4G+" -> "LTE+"
            else -> label
        }
        else -> label
    }

    private fun font(p: Paint, style: Int, h: Float) {
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.LEFT
        p.textSkewX = 0f
        p.strokeWidth = 0f
        p.xfermode = null
        when (style) {
            1 -> { p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); p.textSize = h * 0.80f }
            2 -> { p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); p.textSize = h * 0.84f }
            3 -> { p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); p.textSize = h * 0.88f }
            4 -> { p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.textSize = h * 0.66f }
            5 -> { p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); p.textSize = h * 0.62f }
            6 -> { p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.textSize = h * 0.78f; p.textSkewX = -0.22f }
            7 -> { p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.textSize = h * 0.70f }
            8 -> { p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); p.textSize = h * 0.70f }
            else -> { p.typeface = Typeface.create("sans-serif", Typeface.BOLD); p.textSize = h * 0.64f }
        }
    }

    /** Width in px of a badge of height [h] px. */
    fun width(style: Int, label: String, h: Float, p: Paint): Float {
        font(p, style, h)
        val tw = p.measureText(label)
        return when (style) {
            4, 9 -> tw + h * 0.75f
            5 -> tw + h * 0.65f
            6 -> tw + h * 0.52f
            8 -> tw + h * 0.80f
            else -> tw + h * 0.10f
        }
    }

    fun draw(c: Canvas, style: Int, label: String, w: Float, h: Float, color: Int, p: Paint) {
        font(p, style, h)
        p.color = color
        val fm = p.fontMetrics
        val ty = h / 2f - (fm.ascent + fm.descent) / 2f
        val tw = p.measureText(label)
        val tx = (w - tw) / 2f
        when (style) {
            4 -> { // filled pill, text cut out of it
                val l = c.saveLayer(0f, 0f, w, h, null)
                rect.set(0f, 0f, w, h)
                c.drawRoundRect(rect, h / 2f, h / 2f, p)
                p.xfermode = clear
                c.drawText(label, tx, ty, p)
                p.xfermode = null
                c.restoreToCount(l)
            }
            9 -> { // slanted tag, text cut out
                val k = h * 0.25f
                val l = c.saveLayer(0f, 0f, w, h, null)
                path.reset()
                path.moveTo(k, 0f); path.lineTo(w, 0f); path.lineTo(w - k, h); path.lineTo(0f, h); path.close()
                c.drawPath(path, p)
                p.xfermode = clear
                c.drawText(label, tx, ty, p)
                p.xfermode = null
                c.restoreToCount(l)
            }
            5 -> {
                val sw = h * 0.085f
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                rect.set(sw / 2f, sw / 2f, w - sw / 2f, h - sw / 2f)
                c.drawRoundRect(rect, h * 0.3f, h * 0.3f, p)
                p.style = Paint.Style.FILL
                c.drawText(label, tx, ty, p)
            }
            6 -> { // bolt + slanted text
                val bw = h * 0.30f
                val gap = h * 0.12f
                val start = (w - (bw + gap + tw)) / 2f
                val by = h * 0.08f
                val bh = h * 0.84f
                path.reset()
                path.moveTo(start + bw * 0.62f, by)
                path.lineTo(start, by + bh * 0.56f)
                path.lineTo(start + bw * 0.45f, by + bh * 0.56f)
                path.lineTo(start + bw * 0.30f, by + bh)
                path.lineTo(start + bw, by + bh * 0.40f)
                path.lineTo(start + bw * 0.55f, by + bh * 0.40f)
                path.close()
                c.drawPath(path, p)
                c.drawText(label, start + bw + gap, ty, p)
            }
            7 -> {
                c.drawText(label, tx, ty - h * 0.07f, p)
                rect.set(tx, h * 0.86f, tx + tw, h * 0.96f)
                c.drawRoundRect(rect, h * 0.05f, h * 0.05f, p)
            }
            8 -> {
                val sw = h * 0.085f
                val len = h * 0.28f
                val x0 = sw / 2f
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.strokeCap = Paint.Cap.ROUND
                path.reset()
                path.moveTo(x0 + len, x0); path.lineTo(x0, x0); path.lineTo(x0, h - x0); path.lineTo(x0 + len, h - x0)
                path.moveTo(w - x0 - len, x0); path.lineTo(w - x0, x0); path.lineTo(w - x0, h - x0); path.lineTo(w - x0 - len, h - x0)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
                p.strokeCap = Paint.Cap.BUTT
                c.drawText(label, tx, ty, p)
            }
            else -> c.drawText(label, tx, ty, p)
        }
    }
}
