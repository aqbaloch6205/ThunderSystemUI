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
            "bell", "mute" -> {
                c.drawPath(Path().apply {
                    moveTo(5f, 17f); lineTo(7f, 14.5f); lineTo(7f, 10f); cubicTo(7f, 3.5f, 17f, 3.5f, 17f, 10f)
                    lineTo(17f, 14.5f); lineTo(19f, 17f); close()
                }, solid)
                c.drawCircle(12f, 20f, 1.8f, solid)
                if (kind == "mute") c.drawLine(4f, 4f, 20f, 20f, line)
            }
            "vibrate" -> {
                c.drawRoundRect(8f, 4f, 16f, 20f, 2f, 2f, line)
                c.drawLine(4f, 8f, 4f, 16f, line); c.drawLine(20f, 8f, 20f, 16f, line)
            }
            "torch" -> {
                c.drawPath(shape(6.5f, 3f, 17.5f, 3f, 17.5f, 6f, 15f, 10f, 15f, 21f, 9f, 21f, 9f, 10f, 6.5f, 6f), solid)
            }
            "bt" -> {
                c.drawPath(Path().apply {
                    moveTo(7f, 7.5f); lineTo(17f, 16.5f); lineTo(12f, 21f); lineTo(12f, 3f); lineTo(17f, 7.5f); lineTo(7f, 16.5f)
                }, line)
            }
            "headset" -> {
                c.drawArc(4f, 4f, 20f, 20f, 180f, 180f, false, line)
                c.drawRoundRect(3f, 12f, 8f, 20f, 2f, 2f, solid); c.drawRoundRect(16f, 12f, 21f, 20f, 2f, 2f, solid)
            }
            "hotspot" -> {
                c.drawCircle(12f, 12f, 2.4f, solid)
                for (r in floatArrayOf(5.5f, 9.5f)) {
                    c.drawArc(12f - r, 12f - r, 12f + r, 12f + r, -40f, 80f, false, line)
                    c.drawArc(12f - r, 12f - r, 12f + r, 12f + r, 140f, 80f, false, line)
                }
            }
            "plane" -> c.drawPath(shape(12f, 2f, 13.6f, 4f, 13.6f, 9f, 21f, 13.5f, 21f, 15.5f, 13.6f, 13.2f, 13.6f, 18f,
                16f, 20f, 16f, 21.5f, 12f, 20.3f, 8f, 21.5f, 8f, 20f, 10.4f, 18f, 10.4f, 13.2f, 3f, 15.5f, 3f, 13.5f,
                10.4f, 9f, 10.4f, 4f), solid)
            "battery" -> {
                c.drawRoundRect(3f, 7f, 19f, 17f, 2.5f, 2.5f, line)
                c.drawRoundRect(21f, 10f, 22.5f, 14f, .7f, .7f, solid)
                c.drawRect(5.5f, 9.5f, 8f, 14.5f, solid)
            }
            "download" -> {
                c.drawLine(12f, 4f, 12f, 15f, line); c.drawLine(7f, 10.5f, 12f, 15.5f, line)
                c.drawLine(17f, 10.5f, 12f, 15.5f, line); c.drawLine(5f, 20f, 19f, 20f, line)
            }
            "record" -> { c.drawCircle(12f, 12f, 5f, solid); c.drawCircle(12f, 12f, 9f, line) }
            "vpn" -> {
                c.drawCircle(8f, 12f, 4.5f, line)
                c.drawLine(12.5f, 12f, 21f, 12f, line); c.drawLine(18f, 12f, 18f, 16f, line)
            }
            "copy" -> {
                c.drawRoundRect(8f, 8f, 20f, 21f, 2.5f, 2.5f, line)
                c.drawLine(4f, 16f, 4f, 3f, line); c.drawLine(4f, 3f, 15f, 3f, line)
            }
            "unlock" -> {
                c.drawRoundRect(5f, 11f, 19f, 21f, 2.5f, 2.5f, solid)
                c.drawArc(8f, 3f, 16f, 11f, 180f, 180f, false, line); c.drawLine(8f, 7f, 8f, 11f, line)
            }
            "done" -> { c.drawLine(5f, 12.5f, 10f, 17.5f, line); c.drawLine(10f, 17.5f, 19f, 7f, line) }
            "wifi" -> {
                for (r in floatArrayOf(6f, 11f)) c.drawArc(12f - r, 18f - r, 12f + r, 18f + r, 225f, 90f, false, line)
                c.drawCircle(12f, 18f, 2f, solid)
            }
            "nfc" -> {
                c.drawRoundRect(4f, 4f, 20f, 20f, 3f, 3f, line)
                c.drawLine(9f, 16f, 9f, 8f, line); c.drawLine(9f, 8f, 15f, 16f, line); c.drawLine(15f, 16f, 15f, 8f, line)
            }
            "rotate" -> {
                c.drawArc(4f, 4f, 20f, 20f, 30f, 280f, false, line)
                c.drawLine(17.1f, 5.9f, 17.6f, 10f, line); c.drawLine(17.1f, 5.9f, 13f, 5.5f, line)
            }
            "camera" -> {
                c.drawRoundRect(3f, 7f, 21f, 19f, 3f, 3f, line); c.drawCircle(12f, 13f, 3.5f, line)
                c.drawLine(8.5f, 4.5f, 15.5f, 4.5f, line)
            }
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
