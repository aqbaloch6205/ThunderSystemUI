package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.provider.Settings
import android.util.Log
import android.view.*
import android.view.animation.PathInterpolator
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlin.math.abs

/**
 * v188: Thunder power menu. Full screen frosted glass with one power slider:
 * drag the knob up = restart, down = power off. Round buttons below for emergency, recovery, bootloader.
 * Bridge op "power", GlobalActionsDialogLite; true = handled here (the smali skips the stock menu).
 * thunder_power_menu 0 = stock.
 */
@SuppressLint("StaticFieldLeak")
object PowerMenu {
    private var view: MenuView? = null

    fun toggle(dialog: Any): Boolean = try {
        val app = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as Application
        val open = view
        if (open != null) { open.dismiss(); true }
        else if (Settings.System.getInt(app.contentResolver, "thunder_power_menu", 1) == 0) false
        else {
            val funcs = dialog.javaClass.getField("mWindowManagerFuncs").get(dialog)!!
            val api = Class.forName("com.android.systemui.plugins.GlobalActions\$GlobalActionsManager", false, dialog.javaClass.classLoader)
            val v = MenuView(app, funcs, api)
            val lp = WindowManager.LayoutParams(-1, -1, 2020 /* same layer as the stock menu */,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                PixelFormat.TRANSLUCENT)
            lp.blurBehindRadius = (40 * app.resources.displayMetrics.density).toInt()
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = 0 // also cover the status and navigation bars
            lp.title = "ThunderPower"
            app.getSystemService(WindowManager::class.java).addView(v, lp)
            view = v
            // tells the system the menu is up, else it shows its own fallback menu
            try { api.getMethod("onGlobalActionsShown").invoke(funcs) } catch (t: Throwable) { Log.w("ThunderPower", "shown", t) }
            true
        }
    } catch (t: Throwable) { Log.e("ThunderPower", "show failed", t); false }

    private class Btn(val label: String, val reason: String?) { val r = RectF() }

