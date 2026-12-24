package com.thunder.systemui

import android.content.ContentResolver
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings

/**
 * Quick settings tile styles (v75q). One place for the look, used by the shade skin (hook/ThunderSkin.kt, runs inside SystemUI)
 * and by the settings page (preview chips), so both always match.
 *
 * Settings.System keys (read live, no restart):
 *  - `thunder_qs_style`   ids below, default 0 (Vivo). Ids are append-only.
 *  - `thunder_qs_titles`  0 / 1, default 1: name under every 1x1 tile.
 *  - `thunder_qs_big_top` 0 / 1, default 1: Wi-Fi + mobile data as two big tiles on top (vivo control centre).
 */
object QsStyles {
    // Ids are append-only (they are saved). v85 re-used four old ids for new looks:
    // 1 Thunder -> Neon, 3 Square -> Leaf, 6 Outline -> Gem, 7 Flat -> Candy.
    const val VIVO = 0
    const val NEON = 1
    const val ROUND = 2
    const val LEAF = 3
    const val IOS = 4
    const val SQUIRCLE = 5
    const val GEM = 6
    const val CANDY = 7
    const val COUNT = 8

    val NAMES = arrayOf("Vivo", "Neon", "Circle", "Leaf", "iOS", "Squircle", "Gem", "Candy")

    /** The order the settings page shows them in. */
    val ORDER = intArrayOf(IOS, VIVO, ROUND, SQUIRCLE, NEON, LEAF, GEM, CANDY)

    /** Set by the shade skin on a light system theme. */
    var light = false

    /** The user's colours for a tile that is on (0 = the style's own). */
    var onColor = 0
    var onIcon = 0

