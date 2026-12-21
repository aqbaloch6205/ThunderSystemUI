package com.thunder.systemui.hook

import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.PowerManager
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import com.thunder.systemui.BatteryArt
import com.thunder.systemui.BatteryCustom
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v75b: the Thunder shade as a SKIN on the stock shade.
 *
 * The STOCK shade does everything: gestures, gates, fling, window, lock screen, blur, heads-up, scrim. Smali only tells us how far it is open:
 *  - `NotificationPanelViewController.setExpandedHeightInternal` -> smali `ThunderSkin.hook(controller, height)` -> bridge op `skinUpdate`
 *    (panel view, expanded height, bar state, max panel distance) -> [update]. It adds ONE child ([SkinView], tag "thunder_skin") to the stock
 *    `NotificationPanelView` and gives it the stock expansion 0..1 = expandedHeight / max panel distance (the height where the stock shade is
 *    fully open, it depends on the content, so the skin reaches the bottom exactly when stock does).
 *  - `NotificationPanelView.drawChild`: while the skin is on, stock children of the panel are not drawn.
 * While the skin is on, the stock notification list / QS frame (found by class and id anywhere in the window) also get `transitionAlpha = 0`
 * (a separate channel the stock code never touches), and the panel is invalidated when the state flips, so no stale display list keeps them visible.
 * The skin is on when: setting `thunder_skin` != 0 (default 1), the bar state is not KEYGUARD (1) and the shade is more than 2 % open
 * (heads-up and the lock screen stay stock). Any failure = skin off = stock look. Log tag: ThunderSkin.
 *
 * Settings.System: `thunder_skin` (0 / 1, default 1) is the "Thunder shade" switch. `thunder_shade_single` (0 / 1, default 1): 1 = one panel
 * (quick settings on top, notifications below), 0 = split: a pull from the LEFT half opens notifications only, a pull from the RIGHT half opens quick settings only. Both are read live.
 *
 * v75n: the quick tiles and the brightness pill are REAL (see [Live]: Wi-Fi, Bluetooth, mobile data, torch, auto-rotate, airplane, DND, battery saver;
 * tap = toggle, long press = the matching Settings page), a status row (clock, carrier, airplane / DND / Bluetooth / torch, signal, Wi-Fi, battery, drawn
 * with the styles picked on the Thunder page) sits on top, and in the split shade the quick settings side fills the whole screen.
 * Still a look only: the notification card (skeleton rows).
 */
object ThunderSkin {
    private const val TAG = "ThunderSkin"
    const val KEY = "thunder_skin"
    const val KEY_SINGLE = "thunder_shade_single"
    private const val MIN_OPEN = 0.02f
    private const val BUILD = "v75o"
    // v75f: a muted interactive stock view (notification list, QS frame) is also pushed far off screen: touch hit-testing uses the transformed
    // bounds, so no touch can ever reach it, whoever dispatches it and in whatever Z order. Layout and visibility stay stock.
    private const val SHOVE_X = 100000f
    private val shoved = ArrayList<Pair<WeakReference<View>, Float>>()

    private var skin: SkinView? = null
    private var enabledCache = true
    private var singleCache = true
    private var observing = false
    private var creating = false
    private var lastOn = false
    private val muted = ArrayList<WeakReference<View>>()
    private val handler = Handler(Looper.getMainLooper())

    /** Called on every stock expansion step. Returns true = the skin is on (the smali then hides the stock children). */
    fun update(panel: View, expandedHeight: Float, barState: Int, maxDistance: Int, mode: Int, downX: Float): Boolean {
        val ctx = panel.context
        if (!observing) observe(ctx)
        val group = panel as? ViewGroup ?: return false
        if (!enabledCache) {
            skin?.visibility = View.GONE
            if (lastOn) applyOn(group, false)
            return false
        }
        val s = skin
        if (s == null || s.parent !== group) {
            if (lastOn) applyOn(group, false)
            if (!creating) {
                creating = true
                // never add a view while the stock panel is in a layout pass
                group.post {
                    try {
                        skin?.let { (it.parent as? ViewGroup)?.removeView(it) }
                        val v = SkinView(group.context, singleCache)
                        group.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        skin = v
                        Log.i(TAG, "skin $BUILD added to ${group.javaClass.simpleName} ${group.width}x${group.height} single=$singleCache z=${v.translationZ} childIndex=${group.indexOfChild(v)}/${group.childCount}")
                    } catch (t: Throwable) {
                        Log.e(TAG, "skin add failed", t)
                    }
                    creating = false
                }
            }
            return false
        }
        // v75b: the stock shade is fully open at maxDistance (content dependent), not at the view height
        val full = if (maxDistance > 0) maxDistance.toFloat() else group.height.toFloat()
        val f = if (full > 0f) (expandedHeight / full).coerceIn(0f, 1f) else 0f
        lastBar = barState
        panelF = f
        if (barState == 0) { dragF = 0f; qsF = 0f }
        // v75j/m: on the lock screen (KEYGUARD) the stock panel is always "fully open", so the pull is measured by the lock screen drag
        // or by the stock quick settings expansion (status bar pull), whichever is further
        val ff = if (barState == 1) maxOf(dragF, qsF) else f
        return present(group, s, ff, mode, downX)
    }

    private var lastBar = 0
    private var dragF = 0f
    private var qsF = 0f
    private var panelF = 0f
    private var lastDownX = 0f

    /** The skin on / off + expansion for one step. Shared by the stock panel steps ([update]) and the lock screen drag ([drag]). */
    private fun present(group: ViewGroup, s: SkinView, ff: Float, mode: Int, downX: Float): Boolean {
        val on = ff > MIN_OPEN
        if (!on) {
            if (s.visibility != View.INVISIBLE) s.visibility = View.INVISIBLE
            if (lastOn) applyOn(group, false)
            return false
        }
        if (s.visibility != View.VISIBLE) s.visibility = View.VISIBLE
        if (group.getChildAt(group.childCount - 1) !== s) s.bringToFront()
        if (lastOn) reshove()
        if (!lastOn) {
            // split shade: the side the pull came from decides (left = notifications only, right = quick settings only);
            // an open by command (launcher swipe, tap) says it itself: mode 0 = notifications, 1 = quick settings
            val side = if (mode >= 0) mode else if (downX > group.resources.displayMetrics.widthPixels / 2f) 1 else 0
            Log.i(TAG, "open $BUILD side=$side mode=$mode downX=$downX single=$singleCache bar=$lastBar")
            s.setSide(side)
            applyOn(group, true)
        }
        s.setExpansion(ff)
        return true
    }

    /**
     * v75j: called by smali `LockscreenShadeTransitionController.setDragDownAmount` with fractionToShade (0..1) while the lock screen is pulled down.
     * The stock panel height does not move on the lock screen, so [update] alone never saw this pull and the lock screen showed the stock shade.
     * Only acts while the bar state is KEYGUARD; in SHADE_LOCKED [update] drives the skin as everywhere else. Returns true = skin on.
     */
    fun drag(f: Float, state: Int): Boolean {
        val wasOn = lastOn
        dragF = f
        lastBar = state // v75k: the lock screen controller knows the real bar state, update() is not called again once the stock panel is already full
        if (!enabledCache) return false
        val s = skin ?: return false
        val group = s.parent as? ViewGroup ?: return false
        // v75k: after the pull is done the stock code resets the drag to 0 while the state is already SHADE_LOCKED: the skin must stay on then
        // (the old build turned it off here and the stock quick settings stayed open). update() turns it off when the shade really closes.
        if (state != 1) {
            if (f <= MIN_OPEN && wasOn) Log.d(TAG, "drag reset kept skin on, state=$state")
            return lastOn
        }
        val r = present(group, s, maxOf(f, qsF), -1, lastDownX)
        if (wasOn && !r) Log.d(TAG, "drag off: keyguard pull ended, f=$f state=$state")
        return r
    }

    /**
     * v75l: called by smali `StatusBarStateControllerImpl.setState` with the NEW bar state, whatever opened the shade (a pull from the status bar,
     * a drag of the notifications, a tap). The lock screen pull can reach SHADE_LOCKED without the panel height or the drag amount telling the
     * skin, and then the stock quick settings stayed open. So: SHADE_LOCKED = skin on (if it is not already), KEYGUARD = skin off, unless a drag
     * is still running. SHADE (home) is left to [update]. Returns true = skin on.
     */
    fun state(state: Int): Boolean {
        val before = lastBar
        lastBar = state
        if (!enabledCache) return false
        val s = skin ?: return lastOn
        val group = s.parent as? ViewGroup ?: return lastOn
        Log.d(TAG, "state $before -> $state skinOn=$lastOn dragF=$dragF")
        return when (state) {
            2 -> if (lastOn) true else present(group, s, 1f, -1, lastDownX)
            1 -> if (dragF > MIN_OPEN || qsF > MIN_OPEN) lastOn else present(group, s, 0f, -1, lastDownX)
            else -> lastOn
        }
    }

    /**
     * v75m: called by smali `QuickSettingsControllerImpl.updateExpansion` with the stock quick settings expansion (0..1), the bar state and the
     * expanded flag. A status bar pull on the lock screen opens the stock QS through this path only (the log showed no drag and no state change),
     * so this is what turns the skin on there. Home (bar state SHADE) stays with [update]. Returns true = skin on.
     */
    fun qs(frac: Float, bar: Int, expanded: Boolean): Boolean {
        val before = qsF
        qsF = if (expanded) maxOf(frac, 0.1f) else frac
        lastBar = bar
        if (!enabledCache) return false
        val s = skin ?: return lastOn
        val group = s.parent as? ViewGroup ?: return lastOn
        if (bar == 0) { qsF = 0f; return lastOn }
        if ((before <= MIN_OPEN) != (qsF <= MIN_OPEN)) Log.d(TAG, "qs bar=$bar frac=$frac expanded=$expanded qsF=$qsF skinOn=$lastOn")
        val ff = maxOf(qsF, dragF, if (bar == 2) panelF else 0f)
        return present(group, s, ff, -1, lastDownX)
    }

    private var gated = false
    private var rootOwns = false
    private var disallowIntercept = false

