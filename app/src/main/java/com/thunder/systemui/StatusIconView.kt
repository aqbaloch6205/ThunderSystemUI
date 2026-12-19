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

    /** The OEM look: [oemLabel] (type) + arrows in a column on the left, the bars on the right. */
    var oem = false
        set(v) { field = v; invalidate() }
    var oemLabel: String? = null
        set(v) { field = v; invalidate() }
    /** Data badge style ([DataArt]) the small type is drawn in, 0 = plain text. */
    var oemStyle = 0
        set(v) { field = v; invalidate() }
    var oemAdj = OemAdj()
        set(v) { field = v; invalidate() }
    var oemDown = false
        set(v) { field = v; invalidate() }
    var oemUp = false
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        if (oem && mobile) {
            val colW = width * OemArt.COL_W / (OemArt.COL_W + OemArt.BAR_W)
            OemArt.draw(c, oemLabel, oemDown, oemUp, colW, height.toFloat(), color, paint, sim2 != null, oemAdj, oemStyle)
            c.save()
            c.translate(colW, 0f)
            val barH = (height * SignalArt.BOX_H / OemArt.BOX_H).coerceAtMost(height.toFloat())
            c.translate(0f, (height - barH) / 2f)
            val s2 = sim2
            if (s2 != null) SignalArt.drawStacked(c, style, level, s2, width - colW, barH, color, dimEmpty, paint)
            else SignalArt.draw(c, style, true, level, width - colW, barH, color, dimEmpty, paint)
            c.restore()
            return
        }
        sim2?.let {
            SignalArt.drawStacked(c, style, level, it, width.toFloat(), height.toFloat(), color, dimEmpty, paint)
            return
        }
        SignalArt.draw(c, style, mobile, level, width.toFloat(), height.toFloat(), color, dimEmpty, paint)
    }
}
