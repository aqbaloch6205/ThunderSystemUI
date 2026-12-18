package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff

/**
 * Data activity arrows (download = down, upload = up) next to the signal icon. Drawn for the page (tiles, preview)
 * and by SystemUI (hook/ArrowDrawable). Style ids are append-only. 0 = the ROM's own arrow vectors.
 */
object ArrowArt {
    const val STOCK = 0
    const val BOX_W = 6f // dp, one arrow
    const val BOX_H = 9f

    private val NAMES = listOf("Stock", "Arrow", "Chevron", "Triangle", "Bold", "Thin", "Thunder", "Double")
    val count: Int get() = NAMES.size
    fun name(style: Int): String = NAMES.getOrElse(style) { "Stock" }

    private val path = Path()

    /** One arrow in a [w] x [h] box. [up] = upload arrow. */
    fun draw(c: Canvas, style: Int, up: Boolean, w: Float, h: Float, color: Int, p: Paint) {
        p.style = Paint.Style.FILL
        p.xfermode = null
        p.textSkewX = 0f
        p.color = color
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        c.save()
        if (up) c.scale(1f, -1f, w / 2f, h / 2f) // everything below is drawn as "down"
        val cx = w / 2f
        val pad = w * 0.10f
        when (style) {
            2 -> { // chevron
                stroke(p, w * 0.20f)
                path.reset()
                path.moveTo(pad, h * 0.30f); path.lineTo(cx, h * 0.70f); path.lineTo(w - pad, h * 0.30f)
                c.drawPath(path, p)
            }
            3 -> { // triangle
                path.reset()
                path.moveTo(pad, h * 0.22f); path.lineTo(w - pad, h * 0.22f); path.lineTo(cx, h * 0.80f); path.close()
                c.drawPath(path, p)
            }
            4 -> { // bold block arrow
                val sw = w * 0.34f
                path.reset()
                path.moveTo(cx - sw / 2f, 0f); path.lineTo(cx + sw / 2f, 0f); path.lineTo(cx + sw / 2f, h * 0.48f)
                path.lineTo(w, h * 0.48f); path.lineTo(cx, h); path.lineTo(0f, h * 0.48f); path.lineTo(cx - sw / 2f, h * 0.48f)
                path.close()
                c.drawPath(path, p)
            }
            5 -> line(c, p, w, h, w * 0.11f)
            6 -> { // slanted, like the Thunder badge
                c.save()
                c.translate(w * 0.12f, 0f)
                c.skew(-0.22f, 0f)
                line(c, p, w * 0.92f, h, w * 0.19f)
                c.restore()
            }
            7 -> { // double chevron
                stroke(p, w * 0.17f)
                path.reset()
                path.moveTo(pad, h * 0.10f); path.lineTo(cx, h * 0.42f); path.lineTo(w - pad, h * 0.10f)
                path.moveTo(pad, h * 0.50f); path.lineTo(cx, h * 0.82f); path.lineTo(w - pad, h * 0.50f)
                c.drawPath(path, p)
            }
            else -> line(c, p, w, h, w * 0.17f) // 1 Arrow (and the page's picture of Stock)
        }
        c.restore()
        p.style = Paint.Style.FILL
    }

    private fun stroke(p: Paint, sw: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = sw
    }

    /** Stem with an open head. */
    private fun line(c: Canvas, p: Paint, w: Float, h: Float, sw: Float) {
        stroke(p, sw)
        val cx = w / 2f
        val e = sw / 2f
        val hd = w * 0.40f
        path.reset()
        path.moveTo(cx, e); path.lineTo(cx, h - e)
        path.moveTo(cx - hd, h - e - hd); path.lineTo(cx, h - e); path.lineTo(cx + hd, h - e - hd)
        c.drawPath(path, p)
    }
}
