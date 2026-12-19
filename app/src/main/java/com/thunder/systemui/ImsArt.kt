package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

/**
 * IMS call icons (VoLTE, VoNR, VoWiFi) in a few looks. The ROM shows one of four icons per technology:
 * [SINGLE] (one SIM phone), [SIM1] / [SIM2] (IMS registered on that SIM only) and [DUAL] (both SIMs). The ROM already
 * picks the right one; this only redraws it. Every glyph is drawn in a 16 unit high box (the stock vector height).
 * VoLTE / HD look = the OEM vectors, so they match the OEM icons exactly.
 */
object ImsArt {
    const val STOCK = 0   // the ROM's own vector
    const val VOLTE = 1   // "VoLTE" letters, small SIM digit box(es) on the right
    const val HD = 2      // "HD" in a rounded box, SIM digit(s) on the right
    const val K4 = 3      // "4K" in a rounded box, SIM digit(s) on the right
    const val count = 4

    const val TECH_LTE = 0
    const val TECH_NR = 1
    const val TECH_WIFI = 2

    const val SINGLE = 0
    const val SIM1 = 1
    const val SIM2 = 2
    const val DUAL = 3

    fun name(style: Int): String = when (style) {
        VOLTE -> "VoLTE"
        HD -> "HD"
        K4 -> "4K"
        else -> "Stock"
    }

    /** The ROM's icon resources (from the smali ImsIconSet: single, sim1, sim2, dual): tech and kind, null = not an IMS icon. */
    fun classify(res: Int): Pair<Int, Int>? = when (res) {
        0x7f0807fb -> TECH_LTE to SINGLE
        0x7f0807fc -> TECH_LTE to SIM1
        0x7f0807fe -> TECH_LTE to SIM2
        0x7f0807fd -> TECH_LTE to DUAL
        0x7f0807ff -> TECH_NR to SINGLE
        0x7f080800 -> TECH_NR to SIM1
        0x7f080802 -> TECH_NR to SIM2
        0x7f080801 -> TECH_NR to DUAL
        0x7f080803 -> TECH_WIFI to SINGLE
        0x7f080804 -> TECH_WIFI to SIM1
        0x7f080806 -> TECH_WIFI to SIM2
        0x7f080805 -> TECH_WIFI to DUAL
        else -> null
    }

