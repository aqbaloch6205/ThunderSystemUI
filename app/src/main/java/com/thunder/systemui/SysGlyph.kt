package com.thunder.systemui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Line icons for the System UI page, drawn in a 24 x 24 box (same weight as the Glyph icons of Thunder Styles). */
internal class SysGlyph(ctx: Context, private val kind: String, tint: Int = Color.WHITE) : View(ctx) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = tint; strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = tint }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 24f
        c.save()
        c.translate((width - 24 * s) / 2f, (height - 24 * s) / 2f)
        c.scale(s, s)
        when (kind) {
            "bar" -> {
                c.drawRoundRect(3f, 6f, 21f, 18f, 3.5f, 3.5f, line)
                c.drawLine(6.5f, 10f, 9.5f, 10f, line)
                c.drawLine(14f, 10f, 17.5f, 10f, line)
                c.drawLine(6.5f, 14f, 17.5f, 14f, line)
            }
            "bell" -> {
                r.set(6.5f, 4f, 17.5f, 15f)
                c.drawArc(r, 180f, 180f, false, line)
                c.drawLine(6.5f, 9.5f, 6.5f, 16f, line)
                c.drawLine(17.5f, 9.5f, 17.5f, 16f, line)
                c.drawLine(4.5f, 16.5f, 19.5f, 16.5f, line)
                r.set(10f, 17.5f, 14f, 21.5f)
                c.drawArc(r, 0f, 180f, false, line)
            }
            "tiles" -> {
                c.drawRoundRect(3.5f, 3.5f, 10.5f, 10.5f, 2.5f, 2.5f, line)
                c.drawRoundRect(13.5f, 3.5f, 20.5f, 10.5f, 2.5f, 2.5f, line)
                c.drawRoundRect(3.5f, 13.5f, 10.5f, 20.5f, 2.5f, 2.5f, line)
                c.drawRoundRect(13.5f, 13.5f, 20.5f, 20.5f, 2.5f, 2.5f, line)
            }
            "island" -> {
                c.drawRoundRect(3f, 3.5f, 21f, 20.5f, 4f, 4f, line)
                c.drawRoundRect(8f, 6.5f, 16f, 9.5f, 1.5f, 1.5f, solid)
            }
            "charge" -> {
                c.drawPath(Path().apply {
                    moveTo(13.5f, 3f); lineTo(5.5f, 13.5f); lineTo(11.5f, 13.5f)
                    lineTo(10.5f, 21f); lineTo(18.5f, 10.5f); lineTo(12.5f, 10.5f); close()
                }, line)
            }
            "nav" -> {
                c.drawRoundRect(3f, 5f, 21f, 19f, 4f, 4f, line)
                c.drawLine(8.5f, 16f, 15.5f, 16f, line)
            }
            "volume" -> {
                val p = Path().apply {
                    moveTo(4f, 9.5f); lineTo(8f, 9.5f); lineTo(12.5f, 5.5f)
                    lineTo(12.5f, 18.5f); lineTo(8f, 14.5f); lineTo(4f, 14.5f); close()
                }
                c.drawPath(p, line)
                r.set(11f, 8f, 18f, 16f)
                c.drawArc(r, -50f, 100f, false, line)
            }
            "power" -> {
                r.set(5f, 5.5f, 19f, 19.5f)
                c.drawArc(r, -60f, 300f, false, line)
                c.drawLine(12f, 3.5f, 12f, 11f, line)
            }
            "chevron" -> {
                line.strokeWidth = 2.2f
                val p = Path().apply { moveTo(9f, 5.5f); lineTo(15.5f, 12f); lineTo(9f, 18.5f) }
                c.drawPath(p, line)
            }
        }
        c.restore()
    }
}
