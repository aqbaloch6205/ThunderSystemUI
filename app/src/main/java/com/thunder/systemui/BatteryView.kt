package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** One battery drawn with [BatteryArt] (preview). */
internal class BatteryView(ctx: Context) : View(ctx) {
    private val paint = Paint()
    var style = BatteryArt.THUNDER
        set(v) { field = v; requestLayout(); invalidate() }
    var level = 80
        set(v) { field = v; invalidate() }
    var charging = false
        set(v) { field = v; requestLayout(); invalidate() }
    var fast = false
        set(v) { field = v; requestLayout(); invalidate() }
    var percent = true
        set(v) { field = v; requestLayout(); invalidate() }
    var pin = true
        set(v) { field = v; requestLayout(); invalidate() }
    var green = true
        set(v) { field = v; requestLayout(); invalidate() }
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension((BatteryArt.width(style, charging, percent, pin, fast) * d).toInt(), (BatteryArt.HEIGHT * d).toInt() + 1)
    }

    override fun onDraw(c: Canvas) {
        BatteryArt.draw(c, style, level, charging, false, percent, resources.displayMetrics.density, color, paint, green, pin, fast)
    }
}
