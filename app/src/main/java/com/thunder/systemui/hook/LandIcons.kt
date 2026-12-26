package com.thunder.systemui.hook

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Flat OEM style icons of Thunderland, drawn in a 24 x 24 box. */
internal object LandIcons {
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.4f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    /** The icon for a notification button, by its title; null = keep the words. */
    fun forAction(title: String): String? {
        val t = title.lowercase()
        if (t.contains("+") || t.contains("add")) return null
        return when {
            t.contains("pause") -> "pause"
            t.contains("resume") || t.contains("start") -> "play"
            t.contains("hang") || t.contains("end call") -> "hangup"
            t.contains("answer") || t.contains("accept") -> "phone"
            t.contains("unmute") || t.contains("mute") -> "mic"
            t.contains("speaker") -> "speaker"
            t.contains("stop") || t.contains("cancel") || t.contains("decline") || t.contains("reject") || t.contains("dismiss") -> "close"
            else -> null
        }
    }

    private fun shape(vararg p: Float): Path = Path().apply {
        moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
        close()
    }

    private fun handset(): Path = Path().apply {
        moveTo(6.6f, 10.8f); cubicTo(8.1f, 13.7f, 10.3f, 15.9f, 13.2f, 17.4f); lineTo(15.4f, 15.2f)
        quadTo(15.9f, 14.7f, 16.4f, 14.95f); quadTo(18.1f, 15.55f, 20f, 15.55f); quadTo(21f, 15.55f, 21f, 16.55f)
        lineTo(21f, 20f); quadTo(21f, 21f, 20f, 21f); cubicTo(10.6f, 21f, 3f, 13.4f, 3f, 4f); quadTo(3f, 3f, 4f, 3f)
        lineTo(7.5f, 3f); quadTo(8.5f, 3f, 8.5f, 4f); quadTo(8.5f, 5.9f, 9.1f, 7.6f); quadTo(9.3f, 8.1f, 8.85f, 8.55f); close()
    }

    fun draw(c: Canvas, kind: String, cx: Float, cy: Float, size: Float, color: Int, alpha: Int) {
        solid.color = color; solid.alpha = alpha
        line.color = color; line.alpha = alpha
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24f, size / 24f)
        when (kind) {
            "play" -> c.drawPath(shape(8f, 5f, 19f, 12f, 8f, 19f), solid)
            "pause" -> { c.drawRoundRect(6.5f, 5f, 10.5f, 19f, 1.2f, 1.2f, solid); c.drawRoundRect(13.5f, 5f, 17.5f, 19f, 1.2f, 1.2f, solid) }
            "next" -> { c.drawPath(shape(5f, 6f, 14f, 12f, 5f, 18f), solid); c.drawRoundRect(15.5f, 6f, 18.5f, 18f, 1f, 1f, solid) }
            "prev" -> { c.drawPath(shape(19f, 6f, 10f, 12f, 19f, 18f), solid); c.drawRoundRect(5.5f, 6f, 8.5f, 18f, 1f, 1f, solid) }
            "close" -> { c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, line); c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, line) }
            "phone" -> c.drawPath(handset(), solid)
            "hangup" -> { c.rotate(135f, 12f, 12f); c.drawPath(handset(), solid) }
            "mic" -> {
                c.drawRoundRect(9f, 3f, 15f, 14f, 3f, 3f, solid)
                c.drawArc(6f, 5f, 18f, 17f, 0f, 180f, false, line)
                c.drawLine(12f, 17.5f, 12f, 21f, line)
            }
            "speaker" -> {
                c.drawPath(shape(3f, 9f, 7f, 9f, 12f, 4.5f, 12f, 19.5f, 7f, 15f, 3f, 15f), solid)
                c.drawArc(9f, 7f, 19f, 17f, -50f, 100f, false, line)
            }
            "bolt" -> c.drawPath(shape(13.5f, 2f, 5f, 13.5f, 11f, 13.5f, 10f, 22f, 19f, 10f, 13f, 10f), solid)
            "nav" -> c.drawPath(shape(12f, 2.5f, 20f, 20.5f, 12f, 16.5f, 4f, 20.5f), solid)
            "timer" -> {
                c.drawCircle(12f, 13.5f, 7.8f, line)
                c.drawLine(12f, 13.5f, 12f, 9.5f, line)
                c.drawLine(9.5f, 2.5f, 14.5f, 2.5f, line)
            }
            "music" -> {
                c.drawOval(4.5f, 15f, 11f, 20.5f, solid)
                c.drawLine(10f, 17.5f, 10f, 4.5f, line)
                c.drawLine(10f, 4.5f, 19f, 7.5f, line)
            }
        }
        c.restore()
    }
}
