package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** One IMS call icon drawn with [ImsArt] (page preview and style tiles). [kind] cycles in the status bar preview. */
internal class ImsPreviewView(ctx: Context, private val heightDp: Float = 13f) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var style = ImsArt.VOLTE
        set(v) { field = v; requestLayout(); invalidate() }
    var tech = ImsArt.TECH_LTE
        set(v) { field = v; requestLayout(); invalidate() }
    var kind = ImsArt.DUAL
        set(v) { if (field != v) { field = v; requestLayout(); invalidate() } }
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }

    private val h get() = heightDp * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(Math.ceil((h * ImsArt.aspect(style, tech, kind)).toDouble()).toInt() + 1, resolveSize(h.toInt(), heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.translate(0f, (height - h) / 2f)
        ImsArt.draw(c, style, tech, kind, h, color, paint)
        c.restore()
    }
}
