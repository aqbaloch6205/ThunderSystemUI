package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock

/**
 * v183: the tile tap effects (1 drop, 2 liquid, 3 light, 4 sparks, 5 radar, 6 mix; same `thunder_qs_tap` setting) on the slider fills.
 * While a run is on, the level edge also moves like liquid. 0 = off, plain flat fill.
 */
internal object SliderFx {
    private const val MS = 900L
    private class Run(val at: Long, val kind: Int)
    private val runs = HashMap<String, Run>()
    private var mix = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val liquid = Path()
    private val band = LinearGradient(0f, 0f, 1f, 1f, intArrayOf(0x00FFFFFF, -1, 0x00FFFFFF), null, Shader.TileMode.CLAMP)

    /** Starts a run; one that is already going is not restarted. */
    fun fire(key: String, tap: Int) {
        if (tap == 0 || !ValueAnimator.areAnimatorsEnabled() || running(key)) return
        runs[key] = Run(SystemClock.uptimeMillis(), if (tap < 6) tap else 1 + (mix++ % 5))
    }

    fun running(key: String) = runs[key]?.let { SystemClock.uptimeMillis() - it.at < MS } == true

    /**
     * Draws the level and its effect. The canvas must already be clipped to the [track] outline. [edge] is where the level ends:
     * x for a flat slider, y (the top of the fill) for a [vertical] one. Returns true while the owner has to keep redrawing.
     */
    fun draw(c: Canvas, key: String, track: RectF, edge: Float, vertical: Boolean, fill: Paint, accent: Int, d: Float): Boolean {
        val run = runs[key]
        val q = if (run == null) 1f else (SystemClock.uptimeMillis() - run.at) / MS.toFloat()
        val live = run != null && q < 1f
        val amp = if (live && edge > (if (vertical) track.top else track.left)) 4.5f * d * (1f - q) * minOf(1f, q * 6f) else 0f

        // the fill, with a wavy level edge while the run is on
        shape.reset()
        if (vertical) {
            shape.moveTo(track.left, track.bottom)
            for (i in 0..16) {
                val t = i / 16f
                shape.lineTo(track.left + track.width() * t, edge + kotlin.math.sin(t * 7f + q * 17f) * amp)
            }
            shape.lineTo(track.right, track.bottom)
        } else {
            shape.moveTo(track.left, track.top)
            for (i in 0..16) {
                val t = i / 16f
                shape.lineTo(edge + kotlin.math.sin(t * 5f + q * 17f) * amp, track.top + track.height() * t)
            }
            shape.lineTo(track.left, track.bottom)
        }
        shape.close()
        c.drawPath(shape, fill)
        if (!live || run == null) return false

        // white on the glass, then the icon colour on the white level
        effect(c, run.kind, q, track, edge, vertical, 0xFFFFFF, d)
        c.save()
        c.clipPath(shape)
        effect(c, run.kind, q, track, edge, vertical, accent and 0x00FFFFFF, d)
        c.restore()
        return true
    }

    private fun effect(c: Canvas, kind: Int, q: Float, r: RectF, edge: Float, vertical: Boolean, rgb: Int, d: Float) {
        fun col(a: Float) = ((255 * a).toInt().coerceIn(0, 255) shl 24) or rgb
        // everything starts where the finger is: the level edge
        val x = if (vertical) r.centerX() else edge.coerceIn(r.left, r.right)
        val y = if (vertical) edge.coerceIn(r.top, r.bottom) else r.centerY()
        val far = maxOf(r.width(), r.height())
        val left = 1f - q
        val ease = 1f - left * left * left
        p.shader = null
        p.style = Paint.Style.FILL
        when (kind) {
            1 -> { // water drop: rings
                p.color = col(0.25f * left * left)
                c.drawCircle(x, y, far * ease, p)
                p.style = Paint.Style.STROKE
                for (i in 0..2) {
                    val k = ((q - i * 0.16f) / 0.68f).coerceIn(0f, 1f)
                    if (k <= 0f || k >= 1f) continue
                    p.strokeWidth = (4f * (1f - k) + 0.8f) * d
                    p.color = col(0.7f * (1f - k))
                    c.drawCircle(x, y, far * 0.7f * (1f - (1f - k) * (1f - k)), p)
                }
            }
            2 -> { // liquid: two waves running through the pill
                val fade = if (q < 0.6f) 1f else left / 0.4f
                for (layer in 0..1) {
                    liquid.reset()
                    liquid.moveTo(r.left, r.bottom)
                    for (i in 0..24) {
                        val t = i / 24f
                        val level = if (vertical) r.bottom - (r.bottom - edge) * minOf(1f, ease * 1.1f) else r.centerY() + (layer * 5f - 2f) * d
                        liquid.lineTo(r.left + r.width() * t, level + kotlin.math.sin(t * (if (vertical) 7f else 14f) + q * (if (layer == 0) 16f else -12f) + layer * 2f) * 6f * d)
                    }
                    liquid.lineTo(r.right, r.bottom)
                    liquid.close()
                    p.color = col(0.24f * fade)
                    c.drawPath(liquid, p)
                }
            }
            3 -> { // light: a soft sweep along the slider
                val w = far * 0.35f
                val at = -w + (far + 2f * w) * ease
                c.save()
                if (vertical) { c.translate(r.left, r.bottom - at - w); c.scale(r.width(), w) } else { c.translate(r.left + at, r.top); c.scale(w, r.height()) }
                p.shader = band
                p.colorFilter = PorterDuffColorFilter(rgb or (0xFF shl 24), PorterDuff.Mode.SRC_IN) // the sweep takes the colour too
                p.color = col(0.6f)
                c.drawRect(0f, 0f, 1f, 1f, p)
                p.colorFilter = null
                c.restore()
                p.shader = null
            }
            4 -> { // sparks
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                p.strokeWidth = 2.2f * d
                p.color = col(0.9f * left)
                val reach = minOf(r.width(), r.height()) * 1.3f
                for (i in 0 until 14) {
                    val a = i * 2.39996f
                    val len = reach * (0.55f + 0.45f * ((i * 7) % 5) / 4f)
                    val dx = kotlin.math.cos(a)
                    val dy = kotlin.math.sin(a)
                    c.drawLine(x + dx * len * ease, y + dy * len * ease, x + dx * (len * ease + 6f * d * left), y + dy * (len * ease + 6f * d * left), p)
                }
            }
            else -> { // radar: a turning beam and a ring
                p.color = col(0.3f * left)
                val rad = minOf(r.width(), r.height()) * 1.4f
                c.drawArc(x - rad, y - rad, x + rad, y + rad, q * 720f, 70f, true, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f * d
                p.color = col(0.6f * left)
                c.drawCircle(x, y, rad * ease, p)
            }
        }
    }
}
