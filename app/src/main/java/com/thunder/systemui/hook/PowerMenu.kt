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
import android.os.SystemClock
import android.util.Log
import android.view.*
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * v191: Thunder Core power menu. A lightning strike opens a reactor core; drag it onto an action and hold.
 * Own power off / restart animation. Bridge op "power"; thunder_power_menu 0 = stock.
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

    private class Node(val label: String, val kind: Int, val angle: Float, val color: Int) { var x = 0f; var y = 0f }
    private const val OFF = 0
    private const val RESTART = 1
    private const val SOS = 2
    private const val RECOVERY = 3
    private const val BOOT = 4
    private const val CYAN = 0xFF5CE1FF.toInt()

    private class MenuView(ctx: Context, val funcs: Any, val api: Class<*>) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private var nodes = emptyList<Node>()
        private var cx = 0f
        private var cy = 0f
        private var ox = 0f // core offset while dragged
        private var oy = 0f
        private var dragging = false
        private var lock: Node? = null
        private var lockAt = 0L
        private var fired: Node? = null
        private var firedAt = 0L
        private var closing = false
        private var intro = 0f
        private var anim: ValueAnimator? = null
        private var spring: ValueAnimator? = null
        private val born = SystemClock.uptimeMillis()
        private val back = OnBackInvokedCallback { dismiss() }
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { if (i?.getStringExtra("reason") != "globalactions") dismiss() }
        }
        private val timeout = Runnable { dismiss() }

        private fun run(to: Float, ms: Long, end: () -> Unit = {}) {
            anim?.cancel()
            anim = ValueAnimator.ofFloat(intro, to).apply {
                duration = ms
                interpolator = LinearInterpolator()
                addUpdateListener { intro = it.animatedValue as Float; invalidate(); if (intro == to) end() }
                start()
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            isFocusableInTouchMode = true
            requestFocus()
            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS) }
            try { context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) } catch (_: Throwable) {}
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            run(1f, 900)
            postDelayed(timeout, 15000)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(timeout); anim?.cancel(); spring?.cancel()
            try { context.unregisterReceiver(receiver) } catch (_: Throwable) {}
            super.onDetachedFromWindow()
        }

        /** Everything spirals back into the core, which snaps shut. */
        fun dismiss() {
            if (closing || fired != null) return
            closing = true; dragging = false; lock = null
            try { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back) } catch (_: Throwable) {}
            run(0f, 420) {
                post {
                    try { context.getSystemService(WindowManager::class.java).removeView(this) } catch (_: Throwable) {}
                    if (view === this) view = null
                    try { api.getMethod("onGlobalActionsHidden").invoke(funcs) } catch (_: Throwable) {}
                }
            }
        }

        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) dismiss(); return true }
            return super.dispatchKeyEvent(e)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            cx = w / 2f; cy = h * 0.52f
            val locked = context.getSystemService(KeyguardManager::class.java).isDeviceLocked
            nodes = listOf(Node("Restart", RESTART, -90f, 0xFF4C9BFF.toInt()), Node("Power off", OFF, 90f, 0xFFFF4D6A.toInt()),
                Node("Emergency", SOS, 180f, 0xFFFF9F43.toInt())) + if (locked) emptyList() else
                listOf(Node("Recovery", RECOVERY, -28f, 0xFFB388FF.toInt()), Node("Bootloader", BOOT, 28f, 0xFF4DFFB4.toInt()))
        }

        private fun part(from: Float, to: Float, v: Float = intro) = ((v - from) / (to - from)).coerceIn(0f, 1f)
        private fun pop(t: Float) = 1f + 2.7f * (t - 1f) * (t - 1f) * (t - 1f) + 1.7f * (t - 1f) * (t - 1f)
        private fun fade(color: Int, a: Float) = (color and 0xFFFFFF) or ((255 * a.coerceIn(0f, 1f)).toInt() shl 24)

        private fun line(width: Float, color: Int) {
            p.style = Paint.Style.STROKE; p.strokeWidth = width * d; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = color
        }

        private fun dot(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
            p.style = Paint.Style.FILL; p.color = color; c.drawCircle(x, y, r, p)
        }

        private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
            if (r <= 0f) return
            p.style = Paint.Style.FILL; p.color = Color.BLACK
            p.shader = RadialGradient(x, y, r, fade(color, a), fade(color, 0f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, p)
            p.shader = null
        }

        private fun bolt(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, seed: Long, color: Int, a: Float) {
            val rnd = Random(seed)
            val len = hypot(x2 - x1, y2 - y1).coerceAtLeast(1f)
            path.reset(); path.moveTo(x1, y1)
            for (n in 1..9) {
                val t = n / 10f
                val j = (rnd.nextFloat() - 0.5f) * 30 * d
                path.lineTo(x1 + (x2 - x1) * t - (y2 - y1) / len * j, y1 + (y2 - y1) * t + (x2 - x1) / len * j)
            }
            path.lineTo(x2, y2)
            line(7f, fade(color, a * 0.3f)); c.drawPath(path, p)
            line(1.6f, fade(Color.WHITE, a)); c.drawPath(path, p)
        }

        private fun text(c: Canvas, s: String, x: Float, y: Float, sp: Float, a: Float, spacing: Float = 0.05f) {
            p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, a)
            p.textSize = sp * d; p.textAlign = Paint.Align.CENTER; p.letterSpacing = spacing
            p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            c.drawText(s, x, y, p)
            p.letterSpacing = 0f
        }

        private fun icon(c: Canvas, kind: Int, x: Float, y: Float, color: Int) {
            line(2.4f, color)
            val g = 10 * d
            when (kind) {
                OFF -> { c.drawArc(x - g, y - g, x + g, y + g, -55f, 290f, false, p); c.drawLine(x, y - g * 1.25f, x, y - g * 0.1f, p) }
                RESTART, RECOVERY -> {
                    c.drawArc(x - g, y - g, x + g, y + g, -30f, 300f, false, p)
                    c.drawLine(x, y - g, x - 4 * d, y - g - 4 * d, p); c.drawLine(x, y - g, x - 4 * d, y - g + 4 * d, p)
                    if (kind == RECOVERY) c.drawCircle(x, y, 2 * d, p)
                }
                BOOT -> {
                    c.drawRoundRect(x - 7 * d, y - 7 * d, x + 7 * d, y + 7 * d, 3 * d, 3 * d, p)
                    for (o in intArrayOf(-3, 3)) for (k in intArrayOf(-1, 1)) {
                        c.drawLine(x + o * d, y + k * 7 * d, x + o * d, y + k * 11 * d, p)
                        c.drawLine(x + k * 7 * d, y + o * d, x + k * 11 * d, y + o * d, p)
                    }
                }
                else -> { c.drawLine(x - g, y, x + g, y, p); c.drawLine(x, y - g, x, y + g, p) }
            }
        }

        private fun thunder(c: Canvas, x: Float, y: Float, s: Float) {
            path.reset()
            path.moveTo(x + 4 * s, y - 20 * s); path.lineTo(x - 12 * s, y + 3 * s); path.lineTo(x - s, y + 3 * s)
            path.lineTo(x - 4 * s, y + 20 * s); path.lineTo(x + 12 * s, y - 4 * s); path.lineTo(x + s, y - 4 * s); path.close()
            p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawPath(path, p)
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            val t = (now - born) / 1000f
            if (fired != null) { farewell(c, (now - firedAt) / 1000f); postInvalidateOnAnimation(); return }
            c.drawColor(fade(0x03040A, 0.88f * part(0f, 0.3f)))
            val x = cx + ox
            val y = cy + oy
            val tint = lock?.color ?: CYAN
            val show = part(0.18f, 0.55f)
            val core = 46 * d * pop(show)
            val radius = minOf(width * 0.36f, height * 0.28f)
            glow(c, x, y, 190 * d * show, tint, 0.32f + 0.06f * sin(t * 3f))
            // embers spiralling around the core
            for (n in 0 until 36) {
                val a = n * 2.4f + t * (0.15f + (n % 5) * 0.05f)
                val r = (60 + (n * 47) % 200) * d * show
                dot(c, cx + cos(a) * r, cy + sin(a) * r, (0.8f + n % 3 * 0.6f) * d, fade(tint, 0.45f * show))
            }
            // the strike that opens the menu, then its shockwave
            if (!closing && intro < 0.4f) {
                bolt(c, cx, 0f, cx, cy, now / 45, CYAN, part(0f, 0.08f))
                bolt(c, cx - 60 * d, 0f, cx, cy, now / 45 + 7, CYAN, 0.5f)
            }
            val wave = part(0.2f, 0.75f)
            if (wave > 0f && wave < 1f) { line(2f, fade(CYAN, 1f - wave)); c.drawCircle(cx, cy, wave * height * 0.6f, p) }
            line(1f, fade(Color.WHITE, 0.1f * show)); c.drawCircle(cx, cy, radius * show, p)

            nodes.forEachIndexed { i, n ->
                val k = part(0.3f + i * 0.07f, 0.7f + i * 0.07f)
                val a = Math.toRadians((n.angle - 140f * (1f - k)).toDouble()).toFloat()
                n.x = cx + cos(a) * radius * pop(k); n.y = cy + sin(a) * radius * pop(k)
                if (k <= 0f) return@forEachIndexed
                val on = lock === n
                val r = (if (on) 38 else 30) * d * k
                if (on) bolt(c, x, y, n.x, n.y, now / 50, n.color, 1f)
                glow(c, n.x, n.y, r * 2f, n.color, if (on) 0.8f else 0.28f)
                dot(c, n.x, n.y, r, fade(0x10131D, 0.95f * k))
                line(1.6f, fade(n.color, k)); c.drawCircle(n.x, n.y, r, p)
                icon(c, n.kind, n.x, n.y, fade(Color.WHITE, k))
                text(c, n.label, n.x, n.y + r + 20 * d, 13f, if (on) 1f else 0.7f * k)
                if (on) {
                    val q = ((now - lockAt) / 650f).coerceAtMost(1f)
                    line(4f, Color.WHITE); c.drawArc(n.x - r - 6 * d, n.y - r - 6 * d, n.x + r + 6 * d, n.y + r + 6 * d, -90f, 360f * q, false, p)
                    if (q >= 1f && n.kind != SOS) post { fire(n) }
                }
            }
            // the core: two counter turning broken rings around a lit orb
            for (ring in 0..1) {
                val r = core + (10 + ring * 9) * d
                line(2f - ring, fade(tint, 0.9f - ring * 0.4f))
                for (s in 0..2) c.drawArc(x - r, y - r, x + r, y + r, t * (if (ring == 0) 80f else -50f) + s * 120f, 70f, false, p)
            }
            if (core > 0f) {
                p.style = Paint.Style.FILL; p.color = Color.BLACK
                p.shader = RadialGradient(x - core * 0.3f, y - core * 0.4f, core * 1.6f,
                    intArrayOf(Color.WHITE, tint, 0xFF0A1030.toInt()), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(x, y, core, p)
                p.shader = null
                thunder(c, x, y, core / (34 * d) * d)
            }
            if (closing && intro < 0.25f) { line(2f, fade(Color.WHITE, intro * 4f)); c.drawLine(cx - width * intro * 2, cy, cx + width * intro * 2, cy, p) }

            val a = part(0.6f, 1f)
            text(c, "THUNDER", cx, height * 0.11f, 30f, a, 0.55f - 0.25f * a + 0.05f)
            text(c, lock?.let { if (it.kind == SOS) "Release to call" else "Hold to " + it.label.lowercase() } ?: "Drag the core to an action",
                cx, height * 0.11f + 30 * d, 13f, 0.6f * a)
            postInvalidateOnAnimation()
        }

        /** Power off: the charge is pulled in, flashes once, then the picture folds to a line and a dot. Restart: rings spin up. */
        private fun farewell(c: Canvas, s: Float) {
            val n = fired ?: return
            val w = width.toFloat()
            val mid = height / 2f
            c.drawColor(fade(0x000000, 0.9f + s))
            val charge = part(0f, 0.9f, s)
            if (s < 0.9f) {
                for (i in 0..5) {
                    val a = i * 1.047f + s
                    bolt(c, cx + cos(a) * height * 0.6f * (1f - charge), mid + sin(a) * height * 0.6f * (1f - charge), cx, mid, (s * 20).toLong() + i, n.color, charge)
                }
                glow(c, cx, mid, (60 + 180 * charge) * d, n.color, 0.7f)
                thunder(c, cx, mid, d * (1f + charge))
            } else if (n.kind == OFF) {
                val k = part(0.9f, 1.25f, s)
                val j = part(1.25f, 1.55f, s)
                val hw = w / 2 * (1f - j * j) + 3 * d
                val hh = mid * (1f - k) * (1f - k) * 0.6f + 1.5f * d
                glow(c, cx, mid, 120 * d * (1f - j), n.color, 0.6f)
                p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, 1f - part(1.55f, 1.75f, s))
                c.drawRoundRect(cx - hw, mid - hh, cx + hw, mid + hh, hh, hh, p)
            } else {
                for (i in 0..3) {
                    val r = (34 + i * 18) * d
                    line(3f - i * 0.6f, fade(n.color, 1f - i * 0.2f))
                    c.drawArc(cx - r, mid - r, cx + r, mid + r, s * s * 120f * (if (i % 2 == 0) 1 else -1) + i * 90f, 220f, false, p)
                }
                thunder(c, cx, mid, d)
            }
            val msg = when (n.kind) { OFF -> "GOODBYE"; RESTART -> "RESTARTING"; else -> "REBOOTING TO " + n.label.uppercase() }
            text(c, msg, cx, mid + 150 * d, 18f, part(1.1f, 1.5f, s), 0.4f)
        }

        private fun fire(n: Node) {
            if (fired != null || closing || lock !== n) return
            fired = n; firedAt = SystemClock.uptimeMillis(); dragging = false
            removeCallbacks(timeout)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
            postDelayed({
                try {
                    if (n.kind == OFF) api.getMethod("shutdown").invoke(funcs)
                    else api.getMethod("reboot", Boolean::class.javaPrimitiveType, String::class.java)
                        .invoke(funcs, false, when (n.kind) { RECOVERY -> "recovery"; BOOT -> "bootloader"; else -> null })
                } catch (t: Throwable) {
                    Log.e("ThunderPower", "power action failed", t)
                    fired = null
                    dismiss()
                }
            }, 1800)
        }

        private fun emergency() {
            try {
                context.startActivity(Intent("com.android.phone.EmergencyDialer.DIAL")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                dismiss()
            } catch (t: Throwable) { Log.e("ThunderPower", "emergency dialer", t) }
        }

        private fun home() {
            spring?.cancel()
            val sx = ox
            val sy = oy
            spring = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450
                interpolator = OvershootInterpolator(2f)
                addUpdateListener { val v = 1f - it.animatedValue as Float; ox = sx * v; oy = sy * v }
                start()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (fired != null || closing) return true
            removeCallbacks(timeout); postDelayed(timeout, 15000)
            fun near(n: Node) = hypot(e.x - n.x, e.y - n.y) < 52 * d
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = hypot(e.x - cx, e.y - cy) < 76 * d
                    if (dragging) spring?.cancel()
                    else if (nodes.none { near(it) }) dismiss()
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    val hit = nodes.firstOrNull { near(it) }
                    if (hit !== lock) {
                        lock = hit; lockAt = SystemClock.uptimeMillis()
                        if (hit != null) performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    }
                    ox = (hit?.x ?: e.x) - cx; oy = (hit?.y ?: e.y) - cy
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val sos = e.actionMasked == MotionEvent.ACTION_UP && (if (dragging) lock?.kind == SOS else nodes.any { it.kind == SOS && near(it) })
                    dragging = false; lock = null
                    home()
                    if (sos) emergency()
                }
            }
            return true
        }
    }
}
