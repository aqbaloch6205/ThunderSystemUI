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
 * v184: an expand button that shows the other volume sliders. Runs inside SystemUI.
 * v185: expanded = one glass card (title, four named sliders, two buttons); no tile tap effects on the sliders.
 * Bridge op "volume", controller, stream: true = shown here (the smali skips the stock dialog).
 * v187: follows the dark / light theme, sits higher, the two buttons are glass like the pill.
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

    /** Height and place for the orientation: portrait sits up by the volume keys like stock, landscape is centred and as tall as the screen allows. */
    private fun fit(ctx: Context, lp: WindowManager.LayoutParams) {
        val res = ctx.resources
        val d = res.displayMetrics.density
        val land = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        lp.height = (minOf(310, res.configuration.screenHeightDp - 48) * d).toInt()
        val room = maxOf(0, (res.configuration.screenHeightDp - minOf(310, res.configuration.screenHeightDp - 48)) / 2 - 24)
        lp.y = if (land) 0 else (-minOf(130, room) * d).toInt()
    }

    private fun remove(v: PanelView) {
        if (view !== v) return
        view = null
        try { v.context.getSystemService(WindowManager::class.java).removeView(v) } catch (_: Throwable) {}
        visible(false)
    }

    private const val COL = 50   // dp, one slider
    private const val SLIM = 46  // dp, one slider inside the card
    private const val STEP = 62  // dp, slider to slider
    private const val PAD = 16   // dp, card edge
    private const val CARD = PAD * 2 + STEP * 3 + SLIM
    private const val HEAD = 48  // dp, card title
    private const val LOW = 92   // dp, names and buttons under the card sliders
    private const val FOOT = 112 // dp, the two buttons under the main slider

    private class Col(val stream: Int) {
        var value = 0f
        var shown = -1f
        var slosh = 1f
    }

    private class PanelView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val am = ctx.getSystemService(AudioManager::class.java)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pill = RectF()
        private val card = RectF()
        private val ringerBtn = RectF()
        private val expandBtn = RectF()
        private var blur: Drawable? = null
        private var ringerBlur: Drawable? = null
        private var expandBlur: Drawable? = null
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
        /** v187: the panel follows the system dark / light theme. */
        private val light get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        /** Text, icons and lines on the glass, without alpha. */
        private val ink get() = if (light) 0x171B24 else 0xFFFFFF
        var slide = 0f
        private val hide = Runnable { dismiss() }

        private fun lo(s: Int) = try { am.getStreamMinVolume(s) } catch (_: Throwable) { 0 }
        private fun hi(s: Int) = maxOf(lo(s) + 1, am.getStreamMaxVolume(s))
        private fun family(s: Int) = when (s) { 0, 6 -> 0; 1, 2, 5 -> 5; 4 -> 4; else -> 3 }
        private fun name(s: Int) = when (s) { 0, 6 -> "Call"; 1 -> "System"; 2 -> "Ring"; 4 -> "Alarm"; 5 -> "Notify"; else -> "Media" }

        private fun read(col: Col) {
            if (col === drag) return
            val next = try { ((am.getStreamVolume(col.stream) - lo(col.stream)).toFloat() / (hi(col.stream) - lo(col.stream))).coerceIn(0f, 1f) } catch (_: Throwable) { 0f }
            if (col.shown >= 0f && next != col.value) { col.slosh = 1f }
            col.value = next
            if (col.shown < 0f) col.shown = next
        }

        fun bind(s: Int) {
            if (cols[0].stream != s || cols.size == 1) {
                val others = intArrayOf(3, 0, 5, 4).filter { it != family(s) }.take(3)
                cols = (listOf(s) + others).map { n -> cols.firstOrNull { it.stream == n } ?: Col(n) }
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
            lp.width = ((if (wide) CARD else COL) * d).toInt()
            try { context.getSystemService(WindowManager::class.java).updateViewLayout(this, lp) } catch (_: Throwable) {}
        }

        private fun toggle() {
            open = !open
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            anim?.cancel()
            if (open) {
                setWide(true)
                for (col in cols.drop(1)) { read(col); col.shown = 0f; col.slosh = 1f }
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

        private fun newBlur(): Drawable? = try { // real backdrop blur, SystemUI may use it
            val root = View::class.java.getMethod("getViewRootImpl").invoke(this)!!
            val b = root.javaClass.getMethod("createBackgroundBlurDrawable").invoke(root) as Drawable
            b.javaClass.getMethod("setBlurRadius", Int::class.javaPrimitiveType).invoke(b, (28 * d).toInt())
            corner(b, 25 * d)
            b
        } catch (t: Throwable) { Log.w("ThunderVolume", "no blur", t); null }

        private fun corner(b: Drawable, r: Float) {
            try { b.javaClass.getMethod("setCornerRadius", Float::class.javaPrimitiveType).invoke(b, r) } catch (_: Throwable) {}
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            blur = newBlur(); ringerBlur = newBlur(); expandBlur = newBlur()
        }

        override fun onDetachedFromWindow() { removeCallbacks(hide); anim?.cancel(); super.onDetachedFromWindow() }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            val lp = layoutParams as? WindowManager.LayoutParams ?: return
            fit(context, lp)
            invalidate()
            try { context.getSystemService(WindowManager::class.java).updateViewLayout(this, lp) } catch (_: Throwable) {}
        }

        private fun mix(a: Float, b: Float) = a + (b - a) * f
        private fun pillBottom() = height - FOOT * d
        private fun trackTop() = mix(0f, HEAD * d)
        private fun trackBottom() = mix(pillBottom(), height - LOW * d)
        private fun trackWidth() = mix(COL * d, SLIM * d)

        /** Distances are from the screen edge the panel sits on, so both sides share one layout. */
        private fun fromEdge(offset: Float, w: Float) = if (right_) width - offset - w else offset

        /** The left edge of slider [i]: they come out from behind the main one, towards the middle of the screen. */
        private fun left(i: Int) = fromEdge(mix(0f, (PAD + i * STEP) * d), trackWidth())

        /** The glass behind everything: the pill itself when closed, the whole card when open. */
        private fun backdrop(c: Canvas) {
            val w = mix(COL * d, CARD * d)
            val x = fromEdge(0f, w)
            card.set(x, 0f, x + w, mix(pillBottom(), height.toFloat()))
            val r = 25 * d
            blur?.let { it.setBounds(card.left.toInt(), 0, card.right.toInt(), card.bottom.toInt()); it.draw(c) }
            p.style = Paint.Style.FILL
            val alpha = if (blur == null) mix(0xD9.toFloat(), 0xF2.toFloat()) else if (light) mix(0x8C.toFloat(), 0xC7.toFloat()) else mix(0x40.toFloat(), 0xA6.toFloat())
            p.color = tint(alpha.toInt())
            c.drawRoundRect(card, r, r, p)
            if (f > 0f) {
                p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = (((0x33 * f).toInt()) shl 24) or ink
                c.drawRoundRect(card.left + d / 2, d / 2, card.right - d / 2, card.bottom - d / 2, r, r, p)
                label(c, "Volume", card.centerX(), 30 * d, 16f, f, true)
            }
        }

        private fun tint(alpha: Int) = (alpha shl 24) or (if (light) 0xEEF0F5 else 0x202430)

        /** A button plate with the same glass as the pill; inside the open card it fades to a flat plate (the card already blurs). */
        private fun plate(c: Canvas, r: RectF, glass: Drawable?) {
            val rad = r.height() / 2
            if (glass != null && f < 1f) {
                corner(glass, rad)
                glass.alpha = (255 * (1f - f)).toInt()
                glass.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                glass.draw(c)
            }
            p.style = Paint.Style.FILL
            val closed = if (glass == null) 0xD9 else if (light) 0x8C else 0x40
            p.color = tint((closed * (1f - f)).toInt())
            c.drawRoundRect(r, rad, rad, p)
            p.color = (((0x1F * f).toInt()) shl 24) or ink
            c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = if (light) 0x26000000 else 0x4DFFFFFF
            c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, p)
        }

        private fun label(c: Canvas, text: String, x: Float, y: Float, sp: Float, alpha: Float, bold: Boolean, rgb: Int = ink) {
            p.style = Paint.Style.FILL
            p.color = ((255 * alpha).toInt().coerceIn(0, 255) shl 24) or rgb
            p.textSize = sp * d
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            c.drawText(text, x, y, p)
        }

        private fun column(c: Canvas, i: Int) {
            val col = cols[i]
            val w = trackWidth()
            val x = left(i)
            val r = w / 2f
            pill.set(x, trackTop(), x + w, trackBottom())
            val layer0 = if (i == 0) -1 else c.saveLayerAlpha(x, pill.top, x + w, pill.bottom + 24 * d, (255 * f).toInt())
            // the track inside the card
            p.style = Paint.Style.FILL
            p.color = (((0x26 * f).toInt()) shl 24) or ink
            c.drawRoundRect(pill, r, r, p)

            val kind = when (family(col.stream)) { 0 -> 1; 5 -> 2; 4 -> 3; else -> 0 }
            val accent = when (kind) { 1 -> 0xFF1FAF6B.toInt(); 2 -> 0xFF7A5CFF.toInt(); 3 -> 0xFFFF5A5F.toInt(); else -> 0xFF2F7BFF.toInt() }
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
                // white level on dark glass; on light glass the stream colour, white would not show
                val level = if (light) accent else Color.WHITE
                p.color = ((if (layer == 0) 0x66 else 0xF2) shl 24) or (level and 0xFFFFFF)
                c.drawPath(wave, p)
            }
            c.restore()

            // glass rim
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = if (light) 0x26000000 else 0x4DFFFFFF
            c.drawRoundRect(x + d / 2, pill.top + d / 2, x + w - d / 2, pill.bottom - d / 2, r, r, p)

            val iy = pill.bottom - r
            ThunderSkin.OemIcons.draw(c, kind, x + r, iy, 20 * d, if (top < iy) (if (light) Color.WHITE else accent) else (0xFF shl 24) or ink, col.value)
            if (f > 0f) label(c, name(col.stream), x + r, pill.bottom + 18 * d, 12f, f, false)
            if (layer0 >= 0) c.restoreToCount(layer0)
            if (col.slosh > 0.03f || abs(col.value - col.shown) > 0.002f) postInvalidateOnAnimation()
        }

        /** A button: a circle under the pill when closed, half of the card's bottom row when open. */
        private fun place(out: RectF, closedY: Float, closedR: Float, slot: Int) {
            val half = (CARD - PAD * 2 - 12) / 2f
            val w = mix(closedR * 2 * d, half * d)
            val h = mix(closedR * 2 * d, 44 * d)
            val x = fromEdge(mix((COL / 2f - closedR) * d, (PAD + slot * (half + 12)) * d), w)
            val y = mix(closedY, height - 36 * d) - h / 2
            out.set(x, y, x + w, y + h)
        }

        override fun onDraw(c: Canvas) {
            phase += 0.22f
            backdrop(c)
            if (f > 0f) for (i in cols.size - 1 downTo 1) column(c, i)
            column(c, 0)

            // ringer button
            val mode = am.ringerMode
            val normal = mode == AudioManager.RINGER_MODE_NORMAL
            place(ringerBtn, pillBottom() + 36 * d, 24f, 0)
            plate(c, ringerBtn, ringerBlur)
            // vibrate / silent: the glass stays, the bell turns orange
            val bellInk = if (normal) (0xFF shl 24) or ink else 0xFFFFA32B.toInt()
            val x = ringerBtn.centerX() - mix(0f, 30 * d)
            val cy = ringerBtn.centerY()
            ThunderSkin.OemIcons.draw(c, 2, x, cy, 20 * d, bellInk)
            if (!normal) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = bellInk; c.drawLine(x - 9 * d, cy - 9 * d, x + 9 * d, cy + 9 * d, p) }
            if (f > 0f) label(c, if (normal) "Ring" else if (mode == AudioManager.RINGER_MODE_VIBRATE) "Vibrate" else "Silent",
                ringerBtn.centerX() + 12 * d, cy + 5 * d, 14f, f, true, bellInk and 0xFFFFFF)

            // expand button: the chevron points where the card will go
            place(expandBtn, pillBottom() + 88 * d, 20f, 1)
            plate(c, expandBtn, expandBlur)
            val ex = expandBtn.centerX() - mix(0f, 30 * d)
            val ey = expandBtn.centerY()
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * d; p.strokeCap = Paint.Cap.ROUND; p.color = (0xFF shl 24) or ink
            val k = 3.5f * d * (1f - 2f * f) * (if (right_) -1f else 1f)
            c.drawLine(ex - k, ey - 7 * d, ex + k, ey, p)
            c.drawLine(ex + k, ey, ex - k, ey + 7 * d, p)
            if (f > 0f) label(c, "Less", expandBtn.centerX() + 8 * d, ey + 5 * d, 14f, f, true)
        }

        private var startY = 0f
        private var startValue = 0f
        private var button = 0 // 1 ringer, 2 expand

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> dismiss()
                MotionEvent.ACTION_DOWN -> {
                    button = if (ringerBtn.contains(e.x, e.y)) 1 else if (expandBtn.contains(e.x, e.y)) 2 else 0
                    val inTrack = e.y >= trackTop() && e.y <= trackBottom()
                    val i = (if (open) cols.indices.toList() else listOf(0)).firstOrNull { e.x >= left(it) - 8 * d && e.x <= left(it) + trackWidth() + 8 * d }
                    drag = if (button == 0 && inTrack && i != null) cols[i] else null
                    drag?.let { startY = e.y; startValue = it.value }
                    armHide()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> drag?.let {
                    it.value = (startValue + (startY - e.y) / (trackBottom() - trackTop())).coerceIn(0f, 1f)
                    it.slosh = 1f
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