    private class MenuView(ctx: Context, val funcs: Any, val api: Class<*>) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val track = RectF()
        private var buttons = emptyList<Btn>()
        private var knob = 0f // px from the middle, negative = up
        private var dragging = false
        private var startY = 0f
        private var armed: Btn? = null
        private var done: String? = null
        private var closing = false
        private var spring: ValueAnimator? = null
        private val back = OnBackInvokedCallback { dismiss() }
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (i?.getStringExtra("reason") != "globalactions") dismiss() }
        }
        private var intro = 0f
        private var opening: ValueAnimator? = null
        private val timeout = Runnable { dismiss() }

        private val travel get() = track.height() / 2 - track.width() / 2

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            isFocusableInTouchMode = true
            requestFocus()
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS) }
            try { context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) } catch (_: Throwable) {}
            alpha = 0f
            animate().alpha(1f).setDuration(220).start()
            opening = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 520
                interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener { intro = it.animatedValue as Float; invalidate() }
                start()
            }
            postDelayed(timeout, 15000)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(timeout)
            spring?.cancel(); opening?.cancel()
            try { context.unregisterReceiver(receiver) } catch (_: Throwable) {}
            super.onDetachedFromWindow()
        }

        fun dismiss() {
            if (closing || done != null) return
            closing = true
            try { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back) } catch (_: Throwable) {}
            animate().alpha(0f).setDuration(160).withEndAction {
                try { context.getSystemService(WindowManager::class.java).removeView(this) } catch (_: Throwable) {}
                if (view === this) view = null
                try { api.getMethod("onGlobalActionsHidden").invoke(funcs) } catch (_: Throwable) {}
            }.start()
        }

        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) dismiss(); return true }
            return super.dispatchKeyEvent(e)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val tw = 104 * d
            val th = minOf(330 * d, h * 0.56f)
            val cy = h * 0.42f
            track.set(w / 2f - tw / 2, cy - th / 2, w / 2f + tw / 2, cy + th / 2)
            // no recovery / bootloader from a locked phone
            val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            buttons = listOf(Btn("Emergency", null)) +
                if (locked) emptyList() else listOf(Btn("Recovery", "recovery"), Btn("Bootloader", "bootloader"))
            val step = 96 * d
            val y = minOf(h - 110 * d, track.bottom + 100 * d)
            buttons.forEachIndexed { i, b ->
                val x = w / 2f + (i - (buttons.size - 1) / 2f) * step
                b.r.set(x - 30 * d, y - 30 * d, x + 30 * d, y + 30 * d)
            }
        }

        private fun text(c: Canvas, s: String, x: Float, y: Float, sp: Float, alpha: Int, bold: Boolean = false) {
            p.style = Paint.Style.FILL
            p.color = Color.argb(alpha.coerceIn(0, 255), 255, 255, 255)
            p.textSize = sp * d
            p.textAlign = Paint.Align.CENTER
            p.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            c.drawText(s, x, y, p)
        }

        /** A frosted plate: faint body, light from the top, rim that is bright on top and bottom. */
        private fun glass(c: Canvas, r: RectF) {
            val rad = r.width() / 2
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
                intArrayOf(0x40FFFFFF, 0x14FFFFFF, 0x26FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d
            p.shader = LinearGradient(r.left, r.top, r.left + r.width() * 0.4f, r.bottom,
                intArrayOf(0xB3FFFFFF.toInt(), 0x1AFFFFFF, 0x1AFFFFFF, 0x66FFFFFF), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, p)
            p.shader = null
        }

        private fun stroke(width: Float, color: Int) {
            p.style = Paint.Style.STROKE; p.strokeWidth = width * d; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = color
        }

        private fun powerGlyph(c: Canvas, x: Float, y: Float, g: Float) {
            c.drawArc(x - g, y - g, x + g, y + g, -55f, 290f, false, p)
            c.drawLine(x, y - g - g * 0.27f, x, y - g * 0.13f, p)
        }

        private fun icon(c: Canvas, reason: String?, x: Float, y: Float) {
            stroke(2.2f, Color.WHITE)
            when (reason) {
                "recovery" -> { // circular arrow
                    c.drawArc(x - 10 * d, y - 10 * d, x + 10 * d, y + 10 * d, -30f, 300f, false, p)
                    c.drawLine(x, y - 10 * d, x - 4 * d, y - 14 * d, p)
                    c.drawLine(x, y - 10 * d, x - 4 * d, y - 6 * d, p)
                }
                "bootloader" -> { // chip
                    c.drawRoundRect(x - 8 * d, y - 8 * d, x + 8 * d, y + 8 * d, 3 * d, 3 * d, p)
                    for (k in intArrayOf(-1, 1)) for (o in intArrayOf(-4, 4)) {
                        c.drawLine(x + o * d, y + k * 8 * d, x + o * d, y + k * 12 * d, p)
                        c.drawLine(x + k * 8 * d, y + o * d, x + k * 12 * d, y + o * d, p)
                    }
                }
                else -> text(c, "SOS", x, y + 5 * d, 15f, 255, true)
            }
        }

        override fun onDraw(c: Canvas) {
            // deeper towards the edges, so the slider stands forward
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(0xCC05070D.toInt(), 0x8C0A0E18.toInt(), 0xD905070D.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            p.shader = null

            val cx = track.centerX()
            val pull = if (travel > 0) (knob / travel).coerceIn(-1f, 1f) else 0f
            val tint = if (pull < 0) 0xFF3D8BFF.toInt() else 0xFFFF4D5E.toInt()
            done?.let {
                stroke(3f, Color.WHITE)
                powerGlyph(c, cx, height * 0.42f, 26 * d)
                text(c, it, cx, height * 0.42f + 80 * d, 20f, 255, true)
                return
            }

            c.save()
            val s = 0.9f + 0.1f * intro
            c.scale(s, s, cx, track.centerY())
            glass(c, track)
            val cy = track.centerY() + knob
            val r = track.width() / 2 - 9 * d
            // colour pours from the middle to the knob
            if (pull != 0f) {
                p.style = Paint.Style.FILL
                p.color = (tint and 0xFFFFFF) or ((200 * abs(pull)).toInt() shl 24)
                c.drawRoundRect(cx - r, minOf(cy, track.centerY()) - r, cx + r, maxOf(cy, track.centerY()) + r, r, r, p)
            }
            // chevrons
            for (dir in intArrayOf(-1, 1)) for (n in 0..1) {
                val y = track.centerY() + dir * (r + (24 + n * 14) * d)
                stroke(2.4f, Color.argb(((if (n == 0) 170 else 80) * (1 - abs(pull))).toInt(), 255, 255, 255))
                c.drawLine(cx - 9 * d, y - dir * 4 * d, cx, y + dir * 4 * d, p)
                c.drawLine(cx, y + dir * 4 * d, cx + 9 * d, y - dir * 4 * d, p)
            }
            // knob: white, soft shadow and halo
            p.style = Paint.Style.FILL; p.color = 0x1FFFFFFF
            c.drawCircle(cx, cy, r + 6 * d, p)
            p.color = Color.WHITE
            p.setShadowLayer(18 * d, 0f, 6 * d, 0x80000000.toInt())
            c.drawCircle(cx, cy, r, p)
            p.clearShadowLayer()
            stroke(3.6f, blend(0xFF171B24.toInt(), tint, abs(pull)))
            powerGlyph(c, cx, cy + 2 * d, 15 * d)
            c.restore()

            text(c, "Restart", cx, track.top - 26 * d, 18f, ((170 + 85 * -pull) * intro).toInt(), true)
            text(c, "Power off", cx, track.bottom + 38 * d, 18f, ((170 + 85 * pull) * intro).toInt(), true)

            c.save()
            c.translate(0f, (1f - intro) * 40 * d)
            for (b in buttons) {
                val on = armed === b
                if (on) { p.style = Paint.Style.FILL; p.color = 0xFFFF8A2B.toInt(); c.drawOval(b.r, p) } else glass(c, b.r)
                icon(c, b.reason, b.r.centerX(), b.r.centerY())
                text(c, if (on) "Tap again" else b.label, b.r.centerX(), b.r.bottom + 22 * d, 12f, (220 * intro).toInt())
            }
            c.restore()
        }

        private fun blend(a: Int, b: Int, f: Float) = Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())

        private fun power(restart: Boolean, reason: String?) {
            if (done != null) return
            done = if (restart) "Restarting…" else "Powering off…"
            removeCallbacks(timeout)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
            postDelayed({
                try {
                    if (restart) api.getMethod("reboot", Boolean::class.javaPrimitiveType, String::class.java).invoke(funcs, false, reason)
                    else api.getMethod("shutdown").invoke(funcs)
                } catch (t: Throwable) {
                    Log.e("ThunderPower", "power action failed", t)
                    done = null
                    dismiss()
                }
            }, 250)
        }

        private fun emergency() {
            try {
                context.startActivity(Intent("com.android.phone.EmergencyDialer.DIAL")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                dismiss()
            } catch (t: Throwable) { Log.e("ThunderPower", "emergency dialer", t) }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (done != null || closing) return true
            removeCallbacks(timeout); postDelayed(timeout, 15000)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = track.contains(e.x, e.y) && abs(e.y - track.centerY() - knob) < track.width() / 2
                    if (dragging) { spring?.cancel(); startY = e.y - knob }
                }
                MotionEvent.ACTION_MOVE -> if (dragging) { knob = (e.y - startY).coerceIn(-travel, travel); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    if (dragging) {
                        dragging = false
                        if (up && abs(knob) > travel * 0.85f) power(knob < 0, null)
                        else spring = ValueAnimator.ofFloat(knob, 0f).apply {
                            duration = 280
                            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                            addUpdateListener { knob = it.animatedValue as Float; invalidate() }
                            start()
                        }
                    } else if (up) {
                        val b = buttons.firstOrNull { it.r.contains(e.x, e.y) }
                        when {
                            b == null -> if (!track.contains(e.x, e.y)) dismiss()
                            b.reason == null -> emergency()
                            armed === b -> power(true, b.reason)
                            else -> { armed = b; performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
                        }
                        if (b == null) armed = null
                        invalidate()
                    }
                }
            }
            return true
        }
    }
}
