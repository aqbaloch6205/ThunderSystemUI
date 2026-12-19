package com.thunder.systemui.hook

import android.content.Context
import android.content.res.Configuration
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
import android.widget.FrameLayout
import android.widget.TextView
import com.thunder.systemui.StatusKeys

/**
 * Thunder panel, step 1 (empty panel): the panel lives INSIDE the stock shade window. Gestures, finger following, lock screen, back and closing stay
 * stock; we only put a frosted view on top of the stock content while the stock shade is open. Runs inside SystemUI (SysUiBridge).
 *  - [shade] ("pshade"): NotificationShadeWindowControllerImpl.apply tells us the window root view and whether the shade or QS is
 *    expanded. Expanded: the host is added as the last child of the window and fades in. Closed: it fades out.
 *  - [touch] ("ptouch") and [overlay] ("panel"): only remember which side the shade was pulled from (left half = Notification Center,
 *    right half = QS panel). They never take a touch and never stop the ROM (always false).
 * The host does not take touches (not clickable), so every touch falls through to the stock shade below it.
 * While the panel is shown the stock children of the window are set to alpha 0 (touches still reach them), so only the panel is seen.
 * On the lock screen the smali hook passes expanded = false, so the stock shade is used there.
 * Switch: Settings.System thunder_panel_enabled (0 = stock, the host is removed).
 */
internal object ThunderPanel {
    private val main = Handler(Looper.getMainLooper())

    private var host: FrameLayout? = null
    private var title: TextView? = null
    private var shown = false
    private val hidden = LinkedHashMap<View, Float>() // stock child -> its own alpha, restored when the panel closes

    private var leftHalf = false
    private var overlaySideAt = 0L
    private var overlayLeft = false

    private fun enabled(ctx: Context): Boolean =
        try { Settings.System.getInt(ctx.contentResolver, StatusKeys.PANEL, 0) != 0 } catch (_: Throwable) { false }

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

    /** [window] is the shade window's root view, [expanded] = the shade or QS is (being) pulled open. */
    fun shade(window: View, expanded: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) apply(window, expanded) else main.post { apply(window, expanded) }
    }

    private fun apply(window: View, expanded: Boolean) {
        try {
            val g = window as? ViewGroup ?: return
            if (!enabled(g.context)) {
                if (host != null) remove()
                showStock()
                shown = false
                return
            }
            val h = host
            if (expanded == shown && (!expanded || (h != null && h.parent === g))) return
            shown = expanded
            if (expanded) open(g) else close()
        } catch (t: Throwable) {
            android.util.Log.w("ThunderPanel", "shade failed", t)
        }
    }

    private fun side(): Boolean = if (System.currentTimeMillis() - overlaySideAt < 1500) overlayLeft else leftHalf

    private fun open(g: ViewGroup) {
        val ctx = g.context
        var h = host
        if (h == null) h = build(ctx).also { host = it }
        if (h.parent !== g) {
            (h.parent as? ViewGroup)?.removeView(h)
            g.addView(h, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else h.bringToFront()
        title?.text = if (side()) "Notification Center" else "QS panel"
        hideStock(g, h)
        h.animate().cancel()
        h.visibility = View.VISIBLE
        h.animate().alpha(1f).setDuration(160).start()
    }

    /** Stock children get alpha 0 (not GONE: the stock shade keeps its layout and still gets the touches). */
    private fun hideStock(g: ViewGroup, keep: View) {
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i)
            if (c === keep) continue
            if (!hidden.containsKey(c)) hidden[c] = c.alpha
            c.alpha = 0f
        }
    }

    private fun showStock() {
        for ((v, a) in hidden) v.alpha = a
        hidden.clear()
    }

    private fun close() {
        showStock()
        val h = host ?: return
        h.animate().cancel()
        h.animate().alpha(0f).setDuration(150).withEndAction { if (!shown) h.visibility = View.GONE }.start()
    }

    private fun remove() {
        val h = host ?: return
        h.animate().cancel()
        (h.parent as? ViewGroup)?.removeView(h)
        showStock()
        host = null
        title = null
    }

    private fun build(ctx: Context): FrameLayout {
        val d = ctx.resources.displayMetrics.density
        val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val sbId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val sb = if (sbId > 0) ctx.resources.getDimensionPixelSize(sbId) else (28 * d).toInt()

        val root = FrameLayout(ctx)
        root.isClickable = false // touches fall through to the stock shade
        root.isFocusable = false
        root.alpha = 0f
        root.visibility = View.GONE

        val card = FrameLayout(ctx)
        card.isClickable = false
        card.background = GradientDrawable().apply {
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
        card.addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val m = (12 * d).toInt()
        root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(m, sb + (8 * d).toInt(), m, (24 * d).toInt())
        })
        return root
    }
}
