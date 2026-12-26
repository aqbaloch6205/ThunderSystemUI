package com.thunder.systemui.hook

import android.graphics.*
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val GONE = 0
private const val LEAD = 1
private const val ORBIT = 2
private const val EMERGE = 3
private const val ROAM = 4
private const val HOME = 5
private const val SINK = 6
private const val LEN = 150f

/** The Thunder Naag: comes out of the notch, runs round the capsule, roams when called, and sinks back. Units are dp. */
internal class LandNaag(private val cx: Float, private val capsule: () -> Blob) {
    private var st = GONE
    private var st0 = 0f
    private var x = cx
    private var y = 13f
    private var vx = 0f
    private var vy = 0f
    private var fromX = cx
    private var fromY = 13f
    private var len = 0f
    private var laps = 1f
    private var done: (() -> Unit)? = null
    private var act = 0
    private var actAt = 0f
    private var t = 0f
    private val trail = ArrayList<PointF>()

    val gone get() = st == GONE
    val roaming get() = st == ROAM || st == EMERGE

    private fun go(next: Int) { st = next; st0 = 0f; fromX = x; fromY = y }

    private fun wake() {
        if (st != GONE) return
        x = cx; y = 13f; vx = 0f; vy = 0f; len = 0f
        trail.clear(); trail.add(PointF(x, y))
    }

    fun visit(rounds: Float, after: (() -> Unit)?) { wake(); laps = rounds; done = after; go(LEAD) }
    fun emerge() { if (st == ROAM || st == EMERGE || st == LEAD || st == ORBIT) return; wake(); go(EMERGE) }
    fun goHome() { done = null; if (st != GONE && st != SINK && st != HOME) go(HOME) }

    /** A point on the outline of the capsule / card, s = 0..1 clockwise from the top centre. */
    private fun ring(s: Float): PointF {
        val b = capsule()
        val g = 9f
        val w = b.w + g * 2
        val h = b.h + g * 2
        val top = b.y - g
        val r = min(b.r + g, min(h / 2, w / 2))
        val path = Path().apply {
            val l = b.x - w / 2
            val rt = b.x + w / 2
            moveTo(b.x, top)
            lineTo(rt - r, top)
            arcTo(rt - 2 * r, top, rt, top + 2 * r, -90f, 90f, false)
            arcTo(rt - 2 * r, top + h - 2 * r, rt, top + h, 0f, 90f, false)
            arcTo(l, top + h - 2 * r, l + 2 * r, top + h, 90f, 90f, false)
            arcTo(l, top, l + 2 * r, top + 2 * r, 180f, 90f, false)
            close()
        }
        val m = PathMeasure(path, false)
        val p = FloatArray(2)
        m.getPosTan(m.length * ((s % 1f + 1f) % 1f), p, null)
        return PointF(p[0], p[1])
    }

    private fun ease(u: Float) = if (u < .5f) 4 * u * u * u else 1 - (-2 * u + 2).pow(3) / 2

    private fun bezier(a: Float, b: Float, c: Float, d: Float, u: Float): Float {
        val m = 1 - u
        return m * m * m * a + 3 * m * m * u * b + 3 * m * u * u * c + u * u * u * d
    }

    private fun path(px: Float, py: Float, dt: Float) {
        if (dt > 0f) { vx = (px - x) / dt; vy = (py - y) / dt }
        x = px; y = py
    }

    private fun roamTarget(): PointF {
        val q = t - actAt
        return when (act) {
            0 -> PointF(cx + cos(t * 1.8f) * 44f, 40f + sin(t * 1.8f) * 24f)
            1 -> PointF(cx + cos(t * 1.1f) * 17f, 66f + sin(t * 1.1f) * 10f)
            2 -> PointF(cx + sin(t * 2f) * 62f, 92f + abs(sin(t * 2f)) * 26f)
            3 -> PointF(cx + sin(t * .8f) * 145f, 260f + sin(t * 1.3f) * 190f)
            4 -> PointF(cx + sin(t * 1.6f) * 100f, 160f + sin(t * 3.2f) * 55f)
            5 -> PointF(cx + cos(t * 4f) * 34f, 110f + sin(t * 4f) * 34f)
            6 -> PointF(cx + 75f * sin(t * 1.8f).pow(3),
                190f - 4.6f * (13 * cos(t * 1.8f) - 5 * cos(t * 3.6f) - 2 * cos(t * 5.4f) - cos(t * 7.2f)))
            7 -> PointF(cx, if (q < 2.2f) 110f else 145f)
            else -> PointF(cx + cos(t * 1.4f) * 120f, 220f + sin(t * 2.1f) * 80f)
        }
    }