    // ---- the OEM vector paths (viewport units, 16 high) ----------------------------------------------------------
    private const val VO = "M4.98 7.42c-0.04 0-0.09-0.01-0.12-0.04-0.04-0.03-0.07-0.06-0.08-0.11L3.24 2.24C3.22 2.18 3.22 2.12 3.25 2.08 3.3 2.03 3.34 2 3.4 2h0.85c0.04 0 0.08 0.02 0.1 0.04 0.04 0.03 0.06 0.06 0.07 0.1l0.82 3.02 0.16 0.6h0.02l0.15-0.6 0.82-3.03c0-0.04 0.02-0.07 0.05-0.1 0.03-0.02 0.07-0.03 0.1-0.03h0.84c0.06 0 0.1 0.02 0.13 0.07 0.04 0.04 0.04 0.1 0.02 0.15L5.96 7.27C5.94 7.32 5.92 7.35 5.88 7.38S5.8 7.42 5.75 7.42H4.98Zm4.33 0.1C8.75 7.52 8.29 7.34 7.94 7 7.6 6.65 7.42 6.19 7.42 5.62V5.29c0-0.58 0.17-1.04 0.52-1.38 0.35-0.35 0.8-0.52 1.37-0.52 0.55 0 1 0.18 1.36 0.52 0.35 0.35 0.53 0.8 0.53 1.38v0.33c0 0.57-0.18 1.03-0.53 1.38-0.35 0.34-0.8 0.52-1.36 0.52Zm0-0.99c0.22 0 0.4-0.08 0.54-0.24 0.14-0.16 0.21-0.37 0.21-0.62V5.24c0-0.25-0.07-0.46-0.2-0.62C9.7 4.46 9.52 4.38 9.3 4.38c-0.23 0-0.41 0.08-0.55 0.24C8.62 4.78 8.55 5 8.55 5.24v0.43c0 0.25 0.07 0.46 0.2 0.62 0.15 0.16 0.33 0.24 0.56 0.24Z"
    private const val LTE = "M3.8 14c-0.06 0-0.1-0.02-0.14-0.06-0.04-0.03-0.06-0.08-0.06-0.13V8.78c0-0.04 0.02-0.08 0.05-0.12 0.03-0.03 0.08-0.05 0.12-0.05h0.81c0.05 0 0.09 0.02 0.12 0.05 0.04 0.04 0.06 0.08 0.06 0.12v4.15h1.72c0.04 0 0.08 0.01 0.1 0.05 0.04 0.03 0.06 0.06 0.06 0.1v0.76c0 0.04-0.02 0.08-0.05 0.12C6.56 13.97 6.52 14 6.48 14H3.79Zm3.91 0.02c-0.04 0-0.08-0.02-0.12-0.05-0.03-0.04-0.05-0.08-0.05-0.13V9.2H8.7v4.65c0 0.05-0.01 0.1-0.05 0.13-0.03 0.03-0.07 0.05-0.12 0.05h-0.8ZM6.47 9.7c-0.04 0-0.08-0.02-0.11-0.05C6.33 9.62 6.3 9.58 6.3 9.54V8.79c0-0.04 0.02-0.08 0.05-0.11 0.03-0.03 0.07-0.05 0.11-0.05h3.29c0.04 0 0.08 0.02 0.11 0.05C9.9 8.7 9.92 8.75 9.92 8.79v0.75c0 0.04-0.02 0.08-0.05 0.11C9.84 9.68 9.8 9.7 9.76 9.7H6.47Zm4.25 4.3c-0.05 0-0.1-0.02-0.13-0.06-0.04-0.03-0.06-0.08-0.06-0.13V8.82c0-0.05 0.02-0.1 0.06-0.13 0.03-0.04 0.08-0.06 0.13-0.06h2.75c0.04 0 0.08 0.02 0.11 0.05 0.03 0.03 0.05 0.07 0.05 0.11v0.75c0 0.04-0.02 0.08-0.05 0.11-0.03 0.03-0.07 0.04-0.11 0.04h-1.8v3.25h1.84c0.05 0 0.09 0.01 0.12 0.04s0.05 0.07 0.05 0.11v0.75c0 0.04-0.02 0.08-0.05 0.12C13.6 13.97 13.56 14 13.5 14h-2.79Zm0.48-2.23V10.8h2.06c0.04 0 0.07 0.01 0.1 0.04s0.04 0.06 0.04 0.1v0.68c0 0.04-0.01 0.08-0.04 0.1-0.03 0.04-0.06 0.05-0.1 0.05H11.2Z"
    /** Box with a "1" cut out, low right (IMS on SIM 1 only). */
    private const val BOX1_LOW = "M18.17 8.58c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.52-0.05 0.1-0.12 0.18-0.22 0.22C18.6 14 18.45 14 18.17 14H15.8c-0.28 0-0.42 0-0.53-0.06-0.1-0.04-0.17-0.12-0.22-0.22C15 13.62 15 13.48 15 13.2V9.94l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.12 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08 0.07-0.02 0.14-0.02 0.28-0.02h1.94Zm-1.13 1.1h-0.02l-1.19 0.87-0.01 0.02v0.03l0.37 0.5 0.02 0.02h0.03l0.52-0.39v2.13c0 0.01 0 0.02 0.02 0.03l0.03 0.01h0.7 0.03l0.01-0.04V9.71 9.7l-0.03-0.02h-0.48Z"
    /** Box with a "2" cut out, low right (IMS on SIM 2 only, and the low box of both). */
    private const val BOX2_LOW = "M18.17 8.58c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.52-0.05 0.1-0.12 0.18-0.22 0.22C18.6 14 18.45 14 18.17 14H15.8c-0.28 0-0.42 0-0.53-0.06-0.1-0.04-0.17-0.12-0.22-0.22C15 13.62 15 13.48 15 13.2V9.94l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.12 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08 0.07-0.02 0.14-0.02 0.28-0.02h1.94ZM16.95 9.6c-0.19 0-0.35 0.03-0.49 0.1-0.13 0.06-0.25 0.15-0.35 0.27-0.1 0.12-0.17 0.25-0.21 0.39l-0.07 0.22 0.02 0.02 0.6 0.15h0.03c0.01 0 0.03-0.03 0.05-0.1l0.08-0.19c0.03-0.05 0.07-0.09 0.12-0.11 0.04-0.03 0.1-0.05 0.18-0.05 0.1 0 0.18 0.03 0.23 0.1 0.05 0.05 0.08 0.13 0.08 0.24 0 0.11-0.05 0.24-0.16 0.38-0.1 0.14-0.23 0.28-0.36 0.42l-0.79 0.84v0.01l-0.01 0.02v0.55l0.01 0.03h0.03 2.14 0.03l0.01-0.03v-0.64l-0.01-0.02-0.03-0.01h-1.12v-0.02l0.55-0.58c0.16-0.17 0.28-0.32 0.37-0.47 0.1-0.15 0.14-0.33 0.14-0.53 0-0.28-0.1-0.52-0.3-0.7-0.18-0.2-0.44-0.29-0.77-0.29Z"
    /** Box with a "1" cut out, high right (the top box of both). */
    private const val BOX1_HIGH = "M18.17 2c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.53-0.05 0.1-0.12 0.17-0.22 0.22-0.1 0.05-0.25 0.05-0.53 0.05H15.8c-0.28 0-0.42 0-0.53-0.05-0.1-0.05-0.17-0.13-0.22-0.22C15 7.04 15 6.9 15 6.62V3.36l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.11 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08C16.02 2 16.1 2 16.23 2h1.94Zm-1.13 1.1h-0.02l-1.19 0.87-0.01 0.02v0.03l0.37 0.5c0 0.02 0.01 0.02 0.02 0.02h0.03l0.52-0.39v2.13c0 0.01 0 0.02 0.02 0.03l0.03 0.01h0.7 0.03l0.01-0.04V3.13 3.11L17.51 3.1h-0.48Z"
    /** "HD" cut out of a rounded box. */
    private const val HD_BOX = "M12.7 2c1.68 0 2.52 0 3.16 0.33 0.57 0.28 1.03 0.74 1.31 1.3 0.33 0.65 0.33 1.49 0.33 3.17v2.4c0 1.68 0 2.52-0.33 3.16-0.28 0.57-0.74 1.03-1.3 1.31C15.21 14 14.37 14 12.7 14H7.3c-1.68 0-2.52 0-3.16-0.33-0.57-0.28-1.03-0.74-1.31-1.3C2.5 11.71 2.5 10.87 2.5 9.2V6.8c0-1.68 0-2.52 0.33-3.16 0.28-0.57 0.74-1.03 1.3-1.31C4.79 2 5.63 2 7.3 2h5.4ZM5.29 5.4c-0.06 0-0.12 0.02-0.16 0.07C5.1 5.5 5.07 5.57 5.07 5.63v4.75c0 0.06 0.02 0.11 0.06 0.16 0.04 0.04 0.1 0.06 0.16 0.06h1.04c0.06 0 0.11-0.02 0.15-0.06 0.05-0.05 0.07-0.1 0.07-0.16V8.65h1.66v1.73c0 0.06 0.02 0.11 0.06 0.16 0.05 0.04 0.1 0.06 0.16 0.06h1.04c0.06 0 0.12-0.02 0.16-0.06 0.04-0.05 0.07-0.1 0.07-0.16V5.62c0-0.06-0.03-0.11-0.07-0.15C9.59 5.42 9.53 5.4 9.47 5.4H8.43c-0.06 0-0.11 0.02-0.16 0.07-0.04 0.04-0.06 0.1-0.06 0.16v1.64H6.55V5.63c0-0.07-0.02-0.12-0.07-0.16C6.44 5.42 6.38 5.4 6.33 5.4H5.29Zm5.65 0.02c-0.06 0-0.12 0.03-0.17 0.08-0.05 0.04-0.07 0.1-0.07 0.17v4.66c0 0.07 0.02 0.13 0.07 0.18 0.05 0.04 0.1 0.07 0.17 0.07h1.74c0.78 0 1.42-0.24 1.9-0.7 0.5-0.48 0.74-1.1 0.74-1.88 0-0.77-0.25-1.4-0.73-1.86-0.5-0.48-1.13-0.72-1.91-0.72h-1.74Zm1.63 1.37c0.37 0 0.67 0.1 0.9 0.31 0.22 0.22 0.34 0.52 0.34 0.92s-0.12 0.71-0.34 0.93c-0.23 0.22-0.53 0.33-0.9 0.32h-0.39V6.8h0.39Z"
    /** Plain digits of the HD look: "1" high right, "2" low right. */
    private const val DIGIT1 = "M19.71 7L19.68 7l-0.02-0.04V3.72l-0.8 0.59h-0.03L18.8 4.3l-0.48-0.67L18.3 3.6c0-0.02 0-0.03 0.02-0.04l1.65-1.2L20 2.34h0.02 0.63 0.03l0.02 0.04v4.56L20.67 7l-0.04 0.02h-0.92Z"
    private const val DIGIT2 = "M18.51 13.5c-0.01 0-0.03 0-0.04-0.02l-0.02-0.04v-0.72-0.03l0.02-0.01 1.2-1.3c0.18-0.2 0.35-0.4 0.5-0.6 0.14-0.2 0.22-0.4 0.22-0.58 0-0.17-0.04-0.3-0.13-0.4-0.09-0.1-0.21-0.14-0.37-0.14-0.11 0-0.2 0.02-0.28 0.06-0.08 0.05-0.14 0.11-0.2 0.2-0.04 0.08-0.09 0.17-0.12 0.28-0.03 0.1-0.06 0.16-0.07 0.17H19.2l-0.8-0.22s-0.02 0-0.02-0.02l0.08-0.32c0.07-0.2 0.17-0.38 0.3-0.54 0.14-0.17 0.3-0.3 0.5-0.4 0.2-0.09 0.42-0.13 0.69-0.13 0.45 0 0.82 0.13 1.09 0.4 0.27 0.26 0.4 0.6 0.4 1 0 0.3-0.06 0.55-0.19 0.76-0.13 0.22-0.3 0.45-0.55 0.7l-0.87 0.95 0.01 0.03h1.7l0.03 0.01 0.01 0.03v0.83l-0.01 0.04-0.03 0.01H18.5Z"

