package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import com.thunder.systemui.NetSpeedArt
import com.thunder.systemui.StatusKeys

/**
 * Network speed, added by [BarTuner] as the first child of the icon side of the home status bar (no smali needed).
 * Reads the byte counters once a second, takes its colour from the Wi-Fi / signal tint of the same bar (so it follows
 * the dark / light bar like every other icon) and draws with [NetSpeedArt]. Off by default, `thunder_sb_speed`.
 */
@SuppressLint("ViewConstructor")
internal class NetSpeedView private constructor(ctx: Context) : View(ctx) {
    private val paint = Paint()
    private val main = Handler(Looper.getMainLooper())
    private var style = NetSpeedArt.NUMBER
    private var hideIdle = false
    private var down = 0L
    private var up = 0L
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastAt = 0L
    private var running = false
    private var color = 0xFFFFFFFF.toInt()

    private val tick = object : Runnable {
        override fun run() {
            sample()
            if (running) main.postDelayed(this, 1000)
        }
    }
    private val settings = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val iconIds by lazy {
        listOf("wifi_signal", "mobile_signal").map { resources.getIdentifier(it, "id", "com.android.systemui") }.filter { it != 0 }
    }
    private val tintWatch = ViewTreeObserver.OnPreDrawListener {
        val c = iconTint() ?: fallbackTint()
        if (c != color) { color = c; invalidate() }
        true
    }

    private fun iconTint(): Int? {
        var up = parent as? View
        var steps = 0
        while (up != null && steps++ < 6) {
            for (id in iconIds) {
                val icon = up.findViewById<View>(id) as? ImageView ?: continue
                val tint = icon.imageTintList ?: continue
                if (icon.isShown) return tint.getColorForState(icon.drawableState, tint.defaultColor)
            }
            up = up.parent as? View
        }
        return null
    }

    private fun fallbackTint(): Int {
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return -1
        val id = resources.getIdentifier("clock", "id", "com.android.systemui")
        return (if (id != 0) rootView.findViewById<View>(id) as? TextView else null)?.currentTextColor ?: -1
    }

    private fun int(key: String, def: Int): Int =
        try { Settings.System.getInt(context.contentResolver, key, def) } catch (_: Throwable) { def }

    fun refresh() {
        style = int(StatusKeys.SPEED_STYLE, NetSpeedArt.NUMBER).coerceIn(0, NetSpeedArt.count - 1)
        hideIdle = int(StatusKeys.SPEED_IDLE, 0) != 0
        showIfNeeded()
        requestLayout()
        invalidate()
    }

    private fun showIfNeeded() {
        val v = if (hideIdle && down == 0L && up == 0L) GONE else VISIBLE
        if (visibility != v) visibility = v
    }

    private fun sample() {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = SystemClock.elapsedRealtime()
        if (rx < 0 || tx < 0) { // no counters on this device
            down = 0; up = 0
        } else if (lastRx >= 0 && now > lastAt) {
            val dt = (now - lastAt).coerceAtLeast(1)
            down = ((rx - lastRx).coerceAtLeast(0) * 1000L) / dt
            up = ((tx - lastTx).coerceAtLeast(0) * 1000L) / dt
        }
        lastRx = rx; lastTx = tx; lastAt = now
        showIfNeeded()
        invalidate()
    }

    private fun start() {
        if (running) return
        running = true
        lastRx = -1L // first sample only sets the baseline
        main.post(tick)
    }

    private fun stop() {
        running = false
        main.removeCallbacks(tick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        for (k in listOf(StatusKeys.SPEED_STYLE, StatusKeys.SPEED_IDLE)) {
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, settings)
        }
        viewTreeObserver.addOnPreDrawListener(tintWatch)
        refresh()
        if (windowVisibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        context.contentResolver.unregisterContentObserver(settings)
        viewTreeObserver.removeOnPreDrawListener(tintWatch)
        super.onDetachedFromWindow()
    }

    // screen off: no need to count
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) start() else stop()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension(
            NetSpeedArt.width(style, d, paint).toInt() + (6 * d).toInt(), // 3 dp room each side
            resolveSize((26 * d).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        // the tint alpha goes over the whole text, like on the signal icons
        val alpha = color ushr 24
        if (alpha < 255) c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), alpha) else c.save()
        c.translate(3 * d, 0f)
        NetSpeedArt.draw(c, style, down, up, width - 6 * d, height.toFloat(), d, color or 0xFF000000.toInt(), paint)
        c.restore()
    }

    companion object {
        /** Adds or removes the view in [end] (the icon side of the bar) to match `thunder_sb_speed`. */
        fun sync(end: View?, refresh: Boolean = true) {
            val g = end as? ViewGroup ?: return
            val ctx = g.context
            val on = try { Settings.System.getInt(ctx.contentResolver, StatusKeys.SPEED, 0) != 0 } catch (_: Throwable) { false }
            var cur: NetSpeedView? = null
            for (i in 0 until g.childCount) (g.getChildAt(i) as? NetSpeedView)?.let { cur = it }
            val have = cur
            when {
                on && have == null -> g.addView(NetSpeedView(ctx), 0, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
                !on && have != null -> g.removeView(have)
                have != null && refresh -> have.refresh()
            }
        }
    }
}
