package com.thunder.systemui.hook

import android.graphics.Canvas
import kotlin.math.PI
import kotlin.math.sin

/** v91: live on/off motion for the quick tile icons. All drawing is on the 24 unit icon box. */
object IconMotion {
    private const val ON_MS = 620f
    private const val OFF_MS = 380f
    private class S(var on: Boolean, var at: Long)
    private val states = HashMap<String, S>()

    /** 0..1 while the tile's icon is animating, 1 at rest. The first sight of a tile never animates. */
    fun progress(spec: String, on: Boolean): Float {
        val now = android.os.SystemClock.uptimeMillis()
        val s = states.getOrPut(spec) { S(on, 0L) }
        if (s.on != on) { s.on = on; s.at = now }
        if (s.at == 0L) return 1f
        val t = (now - s.at) / (if (on) ON_MS else OFF_MS)
        if (t >= 1f) { s.at = 0L; return 1f }
        return t.coerceAtLeast(0f)
    }

    private fun stage(t: Float, from: Float, len: Float) = ((t - from) / len).coerceIn(0f, 1f)
    private fun wave(t: Float) = sin(PI * t).toFloat()
    private fun out(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)
    /** Ease out with a small overshoot. */
    private fun back(t: Float): Float { val x = t - 1f; return 1f + 2.7f * x * x * x + 1.7f * x * x }
    /** Damped left-right shake, in degrees. */
    private fun shake(t: Float, deg: Float) = (sin(t * PI * 6) * (1f - t)).toFloat() * deg

    /** Motion of the whole icon (also used for stock drawables and every icon look). */
    fun whole(c: Canvas, name: String?, on: Boolean, t: Float) {
        if (t >= 1f) return
        if (!on) {
            val k = 1f - 0.18f * wave(t)
            c.scale(k, k, 12f, 12f)
            when (name) {
                "rotate" -> c.rotate(-180f * out(t), 12f, 12f)
                "moon" -> c.rotate(25f * wave(t), 12f, 12f)
                "plane" -> c.translate(0f, 2.5f * wave(t))
                "bell", "alarm" -> c.rotate(shake(t, 8f), 12f, 4f)
            }
            return
        }
        val pop = 1f + 0.22f * wave(t)
        when (name) {
            // take off to the top right, come back in from the bottom left
            "plane" -> if (t < 0.4f) {
                val k = stage(t, 0f, 0.4f); c.translate(13f * k * k, -13f * k * k); c.scale(1f - k, 1f - k, 12f, 12f)
            } else {
                val k = back(stage(t, 0.4f, 0.6f)); c.translate(-13f * (1f - k), 13f * (1f - k))
                val z = stage(t, 0.4f, 0.3f); c.scale(z, z, 12f, 12f)
            }
            "rotate" -> Unit
            "dark" -> c.rotate(360f * back(t), 12f, 12f)
            "moon" -> { c.rotate(-60f * (1f - back(t)), 12f, 12f); c.scale(pop, pop, 12f, 12f) }
            "bell", "alarm" -> { c.rotate(shake(t, 22f), 12f, 4f); c.scale(pop, pop, 12f, 12f) }
            "bt" -> c.scale(kotlin.math.cos(2 * PI * out(t)).toFloat(), 1f, 12f, 12f)
            "location" -> c.translate(0f, -7f * (1f - back(t)))
            "home" -> { val k = 0.55f + 0.45f * back(t); c.scale(k, k, 12f, 21f) }
            "wifi", "data", "cast", "nfc", "saver", "hotspot", "record", "torch", "dac", "blur", "qr", "dim" -> Unit
            "sim" -> c.scale(kotlin.math.cos(2 * PI * out(t)).toFloat(), 1f, 12f, 12f)
            "invert" -> c.rotate(360f * back(t), 12f, 12f)
            else -> c.scale(pop, pop, 12f, 12f)
        }
    }

    /** Motion of one part of a Solid icon. Returns the part's alpha, 0..1. Call inside save / restore. */
    fun part(c: Canvas, name: String, i: Int, on: Boolean, t: Float): Float {
        if (t >= 1f) return 1f
        when (name) {
            // equaliser bars bounce one after another
            "dac" -> c.scale(1f, 1f + 0.7f * sin(PI * 3 * stage(t, i * 0.08f, 0.65f)).toFloat(), 12f, 12f)
            // dots and QR blocks ripple in
            "blur", "qr", "dim" -> if (on) {
                val k = stage(t, (i % 6) * 0.08f, 0.55f)
                val z = 1f + 0.45f * wave(k)
                if (name == "qr") c.scale(z, z, if (i % 2 == 0 && i < 3) 7f else 17f, if (i < 2) 7f else 17f) else c.translate(0f, -1.8f * wave(k))
            }
            "wifi", "cast", "nfc" -> {
                // the signal travels: from the source outward when on, back inward when off
                val order = when (name) { "wifi" -> 2 - i; "cast" -> if (i == 0) 0 else 4 - i; else -> i }
                if (name == "cast" && i == 0) return 1f
                val k = stage(t, (if (on) order else 2 - order) * 0.18f, 0.5f)
                if (!on) return 1f - 0.75f * wave(k)
                val z = 0.5f + 0.5f * back(k)
                if (name == "nfc") c.scale(z, z, 7f, 12f) else if (name == "cast") c.scale(z, z, 3f, 20f) else c.scale(z, z, 12f, 19f)
                return k
            }
            "data" -> if (on) {
                val dir = if (i == 0) 1f else -1f
                c.translate(0f, dir * 9f * (1f - back(stage(t, i * 0.15f, 0.7f))))
                return stage(t, i * 0.15f, 0.3f)
            } else c.translate(0f, (if (i == 0) -2.5f else 2.5f) * wave(t))
            "rotate" -> if (on) {
                if (i < 4) c.rotate(360f * back(t), 12f, 12f) else { val k = 1f - 0.5f * wave(t); c.scale(k, k, 12f, 12f) }
            }
            "torch" -> if (on) {
                // the cap jumps off, the body is pushed down like a switch click
                c.translate(0f, if (i == 0) -2.6f * wave(t) else 1.4f * wave(stage(t, 0f, 0.5f)))
            }
            // battery level fills up from the left to the full body, then settles
            "saver" -> if (on && i == 1) c.scale(1f + 2.1f * wave(out(t)), 1f, 4.6f, 12f)
            "hotspot" -> if (on) {
                // the two links come together and lock
                val gap = 5f * (1f - back(t))
                c.translate(if (i == 0) -gap else gap, if (i == 0) gap else -gap)
            }
            "record" -> if (on) {
                val k = if (i == 0) 1.35f - 0.35f * back(t) else back(stage(t, 0.2f, 0.8f))
                c.scale(k, k, 12f, 12f)
            }
        }
        return 1f
    }
}