    /**
     * v75h/i: called by smali `NotificationShadeWindowView.dispatchTouchEvent` right where the window would hand a touch to its children
     * (`super.dispatchTouchEvent`). If the skin is on when a gesture goes DOWN, the gesture is dispatched like ViewGroup would do it, but
     * with ONE child only, the stock panel (whose first child by Z is the skin). Every other child of the window (the stock notification
     * list sits directly in the window, above the panel) never sees the gesture. The window's own intercept / touch handler still runs
     * exactly as in stock (this ROM drives the shade gesture from there: swipe up to close, drag, fling).
     * Returns -1 = not ours, carry on as stock; 0 / 1 = the dispatch result.
     */
    fun route(root: View, e: MotionEvent): Int {
        val s = skin
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_DOWN) lastDownX = e.rawX
        if (a == MotionEvent.ACTION_DOWN) {
            gated = lastOn && s != null && s.visibility == View.VISIBLE && s.isAttachedToWindow
            rootOwns = false
            disallowIntercept = false
        }
        if (!gated || s == null) return -1
        val rv = root as? ViewGroup ?: return -1
        val panel = s.parent as? ViewGroup ?: return -1
        val handled: Boolean
        if (rootOwns) {
            handled = rv.onTouchEvent(e)
        } else {
            val intercept = if (a == MotionEvent.ACTION_DOWN || !disallowIntercept) rv.onInterceptTouchEvent(e) else false
            if (intercept) {
                rootOwns = true
                if (a == MotionEvent.ACTION_DOWN) {
                    handled = rv.onTouchEvent(e)
                } else {
                    sendToPanel(rv, panel, e, true) // the panel loses the gesture (CANCEL), the window owns it from the next event on
                    handled = true
                }
            } else {
                var h = sendToPanel(rv, panel, e, false)
                if (a == MotionEvent.ACTION_DOWN && !h) { rootOwns = true; h = rv.onTouchEvent(e) }
                handled = h
            }
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { gated = false; rootOwns = false }
        return if (handled) 1 else 0
    }

    private fun sendToPanel(root: View, panel: ViewGroup, e: MotionEvent, cancel: Boolean): Boolean {
        val r = IntArray(2); val q = IntArray(2)
        root.getLocationOnScreen(r); panel.getLocationOnScreen(q)
        val copy = MotionEvent.obtain(e)
        if (cancel) copy.action = MotionEvent.ACTION_CANCEL
        copy.offsetLocation((r[0] - q[0]).toFloat(), (r[1] - q[1]).toFloat())
        return try { panel.dispatchTouchEvent(copy) } finally { copy.recycle() }
    }

    /** The skin turns on / off: hide or bring back the stock views, and redraw the panel so no old display list stays. */
    private fun applyOn(group: ViewGroup, on: Boolean) {
        lastOn = on
        Log.d(TAG, "skin on=$on")
        try {
            if (on) muteStock(group) else unmuteStock()
        } catch (t: Throwable) {
            Log.w(TAG, "stock views toggle failed", t)
        }
        group.invalidate()
    }