    /** One drawable shape: [path] in viewport units, the visible window starts at [x0] and is [w] wide, always 16 high. */
    private class Glyph(val path: Path, val x0: Float, val w: Float)

    private val cache = HashMap<Int, Glyph>()
    private val parsed = HashMap<String, Path>()

    private fun p(d: String): Path = parsed.getOrPut(d) { SvgPath.parse(d) }
    private fun copy(d: String, dx: Float = 0f, dy: Float = 0f): Path = Path(p(d)).also { if (dx != 0f || dy != 0f) it.offset(dx, dy) }

    private fun textPath(text: String, x: Float, baseline: Float, size: Float): Path {
        val t = Paint(Paint.ANTI_ALIAS_FLAG)
        t.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        t.textSize = size
        return Path().also { t.getTextPath(text, 0, text.length, x, baseline, it) }
    }

    private fun bounds(path: Path): RectF = RectF().also { path.computeBounds(it, true) }

    private fun build(style: Int, tech: Int, kind: Int): Glyph {
        val out = Path()
        if (style == VOLTE) {
            // letters + SIM box(es)
            out.addPath(p(VO))
            val right: Float
            if (tech == TECH_LTE) {
                out.addPath(p(LTE)); right = 13.5f
            } else {
                val label = if (tech == TECH_NR) "NR" else "WiFi"
                val lp = textPath(label, 3.25f, 14f, 7.6f)
                out.addPath(lp); right = bounds(lp).right
            }
            val dx = right + 1.5f - 15f // the box column starts 1.5 right of the letters (stock: letters end 13.5, box 15)
            when (kind) {
                SIM1 -> out.addPath(copy(BOX1_LOW, dx))
                SIM2 -> out.addPath(copy(BOX2_LOW, dx))
                DUAL -> { out.addPath(copy(BOX2_LOW, dx)); out.addPath(copy(BOX1_HIGH, dx)) }
            }
            val end = if (kind == SINGLE) right + 1f else 19.75f + dx
            return Glyph(out, 2.25f, end - 2.25f)
        }
        // HD / 4K: a rounded box with the text cut out, plain SIM digits on the right
        if (style == HD) out.addPath(p(HD_BOX)) else {
            val box = Path().also { it.addRoundRect(RectF(2.5f, 2f, 17.5f, 14f), 3.4f, 3.4f, Path.Direction.CW) }
            val tp = textPath("4K", 0f, 0f, 7.3f)
            val tb = bounds(tp)
            val cut = Path(tp).also { it.offset(10f - (tb.left + tb.right) / 2f, 8f - (tb.top + tb.bottom) / 2f) }
            box.op(cut, Path.Op.DIFFERENCE)
            out.addPath(box)
        }
        val low = bounds(p(DIGIT2)).bottom - bounds(p(DIGIT1)).bottom // the "1" moved down to sit where the "2" sits
        when (kind) {
            SIM1 -> out.addPath(copy(DIGIT1, 0f, low))
            SIM2 -> out.addPath(p(DIGIT2))
            DUAL -> { out.addPath(p(DIGIT1)); out.addPath(p(DIGIT2)) }
        }
        return if (kind == SINGLE) Glyph(out, 1.5f, 17f) else Glyph(out, 1.5f, 21f)
    }

