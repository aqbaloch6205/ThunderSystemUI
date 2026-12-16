package com.thunder.qs.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class QsIcon { WIFI, BLUETOOTH, DATA, AIRPLANE, TORCH, ROTATE, DND, SAVER, LOCATION, DARK, SETTINGS, BRIGHT, VOLUME, PLAY, PAUSE, NEXT, PREVIOUS, CLEAR }

private const val FLIGHT = "M21 16v-2l-8-5V3.5c0-.83-.67-1.5-1.5-1.5S10 2.67 10 3.5V9l-8 5v2l8-2.5V19l-2 1.5V22l3.5-1 3.5 1v-1.5L13 19v-5.5l8 2.5z"
private const val PLACE = "M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5c-1.38 0-2.5-1.12-2.5-2.5s1.12-2.5 2.5-2.5 2.5 1.12 2.5 2.5-1.12 2.5-2.5 2.5z"
private const val MOON = "M12 3a9 9 0 1 0 9 9c0-.46-.04-.92-.1-1.36a5.389 5.389 0 0 1-4.4 2.26 5.403 5.403 0 0 1-3.14-9.8c-.44-.06-.9-.1-1.36-.1z"

private fun svg(d: String, evenOdd: Boolean = false): Path =
    PathParser().parsePathString(d).toPath().also { if (evenOdd) it.fillType = PathFillType.EvenOdd }

private val flight = svg(FLIGHT)
private val place = svg(PLACE, true)
private val moon = svg(MOON)

/** Small line icons on a 24 x 24 grid, drawn with the Canvas so the plugin needs no icon library or drawables. */
fun DrawScope.qsIcon(kind: QsIcon, color: Color, sizePx: Float) {
    val stroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val topLeft = Offset((size.width - sizePx) / 2f, (size.height - sizePx) / 2f)
    scale(sizePx / 24f, sizePx / 24f, pivot = Offset.Zero) {
        // scale() works around the pivot, so move the 24 grid to where the icon goes first
        val ox = topLeft.x / (sizePx / 24f)
        val oy = topLeft.y / (sizePx / 24f)
        drawGrid(kind, color, stroke, ox, oy)
    }
}

