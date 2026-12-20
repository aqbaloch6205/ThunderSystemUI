package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.thunder.systemui.StatusKeys

/**
 * The Thunder shade: our own notification shade, drawn by this app inside the SystemUI process.
 *
 * While `thunder_shade_block` = 1 the smali hooks (see README, "Thunder shade") stop the stock shade and hand the
 * touches / open commands to the bridge ops `shadeTouch`, `shadeOpen`, `shadeClose`, which end up here.
 *
 * Stage 1 (now): the shade is an empty frosted panel with two labelled cards (a TextView each).
 *  - dual (default): Notifications on the left, Quick settings on the right.
 *  - single (`thunder_shade_single` = 1): Quick settings on the top 40 %, Notifications on the bottom 60 %.
 * It is one window (TYPE_NAVIGATION_BAR_PANEL, above the status bar and the lock screen) that is added when a pull starts
 * and removed when it is fully closed. Everything runs on the SystemUI main thread.
 */
object ThunderShade {
    /** TYPE_NAVIGATION_BAR_PANEL: above the status bar, the stock shade and the lock screen, SystemUI may add it (STATUS_BAR_SERVICE), and unlike TYPE_NOTIFICATION_SHADE (2040) it is not a singleton: the stock shade window already owns that one. */
    private const val WINDOW_TYPE = 2024
    private const val BLUR_MAX = 70

    private var wm: WindowManager? = null
    private var root: Root? = null
    private var attached = false
    private var progress = 0f
    private var anim: ValueAnimator? = null
    private var receiving = false

    // gesture fed by the stock views (smali)
    private var pending = false
    private var tracking = false
    private var downX = 0f
    private var downY = 0f
    private var vt: VelocityTracker? = null
    private var lastKey = Long.MIN_VALUE
    private var lastRes = false

    private fun dp(c: Context, v: Float) = v * c.resources.displayMetrics.density

    /**
     * Touches of a stock view that would have pulled the stock shade down.
     * [source]: 0 = status bar (the stream is consumed so it keeps coming), 1 = the shade window's intercept (lock screen),
     * 2 = the panel's own touch handler. Returns true when the stock views must ignore the event.
     */
    fun touch(ev: MotionEvent, ctx: Context, source: Int): Boolean {
        val key = ev.eventTime * 16 + ev.actionMasked
        if (key == lastKey) return lastRes // the same event comes through two stock hooks
        val r = handle(ev, ctx, source)
        lastKey = key
        lastRes = r
        return r
    }

