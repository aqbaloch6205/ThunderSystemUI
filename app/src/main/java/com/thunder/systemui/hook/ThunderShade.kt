package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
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
 * Stage 1: the shade is an empty frosted panel with labelled cards (a TextView each).
 *  - dual / split (default): a pull from the LEFT half of the screen opens Notifications only, a pull from the RIGHT half
 *    opens Quick settings only (open commands: mode 0 = Notifications, 1 = Quick settings).
 *  - single (`thunder_shade_single` = 1): Quick settings on the top 40 %, Notifications on the bottom 60 %, both at once.
 *
 * v69 (smooth + stable): ONE window (TYPE_NAVIGATION_BAR_PANEL) is added once and kept VISIBLE with window alpha 0 and
 * FLAG_NOT_TOUCHABLE while the shade is closed (a view that is INVISIBLE makes the window manager destroy and recreate the surface on
 * every pull = the old lock screen jank). A pull only flips the window alpha. It is as big as the whole display (nav bar included).
 * The blur behind is a SurfaceControl transaction (setBackgroundBlurRadius, what the stock shade does), with the window blur as fallback.
 * Pull gating: on the lock screen a pull only starts when the stock panel says the touch began in the empty area
 * (`mTouchStartedInEmptyArea`, sent by the smali as the 5th element of `shadeTouch`), so a drag that starts on a notification stays
 * with the notification list, exactly like stock. Everything runs on the SystemUI main thread. Logs: tag "ThunderShade".
 */
object ThunderShade {
    private const val TAG = "ThunderShade"

    /** TYPE_NAVIGATION_BAR_PANEL: above the status bar, the stock shade and the lock screen, SystemUI may add it (STATUS_BAR_SERVICE), and unlike TYPE_NOTIFICATION_SHADE (2040) it is not a singleton: the stock shade window already owns that one. */
    private const val WINDOW_TYPE = 2024
    private const val BLUR_MAX = 70
    private const val BLUR_STEP = 10

    private var wm: WindowManager? = null
    private var root: Root? = null
    private var added = false // the window is in the window manager (kept for good, alpha 0 while closed)
    private var shown = false // the panel is visible and the window touchable
    private var progress = 0f
    private var anim: ValueAnimator? = null
    private var receiver: BroadcastReceiver? = null
    private var blurLevel = 0
    private var winBlur = 0
    private var slop = 0f

    // gesture fed by the stock views (smali)
    private var pending = false
    private var tracking = false
    private var side = 0 // 0 = pull started in the left half (Notifications), 1 = right half (Quick settings)
    private var downX = 0f
    private var downY = 0f
    private var vt: VelocityTracker? = null
    private var lastKey = Long.MIN_VALUE
    private var lastRes = false

    /** Warm-up at SystemUI start: adds the hidden window so the first pull is as smooth as the next ones. */
    fun prepare(ctx: Context) {
        try {
            if (Settings.System.getInt(ctx.contentResolver, StatusKeys.SHADE_BLOCK, 1) == 0) return
            if (wm == null) wm = ctx.getSystemService(WindowManager::class.java)
            ensureWindow(ctx)
        } catch (t: Throwable) {
            Log.w(TAG, "prepare failed", t)
        }
    }

    /**
     * Touches of a stock view that would have pulled the stock shade down.
     * [source]: 0 = status bar (the stream is consumed so it keeps coming), 1 = the shade window's intercept (lock screen),
     * 2 = the panel's own touch handler. Returns true when the stock views must ignore the event.
     */
    fun touch(ev: MotionEvent, ctx: Context, source: Int, emptyArea: Boolean): Boolean {
        val key = ev.eventTime * 16 + ev.actionMasked
        if (key == lastKey) return lastRes // the same event comes through two stock hooks
        val r = handle(ev, ctx, source, emptyArea)
        lastKey = key
        lastRes = r
        return r
    }

