package com.thunder.systemui

import android.content.ContentResolver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.provider.Settings

/**
 * Person's own tweak of the type and the arrows of the OEM look (Data tab, "Type and arrows"): size in %, position in
 * steps of [UNIT] dp (x: + right, y: + down). Stored as one string in Settings.System, read live by SystemUI.
 */
class OemAdj(
    val typeSize: Int = 105, val typeX: Int = 0, val typeY: Int = -2, // size 105 %, 0.5 dp up
    val arrowSize: Int = 105, val arrowX: Int = -4, val arrowY: Int = 0 // size 105 %, 1.0 dp left
) {
    fun encode() = "$typeSize,$typeX,$typeY,$arrowSize,$arrowX,$arrowY"

    /** Copy with field [i] (0 type size, 1 type x, 2 type y, 3 arrow size, 4 arrow x, 5 arrow y) set. */
    fun with(i: Int, v: Int): OemAdj {
        val a = intArrayOf(typeSize, typeX, typeY, arrowSize, arrowX, arrowY)
        a[i] = v
        return OemAdj(a[0], a[1], a[2], a[3], a[4], a[5])
    }

    companion object {
        const val UNIT = 0.25f
        const val SIZE_MIN = 60
        const val SIZE_MAX = 180
        const val POS_MAX = 24 // x UNIT = 6 dp

        private var raw: String? = null
        private var cached = OemAdj()

        fun parse(s: String?): OemAdj {
            val a = s?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return OemAdj()
            if (a.size != 6) return OemAdj()
            return OemAdj(a[0].coerceIn(SIZE_MIN, SIZE_MAX), a[1].coerceIn(-POS_MAX, POS_MAX), a[2].coerceIn(-POS_MAX, POS_MAX),
                a[3].coerceIn(SIZE_MIN, SIZE_MAX), a[4].coerceIn(-POS_MAX, POS_MAX), a[5].coerceIn(-POS_MAX, POS_MAX))
        }

        fun load(cr: ContentResolver): OemAdj {
            val s = try { Settings.System.getString(cr, StatusKeys.OEM_ADJ) } catch (_: Throwable) { null }
            if (s != raw) { raw = s; cached = parse(s) }
            return cached
        }
    }
}

/**
 * "Small icon on signal", the OEM look: the network type (4G) small at the top left of the signal bars and the data
 * activity arrows (up over down, chevrons) right under it. Used by the page preview and by SystemUI (hook/OemSignalDrawable).
 * The column is [COL_W] x the icon height, the bars next to it are [BAR_W] wide (dp).
 */
object OemArt {
    const val COL_W = 11f
    /** The bars keep their full normal size (SignalArt.BOX_W x BOX_H), only the column is added on the left. */
    const val BAR_W = SignalArt.BOX_W
    /** Same height as the stock signal icon, so the ROM never scales the icon down: the bars stay exactly as big as normal. */
    const val BOX_H = SignalArt.BOX_H

    private val path = Path()

    /** Draws the column into (0,0)-(w,h). [label] null = nothing (no mobile data type). Lit arrow = data moving that way. */
    fun draw(c: Canvas, label: String?, down: Boolean, up: Boolean, w: Float, h: Float, color: Int, p: Paint, stacked: Boolean = false, adj: OemAdj = OemAdj()) {
        if (label == null) return
        // stacked (two SIM rows): the type sits higher and a little further right; single: a little right, close to the bars
        val lift = if (stacked) h * 0.10f else 0f
        val shift = w * (if (stacked) 0.22f else 0.14f)
        val dp = w / COL_W
        val u = OemAdj.UNIT * dp
        p.style = Paint.Style.FILL
        p.xfermode = null
        p.textSkewX = 0f
        p.strokeWidth = 0f
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        var size = h * 0.46f
        p.textSize = size
        val tw0 = p.measureText(label)
        if (tw0 > w) { size *= w / tw0; p.textSize = size }
        val base = p.measureText(label)
        val x0 = w - base + shift
        // the person's size for the type
        p.textSize = size * adj.typeSize / 100f
        p.color = color
        val twAdj = p.measureText(label)
        c.drawText(label, w + shift - twAdj + adj.typeX * u, h * 0.44f - lift + adj.typeY * u, p)

        // arrows: two chevrons, lit = data moves that way
        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.38f).toInt()) shl 24)
        val sc = adj.arrowSize / 100f
        val cx = x0 + base * 0.36f + adj.arrowX * u
        val aw = w * 0.20f * sc
        val th = h * 0.13f * sc
        val gap = h * 0.08f * sc
        val yc = h * 0.80f - lift + adj.arrowY * u
        val top = yc - (2 * th + gap) / 2f
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = h * 0.075f * sc.coerceAtLeast(0.8f)
        p.color = if (up) color else dim
        path.reset()
        path.moveTo(cx - aw, top + th); path.lineTo(cx, top); path.lineTo(cx + aw, top + th)
        c.drawPath(path, p)
        val y0 = top + th + gap
        p.color = if (down) color else dim
        path.reset()
        path.moveTo(cx - aw, y0); path.lineTo(cx, y0 + th); path.lineTo(cx + aw, y0)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
        p.strokeWidth = 0f
    }
}
