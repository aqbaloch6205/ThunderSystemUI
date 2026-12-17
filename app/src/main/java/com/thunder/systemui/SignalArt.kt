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
 *  0  | Stock  (the ROM's bars)  | Stock  (the exact AOSP vector)
 *  1  | iOS    (round bars)      | iOS    (filled segments)
 *  2  | One UI (square steps)    | Pixel  (filled wedge)
 *  3  | HyperOS (slim bars)      | One UI (thin arcs)
 *  4  | Dots   (rising dots)     | HyperOS (bold arcs)
 *  5  | Nothing (dot matrix)     | Nothing (dotted arcs)
 *  6  | Outline (hollow empties) | Outline (hollow segments)
 *  7  | Stairs  (staircase)      | Flat    (square-cap arcs)
 *  8  | Bubbles (growing dots)   | Ripple  (wide thin arcs)
 *  9  | Slant   (sheared bars)   | Blocks  (square pyramid)
 *  10 | Pixel   (AOSP wedge)     | Thunder (bolt under arcs)
 *  11 | Thunder (rising bolts)   | Chevron (sharp roofs)
 *  12 | Stack   (widening rows)  | Stack   (centred rows)
 *  13 | Diamonds                 | Halo    (half circles)
 *  14 | Radar   (quarter rings)  | Radio   (side waves)
 *  15 | Equalizer (centred bars) | Heart   (filling heart)
 *  16 | Ring    (four arcs)      | Target  (full circles)
 *  17 | Hive    (hexagons)       | Spokes  (sun rays)
 *  18 | Spikes  (sharp peaks)    | Surge   (bolt, side waves)
 *  19 | Bolt Bars                | Cut     (bolt cut from fan)
 *  20 | Storm   (one big bolt)   | Rainbow (thick tight arcs)
 *  21 | Pulse   (heartbeat line) | Wavy    (wavy lines)
 *  22 | Pyramid (four slices)    |
 *  23 | Candles (candlesticks)   |
 *  24 | Stars   (rising stars)   |
 *
 * IDS ARE APPEND-ONLY: they are stored in Settings.System and an older SystemUI process may still run an older copy
 * of this code (it only reloads when SystemUI restarts). New styles go at the END, an unknown id means Stock.
 *
 * An icon always has 4 levels: [level] 0..4 (0 = no signal, 4 = full).
 */
object SignalArt {
    const val STOCK = 0
    const val THUNDER_SIGNAL = 11 // the default style of a fresh install
    const val THUNDER_WIFI = 10
    const val COUNT = 25          // the biggest list (signal); use count(mobile)
    const val LEVELS = 4

    /** The slot SystemUI gives to the icon is 17.6 x 12.3 dp (the stock Wi-Fi vector), every style is drawn for that box. */
    const val BOX_W = 17.6f
    const val BOX_H = 12.3f

    private val SIGNAL_NAMES = arrayOf("Stock", "iOS", "One UI", "HyperOS", "Dots", "Nothing", "Outline", "Stairs", "Bubbles", "Slant", "Pixel", "Thunder", "Stack", "Diamonds", "Radar", "Equalizer", "Ring", "Hive", "Spikes", "Bolt Bars", "Storm", "Pulse", "Pyramid", "Candles", "Stars")
    private val WIFI_NAMES = arrayOf("Stock", "iOS", "Pixel", "One UI", "HyperOS", "Nothing", "Outline", "Flat", "Ripple", "Blocks", "Thunder", "Chevron", "Stack", "Halo", "Radio", "Heart", "Target", "Spokes", "Surge", "Cut", "Rainbow", "Wavy")

    fun count(mobile: Boolean): Int = if (mobile) SIGNAL_NAMES.size else WIFI_NAMES.size

    fun name(style: Int, mobile: Boolean): String {
        val names = if (mobile) SIGNAL_NAMES else WIFI_NAMES
        return names.getOrElse(style) { "Stock" }
    }

    /** Order of the tiles on the page: Stock, the Thunder family, then the rest by id. Ids never change. */
    fun order(mobile: Boolean): List<Int> {
        val first = if (mobile) listOf(STOCK, THUNDER_SIGNAL, 19, 20) else listOf(STOCK, THUNDER_WIFI, 18, 19)
        return first + (0 until count(mobile)).filter { it !in first }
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
        val mid = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.6f).toInt()) shl 24)
        p.isAntiAlias = true
        if (mobile) {
            when (style) {
                1 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.16f, 0.30f, 0.35f)     // iOS
                2 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.20f, 0.30f, 0.12f)     // One UI
                3 -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.105f, 0.34f, 0.5f)     // HyperOS
                4 -> dots(c, lv, w, h, color, dim, dimEmpty, p)
                5 -> matrix(c, lv, w, h, color, dim, dimEmpty, p)                        // Nothing
                6 -> outlineBars(c, lv, w, h, color, mid, dimEmpty, p)
                7 -> stairs(c, lv, w, h, color, dim, dimEmpty, p)
                8 -> bubbles(c, lv, w, h, color, dim, dimEmpty, p)
                9 -> slant(c, lv, w, h, color, dim, dimEmpty, p)
                10 -> wedge(c, lv, w, h, color, dim, dimEmpty, p)                        // Pixel
                11 -> thunderBars(c, lv, w, h, color, dim, dimEmpty, p)
                12 -> stack(c, lv, w, h, color, dim, dimEmpty, p, centred = false)
                13 -> diamonds(c, lv, w, h, color, dim, dimEmpty, p)
                14 -> radar(c, lv, w, h, color, dim, dimEmpty, p)
                15 -> equalizer(c, lv, w, h, color, dim, dimEmpty, p)
                16 -> ring(c, lv, w, h, color, dim, dimEmpty, p)
                17 -> hive(c, lv, w, h, color, dim, dimEmpty, p)
                18 -> spikes(c, lv, w, h, color, dim, dimEmpty, p)
                19 -> boltBars(c, lv, w, h, color, dim, dimEmpty, p)
                20 -> storm(c, lv, w, h, color, dim, dimEmpty, p)
                21 -> pulse(c, lv, w, h, color, dim, dimEmpty, p)
                22 -> pyramid(c, lv, w, h, color, dim, dimEmpty, p)
                23 -> candles(c, lv, w, h, color, dim, dimEmpty, p)
                24 -> stars(c, lv, w, h, color, dim, dimEmpty, p)
                else -> bars(c, lv, w, h, color, dim, dimEmpty, p, 0.19f, 0.42f, 0.5f)   // Stock: thick round bars
            }
        } else {
            when (style) {
                1 -> segments(c, lv, w, h, color, dim, dimEmpty, p)                      // iOS
                2 -> pixelWedge(c, lv, w, h, color, dim, dimEmpty, p)                    // Pixel
                3 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.13f, 0.09f, 100f, 1f / 3f)    // One UI
                4 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.17f, 0.15f, 84f, 0.42f)       // HyperOS
                5 -> dotArcs(c, lv, w, h, color, dim, dimEmpty, p)                       // Nothing
                6 -> segments(c, lv, w, h, color, mid, dimEmpty, p, outline = true)
                7 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.14f, 0.11f, 90f, 1f / 3f, round = false)
                8 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.06f, 0.07f, 140f, 0.3f)
                9 -> blocks(c, lv, w, h, color, dim, dimEmpty, p)
                10 -> thunderWifi(c, lv, w, h, color, dim, dimEmpty, p)
                11 -> chevrons(c, lv, w, h, color, dim, dimEmpty, p)
                12 -> stack(c, lv, w, h, color, dim, dimEmpty, p, centred = true)
                13 -> fan(c, lv, w, h, color, dim, dimEmpty, p, 0.11f, 0.12f, 180f, 0.4f)   // Halo
                14 -> radio(c, lv, w, h, color, dim, dimEmpty, p)
                15 -> heart(c, lv, w, h, color, dim, dimEmpty, p)
                16 -> target(c, lv, w, h, color, dim, dimEmpty, p)
                17 -> spokes(c, lv, w, h, color, dim, dimEmpty, p)
                18 -> surge(c, lv, w, h, color, dim, dimEmpty, p)
                19 -> cut(c, lv, w, h, color, dim, dimEmpty, p)
                20 -> rainbow(c, lv, w, h, color, dim, dimEmpty, p)
                21 -> wavy(c, lv, w, h, color, dim, dimEmpty, p)
                else -> stockWifi(c, lv, w, h, color, dim, dimEmpty, p)                  // Stock: the exact AOSP vector
            }
        }
    }

    /**
     * Both SIMs in one icon, built to match the picked style:
     *  - Storm, Ring, Radar, Stack: two small copies side by side (SIM 1 left, SIM 2 right);
     *  - Equalizer, Spikes: mirrored, SIM 1 grows up and SIM 2 grows down from a middle line;
     *  - all others (also Pulse, Pyramid, Candles, Stars): the style itself for SIM 1, and under it a row of the style's own shape for SIM 2.
     */
    fun drawStacked(c: Canvas, style: Int, sim1: Int, sim2: Int, w: Float, h: Float, color: Int, dimEmpty: Boolean, p: Paint) {
        val off = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.32f).toInt()) shl 24)
        p.isAntiAlias = true
        when (style) {
            12, 14, 16, 20 -> {
                val half = w * 0.46f
                val ih = if (style == 20) h else if (style == 16) h * 0.64f else h * 0.72f // ring is as wide as it is high
                c.save()
                c.translate(0f, (h - ih) / 2f)
                draw(c, style, true, sim1, half, ih, color, dimEmpty, p)
                c.translate(w - half, 0f)
                draw(c, style, true, sim2, half, ih, color, dimEmpty, p)
                c.restore()
            }
            15, 18 -> mirrored(c, style == 18, sim1, sim2, w, h, color, off, dimEmpty, p)
            else -> {
                draw(c, style, true, sim1, w, h * 0.66f, color, dimEmpty, p)
                secondRow(c, style, sim2, w, h, color, off, dimEmpty, p)
            }
        }
    }

    private fun mirrored(c: Canvas, peaks: Boolean, sim1: Int, sim2: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val step = w / LEVELS
        val bw = if (peaks) step else w * 0.15f
        val gap = (w - bw * LEVELS) / (LEVELS - 1)
        val mid = h / 2f
        val space = h * 0.05f
        for (i in 0 until LEVELS) {
            val x = i * (bw + gap)
            val len = (mid - space) * (0.45f + 0.55f * i / (LEVELS - 1))
            for (up in listOf(true, false)) {
                val lit = i < (if (up) sim1 else sim2)
                if (!lit && !dimEmpty) continue
                p.color = if (lit) on else off
                val base = if (up) mid - space else mid + space
                val tip = if (up) base - len else base + len
                if (peaks) {
                    path.reset()
                    path.moveTo(x, base)
                    path.lineTo(x + bw / 2f, tip)
                    path.lineTo(x + bw, base)
                    path.close()
                    c.drawPath(path, p)
                } else {
                    rect.set(x, minOf(base, tip), x + bw, maxOf(base, tip))
                    c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
                }
            }
        }
    }

    /** SIM 2 under the style: 4 marks in the style's shape, in the same columns as the icon above. */
    private fun secondRow(c: Canvas, style: Int, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val top = h * 0.76f
        val rh = h - top
        val cy = top + rh / 2f
        val topH = h * 0.66f // height the first SIM was drawn in
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.style = Paint.Style.FILL
            p.color = if (lit) on else off
            // column of bar styles: width fraction [f]
            fun colX(f: Float) = i * (w * f + (w - w * f * LEVELS) / (LEVELS - 1))
            fun block(x: Float, bw: Float, radius: Float) {
                rect.set(x, top, x + bw, h)
                c.drawRoundRect(rect, radius, radius, p)
            }
            fun lean(x: Float, bw: Float, k: Float) {
                path.reset()
                path.moveTo(x + k, top)
                path.lineTo(x + bw, top)
                path.lineTo(x + bw - k, h)
                path.lineTo(x, h)
                path.close()
                c.drawPath(path, p)
            }
            when (style) {
                1 -> block(colX(0.16f), w * 0.16f, w * 0.16f * 0.35f)           // iOS
                2 -> block(colX(0.20f), w * 0.20f, w * 0.20f * 0.12f)           // One UI
                3 -> block(colX(0.105f), w * 0.105f, w * 0.105f * 0.5f)         // HyperOS
                4, 5 -> {                                                       // Dots, Nothing: a row of dots
                    val r = rh / 2f
                    val edge = if (style == 4) minOf(w / 9.2f, topH * 0.2f) else minOf(w / 9.6f, topH / 9.6f)
                    val dot = if (style == 4) r else minOf(edge * 1.3f, r)
                    c.drawCircle(edge + i * (w - 2 * edge) / (LEVELS - 1), cy, dot, p)
                }
                6 -> {                                                          // Outline: hollow while unlit
                    val bw = w * 0.19f
                    rect.set(colX(0.19f), top, colX(0.19f) + bw, h)
                    if (!lit) {
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = rh * 0.22f
                        p.color = (on and 0x00FFFFFF) or ((((on ushr 24) * 0.6f).toInt()) shl 24)
                        rect.inset(rh * 0.11f, rh * 0.11f)
                    }
                    c.drawRoundRect(rect, rh * 0.3f, rh * 0.3f, p)
                    p.style = Paint.Style.FILL
                }
                7, 10 -> block(i * w / LEVELS + w * 0.01f, w / LEVELS - w * 0.02f, 0f) // Stairs, Pixel: one strip
                8, 13 -> {                                                      // Bubbles, Diamonds
                    val big = if (style == 8) minOf(topH * 0.22f, w * 0.12f) else minOf(topH * 0.27f, w * 0.15f)
                    val small = big * (if (style == 8) 0.5f else 0.55f)
                    val x = small + i * (w - small - big) / (LEVELS - 1)
                    val r = rh / 2f * (0.7f + 0.1f * i)
                    if (style == 8) {
                        c.drawCircle(x, cy, r, p)
                    } else {
                        path.reset()
                        path.moveTo(x, cy - rh / 2f)
                        path.lineTo(x + rh / 2f, cy)
                        path.lineTo(x, cy + rh / 2f)
                        path.lineTo(x - rh / 2f, cy)
                        path.close()
                        c.drawPath(path, p)
                    }
                }
                9 -> lean(colX(0.21f), w * 0.21f, rh * 0.3f)                    // Slant
                11 -> lean(colX(0.24f), w * 0.24f, rh * 0.6f)                   // Thunder: bolt strokes
                19 -> lean(w * 0.30f + i * (w * 0.14f + w * 0.14f / 3f), w * 0.14f, rh * 0.4f) // Bolt Bars
                17 -> {                                                         // Hive
                    val r = minOf(w / 6.5f, topH / 2.6f)
                    val x = (w - 6.5f * r) / 2f + r + i * 1.5f * r
                    val q = rh / 2f
                    val e = q * 1.1f
                    path.reset()
                    path.moveTo(x - e, cy)
                    path.lineTo(x - e / 2f, cy - q)
                    path.lineTo(x + e / 2f, cy - q)
                    path.lineTo(x + e, cy)
                    path.lineTo(x + e / 2f, cy + q)
                    path.lineTo(x - e / 2f, cy + q)
                    path.close()
                    c.drawPath(path, p)
                }
                21 -> {                                                         // Pulse: one small peak per column
                    val bw = w / LEVELS * 0.8f
                    val x = i * w / LEVELS + (w / LEVELS - bw) / 2f
                    val sw = rh * 0.26f
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = sw
                    p.strokeCap = Paint.Cap.ROUND
                    p.strokeJoin = Paint.Join.ROUND
                    path.reset()
                    path.moveTo(x + sw / 2f, cy)
                    path.lineTo(x + bw * 0.3f, cy)
                    path.lineTo(x + bw * 0.5f, top + sw / 2f)
                    path.lineTo(x + bw * 0.7f, h - sw / 2f)
                    path.lineTo(x + bw - sw / 2f, cy)
                    c.drawPath(path, p)
                    p.style = Paint.Style.FILL
                }
                22 -> {                                                         // Pyramid: a small triangle per column
                    val bw = w / LEVELS * 0.82f
                    val x = i * w / LEVELS + (w / LEVELS - bw) / 2f
                    path.reset()
                    path.moveTo(x, h)
                    path.lineTo(x + bw / 2f, top)
                    path.lineTo(x + bw, h)
                    path.close()
                    c.drawPath(path, p)
                }
                23 -> {                                                         // Candles: body and wick
                    val bw = w * 0.17f
                    val x = colX(0.17f)
                    val wick = bw * 0.24f
                    rect.set(x + (bw - wick) / 2f, top, x + (bw + wick) / 2f, h)
                    c.drawRect(rect, p)
                    rect.set(x, top + rh * 0.18f, x + bw, h - rh * 0.18f)
                    c.drawRoundRect(rect, bw * 0.2f, bw * 0.2f, p)
                }
                24 -> {                                                         // Stars: a small star per column
                    val r = rh / 2f * (0.8f + 0.07f * i)
                    val big = minOf(topH * 0.5f, w * 0.14f)
                    val small = big * 0.55f
                    val cx = small + i * (w - small - big) / (LEVELS - 1)
                    path.reset()
                    for (k in 0 until 10) {
                        val rr = if (k % 2 == 0) r else r * 0.45f
                        val a = Math.toRadians(k * 36.0 - 90.0)
                        val px = cx + rr * Math.cos(a).toFloat()
                        val py = cy + rr * Math.sin(a).toFloat() + r * 0.06f
                        if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    path.close()
                    c.drawPath(path, p)
                }
                else -> block(colX(0.19f), w * 0.19f, rh * 0.45f)               // Stock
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


    /** Bars that are only an outline while unlit. */
    private fun outlineBars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, mid: Int, dimEmpty: Boolean, p: Paint) {
        val n = LEVELS
        val bw = w * 0.19f
        val gap = (w - bw * n) / (n - 1)
        val sw = bw * 0.28f
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            val top = h - h * (0.30f + 0.70f * i / (n - 1))
            val x = i * (bw + gap)
            if (lit) {
                p.style = Paint.Style.FILL
                p.color = on
                rect.set(x, top, x + bw, h)
                c.drawRoundRect(rect, bw * 0.3f, bw * 0.3f, p)
            } else {
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.color = mid
                rect.set(x + sw / 2f, top + sw / 2f, x + bw - sw / 2f, h - sw / 2f)
                c.drawRoundRect(rect, bw * 0.25f, bw * 0.25f, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    /** One staircase silhouette, lit from the left like the wedge. */
    private fun stairs(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.1f
        val i = sw / 2f
        val bw = w - sw
        val bh = h - sw
        path.reset()
        path.moveTo(i, h - i)
        path.lineTo(i, i + bh * 0.75f)
        path.lineTo(i + bw * 0.25f, i + bh * 0.75f)
        path.lineTo(i + bw * 0.25f, i + bh * 0.5f)
        path.lineTo(i + bw * 0.5f, i + bh * 0.5f)
        path.lineTo(i + bw * 0.5f, i + bh * 0.25f)
        path.lineTo(i + bw * 0.75f, i + bh * 0.25f)
        path.lineTo(i + bw * 0.75f, i)
        path.lineTo(i + bw, i)
        path.lineTo(i + bw, h - i)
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

    /** Four round dots that grow while they climb from bottom left to top right. */
    private fun bubbles(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val f = floatArrayOf(0.5f, 0.68f, 0.84f, 1f)
        val rMax = minOf(h * 0.22f, w * 0.12f)
        val r0 = rMax * f[0]
        val dx = (w - r0 - rMax) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = rMax * f[i]
            val y = (h - r0) + (rMax - (h - r0)) * i / (LEVELS - 1)
            c.drawCircle(r0 + i * dx, y, r, p)
        }
    }

    /** Bars leaning to the right. */
    private fun slant(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeJoin = Paint.Join.ROUND
        val n = LEVELS
        val shear = 0.22f
        val sw = h * 0.05f
        p.strokeWidth = sw
        val uw = w - shear * h - sw
        val bw = uw * 0.2f
        val gap = (uw - bw * n) / (n - 1)
        for (i in 0 until n) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val bh = (h - sw) * (0.36f + 0.64f * i / (n - 1))
            val x0 = sw / 2f + i * (bw + gap)
            val yb = h - sw / 2f
            val k = bh * shear
            path.reset()
            path.moveTo(x0, yb)
            path.lineTo(x0 + bw, yb)
            path.lineTo(x0 + bw + k, yb - bh)
            path.lineTo(x0 + k, yb - bh)
            path.close()
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
        p.strokeJoin = Paint.Join.MITER
    }

    /** Wi-Fi as a fan of little squares: rows of 1, 3, 5, 7 (bottom to top). */
    private fun blocks(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val cell = minOf(w / 7f, h / 4f)
        val side = cell * 0.78f
        for (row in 0 until LEVELS) {
            val lit = lv >= row + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val count = 2 * row + 1
            val x0 = (w - count * cell) / 2f + (cell - side) / 2f
            val y = h - (row + 1) * cell + (cell - side) / 2f
            for (j in 0 until count) {
                rect.set(x0 + j * cell, y, x0 + j * cell + side, y + side)
                c.drawRoundRect(rect, side * 0.22f, side * 0.22f, p)
            }
        }
    }

    // ---- newer styles ----------------------------------------------------------------------------------------------

    /** A lightning bolt that fills the box (x, y, bw, bh). */
    private fun bolt(x: Float, y: Float, bw: Float, bh: Float) {
        path.reset()
        path.moveTo(x + bw * 0.58f, y)
        path.lineTo(x, y + bh * 0.58f)
        path.lineTo(x + bw * 0.42f, y + bh * 0.58f)
        path.lineTo(x + bw * 0.30f, y + bh)
        path.lineTo(x + bw, y + bh * 0.38f)
        path.lineTo(x + bw * 0.55f, y + bh * 0.38f)
        path.lineTo(x + bw * 0.80f, y)
        path.close()
    }

    /** Four bolts, each taller than the one before. */
    private fun thunderBars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val bw = w * 0.24f
        val gap = (w - bw * LEVELS) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val bh = h * (0.52f + 0.48f * i / (LEVELS - 1))
            bolt(i * (bw + gap), h - bh, bw, bh)
            c.drawPath(path, p)
        }
    }

    /** A bolt (level 1) under three arcs (levels 2..4). */
    private fun thunderWifi(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.11f
        val cx = w / 2f
        val cy = h * 0.8f
        val span = 100f
        val maxR = cy - sw / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            bolt(cx - h * 0.17f, h * 0.52f, h * 0.34f, h * 0.48f)
            c.drawPath(path, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = maxR - h * 0.17f * (3 - k)
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, 270f - span / 2f, span, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** Four rows that get wider towards the top, lit from the bottom. */
    private fun stack(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint, centred: Boolean) {
        p.style = Paint.Style.FILL
        val bh = h * 0.18f
        val gap = (h - bh * LEVELS) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val bw = w * (0.25f + 0.25f * i)
            val x = if (centred) (w - bw) / 2f else w - bw
            val y = h - bh - i * (bh + gap)
            rect.set(x, y, x + bw, y + bh)
            c.drawRoundRect(rect, bh / 2f, bh / 2f, p)
        }
    }

    /** Four diamonds that grow while they climb. */
    private fun diamonds(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val rMax = minOf(h * 0.27f, w * 0.15f)
        val r0 = rMax * 0.55f
        val dx = (w - r0 - rMax) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = r0 + (rMax - r0) * i / (LEVELS - 1)
            val x = r0 + i * dx
            val y = (h - r0) + (rMax - (h - r0)) * i / (LEVELS - 1)
            path.reset()
            path.moveTo(x, y - r)
            path.lineTo(x + r, y)
            path.lineTo(x, y + r)
            path.lineTo(x - r, y)
            path.close()
            c.drawPath(path, p)
        }
    }

    // ---- newer styles ------------------------------------------------------------------------------------------------

    /** A heartbeat line, lit from the left up to the level. */
    private fun pulse(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.14f
        val xs = floatArrayOf(0f, .2f, .3f, .42f, .52f, .64f, .74f, .82f, .9f, 1f)
        val ys = floatArrayOf(.5f, .5f, .1f, .9f, .5f, .5f, .28f, .72f, .5f, .5f)
        path.reset()
        for (i in xs.indices) {
            val x = sw / 2f + (w - sw) * xs[i]
            val y = sw / 2f + (h - sw) * ys[i]
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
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
        p.style = Paint.Style.FILL
    }

    /** A triangle cut in four slices, lit from the bottom. */
    private fun pyramid(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val gap = h * 0.05f
        for (k in 0 until LEVELS) {
            val lit = k < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val yTop = h * (LEVELS - 1 - k) / LEVELS
            val yBot = h * (LEVELS - k) / LEVELS - (if (k == 0) 0f else gap)
            val wt = w * yTop / h
            val wb = w * yBot / h
            path.reset()
            path.moveTo((w - wt) / 2f, yTop)
            path.lineTo((w + wt) / 2f, yTop)
            path.lineTo((w + wb) / 2f, yBot)
            path.lineTo((w - wb) / 2f, yBot)
            path.close()
            c.drawPath(path, p)
        }
    }

    /** Four candlesticks that climb: a body and a thin wick each. */
    private fun candles(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val bw = w * 0.17f
        val gap = (w - bw * LEVELS) / (LEVELS - 1)
        val wick = bw * 0.24f
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = i * (bw + gap)
            val yt = h * (0.50f - 0.13f * i)
            val yb = h * (0.88f - 0.10f * i)
            rect.set(x + (bw - wick) / 2f, maxOf(0f, yt - h * 0.1f), x + (bw + wick) / 2f, minOf(h, yb + h * 0.1f))
            c.drawRect(rect, p)
            rect.set(x, yt, x + bw, yb)
            c.drawRoundRect(rect, bw * 0.2f, bw * 0.2f, p)
        }
    }

    /** Four stars that grow from the bottom left to the top right. */
    private fun stars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val rMax = minOf(h * 0.5f, w * 0.14f)
        val r0 = rMax * 0.55f
        val dx = (w - r0 - rMax) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = r0 + (rMax - r0) * i / (LEVELS - 1)
            val cx = r0 + i * dx
            val cy = (h - r) + (rMax - (h - r)) * i / (LEVELS - 1)
            path.reset()
            for (k in 0 until 10) {
                val rr = if (k % 2 == 0) r else r * 0.45f
                val a = Math.toRadians(k * 36.0 - 90.0)
                val px = cx + rr * Math.cos(a).toFloat()
                val py = cy + rr * Math.sin(a).toFloat() + r * 0.06f
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            c.drawPath(path, p)
        }
    }

    /** A half disc and three thick arcs that touch each other, like a rainbow. */
    private fun rainbow(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val cx = w / 2f
        val big = minOf(h, w / 2f) / 1.1f
        val sw = big * 0.2f
        val radii = floatArrayOf(big * 0.28f, big * 0.55f, big * 0.78f, big)
        for (k in 0 until LEVELS) {
            val lit = k < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = radii[k]
            if (k == 0) {
                p.style = Paint.Style.FILL
                rect.set(cx - r, h - r, cx + r, h + r)
                c.drawArc(rect, 180f, 180f, true, p)
            } else {
                p.style = Paint.Style.STROKE
                p.strokeWidth = sw
                p.strokeCap = Paint.Cap.BUTT
                rect.set(cx - r, h - r, cx + r, h + r)
                c.drawArc(rect, 180f, 180f, false, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    /** A dot and three wavy lines that get longer. */
    private fun wavy(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.11f
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            if (i == 0) {
                p.style = Paint.Style.FILL
                c.drawCircle(w / 2f, h - h * 0.11f, h * 0.11f, p)
                continue
            }
            val y = h * (0.88f - 0.26f * i) - h * 0.02f
            val lw = w * (0.25f + 0.25f * i)
            val seg = h * 0.3f
            val n = maxOf(2, (lw / seg).toInt() / 2 * 2)
            val sx = (w - n * seg) / 2f
            val amp = h * 0.09f
            path.reset()
            path.moveTo(sx, y)
            for (j in 0 until n) path.quadTo(sx + seg * (j + 0.5f), y + (if (j % 2 == 0) -amp else amp) * 2f, sx + seg * (j + 1), y)
            p.style = Paint.Style.STROKE
            p.strokeWidth = sw
            p.strokeCap = Paint.Cap.ROUND
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
    }

    /** Quarter rings around the bottom right corner of a centred square. */
    private fun radar(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val side = minOf(w, h)
        val cx = (w + side) / 2f
        val band = side * 0.17f
        val gap = (side - band * LEVELS) / (LEVELS - 1)
        for (k in 0 until LEVELS) {
            val lit = k < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val rIn = if (k == 0) 0f else k * (band + gap)
            val rOut = k * (band + gap) + band
            sector(cx, h, rIn, rOut, 180f, 90f)
            c.drawPath(path, p)
        }
    }

    /** Wi-Fi as a dot under three pointed roofs. */
    private fun chevrons(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.12f
        val dot = h * 0.11f
        val cx = w / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, h - dot, dot, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val half = (w / 2f - sw / 2f) * (0.34f + 0.33f * (k - 1))
            val top = sw / 2f + h * 0.22f * (3 - k)
            val rise = half * 0.48f
            path.reset()
            path.moveTo(cx - half, top + rise)
            path.lineTo(cx, top)
            path.lineTo(cx + half, top + rise)
            c.drawPath(path, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
        p.strokeJoin = Paint.Join.MITER
    }

    /** Four pills of growing height, centred vertically. */
    private fun equalizer(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val bw = w * 0.15f
        val gap = (w - bw * LEVELS) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val bh = h * (0.34f + 0.66f * i / (LEVELS - 1))
            val x = i * (bw + gap)
            rect.set(x, (h - bh) / 2f, x + bw, (h + bh) / 2f)
            c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
        }
    }

    /** A circle in four pieces, lit clockwise from the top. */
    private fun ring(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.2f
        val r = (h - sw) / 2f
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        rect.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            c.drawArc(rect, -90f + 90f * i + 22f, 46f, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** Four honeycomb cells in a zigzag. */
    private fun hive(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val r = minOf(w / 6.5f, h / 2.6f)
        val half = r * 0.866f
        val x0 = (w - 6.5f * r) / 2f + r
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = x0 + i * 1.5f * r
            val y = h / 2f + (if (i % 2 == 0) half / 2f else -half / 2f)
            val s = 0.86f
            path.reset()
            path.moveTo(x - r * s, y)
            path.lineTo(x - r * s / 2f, y - half * s)
            path.lineTo(x + r * s / 2f, y - half * s)
            path.lineTo(x + r * s, y)
            path.lineTo(x + r * s / 2f, y + half * s)
            path.lineTo(x - r * s / 2f, y + half * s)
            path.close()
            c.drawPath(path, p)
        }
    }

    /** Four sharp peaks of growing height. */
    private fun spikes(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val bw = w * 0.25f
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = i * bw
            path.reset()
            path.moveTo(x, h)
            path.lineTo(x + bw / 2f, h - h * (0.4f + 0.6f * i / (LEVELS - 1)))
            path.lineTo(x + bw, h)
            path.close()
            c.drawPath(path, p)
        }
    }

    /** A centre dot (level 1) with three waves on both sides. */
    private fun radio(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.1f
        val cx = w / 2f
        val cy = h / 2f
        val maxR = w / 2f - sw / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, cy, h * 0.13f, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = maxR * (0.4f + 0.3f * (k - 1))
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, -35f, 70f, false, p)
            c.drawArc(rect, 145f, 70f, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** A heart that fills from the bottom. */
    private fun heart(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val hw = minOf(w, h * 1.2f)
        val x = (w - hw) / 2f
        path.reset()
        path.moveTo(x + hw * 0.5f, h)
        path.cubicTo(x - hw * 0.2f, h * 0.55f, x + hw * 0.05f, 0f, x + hw * 0.28f, 0f)
        path.cubicTo(x + hw * 0.4f, 0f, x + hw * 0.48f, h * 0.1f, x + hw * 0.5f, h * 0.2f)
        path.cubicTo(x + hw * 0.52f, h * 0.1f, x + hw * 0.6f, 0f, x + hw * 0.72f, 0f)
        path.cubicTo(x + hw * 0.95f, 0f, x + hw * 1.2f, h * 0.55f, x + hw * 0.5f, h)
        path.close()
        p.style = Paint.Style.FILL
        if (dimEmpty) {
            p.color = off
            c.drawPath(path, p)
        }
        if (lv > 0) {
            c.save()
            c.clipRect(0f, h - h * lv / LEVELS, w, h)
            p.color = on
            c.drawPath(path, p)
            c.restore()
        }
    }

    /** A dot (level 1) inside three full circles. */
    private fun target(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.075f
        val cx = w / 2f
        val cy = h / 2f
        val maxR = (h - sw) / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            c.drawCircle(cx, cy, h * 0.11f, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            c.drawCircle(cx, cy, maxR * (0.5f + 0.25f * (k - 1)), p)
        }
        p.style = Paint.Style.FILL
    }

    /** Four rays above a dot, lit from left to right. */
    private fun spokes(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.15f
        val dot = h * 0.12f
        val cx = w / 2f
        val cy = h - dot
        val r = minOf(cy - sw / 2f, (w / 2f - sw / 2f) / 0.891f)   // 0.891 = cos 27, the outer rays
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            p.style = Paint.Style.FILL
            c.drawCircle(cx, cy, dot, p)
        }
        p.style = Paint.Style.STROKE
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val a = Math.toRadians(207.0 + 42.0 * i)
            val cos = Math.cos(a).toFloat()
            val sin = Math.sin(a).toFloat()
            c.drawLine(cx + r * 0.45f * cos, cy + r * 0.45f * sin, cx + r * cos, cy + r * sin, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** Round bars with a small bolt in the empty top left corner. */
    private fun boltBars(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        val bw = w * 0.14f
        val gap = (w * 0.70f - bw * LEVELS) / (LEVELS - 1)
        for (i in 0 until LEVELS) {
            val lit = i < lv
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val x = w * 0.30f + i * (bw + gap)
            rect.set(x, h - h * (0.40f + 0.60f * i / (LEVELS - 1)), x + bw, h)
            c.drawRoundRect(rect, bw / 2f, bw / 2f, p)
        }
        p.color = if (lv > 0) on else off
        bolt(0f, 0f, w * 0.27f, h * 0.62f)
        c.drawPath(path, p)
    }

    /** One big bolt that fills from the bottom. */
    private fun storm(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        p.style = Paint.Style.FILL
        bolt(w / 2f - h * 0.38f, 0f, h * 0.76f, h)
        if (dimEmpty) {
            p.color = off
            c.drawPath(path, p)
        }
        if (lv > 0) {
            c.save()
            c.clipRect(0f, h - h * lv / LEVELS, w, h)
            p.color = on
            c.drawPath(path, p)
            c.restore()
        }
    }

    /** A tall bolt (level 1) with three waves on both sides. */
    private fun surge(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val sw = h * 0.09f
        val cx = w / 2f
        val cy = h / 2f
        val maxR = w / 2f - sw / 2f
        p.style = Paint.Style.FILL
        if (lv >= 1 || dimEmpty) {
            p.color = if (lv >= 1) on else off
            bolt(cx - h * 0.25f, 0f, h * 0.5f, h)
            c.drawPath(path, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = Paint.Cap.ROUND
        for (k in 1..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            val r = maxR * (0.5f + 0.25f * (k - 1))
            rect.set(cx - r, cy - r, cx + r, cy + r)
            c.drawArc(rect, -35f, 70f, false, p)
            c.drawArc(rect, 145f, 70f, false, p)
        }
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
    }

    /** The filled fan with a bolt shaped hole in it. */
    private fun cut(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        c.save()
        bolt(w / 2f - h * 0.21f, h * 0.18f, h * 0.42f, h * 0.74f)
        c.clipOutPath(path)
        pixelWedge(c, lv, w, h, on, off, dimEmpty, p)
        c.restore()
    }

    // ---- Wi-Fi -----------------------------------------------------------------------------------------------------

    // The stock Wi-Fi icon of the ROM (vector 17.65 x 12.25, group translate -2.75/-1.75): a cap and three bands,
    // piece k is lit from level k+1. The outer band is drawn dim in the stock file too.
    private val STOCK_WIFI_DATA = arrayOf(
        "M11 11.75c0.36 0 0.7 0.08 1 0.21 0.18 0.08 0.27 0.12 0.35 0.24 0.06 0.09 0.1 0.26 0.07 0.36-0.02 0.14-0.1 0.24-0.28 0.43l-0.55 0.6c-0.2 0.23-0.3 0.34-0.43 0.39-0.1 0.03-0.22 0.03-0.32 0-0.12-0.04-0.23-0.16-0.43-0.39L9.86 13C9.7 12.8 9.6 12.7 9.58 12.56c-0.02-0.1 0.01-0.27 0.07-0.36 0.08-0.12 0.17-0.16 0.34-0.24 0.31-0.13 0.65-0.21 1.01-0.21Z",
        "M11 8.5c1.2 0 2.31 0.37 3.23 1 0.2 0.13 0.3 0.2 0.36 0.31 0.04 0.1 0.06 0.23 0.04 0.34-0.03 0.12-0.12 0.23-0.3 0.43l-0.34 0.37c-0.19 0.2-0.28 0.3-0.37 0.35-0.1 0.04-0.16 0.05-0.27 0.04-0.1-0.01-0.25-0.1-0.55-0.27-0.53-0.3-1.14-0.47-1.8-0.47-0.65 0-1.27 0.17-1.8 0.47-0.3 0.17-0.45 0.26-0.55 0.27-0.1 0.01-0.17 0-0.26-0.04-0.1-0.04-0.2-0.15-0.38-0.35l-0.33-0.37c-0.19-0.2-0.28-0.3-0.3-0.43C7.34 10.05 7.36 9.9 7.4 9.8 7.47 9.7 7.57 9.63 7.77 9.5 8.7 8.87 9.8 8.5 11 8.5Z",
        "M11 5.25c2.04 0 3.91 0.68 5.42 1.82 0.2 0.15 0.3 0.23 0.36 0.34 0.04 0.1 0.06 0.22 0.03 0.33-0.03 0.12-0.12 0.22-0.3 0.43l-0.34 0.37c-0.2 0.2-0.29 0.31-0.39 0.35-0.1 0.05-0.18 0.05-0.28 0.04-0.11-0.03-0.24-0.12-0.5-0.3-1.12-0.8-2.5-1.28-4-1.28S8.12 7.83 7 8.63C6.73 8.81 6.6 8.9 6.5 8.93c-0.1 0.01-0.18 0-0.28-0.04-0.1-0.04-0.2-0.14-0.38-0.35L5.5 8.17c-0.19-0.2-0.28-0.3-0.31-0.43C5.17 7.64 5.18 7.5 5.22 7.4 5.27 7.3 5.38 7.22 5.58 7.07 7.08 5.93 8.96 5.25 11 5.25Z",
        "M11 2c2.88 0 5.52 1 7.6 2.65 0.21 0.16 0.32 0.24 0.37 0.36 0.04 0.1 0.05 0.22 0.02 0.32-0.03 0.12-0.12 0.22-0.3 0.43l-0.34 0.37c-0.2 0.2-0.28 0.31-0.39 0.35-0.1 0.04-0.19 0.05-0.3 0.03-0.1-0.02-0.22-0.12-0.46-0.3C15.48 4.89 13.33 4.1 11 4.1S6.52 4.89 4.8 6.2C4.57 6.4 4.45 6.5 4.33 6.52c-0.1 0.02-0.2 0.01-0.29-0.03-0.1-0.04-0.2-0.14-0.39-0.35L3.32 5.76C3.13 5.56 3.04 5.45 3 5.33 2.98 5.23 2.99 5.1 3.04 5c0.05-0.12 0.15-0.2 0.35-0.36C5.5 2.99 8.13 2 11 2Z"
    )

    private val stockWifiPaths: Array<Path>? by lazy {
        try {
            Array(STOCK_WIFI_DATA.size) { i ->
                androidx.core.graphics.PathParser.createPathFromPathData(STOCK_WIFI_DATA[i]).also { it.offset(-2.75f, -1.75f) }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun stockWifi(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint) {
        val pieces = stockWifiPaths
        if (pieces == null) {   // could not parse: the plain fan, so there is always an icon
            fan(c, lv, w, h, on, off, dimEmpty, p, 0.13f, 0.10f, 90f, 1f / 3f)
            return
        }
        val s = minOf(w / 17.65f, h / 12.25f)
        c.save()
        c.translate((w - 17.65f * s) / 2f, (h - 12.25f * s) / 2f)
        c.scale(s, s)
        p.style = Paint.Style.FILL
        for (k in pieces.indices) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            c.drawPath(pieces[k], p)
        }
        c.restore()
    }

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
    private fun fan(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint, swF: Float, dotF: Float, span: Float, ringStart: Float, round: Boolean = true) {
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
            if (round) c.drawCircle(cx, cy, dot, p) else c.drawRect(cx - dot, cy - dot, cx + dot, cy + dot, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
        p.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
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
    private fun segments(c: Canvas, lv: Int, w: Float, h: Float, on: Int, off: Int, dimEmpty: Boolean, p: Paint, outline: Boolean = false) {
        val s = h * 0.07f
        val span = 96f
        val cx = w / 2f
        val cy = h - s / 2f
        val sinH = Math.sin(Math.toRadians(span / 2.0)).toFloat()
        val r = minOf(cy, (w / 2f - s / 2f) / sinH)
        val a0 = 0.26f * r
        val g = 0.10f * r
        val bw = (r - a0 - 3 * g) / 3f
        p.style = Paint.Style.FILL_AND_STROKE
        p.strokeWidth = s
        p.strokeJoin = Paint.Join.ROUND
        for (k in 0..3) {
            val lit = lv >= k + 1
            if (!lit && !dimEmpty) continue
            p.color = if (lit) on else off
            // outline mode: unlit segments are only a line (the path is already inset by half a stroke)
            p.style = if (!lit && outline) Paint.Style.STROKE else Paint.Style.FILL_AND_STROKE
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
        val dr = h * 0.085f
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
