package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** The in / out arrow pair of the page preview, drawn with [ArrowArt]. [active]: 0 = both, 1 = only down, 2 = only up. */
internal class ArrowPairView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    var style = ArrowArt.STOCK
        set(v) { field = v; invalidate() }
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }
    var active = 0
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(((ArrowArt.BOX_W * 2 + 1.5f) * d).toInt() + 1, resolveSize((ArrowArt.BOX_H * d).toInt(), heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        // Stock has no art of its own on the page: the preview shows the plain Arrow for it
        val s = if (style <= 0 || style >= ArrowArt.count) 1 else style
        val w = ArrowArt.BOX_W * d
        val h = ArrowArt.BOX_H * d
        val dim = (color and 0x00FFFFFF) or (0x55 shl 24)
        c.save()
        c.translate(0f, (height - h) / 2f)
        ArrowArt.draw(c, s, false, w, h, if (active == 2) dim else color, paint)
        c.translate(w + 1.5f * d, 0f)
        ArrowArt.draw(c, s, true, w, h, if (active == 1) dim else color, paint)
        c.restore()
    }
}
