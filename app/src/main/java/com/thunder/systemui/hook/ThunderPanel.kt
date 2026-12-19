package com.thunder.systemui.hook

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.thunder.systemui.StatusKeys
import java.lang.ref.WeakReference

/**
 * Thunder panel, step 1b (empty panel, smooth): the panel lives INSIDE the stock shade window. Gestures, finger following, lock screen,
 * back and closing stay stock. Runs inside SysUiBridge.
 *  - [shade] ("pshade"): NotificationShadeWindowControllerImpl.apply tells us the window root view and whether the shade or QS is
 *    expanded. Expanded: the card grows out of its corner (left = Notification Center from the top left, right = QS panel from the top
 *    right) with its children staggered. Closed: it shrinks back into the same corner.
 *  - The stock views are NOT touched (no hiding). The card is opaque and starts below the status bar / header strip, so the status bar
 *    (clock, date, icons) stays visible and the stock content under the card is covered.
 *  - Light: the host is built once and stays attached (GONE while closed), the switch is cached through a ContentObserver, animations use
 *    hardware layers only while they run.
 *  - Side: a zero-draw [SideSpy] view in the window notes where the first finger came down (it never takes a touch).
 *    [touch] ("ptouch") and [overlay] ("panel") are optional extra side signals (always false = never stop the ROM).
 * Settings.System: thunder_panel_enabled (0 = stock, host removed), thunder_panel_top_dp (optional, default 72).
 */
internal object ThunderPanel {
    private val main = Handler(Looper.getMainLooper())

    private var host: FrameLayout? = null
    private var card: FrameLayout? = null
    private var title: TextView? = null
    private var spy: View? = null
    private var lastWindow: WeakReference<ViewGroup>? = null
    private var shown = false
    private var margin = 0

    private var on = false
    private var observing = false

    private var leftHalf = false
    private var overlaySideAt = 0L
    private var overlayLeft = false

