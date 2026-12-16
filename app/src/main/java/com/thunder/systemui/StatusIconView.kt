package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** One signal / Wi-Fi icon drawn with [SignalArt] (preview and style tiles). */
internal class StatusIconView(ctx: Context, private val mobile: Boolean) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var style = SignalArt.STOCK
        set(v) { field = v; invalidate() }
    var level = SignalArt.LEVELS
        set(v) { field = v; invalidate() }
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }
    var dimEmpty = true
        set(v) { field = v; invalidate() }

    /** Not null = draw the stacked dual SIM icon, this is the level of SIM 2. */
    var sim2: Int? = null
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        sim2?.let {
            SignalArt.drawStacked(c, style, level, it, width.toFloat(), height.toFloat(), color, dimEmpty, paint)
            return
        }
        SignalArt.draw(c, style, mobile, level, width.toFloat(), height.toFloat(), color, dimEmpty, paint)
    }
}
