package com.thunder.systemui.hook

import android.view.Choreographer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/**
 * v116: QS open motion (switch `thunder_qs_motion`). Every element of the shade flies in from the side of the finger, a bit later the
 * farther it is from it. One spring follows the shade expansion; each element reads that spring's history with its own delay.
 */
class OpenMotion(private val density: Float, private val screenWidth: () -> Float, private val onFrame: () -> Unit) {
    /** Screen x of the pull. 0 or less = unknown, the middle is used. */
    var touchX = 0f

    private val times = LongArray(SAMPLES)
    private val values = FloatArray(SAMPLES)
    private var head = 0
    private var count = 0
    private var value = 0f
    private var velocity = 0f
    private var target = 0f
    private var lastNanos = 0L
    private var settledAt = 0L
    private var now = 0L

    var running = false
        private set(v) { field = v; ShadeGlass.frozen = v }
    /** Goes up with every new run: recorded pictures of an older run are stale. */
    var run = 0
        private set

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(nanos: Long) {
            if (!running) return
            now = nanos / 1_000_000L
            val dt = if (lastNanos == 0L) 1f / 120f else ((nanos - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
            lastNanos = nanos
            step(dt)
            val still = abs(value - target) < 0.001f && abs(velocity) < 0.01f
            if (still) { value = target; velocity = 0f; if (settledAt == 0L) settledAt = now } else settledAt = 0L
            record()
            if (still && now - settledAt > MAX_DELAY_MS + 40L) running = false
            else Choreographer.getInstance().postFrameCallback(this)
            onFrame()
        }
    }

    fun to(f: Float) {
        target = f.coerceIn(0f, 1f)
        if (running || abs(value - target) <= 0.001f) return
        running = true
        run++
        lastNanos = 0L
        settledAt = 0L
        count = 0
        now = System.nanoTime() / 1_000_000L
        record()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    /** Jump there without motion (shade closed, rotation). */
    fun snap(f: Float) {
        running = false
        Choreographer.getInstance().removeFrameCallback(frame)
        value = f.coerceIn(0f, 1f)
        target = value
        velocity = 0f
        count = 0
    }

    private fun step(dt: Float) {
        var left = dt
        while (left > 0f) {
            val h = min(left, 0.004f)
            velocity += (-STIFFNESS * (value - target) - DAMPING * velocity) * h
            value += velocity * h
            left -= h
        }
    }

    private fun record() {
        head = (head + 1) % SAMPLES
        times[head] = now
        values[head] = value
        if (count < SAMPLES) count++
    }

    private fun valueAt(time: Long): Float {
        var i = head
        repeat(count) {
            if (times[i] <= time) return values[i]
            i = (i - 1 + SAMPLES) % SAMPLES
        }
        return if (count == 0) value else values[(head - count + 1 + SAMPLES) % SAMPLES]
    }

    private fun anchor() = if (touchX > 0f) touchX else screenWidth() / 2f

    /** Progress of the element resting at screen position [cx], [cy]. */
    fun progress(cx: Float, cy: Float): Float {
        if (!running) return value
        val delay = (hypot(cx - anchor(), cy) / density * 0.15f).toLong().coerceAtMost(MAX_DELAY_MS)
        return valueAt(now - delay).coerceIn(0f, 1.15f)
    }

    fun offsetX(cx: Float, cy: Float, p: Float): Float {
        val half = screenWidth() / 2f
        val side = ((anchor() - half) / half).coerceIn(-1f, 1f)
        return ((anchor() - cx) * 0.07f + side * abs(cy) * 0.02f) * (1f - p)
    }

    fun offsetY(cy: Float, p: Float): Float = (-cy * 0.025f - 10f * density) * (1f - p)

    fun scale(p: Float): Float = 1f - 0.07f * (1f - p)

    fun alpha(p: Float): Float = ((p - 0.15f) / 0.75f).coerceIn(0f, 1f)

    private companion object {
        const val SAMPLES = 128
        const val STIFFNESS = 1300f
        val DAMPING = 2f * 0.92f * sqrt(STIFFNESS)
        const val MAX_DELAY_MS = 90L
    }
}
