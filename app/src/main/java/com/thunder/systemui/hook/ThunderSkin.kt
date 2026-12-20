package com.thunder.systemui.hook

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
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
 * Stage 1 is the LOOK: header, 8 quick tiles, brightness pill, notification card (skeleton rows). Nothing in it is wired yet.
 */
object ThunderSkin {
    private const val TAG = "ThunderSkin"
    const val KEY = "thunder_skin"
    const val KEY_SINGLE = "thunder_shade_single"
    private const val MIN_OPEN = 0.02f
    private const val BUILD = "v75m"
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

    private fun face(medium: Boolean) = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    // ---- the four sections ----

    private class HeaderView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 22f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 13f * sp; typeface = face(false) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text }
        private val a = GlassBox(pal, d, 20f)
        private val b = GlassBox(pal, d, 20f)
        private val day = SimpleDateFormat("EEEE", Locale.getDefault())
        private val date = SimpleDateFormat("d MMMM", Locale.getDefault())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val s = 40f * d
            val t = (h - s) / 2f
            b.layout(w - s, t, w.toFloat(), t + s)
            a.layout(w - 2 * s - 10f * d, t, w - s - 10f * d, t + s)
        }
        override fun onDraw(c: Canvas) {
            val now = Date()
            c.drawText(day.format(now), 0f, height / 2f - 1f * d, text)
            c.drawText(date.format(now), 0f, height / 2f + 17f * d, sub)
            a.draw(c); b.draw(c)
            val s = 40f * d
            Glyph.draw(c, Glyph.PENCIL, width - s - 10f * d - s / 2f, height / 2f, 20f * d, ink)
            Glyph.draw(c, Glyph.GEAR, width - s / 2f, height / 2f, 21f * d, ink)
        }
    }

    /** 8 quick tiles. Normal: 4 columns of square tiles with the name below. Wide (split shade): 2 columns, icon left, short name right. */
    private class TilesView(ctx: Context, private val pal: Pal, private val wide: Boolean = false) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (if (wide) 12f else 11f) * sp; typeface = face(false); textAlign = if (wide) Paint.Align.LEFT else Paint.Align.CENTER }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val names = arrayOf("Wi-Fi", "Bluetooth", "Mobile data", "Torch", "Auto-rotate", "Airplane", "Do not disturb", "Battery saver")
        private val short = arrayOf("Wi-Fi", "Bluetooth", "Data", "Torch", "Rotate", "Airplane", "DND", "Saver")
        private val icons = intArrayOf(Glyph.WIFI, Glyph.BT, Glyph.DATA, Glyph.TORCH, Glyph.ROTATE, Glyph.PLANE, Glyph.MOON, Glyph.SAVER)
        private val on = booleanArrayOf(true, true, true, false, true, false, false, false)
        private val boxes = Array(8) { GlassBox(pal, d, if (wide) 18f else 22f) }
        private val cols = if (wide) 2 else 4
        private val gap = (if (wide) 10f else 12f) * d
        private val labelH = if (wide) 0f else 26f * d
        private var tile = 0f
        private val tileH get() = if (wide) 54f * d else tile

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            tile = (w - (cols - 1) * gap) / cols
            val rows = 8 / cols
            setMeasuredDimension(w, (rows * tileH + rows * labelH + (rows - 1) * gap).toInt())
        }
        private fun x(i: Int) = (i % cols) * (tile + gap)
        private fun y(i: Int) = (i / cols) * (tileH + labelH + gap)
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            for (i in 0 until 8) boxes[i].layout(x(i), y(i), x(i) + tile, y(i) + tileH)
        }
        override fun onDraw(c: Canvas) {
            for (i in 0 until 8) {
                val x = x(i); val y = y(i)
                boxes[i].color = if (on[i]) pal.glassOn else pal.glass
                boxes[i].draw(c)
                ink.color = if (on[i]) 0xFFFFFFFF.toInt() else pal.text
                label.color = if (on[i]) 0xFFFFFFFF.toInt() else pal.sub
                if (wide) {
                    Glyph.draw(c, icons[i], x + 28f * d, y + tileH / 2f, 22f * d, ink)
                    c.drawText(short[i], x + 50f * d, y + tileH / 2f + 4.5f * d, label)
                } else {
                    Glyph.draw(c, icons[i], x + tile / 2f, y + tile / 2f, tile * 0.42f, ink)
                    label.color = if (on[i]) pal.text else pal.sub
                    c.drawText(names[i], x + tile / 2f, y + tile + 16f * d, label)
                }
            }
        }
    }

    private class SliderView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val box = GlassBox(pal, d, 28f)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var value = 0.62f
        init {
            try {
                val v = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 160)
                value = (v / 255f).coerceIn(0.04f, 1f)
            } catch (_: Throwable) {}
        }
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
            return true // stage 1: look only, the value is not written to the system yet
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
        private val notif = NotifCard(ctx, pal)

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
            content.setPadding(side, sb + (6 * d).toInt(), side, (28 * d).toInt())
            sheet.addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fun add(v: View, h: Int, top: Float) {
                parts.add(v)
                content.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { topMargin = (top * d).toInt() })
            }
            add(HeaderView(ctx, pal), (56 * d).toInt(), 0f)
            qs.orientation = LinearLayout.VERTICAL
            qs.addView(TilesView(ctx, pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            qs.addView(SliderView(ctx, pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * d).toInt() })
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
            val qsOnly = !single && side == 1
            val notifOnly = !single && side == 0
            qs.visibility = if (notifOnly) View.GONE else View.VISIBLE
            notif.visibility = if (qsOnly) View.GONE else View.VISIBLE
            val lp = sheet.layoutParams
            val want = if (qsOnly) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
            if (lp.height != want) { lp.height = want; sheet.layoutParams = lp }
            val clp = content.layoutParams
            if (clp.height != want) { clp.height = want; content.layoutParams = clp }
            requestLayout()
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