    private val easeOut = PathInterpolator(0.2f, 0f, 0f, 1f)
    private val easeIn = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    /** Reads the switch once and then follows it with a ContentObserver (no Settings call on every window state change). */
    private fun observe(ctx: Context) {
        if (observing) return
        observing = true
        val r = ctx.contentResolver
        fun read() { on = try { Settings.System.getInt(r, StatusKeys.PANEL, 0) != 0 } catch (_: Throwable) { false } }
        read()
        try {
            r.registerContentObserver(Settings.System.getUriFor(StatusKeys.PANEL), false, object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    read()
                    lastWindow?.get()?.let { apply(it, shown) }
                }
            })
        } catch (_: Throwable) {
        }
    }

    /** The ROM asks for an overlay shade: only the side is noted. [name] is the OverlayKey's debug name. */
    fun overlay(@Suppress("UNUSED_PARAMETER") ctx: Context, name: String): Boolean {
        when {
            name.contains("Notifications") -> { overlayLeft = true; overlaySideAt = System.currentTimeMillis() }
            name.contains("QuickSettings") -> { overlayLeft = false; overlaySideAt = System.currentTimeMillis() }
        }
        return false
    }

    /** Never takes the touch. On every first finger the screen half is noted. */
    fun touch(v: View, e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) leftHalf = e.rawX < v.resources.displayMetrics.widthPixels / 2f
        return false
    }

    /** Sees the first finger of every gesture that goes through the window and passes it on untouched. */
    private class SideSpy(ctx: Context) : View(ctx) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) ThunderPanel.leftHalf = e.rawX < resources.displayMetrics.widthPixels / 2f
            return false
        }
    }

    /** [window] is the shade window's root view, [expanded] = the shade or QS is (being) pulled open. */
    fun shade(window: View, expanded: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) apply(window, expanded) else main.post { apply(window, expanded) }
    }

    private fun apply(window: View, expanded: Boolean) {
        try {
            val g = window as? ViewGroup ?: return
            lastWindow = WeakReference(g)
            observe(g.context)
            if (!on) {
                if (host != null) remove()
                shown = false
                return
            }
            ensure(g)
            if (expanded == shown) return
            shown = expanded
            if (expanded) open(g) else close()
        } catch (t: Throwable) {
            android.util.Log.w("ThunderPanel", "shade failed", t)
        }
    }

    private fun side(): Boolean = if (System.currentTimeMillis() - overlaySideAt < 1500) overlayLeft else leftHalf

    /** Builds the host once and keeps it (and the side spy) attached to the window. */
    private fun ensure(g: ViewGroup) {
        val ctx = g.context
        var h = host
        if (h == null) h = build(ctx).also { host = it }
        var s = spy
        if (s == null) s = SideSpy(ctx).also { spy = it }
        val lp = { FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        if (s.parent !== g) {
            (s.parent as? ViewGroup)?.removeView(s)
            g.addView(s, lp())
        }
        if (h.parent !== g) {
            (h.parent as? ViewGroup)?.removeView(h)
            g.addView(h, lp())
        }
    }

    private fun open(g: ViewGroup) {
        val h = host ?: return
        val c = card ?: return
        val d = c.resources.displayMetrics.density
        if (g.indexOfChild(h) != g.childCount - 1) h.bringToFront()
        val left = side()
        title?.text = if (left) "Notification Center" else "QS panel"
        // grow out of the corner the shade was pulled from
        c.pivotX = if (left) 0f else (c.resources.displayMetrics.widthPixels - 2 * margin).toFloat()
        c.pivotY = 0f
        if (h.visibility != View.VISIBLE) {
            c.alpha = 0f
            c.scaleX = 0.6f
            c.scaleY = 0.6f
            c.translationY = -12 * d
            for (i in 0 until c.childCount) c.getChildAt(i).apply { alpha = 0f; translationY = 16 * d }
        }
        h.visibility = View.VISIBLE
        c.animate().cancel()
        c.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(300).setInterpolator(easeOut).withLayer().start()
        stagger(c, d)
    }

    /** Children come in one after the other (a later step puts the tiles / notifications in here). */
    private fun stagger(c: ViewGroup, d: Float) {
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            v.animate().cancel()
            v.animate().alpha(1f).translationY(0f).setStartDelay(70L + 45L * i).setDuration(260).setInterpolator(easeOut).start()
        }
    }

    private fun close() {
        val h = host ?: return
        val c = card ?: return
        if (h.visibility != View.VISIBLE) return
        val d = c.resources.displayMetrics.density
        c.animate().cancel()
        for (i in 0 until c.childCount) c.getChildAt(i).animate().cancel()
        c.animate().alpha(0f).scaleX(0.7f).scaleY(0.7f).translationY(-8 * d)
            .setDuration(200).setInterpolator(easeIn).withLayer()
            .withEndAction { if (!shown) h.visibility = View.GONE }.start()
    }

    private fun remove() {
        host?.let { it.animate().cancel(); (it.parent as? ViewGroup)?.removeView(it) }
        spy?.let { (it.parent as? ViewGroup)?.removeView(it) }
        host = null
        card = null
        title = null
        spy = null
    }

    private fun build(ctx: Context): FrameLayout {
        val d = ctx.resources.displayMetrics.density
        val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val topDp = try { Settings.System.getInt(ctx.contentResolver, "thunder_panel_top_dp", 72) } catch (_: Throwable) { 72 }.coerceIn(24, 200)
        margin = (12 * d).toInt()

        val root = FrameLayout(ctx)
        root.isClickable = false // touches fall through to the stock shade
        root.isFocusable = false
        root.visibility = View.GONE

        val c = FrameLayout(ctx)
        c.isClickable = false
        c.background = GradientDrawable().apply {
            cornerRadius = 32 * d
            // fully opaque: nothing of the stock shade shows through (frosted blur comes in a later step)
            setColor(if (night) Color.rgb(0x14, 0x15, 0x1A) else Color.rgb(0xF4, 0xF5, 0xF8))
            setStroke(maxOf(1, d.toInt()), if (night) Color.argb(0x33, 255, 255, 255) else Color.argb(0x22, 0, 0, 0))
        }
        val t = TextView(ctx).apply {
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (night) Color.rgb(0xF6, 0xF7, 0xFB) else Color.rgb(0x0E, 0x10, 0x16))
        }
        title = t
        c.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(c, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(margin, (topDp * d).toInt(), margin, (24 * d).toInt())
        })
        card = c
        return root
    }
}
