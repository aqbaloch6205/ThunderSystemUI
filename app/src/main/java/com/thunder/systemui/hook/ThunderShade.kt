package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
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
    private var armY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var touchableNow = false
    private var vt: VelocityTracker? = null
    private var lastKey = Long.MIN_VALUE
    private var lastRes = false
    private var lastEvent = 0L // uptime of the last touch fed while a pull is tracked (watchdog)
    private var observer: ContentObserver? = null
    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            if (!shown) return
            val idle = android.os.SystemClock.uptimeMillis() - lastEvent
            val animating = anim?.isRunning == true
            if (tracking && idle > 1200L) {
                // the stream of the pull ended without an UP / CANCEL reaching us (gesture stolen): finish it, never leave the window touchable
                Log.w(TAG, "watchdog: pull stream lost, settling")
                val c = root?.context
                reset()
                if (c != null) animateTo(c, if (progress > 0.5f) 1f else 0f) else hide()
            } else if (!tracking && !animating && !touchableNow && progress in 0.02f..0.98f && idle > 1500L) {
                Log.w(TAG, "watchdog: stuck half open, settling")
                val c = root?.context
                if (c != null) animateTo(c, if (progress > 0.5f) 1f else 0f) else hide()
            } else if (!tracking && !animating && !touchableNow && progress > 0.98f) {
                applyWindow(touchable = true, alpha = 1f, blur = winBlur) // fully open but the end of the animation was missed
            } else if (!tracking && !animating && progress < 0.02f) {
                Log.w(TAG, "watchdog: closed but still touchable, hiding")
                hide()
            }
            handler.postDelayed(this, 500L)
        }
    }

    private fun enabled(ctx: Context): Boolean =
        try { Settings.System.getInt(ctx.contentResolver, StatusKeys.SHADE_BLOCK, 1) != 0 } catch (_: Throwable) { true }

    /** Warm-up at SystemUI start: adds the hidden window so the first pull is as smooth as the next ones. */
    fun prepare(ctx: Context) {
        try {
            if (wm == null) wm = ctx.getSystemService(WindowManager::class.java)
            Log.i(TAG, "build v73 (stock gates + arm, downward only) prepare")
            if (observer == null) {
                val o = object : ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        // toggle flipped at runtime: ON = Thunder window ready, OFF = Thunder gone, every touch is stock again
                        if (enabled(ctx)) { try { ensureWindow(ctx) } catch (_: Throwable) {} } else teardown()
                    }
                }
                ctx.contentResolver.registerContentObserver(Settings.System.getUriFor(StatusKeys.SHADE_BLOCK), false, o)
                observer = o
            }
            if (!enabled(ctx)) return
            ensureWindow(ctx)
        } catch (t: Throwable) {
            Log.w(TAG, "prepare failed", t)
        }
    }

    /** Toggle OFF: the window is removed and all state dropped. Thunder gets no touch and shows nothing. */
    private fun teardown() {
        anim?.cancel()
        reset()
        handler.removeCallbacks(watchdog)
        val r = root
        if (r != null) {
            try { Blur.apply(r, 0) } catch (_: Throwable) {}
            try { wm?.removeViewImmediate(r) } catch (_: Throwable) {}
        }
        root = null
        added = false
        shown = false
        progress = 0f
        blurLevel = 0
        winBlur = 0
        Log.d(TAG, "teardown: toggle off, window removed")
    }

    /**
     * Touches of a stock view that would have pulled the stock shade down.
     * [source]: 0 = status bar (the stream is consumed so it keeps coming), 1 = the shade window's intercept (lock screen),
     * 2 = the panel's own touch handler. Returns true when the stock views must ignore the event.
     */
    fun touch(ev: MotionEvent, ctx: Context, source: Int, emptyArea: Boolean): Boolean {
        if (!enabled(ctx)) { if (added || pending) teardown(); return false } // OFF: nothing goes to Thunder
        val key = ev.eventTime * 16 + ev.actionMasked
        if (key == lastKey) return lastRes // the same event comes through two stock hooks
        lastEvent = android.os.SystemClock.uptimeMillis()
        val act = ev.actionMasked
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL)
            Log.d(TAG, "touch src=$source act=$act y=${ev.rawY.toInt()} pending=$pending tracking=$tracking shown=$shown")
        val r = handle(ev, ctx, source, emptyArea)
        lastKey = key
        lastRes = r
        return r
    }

    private fun handle(ev: MotionEvent, ctx: Context, source: Int, emptyArea: Boolean): Boolean {
        lastX = ev.rawX
        lastY = ev.rawY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                if (shown && progress > 0.99f) return false
                pending = true
                downX = ev.rawX
                downY = ev.rawY
                side = if (ev.rawX < ctx.resources.displayMetrics.widthPixels / 2f) 0 else 1
                vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                return false // v71: the stock panel sees every DOWN and runs its own gates; Thunder starts only when they pass ([arm])
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pending) return false
                vt?.addMovement(ev)
                if (tracking) {
                    setProgress(((ev.rawY - armY) / (ctx.resources.displayMetrics.heightPixels * 0.5f)).coerceIn(0f, 1f))
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = tracking
                if (was) {
                    vt?.addMovement(ev)
                    vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    val open = ev.actionMasked == MotionEvent.ACTION_UP && (vy > 900f || (vy > -900f && progress > 0.35f))
                    Log.d(TAG, "release vy=${vy.toInt()} progress=$progress open=$open")
                    animateTo(ctx, if (open) 1f else 0f)
                }
                reset()
                return was
            }
        }
        return pending && tracking
    }

    /**
     * v71: called by the smali when the stock panel passed ALL of its own gates (empty area, notification, heads-up, keyguard state, slop ...)
     * and is about to start dragging the shade (`onTrackingStarted`, or `startExpandMotion` with expand = true). Stock does not track
     * (toggle ON): Thunder takes the pull from this touch point. No gate of our own.
     */
    fun arm(ctx: Context): Boolean {
        if (!enabled(ctx)) return false
        if (tracking) return true // already ours
        if (!pending) return true // stock tracking without a touch (programmatic): Thunder owns the shade, stock must not track
        if (shown && progress > 0.99f) return true // Thunder is open: swallow, stock must not drag under it
        if (lastY <= downY) {
            // an upward drag (swipe up to unlock / collapse) is not a pull: stock keeps it
            Log.d(TAG, "arm refused: upward drag, stock keeps it")
            return false
        }
        tracking = true
        armY = lastY
        Log.d(TAG, "pull starts (stock gate passed) side=$side")
        begin(ctx, side)
        return true
    }

    private fun reset() {
        pending = false
        tracking = false
        vt?.recycle()
        vt = null
    }

    /** Open command (status bar tap, launcher swipe, `cmd statusbar expand-notifications`). [mode]: 0 notifications, 1 quick settings. */
    fun open(ctx: Context, mode: Int) {
        if (!enabled(ctx)) return // OFF: the stock shade handles the command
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
        applyWindow(touchable = false, alpha = 1f, blur = 0) // v71: not touchable while it is pulled or animating, only when fully open: a lost UP can never leave a dead screen
        shown = true
        Log.d(TAG, "begin: window alpha 1, touchable=false, side=$which")
        lastEvent = android.os.SystemClock.uptimeMillis()
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 500L)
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
        handler.removeCallbacks(watchdog)
    }

    private fun applyWindow(touchable: Boolean, alpha: Float, blur: Int) {
        val r = root ?: return
        val lp = r.layoutParams as? WindowManager.LayoutParams ?: return
        val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        touchableNow = touchable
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
        if (touchableNow && target < 1f) applyWindow(touchable = false, alpha = 1f, blur = winBlur)
        val a = ValueAnimator.ofFloat(progress, target)
        a.duration = (320 * Math.abs(target - progress)).toLong().coerceAtLeast(140L)
        a.interpolator = PathInterpolator(0.2f, 0f, 0f, 1f) // emphasized decelerate, like the OEM shade
        a.addUpdateListener { setProgress(it.animatedValue as Float) }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (cancelled) return
                Log.d(TAG, "animation end target=$target progress=$progress")
                if (target == 0f) hide() else if (shown) applyWindow(touchable = true, alpha = 1f, blur = winBlur)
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