    private fun muteStock(group: ViewGroup) {
        unmuteStock()
        val s = skin
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c !== s) mute(c)
        }
        (group.rootView as? ViewGroup)?.let { findStock(it, 0) }
    }

    private fun mute(v: View) {
        if (v.transitionAlpha != 0f) {
            v.transitionAlpha = 0f
            muted.add(WeakReference(v))
            if (isInteractiveStock(v)) {
                shoved.add(Pair(WeakReference(v), v.translationX))
                v.translationX = SHOVE_X
                // where does it sit? (is it inside the panel the skin lives in, or above it in the window?)
                val chain = StringBuilder()
                var p: android.view.ViewParent? = v.parent
                var n = 0
                while (p is View && n < 6) { chain.append(" <- ").append(p.javaClass.simpleName).append("#").append((p.parent as? ViewGroup)?.indexOfChild(p) ?: -1); p = p.parent; n++ }
                Log.i(TAG, "shoved ${v.javaClass.simpleName} z=${v.z} x=${v.left}..${v.right} y=${v.top}..${v.bottom} parents:$chain")
            }
            Log.d(TAG, "muted ${v.javaClass.simpleName} id=${try { if ((v.id ushr 24) != 0) v.resources.getResourceEntryName(v.id) else v.id } catch (_: Throwable) { v.id }}")
        }
    }

    private fun unmuteStock() {
        for (r in muted) r.get()?.transitionAlpha = 1f
        muted.clear()
        for ((r, x) in shoved) r.get()?.translationX = x
        shoved.clear()
    }

    /** Stock stuff that takes touches: the notification list and the QS frame. */
    private fun isInteractiveStock(v: View): Boolean {
        if (v.javaClass.name.endsWith("NotificationStackScrollLayout")) return true
        if (v.id == View.NO_ID || (v.id ushr 24) == 0) return false
        return try { v.resources.getResourceEntryName(v.id) == "qs_frame" } catch (_: Throwable) { false }
    }

    /** Stock code may reset the translation while the skin is on: put it back. */
    private fun reshove() {
        for ((r, _) in shoved) { val v = r.get(); if (v != null && v.translationX != SHOVE_X) v.translationX = SHOVE_X }
    }

    /** The stock notification list and the QS frame, wherever they sit in the window. */
    private fun findStock(g: ViewGroup, depth: Int) {
        if (depth > 8) return
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i)
            if (c === skin) continue
            if (isStockContent(c)) mute(c) else if (c is ViewGroup) findStock(c, depth + 1)
        }
    }

    private fun isStockContent(v: View): Boolean {
        if (v.javaClass.name.endsWith("NotificationStackScrollLayout")) return true
        // only real resource ids (package byte != 0): generated ids make the resource lookup log "Invalid resource ID"
        if (v.id == View.NO_ID || (v.id ushr 24) == 0) return false
        return try {
            when (v.resources.getResourceEntryName(v.id)) {
                // scrim_notifications is the faint rounded stock panel behind the notifications
                "notification_stack_scroller", "qs_frame", "scrim_notifications" -> true
                else -> false
            }
        } catch (_: Throwable) { false }
    }

    private fun observe(ctx: Context) {
        observing = true
        fun read() {
            enabledCache = try { Settings.System.getInt(ctx.contentResolver, KEY, 1) != 0 } catch (_: Throwable) { true }
            val single = try { Settings.System.getInt(ctx.contentResolver, KEY_SINGLE, 1) != 0 } catch (_: Throwable) { true }
            if (single != singleCache) {
                singleCache = single
                // the layout is built once per skin: drop it, the next stock step builds a fresh one
                handler.post {
                    skin?.let { v -> (v.parent as? ViewGroup)?.let { g -> if (lastOn) applyOn(g, false); g.removeView(v) } }
                    skin = null
                }
            }
        }
        read()
        try {
            val obs = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) { read() }
            }
            ctx.contentResolver.registerContentObserver(Settings.System.getUriFor(KEY), false, obs)
            ctx.contentResolver.registerContentObserver(Settings.System.getUriFor(KEY_SINGLE), false, obs)
        } catch (t: Throwable) {
            Log.w(TAG, "observer failed", t)
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // look
    // ------------------------------------------------------------------------------------------------------------------------------

    /** Frosted dark glass in every theme (never a white sheet): a light tint over the stock window blur. */
    private class Pal {
        val night = true
        val sheet = 0x7312161F                 // smoky tint, the stock blur shows through
        val glass = 0x2EFFFFFF
        val glassOn = 0xFF2F6BFF.toInt()
        val strokeA = 0x66FFFFFF
        val strokeB = 0x0DFFFFFF
        val text = 0xFFF4F6FA.toInt()
        val sub = 0xB3F4F6FA.toInt()
        val bar = 0x26FFFFFF
    }

    /** A rounded glass surface: translucent fill + a 1 dp edge light that fades from the top left to the bottom right. */
    private class GlassBox(val pal: Pal, val dens: Float, val radiusDp: Float) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dens }
        private val rect = RectF()
        private val rad = radiusDp * dens
        var color = pal.glass
        fun layout(l: Float, t: Float, r: Float, b: Float) {
            rect.set(l + dens / 2, t + dens / 2, r - dens / 2, b - dens / 2)
            edge.shader = LinearGradient(l, t, r, b, pal.strokeA, pal.strokeB, Shader.TileMode.CLAMP)
        }
        fun draw(c: Canvas) {
            fill.color = color
            val r = minOf(rad, rect.width() / 2f, rect.height() / 2f)
            c.drawRoundRect(rect, r, r, fill)
            c.drawRoundRect(rect, r, r, edge)
        }
    }

    /** Line icons on a 24 unit grid, drawn with a stroke paint. */
    private object Glyph {
        const val WIFI = 0; const val BT = 1; const val DATA = 2; const val TORCH = 3; const val ROTATE = 4
        const val PLANE = 5; const val MOON = 6; const val SAVER = 7; const val SUN = 8; const val GEAR = 9; const val PENCIL = 10
        private val path = Path()
        private val tmp = Path()
        private val oval = RectF()

        fun draw(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, p: Paint) {
            val s = size / 24f
            c.save()
            c.translate(cx - size / 2f, cy - size / 2f)
            c.scale(s, s)
            val old = p.strokeWidth
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.9f
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            when (id) {
                WIFI -> {
                    for (r in floatArrayOf(4.2f, 8.2f, 12.2f)) { oval.set(12f - r, 18f - r, 12f + r, 18f + r); c.drawArc(oval, 227f, 86f, false, p) }
                    p.style = Paint.Style.FILL; c.drawCircle(12f, 18.2f, 1.5f, p)
                }
                BT -> { path.reset(); path.moveTo(7f, 8f); path.lineTo(17f, 16f); path.lineTo(12f, 20.5f); path.lineTo(12f, 3.5f); path.lineTo(17f, 8f); path.lineTo(7f, 16f); c.drawPath(path, p) }
                DATA -> {
                    c.drawLine(8f, 19f, 8f, 6f, p); c.drawLine(4.6f, 9.4f, 8f, 6f, p); c.drawLine(11.4f, 9.4f, 8f, 6f, p)
                    c.drawLine(16f, 5f, 16f, 18f, p); c.drawLine(12.6f, 14.6f, 16f, 18f, p); c.drawLine(19.4f, 14.6f, 16f, 18f, p)
                }
                TORCH -> { path.reset(); path.moveTo(13.5f, 2.8f); path.lineTo(6.2f, 13.4f); path.lineTo(11.6f, 13.4f); path.lineTo(10.5f, 21.2f); path.lineTo(17.8f, 10.6f); path.lineTo(12.4f, 10.6f); path.close(); c.drawPath(path, p) }
                ROTATE -> {
                    oval.set(5f, 5f, 19f, 19f); c.drawArc(oval, -50f, 260f, false, p)
                    c.drawLine(5.9f, 8.5f, 5.8f, 4.1f, p); c.drawLine(5.9f, 8.5f, 10.3f, 9.3f, p)
                }
                PLANE -> {
                    path.reset(); path.moveTo(12f, 2.8f); path.cubicTo(13f, 2.8f, 13.7f, 3.6f, 13.7f, 4.7f); path.lineTo(13.7f, 9f); path.lineTo(21f, 13.4f)
                    path.lineTo(21f, 15.4f); path.lineTo(13.7f, 13.3f); path.lineTo(13.7f, 18f); path.lineTo(16f, 19.8f); path.lineTo(16f, 21.2f); path.lineTo(12f, 20.2f)
                    path.lineTo(8f, 21.2f); path.lineTo(8f, 19.8f); path.lineTo(10.3f, 18f); path.lineTo(10.3f, 13.3f); path.lineTo(3f, 15.4f); path.lineTo(3f, 13.4f)
                    path.lineTo(10.3f, 9f); path.lineTo(10.3f, 4.7f); path.cubicTo(10.3f, 3.6f, 11f, 2.8f, 12f, 2.8f); path.close(); c.drawPath(path, p)
                }
                MOON -> {
                    path.reset(); path.addCircle(11f, 12.5f, 8f, Path.Direction.CW)
                    tmp.reset(); tmp.addCircle(15.6f, 9.2f, 7f, Path.Direction.CW)
                    path.op(tmp, Path.Op.DIFFERENCE); c.drawPath(path, p)
                }
                SAVER -> {
                    oval.set(7f, 5f, 17f, 21f); c.drawRoundRect(oval, 2.4f, 2.4f, p); c.drawLine(10f, 3f, 14f, 3f, p)
                    c.drawLine(12f, 10.2f, 12f, 16.2f, p); c.drawLine(9f, 13.2f, 15f, 13.2f, p)
                }
                SUN -> {
                    c.drawCircle(12f, 12f, 4f, p)
                    for (i in 0 until 8) {
                        val a = Math.toRadians(i * 45.0)
                        val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
                        c.drawLine(12f + ca * 7.2f, 12f + sa * 7.2f, 12f + ca * 9.6f, 12f + sa * 9.6f, p)
                    }
                }
                GEAR -> {
                    c.drawCircle(12f, 12f, 6.3f, p); c.drawCircle(12f, 12f, 2.5f, p)
                    for (i in 0 until 8) {
                        val a = Math.toRadians(i * 45.0)
                        val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
                        c.drawLine(12f + ca * 6.3f, 12f + sa * 6.3f, 12f + ca * 9.2f, 12f + sa * 9.2f, p)
                    }
                }
                PENCIL -> {
                    path.reset(); path.moveTo(5f, 19.2f); path.lineTo(5.7f, 15.3f); path.lineTo(15.6f, 5.4f); path.lineTo(18.6f, 8.4f); path.lineTo(8.7f, 18.3f); path.close()
                    c.drawPath(path, p); c.drawLine(13.4f, 7.6f, 16.4f, 10.6f, p)
                }
            }
            p.strokeWidth = old
            c.restore()
        }
    }

    /**
     * v75n: the live state behind the status row and the quick tiles, and the actions of the tiles. Runs inside SystemUI, so the calls use SystemUI's
     * own permissions. Receivers / observers are registered while a skin is attached and removed when it goes; the values are also re-read once a
     * second while the skin is shown. Calls that are hidden / system API go through reflection, so a missing method is a no-op, never a crash.
     */
    private object Live {
        const val WIFI = 0; const val BT = 1; const val DATA = 2; const val TORCH = 3; const val ROTATE = 4
        const val PLANE = 5; const val DND = 6; const val SAVER = 7

        var wifiOn = false; var wifiConnected = false; var wifiLevel = 0
        var mobileLevel = 0; var inService = true; var carrier = ""
        var btOn = false; var dnd = false; var plane = false; var saver = false
        var torch = false; var rotate = true; var data = false
        var battery = 100; var charging = false; var fast = false

        private var shown = false
        private var live = false
        private var ctx: Context? = null
        private var torchId: String? = null
        private val listeners = ArrayList<Runnable>()
        private val handler = Handler(Looper.getMainLooper())
        private var lastBright = 0L

        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { refresh(); fire() }
        }
        private val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { refresh(); fire() }
        }
        private val torchCb = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchId) { torch = enabled; fire() }
            }
        }
        private val tick = object : Runnable {
            override fun run() {
                if (shown) { refresh(); fire() }
                if (live) handler.postDelayed(this, 1000)
            }
        }

        fun isOn(i: Int): Boolean = when (i) {
            WIFI -> wifiOn; BT -> btOn; DATA -> data && !plane; TORCH -> torch; ROTATE -> rotate
            PLANE -> plane; DND -> dnd; SAVER -> saver; else -> false
        }

        fun add(c: Context, r: Runnable) {
            if (!listeners.contains(r)) listeners.add(r)
            if (live) return
            val app = c.applicationContext ?: c
            ctx = app
            live = true
            try {
                val f = IntentFilter()
                for (a in arrayOf(
                    WifiManager.WIFI_STATE_CHANGED_ACTION, WifiManager.NETWORK_STATE_CHANGED_ACTION, WifiManager.RSSI_CHANGED_ACTION,
                    "android.bluetooth.adapter.action.STATE_CHANGED", Intent.ACTION_AIRPLANE_MODE_CHANGED,
                    NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED, PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                    Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_TIME_TICK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                    "android.intent.action.SIM_STATE_CHANGED", "android.intent.action.SERVICE_STATE"
                )) f.addAction(a)
                app.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
            } catch (t: Throwable) { Log.w(TAG, "live receiver failed", t) }
            try {
                val cr = app.contentResolver
                cr.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer)
                cr.registerContentObserver(Settings.Global.getUriFor("mobile_data"), true, observer)
                cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, observer)
            } catch (t: Throwable) { Log.w(TAG, "live observer failed", t) }
            try {
                val cam = app.getSystemService(CameraManager::class.java)
                torchId = cam.cameraIdList.firstOrNull { id ->
                    val ch = cam.getCameraCharacteristics(id)
                    ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
                cam.registerTorchCallback(torchCb, handler)
            } catch (t: Throwable) { Log.w(TAG, "torch callback failed", t) }
            refresh()
            handler.postDelayed(tick, 1000)
        }

        fun remove(r: Runnable) {
            listeners.remove(r)
            if (listeners.isNotEmpty() || !live) return
            live = false
            handler.removeCallbacks(tick)
            val app = ctx ?: return
            try { app.unregisterReceiver(receiver) } catch (_: Throwable) {}
            try { app.contentResolver.unregisterContentObserver(observer) } catch (_: Throwable) {}
            try { app.getSystemService(CameraManager::class.java).unregisterTorchCallback(torchCb) } catch (_: Throwable) {}
        }

        fun setShown(b: Boolean) {
            if (shown == b) return
            shown = b
            if (b) { refresh(); fire() }
        }

        private fun fire() { for (r in ArrayList(listeners)) r.run() }

        private fun dataTelephony(c: Context): TelephonyManager? {
            val tm = c.getSystemService(TelephonyManager::class.java) ?: return null
            val sub = SubscriptionManager.getDefaultDataSubscriptionId()
            return if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) tm.createForSubscriptionId(sub) else tm
        }

        fun refresh() {
            val c = ctx ?: return
            try {
                plane = Settings.Global.getInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
                rotate = Settings.System.getInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) != 0
            } catch (_: Throwable) {}
            try {
                val wm = c.getSystemService(WifiManager::class.java)
                wifiOn = wm?.isWifiEnabled == true
                val cm = c.getSystemService(ConnectivityManager::class.java)
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                wifiConnected = wifiOn && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                if (wifiConnected && wm != null) {
                    wifiLevel = wm.calculateSignalLevel(wm.connectionInfo.rssi).coerceIn(0, 4)
                }
            } catch (_: Throwable) {}
            try {
                val tm = dataTelephony(c)
                if (tm != null) {
                    inService = tm.serviceState?.state == ServiceState.STATE_IN_SERVICE
                    mobileLevel = if (inService) (tm.signalStrength?.level ?: 0).coerceIn(0, 4) else 0
                    carrier = tm.networkOperatorName ?: ""
                    data = tm.isDataEnabled
                }
            } catch (_: Throwable) {}
            try { btOn = c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true } catch (_: Throwable) {}
            try {
                val f = c.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
                dnd = f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            } catch (_: Throwable) {}
            try { saver = c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true } catch (_: Throwable) {}
            try {
                val i = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (i != null) {
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    battery = i.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
                    val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING || (st == BatteryManager.BATTERY_STATUS_FULL && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                    val ua = i.getIntExtra("max_charging_current", 0)
                    val uv = i.getIntExtra("max_charging_voltage", 0).let { if (it > 0) it else 5_000_000 }
                    fast = charging && ua / 1000L * (uv / 1000L) >= 15_000_000L
                }
            } catch (_: Throwable) {}
        }

        /** Calls a method by name and argument count (system / hidden API). Returns false when it does not exist or throws. */
        private fun call(o: Any?, name: String, vararg a: Any): Boolean {
            if (o == null) return false
            return try {
                val m = o.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == a.size } ?: return false
                m.invoke(o, *a)
                true
            } catch (t: Throwable) { Log.w(TAG, "$name failed: ${t.cause ?: t}"); false }
        }

        /** Tap on a tile: switch it. The shown state is flipped at once, the receivers correct it if the system says otherwise. */
        fun toggle(i: Int) {
            val c = ctx ?: return
            try {
                when (i) {
                    WIFI -> { if (call(c.getSystemService(WifiManager::class.java), "setWifiEnabled", !wifiOn)) wifiOn = !wifiOn }
                    BT -> {
                        val ad = c.getSystemService(BluetoothManager::class.java)?.adapter
                        if (call(ad, if (btOn) "disable" else "enable")) btOn = !btOn
                    }
                    DATA -> { if (call(dataTelephony(c), "setDataEnabled", !data)) data = !data }
                    TORCH -> {
                        val id = torchId
                        if (id != null) { c.getSystemService(CameraManager::class.java).setTorchMode(id, !torch); torch = !torch }
                    }
                    ROTATE -> { Settings.System.putInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (rotate) 0 else 1); rotate = !rotate }
                    PLANE -> setAirplane(c, !plane)
                    DND -> {
                        c.getSystemService(NotificationManager::class.java)?.setInterruptionFilter(
                            if (dnd) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                        dnd = !dnd
                    }
                    SAVER -> {
                        val pm = c.getSystemService(PowerManager::class.java)
                        if (call(pm, "setPowerSaveModeEnabled", !saver)) saver = !saver
                        else { Settings.Global.putInt(c.contentResolver, "low_power", if (saver) 0 else 1); saver = !saver }
                    }
                }
            } catch (t: Throwable) { Log.w(TAG, "toggle $i failed", t) }
            fire()
        }

        private fun setAirplane(c: Context, on: Boolean) {
            val cm = c.getSystemService(ConnectivityManager::class.java)
            if (call(cm, "setAirplaneMode", on)) { plane = on; return }
            Settings.Global.putInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (on) 1 else 0)
            c.sendBroadcast(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", on))
            plane = on
        }

        /** Long press on a tile / the gear: the matching Settings page, and the shade closes. */
        fun open(i: Int) {
            val a = when (i) {
                WIFI -> Settings.ACTION_WIFI_SETTINGS
                BT -> Settings.ACTION_BLUETOOTH_SETTINGS
                DATA -> Settings.ACTION_NETWORK_OPERATOR_SETTINGS
                ROTATE -> Settings.ACTION_DISPLAY_SETTINGS
                PLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                DND -> "android.settings.ZEN_MODE_SETTINGS"
                SAVER -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                else -> return
            }
            openAction(a)
        }

        fun openAction(action: String) {
            val c = ctx ?: return
            try {
                c.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                call(c.getSystemService("statusbar"), "collapsePanels")
            } catch (t: Throwable) { Log.w(TAG, "open $action failed", t) }
        }

        // ---- brightness: the slider is perceptual (gamma), the display wants linear (the same curve the stock slider uses) ----
        private const val R = 0.5f; private const val A = 0.17883277f; private const val B = 0.28466892f; private const val C = 0.55991073f

        fun gammaToLinear(g: Float): Float {
            val x = g.coerceIn(0f, 1f)
            val r = if (x <= R) (x / R) * (x / R) else Math.exp(((x - C) / A).toDouble()).toFloat() + B
            return (r / 12f).coerceIn(0f, 1f)
        }

        fun linearToGamma(l: Float): Float {
            val n = (l.coerceIn(0f, 1f)) * 12f
            return (if (n <= 1f) R * Math.sqrt(n.toDouble()).toFloat() else A * Math.log((n - B).toDouble()).toFloat() + C).coerceIn(0f, 1f)
        }

        /** The brightness now as a slider position 0..1. */
        fun brightness(c: Context): Float = try {
            val v = Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 160)
            linearToGamma(v / 255f)
        } catch (_: Throwable) { 0.5f }

        /** Writes the brightness (slider position 0..1). Moves are limited to one write per 40 ms, [force] (finger up) always writes. */
        fun setBrightness(g: Float, force: Boolean) {
            val c = ctx ?: return
            val now = android.os.SystemClock.uptimeMillis()
            if (!force && now - lastBright < 40) return
            lastBright = now
            val lin = gammaToLinear(g).coerceAtLeast(0.004f)
            try {
                val dm = c.getSystemService("display")
                val m = dm.javaClass.methods.firstOrNull { it.name == "setBrightness" && it.parameterTypes.size == 2 && it.parameterTypes[0] == Int::class.javaPrimitiveType }
                if (m != null) { m.invoke(dm, 0, lin); return }
            } catch (t: Throwable) { Log.w(TAG, "display brightness failed: ${t.cause ?: t}") }
            try { Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, Math.round(lin * 255f).coerceIn(1, 255)) } catch (_: Throwable) {}
        }
    }

    private fun face(medium: Boolean) = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    // ---- the four sections ----

    // ------------------------------------------------------------------------------------------------------------------------------
    // v75o: tiles from the STOCK tile list, our own view
    // ------------------------------------------------------------------------------------------------------------------------------

    /** One tile of the Thunder layout: a stock tile spec ("internet", "bt", "flashlight", "custom(...)" ...) and its size in grid cells (1x1 .. 4x4). */
    private class Cell(val spec: String, var w: Int = 1, var h: Int = 1)

    /** What a tile shows right now. state: 0 unavailable, 1 off, 2 on (the stock Tile.STATE_*). Either [icon] (stock drawable) or [glyph] (our own line icon, built-in tiles). */
    private class TS(val label: String, val sub: String, val state: Int, val icon: Drawable?, val glyph: Int)

    private fun fld(o: Any?, name: String): Any? = if (o == null) null else try { o.javaClass.getField(name).get(o) } catch (_: Throwable) { null }

    private fun rcall(o: Any?, name: String, vararg a: Any?): Any? {
        if (o == null) return null
        return try {
            val m = o.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == a.size } ?: return null
            m.isAccessible = true
            m.invoke(o, *a)
        } catch (t: Throwable) { Log.w(TAG, "$name failed: ${t.cause ?: t}"); null }
    }

    private fun staticField(ctx: Context, cls: String, name: String): Any? = try {
        Class.forName(cls, true, ctx.classLoader).getField(name).get(null)
    } catch (_: Throwable) { null }

    /**
     * The ROM's own quick settings tiles (QSTile objects of the stock `CurrentTilesInteractorImpl`, captured by the smali into
     * `shade.ThunderSkin.sTiles`). Everything goes through reflection: state, icon, click, long click, and creating the tiles the user has not
     * added to the stock panel (the factory's tile map lists every platform tile). Null / missing = [Src] falls back to the built-in tiles.
     */
    private object StockSrc {
        private val token = Any()
        private var inter: Any? = null
        private val owned = HashMap<String, Any>()
        private val listening = java.util.IdentityHashMap<Any, Boolean>()
        private val iconCache = java.util.IdentityHashMap<Any, Pair<Any?, Drawable?>>()

        fun interactor(c: Context): Any? {
            if (inter == null) inter = staticField(c, "com.android.systemui.shade.ThunderSkin", "sTiles")
            return inter
        }

        fun ok(c: Context): Boolean = interactor(c) != null

        /** The stock panel's tiles, spec -> QSTile, in stock order. */
        fun current(c: Context): LinkedHashMap<String, Any> {
            val out = LinkedHashMap<String, Any>()
            try {
                val i = interactor(c) ?: return out
                val flow = fld(i, "currentTiles") ?: return out
                val list = rcall(flow, "getValue") as? List<*> ?: return out
                for (m in list) {
                    if (m == null) continue
                    val specObj = fld(m, "spec") ?: continue
                    val spec = rcall(specObj, "getSpec") as? String ?: continue
                    val tile = fld(m, "tile") ?: continue
                    out[spec] = tile
                }
            } catch (t: Throwable) { Log.w(TAG, "stock tiles failed", t) }
            return out
        }

        /** Every spec a tile can be made from: the stock list plus the factory's platform tiles. */
        fun all(c: Context): List<String> {
            val out = LinkedHashSet<String>()
            out.addAll(current(c).keys)
            try {
                val i = interactor(c)
                val factory = fld(i, "tileFactory")
                (fld(factory, "mTileMap") as? Map<*, *>)?.keys?.forEach { (it as? String)?.let { s -> out.add(s) } }
            } catch (_: Throwable) {}
            return out.toList()
        }

        /** The tile object of a spec: the stock one, else one we create (and destroy again in [release]). */
        fun tileFor(c: Context, spec: String): Any? {
            val cur = current(c)[spec]
            if (cur != null) return cur
            val own = owned[spec]
            if (own != null) return own
            return try {
                val factory = fld(interactor(c), "tileFactory") ?: return null
                val t = rcall(factory, "createTile", spec) ?: return null
                rcall(t, "setTileSpec", spec)
                owned[spec] = t
                t
            } catch (th: Throwable) { Log.w(TAG, "create tile $spec failed", th); null }
        }

        fun has(c: Context, spec: String): Boolean {
            val t = tileFor(c, spec) ?: return false
            return (rcall(t, "isAvailable") as? Boolean) != false
        }

        fun read(c: Context, spec: String): TS? {
            val tile = tileFor(c, spec) ?: return null
            if ((rcall(tile, "isAvailable") as? Boolean) == false) return null
            val st = rcall(tile, "getState") ?: return null
            val label = (fld(st, "label") as? CharSequence)?.toString()
                ?: (rcall(tile, "getTileLabel") as? CharSequence)?.toString() ?: spec
            val sub = (fld(st, "secondaryLabel") as? CharSequence)?.toString() ?: ""
            val state = fld(st, "state") as? Int ?: 1
            var ic = fld(st, "icon")
            if (ic == null) ic = rcall(fld(st, "iconSupplier"), "get")
            val cached = iconCache[tile]
            val dr: Drawable? = if (cached != null && (cached.first === ic || (ic != null && ic == cached.first))) cached.second else {
                val d = try { (rcall(ic, "getDrawable", c) as? Drawable)?.mutate() } catch (_: Throwable) { null }
                iconCache[tile] = Pair(ic, d)
                d
            }
            return TS(label, sub, state, dr, -1)
        }

        private fun expandable(c: Context, v: View): Any? = try {
            Class.forName("com.android.systemui.animation.Expandable", true, c.classLoader).getMethod("fromView", View::class.java).invoke(null, v)
        } catch (_: Throwable) {
            try {
                val cls = Class.forName("com.android.systemui.animation.Expandable", true, c.classLoader)
                val comp = cls.getField("Companion").get(null)
                comp.javaClass.getMethod("fromView", View::class.java).invoke(comp, v)
            } catch (_: Throwable) { null }
        }

        fun click(c: Context, spec: String, v: View) { rcall(tileFor(c, spec), "click", expandable(c, v)) }
        fun longClick(c: Context, spec: String, v: View) { rcall(tileFor(c, spec), "longClick", expandable(c, v)) }

        /** Our listening token on the tiles shown, so their state stays live while the skin is on. */
        fun listen(c: Context, specs: Collection<String>, on: Boolean) {
            if (!on) {
                for (t in ArrayList(listening.keys)) rcall(t, "setListening", token, false)
                listening.clear()
                return
            }
            for (s in specs) {
                val t = tileFor(c, s) ?: continue
                if (listening.containsKey(t)) continue
                listening[t] = true
                rcall(t, "setListening", token, true)
                rcall(t, "refreshState")
            }
        }

        /** Destroys the tiles we created that are not wanted any more. */
        fun release(keep: Set<String>) {
            for (s in ArrayList(owned.keys)) {
                if (s in keep) continue
                val t = owned.remove(s) ?: continue
                if (listening.remove(t) != null) rcall(t, "setListening", token, false)
                iconCache.remove(t)
                rcall(t, "destroy")
            }
        }
    }

    /** The built-in fallback when the smali hook is not installed: 8 tiles driven by [Live]. */
    private object Builtin {
        val specs = listOf("wifi", "bt", "data", "torch", "rotate", "plane", "dnd", "saver")
        private val names = arrayOf("Wi-Fi", "Bluetooth", "Mobile data", "Torch", "Auto-rotate", "Airplane", "Do not disturb", "Battery saver")
        private val glyphs = intArrayOf(Glyph.WIFI, Glyph.BT, Glyph.DATA, Glyph.TORCH, Glyph.ROTATE, Glyph.PLANE, Glyph.MOON, Glyph.SAVER)
        fun state(spec: String): TS? {
            val i = specs.indexOf(spec)
            if (i < 0) return null
            val on = Live.isOn(i)
            return TS(names[i], if (on) "On" else "Off", if (on) 2 else 1, null, glyphs[i])
        }
        fun click(spec: String) { val i = specs.indexOf(spec); if (i >= 0) Live.toggle(i) }
        fun longClick(spec: String) { val i = specs.indexOf(spec); if (i >= 0) Live.open(i) }
    }

    /** One front for both sources. */
    private object Src {
        fun stock(c: Context) = StockSrc.ok(c)
        fun defaults(c: Context): List<String> = if (stock(c)) StockSrc.current(c).keys.toList() else Builtin.specs
        fun all(c: Context): List<String> = if (stock(c)) StockSrc.all(c) else Builtin.specs
        fun has(c: Context, spec: String): Boolean = if (stock(c)) StockSrc.has(c, spec) else Builtin.specs.contains(spec)
        fun state(c: Context, spec: String): TS? = if (stock(c)) StockSrc.read(c, spec) else Builtin.state(spec)
        fun click(c: Context, spec: String, v: View) { if (stock(c)) StockSrc.click(c, spec, v) else Builtin.click(spec) }
        fun longClick(c: Context, spec: String, v: View) { if (stock(c)) StockSrc.longClick(c, spec, v) else Builtin.longClick(spec) }
        fun listen(c: Context, specs: Collection<String>, on: Boolean) { if (stock(c)) StockSrc.listen(c, specs, on) }
        fun release(c: Context, keep: Set<String>) { if (stock(c)) StockSrc.release(keep) }
    }

    /** `thunder_qs_layout` = "spec|w|h;spec|w|h;..." (order = order on screen), "" = default (the stock list, all 1x1), "none" = nothing. */
    private object Layout {
        const val KEY = "thunder_qs_layout"
        fun load(c: Context): ArrayList<Cell> {
            val out = ArrayList<Cell>()
            val raw = try { Settings.System.getString(c.contentResolver, KEY) } catch (_: Throwable) { null }
            if (raw.isNullOrEmpty()) { for (s in Src.defaults(c)) out.add(Cell(s, 1, 1)); return out }
            if (raw == "none") return out
            for (part in raw.split(';')) {
                val f = part.split('|')
                if (f.size < 3 || f[0].isEmpty()) continue
                out.add(Cell(f[0], (f[1].toIntOrNull() ?: 1).coerceIn(1, 4), (f[2].toIntOrNull() ?: 1).coerceIn(1, 4)))
            }
            return out
        }
        fun save(c: Context, cells: List<Cell>) {
            val s = if (cells.isEmpty()) "none" else cells.joinToString(";") { "${it.spec}|${it.w}|${it.h}" }
            try { Settings.System.putString(c.contentResolver, KEY, s) } catch (t: Throwable) { Log.w(TAG, "layout save failed", t) }
        }
        fun reset(c: Context) { try { Settings.System.putString(c.contentResolver, KEY, "") } catch (_: Throwable) {} }
    }

    /** The system icons of the stock status bar (alarm, VPN, hotspot, location, ringer, ...), read from the stock icon list (smali: `sIcons`). */
    private object StockIcons {
        private val cache = HashMap<String, Drawable>()
        // drawn by us from live state, or not a plain icon
        private val skip = setOf("wifi", "mobile", "battery", "airplane", "ethernet", "call_strength", "ims", "no_calling", "carrier_network_change",
            "satellite", "clock", "volte", "vowifi", "vonr", "wifi_calling", "connected_display")

        /** Null = the hook is not installed (the row then draws its own marks). */
        fun visible(c: Context): List<Drawable>? {
            val ctrl = staticField(c, "com.android.systemui.shade.ThunderSkin", "sIcons") ?: return null
            val out = ArrayList<Drawable>()
            try {
                val list = fld(ctrl, "mStatusBarIconList") ?: return null
                val slots = fld(list, "mSlots") as? List<*> ?: return null
                val hide = fld(ctrl, "mIconHideList") as? Collection<*>
                for (slot in slots) {
                    if (slot == null) continue
                    val name = fld(slot, "mName") as? String ?: continue
                    if (name in skip || hide?.contains(name) == true) continue
                    val holders = ArrayList<Any?>()
                    holders.add(fld(slot, "mHolder"))
                    (fld(slot, "mSubSlots") as? List<*>)?.let { holders.addAll(it) }
                    for (h in holders) {
                        if (h == null) continue
                        if ((rcall(h, "isVisible") as? Boolean) == false) continue
                        val sbi = rcall(h, "getIcon") ?: continue
                        if ((fld(sbi, "visible") as? Boolean) == false) continue
                        val icon = fld(sbi, "icon") as? android.graphics.drawable.Icon ?: continue
                        val key = name + "|" + icon.toString()
                        var d = cache[key]
                        if (d == null) {
                            d = try { icon.loadDrawable(c)?.mutate() } catch (_: Throwable) { null }
                            if (d != null) cache[key] = d
                        }
                        if (d != null) out.add(d)
                    }
                }
            } catch (t: Throwable) { Log.w(TAG, "stock icons failed", t) }
            return out
        }
    }

    private class HeaderView(ctx: Context, private val pal: Pal, private val onEdit: () -> Unit) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 22f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 13f * sp; typeface = face(false) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 14f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        private val a = GlassBox(pal, d, 20f)
        private val b = GlassBox(pal, d, 20f)
        private val day = SimpleDateFormat("EEEE", Locale.getDefault())
        private val date = SimpleDateFormat("d MMMM", Locale.getDefault())
        private var downOn = 0 // 1 = edit button, 2 = gear
        /** The tile edit button is only there when the quick settings are on screen. */
        var canEdit = true
            set(v) { field = v; invalidate() }
        var editing = false
            set(v) { field = v; invalidate() }
        private val s get() = 40f * d
        private fun editW() = if (editing) 76f * d else s
        private fun layoutBoxes() {
            val t = (height - s) / 2f
            b.layout(width - s, t, width.toFloat(), t + s)
            val ew = editW()
            a.layout(width - s - 10f * d - ew, t, width - s - 10f * d, t + s)
        }
        override fun onDraw(c: Canvas) {
            val now = Date()
            c.drawText(day.format(now), 0f, height / 2f - 1f * d, text)
            c.drawText(date.format(now), 0f, height / 2f + 17f * d, sub)
            layoutBoxes()
            b.draw(c)
            Glyph.draw(c, Glyph.GEAR, width - s / 2f, height / 2f, 21f * d, ink)
            if (canEdit) {
                a.color = if (editing) pal.glassOn else pal.glass
                a.draw(c)
                if (editing) c.drawText("Done", width - s - 10f * d - editW() / 2f, height / 2f + 5f * d, pill)
                else Glyph.draw(c, Glyph.PENCIL, width - s - 10f * d - s / 2f, height / 2f, 20f * d, ink)
            }
        }
        private fun hitEdit(x: Float, y: Float): Boolean {
            val l = width - s - 10f * d - editW()
            return canEdit && x >= l - 6f * d && x <= width - s - 10f * d + 4f * d && y >= (height - s) / 2f - 6f * d && y <= (height + s) / 2f + 6f * d
        }
        private fun hitGear(x: Float, y: Float) = x >= width - s - 4f * d && y >= (height - s) / 2f - 6f * d && y <= (height + s) / 2f + 6f * d
        /** The pencil / Done button switches the tile edit mode, the gear opens Settings. */
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downOn = if (hitGear(e.x, e.y)) 2 else if (hitEdit(e.x, e.y)) 1 else 0; return downOn != 0 }
                MotionEvent.ACTION_UP -> {
                    val on = downOn
                    downOn = 0
                    if (on == 2 && hitGear(e.x, e.y)) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); Live.openAction(Settings.ACTION_SETTINGS) }
                    if (on == 1 && hitEdit(e.x, e.y)) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onEdit() }
                    return on != 0
                }
                MotionEvent.ACTION_CANCEL -> downOn = 0
            }
            return downOn != 0
        }
    }

    /**
     * The status bar items the stock shade header used to show (it is hidden with the stock content). It never overlaps: with a camera cutout the
     * row is split around it (clock + carrier left, icons right, what does not fit on the right continues left of the cutout); icons that still
     * do not fit are dropped, never drawn over the clock. Right to left: battery, Wi-Fi, mobile signal, then the stock status bar icons (alarm,
     * VPN, hotspot, location, ringer ...) read from the stock icon list; without the smali hook, own marks (airplane, DND, Bluetooth, torch).
     * Signal / Wi-Fi / battery use the styles picked on the Thunder page.
     */
    private class StatusRow(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val time = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 15f * sp; typeface = face(true) }
        private val carrier = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 12f * sp; typeface = face(false) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text }
        private val icon = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bat = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun int(k: String, def: Int) = try { Settings.System.getInt(context.contentResolver, k, def) } catch (_: Throwable) { def }

        /** x range (view coordinates) of the camera cutout at the top, null = none. */
        private fun cutout(): Pair<Float, Float>? {
            return try {
                val dc = rootWindowInsets?.displayCutout ?: return null
                val loc = IntArray(2)
                getLocationInWindow(loc)
                var best: Pair<Float, Float>? = null
                for (r in dc.boundingRectTop) if (r.width() > 0 && r.height() > 0) best = Pair((r.left - loc[0]).toFloat(), (r.right - loc[0]).toFloat())
                best
            } catch (_: Throwable) { null }
        }

        private class It(val w: Float, val draw: (Canvas, Float, Float) -> Unit)

        override fun onDraw(c: Canvas) {
            val cy = height / 2f
            val white = pal.text
            val gap = 7f * d
            val items = ArrayList<It>()
            // battery
            val bStyle = int(StatusKeys.BATTERY_STYLE, BatteryArt.THUNDER).coerceIn(0, BatteryArt.count - 1)
            val percent = int(StatusKeys.BATTERY_PERCENT, 1) != 0
            val pin = int(StatusKeys.BATTERY_PIN, 1) != 0
            try { BatteryArt.custom = BatteryCustom.load(context.contentResolver) } catch (_: Throwable) {}
            val bw = BatteryArt.width(bStyle, Live.charging, percent, pin, Live.fast) * d
            val bh = BatteryArt.height * d
            items.add(It(bw) { cv, x, y ->
                cv.save(); cv.translate(x, y - bh / 2f)
                BatteryArt.draw(cv, bStyle, Live.battery, Live.charging, Live.saver, percent, d, white, bat, pin, Live.fast)
                cv.restore()
            })
            val dim = int(StatusKeys.DIM_EMPTY, 1) != 0
            val iw = SignalArt.BOX_W * d * 1.1f
            val ih = SignalArt.BOX_H * d * 1.1f
            if (Live.wifiConnected && !Live.plane) {
                val st = int(StatusKeys.WIFI_STYLE, SignalArt.THUNDER_WIFI).let { if (it in 0 until SignalArt.count(false)) it else 0 }
                items.add(It(iw) { cv, x, y -> cv.save(); cv.translate(x, y - ih / 2f); SignalArt.draw(cv, st, false, Live.wifiLevel, iw, ih, white, dim, icon); cv.restore() })
            }
            if (!Live.plane) {
                val st = int(StatusKeys.SIGNAL_STYLE, SignalArt.THUNDER_SIGNAL).let { if (it in 0 until SignalArt.count(true)) it else 0 }
                items.add(It(iw) { cv, x, y -> cv.save(); cv.translate(x, y - ih / 2f); SignalArt.draw(cv, st, true, Live.mobileLevel, iw, ih, white, dim, icon); cv.restore() })
            }
            val g = 15f * d
            fun glyph(id: Int) = items.add(It(g) { cv, x, y -> Glyph.draw(cv, id, x + g / 2f, y, g, ink) })
            if (Live.plane) glyph(Glyph.PLANE)
            val stock = StockIcons.visible(context)
            if (stock != null) {
                for (dr in stock) items.add(It(g) { cv, x, y ->
                    dr.setBounds(x.toInt(), (y - g / 2f).toInt(), (x + g).toInt(), (y + g / 2f).toInt())
                    dr.setTint(white); dr.draw(cv)
                })
            } else {
                if (Live.dnd) glyph(Glyph.MOON)
                if (Live.btOn) glyph(Glyph.BT)
                if (Live.torch) glyph(Glyph.TORCH)
            }
            // ---- clock + zones ----
            val fmt = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", Locale.getDefault())
            val t = fmt.format(Date())
            val clockW = time.measureText(t)
            val cut = cutout()
            val pad = 8f * d
            val rightEnd = width.toFloat()
            val rightStart = if (cut != null) cut.second + pad else clockW + 14f * d
            var x = rightEnd
            val overflow = ArrayList<It>()
            for (it in items) {
                if (x - it.w >= rightStart) { it.draw(c, x - it.w, cy); x -= it.w + gap } else overflow.add(it)
            }
            // what did not fit on the right goes to the left of the cutout, never over the clock
            var leftEdge = if (cut != null) cut.first - pad else x - gap
            if (cut != null) {
                for (it in overflow) {
                    if (leftEdge - it.w >= clockW + 14f * d) { it.draw(c, leftEdge - it.w, cy); leftEdge -= it.w + gap }
                }
            }
            c.drawText(t, 0f, cy + time.textSize * 0.35f, time)
            val cx = clockW + 10f * d
            val room = leftEdge - cx - 4f * d
            val name = Live.carrier
            if (name.isNotEmpty() && room > 30f * d) {
                var n = name.length
                val shown = if (carrier.measureText(name) <= room) name else {
                    while (n > 1 && carrier.measureText(name, 0, n) + carrier.measureText("…") > room) n--
                    if (n <= 1) "" else name.substring(0, n) + "…"
                }
                if (shown.isNotEmpty()) c.drawText(shown, cx, cy + carrier.textSize * 0.35f, carrier)
            }
        }
    }

    /** Which cells fit where: first fit, row by row, on a 4 column grid (like the OEM control centres). */
    private class P(val cell: Cell, val col: Int, val row: Int)

    private fun place(list: List<Cell>): ArrayList<P> {
        val occ = ArrayList<BooleanArray>()
        val out = ArrayList<P>()
        for (cell in list) {
            val w = cell.w.coerceIn(1, 4)
            val h = cell.h.coerceIn(1, 4)
            var r = 0
            var done = false
            while (!done) {
                while (occ.size < r + h) occ.add(BooleanArray(4))
                for (col in 0..(4 - w)) {
                    var ok = true
                    loop@ for (yy in r until r + h) for (xx in col until col + w) if (occ[yy][xx]) { ok = false; break@loop }
                    if (ok) {
                        for (yy in r until r + h) for (xx in col until col + w) occ[yy][xx] = true
                        out.add(P(cell, col, r)); done = true
                        break
                    }
                }
                r++
            }
        }
        return out
    }

    private fun ellipsize(s: String, p: Paint, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        var n = s.length
        while (n > 1 && p.measureText(s, 0, n) + p.measureText("…") > maxW) n--
        return s.substring(0, n) + "…"
    }

    private fun wrap(t: String, p: Paint, maxW: Float, maxLines: Int): List<String> {
        if (p.measureText(t) <= maxW) return listOf(t)
        val lines = ArrayList<String>()
        var cur = ""
        for (w in t.split(' ')) {
            val tryS = if (cur.isEmpty()) w else "$cur $w"
            if (cur.isEmpty() || p.measureText(tryS) <= maxW) cur = tryS else { lines.add(cur); cur = w }
        }
        if (cur.isNotEmpty()) lines.add(cur)
        return lines.take(maxLines).mapIndexed { i, s -> if (i == maxLines - 1 && lines.size > maxLines) ellipsize(s + "…", p, maxW) else ellipsize(s, p, maxW) }
    }

    /**
     * The quick settings grid: 4 columns, every tile 1x1 .. 4x4 cells (default 1x1), shown from the STOCK tiles ([Src]). Normal mode: tap = the stock
     * click, long press = the stock long click (its Settings page). Edit mode (the pencil in the header): every stock tile that exists is offered,
     * drag a tile to move it, the round handle at the corner resizes it (cell steps), the red button takes it out, tiles in "Available" are added with a tap.
     * The layout is saved in `thunder_qs_layout` ([Layout]).
     */
    private class QsGrid(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val gap = 10f * d
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f * sp; typeface = face(false); textAlign = Paint.Align.CENTER }
        private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * sp; typeface = face(false) }
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f * sp; typeface = face(true); color = pal.sub }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * sp; typeface = face(true); color = pal.text; textAlign = Paint.Align.CENTER }
        private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        private var cells = ArrayList<Cell>()
        private var vis = ArrayList<Cell>()
        private var placed = ArrayList<P>()
        private val rects = ArrayList<RectF>()
        private var tray = ArrayList<String>()
        private val trayRects = ArrayList<RectF>()
        private val resetRect = RectF()
        private var cellS = 0f
        private var gridH = 0f
        private var trayTop = 0f
        private var contentH = 0f
        private var scroll = 0f
        var editing = false
            private set
        private var active = false

        // touch
        private var mode = 0 // 0 idle, 1 pressing, 2 scrolling, 3 dragging, 4 resizing
        private var downX = 0f
        private var downY = 0f
        private var lastY = 0f
        private var hitP = -1
        private var hitTray = -1
        private var hitKind = 0 // 1 tile, 2 remove badge, 3 handle, 4 tray tile, 5 reset
        private var sel: Cell? = null
        private var dragCell: Cell? = null
        private var dragX = 0f
        private var dragY = 0f
        private var offX = 0f
        private var offY = 0f
        private var changed = false
        private var pressed: Cell? = null

        private val longPress = Runnable {
            if (mode != 1) return@Runnable
            val p = placed.getOrNull(hitP)
            if (!editing) {
                if (p != null && hitKind == 1) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    mode = 0; pressed = null
                    Src.longClick(context, p.cell.spec, this)
                    invalidate()
                }
            } else if (p != null && hitKind == 1) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                mode = 3; dragCell = p.cell; sel = p.cell
                offX = downX - rects[hitP].left; offY = downY + scroll - rects[hitP].top
                dragX = downX; dragY = downY
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
        }

        private fun cell(i: Int) = placed.getOrNull(i)

        // ---- data ----

        /** Called when the skin turns on / off: the tiles listen while it is shown. */
        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            if (on) {
                if (!editing) cells = Layout.load(context)
                rebuild()
                Src.listen(context, cells.map { it.spec } + tray, true)
            } else {
                Src.listen(context, emptyList(), false)
                if (!editing) Src.release(context, emptySet())
            }
            invalidate()
        }

        /** Once a second while shown: tiles that appeared / went away, and a redraw (states come from the live tile objects). */
        fun tick() {
            if (!active) return
            if (!editing) {
                cells = Layout.load(context)
                Src.listen(context, cells.map { it.spec }, true)
            }
            rebuild()
            invalidate()
        }

        fun setEditing(on: Boolean) {
            if (editing == on) return
            if (on) {
                cells = Layout.load(context)
                editing = true
                sel = null
                tray = computeTray()
                Src.listen(context, cells.map { it.spec } + tray, true)
            } else {
                editing = false
                sel = null; dragCell = null
                Layout.save(context, cells)
                tray = ArrayList()
                Src.release(context, cells.map { it.spec }.toSet())
            }
            scroll = 0f
            rebuild()
            requestLayout()
            invalidate()
        }

        private fun computeTray(): ArrayList<String> {
            val have = cells.map { it.spec }.toSet()
            val out = ArrayList<String>()
            for (s in Src.all(context)) if (s !in have && Src.has(context, s)) out.add(s)
            return out
        }

        private fun rebuild() {
            vis = ArrayList(cells.filter { Src.has(context, it.spec) })
            relayout(width)
        }

        private fun relayout(w: Int) {
            if (w <= 0) return
            cellS = (w - 3 * gap) / 4f
            placed = place(vis)
            rects.clear()
            var rows = 0
            for (p in placed) {
                val l = p.col * (cellS + gap)
                val t = p.row * (cellS + gap)
                rects.add(RectF(l, t, l + p.cell.w * cellS + (p.cell.w - 1) * gap, t + p.cell.h * cellS + (p.cell.h - 1) * gap))
                rows = maxOf(rows, p.row + p.cell.h)
            }
            gridH = if (rows == 0) 0f else rows * cellS + (rows - 1) * gap
            var h = gridH
            trayRects.clear()
            if (editing) {
                trayTop = gridH + 18f * d + 26f * d
                for (i in tray.indices) {
                    val l = (i % 4) * (cellS + gap)
                    val t = trayTop + (i / 4) * (cellS + gap)
                    trayRects.add(RectF(l, t, l + cellS, t + cellS))
                }
                val trayRows = (tray.size + 3) / 4
                h = trayTop + (if (trayRows == 0) 0f else trayRows * cellS + (trayRows - 1) * gap) + 14f * d
                resetRect.set(w - 72f * d, gridH + 18f * d - 2f * d, w.toFloat(), gridH + 18f * d + 26f * d)
            }
            val old = contentH
            contentH = h
            if (kotlin.math.abs(old - h) > 1f) requestLayout()
            clampScroll()
        }

        private fun clampScroll() { scroll = scroll.coerceIn(0f, maxOf(0f, contentH - height)) }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            relayout(w)
            val cap = resources.displayMetrics.heightPixels * 0.5f
            val want = minOf(contentH, cap).toInt()
            val h = when (MeasureSpec.getMode(hSpec)) {
                MeasureSpec.EXACTLY -> MeasureSpec.getSize(hSpec)
                MeasureSpec.AT_MOST -> minOf(want, MeasureSpec.getSize(hSpec))
                else -> want
            }
            setMeasuredDimension(w, h)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { relayout(w) }

        // ---- drawing ----

        override fun onDraw(c: Canvas) {
            c.save()
            c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            c.translate(0f, -scroll)
            for (i in placed.indices) {
                val p = placed[i]
                if (p.cell === dragCell) { drawTile(c, rects[i], p.cell.w, p.cell.h, null, false, true); continue }
                drawTile(c, rects[i], p.cell.w, p.cell.h, Src.state(context, p.cell.spec), p.cell === sel && editing, false)
                if (editing) drawBadges(c, rects[i], p.cell === sel)
                if (!editing && p.cell === pressed) { fill.color = 0x22FFFFFF; c.drawRoundRect(rects[i], 22f * d, 22f * d, fill) }
            }
            if (editing) {
                title.color = pal.sub
                c.drawText("Available tiles", 2f * d, gridH + 18f * d + 17f * d, title)
                fill.color = pal.glass
                c.drawRoundRect(resetRect, 14f * d, 14f * d, fill)
                c.drawText("Reset", (resetRect.left + resetRect.right) / 2f, resetRect.centerY() + 4f * d, chip)
                if (tray.isEmpty()) { title.color = pal.sub; c.drawText("Every tile is already on the panel", 2f * d, trayTop + 18f * d, title) }
                for (i in tray.indices) {
                    val st = Src.state(context, tray[i])
                    drawTile(c, trayRects[i], 1, 1, st, false, false)
                    // a small plus
                    badge.color = 0xFF2F6BFF.toInt()
                    val r = trayRects[i]
                    c.drawCircle(r.left + 12f * d, r.top + 12f * d, 8f * d, badge)
                    ink.color = 0xFFFFFFFF.toInt(); ink.style = Paint.Style.STROKE; ink.strokeWidth = 1.6f * d
                    c.drawLine(r.left + 8.5f * d, r.top + 12f * d, r.left + 15.5f * d, r.top + 12f * d, ink)
                    c.drawLine(r.left + 12f * d, r.top + 8.5f * d, r.left + 12f * d, r.top + 15.5f * d, ink)
                }
            }
            val dc = dragCell
            if (dc != null && mode == 3) {
                val w = dc.w * cellS + (dc.w - 1) * gap
                val h = dc.h * cellS + (dc.h - 1) * gap
                val r = RectF(dragX - offX, dragY + scroll - offY, dragX - offX + w, dragY + scroll - offY + h)
                c.saveLayerAlpha(r.left - 8f * d, r.top - 8f * d, r.right + 8f * d, r.bottom + 8f * d, 230)
                drawTile(c, r, dc.w, dc.h, Src.state(context, dc.spec), true, false)
                c.restore()
            }
            if (mode == 4) {
                val sc = sel
                val i = placed.indexOfFirst { it.cell === sc }
                if (sc != null && i >= 0) {
                    ink.style = Paint.Style.FILL; ink.color = 0xCCFFFFFF.toInt(); ink.textSize = 22f * sp; ink.textAlign = Paint.Align.CENTER; ink.typeface = face(true)
                    c.drawText("${sc.w}×${sc.h}", rects[i].centerX(), rects[i].centerY() + 8f * d, ink)
                    ink.textAlign = Paint.Align.LEFT
                }
            }
            c.restore()
        }

        private fun drawBadges(c: Canvas, r: RectF, selected: Boolean) {
            badge.color = 0xFFE5484D.toInt()
            c.drawCircle(r.left + 12f * d, r.top + 12f * d, 9f * d, badge)
            ink.color = 0xFFFFFFFF.toInt(); ink.style = Paint.Style.STROKE; ink.strokeWidth = 1.8f * d; ink.strokeCap = Paint.Cap.ROUND
            c.drawLine(r.left + 8f * d, r.top + 12f * d, r.left + 16f * d, r.top + 12f * d, ink)
            if (selected) {
                badge.color = 0xFFFFFFFF.toInt()
                c.drawCircle(r.right - 10f * d, r.bottom - 10f * d, 8f * d, badge)
                ink.color = 0xFF2F6BFF.toInt()
                c.drawLine(r.right - 13f * d, r.bottom - 7f * d, r.right - 7f * d, r.bottom - 13f * d, ink)
            }
        }

        private fun drawIcon(c: Canvas, ts: TS, cx: Float, cy: Float, size: Float, color: Int) {
            val dr = ts.icon
            if (dr != null) {
                dr.setBounds((cx - size / 2f).toInt(), (cy - size / 2f).toInt(), (cx + size / 2f).toInt(), (cy + size / 2f).toInt())
                dr.setTint(color)
                dr.draw(c)
            } else if (ts.glyph >= 0) {
                ink.color = color
                Glyph.draw(c, ts.glyph, cx, cy, size, ink)
            }
        }

        private fun drawTile(c: Canvas, r: RectF, w: Int, h: Int, ts: TS?, selected: Boolean, ghost: Boolean) {
            val on = ts != null && ts.state == 2
            fill.style = Paint.Style.FILL
            fill.color = if (ghost) 0x14FFFFFF else if (on) pal.glassOn else pal.glass
            val rad = minOf((if (w >= 2 || h >= 2) 26f else 22f) * d, r.height() / 2f, r.width() / 2f)
            c.drawRoundRect(r, rad, rad, fill)
            stroke.color = if (selected) 0xFFFFFFFF.toInt() else if (editing) 0x66FFFFFF else 0x33FFFFFF
            stroke.strokeWidth = if (selected) 2f * d else d
            c.drawRoundRect(r, rad, rad, stroke)
            if (ghost || ts == null) return
            val dim = if (ts.state == 0) 0x80 else 0xFF
            val main = (if (on) 0xFFFFFFFF.toInt() else pal.text).let { (it and 0x00FFFFFF) or (dim shl 24) }
            val soft = (if (on) 0xCCFFFFFF.toInt() else pal.sub).let { (it and 0x00FFFFFF) or (dim shl 24) }
            val pad = 12f * d
            if (w == 1 && h == 1) {
                drawIcon(c, ts, r.centerX(), r.top + r.height() * 0.36f, 26f * d, main)
                small.color = soft
                val lines = wrap(ts.label, small, r.width() - 10f * d, 2)
                var y = r.top + r.height() * 0.66f + 5f * d
                for (l in lines) { c.drawText(l, r.centerX(), y, small); y += 12f * d }
            } else if (h == 1) {
                drawIcon(c, ts, r.left + 28f * d, r.centerY(), 26f * d, main)
                val tx = r.left + 54f * d
                val room = r.right - tx - 12f * d
                name.color = main; sub.color = soft
                if (ts.sub.isEmpty()) c.drawText(ellipsize(ts.label, name, room), tx, r.centerY() + 5f * d, name)
                else {
                    c.drawText(ellipsize(ts.label, name, room), tx, r.centerY() - 2f * d, name)
                    c.drawText(ellipsize(ts.sub, sub, room), tx, r.centerY() + 15f * d, sub)
                }
            } else {
                val big = w >= 3 || h >= 3
                val isz = (if (big) 38f else 30f) * d
                drawIcon(c, ts, r.left + pad + isz / 2f, r.top + pad + isz / 2f, isz, main)
                name.textSize = (if (big) 16f else 14f) * sp; sub.textSize = (if (big) 13f else 12f) * sp
                name.color = main; sub.color = soft
                val room = r.width() - 2f * pad
                var y = r.bottom - pad
                if (ts.sub.isNotEmpty()) { c.drawText(ellipsize(ts.sub, sub, room), r.left + pad, y, sub); y -= sub.textSize + 4f * d }
                val lines = wrap(ts.label, name, room, 2)
                for (i in lines.indices.reversed()) { c.drawText(lines[i], r.left + pad, y, name); y -= name.textSize + 2f * d }
                name.textSize = 13f * sp; sub.textSize = 11f * sp
            }
        }

        // ---- touch ----

        private fun hit(x: Float, yIn: Float) {
            val y = yIn + scroll
            hitP = -1; hitTray = -1; hitKind = 0
            if (editing) {
                if (resetRect.contains(x, y)) { hitKind = 5; return }
                // the resize handle and the red button of a tile come before the tile itself
                for (i in placed.indices.reversed()) {
                    val r = rects[i]
                    if (placed[i].cell === sel && Math.hypot((x - (r.right - 10f * d)).toDouble(), (y - (r.bottom - 10f * d)).toDouble()) < 22f * d) { hitP = i; hitKind = 3; return }
                    if (Math.hypot((x - (r.left + 12f * d)).toDouble(), (y - (r.top + 12f * d)).toDouble()) < 18f * d) { hitP = i; hitKind = 2; return }
                }
                for (i in trayRects.indices) if (trayRects[i].contains(x, y)) { hitTray = i; hitKind = 4; return }
            }
            for (i in placed.indices) if (rects[i].contains(x, y)) { hitP = i; hitKind = 1; return }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y; lastY = e.y; changed = false
                    hit(e.x, e.y)
                    val scrollable = contentH > height + 1f
                    if (editing || scrollable) parent?.requestDisallowInterceptTouchEvent(true)
                    if (hitKind == 0) { if (!scrollable && !editing) return false; mode = 1; return true }
                    if (hitKind == 3) { mode = 4; sel = placed[hitP].cell; invalidate(); return true }
                    mode = 1
                    if (!editing && hitKind == 1) { pressed = placed[hitP].cell; invalidate() }
                    postDelayed(longPress, (if (editing) 230L else ViewConfiguration.getLongPressTimeout().toLong()))
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.y - lastY
                    lastY = e.y
                    when (mode) {
                        1 -> if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) {
                            removeCallbacks(longPress); pressed = null
                            if (contentH > height + 1f || editing) { mode = 2; parent?.requestDisallowInterceptTouchEvent(true) } else mode = 0
                            invalidate()
                        }
                        2 -> { scroll -= dy; clampScroll(); invalidate() }
                        3 -> { dragX = e.x; dragY = e.y; reorder(); edgeScroll(); invalidate() }
                        4 -> { resize(e.x, e.y); invalidate() }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress)
                    val m = mode
                    mode = 0
                    if (m == 1) tap()
                    if (m == 3 || m == 4) { if (changed) save() }
                    dragCell = null; pressed = null
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress)
                    if ((mode == 3 || mode == 4) && changed) save()
                    mode = 0; dragCell = null; pressed = null
                    invalidate()
                    return true
                }
            }
            return true
        }

        private fun save() { Layout.save(context, cells); changed = false }

        private fun tap() {
            if (!editing) {
                val p = placed.getOrNull(hitP)
                if (hitKind == 1 && p != null) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    Src.click(context, p.cell.spec, this)
                    // the tile answers a moment later: redraw a few times
                    for (t in longArrayOf(150, 400, 800, 1500)) postDelayed({ invalidate() }, t)
                }
                return
            }
            when (hitKind) {
                1 -> { sel = placed[hitP].cell }
                2 -> {
                    val cell = placed[hitP].cell
                    cells.remove(cell)
                    if (sel === cell) sel = null
                    tray.add(0, cell.spec)
                    Src.listen(context, listOf(cell.spec), true)
                    save(); rebuild()
                }
                4 -> {
                    val spec = tray[hitTray]
                    tray.removeAt(hitTray)
                    val cell = Cell(spec, 1, 1)
                    cells.add(cell); sel = cell
                    save(); rebuild()
                }
                5 -> {
                    Layout.reset(context)
                    cells = Layout.load(context)
                    sel = null
                    tray = computeTray()
                    Src.listen(context, cells.map { it.spec } + tray, true)
                    rebuild()
                }
                else -> sel = null
            }
        }

        /** The dragged tile moves to the place of the tile under the finger. */
        private fun reorder() {
            val dc = dragCell ?: return
            val px = dragX
            val py = dragY + scroll
            var target: Cell? = null
            for (i in placed.indices) if (placed[i].cell !== dc && rects[i].contains(px, py)) { target = placed[i].cell; break }
            val from = cells.indexOf(dc)
            if (target != null) {
                val to = cells.indexOf(target)
                if (from >= 0 && to >= 0 && from != to) { cells.add(to, cells.removeAt(from)); changed = true; rebuild() }
            } else if (py > gridH && py < gridH + 18f * d && from >= 0 && from != cells.size - 1) {
                cells.add(cells.removeAt(from)); changed = true; rebuild()
            }
        }

        private fun edgeScroll() {
            val step = 7f * d
            if (dragY < 44f * d) { scroll -= step; clampScroll() }
            else if (dragY > height - 44f * d) { scroll += step; clampScroll() }
        }

        /** The handle sets the size in whole cells, 1x1 .. 4x4. */
        private fun resize(x: Float, yIn: Float) {
            val sc = sel ?: return
            val i = placed.indexOfFirst { it.cell === sc }
            if (i < 0) return
            val r = rects[i]
            val y = yIn + scroll
            val w = Math.round((x - r.left + gap) / (cellS + gap)).coerceIn(1, 4)
            val h = Math.round((y - r.top + gap) / (cellS + gap)).coerceIn(1, 4)
            if (w != sc.w || h != sc.h) { sc.w = w; sc.h = h; changed = true; rebuild() }
        }
    }

    private class SliderView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val box = GlassBox(pal, d, 28f)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var value = 0.62f
        init { reload() }
        /** Reads the real brightness (the slider is a perceptual position, see [Live.brightness]). */
        fun reload() { value = Live.brightness(context).coerceIn(0.04f, 1f); invalidate() }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56f * d).toInt())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = box.layout(0f, 0f, w.toFloat(), h.toFloat())
        override fun onDraw(c: Canvas) {
            box.draw(c)
            val w = width.toFloat(); val h = height.toFloat()
            val r = h / 2f
            val fw = (r * 2f + (w - r * 2f) * value)
            c.save()
            rect.set(0f, 0f, w, h); val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
            c.clipPath(clip)
            fill.color = if (pal.night) 0xFFEAF0FF.toInt() else 0xFFFFFFFF.toInt()
            rect.set(0f, 0f, fw, h); c.drawRoundRect(rect, r, r, fill)
            c.restore()
            ink.color = 0xFF2A2F3A.toInt()
            Glyph.draw(c, Glyph.SUN, 28f * d, h / 2f, 22f * d, ink)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            value = ((e.x - height / 2f) / (width - height)).coerceIn(0.04f, 1f)
            invalidate()
            if (e.actionMasked != MotionEvent.ACTION_CANCEL) Live.setBrightness(value, e.actionMasked == MotionEvent.ACTION_UP)
            return true
        }
    }

    private class NotifCard(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val box = GlassBox(pal, d, 28f)
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 17f * sp; typeface = face(true) }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 12f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bar }
        private val chipBox = GlassBox(pal, d, 14f)
        private val rect = RectF()
        private fun narrow() = width < 260f * d
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            box.layout(0f, 0f, w.toFloat(), h.toFloat())
            chipBox.layout(w - 96f * d, 14f * d, w - 16f * d, 14f * d + 28f * d)
        }
        override fun onDraw(c: Canvas) {
            box.draw(c)
            c.drawText("Notifications", 20f * d, 33f * d, title)
            if (!narrow()) {
                chipBox.draw(c)
                c.drawText("Clear all", width - 56f * d, 33f * d, chip)
            }
            val left = 70f * d
            val avail = width - left - 16f * d
            if (avail <= 0f) return
            var y = 62f * d
            val rowH = 64f * d
            var i = 0
            while (y + rowH < height - 8f * d && i < 6) {
                c.drawCircle(38f * d, y + 26f * d, 18f * d, bar)
                rect.set(left, y + 12f * d, left + avail * (0.9f - 0.15f * (i % 2)), y + 22f * d); c.drawRoundRect(rect, 5f * d, 5f * d, bar)
                rect.set(left, y + 30f * d, left + avail * (0.62f - 0.1f * (i % 3)), y + 40f * d); c.drawRoundRect(rect, 5f * d, 5f * d, bar)
                y += rowH; i++
            }
        }
    }

    // ---- the skin ----

    private class SkinView(ctx: Context, private val single: Boolean) : FrameLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val pal = Pal()
        private val sheet = object : FrameLayout(ctx) {
            private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
            private val handle = Paint(Paint.ANTI_ALIAS_FLAG)
            private val path = Path()
            private val rect = RectF()
            override fun onDraw(c: Canvas) {
                val r = 34f * d
                bg.color = pal.sheet
                path.reset(); rect.set(0f, -r, width.toFloat(), height.toFloat())
                path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                c.drawPath(path, bg)
                line.shader = LinearGradient(0f, height - r, 0f, height.toFloat(), pal.strokeB, pal.strokeA, Shader.TileMode.CLAMP)
                rect.set(d / 2, -r, width - d / 2, height - d / 2)
                path.reset(); path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                c.drawPath(path, line)
                handle.color = pal.sub
                rect.set(width / 2f - 18f * d, height - 14f * d, width / 2f + 18f * d, height - 10f * d)
                c.drawRoundRect(rect, 2f * d, 2f * d, handle)
            }
        }
        private val content = LinearLayout(ctx)
        private val parts = ArrayList<View>()
        private val qs = LinearLayout(ctx)
        private val grid = QsGrid(ctx, pal)
        private val slider = SliderView(ctx, pal)
        private val statusRow = StatusRow(ctx, pal)
        private val header = HeaderView(ctx, pal) { toggleEdit() }
        private val notif = NotifCard(ctx, pal)
        private var curSide = 0
        private var editing = false
        private val liveRedraw = Runnable { statusRow.invalidate(); grid.tick() }

        init {
            tag = "thunder_skin"
            isClickable = true
            // v75d: a ViewGroup hands touches to its children by Z first (elevation + translationZ), then by child order. Stock children with a
            // positive Z (notification list, footer buttons) were asked BEFORE the skin even when hidden. A big Z puts the skin first for touches
            // and last for drawing; no outline = no shadow.
            translationZ = 2000f
            outlineProvider = null
            sheet.setWillNotDraw(false)
            addView(sheet, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val sbId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) ctx.resources.getDimensionPixelSize(sbId) else (28 * d).toInt()
            val side = (18 * d).toInt()
            content.orientation = LinearLayout.VERTICAL
            content.setPadding(side, 0, side, (28 * d).toInt())
            sheet.addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fun add(v: View, h: Int, top: Float) {
                parts.add(v)
                content.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { topMargin = (top * d).toInt() })
            }
            // the stock status bar height: the status row takes exactly that, so the clock sits where the stock one does
            add(statusRow, maxOf(sb, (24 * d).toInt()), 0f)
            add(header, (56 * d).toInt(), 6f)
            qs.orientation = LinearLayout.VERTICAL
            qs.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            qs.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
            parts.add(qs)
            content.addView(qs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
            parts.add(notif)
            content.addView(notif, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = (16 * d).toInt() })
            setExpansion(0f)
        }

        /**
         * Single shade: quick settings on top, notifications below (side is ignored).
         * Split shade: side 0 = notifications only (the sheet fills the screen), side 1 = quick settings only (the sheet is only as tall as the tiles).
         */
        fun setSide(side: Int) {
            curSide = side
            applyLayout()
            slider.reload()
            Live.refresh()
            requestLayout()
        }

        /**
         * What is on screen: single shade = quick settings + notifications; split = one of them. The quick settings side of the split shade (and the
         * tile edit mode) fills the whole screen: the grid takes every pixel the status row, the header and the brightness pill leave.
         */
        private fun applyLayout() {
            val qsOnly = !single && curSide == 1
            val notifOnly = !single && curSide == 0
            val big = qsOnly || editing
            qs.visibility = if (notifOnly) View.GONE else View.VISIBLE
            notif.visibility = if (big) View.GONE else View.VISIBLE
            slider.visibility = if (editing) View.GONE else View.VISIBLE
            val qlp = qs.layoutParams as LinearLayout.LayoutParams
            val glp = grid.layoutParams as LinearLayout.LayoutParams
            val wantH = if (big) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
            val wantW = if (big) 1f else 0f
            if (qlp.height != wantH || qlp.weight != wantW) { qlp.height = wantH; qlp.weight = wantW; qs.layoutParams = qlp }
            if (glp.height != wantH || glp.weight != wantW) { glp.height = wantH; glp.weight = wantW; grid.layoutParams = glp }
            header.canEdit = !notifOnly
            header.editing = editing
        }

        private fun toggleEdit() {
            editing = !editing
            grid.setEditing(editing)
            applyLayout()
            requestLayout()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            Live.add(context, liveRedraw)
            Live.setShown(visibility == View.VISIBLE)
            grid.setActive(visibility == View.VISIBLE)
        }

        override fun onDetachedFromWindow() {
            Live.setShown(false)
            try { if (editing) { editing = false; grid.setEditing(false) }; grid.setActive(false) } catch (_: Throwable) {}
            Live.remove(liveRedraw)
            super.onDetachedFromWindow()
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            if (changedView !== this) return
            try {
                val on = visibility == View.VISIBLE
                Live.setShown(on)
                grid.setActive(on)
                if (!on && editing) { editing = false; grid.setEditing(false); applyLayout() }
            } catch (_: Throwable) {}
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            // colours are fixed per instance: a theme change drops this skin and the next stock update builds a fresh one
            (parent as? ViewGroup)?.post { (parent as? ViewGroup)?.removeView(this) }
        }

        private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

        fun setExpansion(f: Float) {
            val h = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
            sheet.translationY = -(1f - f) * h
            content.translationY = (1f - f) * h * 0.10f
            for ((i, v) in parts.withIndex()) {
                val a = smooth((f - 0.22f - 0.09f * i) / 0.4f)
                v.alpha = a
                v.translationY = (1f - a) * 16f * d
            }
        }

        /**
         * v75e: while the skin is shown, EVERY touch that reaches it ends here: it never reports "not handled", so the panel can never offer the
         * same touch to a stock child (hidden notification rows, footer buttons) after the skin.
         */
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) Log.d(TAG, "skin dispatch DOWN x=${e.rawX.toInt()} y=${e.rawY.toInt()} vis=$visibility")
            super.dispatchTouchEvent(e)
            return visibility == View.VISIBLE
        }

        override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
            disallowIntercept = disallow // a child (the brightness slider) keeps its drag: route() then skips the window's intercept, like ViewGroup
            super.requestDisallowInterceptTouchEvent(disallow)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) Log.d(TAG, "skin touch x=${e.rawX.toInt()} y=${e.rawY.toInt()}")
            return true
        }
    }
}