    private fun glyph(style: Int, tech: Int, kind: Int): Glyph =
        synchronized(cache) { cache.getOrPut(style * 100 + tech * 10 + kind) { build(style, tech, kind) } }

    /** Width / height of the glyph, so a caller can size its box. Stock (0) is drawn as the VoLTE look (page preview only). */
    fun aspect(style: Int, tech: Int, kind: Int): Float = glyph(norm(style), tech, kind).w / 16f

    private fun norm(style: Int) = if (style <= 0 || style >= count) VOLTE else style

    /** Draws the glyph into a box of height [h] (its width is `h * aspect`) with its top left at the canvas origin. */
    fun draw(c: Canvas, style: Int, tech: Int, kind: Int, h: Float, color: Int, paint: Paint) {
        val g = glyph(norm(style), tech, kind)
        val s = h / 16f
        paint.style = Paint.Style.FILL
        paint.color = color
        c.save()
        c.scale(s, s)
        c.translate(-g.x0, 0f)
        c.drawPath(g.path, paint)
        c.restore()
    }
}

/** Minimal SVG path reader (M L H V C S Q T Z, absolute and relative), what the vector paths above use. */
internal object SvgPath {
    private val token = Regex("([MmLlHhVvCcSsQqTtZz])|([-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?)")

    fun parse(d: String): Path {
        val path = Path()
        val t = token.findAll(d).map { it.value }.toList()
        var i = 0
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var lx = 0f; var ly = 0f // last control point (for S / T)
        var prev = ' '
        var cmd = ' '
        fun num(): Float = t[i++].toFloat()
        while (i < t.size) {
            if (t[i][0].isLetter()) cmd = t[i++][0]
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    path.moveTo(x, y); cx = x; cy = y; sx = x; sy = y
                    cmd = if (rel) 'l' else 'L' // further pairs are lines
                    prev = 'M'
                }
                'L' -> { var x = num(); var y = num(); if (rel) { x += cx; y += cy }; path.lineTo(x, y); cx = x; cy = y; prev = 'L' }
                'H' -> { var x = num(); if (rel) x += cx; path.lineTo(x, cy); cx = x; prev = 'H' }
                'V' -> { var y = num(); if (rel) y += cy; path.lineTo(cx, y); cy = y; prev = 'V' }
                'C' -> {
                    var x1 = num(); var y1 = num(); var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    path.cubicTo(x1, y1, x2, y2, x, y); lx = x2; ly = y2; cx = x; cy = y; prev = 'C'
                }
                'S' -> {
                    var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x2 += cx; y2 += cy; x += cx; y += cy }
                    val x1 = if (prev == 'C') 2 * cx - lx else cx
                    val y1 = if (prev == 'C') 2 * cy - ly else cy
                    path.cubicTo(x1, y1, x2, y2, x, y); lx = x2; ly = y2; cx = x; cy = y; prev = 'C'
                }
                'Q' -> {
                    var x1 = num(); var y1 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy }
                    path.quadTo(x1, y1, x, y); lx = x1; ly = y1; cx = x; cy = y; prev = 'Q'
                }
                'T' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    val x1 = if (prev == 'Q') 2 * cx - lx else cx
                    val y1 = if (prev == 'Q') 2 * cy - ly else cy
                    path.quadTo(x1, y1, x, y); lx = x1; ly = y1; cx = x; cy = y; prev = 'Q'
                }
                'Z' -> { path.close(); cx = sx; cy = sy; prev = 'Z' }
                else -> return path
            }
        }
        return path
    }
}