    private fun handle(ev: MotionEvent, ctx: Context, source: Int): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                if (attached && progress > 0.99f) return false
                pending = true
                downX = ev.rawX
                downY = ev.rawY
                vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                return source == 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pending) return false
                vt?.addMovement(ev)
                val dy = ev.rawY - downY
                val dx = ev.rawX - downX
                if (!tracking) {
                    val slop = ViewConfiguration.get(ctx).scaledTouchSlop * 2
                    if (dy > slop && dy > Math.abs(dx) * 1.5f) {
                        tracking = true
                        begin(ctx)
                    }
                }
                if (tracking) {
                    setProgress(ctx, (dy / (ctx.resources.displayMetrics.heightPixels * 0.5f)).coerceIn(0f, 1f))
                    return true
                }
                return source == 0
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = tracking
                if (was) {
                    vt?.addMovement(ev)
                    vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    val open = ev.actionMasked == MotionEvent.ACTION_UP && (vy > 900f || (vy > -900f && progress > 0.35f))
                    animateTo(ctx, if (open) 1f else 0f)
                }
                reset()
                return was || source == 0
            }
        }
        return pending && (tracking || source == 0)
    }

    private fun reset() {
        pending = false
        tracking = false
        vt?.recycle()
        vt = null
    }

    /** Open command (status bar tap, launcher swipe, `cmd statusbar expand-notifications`). */
    fun open(ctx: Context, mode: Int) {
        begin(ctx)
        animateTo(ctx, 1f)
    }

    fun close(animate: Boolean) {
        val c = root?.context ?: return
        if (animate) animateTo(c, 0f) else {
            anim?.cancel()
            setProgress(c, 0f)
            detach()
        }
    }

    private fun begin(ctx: Context) {
        anim?.cancel()
        if (wm == null) wm = ctx.getSystemService(WindowManager::class.java)
        if (!receiving) {
            receiving = true
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            }
            ctx.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { close(false) }
            }, f, Context.RECEIVER_NOT_EXPORTED)
        }
        if (attached) return
        val r = root ?: Root(ctx).also { root = it }
        r.rebuild()
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, WINDOW_TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.blurBehindRadius = 0
        lp.title = "ThunderShade"
        progress = 0f
        r.render(0f)
        wm?.addView(r, lp)
        attached = true
    }

    private fun detach() {
        val r = root ?: return
        if (attached) {
            try { wm?.removeView(r) } catch (_: Throwable) {}
            attached = false
        }
        progress = 0f
    }

    private fun setProgress(ctx: Context, p: Float) {
        progress = p
        val r = root ?: return
        r.render(p)
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        val radius = (p * BLUR_MAX).toInt()
        if (attached && (Math.abs(radius - lp.blurBehindRadius) >= 6 || radius == 0 || radius == BLUR_MAX)) {
            lp.blurBehindRadius = radius
            try { wm?.updateViewLayout(r, lp) } catch (_: Throwable) {}
        }
    }

    private fun animateTo(ctx: Context, target: Float) {
        anim?.cancel()
        if (!attached) { if (target > 0f) begin(ctx) else return }
        val a = ValueAnimator.ofFloat(progress, target)
        a.duration = (260 * Math.abs(target - progress)).toLong().coerceAtLeast(120L)
        a.interpolator = DecelerateInterpolator(1.4f)
        a.addUpdateListener { setProgress(ctx, it.animatedValue as Float) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!cancelled && target == 0f) detach()
            }
        })
        anim = a
        a.start()
    }

    /** The window content: the frosted panel with the two cards. Dragging it up closes the shade. */
    private class Root(ctx: Context) : FrameLayout(ctx) {
        private val panel = FrameLayout(ctx)
        private val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        private var closeY = 0f
        private var closeVt: VelocityTracker? = null

        init {
            addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        fun rebuild() {
            val c = context
            val single = Settings.System.getInt(c.contentResolver, StatusKeys.SHADE_SINGLE, 0) != 0
            val r = dp(c, 36f)
            panel.background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
                setColor(if (night) 0x99101820.toInt() else 0x80FFFFFF.toInt())
            }
            panel.removeAllViews()
            val sbId = c.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) c.resources.getDimensionPixelSize(sbId) else dp(c, 28f).toInt()
            val pad = dp(c, 12f).toInt()
            val box = LinearLayout(c).apply {
                orientation = if (single) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                setPadding(pad, sb + pad, pad, dp(c, 28f).toInt())
            }
            val notif = card("Notifications")
            val qs = card("Quick settings")
            val m = dp(c, 5f).toInt()
            if (single) {
                // Quick settings on the top 40 %, notifications on the bottom 60 %
                box.addView(qs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 4f).apply { setMargins(0, 0, 0, m) })
                box.addView(notif, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 6f).apply { setMargins(0, m, 0, 0) })
            } else {
                // notifications on the left, Quick settings on the right
                box.addView(notif, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(0, 0, m, 0) })
                box.addView(qs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(m, 0, 0, 0) })
            }
            panel.addView(box, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        private fun card(label: String): TextView = TextView(context).apply {
            text = label
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (night) 0xFFFFFFFF.toInt() else 0xFF14181F.toInt())
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 28f)
                setColor(if (night) 0x33FFFFFF else 0x40FFFFFF)
            }
        }

        private fun dp(c: Context, v: Float) = v * c.resources.displayMetrics.density

        fun render(p: Float) {
            val h = resources.displayMetrics.heightPixels.toFloat()
            panel.translationY = -(1f - p) * h
            setBackgroundColor(Color.argb((p * 60).toInt(), 0, 0, 0))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    closeY = e.rawY
                    closeVt?.recycle()
                    closeVt = VelocityTracker.obtain().also { it.addMovement(e) }
                    anim?.cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    closeVt?.addMovement(e)
                    val dy = e.rawY - closeY
                    if (dy < 0) setProgress(context, (1f + dy / (resources.displayMetrics.heightPixels * 0.5f)).coerceIn(0f, 1f))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    closeVt?.computeCurrentVelocity(1000)
                    val vy = closeVt?.yVelocity ?: 0f
                    closeVt?.recycle()
                    closeVt = null
                    val keep = e.actionMasked == MotionEvent.ACTION_CANCEL || vy > 400f || (vy > -900f && progress > 0.65f)
                    animateTo(context, if (keep) 1f else 0f)
                }
            }
            return true
        }
    }
}
