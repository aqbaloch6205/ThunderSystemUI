package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import android.view.*
import kotlin.math.abs
import kotlin.math.sin

/**
 * v182: Thunder volume panel, a glass pill with a liquid level next to the volume keys. Runs inside SystemUI.
 * Bridge op "volume", controller, stream: true = shown here (the smali skips the stock dialog).
 * thunder_volume_panel 0 = stock; thunder_volume_side 0 = left (default), 1 = right.
 */
@SuppressLint("StaticFieldLeak")
object VolumePanel {
    private var view: PanelView? = null
    private var controller: Any? = null

    fun show(ctl: Any?, stream: Int): Boolean = try {
        val app = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as Application
        if (Settings.System.getInt(app.contentResolver, "thunder_volume_panel", 1) == 0) false else {
            controller = ctl
            val v = view ?: PanelView(app).also { add(app, it); view = it }
            v.bind(stream)
            visible(true)
            true
        }
    } catch (t: Throwable) { Log.e("ThunderVolume", "show failed", t); false }

    private fun visible(on: Boolean) {
        try { controller?.let { it.javaClass.getMethod("notifyVisible", Boolean::class.javaPrimitiveType).invoke(it, on) } } catch (_: Throwable) {}
    }

    private fun add(ctx: Context, v: PanelView) {
        val d = ctx.resources.displayMetrics.density
        val right = Settings.System.getInt(ctx.contentResolver, "thunder_volume_side", 0) == 1
        val lp = WindowManager.LayoutParams((56 * d).toInt(), (292 * d).toInt(), 2020 /* TYPE_VOLUME_OVERLAY */,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.CENTER_VERTICAL or if (right) Gravity.RIGHT else Gravity.LEFT
        lp.x = (12 * d).toInt(); lp.y = (-60 * d).toInt()
        lp.title = "ThunderVolume"
        ctx.getSystemService(WindowManager::class.java).addView(v, lp)
        val from = (if (right) 80 else -80) * d
        v.translationX = from; v.alpha = 0f; v.slide = from
    }

    private fun remove(v: PanelView) {
        if (view !== v) return
        view = null
        try { v.context.getSystemService(WindowManager::class.java).removeView(v) } catch (_: Throwable) {}
        visible(false)
    }

    private class PanelView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val am = ctx.getSystemService(AudioManager::class.java)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pill = RectF()
        private val clip = Path()
        private val wave = Path()
        private var blur: Drawable? = null
        private var stream = AudioManager.STREAM_MUSIC
        private var value = 0f
        private var shown = -1f
        private var slosh = 1f
        private var phase = 0f
        private var dragging = false
        var slide = 0f
        private val hide = Runnable { dismiss() }

        private fun lo() = try { am.getStreamMinVolume(stream) } catch (_: Throwable) { 0 }
        private fun hi() = maxOf(lo() + 1, am.getStreamMaxVolume(stream))

        fun bind(s: Int) {
            stream = s
            val next = ((am.getStreamVolume(s) - lo()).toFloat() / (hi() - lo())).coerceIn(0f, 1f)
            if (!dragging) { if (next != value) slosh = 1f; value = next }
            if (shown < 0f) shown = value
            animate().translationX(0f).alpha(1f).setDuration(220).withEndAction(null).start()
            armHide()
            invalidate()
        }

        private fun armHide() { removeCallbacks(hide); if (!dragging) postDelayed(hide, 2600) }

        private fun dismiss() {
            removeCallbacks(hide)
            animate().translationX(slide).alpha(0f).setDuration(180).withEndAction { remove(this) }.start()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            try { // real backdrop blur, SystemUI may use it
                val root = View::class.java.getMethod("getViewRootImpl").invoke(this)!!
                val b = root.javaClass.getMethod("createBackgroundBlurDrawable").invoke(root) as Drawable
                b.javaClass.getMethod("setBlurRadius", Int::class.javaPrimitiveType).invoke(b, (28 * d).toInt())
                b.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(b, 28 * d)
                blur = b
            } catch (t: Throwable) { Log.w("ThunderVolume", "no blur", t) }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            pill.set(0f, 0f, w, height - 64 * d)
            val r = w / 2f
            blur?.let { it.setBounds(0, 0, width, pill.bottom.toInt()); it.draw(c) }
            p.style = Paint.Style.FILL
            p.color = if (blur != null) 0x40202430 else 0xD9282C38.toInt()
            c.drawRoundRect(pill, r, r, p)

            shown += (value - shown) * 0.28f
            slosh *= 0.94f
            phase += 0.22f
            val top = pill.bottom - pill.height() * shown
            val amp = 5 * d * slosh * (if (shown > 0.01f && shown < 0.99f) 1f else 0f)
            clip.reset(); clip.addRoundRect(pill, r, r, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            for (layer in 0..1) {
                wave.reset(); wave.moveTo(0f, pill.bottom)
                for (i in 0..16) wave.lineTo(w * i / 16f, top + amp * sin(phase * (1 + layer * 0.4f) + i * 0.42f + layer * 2.2f))
                wave.lineTo(w, pill.bottom); wave.close()
                p.color = if (layer == 0) 0x66FFFFFF else 0xF2FFFFFF.toInt()
                c.drawPath(wave, p)
            }
            c.restore()

            // glass rim
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0x4DFFFFFF
            c.drawRoundRect(d / 2, d / 2, w - d / 2, pill.bottom - d / 2, r, r, p)

            val kind = when (stream) { 0, 6 -> 1; 1, 2, 5 -> 2; 4 -> 3; else -> 0 }
            val iy = pill.bottom - r
            ThunderSkin.OemIcons.draw(c, kind, r, iy, 22 * d, if (top < iy) 0xFF2F7BFF.toInt() else Color.WHITE, value)

            // ringer button under the pill
            val normal = am.ringerMode == AudioManager.RINGER_MODE_NORMAL
            p.style = Paint.Style.FILL; p.color = if (normal) 0xD9282C38.toInt() else 0xF2FFFFFF.toInt()
            val cy = height - r
            c.drawCircle(r, cy, r - 4 * d, p)
            val ink = if (normal) Color.WHITE else 0xFFFFA32B.toInt()
            ThunderSkin.OemIcons.draw(c, 2, r, cy, 20 * d, ink)
            if (!normal) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = ink; c.drawLine(r - 9 * d, cy - 9 * d, r + 9 * d, cy + 9 * d, p) }

            if (slosh > 0.03f || abs(value - shown) > 0.002f) postInvalidateOnAnimation()
        }

        private var startY = 0f
        private var startValue = 0f
        private var onButton = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> dismiss()
                MotionEvent.ACTION_DOWN -> {
                    onButton = e.y > height - 64 * d
                    dragging = !onButton; startY = e.y; startValue = value
                    armHide()
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    value = (startValue + (startY - e.y) / (height - 64 * d)).coerceIn(0f, 1f)
                    slosh = 1f
                    set(Math.round(value * (hi() - lo())) + lo())
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (onButton && e.actionMasked == MotionEvent.ACTION_UP) {
                        try { am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL } catch (_: Throwable) {}
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        postInvalidateDelayed(150)
                    }
                    dragging = false; armHide()
                }
            }
            return true
        }

        private fun set(index: Int) {
            try { if (am.getStreamVolume(stream) != index) am.setStreamVolume(stream, index, 0) } catch (_: Throwable) {}
        }
    }
}