private fun DrawScope.drawGrid(kind: QsIcon, c: Color, stroke: Stroke, ox: Float, oy: Float) {
    fun p(x: Float, y: Float) = Offset(ox + x, oy + y)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, p(x1, y1), p(x2, y2), 2f, StrokeCap.Round)
    fun path(block: Path.() -> Unit, fill: Boolean = false) {
        val path = Path().apply(block)
        drawPath(path, c, style = if (fill) Fill else stroke)
    }
    fun filled(base: Path) {
        val moved = Path().apply { addPath(base, Offset(ox, oy)) }
        moved.fillType = base.fillType
        drawPath(moved, c, style = Fill)
    }
    when (kind) {
        QsIcon.WIFI -> {
            for (r in floatArrayOf(4.5f, 8.5f, 12.5f)) {
                drawArc(c, 225f, 90f, false, p(12f - r, 20f - r), Size(r * 2f, r * 2f), style = stroke)
            }
            drawCircle(c, 1.6f, p(12f, 20f))
        }
        QsIcon.BLUETOOTH -> path({
            moveTo(ox + 7f, oy + 7f); lineTo(ox + 17f, oy + 17f); lineTo(ox + 12f, oy + 22f)
            lineTo(ox + 12f, oy + 2f); lineTo(ox + 17f, oy + 7f); lineTo(ox + 7f, oy + 17f)
        })
        QsIcon.DATA -> {
            line(8f, 20f, 8f, 5f); line(8f, 5f, 4.5f, 8.5f); line(8f, 5f, 11.5f, 8.5f)
            line(16f, 4f, 16f, 19f); line(16f, 19f, 12.5f, 15.5f); line(16f, 19f, 19.5f, 15.5f)
        }
        QsIcon.AIRPLANE -> filled(flight)
        QsIcon.TORCH -> {
            drawRoundRect(c, p(8f, 2f), Size(8f, 5f), androidx.compose.ui.geometry.CornerRadius(1.5f), style = stroke)
            path({
                moveTo(ox + 8f, oy + 7f); lineTo(ox + 9.5f, oy + 11f); lineTo(ox + 9.5f, oy + 21f)
                lineTo(ox + 14.5f, oy + 21f); lineTo(ox + 14.5f, oy + 11f); lineTo(ox + 16f, oy + 7f)
            })
            line(12f, 14f, 12f, 17f)
        }
        QsIcon.ROTATE -> {
            drawArc(c, 200f, 260f, false, p(5f, 5f), Size(14f, 14f), style = stroke)
            val a = (200f + 260f) * PI.toFloat() / 180f
            val ex = 12f + 7f * cos(a)
            val ey = 12f + 7f * sin(a)
            line(ex, ey, ex + 4.5f, ey - 0.5f); line(ex, ey, ex + 0.5f, ey - 4.5f)
        }
        QsIcon.DND -> {
            drawCircle(c, 9f, p(12f, 12f), style = stroke)
            line(7.5f, 12f, 16.5f, 12f)
        }
        QsIcon.SAVER -> {
            drawRoundRect(c, p(7f, 4f), Size(10f, 18f), androidx.compose.ui.geometry.CornerRadius(2f), style = stroke)
            line(10.5f, 2f, 13.5f, 2f); line(12f, 9f, 12f, 17f); line(8f, 13f, 16f, 13f)
        }
        QsIcon.LOCATION -> filled(place)
        QsIcon.DARK -> filled(moon)
        QsIcon.SETTINGS -> {
            drawCircle(c, 3.2f, p(12f, 12f), style = stroke)
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                line(12f + 6f * cos(a), 12f + 6f * sin(a), 12f + 9f * cos(a), 12f + 9f * sin(a))
            }
            drawCircle(c, 6f, p(12f, 12f), style = stroke)
        }
        QsIcon.BRIGHT -> {
            drawCircle(c, 4f, p(12f, 12f), style = stroke)
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                line(12f + 7f * cos(a), 12f + 7f * sin(a), 12f + 10f * cos(a), 12f + 10f * sin(a))
            }
        }
        QsIcon.VOLUME -> {
            path({
                moveTo(ox + 3f, oy + 9f); lineTo(ox + 7f, oy + 9f); lineTo(ox + 12f, oy + 4.5f)
                lineTo(ox + 12f, oy + 19.5f); lineTo(ox + 7f, oy + 15f); lineTo(ox + 3f, oy + 15f); close()
            })
            drawArc(c, -45f, 90f, false, p(8f, 7f), Size(10f, 10f), style = stroke)
            drawArc(c, -45f, 90f, false, p(5f, 4f), Size(16f, 16f), style = stroke)
        }
        QsIcon.PLAY -> path({
            moveTo(ox + 8f, oy + 5f); lineTo(ox + 19f, oy + 12f); lineTo(ox + 8f, oy + 19f); close()
        }, fill = true)
        QsIcon.PAUSE -> {
            drawRoundRect(c, p(6f, 5f), Size(4f, 14f), androidx.compose.ui.geometry.CornerRadius(1.2f))
            drawRoundRect(c, p(14f, 5f), Size(4f, 14f), androidx.compose.ui.geometry.CornerRadius(1.2f))
        }
        QsIcon.NEXT -> {
            path({ moveTo(ox + 6f, oy + 6f); lineTo(ox + 16f, oy + 12f); lineTo(ox + 6f, oy + 18f); close() }, fill = true)
            line(18f, 6f, 18f, 18f)
        }
        QsIcon.PREVIOUS -> {
            path({ moveTo(ox + 18f, oy + 6f); lineTo(ox + 8f, oy + 12f); lineTo(ox + 18f, oy + 18f); close() }, fill = true)
            line(6f, 6f, 6f, 18f)
        }
        QsIcon.CLEAR -> {
            line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f)
        }
    }
}
