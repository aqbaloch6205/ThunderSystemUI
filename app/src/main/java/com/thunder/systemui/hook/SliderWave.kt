package com.thunder.systemui.hook

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** v186: the volume panel's liquid wave for the shade sliders: the level edge sloshes when the value changes, then settles flat. */
internal object SliderWave {
    private class State(var value: Float, var slosh: Float, var at: Long)
    private val states = HashMap<Any, State>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    fun moving(key: Any) = (states[key]?.slosh ?: 0f) > 0.03f

    /** Starts a slosh even when the value did not change (panel opens, key press at min / max). */
    fun poke(key: Any, value: Float) { states[key] = State(value, 1f, SystemClock.uptimeMillis()) }

    /**
     * Draws the level of [track] up to [edge] (the y of its top when [vertical], else the x of its end). The canvas must already be
     * clipped to the track outline. [value] (0..1) is what starts the wave. Returns true while the owner has to keep redrawing.
     */
    fun draw(c: Canvas, key: Any, track: RectF, edge: Float, value: Float, vertical: Boolean, color: Int, d: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val s = states.getOrPut(key) { State(value, 0f, now) }
        s.slosh *= exp(-(now - s.at) / 260f)
        s.at = now
        if (abs(value - s.value) > 0.001f) { s.slosh = 1f; s.value = value }
        val on = s.slosh > 0.03f
        val amp = if (on && value > 0.01f && value < 0.99f) 4.5f * d * s.slosh else 0f
        val phase = (now % 100000L) * 0.0134f
        p.style = Paint.Style.FILL
        for (layer in 0..1) {
            path.reset()
            if (vertical) path.moveTo(track.left, track.bottom) else path.moveTo(track.left, track.top)
            for (n in 0..16) {
                val off = amp * sin(phase * (1 + layer * 0.4f) + n * 0.42f + layer * 2.2f)
                if (vertical) path.lineTo(track.left + track.width() * n / 16f, edge + off)
                else path.lineTo(edge + off, track.top + track.height() * n / 16f)
            }
            if (vertical) path.lineTo(track.right, track.bottom) else path.lineTo(track.left, track.bottom)
            path.close()
            // the back wave is see-through, the front one is the level itself
            p.color = if (layer == 0) (color and 0x00FFFFFF) or (((color ushr 24) * 2 / 5) shl 24) else color
            c.drawPath(path, p)
        }
        return on
    }
}
