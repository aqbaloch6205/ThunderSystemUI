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
import java.util.Random

/** v195: frosted background. Thunder charging, particles that build the percentage, shown for a few seconds on plug-in. Tap to close. thunder_charge_anim 0 = off. */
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
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                PixelFormat.TRANSLUCENT)
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0
            lp.title = "ThunderCharge"
            val v = ChargeView(app)
            app.getSystemService(WindowManager::class.java).addView(v, lp)
            view = v
        } catch (t: Throwable) { Log.e("ThunderCharge", "show", t) }
    }

    private class Bit(val tx: Float, val ty: Float, val mx: Float, val my: Float, val delay: Float, val group: Int)

    private class ChargeView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var bits = emptyList<Bit>()
        private var buffers = Array(3) { FloatArray(0) }
        private val edgeL = Path()
        private val edgeR = Path()
        private val piece = Path()
        private var born = 0L
        private var closedAt = 0L
        private val battery = ctx.getSystemService(BatteryManager::class.java)
        private val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        private val color = if (level < 20) 0xFFFF4D6A.toInt() else if (level < 80) 0xFF5CE1FF.toInt() else 0xFF4DFFB4.toInt()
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

        private fun digits(size: Float) {
            p.textSize = size; p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        /** The particles' targets are the lit pixels of the percentage itself; also builds the two edge light paths. */
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val size = minOf(w * 0.34f, h * 0.2f)
            val cy = h * 0.43f
            val bmp = Bitmap.createBitmap(w, (size * 1.4f).toInt(), Bitmap.Config.ALPHA_8)
            digits(size); p.style = Paint.Style.FILL; p.color = Color.WHITE
            Canvas(bmp).drawText("$level%", w / 2f, size, p)
            val step = maxOf(3, (size / 46).toInt())
            val rnd = Random(7)
            val out = ArrayList<Bit>()
            for (y in 0 until bmp.height step step) for (x in 0 until w step step) if (Color.alpha(bmp.getPixel(x, y)) > 128)
                out.add(Bit(x.toFloat(), cy + size * 0.36f - size + y, rnd.nextFloat() * w, cy + (rnd.nextFloat() - 0.2f) * h * 0.55f,
                    rnd.nextFloat() * 0.6f, rnd.nextInt(3)))
            bmp.recycle()
            bits = out
            buffers = Array(3) { g -> FloatArray(2 * out.count { it.group == g }) }
            val r = 40 * d
            for ((path, x) in listOf(edgeL to 0f, edgeR to w.toFloat())) {
                val dir = if (x == 0f) 1 else -1
                path.reset(); path.moveTo(w / 2f, h.toFloat()); path.lineTo(x + dir * r, h.toFloat())
                path.quadTo(x, h.toFloat(), x, h - r); path.lineTo(x, r); path.quadTo(x, 0f, x + dir * r, 0f); path.lineTo(w / 2f, 0f)
            }
        }

        private var radiusNow = -1

        /** Blur behind the window, faded with the animation. false = the system has window blur off. */
        private fun frost(amount: Float): Boolean {
            val wm = context.getSystemService(WindowManager::class.java)
            if (!wm.isCrossWindowBlurEnabled) return false
            val radius = (amount * 16).toInt() * (3 * d).toInt() // 16 steps, not a layout update every frame
            val lp = layoutParams as? WindowManager.LayoutParams ?: return false
            if (radius != radiusNow) {
                radiusNow = radius
                lp.blurBehindRadius = radius
                try { wm.updateViewLayout(this, lp) } catch (_: Throwable) {}
            }
            return true
        }

        private fun fade(c: Int, a: Float) = (c and 0xFFFFFF) or ((255 * a.coerceIn(0f, 1f)).toInt() shl 24)
        private fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

        private fun line(width: Float, c: Int) { p.style = Paint.Style.STROKE; p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND; p.color = c }

        private fun text(c: Canvas, s: String, y: Float, sp: Float, a: Float, spacing: Float) {
            p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, a)
            p.textSize = sp * d; p.textAlign = Paint.Align.CENTER; p.letterSpacing = spacing
            p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            c.drawText(s, width / 2f, y, p)
            p.letterSpacing = 0f
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            val t = (now - born) / 1000f
            val out = if (closedAt == 0L) 0f else ((now - closedAt) / 750f).coerceAtMost(1f)
            val stay = 1f - ease(out * 1.6f)
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h * 0.43f
            val size = minOf(w * 0.34f, h * 0.2f)
            // frosted glass: the screen stays visible, blurred and lightly tinted
            val shownAmount = ease(t / 0.45f) * (1f - ease(out))
            val blurred = frost(shownAmount)
            c.drawColor(fade(0x0A0F1A, (if (blurred) 0.38f else 0.82f) * shownAmount))
            // a soft shade behind the number keeps it readable over bright wallpapers
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = RadialGradient(cx, cy, w * 0.75f, fade(0x000000, 0.45f * shownAmount), 0, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, w * 0.75f, p)
            p.shader = null

            // two comets of light leave the port and race round the screen edges
            val head = ease(t / 1.3f)
            for (path in listOf(edgeL, edgeR)) {
                val m = PathMeasure(path, false)
                piece.reset(); m.getSegment(0f, m.length * head, piece, true)
                line(3 * d, fade(color, 0.22f * stay)); c.drawPath(piece, p)
                piece.reset(); m.getSegment(m.length * maxOf(0f, head - 0.25f), m.length * head, piece, true)
                val a = (1f - ease((t - 1.1f) / 0.5f)) * stay
                line(14 * d, fade(color, 0.3f * a)); c.drawPath(piece, p)
                line(3 * d, fade(Color.WHITE, a)); c.drawPath(piece, p)
            }

            // particles: port -> swarm -> digits, and on exit -> the status bar battery
            val index = IntArray(3)
            val solid = ease((t - 1.6f) / 0.4f)
            for (b in bits) {
                val k = ease((t - 0.25f - b.delay) / 1.0f)
                val u = 1f - k
                var x = u * u * cx + 2 * u * k * b.mx + k * k * b.tx
                var y = u * u * h + 2 * u * k * b.my + k * k * b.ty
                val e = ease(out * 1.5f - b.delay * 0.8f)
                x += (w - 44 * d - x) * e
                y += (20 * d - y) * e * e
                val buf = buffers[b.group]
                buf[index[b.group]++] = x; buf[index[b.group]++] = y
            }
            for (g in 0..2) {
                val tone = if (g == 0) Color.WHITE else color
                val alpha = if (out > 0f) 1f - ease((out - 0.8f) * 5f) else 1f - solid * 0.85f
                line((1.6f + g * 0.5f) * d, fade(tone, alpha * ease(t / 0.3f)))
                c.drawPoints(buffers[g], p)
            }

            // the number turns solid, then a light sweeps across it
            val a = solid * stay
            if (a > 0f) {
                digits(size); p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, a)
                val sweep = -w * 0.5f + ((t - 2f) / 1.1f).coerceIn(0f, 1f) * w * 2f
                p.shader = LinearGradient(sweep, 0f, sweep + w * 0.28f, size * 0.5f,
                    intArrayOf(Color.WHITE, color, Color.WHITE), null, Shader.TileMode.CLAMP)
                c.drawText("$level%", cx, cy + size * 0.36f, p)
                p.shader = null
            }
            // shockwave at the moment it locks
            val wave = (t - 1.65f) / 0.8f
            if (wave > 0f && wave < 1f) { line(2 * d, fade(color, (1f - wave) * stay)); c.drawCircle(cx, cy, size + wave * w, p) }
            // 72 ticks light up to the level
            val radius = minOf(w * 0.43f, size * 1.55f) * (1f + 0.25f * ease(out))
            val lit = 72 * level / 100f * ease((t - 1.5f) / 1.4f)
            for (i in 0 until 72) {
                val on = i < lit
                val tip = on && i + 1 >= lit
                c.save(); c.rotate(i * 5f, cx, cy)
                line((if (on) 2.6f else 1.2f) * d, fade(if (tip) Color.WHITE else if (on) color else Color.WHITE, (if (on) 1f else 0.14f) * ease((t - 1.2f - i * 0.006f) / 0.3f) * stay))
                c.drawLine(cx, cy - radius, cx, cy - radius - (if (tip) 18 else 10) * d, p)
                c.restore()
            }

            val label = ease((t - 2f) / 0.5f) * stay
            val rise = (1f - label) * 14 * d
            text(c, if (level == 100) "FULLY CHARGED" else if (wireless) "WIRELESS CHARGING" else "CHARGING", cy + radius + 58 * d + rise, 15f, label, 0.35f)
            val rest = try { battery.computeChargeTimeRemaining() } catch (_: Throwable) { -1L }
            if (rest > 0) {
                val min = rest / 60000
                text(c, (if (min >= 60) "${min / 60} h " else "") + "${min % 60} min until full", cy + radius + 84 * d + rise, 13f, 0.55f * label, 0.02f)
            }
            if (out < 1f) postInvalidateOnAnimation()
        }

        private val wireless = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_WIRELESS
    }
}