    private fun move(dt: Float, ringing: Boolean) {
        st0 += dt
        when (st) {
            LEAD -> {
                val u = min(st0 / .6f, 1f)
                val e = ease(u)
                val s = ring(0f)
                path(bezier(fromX, fromX - 70f, s.x - 90f, s.x, e), bezier(fromY, fromY + 30f, s.y - 8f, s.y, e), dt)
                if (u == 1f) go(ORBIT)
            }
            ORBIT -> {
                val u = st0 / 1.7f
                val p = ring(u)
                path(p.x, p.y, dt)
                if (!ringing && u >= laps) {
                    val after = done
                    done = null
                    after?.invoke()
                    go(if (Thunderland.naagOut && after == null) ROAM else HOME)
                }
            }
            EMERGE -> {
                val u = min(st0 / 1.1f, 1f)
                val e = ease(u)
                path(bezier(cx, cx, cx - 120f, cx - 30f, e), bezier(13f, 110f, 120f, 70f, e), dt)
                if (u == 1f) { go(ROAM); actAt = t }
            }
            ROAM -> {
                if (t - actAt > 6f) { act = (act + 1) % 9; actAt = t }
                val to = roamTarget()
                val k = if (act == 1) 14f else 38f
                vx += ((to.x - x) * k - vx * 10f) * dt
                vy += ((to.y - y) * k - vy * 10f) * dt
                x += vx * dt
                y += vy * dt
            }
            HOME -> {
                val u = min(st0 / .75f, 1f)
                val e = ease(u)
                path(bezier(fromX, fromX + vx * .04f, cx, cx, e), bezier(fromY, fromY + vy * .04f, 70f, 13f, e), if (u < .1f) 0f else dt)
                if (u == 1f) go(SINK)
            }
            SINK -> {
                len -= LEN * 2.6f * dt
                if (len <= 0f) { len = 0f; st = GONE }
                return
            }
        }
        len = min(LEN, len + 420f * dt)
        val h = trail.first()
        if (hypot(x - h.x, y - h.y) > 1.5f) {
            trail.add(0, PointF(x, y))
            var sum = 0f
            for (i in 1 until trail.size) {
                sum += hypot(trail[i].x - trail[i - 1].x, trail[i].y - trail[i - 1].y)
                if (sum > LEN + 10f) { while (trail.size > i + 1) trail.removeAt(trail.lastIndex); break }
            }
        }
    }

    /** [n] + 1 points (or fewer) spaced evenly along the trail, head first. */
    private fun spine(n: Int): List<PointF> {
        val out = arrayListOf(PointF(x, y))
        val step = len / n
        var px = x
        var py = y
        var i = 0
        var acc = 0f
        var need = step
        while (out.size <= n && i < trail.size) {
            val q = trail[i]
            val dist = hypot(q.x - px, q.y - py)
            if (acc + dist >= need && dist > 0f) {
                val f = (need - acc) / dist
                px += (q.x - px) * f
                py += (q.y - py) * f
                out.add(PointF(px, py))
                acc = 0f
                need = step
            } else {
                acc += dist
                px = q.x
                py = q.y
                i++
            }
        }
        return out
    }

