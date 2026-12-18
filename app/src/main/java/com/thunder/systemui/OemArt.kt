package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/**
 * "Small icon on signal", the OEM look: the network type (4G) small at the top left of the signal bars and the data
 * activity arrows (up over down) right under it. Used by the page preview and by SystemUI (hook/OemSignalDrawable).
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
    fun draw(c: Canvas, label: String?, down: Boolean, up: Boolean, w: Float, h: Float, color: Int, p: Paint, stacked: Boolean = false) {
        // stacked (two SIM rows): the type sits higher and a little further right; single: a little right, close to the bars
        val lift = if (stacked) h * 0.10f else 0f
        val shift = w * (if (stacked) 0.22f else 0.14f)
        if (label == null) return
        p.style = Paint.Style.FILL
        p.xfermode = null
        p.textSkewX = 0f
        p.strokeWidth = 0f
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        var size = h * 0.52f
        p.textSize = size
        val tw = p.measureText(label)
        if (tw > w) { size *= w / tw; p.textSize = size }
        p.color = color
        val x = w - p.measureText(label) + shift // flush to the bars
        c.drawText(label, x, h * 0.50f - lift, p)

        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.38f).toInt()) shl 24)
        val tri = w * 0.56f
        val th = h * 0.19f
        val cx = x + p.measureText(label) * 0.36f // a little left of the type's centre
        val top = h * 0.58f - lift
        p.color = if (up) color else dim
        path.reset()
        path.moveTo(cx, top); path.lineTo(cx + tri / 2f, top + th); path.lineTo(cx - tri / 2f, top + th); path.close()
        c.drawPath(path, p)
        val y0 = top + th + h * 0.04f
        p.color = if (down) color else dim
        path.reset()
        path.moveTo(cx - tri / 2f, y0); path.lineTo(cx + tri / 2f, y0); path.lineTo(cx, y0 + th); path.close()
        c.drawPath(path, p)
    }
}
