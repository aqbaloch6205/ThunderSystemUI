package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.*
import java.util.Random
import kotlin.math.sin

/** v193: Thunder charging animation, shown for a few seconds on plug-in. Tap to close. thunder_charge_anim 0 = off. */
@SuppressLint("StaticFieldLeak")
internal object ChargeAnim {
    private var view: ChargeView? = null
    private var registered = false

    fun install(app: Context) {
        if (registered) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.action == Intent.ACTION_POWER_CONNECTED) show(app) else view?.close()
            }
        }
        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
            addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_SCREEN_OFF)
        }
        try { app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED); registered = true }
        catch (t: Throwable) { Log.w("ThunderCharge", "register", t) }
    }

    private fun show(app: Context) {
        try {
            if (view != null || Settings.System.getInt(app.contentResolver, "thunder_charge_anim", 1) == 0) return
            // never cover a call
            if (app.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return
            val lp = WindowManager.LayoutParams(-1, -1, 2020,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT)
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0
            lp.title = "ThunderCharge"
            val v = ChargeView(app)
            app.getSystemService(WindowManager::class.java).addView(v, lp)
            view = v
        } catch (t: Throwable) { Log.e("ThunderCharge", "show", t) }
    }

    private class ChargeView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val born = SystemClock.uptimeMillis()
        private var shown = 0f // 0 hidden .. 1 open
        private var anim: ValueAnimator? = null
        private var closing = false
        private val battery = ctx.getSystemService(BatteryManager::class.java)
        private val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        private val color = if (level < 20) 0xFFFF4D6A.toInt() else if (level < 80) 0xFF5CE1FF.toInt() else 0xFF4DFFB4.toInt()
        private val auto = Runnable { close() }
        private val wireless = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_WIRELESS

        private fun run(to: Float, ms: Long, end: () -> Unit) {
            anim?.cancel()
            anim = ValueAnimator.ofFloat(shown, to).apply {
                duration = ms
                addUpdateListener { shown = it.animatedValue as Float; invalidate(); if (shown == to) end() }
                start()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            run(1f, 450) {}
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            postDelayed(auto, 3800)
        }

        override fun onDetachedFromWindow() { removeCallbacks(auto); anim?.cancel(); super.onDetachedFromWindow() }

        fun close() {
            if (closing) return
            closing = true
            run(0f, 300) {
                post {
                    try { context.getSystemService(WindowManager::class.java).removeView(this) } catch (_: Throwable) {}
                    if (view === this) view = null
                }
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) close(); return true }

        private fun fade(c: Int, a: Float) = (c and 0xFFFFFF) or ((255 * a.coerceIn(0f, 1f)).toInt() shl 24)

        private fun line(width: Float, c: Int) { p.style = Paint.Style.STROKE; p.strokeWidth = width * d; p.strokeCap = Paint.Cap.ROUND; p.color = c }

        private fun text(c: Canvas, s: String, y: Float, sp: Float, a: Float) {
            p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, a)
            p.textSize = sp * d; p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
            c.drawText(s, width / 2f, y, p)
        }

        override fun onDraw(c: Canvas) {
            val t = (SystemClock.uptimeMillis() - born) / 1000f
            val cx = width / 2f
            val cy = height * 0.45f
            val r = minOf(width, height) * 0.27f * (0.7f + 0.3f * shown)
            val fill = (t / 1.4f).coerceAtMost(1f).let { 1f - (1f - it) * (1f - it) } * level / 100f
            c.drawColor(fade(0x04060C, 0.95f * shown))

            // lightning feeding the core from the port
            if (t < 1.6f) for (i in 0..2) {
                val rnd = Random((t * 18).toLong() * 3 + i)
                path.reset(); path.moveTo(cx + (i - 1) * 30 * d, height.toFloat())
                for (n in 1..9) path.lineTo(cx + (i - 1) * 30 * d * (1f - n / 10f) + (rnd.nextFloat() - 0.5f) * 34 * d, height - (height - cy - r) * n / 10f)
                path.lineTo(cx, cy + r)
                val a = shown * (1f - t / 1.6f)
                line(7f, fade(color, a * 0.3f)); c.drawPath(path, p)
                line(1.5f, fade(Color.WHITE, a)); c.drawPath(path, p)
            }

            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = RadialGradient(cx, cy, r * 2.2f, fade(color, 0.3f * shown), fade(color, 0f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 2.2f, p)
            p.shader = null

            // liquid level inside the core: two waves
            c.save()
            path.reset(); path.addCircle(cx, cy, r, Path.Direction.CW); c.clipPath(path)
            c.drawColor(fade(0x121826, shown))
            val top = cy + r - 2 * r * fill
            for (w in 0..1) {
                path.reset(); path.moveTo(cx - r, cy + r)
                for (n in 0..24) path.lineTo(cx - r + 2 * r * n / 24f, top + 7 * d * sin(n * 0.4f + t * (4f + w * 1.5f) + w * 2f))
                path.lineTo(cx + r, cy + r); path.close()
                p.style = Paint.Style.FILL; p.color = fade(color, (if (w == 0) 0.35f else 0.75f) * shown)
                c.drawPath(path, p)
            }
            // rising bubbles
            for (n in 0 until 14) {
                val k = (t * (0.25f + n % 4 * 0.08f) + n * 0.137f) % 1f
                p.color = fade(Color.WHITE, 0.45f * (1f - k) * shown)
                c.drawCircle(cx - r * 0.7f + (n * 53 % 100) / 100f * r * 1.4f, cy + r - k * (cy + r - top), (1.5f + n % 3) * d, p)
            }
            c.restore()

            for (ring in 0..1) {
                val rr = r + (12 + ring * 11) * d
                line(2.2f - ring, fade(color, shown * (0.9f - ring * 0.4f)))
                for (s in 0..2) c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, t * (if (ring == 0) 90f else -55f) + s * 120f, 70f, false, p)
            }

            text(c, "${Math.round(fill * 100)}%", cy + 22 * d, 64f, shown)
            text(c, if (level == 100) "Fully charged" else if (wireless) "Wireless charging" else "Charging", cy + r + 72 * d, 22f, shown)
            val left = try { battery.computeChargeTimeRemaining() } catch (_: Throwable) { -1L }
            if (left > 0) {
                val min = left / 60000
                text(c, (if (min >= 60) "${min / 60} h " else "") + "${min % 60} min until full", cy + r + 102 * d, 14f, 0.65f * shown)
            }
            if (!closing) postInvalidateOnAnimation()
        }
    }
}
