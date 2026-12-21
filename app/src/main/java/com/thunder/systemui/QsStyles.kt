package com.thunder.systemui

import android.content.ContentResolver
import android.graphics.Canvas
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
    const val VIVO = 0
    const val THUNDER = 1
    const val ROUND = 2
    const val SQUARE = 3
    const val IOS = 4
    const val SQUIRCLE = 5
    const val OUTLINE = 6
    const val FLAT = 7
    const val COUNT = 8

    val NAMES = arrayOf("Vivo", "Thunder", "Round", "Square", "iOS", "Squircle", "Outline", "Flat")

    /** Set by the shade skin while it shows the light look (a bright backdrop, v75z2: dynamic; before: a light system theme). */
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

    /** THUNDER keeps the old glass box (icon + name inside, scrolling grid); every other style is a plate with the name under it, 3 rows per page. */
    fun plate(style: Int) = style != THUNDER

    fun clamp(id: Int) = if (id in 0 until COUNT) id else VIVO

    /** Corner radius as a part of the shorter side. 0.5 = circle / pill. */
    fun radiusFrac(style: Int): Float = when (style) {
        VIVO -> 0.32f
        THUNDER -> 0.28f
        ROUND -> 0.5f
        SQUARE -> 0.12f
        IOS -> 0.5f
        SQUIRCLE -> 0.40f
        OUTLINE -> 0.28f
        else -> 0.5f
    }

    /** The colour a lit tile takes (iOS: per tile, the other styles use it for the icon or not at all). */
    fun accent(spec: String): Int {
        val s = spec.lowercase()
        return when {
            s == "wifi" || s == "internet" -> 0xFF2F6BFF.toInt()
            s == "cell" || s.contains("data") || s.contains("hotspot") || s.contains("saver") || s == "battery" -> 0xFF30B85A.toInt()
            s.contains("airplane") || s.contains("flight") || s.contains("plane") || s.contains("rotat") -> 0xFFFF9F0A.toInt()
            s.contains("flash") || s.contains("torch") -> 0xFFFFB800.toInt()
            s == "dnd" || s.contains("mode") -> 0xFF6E5CE6.toInt()
            s.contains("ring") || s.contains("alarm") -> 0xFFFF9F0A.toInt()
            else -> 0xFF2F6BFF.toInt()
        }
    }

    /** Fill of the plate (or of the icon circle of a big tile). */
    fun fill(style: Int, on: Boolean, accent: Int): Int = if (on && onColor != 0) {
        if (style == OUTLINE || style == FLAT) (onColor and 0x00FFFFFF) or (0x33 shl 24) else onColor
    } else if (light) {
        if (style == OUTLINE || style == FLAT) (if (on) 0x332F6BFF else 0) else if (on) (if (style == IOS) accent else 0xFF2F6BFF.toInt()) else 0x99343D52.toInt()
    } else when (style) {
        VIVO -> if (on) 0xFFFFFFFF.toInt() else 0x30FFFFFF
        THUNDER -> if (on) 0xFF2F6BFF.toInt() else 0x2EFFFFFF
        ROUND -> if (on) 0xFF2F6BFF.toInt() else 0x30FFFFFF
        SQUARE -> if (on) 0xFFF4F6FA.toInt() else 0x30FFFFFF
        IOS -> if (on) accent else 0x33FFFFFF
        SQUIRCLE -> if (on) 0xFF2F6BFF.toInt() else 0x30FFFFFF
        OUTLINE -> if (on) 0x33FFFFFF else 0x00000000
        else -> 0x00000000
    }

    /** Colour of the icon on that plate. */
    fun ink(style: Int, on: Boolean, accent: Int): Int = if (on && onIcon != 0) onIcon else if (on && onColor != 0) {
        if (style == OUTLINE || style == FLAT) onColor else contrast(onColor)
    } else if (light) {
        if (!on) 0xFFFFFFFF.toInt() else if (style == OUTLINE || style == FLAT) 0xFF2F6BFF.toInt() else 0xFFFFFFFF.toInt()
    } else when (style) {
        VIVO -> if (on) accent else 0xFFFFFFFF.toInt()
        SQUARE -> if (on) 0xFF14171F.toInt() else 0xFFFFFFFF.toInt()
        OUTLINE -> if (on) 0xFFA9C4FF.toInt() else 0xFFFFFFFF.toInt()
        FLAT -> if (on) 0xFF5B93FF.toInt() else 0xCCFFFFFF.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    /** The plate itself. [p] is a scratch paint (its style / colour / stroke are overwritten). Flat draws nothing. */
    fun drawPlate(c: Canvas, r: RectF, style: Int, on: Boolean, accent: Int, d: Float, p: Paint) {
        if (style == FLAT) return
        val rad = minOf(radiusFrac(style) * minOf(r.width(), r.height()), r.width() / 2f, r.height() / 2f)
        val f = fill(style, on, accent)
        if ((f ushr 24) != 0) {
            p.style = Paint.Style.FILL
            p.color = f
            c.drawRoundRect(r, rad, rad, p)
        }
        if (style == OUTLINE) {
            val w = (if (on) 2f else 1.4f) * d
            p.style = Paint.Style.STROKE
            p.strokeWidth = w
            p.color = if (on) 0xCCFFFFFF.toInt() else 0x73FFFFFF
            val in2 = RectF(r.left + w / 2f, r.top + w / 2f, r.right - w / 2f, r.bottom - w / 2f)
            c.drawRoundRect(in2, rad, rad, p)
            p.style = Paint.Style.FILL
        }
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