    private fun handle(ev: MotionEvent, ctx: Context, source: Int, emptyArea: Boolean): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                if (shown && progress > 0.99f) return false
                if (slop == 0f) slop = ViewConfiguration.get(ctx).scaledTouchSlop * 2f
                pending = true
                downX = ev.rawX
                downY = ev.rawY
                side = if (ev.rawX < ctx.resources.displayMetrics.widthPixels / 2f) 0 else 1
                vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                return source == 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pending) return false
                vt?.addMovement(ev)
                val dy = ev.rawY - downY
                val dx = ev.rawX - downX
                if (!tracking && dy > slop && dy > Math.abs(dx) * 1.5f) {
                    if (source != 0 && !emptyArea) {
                        // the touch began on a notification: stock does not pull the shade from there, the list owns this gesture
                        Log.d(TAG, "pull ignored: started on a notification")
                        pending = false
                        return false
                    }
                    tracking = true
                    Log.d(TAG, "pull starts source=$source side=$side")
                    begin(ctx, side)
                }
                if (tracking) {
                    setProgress((dy / (ctx.resources.displayMetrics.heightPixels * 0.5f)).coerceIn(0f, 1f))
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

    /** Open command (status bar tap, launcher swipe, `cmd statusbar expand-notifications`). [mode]: 0 notifications, 1 quick settings. */
    fun open(ctx: Context, mode: Int) {
        Log.d(TAG, "open mode=$mode")
        begin(ctx, if (mode == 1) 1 else 0)
        animateTo(ctx, 1f)
    }

    fun close(animate: Boolean) {
        anim?.cancel()
        if (!shown) return
        val c = root?.context ?: return
        if (animate) animateTo(c, 0f) else {
            setProgress(0f)
            hide()
        }
    }

    private fun ensureWindow(ctx: Context): Root? {
        val r = root ?: Root(ctx).also { root = it }
        if (added) return r
        val b = wm?.maximumWindowMetrics?.bounds
        val w = b?.width() ?: ViewGroup.LayoutParams.MATCH_PARENT
        val h = b?.height() ?: ViewGroup.LayoutParams.MATCH_PARENT
        val lp = WindowManager.LayoutParams(
            w, h, WINDOW_TYPE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.fitInsetsTypes = 0 // no system bar inset: the window covers the nav bar area too
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.blurBehindRadius = 0
        lp.alpha = 0f // closed: stays VISIBLE (the surface lives on), the window manager just does not show it
        lp.title = "ThunderShade"
        r.visibility = View.VISIBLE
        r.render(0f)
        return try {
            wm?.addView(r, lp)
            added = true
            r
        } catch (t: Throwable) {
            Log.e(TAG, "addView failed", t)
            null
        }
    }

    /** The display size changed (rotation, fold): the window follows. */
    fun onDisplayChanged() {
        val r = root ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        val b = wm?.maximumWindowMetrics?.bounds ?: return
        if (lp.width == b.width() && lp.height == b.height()) return
        lp.width = b.width()
        lp.height = b.height()
        try { wm?.updateViewLayout(r, lp) } catch (_: Throwable) {}
    }

    private fun registerReceiver(ctx: Context) {
        if (receiver != null) return
        val rc = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT -> close(false)
                    // only a real "go home / recents": other parts of the ROM send this broadcast too, and it must not shut the shade on the home screen
                    Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> when (i.getStringExtra("reason")) {
                        "homekey", "recentapps" -> close(true)
                    }
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        try {
            ctx.registerReceiver(rc, f, Context.RECEIVER_NOT_EXPORTED)
            receiver = rc
        } catch (t: Throwable) {
            Log.w(TAG, "receiver failed", t)
        }
    }

    private fun begin(ctx: Context, which: Int) {
        anim?.cancel()
        if (wm == null) wm = ctx.getSystemService(WindowManager::class.java)
        registerReceiver(ctx)
        val r = ensureWindow(ctx) ?: return
        if (shown) return
        r.configure(Settings.System.getInt(ctx.contentResolver, StatusKeys.SHADE_SINGLE, 0) != 0, which)
        progress = 0f
        blurLevel = 0
        winBlur = 0
        r.render(0f)
        applyWindow(touchable = true, alpha = 1f, blur = 0)
        shown = true
    }

    /** Back to closed: window alpha 0, not touchable, no blur. One window manager call, the surface stays. */
    private fun hide() {
        val r = root ?: return
        if (shown) {
            Blur.apply(r, 0)
            applyWindow(touchable = false, alpha = 0f, blur = 0)
        }
        shown = false
        progress = 0f
        blurLevel = 0
        winBlur = 0
    }

    private fun applyWindow(touchable: Boolean, alpha: Float, blur: Int) {
        val r = root ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        lp.flags = if (touchable) lp.flags and f.inv() else lp.flags or f
        lp.alpha = alpha
        lp.blurBehindRadius = blur
        try { wm?.updateViewLayout(r, lp) } catch (t: Throwable) { Log.w(TAG, "updateViewLayout failed", t) }
    }

    private fun setProgress(p: Float) {
        if (!shown) return
        progress = p
        val r = root ?: return
        r.render(p)
        val radius = (p * BLUR_MAX).toInt()
        if (Math.abs(radius - blurLevel) < 2 && radius != 0 && radius != BLUR_MAX) return
        blurLevel = radius
        // frosted: a SurfaceControl transaction, in step with the frames, like the stock shade. Window blur only if that is not possible.
        if (Blur.apply(r, radius)) return
        val lvl = radius / BLUR_STEP * BLUR_STEP
        if (lvl != winBlur) {
            winBlur = lvl
            val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
            lp.blurBehindRadius = lvl
            try { wm?.updateViewLayout(r, lp) } catch (_: Throwable) {}
        }
    }

    private fun animateTo(ctx: Context, target: Float) {
        anim?.cancel()
        if (!shown) {
            if (target > 0f) begin(ctx, side) else return
            if (!shown) return
        }
        val a = ValueAnimator.ofFloat(progress, target)
        a.duration = (320 * Math.abs(target - progress)).toLong().coerceAtLeast(140L)
        a.interpolator = PathInterpolator(0.2f, 0f, 0f, 1f) // emphasized decelerate, like the OEM shade
        a.addUpdateListener { setProgress(it.animatedValue as Float) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (!cancelled && target == 0f) hide()
            }
        })
        anim = a
        a.start()
    }

    /** Blur behind the window through SurfaceControl.Transaction.setBackgroundBlurRadius (hidden API, reflection; SystemUI is allowed). */
    private object Blur {
        private var tried = false
        private var ok = false
        private var getVri: java.lang.reflect.Method? = null
        private var getSc: java.lang.reflect.Method? = null
        private var setBlur: java.lang.reflect.Method? = null

        private fun init() {
            if (tried) return
            tried = true
            try {
                getVri = View::class.java.getMethod("getViewRootImpl")
                getSc = Class.forName("android.view.ViewRootImpl").getMethod("getSurfaceControl")
                setBlur = android.view.SurfaceControl.Transaction::class.java.getMethod(
                    "setBackgroundBlurRadius", android.view.SurfaceControl::class.java, Int::class.javaPrimitiveType
                )
                ok = true
            } catch (t: Throwable) {
                Log.w(TAG, "SurfaceControl blur not available, window blur is used", t)
            }
        }

        fun apply(v: View, radius: Int): Boolean {
            init()
            if (!ok) return false
            return try {
                val vri = getVri!!.invoke(v) ?: return false
                val sc = getSc!!.invoke(vri) as? android.view.SurfaceControl ?: return false
                if (!sc.isValid) return false
                val t = android.view.SurfaceControl.Transaction()
                setBlur!!.invoke(t, sc, radius)
                t.apply()
                t.close()
                true
            } catch (t: Throwable) {
                Log.w(TAG, "SurfaceControl blur failed, window blur is used", t)
                ok = false
                false
            }
        }
    }

    /** The window content: the frosted panel with its card(s). Built once. Dragging it up closes the shade. */
    private class Root(ctx: Context) : FrameLayout(ctx) {
        private val dim = View(ctx)
        private val panel = FrameLayout(ctx)
        private val box = LinearLayout(ctx)
        private val notif = card("Notifications")
        private val qs = card("Quick settings")
        private var night = false
        private var closeY = 0f
        private var startP = 1f
        private var closeVt: VelocityTracker? = null

        init {
            dim.setBackgroundColor(0x3C000000)
            addView(dim, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(panel, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            panel.addView(box, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            applyTheme()
        }

        private fun applyTheme() {
            val c = context
            night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val r = dp(c, 36f)
            panel.background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
                setColor(if (night) 0x99101820.toInt() else 0x80FFFFFF.toInt())
            }
            for (t in arrayOf(notif, qs)) {
                t.setTextColor(if (night) 0xFFFFFFFF.toInt() else 0xFF14181F.toInt())
                t.background = GradientDrawable().apply {
                    cornerRadius = dp(c, 28f)
                    setColor(if (night) 0x33FFFFFF else 0x40FFFFFF)
                }
            }
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            applyTheme()
            onDisplayChanged()
        }

        /** Before a pull: single = Quick settings 40 % on top + Notifications 60 %; split = only the card of the pulled side ([side] 0 notifications, 1 quick settings). */
        fun configure(single: Boolean, side: Int) {
            val c = context
            val sbId = c.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) c.resources.getDimensionPixelSize(sbId) else dp(c, 28f).toInt()
            val pad = dp(c, 12f).toInt()
            box.setPadding(pad, sb + pad, pad, dp(c, 28f).toInt())
            box.removeAllViews()
            if (single) {
                val m = dp(c, 5f).toInt()
                box.orientation = LinearLayout.VERTICAL
                box.addView(qs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 4f).apply { setMargins(0, 0, 0, m) })
                box.addView(notif, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 6f).apply { setMargins(0, m, 0, 0) })
            } else {
                box.orientation = LinearLayout.HORIZONTAL
                box.addView(if (side == 1) qs else notif, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }

        private fun card(label: String): TextView = TextView(context).apply {
            text = label
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        private fun dp(c: Context, v: Float) = v * c.resources.displayMetrics.density

        fun render(p: Float) {
            val h = if (height > 0) height else resources.displayMetrics.heightPixels
            panel.translationY = -(1f - p) * (h + dp(context, 8f))
            dim.alpha = p
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    closeY = e.rawY
                    startP = progress
                    closeVt?.recycle()
                    closeVt = VelocityTracker.obtain().also { it.addMovement(e) }
                    anim?.cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    closeVt?.addMovement(e)
                    val dy = e.rawY - closeY
                    if (dy < 0) setProgress((startP + dy / (resources.displayMetrics.heightPixels * 0.5f)).coerceIn(0f, 1f))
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
