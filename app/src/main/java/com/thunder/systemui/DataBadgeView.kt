package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** One network type badge drawn with [DataArt] (page preview). */
internal class DataBadgeView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var style = DataArt.THUNDER
        set(v) { field = v; requestLayout(); invalidate() }
    var label = "5G"
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }

    private val boxH get() = DataArt.BOX_H * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Stock has no art of its own here: the preview shows the Thunder look for it
        val s = if (style <= 0 || style >= DataArt.count) DataArt.THUNDER else style
        setMeasuredDimension(DataArt.width(s, label, boxH, paint).toInt() + 1, resolveSize(boxH.toInt(), heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        val s = if (style <= 0 || style >= DataArt.count) DataArt.THUNDER else style
        c.save()
        c.translate(0f, (height - boxH) / 2f)
        DataArt.draw(c, s, label, width.toFloat(), boxH, color, paint)
        c.restore()
    }
}