    /** Dark ink on a bright colour, white on a dark one. */
    fun contrast(c: Int): Int {
        val l = 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)
        return if (l > 170f) 0xFF14171F.toInt() else 0xFFFFFFFF.toInt()
    }

    const val KEY_LAYOUT = "thunder_qs_layout"

    /** Every style is a plate with the name under it (the old Thunder glass box is gone). */
    @Suppress("UNUSED_PARAMETER")
    fun plate(style: Int) = true

    fun clamp(id: Int) = if (id in 0 until COUNT) id else VIVO

    /** Corner radius as a part of the shorter side. 0.5 = circle / pill. (Leaf and Gem are paths, this is only their rough size.) */
    fun radiusFrac(style: Int): Float = when (style) {
        VIVO -> 0.32f
        NEON -> 0.30f
        ROUND -> 0.5f
        LEAF -> 0.34f
        IOS -> 0.5f
        SQUIRCLE -> 0.40f
        GEM -> 0.28f
        else -> 0.5f
    }

    /** The colour a lit tile takes (v86: one clean premium palette per tile; iOS / Leaf / Gem / Candy colour the plate with it, Vivo / Neon colour the icon). */
    fun accent(spec: String): Int {
        val s = spec.lowercase()
        return when {
            s.contains("flash") || s.contains("torch") -> 0xFFFFA800.toInt()                       // amber
            s == "wifi" || s == "internet" || s.contains("wifi") -> 0xFF2F7BFF.toInt()              // blue
            s == "bt" || s.contains("bluetooth") -> 0xFF2F7BFF.toInt()                             // blue
            s == "cell" || s.contains("data") -> 0xFF30C25E.toInt()                                // green
            s.contains("hotspot") || s.contains("tether") -> 0xFF30C25E.toInt()
            s.contains("saver") || s == "battery" -> 0xFF34C759.toInt()
            s.contains("airplane") || s.contains("flight") || s.contains("plane") -> 0xFFFF9500.toInt() // orange
            s.contains("rotat") -> 0xFF14B8D4.toInt()                                              // cyan
            s.contains("alarm") || s.contains("ring") -> 0xFFFF9F0A.toInt()
            s.contains("dnd") || s.contains("mode") || s.contains("zen") -> 0xFF7A5CFF.toInt()      // violet
            s.contains("dark") || s.contains("night") -> 0xFF5E5CE6.toInt()                        // indigo
            s.contains("record") || s.contains("screenrecord") -> 0xFFFF453A.toInt()               // red
            s.contains("location") || s.contains("gps") -> 0xFF2F7BFF.toInt()
            s.contains("nfc") -> 0xFF14B8D4.toInt()
            s.contains("cast") -> 0xFF2F7BFF.toInt()
            s.contains("wallet") || s.contains("qr") -> 0xFFFF7A2F.toInt()
            s.contains("blur") -> 0xFF14B8D4.toInt()
            s.contains("sound") || s.contains("dac") || s.contains("audio") -> 0xFFFF4F8B.toInt()
            s.contains("sim") || s.contains("card") -> 0xFF30C25E.toInt()
            else -> 0xFF2F7BFF.toInt()
        }
    }

    /** Frosted white for a lit Vivo plate / icon circle: glass, not a solid sheet. */
    val GLASS_ON: Int = 0xB8FFFFFF.toInt()

    /** Styles that colour a lit plate with the tile's own colour. */
    private fun colourful(style: Int) = style == IOS || style == LEAF || style == GEM || style == CANDY

    /** Fill of the plate (or of the icon circle of a big tile). */
    fun fill(style: Int, on: Boolean, accent: Int): Int = if (on && onColor != 0) {
        if (style == NEON) (onColor and 0x00FFFFFF) or (0x3A shl 24) else onColor
    } else if (light) {
        if (style == NEON) (if (on) 0x332F6BFF else 0x1A343D52) else if (on) (if (colourful(style)) accent else 0xFF2F6BFF.toInt()) else 0x99FFFFFF.toInt()
    } else when (style) {
        VIVO -> if (on) GLASS_ON else 0x30FFFFFF
        NEON -> if (on) (accent and 0x00FFFFFF) or (0x3A shl 24) else 0x14FFFFFF
        ROUND, SQUIRCLE -> if (on) 0xFF2F6BFF.toInt() else 0x30FFFFFF
        else -> if (on) accent else 0x33FFFFFF
    }

    /** Colour of the icon on that plate. */
    fun ink(style: Int, on: Boolean, accent: Int): Int = if (on && onIcon != 0) onIcon else if (on && onColor != 0) {
        if (style == NEON) onColor else contrast(onColor)
    } else if (light) {
        if (!on) 0xFF1C1F26.toInt() else if (style == NEON) 0xFF2F6BFF.toInt() else 0xFFFFFFFF.toInt()
    } else when (style) {
        VIVO -> if (on) accent else 0xFFFFFFFF.toInt()
        NEON -> if (on) (accent or (0xFF shl 24)) else 0xCCFFFFFF.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    // ---- shapes ----

    private val scratch = Path()
    private val blurs = HashMap<Int, BlurMaskFilter>()

    /** The outline of a plate. Rounded styles are a rounded rect, Leaf has two big and two small corners, Gem is a cut-corner octagon. */
    fun shape(style: Int, r: RectF, out: Path) {
        out.rewind()
        val m = minOf(r.width(), r.height())
        when (style) {
            LEAF -> {
                val big = m * 0.5f
                val small = m * 0.14f
                // top left, top right, bottom right, bottom left
                out.addRoundRect(r, floatArrayOf(big, big, small, small, big, big, small, small), Path.Direction.CW)
            }
            GEM -> {
                val ch = m * 0.28f
                out.moveTo(r.left + ch, r.top); out.lineTo(r.right - ch, r.top); out.lineTo(r.right, r.top + ch)
                out.lineTo(r.right, r.bottom - ch); out.lineTo(r.right - ch, r.bottom); out.lineTo(r.left + ch, r.bottom)
                out.lineTo(r.left, r.bottom - ch); out.lineTo(r.left, r.top + ch); out.close()
            }
            else -> {
                val rad = minOf(radiusFrac(style) * m, r.width() / 2f, r.height() / 2f)
                out.addRoundRect(r, rad, rad, Path.Direction.CW)
            }
        }
    }

    /** A shared scratch path holding the outline; use it at once. */
    fun pathOf(style: Int, r: RectF): Path { shape(style, r, scratch); return scratch }

    private fun lighten(c: Int, f: Float): Int {
        val rr = ((c shr 16) and 255); val gg = ((c shr 8) and 255); val bb = (c and 255)
        return (c and (0xFF shl 24)) or ((rr + ((255 - rr) * f).toInt()) shl 16) or ((gg + ((255 - gg) * f).toInt()) shl 8) or (bb + ((255 - bb) * f).toInt())
    }

    private fun blur(d: Float): BlurMaskFilter = blurs.getOrPut((d * 100).toInt()) { BlurMaskFilter(5f * d, BlurMaskFilter.Blur.NORMAL) }

    /** The plate itself. [p] is a scratch paint (its style / colour / stroke / shader are overwritten and cleaned up). */
    fun drawPlate(c: Canvas, r: RectF, style: Int, on: Boolean, accent: Int, d: Float, p: Paint) {
        shape(style, r, scratch)
        val tone = if (on && onColor != 0) onColor else accent
        p.shader = null; p.maskFilter = null
        p.color = -1 // v92: a shader takes the paint's alpha; never inherit it from the last thing drawn
        p.pathEffect = if (style == GEM) CornerPathEffect(3f * d) else null
        when (style) {
            NEON -> {
                if (on) {
                    p.style = Paint.Style.STROKE; p.strokeWidth = 4f * d; p.color = (tone and 0x00FFFFFF) or (0x99 shl 24); p.maskFilter = blur(d)
                    c.drawPath(scratch, p); p.maskFilter = null
                }
                p.style = Paint.Style.FILL; p.color = fill(style, on, accent)
                c.drawPath(scratch, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = (if (on) 1.8f else 1.3f) * d
                p.color = if (on) (tone or (0xFF shl 24)) else 0x4DFFFFFF
                c.drawPath(scratch, p)
            }
            CANDY -> {
                p.style = Paint.Style.FILL
                p.shader = if (on) LinearGradient(0f, r.top, 0f, r.bottom, lighten(tone or (0xFF shl 24), 0.28f), tone or (0xFF shl 24), Shader.TileMode.CLAMP)
                else LinearGradient(0f, r.top, 0f, r.bottom, 0x48FFFFFF, 0x24FFFFFF, Shader.TileMode.CLAMP)
                c.drawPath(scratch, p)
                p.color = -1
                // the gloss: a soft white cap on the top half
                val gl = RectF(r.left + r.width() * 0.16f, r.top + r.height() * 0.07f, r.right - r.width() * 0.16f, r.top + r.height() * 0.48f)
                p.shader = LinearGradient(0f, gl.top, 0f, gl.bottom, if (on) 0x80FFFFFF.toInt() else 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
                c.drawOval(gl, p)
                p.shader = null
            }
            GEM -> {
                p.style = Paint.Style.FILL
                if (on) {
                    val t = tone or (0xFF shl 24)
                    p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, lighten(t, 0.22f), t, Shader.TileMode.CLAMP)
                } else p.color = 0x33FFFFFF
                c.drawPath(scratch, p)
                p.shader = null
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = if (on) 0x66FFFFFF else 0x40FFFFFF
                c.drawPath(scratch, p)
            }
            else -> {
                val f = fill(style, on, accent)
                if ((f ushr 24) != 0) { p.style = Paint.Style.FILL; p.color = f; c.drawPath(scratch, p) }
            }
        }
        p.style = Paint.Style.FILL; p.shader = null; p.maskFilter = null; p.pathEffect = null
    }

    // ---- the saved layout string: "spec|w|h;spec|w|h" ("" = default, "none" = nothing) ----

    private fun isWifi(s: String) = s == "wifi" || s == "internet"
    private fun isCell(s: String) = s == "cell" || s == "data"

    /**
     * The "Big Wi-Fi and data tiles" switch on the settings page also fixes an already saved layout: on = the first Wi-Fi and the first mobile
     * data tile become 2x1 and move to the front, off = they go back to 1x1. An empty (default) layout needs nothing, the skin follows the switch.
     */
    fun applyBigTop(cr: ContentResolver, on: Boolean) {
        try {
            val raw = Settings.System.getString(cr, KEY_LAYOUT)
            if (raw.isNullOrEmpty() || raw == "none") return
            val parts = ArrayList(raw.split(';').filter { it.isNotEmpty() })
            fun spec(i: Int) = parts[i].substringBefore('|')
            val wi = parts.indices.firstOrNull { isWifi(spec(it)) }
            val ci = parts.indices.firstOrNull { isCell(spec(it)) }
            val wifi = if (wi != null) spec(wi) + "|" + (if (on) 2 else 1) + "|1" else null
            val cell = if (ci != null) spec(ci) + "|" + (if (on) 2 else 1) + "|1" else null
            val rest = ArrayList<String>()
            for (i in parts.indices) if (i != wi && i != ci) rest.add(parts[i])
            val out = ArrayList<String>()
            if (on) { wifi?.let { out.add(it) }; cell?.let { out.add(it) }; out.addAll(rest) }
            else {
                // keep their places
                for (i in parts.indices) out.add(if (i == wi) wifi!! else if (i == ci) cell!! else parts[i])
            }
            Settings.System.putString(cr, KEY_LAYOUT, out.joinToString(";"))
        } catch (_: Throwable) {
        }
    }
}
