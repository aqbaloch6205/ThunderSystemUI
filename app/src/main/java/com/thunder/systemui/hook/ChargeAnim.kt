package com.thunder.systemui.hook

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

/** v196: Thunder charging, frosted background, style picked by thunder_charge_style (ChargeArt), shown for a few seconds on plug-in. Tap to close. thunder_charge_anim 0 = off. */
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
            if (view != null || Settings.System.getInt(app.contentResolver, ChargeArt.KEY_ON, 1) == 0) return
            // never cover a call
            if (app.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return
            val lp = WindowManager.LayoutParams(-1, -1, 2020,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                PixelFormat.TRANSLUCENT)
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0
            lp.title = "ThunderCharge"
            // full blur from the very first frame: ramping it up with layout updates showed up late
            val wm = app.getSystemService(WindowManager::class.java)
            if (wm.isCrossWindowBlurEnabled) lp.blurBehindRadius = blurRadius(app, 1f)
            val style = Settings.System.getInt(app.contentResolver, ChargeArt.KEY_STYLE, ChargeArt.PARTICLES)
            val v = ChargeView(app, style.coerceIn(0, ChargeArt.NAMES.size - 1))
            wm.addView(v, lp)
            view = v
        } catch (t: Throwable) { Log.e("ThunderCharge", "show", t) }
    }

    /** 16 steps, so closing does not need a layout update every frame. */
    private fun blurRadius(c: Context, amount: Float) = (amount * 16).toInt() * (3 * c.resources.displayMetrics.density).toInt()

    private class ChargeView(ctx: Context, style: Int) : View(ctx) {
        private val art = ChargeArt(ctx, style)
        private var born = 0L
        private var closedAt = 0L
        private val auto = Runnable { close() }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            born = SystemClock.uptimeMillis()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            // second tap when the number locks in
            postDelayed({ performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }, 1700)
            postDelayed(auto, 4600)
        }

        override fun onDetachedFromWindow() { removeCallbacks(auto); super.onDetachedFromWindow() }

        fun close() {
            if (closedAt != 0L) return
            closedAt = SystemClock.uptimeMillis()
            postDelayed({
                try { context.getSystemService(WindowManager::class.java).removeView(this) } catch (_: Throwable) {}
                if (view === this) view = null
            }, 800)
            invalidate()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) close(); return true }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = art.layout(w, h)

        private var radiusNow = blurRadius(ctx, 1f)

        /** Blur behind the window: on at once, faded out on close. false = the system has window blur off. */
        private fun frost(amount: Float): Boolean {
            val wm = context.getSystemService(WindowManager::class.java)
            if (!wm.isCrossWindowBlurEnabled) return false
            val radius = blurRadius(context, amount)
            val lp = layoutParams as? WindowManager.LayoutParams ?: return false
            if (radius != radiusNow) {
                radiusNow = radius
                lp.blurBehindRadius = radius
                try { wm.updateViewLayout(this, lp) } catch (_: Throwable) {}
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            val t = (now - born) / 1000f
            val out = if (closedAt == 0L) 0f else ((now - closedAt) / 750f).coerceAtMost(1f)
            fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            // frosted glass: the screen stays visible, blurred and lightly tinted
            val blurred = frost(1f - ease(out))
            val shown = ease(0.4f + t / 0.25f) * (1f - ease(out))
            val tint = (255 * (if (blurred) 0.38f else 0.82f) * shown).toInt()
            c.drawColor((tint shl 24) or 0x0A0F1A)
            art.draw(c, t, out)
            if (out < 1f) postInvalidateOnAnimation()
        }
    }
}
