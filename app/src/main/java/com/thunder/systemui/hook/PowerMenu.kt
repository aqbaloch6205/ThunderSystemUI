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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * v192: Thunder Core power menu. A lightning strike opens a reactor core; drag it onto an action and hold.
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
            app.getSystemService(WindowManager::class.java).addView(v, params(app))
            view = v
            // tells the system the menu is up, else it shows its own fallback menu
            try { api.getMethod("onGlobalActionsShown").invoke(funcs) } catch (t: Throwable) { Log.w("ThunderPower", "shown", t) }
            true
        }
    } catch (t: Throwable) { Log.e("ThunderPower", "show failed", t); false }

    private fun params(app: Application): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(-1, -1, 2020 /* same layer as the stock menu */,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
            PixelFormat.TRANSLUCENT)
        lp.blurBehindRadius = (40 * app.resources.displayMetrics.density).toInt()
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.fitInsetsTypes = 0 // also cover the status and navigation bars
        lp.title = "ThunderPower"
        return lp
    }

    /**
     * The system's shutdown screen (GlobalActionsImpl.showShutdownUi). true = ours is shown, stock is skipped.
     * Covers our own menu and every other power off / restart (adb, low battery, updater).
     */
    fun shutdownUi(reboot: Boolean, reason: String?): Boolean = try {
        val app = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as Application
        if (Settings.System.getInt(app.contentResolver, "thunder_power_menu", 1) == 0) false
        else {
            val open = view
            if (open != null && open.busy) true // already playing our animation
            else {
                open?.let { try { app.getSystemService(WindowManager::class.java).removeView(it) } catch (_: Throwable) {} }
                val v = MenuView(app, Any(), Any::class.java)
                v.preset(when {
                    !reboot -> Node("Power off", OFF, 0f, 0xFFFF4D6A.toInt())
                    reason == "recovery" -> Node("Recovery", RECOVERY, 0f, 0xFFB388FF.toInt())
                    reason == "bootloader" -> Node("Bootloader", BOOT, 0f, 0xFF4DFFB4.toInt())
                    else -> Node("Restart", RESTART, 0f, 0xFF4C9BFF.toInt())
                })
                app.getSystemService(WindowManager::class.java).addView(v, params(app))
                view = v
                true
            }
        }
    } catch (t: Throwable) { Log.e("ThunderPower", "shutdown screen failed", t); false }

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
        private val icons = HashMap<Int, Path>()
        val busy get() = fired != null

        fun preset(n: Node) { fired = n; firedAt = SystemClock.uptimeMillis() }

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
                Node("Emergency", SOS, 0f, 0xFFFF9F43.toInt())) + if (locked) emptyList() else
                listOf(Node("Recovery", RECOVERY, 180f, 0xFFB388FF.toInt()), Node("Bootloader", BOOT, 0f, 0xFF4DFFB4.toInt()))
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

        /** Material Symbols path data on a 24 unit grid. */
        private fun iconData(kind: Int) = when (kind) {
            OFF -> "M13,3h-2v10h2V3zM17.83,5.17l-1.42,1.42C17.99,7.86 19,9.81 19,12c0,3.87 -3.13,7 -7,7s-7,-3.13 -7,-7c0,-2.19 1.01,-4.14 2.58,-5.42L6.17,5.17C4.23,6.82 3,9.26 3,12c0,4.97 4.03,9 9,9s9,-4.03 9,-9c0,-2.74 -1.23,-5.18 -3.17,-6.83z"
            RESTART -> "M12,5V2L8,6l4,4V7c3.31,0 6,2.69 6,6c0,2.97 -2.17,5.43 -5,5.91v2.02c3.95,-0.49 7,-3.85 7,-7.93C20,8.58 16.42,5 12,5zM6,13c0,-1.65 0.67,-3.15 1.76,-4.24L6.34,7.34C4.9,8.79 4,10.79 4,13c0,4.08 3.05,7.44 7,7.93v-2.02C8.17,18.43 6,15.97 6,13z"
            SOS -> "M20.79,9.23l-2,-3.46L14,8.54V3h-4v5.54L5.21,5.77l-2,3.46L8,12l-4.79,2.77l2,3.46L10,15.46V21h4v-5.54l4.79,2.77l2,-3.46L16,12z"
            RECOVERY -> "M22.7,19l-9.1,-9.1c0.9,-2.3 0.4,-5 -1.5,-6.9c-2,-2 -5,-2.4 -7.4,-1.3L9,6L6,9L1.6,4.7C0.4,7.1 0.9,10.1 2.9,12.1c1.9,1.9 4.6,2.4 6.9,1.5l9.1,9.1c0.4,0.4 1,0.4 1.4,0l2.3,-2.3c0.5,-0.4 0.5,-1.1 0.1,-1.4z"
            else -> "M15,9H9v6h6V9zM13,13h-2v-2h2v2zM21,11V9h-2V7c0,-1.1 -0.9,-2 -2,-2h-2V3h-2v2h-2V3H9v2H7C5.9,5 5,5.9 5,7v2H3v2h2v2H3v2h2v2c0,1.1 0.9,2 2,2h2v2h2v-2h2v2h2v-2h2c1.1,0 2,-0.9 2,-2v-2h2v-2h-2v-2h2zM17,17H7V7h10v10z"
        }

        private fun icon(c: Canvas, kind: Int, x: Float, y: Float, color: Int) {
            val path = icons.getOrPut(kind) {
                // hidden framework parser, open to SystemUI
                try { Class.forName("android.util.PathParser").getMethod("createPathFromPathData", String::class.java).invoke(null, iconData(kind)) as Path }
                catch (t: Throwable) { Log.w("ThunderPower", "icon", t); Path().apply { addCircle(12f, 12f, 6f, Path.Direction.CW) } }
            }
            val k = 26 * d / 24f
            c.save(); c.translate(x - 12 * k, y - 12 * k); c.scale(k, k)
            p.style = Paint.Style.FILL; p.color = color; c.drawPath(path, p)
            c.restore()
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
                val pill = n.kind == SOS
                if (pill) { // bottom centre; bottom right on short (landscape) screens
                    val wide = height < 560 * d
                    n.x = if (wide) width - 100 * d else cx
                    n.y = height - (if (wide) 48 else 96) * d + (1f - k) * 120 * d
                }
                if (k <= 0f) return@forEachIndexed
                if (pill) {
                    val on = lock === n
                    if (on) bolt(c, x, y, n.x, n.y, now / 50, n.color, 1f)
                    p.style = Paint.Style.FILL; p.color = fade(n.color, if (on) 0.9f else 0.16f * k)
                    c.drawRoundRect(n.x - 84 * d, n.y - 27 * d, n.x + 84 * d, n.y + 27 * d, 27 * d, 27 * d, p)
                    line(1.2f, fade(n.color, k)); c.drawRoundRect(n.x - 84 * d, n.y - 27 * d, n.x + 84 * d, n.y + 27 * d, 27 * d, 27 * d, p)
                    icon(c, SOS, n.x - 52 * d, n.y, fade(Color.WHITE, k))
                    text(c, "Emergency", n.x + 14 * d, n.y + 5 * d, 15f, k)
                    return@forEachIndexed
                }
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
            if (height > 560 * d) {
                val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
                val battery = context.getSystemService(android.os.BatteryManager::class.java).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                text(c, "$time  •  $battery%", cx, height * 0.11f + 58 * d, 13f, 0.45f * a)
            }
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
            fun near(n: Node) = if (n.kind == SOS) abs(e.x - n.x) < 92 * d && abs(e.y - n.y) < 36 * d
                else hypot(e.x - n.x, e.y - n.y) < (if (lock === n) 66 else 52) * d // sticky once locked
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
