package com.thunder.systemui.hook

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.thunder.systemui.StatusKeys

/**
 * Thunder panel, step 1: an empty frosted panel with one text. Runs inside SystemUI (loaded through SysUiBridge).
 *  - [touch] ("ptouch"): called first thing by NotificationShadeWindowView.dispatchTouchEvent and PhoneStatusBarView.dispatchTouchEvent (the status bar is its own window). A swipe down that starts in the top
 *    edge is taken here (the stock shade never sees it): left half of the screen = Notification Center, right half = QS panel.
 *  - [overlay] ("panel"): called by SceneContainerRepository.showOverlay, so the ROM's own "open the shade" requests (dual shade
 *    overlays) open the Thunder panel as well. true = handled, the ROM must not open its shade.
 * Switch: Settings.System thunder_panel_enabled (0 = stock, nothing here runs).
 */
internal object ThunderPanel {
    private const val TYPE_STATUS_BAR_PANEL = 2014
    private const val TYPE_KEYGUARD_DIALOG = 2009
    private const val FLAG_SHOW_WHEN_LOCKED = 0x00080000
    private val main = Handler(Looper.getMainLooper())

    private var root: FrameLayout? = null
    private var card: View? = null
    private var wm: WindowManager? = null
    private var receiver: BroadcastReceiver? = null

    private var tracking = false
    private var fired = false
    private var downY = 0f
    private var leftHalf = false

    private fun enabled(ctx: Context): Boolean =
        try { Settings.System.getInt(ctx.contentResolver, StatusKeys.PANEL, 0) != 0 } catch (_: Throwable) { false }

    /** The ROM asks for an overlay shade. [name] is the OverlayKey's debug name ("NotificationsShade", "QuickSettingsShade", ...). */
    fun overlay(ctx: Context, name: String): Boolean {
        val left = when {
            name.contains("Notifications") -> true
            name.contains("QuickSettings") -> false
            else -> return false
        }
        if (!enabled(ctx)) return false
        main.post { show(ctx, left) }
        return true
    }

    /** true = this touch is ours (the caller must not pass it on). */
    fun touch(v: View, e: MotionEvent): Boolean {
        val dm = v.resources.displayMetrics
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = false
                fired = false
                if (root != null || e.rawY > 40 * dm.density) return false
                val ctx = v.context
                if (!enabled(ctx)) return false
                tracking = true
                downY = e.rawY
                leftHalf = e.rawX < dm.widthPixels / 2f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                if (!fired && e.rawY - downY > 36 * dm.density) {
                    fired = true
                    val ctx = v.context
                    val left = leftHalf
                    main.post { show(ctx, left) }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = tracking
                tracking = false
                fired = false
                return was
            }
        }
        return tracking
    }

    private fun show(base: Context, left: Boolean) {
        if (root != null) return
        try {
            // the view's own context can be a window context of another type (status bar): a window of ours would be refused
            val ctx = base.applicationContext ?: base
            val manager = ctx.getSystemService(WindowManager::class.java) ?: return
            val locked = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            val dm = ctx.resources.displayMetrics
            val d = dm.density
            val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val sbId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) ctx.resources.getDimensionPixelSize(sbId) else (28 * d).toInt()

            val fling = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                    if (vy < -600f) { dismiss(); return true }
                    return false
                }
            })
            val r = object : FrameLayout(ctx) {
                override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
                    if (ev.keyCode == KeyEvent.KEYCODE_BACK) { if (ev.action == KeyEvent.ACTION_UP) dismiss(); return true }
                    return super.dispatchKeyEvent(ev)
                }
                override fun onInterceptTouchEvent(ev: MotionEvent): Boolean { fling.onTouchEvent(ev); return false }
            }
            r.setBackgroundColor(if (night) Color.argb(0x55, 0, 0, 0) else Color.argb(0x33, 0, 0, 0))
            r.setOnClickListener { dismiss() }

            val h = (dm.heightPixels * 0.62f).toInt()
            val c = FrameLayout(ctx)
            c.background = GradientDrawable().apply {
                cornerRadius = 32 * d
                setColor(if (night) Color.argb(0xB0, 0x14, 0x15, 0x1A) else Color.argb(0xB8, 0xFF, 0xFF, 0xFF))
                setStroke(maxOf(1, d.toInt()), if (night) Color.argb(0x33, 255, 255, 255) else Color.argb(0x22, 0, 0, 0))
            }
            c.setOnClickListener { } // a tap on the card is not a tap outside
            c.addView(TextView(ctx).apply {
                text = if (left) "Notification Center" else "QS panel"
                textSize = 22f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (night) Color.rgb(0xF6, 0xF7, 0xFB) else Color.rgb(0x0E, 0x10, 0x16))
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val m = (12 * d).toInt()
            r.addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h, Gravity.TOP).apply {
                setMargins(m, sb + (8 * d).toInt(), m, 0)
            })

            // on the lock screen the panel has to sit above the keyguard
            val lp = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                if (locked) TYPE_KEYGUARD_DIALOG else TYPE_STATUS_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP
            lp.blurBehindRadius = (48 * d).toInt() // frosted: the window blurs what is behind it
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.title = "ThunderPanel"
            r.isFocusable = true
            r.isFocusableInTouchMode = true

            manager.addView(r, lp)
            wm = manager
            root = r
            card = c
            r.requestFocus()
            c.translationY = -(h + sb).toFloat()
            c.alpha = 0f
            c.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(DecelerateInterpolator(1.6f)).start()

            // screen off / home / another system dialog closes it
            val rc = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) { dismiss() }
            }
            try {
                ctx.registerReceiver(rc, IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                }, 0x4) // RECEIVER_NOT_EXPORTED
                receiver = rc
            } catch (_: Throwable) {}
        } catch (t: Throwable) {
            android.util.Log.w("ThunderPanel", "show failed", t)
            root = null
            card = null
        }
    }

    fun dismiss() {
        val r = root ?: return
        val c = card
        val manager = wm
        root = null
        card = null
        try { receiver?.let { r.context.unregisterReceiver(it) } } catch (_: Throwable) {}
        receiver = null
        val remove = Runnable { try { manager?.removeViewImmediate(r) } catch (_: Throwable) {} }
        if (c != null) c.animate().translationY(-(c.height + 200f)).alpha(0f).setDuration(220).withEndAction(remove).start()
        else remove.run()
    }
}
