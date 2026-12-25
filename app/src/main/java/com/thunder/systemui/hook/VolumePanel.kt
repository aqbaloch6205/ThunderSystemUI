package com.thunder.systemui.hook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import android.view.*
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * v182: Thunder volume panel, a glass pill with a liquid level next to the volume keys.
 * v184: the tile tap effect ([SliderFx]) on the level, and an expand button that slides out the other volume sliders. Runs inside SystemUI.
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
        val lp = WindowManager.LayoutParams((COL * d).toInt(), 0, 2020 /* TYPE_VOLUME_OVERLAY */,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.CENTER_VERTICAL or if (right) Gravity.RIGHT else Gravity.LEFT
        lp.x = (12 * d).toInt()
        fit(ctx, lp)
        v.right_ = right
        lp.title = "ThunderVolume"
        ctx.getSystemService(WindowManager::class.java).addView(v, lp)
        val from = (if (right) 80 else -80) * d
        v.translationX = from; v.alpha = 0f; v.slide = from
    }

    /** Height and place for the orientation: portrait sits a little high, landscape is centred and as tall as the screen allows. */
    private fun fit(ctx: Context, lp: WindowManager.LayoutParams) {
        val res = ctx.resources
        val d = res.displayMetrics.density
        val land = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        lp.height = (minOf(340, res.configuration.screenHeightDp - 48) * d).toInt()
        lp.y = if (land) 0 else (-36 * d).toInt()
    }

    private fun remove(v: PanelView) {
        if (view !== v) return
        view = null
        try { v.context.getSystemService(WindowManager::class.java).removeView(v) } catch (_: Throwable) {}
        visible(false)
    }

    private const val COL = 56   // dp, one slider
    private const val STEP = 64  // dp, slider to slider
    private const val FOOT = 112 // dp, the two buttons under the main slider

    private class Col(val stream: Int) {
        var value = 0f
        var shown = -1f
        var slosh = 1f
        var blur: Drawable? = null
    }

    private class PanelView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val am = ctx.getSystemService(AudioManager::class.java)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pill = RectF()
        private val clip = Path()
        private val wave = Path()
        /** The first is the stream of the key press, the rest are the expanded ones. */
        private var cols = listOf(Col(AudioManager.STREAM_MUSIC))
        private var phase = 0f
        private var drag: Col? = null
        private var open = false
        private var f = 0f
        private var anim: ValueAnimator? = null
        var right_ = false
        var slide = 0f
        private val hide = Runnable { dismiss() }

        private fun lo(s: Int) = try { am.getStreamMinVolume(s) } catch (_: Throwable) { 0 }
        private fun hi(s: Int) = maxOf(lo(s) + 1, am.getStreamMaxVolume(s))
        private fun family(s: Int) = when (s) { 0, 6 -> 0; 1, 2, 5 -> 5; 4 -> 4; else -> 3 }
        private fun key(col: Col) = "vol:${family(col.stream)}"
        private fun tap() = Settings.System.getInt(context.contentResolver, "thunder_qs_tap", 1)

        private fun read(col: Col) {
            if (col === drag) return
            val next = try { ((am.getStreamVolume(col.stream) - lo(col.stream)).toFloat() / (hi(col.stream) - lo(col.stream))).coerceIn(0f, 1f) } catch (_: Throwable) { 0f }
            if (col.shown >= 0f && next != col.value) { col.slosh = 1f; SliderFx.fire(key(col), tap()) }
            col.value = next
            if (col.shown < 0f) col.shown = next
        }

        fun bind(s: Int) {
            if (cols[0].stream != s || cols.size == 1) {
                val others = intArrayOf(3, 0, 5, 4).filter { it != family(s) }.take(3)
                cols = (listOf(s) + others).map { n -> cols.firstOrNull { it.stream == n } ?: Col(n) }
                if (isAttachedToWindow) makeBlur()
            }
            cols.forEach { read(it) }
            animate().translationX(0f).alpha(1f).setDuration(220).withEndAction(null).start()
            armHide()
            invalidate()
        }

        private fun armHide() { removeCallbacks(hide); if (drag == null) postDelayed(hide, if (open) 4500L else 2600L) }

        private fun dismiss() {
            removeCallbacks(hide)
            animate().translationX(slide).alpha(0f).setDuration(180).withEndAction { remove(this) }.start()
        }

        private fun setWide(wide: Boolean) {
            val lp = layoutParams as? WindowManager.LayoutParams ?: return
            lp.width = ((if (wide) COL + STEP * (cols.size - 1) else COL) * d).toInt()
            try { context.getSystemService(WindowManager::class.java).updateViewLayout(this, lp) } catch (_: Throwable) {}
        }

        private fun toggle() {
            open = !open
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            anim?.cancel()
            if (open) {
                setWide(true)
                for (col in cols.drop(1)) { read(col); col.shown = 0f; col.slosh = 1f; SliderFx.fire(key(col), tap()) }
            }
            anim = ValueAnimator.ofFloat(f, if (open) 1f else 0f).apply {
                duration = 320L
                interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener { f = it.animatedValue as Float; invalidate() }
                // the window narrows only once the sliders are back in
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { if (!open && f <= 0f) setWide(false) } })
                start()
            }
        }

        private fun makeBlur() {
            try { // real backdrop blur, SystemUI may use it
                val root = View::class.java.getMethod("getViewRootImpl").invoke(this)!!
                for (col in cols) if (col.blur == null) {
                    val b = root.javaClass.getMethod("createBackgroundBlurDrawable").invoke(root) as Drawable
                    b.javaClass.getMethod("setBlurRadius", Int::class.javaPrimitiveType).invoke(b, (28 * d).toInt())
                    b.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(b, 28 * d)
                    col.blur = b
                }
            } catch (t: Throwable) { Log.w("ThunderVolume", "no blur", t) }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            makeBlur()
        }

        override fun onDetachedFromWindow() { removeCallbacks(hide); anim?.cancel(); super.onDetachedFromWindow() }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            val lp = layoutParams as? WindowManager.LayoutParams ?: return
            fit(context, lp)
            try { context.getSystemService(WindowManager::class.java).updateViewLayout(this, lp) } catch (_: Throwable) {}
        }

        private fun pillBottom() = height - FOOT * d

        /** The left edge of slider [i]: they come out from behind the main one, towards the middle of the screen. */
        private fun left(i: Int) = if (right_) width - COL * d - i * STEP * d * f else i * STEP * d * f

        private fun column(c: Canvas, i: Int) {
            val col = cols[i]
            val w = COL * d
            val x = left(i)
            val r = w / 2f
            pill.set(x, 0f, x + w, pillBottom())
            col.blur?.let { it.setBounds(x.toInt(), 0, (x + w).toInt(), pill.bottom.toInt()); it.alpha = (255 * (if (i == 0) 1f else f)).toInt(); it.draw(c) }
            val layer0 = if (i == 0) -1 else c.saveLayerAlpha(x, 0f, x + w, pill.bottom, (255 * f).toInt())
            p.style = Paint.Style.FILL
            p.color = if (col.blur != null) 0x40202430 else 0xD9282C38.toInt()
            c.drawRoundRect(pill, r, r, p)

            col.shown += (col.value - col.shown) * 0.28f
            col.slosh *= 0.94f
            val top = pill.bottom - pill.height() * col.shown
            val amp = 5 * d * col.slosh * (if (col.shown > 0.01f && col.shown < 0.99f) 1f else 0f)
            clip.reset(); clip.addRoundRect(pill, r, r, Path.Direction.CW)
            c.save(); c.clipPath(clip)
            for (layer in 0..1) {
                wave.reset(); wave.moveTo(x, pill.bottom)
                for (n in 0..16) wave.lineTo(x + w * n / 16f, top + amp * sin(phase * (1 + layer * 0.4f) + n * 0.42f + layer * 2.2f + i))
                wave.lineTo(x + w, pill.bottom); wave.close()
                p.color = if (layer == 0) 0x66FFFFFF else 0xF2FFFFFF.toInt()
                c.drawPath(wave, p)
            }
            val kind = when (family(col.stream)) { 0 -> 1; 5 -> 2; 4 -> 3; else -> 0 }
            val accent = when (kind) { 1 -> 0xFF1FAF6B.toInt(); 2 -> 0xFF7A5CFF.toInt(); 3 -> 0xFFFF5A5F.toInt(); else -> 0xFF2F7BFF.toInt() }
            if (SliderFx.draw(c, key(col), pill, wave, top, accent, d)) postInvalidateOnAnimation()
            c.restore()

            // glass rim
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = 0x4DFFFFFF
            c.drawRoundRect(x + d / 2, d / 2, x + w - d / 2, pill.bottom - d / 2, r, r, p)

            val iy = pill.bottom - r
            ThunderSkin.OemIcons.draw(c, kind, x + r, iy, 22 * d, if (top < iy) accent else Color.WHITE, col.value)
            if (layer0 >= 0) c.restoreToCount(layer0)
            if (col.slosh > 0.03f || abs(col.value - col.shown) > 0.002f) postInvalidateOnAnimation()
        }

        override fun onDraw(c: Canvas) {
            phase += 0.22f
            if (f > 0f) for (i in cols.size - 1 downTo 1) column(c, i)
            column(c, 0)

            // ringer button under the main slider
            val x = left(0) + COL * d / 2f
            val normal = am.ringerMode == AudioManager.RINGER_MODE_NORMAL
            p.style = Paint.Style.FILL; p.color = if (normal) 0xD9282C38.toInt() else 0xF2FFFFFF.toInt()
            val cy = pillBottom() + 36 * d
            c.drawCircle(x, cy, 24 * d, p)
            val ink = if (normal) Color.WHITE else 0xFFFFA32B.toInt()
            ThunderSkin.OemIcons.draw(c, 2, x, cy, 20 * d, ink)
            if (!normal) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = ink; c.drawLine(x - 9 * d, cy - 9 * d, x + 9 * d, cy + 9 * d, p) }

            // expand button: the chevron points where the sliders will go
            val ey = pillBottom() + 88 * d
            p.style = Paint.Style.FILL; p.color = 0xD9282C38.toInt()
            c.drawCircle(x, ey, 20 * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * d; p.strokeCap = Paint.Cap.ROUND; p.color = Color.WHITE
            val k = 3.5f * d * (1f - 2f * f) * (if (right_) -1f else 1f)
            c.drawLine(x - k, ey - 7 * d, x + k, ey, p)
            c.drawLine(x + k, ey, x - k, ey + 7 * d, p)
        }

        private var startY = 0f
        private var startValue = 0f
        private var button = 0 // 1 ringer, 2 expand

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> dismiss()
                MotionEvent.ACTION_DOWN -> {
                    val i = (if (open) cols.indices.toList() else listOf(0)).firstOrNull { e.x >= left(it) - 4 * d && e.x <= left(it) + (COL + 4) * d }
                    button = if (i != 0 || e.y <= pillBottom()) 0 else if (e.y < pillBottom() + 64 * d) 1 else 2
                    drag = if (i != null && e.y <= pillBottom()) cols[i] else null
                    drag?.let { startY = e.y; startValue = it.value; SliderFx.fire(key(it), tap()) }
                    armHide()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> drag?.let {
                    it.value = (startValue + (startY - e.y) / pillBottom()).coerceIn(0f, 1f)
                    it.slosh = 1f
                    SliderFx.fire(key(it), tap())
                    set(it.stream, Math.round(it.value * (hi(it.stream) - lo(it.stream))) + lo(it.stream))
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (e.actionMasked == MotionEvent.ACTION_UP && button == 1) {
                        try { am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL } catch (_: Throwable) {}
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        postInvalidateDelayed(150)
                    }
                    if (e.actionMasked == MotionEvent.ACTION_UP && button == 2) toggle()
                    button = 0; drag = null; armHide()
                }
            }
            return true
        }

        private fun set(stream: Int, index: Int) {
            try { if (am.getStreamVolume(stream) != index) am.setStreamVolume(stream, index, 0) } catch (_: Throwable) {}
        }
    }
}