    private val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF06070D.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 13f; typeface = Typeface.DEFAULT_BOLD }

    private fun draw(c: Canvas, color: Int) {
        if (len < 4f) return
        val p = spine(34)
        val n = p.size
        if (n < 3) return
        val left = ArrayList<PointF>(n)
        val right = ArrayList<PointF>(n)
        for (i in 0 until n) {
            val a = p[maxOf(0, i - 1)]
            val b = p[minOf(n - 1, i + 1)]
            val g = atan2(a.y - b.y, a.x - b.x)
            val w = 5.6f * (1f - i / n.toFloat()).pow(.7f) + .3f
            left.add(PointF(p[i].x - sin(g) * w, p[i].y + cos(g) * w))
            right.add(PointF(p[i].x + sin(g) * w, p[i].y - cos(g) * w))
        }
        val body = Path()
        body.moveTo(left[0].x, left[0].y)
        for (q in left) body.lineTo(q.x, q.y)
        for (i in n - 1 downTo 0) body.lineTo(right[i].x, right[i].y)
        body.close()
        dark.setShadowLayer(9f, 0f, 0f, color)
        c.drawPath(body, dark)
        edge.color = color
        edge.strokeWidth = 1.5f
        c.drawPath(body, edge)
        val inner = Path()
        inner.moveTo(p[minOf(2, n - 1)].x, p[minOf(2, n - 1)].y)
        for (i in 3 until (n * 3 / 4)) inner.lineTo(p[i].x, p[i].y)
        edge.color = 0x66FFFFFF
        edge.strokeWidth = 1.2f
        c.drawPath(inner, edge)

        val angle = Math.toDegrees(atan2(p[0].y - p[2].y, p[0].x - p[2].x).toDouble()).toFloat()
        val head = Path().apply {
            moveTo(12f, 0f); cubicTo(11f, -6f, 3f, -8.5f, -4f, -6.5f); quadTo(-8f, -3f, -7f, 0f)
            quadTo(-8f, 3f, -4f, 6.5f); cubicTo(3f, 8.5f, 11f, 6f, 12f, 0f); close()
        }
        c.save()
        c.translate(p[0].x, p[0].y)
        c.rotate(angle)
        c.drawPath(head, dark)
        edge.color = color
        edge.strokeWidth = 1.6f
        c.drawPath(head, edge)
        white.color = Color.WHITE
        val closed = (st == ROAM && act == 1) || t % 3.4f < .12f
        val eye = if (closed) .3f else 1.3f
        for (e in floatArrayOf(-3f, 3f)) c.drawOval(1.5f, e - eye, 5.5f, e + eye, white)
        c.restore()
    }

    private fun bubble(c: Canvas, s: String, bx: Float, by: Float) {
        val w = white.measureText(s) + 22f
        val px = bx.coerceIn(w / 2 + 6f, maxOf(w / 2 + 6f, cx * 2 - w / 2 - 6f))
        dark.clearShadowLayer()
        dark.alpha = 220
        c.drawRoundRect(px - w / 2, by - 19f, px + w / 2, by + 9f, 14f, 14f, dark)
        dark.alpha = 255
        c.drawText(s, px, by, white)
    }

    fun frame(c: Canvas, dt: Float, color: Int, ringing: Boolean) {
        t += dt
        if (st == ORBIT && (Thunderland.current == null || Thunderland.hidden)) { done = null; go(if (Thunderland.naagOut) ROAM else HOME) }
        if (ringing && (st == GONE || st == ROAM)) visit(1f, null)
        if (st == GONE) return
        move(dt, ringing)
        if (st == GONE) return
        draw(c, color)
        if (st != ROAM) return
        val q = t - actAt
        if (act == 1 && q > 1f) bubble(c, "z z z", x + 30f, y - 12f)
        if (act == 7) {
            if (q < 2.2f) bubble(c, if (q < 1.1f) "aa\u2026" else "aaa\u2026 aaa\u2026", x, y - 22f)
            else if (q < 3.4f) bubble(c, "CHHOOO!", x, y - 28f)
        }
        if (act == 8) {
            c.save(); c.scale(-1f, 1f, cx, 0f); draw(c, color); c.restore()
            bubble(c, "Main asli hoon!", x, y - 24f)
        }
        if (act == 6 && q > 2f) bubble(c, "\u2764 sirf aap ke liye", cx, 290f)
    }
}
