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
import com.thunder.systemui.QsStyles
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.media.Rating
import android.graphics.RuntimeShader
import android.view.KeyEvent
import android.media.session.PlaybackState
import android.media.session.MediaSessionManager
import android.media.session.MediaController
import android.media.MediaMetadata
import android.media.AudioManager
import android.graphics.Rect
import android.graphics.Bitmap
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
    private const val BUILD = "v164"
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
        // v75b: the stock shade is fully open at maxDistance (content dependent), not at the view height
        val full = if (maxDistance > 0) maxDistance.toFloat() else group.height.toFloat()
        val f = if (full > 0f) (expandedHeight / full).coerceIn(0f, 1f) else 0f
        lastBar = barState
        panelF = f
        if (barState == 0) { dragF = 0f; qsF = 0f }
        // v75j/m: on the lock screen (KEYGUARD) the stock panel is always "fully open", so the pull is measured by the lock screen drag
        // or by the stock quick settings expansion (status bar pull), whichever is further
        val ff = if (barState == 1) maxOf(dragF, qsF) else f
        wantF = ff
        val s = skin
        if (s == null || s.parent !== group) {
            if (!creating) {
                creating = true
                // never add a view while the stock panel is in a layout pass
                group.post {
                    try {
                        skin?.let { (it.parent as? ViewGroup)?.removeView(it) }
                        val v = SkinView(group.context, singleCache)
                        v.visibility = View.INVISIBLE
                        group.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        skin = v
                        Log.i(TAG, "skin $BUILD added to ${group.javaClass.simpleName} ${group.width}x${group.height} single=$singleCache")
                        // v114: do not wait for the next stock step (stock stayed on screen until then)
                        val wasOn = lastOn
                        lastOn = false
                        if (!present(group, v, wantF, mode, downX) && wasOn) applyOn(group, false)
                    } catch (t: Throwable) {
                        Log.e(TAG, "skin add failed", t)
                    }
                    creating = false
                }
            }
            return lastOn
        }
        return present(group, s, ff, mode, downX)
    }

    private var wantF = 0f
    private var shownF = 0f
    /** v115: right after a rotation the stock panel reports half-way heights; the skin keeps its expansion until this time. */
    private var holdUntil = 0L
    private var holdF = 0f

    /**
     * v114: rotation / theme / density change. The new skin replaces the old one in one step, stock stays muted the whole time.
     * (The old code only removed the skin, and the stock shade showed until the next stock update built a fresh one.)
     */
    private fun rebuild(old: SkinView, cfg: Configuration, rotated: Boolean) {
        if (skin !== old) return
        val group = old.parent as? ViewGroup ?: return
        try {
            val side = old.side
            // remove first: the old view's detach stops the tile listeners, the new one starts them again
            group.removeView(old)
            val v = SkinView(group.context, singleCache)
            v.born.setTo(cfg)
            if (!lastOn) v.visibility = View.INVISIBLE
            group.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            skin = v
            if (lastOn) {
                QsCfg.read(v.context)
                ShadeGlass.grab(v)
                v.setSide(side)
                v.motion.snap(shownF)
                v.setExpansion(shownF)
                applyOn(group, true)
                if (rotated) v.intro()
                // stock may inflate its views again a little later: mute the new ones too
                for (ms in longArrayOf(120L, 450L, 1100L)) handler.postDelayed({ if (lastOn && skin === v) muteStock(group) }, ms)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "skin rebuild failed", t)
            if (lastOn) applyOn(group, false)
        }
    }

    private var lastBar = 0
    private fun onKeyguard() = lastBar == 1
    private var dragF = 0f
    private var qsF = 0f
    private var panelF = 0f
    private var lastDownX = 0f

    /** The skin on / off + expansion for one step. Shared by the stock panel steps ([update]) and the lock screen drag ([drag]). */
    private fun present(group: ViewGroup, s: SkinView, ff: Float, mode: Int, downX: Float): Boolean {
        @Suppress("NAME_SHADOWING")
        val ff = if (lastOn && android.os.SystemClock.uptimeMillis() < holdUntil) maxOf(ff, holdF) else ff
        val on = ff > MIN_OPEN
        if (!on) {
            s.motion.snap(0f)
            if (s.visibility != View.INVISIBLE) { s.visibility = View.INVISIBLE; ShadeGlass.drop() }
            if (lastOn) applyOn(group, false)
            return false
        }
        if (s.visibility != View.VISIBLE) s.visibility = View.VISIBLE
        if (group.getChildAt(group.childCount - 1) !== s) s.bringToFront()
        if (lastOn) reshove()
        if (!lastOn) {
            QsCfg.read(s.context)
            ShadeGlass.grab(s)
            // split shade: the side the pull came from decides (left = notifications only, right = quick settings only);
            // an open by command (launcher swipe, tap) says it itself: mode 0 = notifications, 1 = quick settings
            val side = if (mode >= 0) mode else if (downX > group.resources.displayMetrics.widthPixels / 2f) 1 else 0
            Log.i(TAG, "open $BUILD side=$side mode=$mode downX=$downX single=$singleCache bar=$lastBar")
            s.setSide(side)
            applyOn(group, true)
        }
        shownF = ff
        s.motion.touchX = downX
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
        if (s != null && lastOn) try { s.watch(e) } catch (t: Throwable) { Log.w(TAG, "watch failed", t) }
        if (a == MotionEvent.ACTION_DOWN) { lastDownX = e.rawX; holdUntil = 0L }
        if (s != null && (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE)) s.follow(e.rawX)
        if (a == MotionEvent.ACTION_DOWN) {
            gated = lastOn && s != null && s.visibility == View.VISIBLE && s.isAttachedToWindow
            rootOwns = false
            disallowIntercept = false
        }
        // v141: a touch on the real notification rows goes the stock way, straight to the stock list
        if (a == MotionEvent.ACTION_DOWN && ShadeNotifs.hits(e.rawX, e.rawY)) gated = false
        // v162: a pull down at the top of the list: stock gets a CANCEL once, the rest of the gesture stays with our spring
        if (!gated) when (ShadeNotifs.pull(e)) {
            1 -> { e.action = MotionEvent.ACTION_CANCEL; return -1 }
            2 -> return 1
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
        ShadeNotifs.release()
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
                // light system theme: the stock behind scrim is white, hiding it keeps the night look without an extra tint
                "scrim_behind" -> (v.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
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
                    skin?.let { v -> rebuild(v, Configuration(v.born), false) }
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
    private class Pal(val night: Boolean = true) {
        val sheet = if (!night) 0xB8DDE2EC.toInt() else 0x7312161F     // tint, the stock blur shows through
        val glass = if (night) 0x2EFFFFFF else 0x80343D52.toInt()
        /** Text and icons inside a glass plate: light on both themes. */
        val onGlass = 0xFFF4F6FA.toInt()
        val onSub = 0xCCF4F6FA.toInt()
        val glassOn = 0xFF2F6BFF.toInt()
        val strokeA = if (night) 0x66FFFFFF else 0xCCFFFFFF.toInt()
        val strokeB = if (night) 0x0DFFFFFF else 0x33FFFFFF
        val text = if (night) 0xFFF4F6FA.toInt() else 0xFF171B24.toInt()
        val sub = if (night) 0xB3F4F6FA.toInt() else 0xB3171B24.toInt()
        val bar = if (night) 0x26FFFFFF else 0x1F000000
    }

    /** The panel's glass shine, for the notification cards. */
    internal fun shine(c: Canvas, r: RectF, rad: Float, d: Float) = GlassFx.draw(c, r, rad, d)

    /** A rounded glass surface: translucent fill + a 1 dp edge light that fades from the top left to the bottom right. */
    /** v75u: the AGSL glass light (bright rim + soft top sheen) laid over a plate. Switch off = plain frosted plates. */
    private object GlassFx {
        private val shader by lazy {
            RuntimeShader("""
                uniform float2 origin;
                uniform float2 size;
                uniform float radius;
                uniform float dens;
                uniform float kind;
                half4 main(float2 p) {
                    float2 q = p - origin - size * 0.5;
                    float2 k = abs(q) - (size * 0.5 - radius);
                    float sd = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - radius;
                    float cover = clamp(0.5 - sd, 0.0, 1.0);
                    if (kind > 0.5) {
                        // curved lens (clean): a rounded bevel around a carved centre. White light only, no colour fringe.
                        if (cover <= 0.0) return half4(0.0);
                        float px = max(-sd, 0.0) / dens;
                        float bevel = min(18.0, min(size.x, size.y) * 0.28 / dens);
                        float y = (p.y - origin.y) / size.y;
                        float carve = 0.07 * smoothstep(0.45, 1.0, y);
                        float carveDark = 0.10 * (1.0 - smoothstep(0.0, 0.6, y));
                        if (px >= bevel) {
                            return half4(half3(carve), carve + carveDark * (1.0 - carve)) * half(cover);
                        }
                        float2 m = max(k, 0.0);
                        float2 g = (m.x + m.y > 0.0) ? normalize(m) : (k.x > k.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
                        float2 n = g * float2(q.x < 0.0 ? -1.0 : 1.0, q.y < 0.0 ? -1.0 : 1.0);
                        float d1 = dot(n, float2(-0.55, -0.835));
                        float top = max(d1, 0.0);
                        float low = max(-d1, 0.0);
                        float t = 1.0 - px / bevel;
                        float bend = t * t * t;
                        float rim = exp(-px / 0.9) * (0.20 + 0.55 * top * top + 0.30 * low * low);
                        float wall = bend * (0.05 + 0.12 * low * low + 0.08 * top);
                        float w = (px - bevel * 0.45) / (bevel * 0.22);
                        float groove = exp(-w * w) * (0.06 + 0.12 * top);
                        float lum = min(rim + wall + carve * (1.0 - t), 1.0);
                        float alpha = lum + (groove + carveDark * (1.0 - t)) * (1.0 - lum);
                        return half4(half3(lum), alpha) * half(cover);
                    }
                    // standard Thunder glass: thin bright rim + soft top sheen
                    float rim = exp(min(sd, 0.0) / (1.5 * dens));
                    float light = abs(dot(normalize(q / size + 0.0001), float2(-0.6, -0.8)));
                    float a = rim * (0.10 + 0.60 * light * light * light)
                            + 0.10 * (1.0 - smoothstep(0.0, 0.55, (p.y - origin.y) / size.y));
                    a *= cover;
                    return half4(half3(a), a);
                }
            """)
        }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun draw(c: Canvas, r: RectF, rad: Float, d: Float) {
            if (!QsCfg.glass || ShadeGlass.ready || !c.isHardwareAccelerated || r.width() <= 0f || r.height() <= 0f) return
            try {
                shader.setFloatUniform("origin", r.left, r.top)
                shader.setFloatUniform("size", r.width(), r.height())
                shader.setFloatUniform("radius", minOf(rad, r.width() / 2f, r.height() / 2f))
                shader.setFloatUniform("dens", d)
                shader.setFloatUniform("kind", QsCfg.glassType.toFloat())
                paint.shader = shader
                c.drawRoundRect(r, rad, rad, paint)
            } catch (t: Throwable) { Log.w(TAG, "glass failed", t) }
        }
    }

    /** v75x: liquid glass over the whole sheet: a wide lit edge and two soft light bands. Static, one quad. The blur behind is the system's. */
    private object PanelGlass {
        private val shader by lazy {
            RuntimeShader("""
                uniform float2 size;
                uniform float radius;
                uniform float dens;
                half4 main(float2 p) {
                    float2 half_ = size * 0.5;
                    float2 q = p - float2(half_.x, half_.y - radius);
                    float2 k = abs(q) - (half_ - radius);
                    float sd = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - radius;
                    float edge = exp(min(sd, 0.0) / (14.0 * dens)) * 0.22 + exp(min(sd, 0.0) / (1.6 * dens)) * 0.45;
                    float2 uv = p / size;
                    float x = uv.x + uv.y * 0.55;
                    float band = 0.07 * exp(-pow((x - 0.35) * 5.0, 2.0)) + 0.045 * exp(-pow((x - 1.05) * 7.0, 2.0));
                    float a = (edge + band) * clamp(0.5 - sd, 0.0, 1.0);
                    return half4(half3(a), a);
                }
            """)
        }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun draw(c: Canvas, r: RectF, rad: Float, d: Float) {
            if (!c.isHardwareAccelerated) return
            try {
                // r starts at -rad (square top corners), so its height is the view height + rad
                shader.setFloatUniform("size", r.width(), r.height())
                shader.setFloatUniform("radius", rad)
                shader.setFloatUniform("dens", d)
                paint.shader = shader
                c.drawRoundRect(r, rad, rad, paint)
            } catch (t: Throwable) { Log.w(TAG, "panel glass failed", t) }
        }
    }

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
            ShadeGlass.under(c, rect, r, dens)
            c.drawRoundRect(rect, r, r, fill)
            c.drawRoundRect(rect, r, r, edge)
            GlassFx.draw(c, rect, r, dens)
        }
    }

    /** Line icons on a 24 unit grid, drawn with a stroke paint. */
    private object Glyph {
        const val WIFI = 0; const val BT = 1; const val DATA = 2; const val TORCH = 3; const val ROTATE = 4
        const val PLANE = 5; const val MOON = 6; const val SAVER = 7; const val SUN = 8; const val GEAR = 9; const val PENCIL = 10
        const val CHEVRON = 11; const val CHECK = 12; const val RESET = 13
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
                    // v75q: our own clean fan (the stock tile drawable came out with a tilted fan and a drop under it)
                    p.strokeWidth = 2.5f
                    for (r in floatArrayOf(4.6f, 8.8f, 13f)) { oval.set(12f - r, 19f - r, 12f + r, 19f + r); c.drawArc(oval, 220f, 100f, false, p) }
                    p.style = Paint.Style.FILL; c.drawCircle(12f, 19.2f, 1.9f, p)
                }
                CHEVRON -> { p.strokeWidth = 2.4f; path.reset(); path.moveTo(9f, 5f); path.lineTo(16f, 12f); path.lineTo(9f, 19f); c.drawPath(path, p) }
                CHECK -> { p.strokeWidth = 2.4f; path.reset(); path.moveTo(5f, 12.5f); path.lineTo(10f, 17.5f); path.lineTo(19f, 7f); c.drawPath(path, p) }
                RESET -> {
                    p.strokeWidth = 2.1f
                    oval.set(5f, 5f, 19f, 19f); c.drawArc(oval, -60f, 300f, false, p)
                    // arrow head at the end of the arc (angle 240 deg), pointing along the clockwise tangent
                    val ex = 12f + 7f * Math.cos(Math.toRadians(240.0)).toFloat(); val ey = 12f + 7f * Math.sin(Math.toRadians(240.0)).toFloat()
                    val tx = 0.866f; val ty = -0.5f
                    for (a in doubleArrayOf(35.0, -35.0)) {
                        val ca = Math.cos(Math.toRadians(a)).toFloat(); val sa = Math.sin(Math.toRadians(a)).toFloat()
                        val bx = -tx * ca + ty * sa; val by = -tx * sa - ty * ca
                        c.drawLine(ex, ey, ex + bx * 4.2f, ey + by * 4.2f, p)
                    }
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
        var ssid = ""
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
            override fun onReceive(c: Context, i: Intent) {
                val a = i.action ?: ""
                if (a == "android.media.VOLUME_CHANGED_ACTION" || a == "android.media.STREAM_MUTE_CHANGED_ACTION" ||
                    a == AudioManager.RINGER_MODE_CHANGED_ACTION || a == "android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION") { fireLevels(); return }
                refresh(); fire()
            }
        }
        // volume and brightness: sliders follow the hardware buttons / auto brightness at once
        private val levelListeners = ArrayList<Runnable>()
        private val levelObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { fireLevels() }
        }
        fun addLevel(r: Runnable) { if (!levelListeners.contains(r)) levelListeners.add(r) }
        fun removeLevel(r: Runnable) { levelListeners.remove(r) }
        private fun fireLevels() { for (r in ArrayList(levelListeners)) r.run() }

        fun autoBright(c: Context): Boolean = try { Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1 } catch (_: Throwable) { false }

        /** Auto brightness on / off. Tries the normal write, then the per user write (some ROMs refuse the first), and redraws every slider. */
        fun setAuto(c: Context, on: Boolean) {
            val v = if (on) 1 else 0
            try { Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, v) } catch (t: Throwable) { Log.w(TAG, "auto brightness write failed", t) }
            if (autoBright(c) != on) try {
                val m = Settings.System::class.java.getMethod("putIntForUser", android.content.ContentResolver::class.java, String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                m.invoke(null, c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, v, -2)
            } catch (t: Throwable) { Log.w(TAG, "auto brightness per-user write failed: ${t.cause ?: t}") }
            fireLevels()
            handler.postDelayed({ fireLevels() }, 250)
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
                    "android.intent.action.SIM_STATE_CHANGED", "android.intent.action.SERVICE_STATE",
                    "android.media.VOLUME_CHANGED_ACTION", "android.media.STREAM_MUTE_CHANGED_ACTION",
                    AudioManager.RINGER_MODE_CHANGED_ACTION, "android.media.INTERNAL_RINGER_MODE_CHANGED_ACTION"
                )) f.addAction(a)
                app.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
            } catch (t: Throwable) { Log.w(TAG, "live receiver failed", t) }
            try {
                val cr = app.contentResolver
                cr.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer)
                cr.registerContentObserver(Settings.Global.getUriFor("mobile_data"), true, observer)
                cr.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, observer)
                for (k in arrayOf(Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE, "screen_brightness_float"))
                    cr.registerContentObserver(Settings.System.getUriFor(k), false, levelObserver)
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
            try { app.contentResolver.unregisterContentObserver(levelObserver) } catch (_: Throwable) {}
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
                // network name of the joined Wi-Fi ("" = none). SystemUI may read it; quotes and the "unknown" placeholder are dropped.
                @Suppress("DEPRECATION")
                val raw = if (wifiOn) wm?.connectionInfo?.ssid.orEmpty() else ""
                ssid = if (raw == "<unknown ssid>") "" else raw.removeSurrounding("\"")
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

    /** Filled, rounded icons for the volume pills (Material-style shapes, drawn in a 24 unit box). kind: 0 speaker, 1 call, 2 bell, 3 alarm. */
    internal object OemIcons {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        fun draw(c: Canvas, kind: Int, cx: Float, cy: Float, size: Float, color: Int, level: Float = 1f) {
            val u = size / 24f
            c.save(); c.translate(cx - 12f * u, cy - 12f * u); c.scale(u, u)
            p.color = color; p.style = Paint.Style.FILL; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
            path.reset()
            when (kind) {
                0 -> {
                    path.moveTo(3f, 9f); path.lineTo(7f, 9f); path.lineTo(12f, 4.5f); path.lineTo(12f, 19.5f); path.lineTo(7f, 15f); path.lineTo(3f, 15f); path.close()
                    c.drawPath(path, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = 2.1f
                    if (level <= 0.001f) { c.drawLine(15.5f, 9.5f, 21f, 14.5f, p); c.drawLine(21f, 9.5f, 15.5f, 14.5f, p) }
                    else {
                        c.drawArc(RectF(8f, 8f, 18f, 16f), -50f, 100f, false, p)
                        if (level >= 0.5f) c.drawArc(RectF(5f, 4.5f, 21f, 19.5f), -50f, 100f, false, p)
                    }
                }
                1 -> {
                    path.moveTo(6.62f, 10.79f); path.cubicTo(8.06f, 13.62f, 10.38f, 15.93f, 13.21f, 17.38f); path.lineTo(15.41f, 15.18f)
                    path.cubicTo(15.68f, 14.91f, 16.08f, 14.82f, 16.43f, 14.94f); path.cubicTo(17.55f, 15.31f, 18.76f, 15.51f, 20f, 15.51f)
                    path.cubicTo(20.55f, 15.51f, 21f, 15.96f, 21f, 16.51f); path.lineTo(21f, 20f); path.cubicTo(21f, 20.55f, 20.55f, 21f, 20f, 21f)
                    path.cubicTo(10.61f, 21f, 3f, 13.39f, 3f, 4f); path.cubicTo(3f, 3.45f, 3.45f, 3f, 4f, 3f); path.lineTo(7.5f, 3f)
                    path.cubicTo(8.05f, 3f, 8.5f, 3.45f, 8.5f, 4f); path.cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.07f, 7.57f)
                    path.cubicTo(9.18f, 7.92f, 9.1f, 8.31f, 8.82f, 8.59f); path.lineTo(6.62f, 10.79f); path.close()
                    c.drawPath(path, p)
                }
                2 -> {
                    path.moveTo(12f, 22f); path.cubicTo(13.1f, 22f, 14f, 21.1f, 14f, 20f); path.lineTo(10f, 20f); path.cubicTo(10f, 21.1f, 10.9f, 22f, 12f, 22f); path.close()
                    path.moveTo(18f, 16f); path.lineTo(18f, 11f); path.cubicTo(18f, 7.93f, 16.36f, 5.36f, 13.5f, 4.68f); path.lineTo(13.5f, 4f)
                    path.cubicTo(13.5f, 3.17f, 12.83f, 2.5f, 12f, 2.5f); path.cubicTo(11.17f, 2.5f, 10.5f, 3.17f, 10.5f, 4f); path.lineTo(10.5f, 4.68f)
                    path.cubicTo(7.63f, 5.36f, 6f, 7.92f, 6f, 11f); path.lineTo(6f, 16f); path.lineTo(4f, 18f); path.lineTo(4f, 19f)
                    path.lineTo(20f, 19f); path.lineTo(20f, 18f); path.close()
                    c.drawPath(path, p)
                }
                else -> {
                    p.style = Paint.Style.STROKE; p.strokeWidth = 2.3f
                    c.drawCircle(12f, 13.2f, 7.4f, p)
                    c.drawLine(12f, 9.2f, 12f, 13.4f, p); c.drawLine(12f, 13.4f, 15f, 15.2f, p)
                    c.drawLine(3.4f, 6f, 6.6f, 3f, p); c.drawLine(20.6f, 6f, 17.4f, 3f, p)
                }
            }
            c.restore()
        }
    }

    /**
     * v94: the OEM slider colours, one place for every slider (pill, tall, panel): frosted track, pure white level, and an icon that is white on the
     * glass and dark grey where the level covers it (no orange sun / blue speaker any more).
     */
    private object SliderArt {
        val FILL = 0xFFFFFFFF.toInt()
        val TRACK = 0x38FFFFFF
        val INK = 0xFF4B505D.toInt()
        val ICON_OFF = 0xFFFFFFFF.toInt()
        /** The pill sliders in the shade keep coloured icons (sun / speaker / A / bell); only the expanded card uses [dual]. */
        val ORANGE = 0xFFFFA32B.toInt()
        val BLUE = 0xFF2F7BFF.toInt()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        /** Draws the icon in white, then again in dark inside [covered] (the part of the track the level fills). */
        fun dual(c: Canvas, covered: RectF?, icon: (Int) -> Unit) {
            icon(ICON_OFF)
            if (covered != null && covered.width() > 0f && covered.height() > 0f) { c.save(); c.clipRect(covered); icon(INK); c.restore() }
        }

        /** Sun, [s] = box size. */
        fun sun(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
            val u = s / 24f
            p.color = color; p.style = Paint.Style.FILL
            c.drawCircle(cx, cy, 5.2f * u, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * u; p.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 8) {
                val a = i * Math.PI / 4
                val x = Math.cos(a).toFloat() * u; val y = Math.sin(a).toFloat() * u
                c.drawLine(cx + x * 8f, cy + y * 8f, cx + x * 10.4f, cy + y * 10.4f, p)
            }
            p.style = Paint.Style.FILL
        }
    }

    private fun plateUnder(c: Canvas, r: RectF, st: Int, rad: Float, d: Float) {
        if (st == QsStyles.LEAF || st == QsStyles.GEM) { c.save(); c.clipPath(QsStyles.pathOf(st, r)); ShadeGlass.under(c, r, rad, d); c.restore() }
        else ShadeGlass.under(c, r, rad, d)
    }

    /** The glass shine over a tile plate. Neon and Candy have their own light; Leaf and Gem are clipped to their outline. */
    private fun plateGlass(c: Canvas, r: RectF, st: Int, rad: Float, d: Float) {
        if (st == QsStyles.NEON || st == QsStyles.CANDY) return
        if (st == QsStyles.LEAF || st == QsStyles.GEM) { c.save(); c.clipPath(QsStyles.pathOf(st, r)); GlassFx.draw(c, r, rad, d); c.restore() }
        else GlassFx.draw(c, r, rad, d)
    }

    private fun face(medium: Boolean) = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    // ---- the four sections ----

    // ------------------------------------------------------------------------------------------------------------------------------
    // v75o: tiles from the STOCK tile list, our own view
    // ------------------------------------------------------------------------------------------------------------------------------

    /** v75q: our own icon for the tiles whose stock drawable looks wrong when tinted (Wi-Fi) or is not the usual picture (mobile data). -1 = use the stock drawable. */
    private fun glyphFor(spec: String): Int {
        val s = spec.lowercase()
        return if (s == "wifi" || s == "internet") Glyph.WIFI else if (s == "cell") Glyph.DATA else -1
    }

    /**
     * v75q: the tile look, read live from Settings.System ([QsStyles]): `thunder_qs_style`, `thunder_qs_titles`, `thunder_qs_big_top`.
     * [stamp] goes up whenever one of them changed, so every view can tell if it has seen the latest.
     */
    /** `thunder_qs_tile_colors` = "spec|argb;spec|argb": the colour a tile takes while on. */
    private object TileColors {
        val map = HashMap<String, Int>()
        val choices = intArrayOf(0, 0xFF2F6BFF.toInt(), 0xFF30B85A.toInt(), 0xFF7C5CFF.toInt(), 0xFFFF4F8B.toInt(), 0xFFFF8A1F.toInt(), 0xFF12B5C9.toInt(), 0xFFFFFFFF.toInt())
        private var raw = ""
        fun read(cr: android.content.ContentResolver) {
            val now = try { Settings.System.getString(cr, StatusKeys.QS_TILE_COLORS) ?: "" } catch (_: Throwable) { "" }
            if (now == raw) return
            raw = now
            map.clear()
            for (part in now.split(';')) {
                val k = part.substringBeforeLast('|', "")
                val v = part.substringAfterLast('|').toIntOrNull() ?: continue
                if (k.isNotEmpty()) map[k] = v
            }
        }
        fun of(spec: String) = map[spec] ?: 0
        fun set(cr: android.content.ContentResolver, spec: String, color: Int) {
            if (color == 0) map.remove(spec) else map[spec] = color
            raw = map.entries.joinToString(";") { "${it.key}|${it.value}" }
            try { Settings.System.putString(cr, StatusKeys.QS_TILE_COLORS, raw) } catch (t: Throwable) { Log.w(TAG, "colour save failed", t) }
        }
    }

    private object QsCfg {
        var style = QsStyles.VIVO
        var titles = true
        var bigTop = true
        var glass = true
        var panelGlass = false
        /** v116 / v171: QS open motion: 0 off, 1 fly in, 2 water drop, 3 bloom, 4 cascade. */
        var motion = 2
        /** v180: tile tap effect: 0 off, 1 water drop, 2 liquid, 3 light, 4 sparks, 5 radar, 6 a different one each tap. */
        var tap = 1
        var glassType = 0
        /** v97: the stock shade blur gate is open (device supports it, cross window blur on, not switched off by the ROM's Blur tile / developer option). */
        var sysBlur = true
        /** The device can blur behind windows at all (CROSS_WINDOW_BLUR_SUPPORTED). */
        var blurSupported = true
        /** Is a blur really behind the sheet? Then the tint stays light; if not, the sheet brings a dense frosted base of its own. */
        fun blurShown() = blurSupported && sysBlur
        var stamp = 0
        fun plate() = QsStyles.plate(style)
        private fun sysBool(k: String): Boolean = try {
            Class.forName("android.os.SystemProperties").getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType).invoke(null, k, false) as Boolean
        } catch (_: Throwable) { false }
        /** Reads the blur state. Returns true when something changed. */
        private fun blurState(c: Context): Boolean {
            val sup = try { Class.forName("android.view.CrossWindowBlurListeners").getField("CROSS_WINDOW_BLUR_SUPPORTED").getBoolean(null) } catch (_: Throwable) { true }
            val cross = try { (c.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).isCrossWindowBlurEnabled } catch (_: Throwable) { true }
            val devOff = try { Settings.Global.getInt(c.contentResolver, "disable_window_blurs", 0) != 0 } catch (_: Throwable) { false }
            val stock = sup && cross && !devOff && !sysBool("persist.sysui.disableBlur")
            val ch = sup != blurSupported || stock != sysBlur
            blurSupported = sup; sysBlur = stock
            return ch
        }
        fun read(c: Context) {
            val cr = c.contentResolver
            val s = QsStyles.clamp(StatusKeys.int(cr, StatusKeys.QS_STYLE, QsStyles.VIVO))
            val t = StatusKeys.int(cr, StatusKeys.QS_TITLES, 1) != 0
            val b = StatusKeys.int(cr, StatusKeys.QS_BIG_TOP, 1) != 0
            val g = StatusKeys.int(cr, StatusKeys.QS_GLASS, 1) != 0
            if (g != glass) { glass = g; stamp++ }
            val pg = StatusKeys.int(cr, StatusKeys.QS_PANEL_GLASS, 0) != 0
            val gt = StatusKeys.int(cr, StatusKeys.QS_GLASS_TYPE, 0)
            if (pg != panelGlass || gt != glassType) { panelGlass = pg; glassType = gt; stamp++ }
            ShadeGlass.enabled = panelGlass
            tap = StatusKeys.int(cr, StatusKeys.QS_TAP, 1).coerceIn(0, 6)
            val om = StatusKeys.int(cr, StatusKeys.QS_MOTION, 2).coerceIn(0, 8)
            if (om != motion) { motion = om; stamp++ }
            if (blurState(c)) stamp++
            TileColors.read(cr)
            val look = StatusKeys.int(cr, "thunder_qs_icon_style", ThunderGlyphs.SOLID).coerceIn(0, ThunderGlyphs.STYLE_NAMES.size - 1)
            if (look != ThunderGlyphs.style) { ThunderGlyphs.style = look; stamp++ }
            if (s != style || t != titles || b != bigTop) { style = s; titles = t; bigTop = b; stamp++ }
        }
    }

    /** One tile of the Thunder layout: a stock tile spec ("internet", "bt", "flashlight", "custom(...)" ...) and its size in grid cells (1x1 .. 4x4). */
    private class Cell(val spec: String, var w: Int = 1, var h: Int = 1)

    /** What a tile shows right now. state: 0 unavailable, 1 off, 2 on (the stock Tile.STATE_*). Either [icon] (stock drawable) or [glyph] (our own line icon, built-in tiles). */
    private class TS(val label: String, val sub: String, val state: Int, val icon: Drawable?, val glyph: Int, val spec: String = "")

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
            return TS(label, sub, state, dr, glyphFor(spec), spec)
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
            return TS(names[i], if (on) "On" else "Off", if (on) 2 else 1, null, glyphs[i], spec)
        }
        fun click(spec: String) { val i = specs.indexOf(spec); if (i >= 0) Live.toggle(i) }
        fun longClick(spec: String) { val i = specs.indexOf(spec); if (i >= 0) Live.open(i) }
    }

    /** v133: the progress look shared by the media tile and the expanded player: a colour from the cover and a headlight beam. */
    private object MediaLook {
        private const val PLAIN = 0xFFF2F6FF.toInt()
        private var color = PLAIN
        private var of: Bitmap? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        /** A cone that is thin at the head of the level and opens backwards. Gaussian falloff on every side, so no edge and no grain. */
        private val shader by lazy {
            try {
                RuntimeShader("""
                    uniform float2 head;
                    uniform float start;
                    uniform float unit;
                    uniform float3 tint;
                    half4 main(float2 p) {
                        float back = max(head.x - p.x, 0.0) / unit;
                        float front = max(p.x - head.x, 0.0) / unit;
                        float dy = abs(p.y - head.y) / unit;
                        float spread = 3.0 + back * 0.17;
                        float a = exp(-(dy * dy) / (spread * spread))
                                * exp(-(back * back) / 12100.0)
                                * exp(-(front * front) / 14.0);
                        a += 0.22 * exp(-(back * back + front * front * 3.0 + dy * dy * 2.2) / 180.0);
                        a = min(a * 0.98, 1.0);
                        a *= 1.0 - smoothstep(22.0, 32.0, dy);
                        a *= smoothstep(start - 14.0 * unit, start + 14.0 * unit, p.x);
                        float3 col = mix(tint, float3(1.0), 0.35 * exp(-(back * back) / 300.0));
                        return half4(half3(col * a), half(a));
                    }
                """)
            } catch (t: Throwable) { Log.w(TAG, "beam shader failed", t); null }
        }

        /**
         * The most vivid colour of the cover. Faces and warm light fill many covers with the same skin orange, so those hues count for little;
         * a cover with no real colour gets a cool white-blue.
         */
        fun accent(): Int {
            val cover = Media.art
            if (cover === of) return color
            of = cover
            color = PLAIN
            if (cover == null) return color
            try {
                val soft = if (cover.config == Bitmap.Config.HARDWARE) cover.copy(Bitmap.Config.ARGB_8888, false) else cover
                val small = Bitmap.createScaledBitmap(soft, 48, 48, true)
                val hsv = FloatArray(3)
                // pass 1: vivid colours, skin counted low. pass 2 (nothing vivid): any clear tint the cover has
                for (pass in 0..1) {
                    val minS = if (pass == 0) 0.35f else 0.18f
                    val weight = FloatArray(24); val hue = FloatArray(24); val sat = FloatArray(24)
                    for (y in 0 until 48) for (x in 0 until 48) {
                        android.graphics.Color.colorToHSV(small.getPixel(x, y), hsv)
                        if (hsv[1] < minS || hsv[2] < 0.3f) continue
                        var w = hsv[1] * hsv[1] * hsv[2]
                        if (pass == 0 && hsv[0] in 8f..48f && hsv[1] < 0.8f) w *= 0.12f
                        val i = (hsv[0] / 15f).toInt().coerceIn(0, 23)
                        weight[i] += w; hue[i] += hsv[0] * w; sat[i] += hsv[1] * w
                    }
                    val best = weight.indices.maxByOrNull { weight[it] } ?: break
                    if (weight[best] >= (if (pass == 0) 6f else 5f)) {
                        color = android.graphics.Color.HSVToColor(floatArrayOf(hue[best] / weight[best], (sat[best] / weight[best]).coerceIn(0.55f, 0.82f), 1f))
                        break
                    }
                }
            } catch (t: Throwable) { Log.w(TAG, "cover colour failed", t) }
            return color
        }

        /** [color] mixed towards white by [f]. */
        fun lift(color: Int, f: Float): Int {
            fun ch(shift: Int): Int { val v = (color shr shift) and 0xFF; return (v + (255 - v) * f).toInt() shl shift }
            return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
        }

        /** Track, level and beam. [u] scales the beam. */
        fun bar(c: Canvas, r: RectF, f: Float, u: Float) {
            val h = r.height() / 2f
            val x = r.left + r.width() * f
            paint.shader = null; paint.color = 0x38FFFFFF
            c.drawRoundRect(r, h, h, paint)
            if (f <= 0f) return
            val tint = accent()
            paint.color = -1 // the paint alpha would dim the gradient
            paint.shader = LinearGradient(r.left, 0f, maxOf(x, r.left + 1f), 0f, tint, lift(tint, 0.5f), Shader.TileMode.CLAMP)
            c.drawRoundRect(r.left, r.top, x, r.bottom, h, h, paint)
            val glow = shader
            if (glow != null && c.isHardwareAccelerated) {
                glow.setFloatUniform("head", x, r.centerY())
                glow.setFloatUniform("start", r.left)
                glow.setFloatUniform("unit", u)
                glow.setFloatUniform("tint", ((tint shr 16) and 0xFF) / 255f, ((tint shr 8) and 0xFF) / 255f, (tint and 0xFF) / 255f)
                paint.shader = glow
                c.drawRect(r.left - 14f * u, r.centerY() - 34f * u, x + 18f * u, r.centerY() + 34f * u, paint)
            }
            paint.shader = null
        }
    }

    /** v75s: the media widget, a grid cell like a tile (spec [SPEC]). Reads and drives the active media session (SystemUI may do that). */
    private object Media {
        const val SPEC = "thunder_media"
        // v75t: the other split control centre widgets
        const val CONN = "thunder_conn"
        const val BRIGHT = "thunder_bright"
        const val VOLUME = "thunder_volume"
        val widgets = listOf(CONN, SPEC, BRIGHT, VOLUME)
        var title = ""
        var artist = ""
        var art: Bitmap? = null
        var playing = false
        private var ctl: MediaController? = null
        val controller get() = ctl

        private var token: Any? = null
        private val main = Handler(Looper.getMainLooper())
        var onChange: (() -> Unit)? = null
        private val cb = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { readMeta(metadata); onChange?.invoke() }
            override fun onPlaybackStateChanged(state: PlaybackState?) { playing = state?.state == PlaybackState.STATE_PLAYING; onChange?.invoke() }
        }

        /** Video apps put their hashtags in the title: show the words only (the raw title when nothing else is left). */
        private fun clean(raw: String): String = raw.replace(Regex("#\\p{L}[^\\s#]*"), " ")
            .replace(Regex("(\\s*[.~|_\u2022-]){2,}"), " ").replace(Regex("\\s+"), " ").trim(' ', '~', '|', '-').ifEmpty { raw }

        private fun readMeta(m: MediaMetadata?) {
            title = clean(m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "")
            artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
            val b = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            art = if (b != null && b.width > 800) Bitmap.createScaledBitmap(b, 800, maxOf(1, b.height * 800 / b.width), true) else b
        }

        /** Cheap to call every second: metadata (and the art bitmap) is read only when the session changes, later updates come by callback. */
        fun refresh(c: Context) {
            try {
                val sm = c.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val list = sm.getActiveSessions(null)
                val now = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
                playing = now?.playbackState?.state == PlaybackState.STATE_PLAYING
                if (now?.sessionToken == token) return
                ctl?.unregisterCallback(cb)
                ctl = now
                token = now?.sessionToken
                now?.registerCallback(cb, main)
                readMeta(now?.metadata)
            } catch (t: Throwable) { Log.w(TAG, "media read failed", t) }
        }

        /** 0 = previous, 1 = play / pause, 2 = next. Without a session the media key goes to the last player. */
        fun press(c: Context, i: Int) {
            try {
                val t = ctl?.transportControls
                if (t != null) {
                    when (i) { 0 -> t.skipToPrevious(); 2 -> t.skipToNext(); else -> if (playing) t.pause() else t.play() }
                } else {
                    val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val key = when (i) { 0 -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; 2 -> KeyEvent.KEYCODE_MEDIA_NEXT; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                }
            } catch (t: Throwable) { Log.w(TAG, "media key failed", t) }
        }

        /** The player's own like / shuffle button: the platform session has no shuffle call, apps publish both as custom actions. */
        fun custom(shuffle: Boolean): PlaybackState.CustomAction? = try {
            ctl?.playbackState?.customActions?.firstOrNull {
                val k = (it.action + " " + it.name).lowercase(Locale.US)
                if (shuffle) "shuffle" in k
                else listOf("like", "thumb", "heart", "favorite", "favourite").any { w -> w in k } &&
                    listOf("dislike", "thumbdown", "thumb_down", "thumbs_down", "thumb down", "thumbs down").none { w -> w in k }
            }
        } catch (t: Throwable) { null }

        /** Like without a custom action: a session that takes a heart / thumb rating. */
        fun canRate(): Boolean = ctl?.ratingType.let { it == Rating.RATING_HEART || it == Rating.RATING_THUMB_UP_DOWN }

        fun liked(): Boolean {
            val r = ctl?.metadata?.getRating(MediaMetadata.METADATA_KEY_USER_RATING) ?: return false
            return r.isRated && (if (r.ratingStyle == Rating.RATING_HEART) r.hasHeart() else r.isThumbUp)
        }

        fun extra(shuffle: Boolean) {
            try {
                val t = ctl?.transportControls ?: return
                val a = custom(shuffle)
                if (a == null && (shuffle || !canRate())) {
                    val len = duration()
                    if (len > 0) seek((position() + if (shuffle) 10_000L else -10_000L).coerceIn(0L, len))
                }
                else if (a != null) t.sendCustomAction(a, a.extras)
                else if (!shuffle && canRate()) t.setRating(if (ctl?.ratingType == Rating.RATING_HEART) Rating.newHeartRating(!liked()) else Rating.newThumbRating(!liked()))
            } catch (t: Throwable) { Log.w(TAG, "media action failed", t) }
        }

        /** The system's output switcher (speaker / earbuds / cast), the same dialog the stock media card opens. */
        fun output(c: Context) {
            try {
                val pkg = ctl?.packageName ?: return
                c.sendBroadcast(Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                    .setPackage("com.android.systemui").putExtra("package_name", pkg))
            } catch (t: Throwable) { Log.w(TAG, "media output failed", t) }
        }

        fun duration(): Long = ctl?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        fun position(): Long {
            val s = ctl?.playbackState ?: return 0L
            val moved = if (s.state == PlaybackState.STATE_PLAYING) ((android.os.SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0L
            return maxOf(0L, s.position + moved)
        }

        private var shown = 0.0
        private var shownAt = 0L
        private var seekHold = 0L
        private var shownTrack = ""

        /**
         * The position the bars draw. It runs on the frame clock and only leans towards what the player reports, so a late or slightly
         * older report never makes it jerk or step back. A real jump (seek, new track, loop) is taken at once.
         */
        private fun glide(): Double {
            val now = android.os.SystemClock.elapsedRealtime()
            val dt = (now - shownAt).coerceAtLeast(0L)
            shownAt = now
            val speed = if (playing) (ctl?.playbackState?.playbackSpeed ?: 1f).toDouble() else 0.0
            val track = title + "/" + duration()
            val target = position().toDouble()
            val run = shown + dt * speed
            shown = when {
                now < seekHold && track == shownTrack -> run // the player has not caught up with the seek yet
                track != shownTrack || dt > 1000L || !playing || kotlin.math.abs(target - run) > 1500.0 -> target
                else -> maxOf(shown, run + (target - run) * (dt / 600.0).coerceAtMost(1.0))
            }
            shownTrack = track
            return shown
        }

        fun progress(): Float { val len = duration(); return if (len > 0) (glide() / len).toFloat().coerceIn(0f, 1f) else 0f }

        fun seek(ms: Long) {
            try {
                ctl?.transportControls?.seekTo(ms) ?: return
                shown = ms.toDouble(); shownAt = android.os.SystemClock.elapsedRealtime(); seekHold = shownAt + 900L
            } catch (t: Throwable) { Log.w(TAG, "seek failed", t) }
        }

        /** The player's own screen; else its launcher entry (some apps publish no session screen); with no player, the default music app. */
        fun open(c: Context) {
            var opened = false
            try {
                ctl?.sessionActivity?.let { pi ->
                    val opts = android.app.ActivityOptions.makeBasic()
                    if (android.os.Build.VERSION.SDK_INT >= 34)
                        opts.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(c, 0, null, null, null, null, opts.toBundle())
                    opened = true
                }
            } catch (t: Throwable) { Log.w(TAG, "media open failed", t) }
            try {
                if (!opened) {
                    val pkg = ctl?.packageName
                    val i = if (pkg != null) c.packageManager.getLaunchIntentForPackage(pkg)
                        else Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
                    if (i == null) return
                    c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                val bar = c.getSystemService("statusbar") ?: return
                bar.javaClass.getMethod("collapsePanels").invoke(bar)
            } catch (t: Throwable) { Log.w(TAG, "media launch failed", t) }
        }
    }

    /** The three buttons of the connectivity box (v86): one wide Wi-Fi on top, mobile data and airplane below with a hairline between (first spec this ROM has). */
    private fun connSpecs(c: Context): List<String> = listOf(listOf("internet", "wifi"), listOf("cell", "data"), listOf("airplane", "plane"))
        .mapNotNull { alt -> alt.firstOrNull { Src.has(c, it) } }

    /** One front for both sources. */
    private object Src {
        fun stock(c: Context) = StockSrc.ok(c)
        fun defaults(c: Context): List<String> = if (stock(c)) StockSrc.current(c).keys.toList() else Builtin.specs
        fun all(c: Context): List<String> = Media.widgets + (if (stock(c)) StockSrc.all(c) else Builtin.specs)
        fun has(c: Context, spec: String): Boolean = if (spec in Media.widgets) true else if (stock(c)) StockSrc.has(c, spec) else Builtin.specs.contains(spec)
        fun state(c: Context, spec: String): TS? = if (spec in Media.widgets) TS("", "", 1, null, -1, spec) else (if (stock(c)) StockSrc.read(c, spec) else Builtin.state(spec))?.let { withSub(it) }
        /** v87: the second line of a big tile: the Wi-Fi name, else the ROM's own text, else On / Off. */
        private fun withSub(t: TS): TS {
            val key = t.spec.lowercase()
            val sub = when {
                key == "wifi" || key == "internet" -> when {
                    !Live.wifiOn -> "Off"
                    Live.ssid.isNotEmpty() -> Live.ssid
                    Live.wifiConnected -> "Connected"
                    else -> "Not connected"
                }
                t.sub.isNotEmpty() -> t.sub
                key in ACTION_TILES -> ""
                t.state == 2 -> "On"
                t.state == 1 -> "Off"
                else -> "Unavailable"
            }
            return TS(t.label, sub, t.state, t.icon, t.glyph, t.spec)
        }
        /** Tiles that only open something: no On / Off under them. */
        private val ACTION_TILES = setOf("controls", "wallet", "alarm", "qr_code_scanner")
        fun click(c: Context, spec: String, v: View) { if (stock(c)) StockSrc.click(c, spec, v) else Builtin.click(spec) }
        fun longClick(c: Context, spec: String, v: View) { if (stock(c)) StockSrc.longClick(c, spec, v) else Builtin.longClick(spec) }
        fun listen(c: Context, specs: Collection<String>, on: Boolean) { if (stock(c)) StockSrc.listen(c, specs.filter { it !in Media.widgets } + (if (specs.contains(Media.CONN)) connSpecs(c) else emptyList()), on) }
        fun release(c: Context, keep: Set<String>) { if (stock(c)) StockSrc.release(keep) }
    }

    /** `thunder_qs_layout` = "spec|w|h;spec|w|h;..." (order = order on screen), "" = default (the stock list, all 1x1), "none" = nothing. */
    private object Layout {
        const val KEY = "thunder_qs_layout"
        const val KEY_SPLIT = "thunder_qs_layout_cc"
        fun load(c: Context, split: Boolean = false): ArrayList<Cell> {
            val out = ArrayList<Cell>()
            val raw = try { Settings.System.getString(c.contentResolver, if (split) KEY_SPLIT else KEY) } catch (_: Throwable) { null }
            if (split && raw.isNullOrEmpty()) {
                // OriginOS order: connectivity box + media, two pills beside two tall sliders, then round tiles
                fun first(vararg a: String) = a.firstOrNull { Src.has(c, it) }
                val pillA = first("dnd", "modes")
                val pillB = first("controls", "flashlight", "torch")
                out.add(Cell(Media.CONN, 2, 2)); out.add(Cell(Media.SPEC, 2, 2))
                if (pillA != null) out.add(Cell(pillA, 2, 1))
                out.add(Cell(Media.BRIGHT, 1, 2)); out.add(Cell(Media.VOLUME, 1, 2))
                if (pillB != null) out.add(Cell(pillB, 2, 1))
                val used = listOf("internet", "wifi", "cell", "data", "bt", "airplane", "plane") + listOfNotNull(pillA, pillB)
                for (sp in Src.defaults(c)) if (sp !in used) out.add(Cell(sp, 1, 1))
                return out
            }
            if (raw.isNullOrEmpty()) {
                for (s in Src.defaults(c)) out.add(Cell(s, 1, 1))
                if (QsCfg.bigTop) bigTop(out)
                return out
            }
            if (raw == "none") return out
            for (part in raw.split(';')) {
                val f = part.split('|')
                if (f.size < 3 || f[0].isEmpty()) continue
                out.add(Cell(f[0], (f[1].toIntOrNull() ?: 1).coerceIn(1, 4), (f[2].toIntOrNull() ?: 1).coerceIn(1, 4)))
            }
            return out
        }
        /** The first Wi-Fi and the first mobile data tile become two big (2x1) tiles on top, like the vivo control centre. */
        private fun bigTop(list: ArrayList<Cell>) {
            val wifi = list.firstOrNull { it.spec == "wifi" || it.spec == "internet" }
            val cell = list.firstOrNull { it.spec == "cell" || it.spec == "data" }
            var at = 0
            for (t in listOf(wifi, cell)) {
                if (t == null) continue
                list.remove(t); list.add(at++, t)
                t.w = 2; t.h = 1
            }
        }

        fun save(c: Context, cells: List<Cell>, split: Boolean = false) {
            val s = if (cells.isEmpty()) "none" else cells.joinToString(";") { "${it.spec}|${it.w}|${it.h}" }
            try { Settings.System.putString(c.contentResolver, if (split) KEY_SPLIT else KEY, s) } catch (t: Throwable) { Log.w(TAG, "layout save failed", t) }
        }
        fun reset(c: Context, split: Boolean = false) { try { Settings.System.putString(c.contentResolver, if (split) KEY_SPLIT else KEY, "") } catch (_: Throwable) {} }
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
        /** v75q: the round reset button of the plate style editor ("Customise" header). */
        var onReset: () -> Unit = {}
        private val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 28f * ctx.resources.displayMetrics.scaledDensity; typeface = face(true) }
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 22f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 13f * sp; typeface = face(false) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.onGlass }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.onGlass; textSize = 14f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        private val a = GlassBox(pal, d, 20f)
        private val b = GlassBox(pal, d, 20f)
        private val day = SimpleDateFormat("EEEE", Locale.getDefault())
        private val date = SimpleDateFormat("d MMMM", Locale.getDefault())
        private val clockP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 46f * sp; typeface = face(true) }
        private val midP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 15f * sp; typeface = face(true) }
        private val dm = SimpleDateFormat("d MMM", Locale.getDefault())
        private val dw = SimpleDateFormat("EEE", Locale.getDefault())
        private var downOn = 0 // 1 = edit button, 2 = gear
        /** v75p: the quick settings side of the split shade shows a big clock and a two line date (like the vivo control centre). */
        var big = false
            set(v) { field = v; invalidate() }
        /** The tile edit button is only there when the quick settings are on screen. */
        var canEdit = true
            set(v) { field = v; invalidate() }
        var editing = false
            set(v) { field = v; invalidate() }
        private val s get() = 40f * d
        /** v75q: plate styles edit like the vivo "Customise" page: big title, round reset + check buttons. */
        private val custom get() = big && editing
        private fun editW() = if (editing && !custom) 76f * d else s
        private fun layoutBoxes() {
            val t = (height - s) / 2f
            b.layout(width - s, t, width.toFloat(), t + s)
            val ew = editW()
            a.layout(width - s - 10f * d - ew, t, width - s - 10f * d, t + s)
        }
        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
            val now = Date()
            if (custom) {
                c.drawText("Customise", 0f, height / 2f + titleP.textSize * 0.34f, titleP)
                layoutBoxes()
                a.color = pal.glass; b.color = pal.glass
                a.draw(c); b.draw(c)
                Glyph.draw(c, Glyph.RESET, width - s - 10f * d - s / 2f, height / 2f, 20f * d, ink)
                Glyph.draw(c, Glyph.CHECK, width - s / 2f, height / 2f, 20f * d, ink)
                return
            }
            if (big) {
                val tf = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "H:mm" else "h:mm", Locale.getDefault())
                val t = tf.format(now)
                c.drawText(t, 0f, height / 2f + clockP.textSize * 0.36f, clockP)
                val x = clockP.measureText(t) + 12f * d
                c.drawText(dm.format(now), x, height / 2f - 2f * d, midP)
                c.drawText(dw.format(now), x, height / 2f + 16f * d, sub)
            } else {
                c.drawText(day.format(now), 0f, height / 2f - 1f * d, text)
                c.drawText(date.format(now), 0f, height / 2f + 17f * d, sub)
            }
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
                    if (custom) {
                        // right button = done, left button = reset
                        if (on == 2 && hitGear(e.x, e.y)) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onEdit() }
                        if (on == 1 && hitEdit(e.x, e.y)) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); onReset() }
                        return on != 0
                    }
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
        /** v75p: false on the split quick settings side (the big clock of the header is there instead). */
        var showClock = true
            set(v) { field = v; invalidate() }

        /** x range (view coordinates) of the camera cutout at the top, null = none. */
        private fun cutout(): Pair<Float, Float>? {
            return try {
                val dc = rootWindowInsets?.displayCutout ?: return null
                val loc = IntArray(2)
                getLocationInWindow(loc)
                val r = dc.boundingRectTop
                if (r.width() > 0 && r.height() > 0) Pair((r.left - loc[0]).toFloat(), (r.right - loc[0]).toFloat()) else null
            } catch (_: Throwable) { null }
        }

        private class It(val w: Float, val draw: (Canvas, Float, Float) -> Unit)

        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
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
            val clockW = if (showClock) time.measureText(t) else 0f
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
            if (showClock) c.drawText(t, 0f, cy + time.textSize * 0.35f, time)
            val cx = if (showClock) clockW + 10f * d else 0f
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

    private fun place(list: List<Cell>, pageRows: Int = 0, cols: Int = 4): ArrayList<P> {
        val occ = ArrayList<BooleanArray>()
        val out = ArrayList<P>()
        for (cell in list) {
            val w = cell.w.coerceIn(1, 4)
            val h = cell.h.coerceIn(1, if (pageRows > 0) minOf(4, pageRows) else 4)
            var r = 0
            var done = false
            while (!done) {
                // paged: a tile never straddles two pages
                if (pageRows > 0 && (r % pageRows) + h > pageRows) r = (r / pageRows + 1) * pageRows
                while (occ.size < r + h) occ.add(BooleanArray(cols))
                for (col in 0..(cols - w)) {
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
        private val baseGap = 10f * d
        private var gap = baseGap
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f * sp; typeface = face(false); textAlign = Paint.Align.CENTER }
        private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * sp; typeface = face(false) }
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f * sp; typeface = face(true); color = pal.sub }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * sp; typeface = face(true); color = pal.text; textAlign = Paint.Align.CENTER }
        private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val note = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * sp; typeface = face(false); color = pal.sub; textAlign = Paint.Align.CENTER }
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        // v75q: plate styles. The grid draws its own glass cards: [cardBox] behind the tiles (paged: behind the pages), [cardBox2] behind the
        // available tiles of the editor. [head] = the big Wi-Fi / mobile data tiles above the card (paged mode only).
        private val cardBox = GlassBox(pal, d, 28f)
        private val cardBox2 = GlassBox(pal, d, 28f)
        private val cardR = RectF()
        private val head = ArrayList<Cell>()
        private val headRects = ArrayList<RectF>()
        private var headH = 0f
        private var gridEnd = 0f
        private var divY = 0f
        private var card2Top = 0f
        private var card2Bottom = 0f
        private var padX = 0f
        private var padY = 0f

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

        // v75p: plate style (split quick settings side): rounded icon plates + label, 3 rows per page, swipe between pages
        /** v75s: true on the quick settings side of the split shade: its own tile layout, 4 rows on tall screens. */
        /** Single shade: first stage is one row of five (eight in landscape), [open] 0..1 grows it into the paged rows. */
        var compact = false
            set(v) {
                if (field == v) return
                field = v
                pageX = 0f; pageNo = 0
                relayout(width); requestLayout(); invalidate()
            }
        var open = 0f
            private set
        /** Height the second stage adds (what a finger has to travel). */
        var travel = 0f
            private set
        fun setOpen(v: Float) {
            val n = v.coerceIn(0f, 1f)
            if (n == open) return
            open = n
            if (n < 1f) { anim?.cancel(); pageX = 0f; pageNo = 0 }
            relayout(width); requestLayout(); invalidate()
        }
        private val smallRects = java.util.IdentityHashMap<Cell, RectF>()

        /** How far above the grid the page may scroll (the header's room), and who moves the header with it. */
        var lead: () -> Float = { 0f }
        /** v116: the open motion of the skin, null = off. [originX] / [originY] = where the grid rests on screen. */
        var motion: OpenMotion? = null
        var originX = 0f
        var originY = 0f

        /** Draws what rests at [r] (grid coordinates, shown shifted by [sx] / [sy]) where the open motion has it right now. */
        private inline fun moved(c: Canvas, r: RectF, sx: Float, sy: Float, draw: () -> Unit) {
            val m = motion
            if (m == null || editing) { draw(); return }
            val cx = originX + r.centerX() - sx
            val cy = originY + r.centerY() - sy
            val p = m.progress(cx, cy)
            if (p == 1f) { draw(); return }
            val a = (255 * m.alpha(p)).toInt()
            if (a == 0) return
            val n = c.save()
            c.translate(m.offsetX(cx, cy, p), m.offsetY(cy, p))
            c.scale(m.scale(p), m.scale(p), r.centerX(), r.centerY())
            // room for the tile's glow and name
            if (a < 255) c.saveLayerAlpha(r.left - 16f * d, r.top - 16f * d, r.right + 16f * d, r.bottom + 32f * d, a)
            draw()
            c.restoreToCount(n)
        }
        var onScrolled: ((Float) -> Unit)? = null
        private val edgeFade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        var split = false
            set(v) {
                if (field == v) return
                field = v
                pageX = 0f; pageNo = 0
                if (active) { cells = Layout.load(context, v); Media.refresh(context); rebuild() }
                requestLayout(); invalidate()
            }
        /** Landscape: eight columns of smaller cells instead of four huge ones. */
        private val land get() = resources.displayMetrics.let { it.widthPixels > it.heightPixels }
        private val cols get() = if (land) 8 else 4
        private val pageRows get() = if (land) 2 else if (split && resources.displayMetrics.heightPixels / d >= 840f) 4 else 3
        private var pages = 1
        private var pageX = 0f
        /** 1 while the pager tiles are drawn, 0 for the big tiles above them. */
        private var inPager = 0f
        private var pageNo = 0
        private var plateS = 0f
        private var rowH = 0f
        private var lastX = 0f
        private var anim: android.animation.ValueAnimator? = null
        private val dcache = java.util.WeakHashMap<Drawable, Drawable>()
        var styled = false
            set(v) {
                if (field == v) return
                field = v
                pageX = 0f; pageNo = 0
                relayout(width)
                requestLayout(); invalidate()
            }
        private val plated get() = styled && !editing

        // touch
        private var mode = 0 // 0 idle, 1 pressing, 2 scrolling, 3 dragging, 4 resizing
        private var downX = 0f
        private var downY = 0f
        private var lastY = 0f
        private var hitP = -1
        private var hitTray = -1
        private var hitKind = 0 // 1 tile, 2 remove badge, 3 handle, 4 tray tile, 5 reset, 6 big tile (head), 7 chevron of a big tile
        private var sel: Cell? = null
        private var dragCell: Cell? = null
        private var dragX = 0f
        private var dragY = 0f
        private var offX = 0f
        private var offY = 0f
        private var changed = false
        private var pressed: Cell? = null

        private var sliding = false
        private val sliderHold = Runnable {
            if (mode != 6 || sliding) return@Runnable
            mode = 0
            val p = placed.getOrNull(hitP) ?: return@Runnable
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val at = IntArray(2); getLocationOnScreen(at)
            onExpand?.invoke(p.cell.spec, RectF(rects[hitP]).apply { offset(at[0].toFloat(), at[1] - scroll) })
        }

        /** v176: Wi-Fi and mobile data open our own expand card instead of the stock page. */
        private fun expandNet(spec: String, r: RectF, scrolled: Float): Boolean {
            val open = onExpand ?: return false
            if (!NetPanel.handles(spec)) return false
            val at = IntArray(2); getLocationOnScreen(at)
            open(spec, RectF(r).apply { offset(at[0].toFloat(), at[1] - scrolled) })
            return true
        }

        private val longPress = Runnable {
            if (mode != 1) return@Runnable
            val p = placed.getOrNull(hitP)
            if (!editing) {
                if (p != null && hitKind == 1) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    mode = 0; pressed = null
                    if (p.cell.spec == Media.SPEC) {
                        val at = IntArray(2); getLocationOnScreen(at)
                        onExpand?.invoke(Media.SPEC, RectF(rects[hitP]).apply { offset(at[0].toFloat(), at[1] - scroll) })
                    } else {
                        val spec = if (p.cell.spec == Media.CONN) connAt(hitP) ?: return@Runnable else p.cell.spec
                        if (!expandNet(spec, rects[hitP], scroll.toFloat())) Src.longClick(context, spec, this)
                    }
                    invalidate()
                } else if (hitKind == 6 || hitKind == 7) {
                    val hc = head.getOrNull(hitP)
                    if (hc != null) {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        mode = 0; pressed = null
                        if (!expandNet(hc.spec, headRects[hitP], 0f)) Src.longClick(context, hc.spec, this)
                        invalidate()
                    }
                }
            } else if (p != null && hitKind == 1) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                mode = 3; dragCell = p.cell; sel = p.cell
                offX = downX - rects[hitP].left; offY = downY + scroll - rects[hitP].top
                dragX = downX; dragY = downY
                parent?.requestDisallowInterceptTouchEvent(true)
                lift = 1f; liftV = 0f; lastTarget = null
                removeCallbacks(edger); postOnAnimation(edger)
                invalidate()
            }
        }

        private fun cell(i: Int) = placed.getOrNull(i)

        // ---- edit mode motion: every rect glides to its layout place ----
        private class Glide(val r: RectF) { val v = FloatArray(4) }
        private val glides = HashMap<String, Glide>()
        private var frameAt = 0L
        private var frameDt = 0.016f
        private var moving = false
        private var lift = 1f
        private var liftV = 0f
        private var lastTarget: Cell? = null
        private var sizeX = 0f
        private var sizeY = 0f

        private fun beginFrame() {
            val now = System.nanoTime()
            frameDt = if (frameAt == 0L) 0.016f else minOf(0.034f, (now - frameAt) / 1e9f)
            frameAt = now
            moving = false
        }
        private fun endFrame() { if (moving) postInvalidateOnAnimation() else frameAt = 0L }

        private fun glideTo(key: String, to: RectF): RectF {
            val g = glides.getOrPut(key) { Glide(RectF(to)) }
            val x = floatArrayOf(g.r.left, g.r.top, g.r.right, g.r.bottom)
            val t = floatArrayOf(to.left, to.top, to.right, to.bottom)
            for (i in 0..3) {
                var left = frameDt
                while (left > 0f) { val h = minOf(left, 0.004f); g.v[i] += (480f * (t[i] - x[i]) - 39f * g.v[i]) * h; x[i] += g.v[i] * h; left -= h }
                if (kotlin.math.abs(t[i] - x[i]) < 0.5f && kotlin.math.abs(g.v[i]) < 12f) { x[i] = t[i]; g.v[i] = 0f } else moving = true
            }
            g.r.set(x[0], x[1], x[2], x[3])
            return g.r
        }

        // ---- scrolling: fling, rubber band, spring back ----
        private var tracker: android.view.VelocityTracker? = null
        private fun maxScroll() = maxOf(0f, contentH - height)
        // v158: our own physics: the fling slows down smoothly, past an end a spring takes over with the speed it arrived with
        private var flinging = false
        private var speed = 0f
        private var flingAt = 0L
        private val flinger = object : Runnable {
            override fun run() {
                if (!flinging) return
                val now = System.nanoTime()
                var left = if (flingAt == 0L) 1f / 120f else ((now - flingAt) / 1e9f).coerceIn(0f, 0.032f)
                flingAt = now
                val max = maxScroll()
                while (left > 0f) {
                    val h = minOf(left, 0.004f)
                    val past = if (scroll < 0f) scroll else if (scroll > max) scroll - max else 0f
                    speed += if (past != 0f) (-320f * past - 33f * speed) * h else -2.2f * speed * h
                    scroll += speed * h
                    left -= h
                }
                val inside = scroll > -0.5f && scroll < max + 0.5f
                if (inside && Math.abs(speed) < 14f * d) { flinging = false; scroll = scroll.coerceIn(0f, max) }
                invalidate()
                if (flinging) postOnAnimation(this)
            }
        }
        private fun stopFling() { removeCallbacks(flinger); flinging = false }
        private fun release(vy: Float) {
            removeCallbacks(flinger)
            speed = -vy
            flingAt = 0L
            flinging = true
            postOnAnimation(flinger)
        }

        /** While a tile is dragged near the top or bottom: scroll every frame, faster nearer the edge. */
        private val edger = object : Runnable {
            private var at = 0L
            override fun run() {
                if (mode != 3) { at = 0L; return }
                val now = System.nanoTime()
                val dt = if (at == 0L) 0.016f else minOf(0.034f, (now - at) / 1e9f)
                at = now
                val zone = 64f * d
                val depth = if (dragY < zone) -((zone - dragY) / zone) else if (dragY > height - zone) (dragY - height + zone) / zone else 0f
                if (depth != 0f) {
                    val before = scroll
                    scroll += depth.coerceIn(-1f, 1f) * 620f * d * dt
                    clampScroll()
                    if (scroll != before) { reorder(); invalidate() }
                }
                postOnAnimation(this)
            }
        }

        // ---- data ----

        /** Called when the skin turns on / off: the tiles listen while it is shown. */
        fun setActive(on: Boolean) {
            if (active == on) return
            active = on
            if (on) {
                shown.clear(); stamp.clear(); levelAt.clear()
                openAt = android.os.SystemClock.uptimeMillis(); springs.clear()
                Media.onChange = { invalidate() }
                QsCfg.read(context)
                Media.refresh(context)
                if (!editing) cells = Layout.load(context, split)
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
            QsCfg.read(context)
            Media.refresh(context)
            if (!editing) {
                cells = Layout.load(context, split)
                Src.listen(context, cells.map { it.spec }, true)
            }
            rebuild()
            invalidate()
        }

        fun setEditing(on: Boolean) {
            if (editing == on) return
            glides.clear(); frameAt = 0L; stopFling(); removeCallbacks(edger)
            if (on) {
                cells = Layout.load(context, split)
                editing = true
                sel = null
                tray = computeTray()
                Src.listen(context, cells.map { it.spec } + tray, true)
            } else {
                editing = false
                sel = null; dragCell = null
                Layout.save(context, cells, split)
                tray = ArrayList()
                Src.release(context, (cells.map { it.spec } + (if (split) connSpecs(context) else emptyList())).toSet())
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
            if (split) conn = connSpecs(context)
            relayout(width)
        }

        private fun relayout(w: Int) {
            if (w <= 0) return
            padX = if (styled) 14f * d else 0f
            gap = if (split) 12f * d else baseGap
            padY = if (styled) 14f * d else 0f
            cellS = (w - 2f * padX - (cols - 1) * gap) / cols
            if (land) {
                // small enough that three rows fit the short screen; the grid is centred in what is left
                cellS = minOf(cellS, maxOf(60f * d, resources.displayMetrics.heightPixels * 0.19f))
                padX = (w - cols * cellS - (cols - 1) * gap) / 2f
            }
            head.clear(); headRects.clear(); headH = 0f
            if (plated) {
                plateS = cellS * 0.74f
                rowH = plateS + (if (QsCfg.titles) 34f else 14f) * d
                val vg = 2f * d
                val body = ArrayList(vis)
                // the big Wi-Fi / mobile data tiles (2x1 at the front of the list) sit above the card, like the vivo control centre
                if (QsCfg.bigTop) while (head.size < 2 && body.isNotEmpty() && body[0].w == 2 && body[0].h == 1 && body[0].spec != Media.SPEC) head.add(body.removeAt(0))
                if (head.isNotEmpty()) {
                    val th = 62f * d
                    val tw = (w - gap) / 2f
                    for (i in head.indices) { val l = i * (tw + gap); headRects.add(RectF(l, 0f, l + tw, th)) }
                    headH = th + 10f * d
                }
                placed = place(body, pageRows, cols)
                rects.clear()
                var maxRow = 0
                var maxPage = 0
                for (p in placed) {
                    val pg = p.row / pageRows
                    val rr = p.row % pageRows
                    val hh = minOf(p.cell.h, pageRows)
                    val l = pg * w + padX + p.col * (cellS + gap)
                    val t = headH + padY + rr * (rowH + vg)
                    rects.add(RectF(l, t, l + p.cell.w * cellS + (p.cell.w - 1) * gap, t + hh * rowH + (hh - 1) * vg))
                    maxRow = maxOf(maxRow, rr + hh); maxPage = maxOf(maxPage, pg)
                }
                pages = maxPage + 1
                pageNo = pageNo.coerceIn(0, pages - 1)
                gridH = if (maxRow == 0) 0f else maxRow * rowH + (maxRow - 1) * vg
                trayRects.clear()
                val oldp = contentH
                val hp = if (maxRow == 0) maxOf(0f, headH - 10f * d) else headH + padY + gridH + (if (pages > 1) 28f * d else 12f * d)
                contentH = hp
                smallRects.clear()
                if (compact) {
                    val n = if (land) 8 else 5
                    val first = body.filter { it.w == 1 && it.h == 1 }.take(n)
                    val g = 4f * d
                    val cw = (w - 2f * padX - (n - 1) * g) / n
                    val top = headH + padY
                    for ((i, cl) in first.withIndex()) smallRects[cl] = RectF(padX + i * (cw + g), top, padX + i * (cw + g) + cw, top + rowH)
                    val small = if (first.isEmpty()) contentH else top + rowH + 8f * d
                    travel = maxOf(0f, hp - small)
                    if (open <= 0f) {
                        placed = ArrayList(first.mapIndexed { i, cl -> P(cl, i, 0) })
                        rects.clear(); for (cl in first) rects.add(RectF(smallRects[cl]!!))
                        pages = 1
                    }
                    contentH = small + (hp - small) * open
                }
                cardR.set(0f, headH, w.toFloat(), contentH)
                cardBox.layout(cardR.left, cardR.top, cardR.right, cardR.bottom)
                if (kotlin.math.abs(oldp - contentH) > 0.5f) requestLayout()
                pageX = pageX.coerceIn(0f, (pages - 1) * w.toFloat())
                scroll = 0f
                return
            }
            pages = 1; pageX = 0f; pageNo = 0
            placed = place(vis, 0, cols)
            rects.clear()
            // plate style editor: a line of help text above the first card
            val topOff = if (styled) 30f * d else 0f
            var rows = 0
            for (p in placed) {
                val l = padX + p.col * (cellS + gap)
                val t = topOff + padY + p.row * (cellS + gap)
                rects.add(RectF(l, t, l + p.cell.w * cellS + (p.cell.w - 1) * gap, t + p.cell.h * cellS + (p.cell.h - 1) * gap))
                rows = maxOf(rows, p.row + p.cell.h)
            }
            gridH = if (rows == 0) 0f else rows * cellS + (rows - 1) * gap
            gridEnd = topOff + padY + gridH
            var h = gridEnd
            trayRects.clear()
            resetRect.setEmpty()
            if (editing) {
                val trayTop0: Float
                if (styled) {
                    cardR.set(0f, topOff, w.toFloat(), gridEnd + padY)
                    cardBox.layout(cardR.left, cardR.top, cardR.right, cardR.bottom)
                    divY = cardR.bottom + 24f * d
                    card2Top = divY + 14f * d
                    trayTop0 = card2Top + padY
                } else trayTop0 = gridEnd + 18f * d + 26f * d
                trayTop = trayTop0
                for (i in tray.indices) {
                    val l = padX + (i % cols) * (cellS + gap)
                    val t = trayTop + (i / cols) * (cellS + gap)
                    trayRects.add(RectF(l, t, l + cellS, t + cellS))
                }
                val trayRows = (tray.size + cols - 1) / cols
                val trayEnd = trayTop + (if (trayRows == 0) 0f else trayRows * cellS + (trayRows - 1) * gap)
                if (styled) {
                    card2Bottom = maxOf(trayEnd + padY, card2Top + 56f * d)
                    cardBox2.layout(0f, card2Top, w.toFloat(), card2Bottom)
                    h = card2Bottom + 14f * d
                } else {
                    h = trayEnd + 14f * d
                    resetRect.set(w - 72f * d, gridEnd + 18f * d - 2f * d, w.toFloat(), gridEnd + 18f * d + 26f * d)
                }
            }
            val old = contentH
            contentH = h
            if (kotlin.math.abs(old - h) > 1f) requestLayout()
            if (mode != 2 && !flinging) clampScroll()
        }

        private fun clampScroll() { scroll = scroll.coerceIn(0f, maxOf(0f, contentH - height)) }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            relayout(w)
            // v75p: no half-screen cap any more (it cut the last tile row); the notifications take what is left
            val cap = if (plated) Float.MAX_VALUE else resources.displayMetrics.heightPixels * 0.68f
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
            ShadeGlass.host = this
            if (plated) { drawPaged(c); return }
            c.save()
            val bleed = 12f * d
            val scrolls = contentH > height + 1f
            val up = if (split && !editing) lead() else 0f
            val over = if (scrolls) scroll.coerceIn(0f, up) else 0f
            onScrolled?.invoke(over)
            val top = if (scrolls) -over else -bleed
            val bottom = height + if (scrolls) 0f else bleed
            // soft edges only where something is actually hidden past them
            val fadeTop = if (scrolls) (scroll / (24f * d)).coerceIn(0f, 1f) * 28f * d else 0f
            val fadeBottom = if (scrolls) ((contentH - height - scroll) / (24f * d)).coerceIn(0f, 1f) * 28f * d else 0f
            val layer = if (fadeTop > 0.5f || fadeBottom > 0.5f) c.saveLayer(-bleed, top, width + bleed, bottom, null) else -1
            c.save()
            c.clipRect(-bleed, top, width + bleed, bottom)
            c.translate(0f, -scroll)
            ShadeGlass.dy = -scroll
            beginFrame()
            var card1 = cardR
            if (editing && styled) {
                // vivo "Customise" look: help line, a glass card with the tiles, a divider, a second card with the tiles that can be added
                c.drawText("Hold and drag to rearrange tiles", width / 2f, 19f * d, note)
                card1 = glideTo("#card1", cardR)
                cardBox.layout(card1.left, card1.top, card1.right, card1.bottom)
                cardBox.draw(c)
                val c2 = glideTo("#card2", RectF(0f, card2Top, width.toFloat(), card2Bottom))
                cardBox2.layout(c2.left, c2.top, c2.right, c2.bottom)
                cardBox2.draw(c)
            }
            for (i in placed.indices) {
                val p = placed[i]
                if (p.cell === dragCell) { drawTile(c, glideTo("#ghost", rects[i]), p.cell.w, p.cell.h, null, false, true); continue }
                val r = if (editing) glideTo(p.cell.spec, rects[i]) else rects[i]
                if (r.bottom < scroll - 40f * d || r.top > scroll + height + 40f * d) continue
                drawTile(c, r, p.cell.w, p.cell.h, st(p.cell.spec), p.cell === sel && editing, false)
                if (editing) drawBadges(c, r, p.cell === sel)
                if (!editing && p.cell === pressed) { fill.color = 0x22FFFFFF; c.drawRoundRect(rects[i], 22f * d, 22f * d, fill) }
            }
            if (editing) {
                if (styled) {
                    val msg = "Hold and drag to add tiles"
                    val half = note.measureText(msg) / 2f + 12f * d
                    stroke.color = 0x40FFFFFF; stroke.strokeWidth = d
                    c.drawLine(padX + 8f * d, card1.bottom + 20f * d, width / 2f - half, card1.bottom + 20f * d, stroke)
                    c.drawLine(width / 2f + half, card1.bottom + 20f * d, width - padX - 8f * d, card1.bottom + 20f * d, stroke)
                    c.drawText(msg, width / 2f, card1.bottom + 24f * d, note)
                    if (tray.isEmpty()) c.drawText("Every tile is already on the panel", width / 2f, card2Top + 32f * d, note)
                } else {
                    title.color = pal.sub
                    c.drawText("Available tiles", 2f * d, gridEnd + 18f * d + 17f * d, title)
                    fill.color = pal.glass
                    c.drawRoundRect(resetRect, 14f * d, 14f * d, fill)
                    c.drawText("Reset", (resetRect.left + resetRect.right) / 2f, resetRect.centerY() + 4f * d, chip)
                    if (tray.isEmpty()) { title.color = pal.sub; c.drawText("Every tile is already on the panel", 2f * d, trayTop + 18f * d, title) }
                }
                for (i in tray.indices) {
                    val r = glideTo(tray[i], trayRects[i])
                    if (r.bottom < scroll - 40f * d || r.top > scroll + height + 40f * d) continue
                    drawTile(c, r, 1, 1, st(tray[i]), false, false)
                    // a small plus
                    badge.color = 0xFF2F6BFF.toInt()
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
                // the tile sticks to the finger; its glide starts here when it is let go
                glides.getOrPut(dc.spec) { Glide(RectF(r)) }.let { it.r.set(r); it.v.fill(0f) }
                var left = frameDt
                while (left > 0f) { val step = minOf(left, 0.004f); liftV += (600f * (1.08f - lift) - 30f * liftV) * step; lift += liftV * step; left -= step }
                if (kotlin.math.abs(1.08f - lift) > 0.002f) moving = true
                c.save()
                c.scale(lift, lift, r.centerX(), r.centerY())
                drawTile(c, r, dc.w, dc.h, st(dc.spec), true, false)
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
            if (layer >= 0) {
                if (fadeTop > 0.5f) {
                    edgeFade.shader = LinearGradient(0f, top, 0f, top + fadeTop, 0, -1, Shader.TileMode.CLAMP)
                    c.drawRect(-bleed, top, width + bleed, top + fadeTop, edgeFade)
                }
                if (fadeBottom > 0.5f) {
                    edgeFade.shader = LinearGradient(0f, bottom - fadeBottom, 0f, bottom, -1, 0, Shader.TileMode.CLAMP)
                    c.drawRect(-bleed, bottom - fadeBottom, width + bleed, bottom, edgeFade)
                }
                c.restoreToCount(layer)
            }
            c.restore()
            ShadeGlass.dy = 0f
            if (colorable()) drawColorBar(c)
            endFrame()
        }

        private fun drawPaged(c: Canvas) {
            for (i in head.indices) drawTile(c, headRects[i], 2, 1, st(head[i].spec), false, false, head[i] === pressed)
            if (placed.isEmpty()) return
            moved(c, cardR, 0f, 0f) { cardBox.draw(c) }
            c.save()
            // flying tiles start outside the card: no clip until they have landed
            if (motion?.let { !it.running && it.progress(0f, 0f) == 1f } != false) c.clipRect(cardR)
            c.translate(-pageX, 0f)
            inPager = 1f
            ShadeGlass.dx = -pageX
            for (i in placed.indices) {
                val r0 = rects[i]
                if (r0.right < pageX || r0.left > pageX + width) continue
                val p = placed[i]
                // a wide one-row tile is as tall as a plate, not as the whole row (plate + name)
                var r = if (p.cell.h == 1 && p.cell.w > 1) RectF(r0.left, r0.top, r0.right, r0.top + plateS) else r0
                var fadeIn = -1
                if (compact && open > 0f && open < 1f) {
                    val from = smallRects[p.cell]
                    if (from != null) r = RectF(from.left + (r.left - from.left) * open, from.top + (r.top - from.top) * open,
                        from.right + (r.right - from.right) * open, from.bottom + (r.bottom - from.bottom) * open)
                    else fadeIn = c.saveLayerAlpha(r.left - 8f * d, r.top - 8f * d, r.right + 8f * d, r.bottom + 8f * d, (255 * open).toInt())
                }
                drawTile(c, r, p.cell.w, p.cell.h, st(p.cell.spec), false, false, p.cell === pressed)
                if (fadeIn >= 0) c.restoreToCount(fadeIn)
            }
            c.restore()
            inPager = 0f
            ShadeGlass.dx = 0f
            if (pages > 1 && (!compact || open >= 1f)) {
                val cy = cardR.bottom - 14f * d
                val total = (pages - 1) * 14f * d
                val x0 = width / 2f - total / 2f
                val pos = pageX / maxOf(1, width)
                for (i in 0 until pages) {
                    val f = 1f - minOf(1f, kotlin.math.abs(pos - i))
                    badge.color = ((90 + (165 * f).toInt()) shl 24) or 0x00FFFFFF
                    c.drawCircle(x0 + i * 14f * d, cy, (3f + 1.2f * f) * d, badge)
                }
            }
        }

        private fun snap(target: Int) {
            anim?.cancel()
            val t = target.coerceIn(0, pages - 1)
            pageNo = t
            val a = android.animation.ValueAnimator.ofFloat(pageX, t * width.toFloat())
            a.duration = 220
            a.addUpdateListener { pageX = it.animatedValue as Float; invalidate() }
            anim = a
            a.start()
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

        private fun privateCopy(src: Drawable): Drawable {
            val hit = dcache[src]
            if (hit != null) return hit
            var cp: Drawable? = null
            try { cp = src.constantState?.newDrawable()?.mutate() } catch (_: Throwable) {}
            val out = cp ?: src
            if (dcache.size > 80) dcache.clear()
            dcache[src] = out
            return out
        }

        fun drawIcon(c: Canvas, ts: TS, cx: Float, cy: Float, size: Float, color: Int) {
            // v87: Thunder icons for the common tiles, then the older line glyphs, then the stock drawable
            // v91: live on / off motion
            val on = ts.state == 2
            val name = ThunderGlyphs.nameFor(ts.spec, ts.label)
            val t = IconMotion.progress(ts.spec, on)
            if (t < 1f) {
                val u = size / 24f
                c.save()
                c.translate(cx - 12f * u, cy - 12f * u); c.scale(u, u)
                IconMotion.whole(c, name, on, t)
                c.scale(1f / u, 1f / u); c.translate(12f * u - cx, 12f * u - cy)
                drawStill(c, ts, name, on, t, cx, cy, size, color)
                c.restore()
                postInvalidateOnAnimation()
            } else drawStill(c, ts, name, on, t, cx, cy, size, color)
        }

        private fun drawStill(c: Canvas, ts: TS, name: String?, on: Boolean, t: Float, cx: Float, cy: Float, size: Float, color: Int) {
            if (name != null) { ThunderGlyphs.draw(c, name, on, cx, cy, size, color, t = t); return }
            if (ts.glyph >= 0) {
                ink.color = color
                Glyph.draw(c, ts.glyph, cx, cy, size, ink)
                return
            }
            val src = ts.icon
            // the stock drawable is shared with the stock tile: tint / resize a private copy
            val dr = if (src == null) null else privateCopy(src)
            if (dr != null) {
                dr.setBounds((cx - size / 2f).toInt(), (cy - size / 2f).toInt(), (cx + size / 2f).toInt(), (cy + size / 2f).toInt())
                dr.setTint(color)
                dr.draw(c)
            } else {
                // never an empty tile: a ring with the first letter
                ink.color = color
                ink.style = Paint.Style.STROKE; ink.strokeWidth = 1.6f * d
                c.drawCircle(cx, cy, size * 0.46f, ink)
                ink.style = Paint.Style.FILL; ink.textAlign = Paint.Align.CENTER; ink.textSize = size * 0.5f; ink.typeface = face(true)
                c.drawText(ts.label.trim().take(1).uppercase().ifEmpty { "?" }, cx, cy + size * 0.18f, ink)
                ink.textAlign = Paint.Align.LEFT
            }
        }

        /**
         * v75q: a tile in one of the plate styles ([QsStyles]). 1x1 = a plate (circle / rounded square / ...) with the name under it (name off
         * with "Show tile titles" off); wider or taller = a glass tile with a round icon, the name, and for one row a chevron (tap = switch,
         * chevron / long press = the details page).
         */
        /** Centres of previous / play / next inside a media cell (same numbers for drawing and touch). */
        private fun mediaButtons(r: RectF, w: Int, h: Int): List<Pair<Float, Float>> {
            val tall = r.height() > 100f * d
            val y = when {
                tall && w >= 4 -> r.bottom - 34f * d
                tall -> r.bottom - 27f * d
                w >= 4 -> r.centerY()
                else -> r.top + r.height() * 0.6f
            }
            // wide tiles keep the buttons in the column right of the art
            val from = if (tall && w >= 4) r.left + r.height() - 12f * d else if (!tall && w >= 4) r.right - r.width() * 0.42f else r.left
            val step = (r.right - from) / 3f
            return List(3) { Pair(from + step * (it + 0.5f), y) }
        }

        private fun tapMedia(i: Int) {
            val p = placed.getOrNull(i) ?: return
            val r = rects[i]
            // a one-row widget is drawn only as tall as a plate (see drawPaged)
            val box = if (plated && p.cell.h == 1) RectF(r.left, r.top, r.right, r.top + plateS) else r
            val x = downX + (if (plated) pageX else 0f)
            val y = downY + scroll
            // 1x1 and the empty state have no buttons: the whole tile opens the player
            val hit = if (p.cell.w < 2 || Media.controller == null) -1
                else mediaButtons(box, p.cell.w, p.cell.h).indexOfFirst { Math.hypot((x - it.first).toDouble(), (y - it.second).toDouble()) < 26f * d }
            if (hit >= 0) Media.press(context, hit) else Media.open(context)
        }

        private var mediaPkg: String? = null
        private var mediaApp: Drawable? = null
        private fun playerIcon(): Drawable? {
            val pkg = Media.controller?.packageName
            if (pkg != mediaPkg) {
                mediaPkg = pkg
                mediaApp = try { pkg?.let { context.packageManager.getApplicationIcon(it) } } catch (t: Throwable) { null }
            }
            return mediaApp
        }

        private fun badge(c: Canvas, right: Float, top: Float, size: Float) {
            val icon = playerIcon() ?: return
            icon.setBounds((right - size).toInt(), top.toInt(), right.toInt(), (top + size).toInt())
            icon.draw(c)
        }

        /** The cover, cropped to fill [box] with round corners. [fadeFrom] / [fadeTo] (fractions of the height) let it run out into the glass. */
        private fun cover(c: Canvas, art: Bitmap, box: RectF, rad: Float, alpha: Int, fadeFrom: Float = 1f, fadeTo: Float = 1f) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val k = maxOf(box.width() / art.width, box.height() / art.height)
            val m = Matrix()
            m.setScale(k, k)
            m.postTranslate(box.centerX() - art.width * k / 2f, box.centerY() - art.height * k / 2f)
            p.shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
            p.alpha = alpha
            if (fadeFrom >= 1f) { c.drawRoundRect(box, rad, rad, p); return }
            val save = c.saveLayer(box, null)
            c.drawRoundRect(box, rad, rad, p)
            val mask = Paint()
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            mask.shader = LinearGradient(0f, box.top + box.height() * fadeFrom, 0f, box.top + box.height() * fadeTo, -1, 0, Shader.TileMode.CLAMP)
            c.drawRect(box, mask)
            c.restoreToCount(save)
        }

        private fun drawMedia(c: Canvas, r: RectF, w: Int, h: Int, selected: Boolean) {
            val pt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val white = pal.onGlass
            val rad = minOf(QsStyles.radiusFrac(QsCfg.style) * minOf(r.width(), r.height()), 36f * d)
            val empty = Media.controller == null
            val art = if (empty) null else Media.art
            val tint = MediaLook.accent()
            val tall = r.height() > 100f * d
            val wide = w >= 4
            val title = Media.title.ifEmpty { "Unknown" }
            val artist = Media.artist.ifEmpty { "Media" }

            pt.color = pal.glass
            ShadeGlass.under(c, r, rad, d)
            c.drawRoundRect(r, rad, rad, pt)
            // the background: the cover itself on the small square and tall tiles, a wash of its colour on the wide ones
            if (art != null && w < 4 && tall) cover(c, art, r, rad, 255, 0.34f, 0.86f)
            else if (art != null && w < 2) cover(c, art, r, rad, 255)
            else if (art != null && w < 4) cover(c, art, r, rad, 0x70)
            else if (!empty) {
                pt.color = -1
                pt.shader = LinearGradient(r.left, r.top, r.right, r.bottom, (tint and 0x00FFFFFF) or 0x4A000000, (tint and 0x00FFFFFF) or 0x10000000, Shader.TileMode.CLAMP)
                c.drawRoundRect(r, rad, rad, pt)
                pt.shader = null
            }
            GlassFx.draw(c, r, rad, d)
            pt.style = Paint.Style.STROKE
            pt.strokeWidth = if (selected) 2f * d else d
            pt.color = if (selected) white else pal.strokeB
            c.drawRoundRect(r, rad, rad, pt)
            pt.style = Paint.Style.FILL

            fun note(cx: Float, cy: Float, s: Float) {
                pt.color = white
                c.drawCircle(cx - s * 0.18f, cy + s * 0.25f, s * 0.17f, pt)
                c.drawRect(cx - s * 0.07f, cy - s * 0.4f, cx + s * 0.03f, cy + s * 0.25f, pt)
                c.drawRect(cx - s * 0.07f, cy - s * 0.4f, cx + s * 0.32f, cy - s * 0.24f, pt)
            }
            fun disc(cx: Float, cy: Float, radius: Float) {
                pt.color = 0x26FFFFFF
                c.drawCircle(cx, cy, radius, pt)
                note(cx, cy, radius * 1.1f)
            }
            fun line(s: String, x: Float, y: Float, maxW: Float, size: Float, bold: Boolean, color: Int, center: Boolean) {
                pt.color = color; pt.textSize = size * sp; pt.typeface = face(bold)
                pt.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
                pt.setShadowLayer(3f * d, 0f, d, 0x59000000)
                c.drawText(ellipsize(s, pt, maxW), x, y, pt)
                pt.clearShadowLayer()
                pt.textAlign = Paint.Align.LEFT
            }

            if (w < 2) {
                if (art == null) note(r.centerX(), r.centerY(), r.width() * 0.5f)
                return
            }

            if (empty) {
                if (tall) {
                    val cy = r.centerY() - 24f * d
                    disc(r.centerX(), cy, 30f * d)
                    line("Nothing playing", r.centerX(), cy + 56f * d, r.width() - 20f * d, 14f, true, white, true)
                    line("Tap to open music", r.centerX(), cy + 75f * d, r.width() - 20f * d, 12f, false, pal.onSub, true)
                } else {
                    val radius = r.height() / 2f - 12f * d
                    val cx = r.left + 14f * d + radius
                    disc(cx, r.centerY(), radius)
                    val tx = cx + radius + 11f * d
                    line("Nothing playing", tx, r.centerY() - 2f * d, r.right - tx - 8f * d, 13f, true, white, false)
                    line("Tap to open", tx, r.centerY() + 15f * d, r.right - tx - 8f * d, 11f, false, pal.onSub, false)
                }
                return
            }

            var bar: RectF? = null
            var times = false
            when {
                tall && !wide -> {
                    badge(c, r.right - 12f * d, r.top + 12f * d, 24f * d)
                    line(title, r.centerX(), r.bottom - 82f * d, r.width() - 28f * d, 15f, true, white, true)
                    line(artist, r.centerX(), r.bottom - 65f * d, r.width() - 28f * d, 12f, false, pal.onSub, true)
                    bar = RectF(r.left + 18f * d, r.bottom - 54f * d, r.right - 18f * d, r.bottom - 50f * d)
                }
                tall -> {
                    val s = r.height() - 24f * d
                    val box = RectF(r.left + 12f * d, r.top + 12f * d, r.left + 12f * d + s, r.top + 12f * d + s)
                    val corner = maxOf(14f * d, rad - 10f * d)
                    if (art != null) cover(c, art, box, corner, 255) else { pt.color = 0x26FFFFFF; c.drawRoundRect(box, corner, corner, pt); note(box.centerX(), box.centerY(), s * 0.5f) }
                    badge(c, box.right - 8f * d, box.top + 8f * d, 24f * d)
                    val tx = box.right + 16f * d
                    line(title, tx, r.top + 40f * d, r.right - tx - 16f * d, 17f, true, white, false)
                    line(artist, tx, r.top + 61f * d, r.right - tx - 16f * d, 13f, false, pal.onSub, false)
                    bar = RectF(tx, r.bottom - 86f * d, r.right - 18f * d, r.bottom - 82f * d)
                    times = true
                }
                wide -> {
                    val s = r.height() - 16f * d
                    val box = RectF(r.left + 8f * d, r.top + 8f * d, r.left + 8f * d + s, r.top + 8f * d + s)
                    val corner = maxOf(10f * d, rad - 8f * d)
                    if (art != null) cover(c, art, box, corner, 255) else { pt.color = 0x26FFFFFF; c.drawRoundRect(box, corner, corner, pt); note(box.centerX(), box.centerY(), s * 0.6f) }
                    val tx = box.right + 11f * d
                    val maxW = r.right - r.width() * 0.42f - tx - 4f * d
                    line(title, tx, r.centerY() - 8f * d, maxW, 13f, true, white, false)
                    line(artist, tx, r.centerY() + 8f * d, maxW, 11f, false, pal.onSub, false)
                    bar = RectF(tx, r.centerY() + 18f * d, tx + maxW, r.centerY() + 21f * d)
                }
                else -> {
                    line(title, r.centerX(), r.top + r.height() * 0.27f, r.width() - 24f * d, 12f, true, white, true)
                    bar = RectF(r.left + 20f * d, r.bottom - 9f * d, r.right - 20f * d, r.bottom - 6f * d)
                }
            }

            val len = Media.duration()
            if (len > 0) bar?.let {
                c.save()
                c.clipPath(Path().apply { addRoundRect(r, rad, rad, Path.Direction.CW) })
                MediaLook.bar(c, it, Media.progress(), d * (if (tall) 0.55f else 0.35f))
                c.restore()
                if (times) {
                    fun time(ms: Long) = String.format(Locale.US, "%02d:%02d", ms / 60000, ms / 1000 % 60)
                    line(time(Media.position().coerceAtMost(len)), it.left, it.bottom + 15f * d, it.width() / 2f, 11f, false, pal.onSub, false)
                    pt.textSize = 11f * sp
                    line(time(len), it.right - pt.measureText(time(len)), it.bottom + 15f * d, it.width() / 2f, 11f, false, pal.onSub, false)
                }
                if (Media.playing) postInvalidateDelayed(32L)
            }

            val u = (if (tall) 7.5f else 6.5f) * d
            for ((i, b) in mediaButtons(r, w, h).withIndex()) {
                val (x, y) = b
                if (i == 1) {
                    pt.color = (tint and 0x00FFFFFF) or 0x73000000
                    c.drawCircle(x, y, if (tall) 20f * d else minOf(16f * d, r.height() * 0.27f), pt)
                }
                pt.color = white
                val path = Path()
                fun tri(left: Float, dir: Float) { path.moveTo(left, y - u); path.lineTo(left + dir * u * 1.35f, y); path.lineTo(left, y + u); path.close() }
                when (i) {
                    0 -> { tri(x + u * 0.8f, -1f); c.drawRoundRect(x - u, y - u, x - u * 0.65f, y + u, d, d, pt) }
                    2 -> { tri(x - u * 0.8f, 1f); c.drawRoundRect(x + u * 0.65f, y - u, x + u, y + u, d, d, pt) }
                    else -> if (Media.playing) {
                        c.drawRoundRect(x - u * 0.75f, y - u, x - u * 0.2f, y + u, d, d, pt)
                        c.drawRoundRect(x + u * 0.2f, y - u, x + u * 0.75f, y + u, d, d, pt)
                    } else tri(x - u * 0.5f, 1f)
                }
                c.drawPath(path, pt)
            }
        }

        private val states = HashMap<String, TS?>()
        private var statesAt = 0L
        private fun st(spec: String): TS? {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - statesAt > 150L) { states.clear(); statesAt = now }
            if (!states.containsKey(spec)) states[spec] = Src.state(context, spec)
            return states[spec]
        }
        private var conn: List<String> = emptyList()
        private val ccPaint = Paint()
        private val ccPath = Path()
        var onExpand: ((String, RectF) -> Unit)? = null
        private val levels = HashMap<String, Float>()
        private val levelAt = HashMap<String, Long>()

        /** Volume button / auto brightness changed: read the sliders again now. */
        fun levelsChanged() { levelAt.clear(); invalidate() }

        private fun isSlider(spec: String) = spec == Media.BRIGHT || spec == Media.VOLUME
        private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // v75u: the fill glides to its value (also from empty each time the panel opens)
        private val shown = HashMap<String, Float>()
        private val stamp = HashMap<String, Long>()
        private var dragLevel = 0f

        private fun level(spec: String): Float = try {
            if (spec == Media.BRIGHT) Live.brightness(context) else audio.getStreamVolume(3) / maxOf(1, audio.getStreamMaxVolume(3)).toFloat()
        } catch (_: Throwable) { 0.5f }

        private fun glide(spec: String): Float {
            val held = mode == 6 && placed.getOrNull(hitP)?.cell?.spec == spec
            val now = android.os.SystemClock.uptimeMillis()
            if (!held && now - (levelAt[spec] ?: 0L) > 250L) { levels[spec] = level(spec).coerceIn(0f, 1f); levelAt[spec] = now }
            val target = if (held) dragLevel else levels[spec] ?: 0f
            if (!held && shown.containsKey(spec) && kotlin.math.abs(target - (shown[spec] ?: 0f)) > 0.05f) SliderFx.fire("tall:$spec", QsCfg.tap)
            val dt = (now - (stamp[spec] ?: now)).coerceIn(0L, 32L).toFloat()
            stamp[spec] = now
            val from = shown[spec] ?: 0f
            var v = from + (target - from) * (1f - kotlin.math.exp(-maxOf(dt, 8f) / (if (held) 45f else 110f)))
            if (kotlin.math.abs(target - v) < 0.003f) v = target else postInvalidateOnAnimation()
            shown[spec] = v
            return v
        }

        /** A finger on a tall slider: the top of the cell is 100 %. */
        private fun slide(x: Float, y: Float, last: Boolean) {
            val p = placed.getOrNull(hitP) ?: return
            val r = rects[hitP]
            val v = (if (p.cell.w > p.cell.h) (x - r.left) / r.width() else (r.bottom - (y + scroll)) / r.height()).coerceIn(0f, 1f)
            levels[p.cell.spec] = v; levelAt[p.cell.spec] = android.os.SystemClock.uptimeMillis()
            dragLevel = v
            SliderFx.fire("tall:${p.cell.spec}", QsCfg.tap)
            try {
                if (p.cell.spec == Media.BRIGHT) Live.setBrightness(v.coerceAtLeast(0.04f), last)
                else audio.setStreamVolume(3, Math.round(v * audio.getStreamMaxVolume(3)), 0)
            } catch (t: Throwable) { Log.w(TAG, "slider failed", t) }
            invalidate()
        }

        /** The connectivity box button under the finger (2 x 2). */
        private fun connAt(i: Int): String? {
            val r = rects.getOrNull(i) ?: return null
            val n = if (downY + scroll <= r.centerY()) 0 else if (downX > r.centerX()) 2 else 1
            return connSpecs(context).getOrNull(n)
        }

        /** v75t: the split control centre; v75u: plates, corners and icon colours come from the chosen tile style, like the single page. */
        private fun drawCc(c: Canvas, r: RectF, w: Int, h: Int, ts: TS, selected: Boolean) {
            val pt = ccPaint.apply { reset(); isAntiAlias = true }
            val white = pal.onGlass
            val st = QsCfg.style
            val on = ts.state == 2
            val accent = QsStyles.accent(ts.spec)
            fun radFor(b: RectF) = minOf(QsStyles.radiusFrac(st) * minOf(b.width(), b.height()), 36f * d)
            pt.textAlign = Paint.Align.LEFT
            fun ring(b: RectF, rad: Float) {
                if (!selected) return
                pt.style = Paint.Style.STROKE; pt.strokeWidth = 2f * d; pt.color = white
                if (st == QsStyles.LEAF || st == QsStyles.GEM) c.drawPath(QsStyles.pathOf(st, b), pt) else c.drawRoundRect(b, rad, rad, pt)
                pt.style = Paint.Style.FILL
            }
            fun box(b: RectF, rad: Float) {
                mark(b, rad)
                pt.style = Paint.Style.FILL
                pt.color = if (st == QsStyles.NEON) 0x14FFFFFF else pal.glass
                if (st != QsStyles.NEON) ShadeGlass.under(c, b, rad, d)
                c.drawRoundRect(b, rad, rad, pt)
                if (st == QsStyles.NEON) { pt.style = Paint.Style.STROKE; pt.strokeWidth = 1.4f * d; pt.color = 0x73FFFFFF; c.drawRoundRect(b, rad, rad, pt); pt.style = Paint.Style.FILL }
                else GlassFx.draw(c, b, rad, d)
                ring(b, rad)
            }
            /** A tile plate with its icon, exactly the style of the single page. */
            fun key(t: TS, b: RectF) {
                val lit = t.state == 2
                val acc = QsStyles.accent(t.spec)
                QsStyles.onColor = TileColors.of(t.spec)
                markStyle(b, st)
                plateUnder(c, b, st, minOf(QsStyles.radiusFrac(st) * b.height(), b.height() / 2f), d)
                QsStyles.drawPlate(c, b, st, lit, acc, d, pt)
                pt.style = Paint.Style.FILL
                val rad = minOf(QsStyles.radiusFrac(st) * b.width(), b.width() / 2f)
                plateGlass(c, b, st, rad, d)
                val col = QsStyles.ink(st, lit, acc)
                drawIcon(c, t, b.centerX(), b.centerY(), b.width() * 0.44f, if (t.state == 0) (col and 0x00FFFFFF) or (0x80 shl 24) else col)
            }

            /** Bold styles colour a lit big tile as a whole. */
            fun tint(rad: Float) {
                if (!on || st == QsStyles.VIVO) return
                pt.style = Paint.Style.FILL; pt.color = ((if (QsStyles.onColor != 0) QsStyles.onColor else accent) and 0x00FFFFFF) or (0x59 shl 24)
                c.drawRoundRect(r, rad, rad, pt)
            }

            if (ts.spec == Media.CONN) {
                box(r, radFor(r))
                if (w < 2) { for (i in 0..3) { pt.color = white; c.drawCircle(r.centerX() + (if (i % 2 == 0) -1 else 1) * 9f * d, r.centerY() + (if (i < 2) -1 else 1) * 9f * d, 6f * d, pt) }; return }
                val half = r.width() * 0.19f
                val pad = r.width() * 0.09f
                // top: one wide Wi-Fi plate with its icon and name
                conn.getOrNull(0)?.let { wifiSpec ->
                    val t = st(wifiSpec) ?: return@let
                    val cy = r.top + r.height() * 0.28f
                    val b = RectF(r.left + pad, cy - half, r.right - pad, cy + half)
                    val lit = t.state == 2
                    val acc = QsStyles.accent(t.spec)
                    QsStyles.onColor = TileColors.of(t.spec)
                    plateUnder(c, b, st, minOf(QsStyles.radiusFrac(st) * b.height(), b.height() / 2f), d)
                    QsStyles.drawPlate(c, b, st, lit, acc, d, pt)
                    pt.style = Paint.Style.FILL
                    plateGlass(c, b, st, minOf(QsStyles.radiusFrac(st) * b.height(), b.height() / 2f), d)
                    val col = QsStyles.ink(st, lit, acc)
                    val ic = if (t.state == 0) (col and 0x00FFFFFF) or (0x80 shl 24) else col
                    drawIcon(c, t, b.left + b.height() * 0.5f, b.centerY(), b.height() * 0.44f, ic)
                    pt.style = Paint.Style.FILL; pt.textSize = 14f * sp; pt.typeface = face(true); pt.textAlign = Paint.Align.LEFT
                    pt.color = if (lit && st == QsStyles.VIVO && !QsStyles.light) 0xFF1C1F26.toInt() else if (lit) col else white
                    val tx = b.left + b.height() * 0.5f + b.height() * 0.22f + 10f * d
                    val room = b.right - tx - 10f * d
                    c.drawText(ellipsize(t.label, pt, room), tx, b.centerY() - 2f * d, pt)
                    pt.color = (pt.color and 0x00FFFFFF) or (0xB3 shl 24); pt.textSize = 11.5f * sp; pt.typeface = face(false)
                    c.drawText(ellipsize(t.sub, pt, room), tx, b.centerY() + 14f * d, pt)
                }
                // bottom: mobile data and airplane, a hairline between them
                for (i in 1..2) {
                    val spec = conn.getOrNull(i) ?: continue
                    val t = st(spec) ?: continue
                    val cx = r.left + r.width() * (if (i == 1) 0.28f else 0.72f)
                    val cy = r.top + r.height() * 0.72f
                    key(t, RectF(cx - half, cy - half, cx + half, cy + half))
                }
                // horizontal hairline in the centre, between the Wi-Fi plate and the bottom row
                pt.style = Paint.Style.FILL; pt.color = 0x47FFFFFF
                val hy = r.centerY()
                c.drawRoundRect(r.left + pad * 1.4f, hy - 0.6f * d, r.right - pad * 1.4f, hy + 0.6f * d, d, d, pt)
                return
            }
            if (isSlider(ts.spec)) {
                val single = w == 1 && h == 1
                drawTall(c, r, ts.spec, selected, if (single) 0f else glide(ts.spec), !single && h >= w, single)
                return
            }
            if (h >= 2) {
                // tall / big card: icon on top, name below
                box(r, radFor(r)); tint(radFor(r))
                val cd = minOf(r.width() - 16f * d, 56f * d)
                key(ts, RectF(r.left + (if (w == 1) (r.width() - cd) / 2f else 12f * d), r.top + 10f * d, 0f, 0f).apply { right = left + cd; bottom = top + cd })
                pt.style = Paint.Style.FILL; pt.color = white; pt.textSize = (if (w == 1) 11f else 14f) * sp; pt.typeface = face(true)
                pt.textAlign = if (w == 1) Paint.Align.CENTER else Paint.Align.LEFT
                val lines = wrap(ts.label, pt, r.width() - 12f * d, 2)
                val tx = if (w == 1) r.centerX() else r.left + 14f * d
                val subH = if (ts.sub.isEmpty()) 0f else 15f * d
                var y = r.bottom - 12f * d - subH - (lines.size - 1) * (pt.textSize + 2f * d)
                for (l in lines) { c.drawText(l, tx, y, pt); y += pt.textSize + 2f * d }
                if (ts.sub.isNotEmpty()) {
                    pt.color = pal.onSub; pt.textSize = (if (w == 1) 10f else 12f) * sp; pt.typeface = face(false)
                    c.drawText(ellipsize(ts.sub, pt, r.width() - 12f * d), tx, r.bottom - 10f * d, pt)
                }
                return
            }
            if (w >= 2 && h == 1) {
                box(r, radFor(r)); tint(radFor(r))
                val cd = r.height() - 24f * d
                val b = RectF(r.left + 12f * d, r.top + 12f * d, r.left + 12f * d + cd, r.top + 12f * d + cd)
                key(ts, b)
                pt.color = white; pt.textSize = 13f * sp; pt.typeface = face(true)
                val room = r.right - b.right - 20f * d
                val tx = b.right + 10f * d
                val lines = wrap(ts.label, pt, room, if (ts.sub.isEmpty()) 2 else 1)
                if (ts.sub.isEmpty()) {
                    for ((i, l) in lines.withIndex()) c.drawText(l, tx, r.centerY() + 5f * d + (i - (lines.size - 1) / 2f) * 16f * d, pt)
                } else {
                    c.drawText(ellipsize(ts.label, pt, room), tx, r.centerY() - 2f * d, pt)
                    pt.color = pal.onSub; pt.textSize = 11.5f * sp; pt.typeface = face(false)
                    c.drawText(ellipsize(ts.sub, pt, room), tx, r.centerY() + 14f * d, pt)
                }
                return
            }
            val titles = QsCfg.titles && w == 1 && h == 1
            val size = minOf(r.width(), r.height() - (if (titles) 18f * d else 0f))
            val top = if (titles) r.top else r.centerY() - size / 2f
            val b = RectF(r.centerX() - size / 2f, top, r.centerX() + size / 2f, top + size)
            key(ts, b)
            ring(b, minOf(QsStyles.radiusFrac(st) * size, size / 2f))
            if (titles) {
                pt.style = Paint.Style.FILL; pt.color = pal.text; pt.textSize = 11f * sp; pt.typeface = face(false); pt.textAlign = Paint.Align.CENTER
                c.drawText(ellipsize(ts.label, pt, r.width() - 2f * d), r.centerX(), r.bottom - 3f * d, pt)
            }
        }

        private fun autoBright() = Live.autoBright(context)

        /** A tall capsule slider: glass track, white fill, icon white on the glass and dark on the level ([SliderArt]). */
        fun drawTall(c: Canvas, r: RectF, spec: String, selected: Boolean, v: Float, vertical: Boolean, iconOnly: Boolean, inset: Float = 0.09f, shine: Float = 1f, colored: Boolean = true) {
            val pt = ccPaint.apply { reset(); isAntiAlias = true }
            val bright = spec == Media.BRIGHT
            val ix = if (vertical) r.width() * inset else 0f
            val iy = if (!vertical && !iconOnly) r.height() * inset else 0f
            val b = RectF(r.left + ix, r.top + iy, r.right - ix, r.bottom - iy)
            val rad = minOf(b.width(), b.height()) / 2f
            pt.color = if (pal.night) SliderArt.TRACK else 0x80343D52.toInt()   // frosted glass track, not black
            if (shine >= 1f) ShadeGlass.under(c, b, rad, d)
            c.drawRoundRect(b, rad, rad, pt)
            c.save()
            ccPath.reset(); ccPath.addRoundRect(b, rad, rad, Path.Direction.CW)
            c.clipPath(ccPath)
            pt.color = SliderArt.FILL
            if (!iconOnly) {
                val edge = if (vertical) b.bottom - b.height() * v else b.left + b.width() * v
                if (SliderFx.draw(c, "tall:$spec", b, edge, vertical, pt, if (bright) SliderArt.ORANGE else SliderArt.BLUE, d)) postInvalidateOnAnimation()
            }
            c.restore()
            if (shine >= 1f) GlassFx.draw(c, b, rad, d)
            else if (shine > 0f) { val sv = c.saveLayerAlpha(b.left - d, b.top - d, b.right + d, b.bottom + d, (255 * shine).toInt()); GlassFx.draw(c, b, rad, d); c.restoreToCount(sv) }
            if (selected) { pt.style = Paint.Style.STROKE; pt.strokeWidth = 2f * d; pt.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(b, rad, rad, pt); pt.style = Paint.Style.FILL }
            val flatPill = !vertical && !iconOnly
            val cx = if (vertical || iconOnly) b.centerX() else b.left + b.height() * 0.55f   // same spot as the icon of the pill slider
            val cy = if (vertical) b.bottom - 28f * d else b.centerY()
            val covered: RectF? = if (iconOnly) null else if (vertical) RectF(b.left, b.bottom - b.height() * v, b.right, b.bottom) else RectF(b.left, b.top, b.left + b.width() * v, b.bottom)
            val auto = bright && autoBright() && !flatPill
            SliderArt.dual(c, covered) { dcol ->
                // shade sliders (pill, tall in the split shade) keep the coloured icon; only the slot inside the expanded card is neutral (colored = false)
                val col = if (flatPill || colored) (if (bright) SliderArt.ORANGE else SliderArt.BLUE) else dcol
                pt.color = col; pt.style = Paint.Style.FILL
                pt.strokeCap = Paint.Cap.ROUND; pt.strokeWidth = 2f * d
                if (auto) {
                    // auto brightness: sun with an "A" inside
                    pt.style = Paint.Style.STROKE
                    c.drawCircle(cx, cy, 8f * d, pt)
                    c.save(); c.rotate(v * 90f, cx, cy)
                    for (i in 0 until 8) { c.drawLine(cx, cy - 11.5f * d, cx, cy - (13f + 2f * v) * d, pt); c.rotate(45f, cx, cy) }
                    c.restore()
                    pt.style = Paint.Style.FILL; pt.textAlign = Paint.Align.CENTER; pt.typeface = face(true); pt.textSize = 11f * d
                    c.drawText("A", cx, cy + pt.textSize * 0.36f, pt)
                } else if (bright && flatPill) {
                    SliderArt.sun(c, cx, cy, 19f * d, col)
                } else if (bright) {
                    pt.style = Paint.Style.FILL
                    c.drawCircle(cx, cy, (4f + 2f * v) * d, pt)
                    c.save(); c.rotate(v * 90f, cx, cy)
                    for (i in 0 until 8) { c.drawLine(cx, cy - 9f * d, cx, cy - (10f + 2.5f * v) * d, pt); c.rotate(45f, cx, cy) }
                    c.restore()
                } else {
                    OemIcons.draw(c, 0, cx, cy, if (flatPill) 20f * d else 26f * d, col, v)
                }
            }
        }

        private fun drawStyled(c: Canvas, r: RectF, w: Int, h: Int, ts: TS?, selected: Boolean, ghost: Boolean, isPressed: Boolean) {
            val st = QsCfg.style
            if (ghost || ts == null) {
                if (ghost) {
                    fill.style = Paint.Style.FILL; fill.color = 0x14FFFFFF
                    val gr = minOf(26f * d, r.width() / 2f, r.height() / 2f)
                    c.drawRoundRect(r, gr, gr, fill)
                }
                return
            }
            val on = ts.state == 2
            val dim = if (ts.state == 0) 0x80 else 0xFF
            val accent = QsStyles.accent(ts.spec)
            if (w == 1 && h == 1) {
                val titleOn = QsCfg.titles
                val ps = minOf(r.width() * 0.74f, r.height() - (if (titleOn) 22f else 4f) * d)
                val top = if (titleOn) r.top else r.top + (r.height() - ps) / 2f
                val pr = RectF(r.centerX() - ps / 2f, top, r.centerX() + ps / 2f, top + ps)
                plateUnder(c, pr, st, minOf(QsStyles.radiusFrac(st) * pr.height(), pr.height() / 2f), d)
                QsStyles.drawPlate(c, pr, st, on, accent, d, fill)
                val rad = minOf(QsStyles.radiusFrac(st) * ps, ps / 2f)
                plateGlass(c, pr, st, rad, d)
                markStyle(pr, st)
                val shaped = st == QsStyles.LEAF || st == QsStyles.GEM
                if (isPressed) { fill.style = Paint.Style.FILL; fill.color = if (on) 0x33000000 else 0x22FFFFFF; if (shaped) c.drawPath(QsStyles.pathOf(st, pr), fill) else c.drawRoundRect(pr, rad, rad, fill) }
                if (selected) { stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 2f * d; if (shaped) c.drawPath(QsStyles.pathOf(st, pr), stroke) else c.drawRoundRect(pr, rad, rad, stroke) }
                val col = QsStyles.ink(st, on, accent)
                val icol = (col and 0x00FFFFFF) or ((((col ushr 24) * dim) / 255) shl 24)
                drawIcon(c, ts, pr.centerX(), pr.centerY(), ps * 0.46f, icol)
                if (titleOn) {
                    small.color = (pal.text and 0x00FFFFFF) or (dim shl 24)
                    val lines = wrap(ts.label, small, r.width() + gap - 2f * d, 2)
                    var y = pr.bottom + 14f * d
                    for (l in lines) { c.drawText(l, r.centerX(), y, small); y += 12f * d }
                }
                return
            }
            // wide / large tile
            val rad = if (h == 1) r.height() * 0.5f else 26f * d
            mark(r, rad)
            fill.style = Paint.Style.FILL
            fill.color = if (st == QsStyles.NEON) 0x0DFFFFFF else pal.glass
            if (st != QsStyles.NEON) ShadeGlass.under(c, r, rad, d)
            c.drawRoundRect(r, rad, rad, fill)
            stroke.color = if (selected) 0xFFFFFFFF.toInt() else if (editing) 0x66FFFFFF else if (st == QsStyles.NEON) (if (on) (accent or (0xFF shl 24)) else 0x73FFFFFF) else 0x33FFFFFF
            stroke.strokeWidth = if (selected) 2f * d else d
            c.drawRoundRect(r, rad, rad, stroke)
            if (st != QsStyles.NEON) GlassFx.draw(c, r, rad, d)
            if (isPressed) { fill.color = 0x22FFFFFF; c.drawRoundRect(r, rad, rad, fill) }
            val main = (pal.onGlass and 0x00FFFFFF) or (dim shl 24)
            val soft = (pal.onSub and 0x00FFFFFF) or (dim shl 24)
            // the round icon plate: white (iOS: the tile colour) when on, glass when off
            val bold = st == QsStyles.IOS || st == QsStyles.LEAF || st == QsStyles.GEM || st == QsStyles.CANDY
            val circle = if (on && QsStyles.onColor != 0) QsStyles.onColor else if (on) (if (bold || !pal.night) accent else if (st == QsStyles.NEON) (accent and 0x00FFFFFF) or (0x3A shl 24) else QsStyles.GLASS_ON) else 0x33FFFFFF
            val iconCol = if (on && !bold && pal.night) accent else 0xFFFFFFFF.toInt()
            val pick = if (on && (QsStyles.onIcon != 0 || QsStyles.onColor != 0)) QsStyles.ink(st, true, accent) else iconCol
            val icol = (pick and 0x00FFFFFF) or ((((pick ushr 24) * dim) / 255) shl 24)
            if (h == 1) {
                val cd = maxOf(r.height() - 18f * d, 28f * d)
                val cx = r.left + (r.height() - cd) / 2f + cd / 2f
                if ((circle ushr 24) != 0) roundPlate(c, cx, r.centerY(), cd, st, on, accent, circle)
                drawIcon(c, ts, cx, r.centerY(), cd * 0.52f, icol)
                val tx = cx + cd / 2f + 10f * d
                val chev = !editing
                val room = r.right - tx - (if (chev) 34f else 12f) * d
                name.color = main; sub.color = soft
                if (ts.sub.isEmpty()) c.drawText(ellipsize(ts.label, name, room), tx, r.centerY() + 5f * d, name)
                else {
                    c.drawText(ellipsize(ts.label, name, room), tx, r.centerY() - 2f * d, name)
                    c.drawText(ellipsize(ts.sub, sub, room), tx, r.centerY() + 15f * d, sub)
                }
                if (chev) { ink.color = soft; Glyph.draw(c, Glyph.CHEVRON, r.right - 20f * d, r.centerY(), 16f * d, ink) }
            } else {
                val big = w >= 3 || h >= 3
                val pad = 12f * d
                val cd = (if (big) 48f else 40f) * d
                if ((circle ushr 24) != 0) roundPlate(c, r.left + pad + cd / 2f, r.top + pad + cd / 2f, cd, st, on, accent, circle)
                drawIcon(c, ts, r.left + pad + cd / 2f, r.top + pad + cd / 2f, cd * 0.52f, icol)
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

        /** v93: the icon plate of a wide / big tile. Candy, Gem and Leaf keep their own look there too. */
        private fun roundPlate(c: Canvas, cx: Float, cy: Float, size: Float, st: Int, on: Boolean, accent: Int, flatColor: Int) {
            if (st == QsStyles.CANDY || st == QsStyles.GEM || st == QsStyles.LEAF) {
                val pl = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
                plateUnder(c, pl, st, size / 2f, d)
                QsStyles.drawPlate(c, pl, st, on, accent, d, fill)
            } else { ShadeGlass.under(c, RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f), size / 2f, d); fill.color = flatColor; c.drawCircle(cx, cy, size / 2f, fill) }
        }

        private class Spring {
            var x = 1f
            var v = 0f
            private var last = 0L
            /** One frame toward [target]; true while still moving. */
            fun step(target: Float, now: Long, k: Float, zeta: Float): Boolean {
                var dt = if (last == 0L) 0.016f else minOf(0.048f, (now - last) / 1000f)
                last = now
                val c = 2f * zeta * kotlin.math.sqrt(k)
                while (dt > 0f) { val h = minOf(dt, 0.004f); v += (k * (target - x) - c * v) * h; x += v * h; dt -= h }
                if (kotlin.math.abs(target - x) < 0.002f && kotlin.math.abs(v) < 0.03f) { x = target; v = 0f; last = 0L; return false }
                return true
            }
        }
        private val springs = HashMap<String, Spring>()
        private val FX_MS = 800L
        private val lastState = HashMap<String, Int>()
        private var openAt = 0L

        // ---- v179 effects: tilt to the finger, shock through the neighbours, jelly + light on a switch ----
        private var shockX = 0f
        private var shockY = 0f
        private var shockAt = 0L
        /** One running tap effect: when, where (from the tile's middle) and which one. */
        private class Burst(val at: Long, val ox: Float, val oy: Float, val kind: Int)
        private val bursts = HashMap<String, Burst>()
        private var mixNext = 0
        /** The outline of the plate being drawn: effects never leave it. */
        private val plateP = android.graphics.Path()
        private val plateR = RectF()
        private var marked = false
        private val wave = android.graphics.Path()

        private fun mark(b: RectF, rad: Float) {
            if (marked) return
            marked = true
            plateR.set(b); plateP.reset()
            plateP.addRoundRect(b, rad, rad, android.graphics.Path.Direction.CW)
        }

        /** The same outline as the tile style draws (leaf, gem, circle ...). */
        private fun markStyle(b: RectF, st: Int) {
            if (marked) return
            marked = true
            plateR.set(b)
            QsStyles.shape(st, b, plateP)
        }

        private fun nextKind(): Int = if (QsCfg.tap < 6) QsCfg.tap else 1 + (mixNext++ % 5)

        /** A finger tapped the tile resting at [r], shown shifted by [sx] / [sy]. */
        private fun fire(key: String, r: RectF, sx: Float, sy: Float) {
            if (!fxOn() || QsCfg.tap == 0) return
            val kind = nextKind()
            bursts[key] = Burst(android.os.SystemClock.uptimeMillis(), downX - (r.centerX() - sx), downY - (r.centerY() - sy), kind)
            if (kind == 1) shock(r) else invalidate()
        }
        private val tilts = HashMap<String, Pair<Spring, Spring>>()
        private val cam = android.graphics.Camera()
        private val tiltM = Matrix()
        private val fx = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sweepM = Matrix()
        private val sweep = LinearGradient(0f, 0f, 1f, 0f, intArrayOf(0x00FFFFFF, 0x70FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), android.graphics.Shader.TileMode.CLAMP)

        private fun fxOn() = android.animation.ValueAnimator.areAnimatorsEnabled()

        /** A tap at [r]: the other tiles are pushed away one after another, like a drop in water. */
        private fun shock(r: RectF) {
            if (!fxOn()) return
            shockX = r.centerX(); shockY = r.centerY()
            shockAt = android.os.SystemClock.uptimeMillis()
            invalidate()
        }

        private fun drawTile(c: Canvas, r: RectF, w: Int, h: Int, ts: TS?, selected: Boolean, ghost: Boolean, isPressed: Boolean = false) {
            QsStyles.onColor = if (ts == null) 0 else TileColors.of(ts.spec)
            if (ts == null || ghost || editing) { drawTileNow(c, r, w, h, ts, selected, ghost, isPressed); return }
            val now = android.os.SystemClock.uptimeMillis()
            val key = ts.spec
            var moving = false
            val down = pressed?.spec == key && !isSlider(key) && key != Media.CONN && key != Media.SPEC
            val target = if (!down) 1f else if (w > 1) 0.955f else 0.90f
            val sp0 = springs.getOrPut(key) { Spring() }
            val old = lastState.put(key, ts.state)
            if (old != null && old != ts.state) {
                sp0.v += if (w > 1) 0.9f else 1.8f
                // a switch that did not come from a tap here (or came late) plays from the middle
                val last = bursts[key]
                if (fxOn() && QsCfg.tap != 0 && (last == null || now - last.at > 1500L)) bursts[key] = Burst(now, 0f, 0f, nextKind())
            }
            if (sp0.step(target, now, if (down) 900f else 420f, if (down) 0.85f else 0.48f)) moving = true
            // never past its own size
            var sc = minOf(sp0.x, 1f)
            val age = now - openAt - (maxOf(0f, r.top) / d * 0.22f + r.left / d * 0.10f).toLong()
            // the open motion replaces the small open bounce
            if (motion == null && age < 420L) {
                val t = (age / 420f).coerceIn(0f, 1f) - 1f
                sc *= 0.84f + 0.16f * (1f + t * t * (2.4f * t + 1.4f))
                moving = true
            }
            // the shock wave
            var pushX = 0f
            var pushY = 0f
            if (shockAt > 0L) {
                val dx = r.centerX() - shockX
                val dy = r.centerY() - shockY
                val far = kotlin.math.hypot(dx, dy)
                val t = (now - shockAt) - (far / d * 0.9f).toLong()
                if (now - shockAt < 1100L) moving = true
                if (far > 1f && t in 0L..520L) {
                    val q = t / 520f
                    val amp = (kotlin.math.sin(q * 3.14159f * 2f) * (1f - q) * (1f - q)) * 9f * d * (1f - far / (520f * d)).coerceAtLeast(0.2f)
                    pushX = dx / far * amp
                    pushY = dy / far * amp
                }
            }
            // jelly: squeezed one way, then the other, always inside its own size
            var jx = 1f
            var jy = 1f
            val burst = bursts[key]
            val since = if (burst == null) -1L else now - burst.at
            if (since in 0L..FX_MS) {
                val q = since / FX_MS.toFloat()
                val wob = kotlin.math.sin(q * 3.14159f * 4f) * (1f - q) * (1f - q) * (if (w > 1) 0.04f else 0.09f)
                jx += minOf(wob, 0f); jy += minOf(-wob, 0f)
                moving = true
            }
            // tilt: the side under the finger sinks
            val tilt = tilts.getOrPut(key) { Spring().apply { x = 0f } to Spring().apply { x = 0f } }
            var aimX = 0f
            var aimY = 0f
            if (down && fxOn()) {
                val sx = if (plated) pageX * inPager else 0f
                val sy = if (plated) 0f else scroll
                aimX = ((downX - (r.centerX() - sx)) / (r.width() / 2f)).coerceIn(-1f, 1f)
                aimY = ((downY - (r.centerY() - sy)) / (r.height() / 2f)).coerceIn(-1f, 1f)
            }
            if (tilt.first.step(aimX, now, 520f, 0.42f)) moving = true
            if (tilt.second.step(aimY, now, 520f, 0.42f)) moving = true
            moved(c, r, if (plated) pageX * inPager else 0f, if (plated) 0f else scroll) {
                c.save()
                c.translate(pushX, pushY)
                val lean = 1f - 0.06f * minOf(1f, kotlin.math.abs(tilt.first.x) + kotlin.math.abs(tilt.second.x))
                c.scale(sc * jx * lean, sc * jy * lean, r.centerX(), r.centerY())
                if (tilt.first.x != 0f || tilt.second.x != 0f) {
                    cam.save()
                    cam.rotateY(tilt.first.x * (if (w > 1) 6f else 12f))
                    cam.rotateX(-tilt.second.x * 10f)
                    cam.getMatrix(tiltM)
                    cam.restore()
                    tiltM.preTranslate(-r.centerX(), -r.centerY())
                    tiltM.postTranslate(r.centerX(), r.centerY())
                    c.concat(tiltM)
                }
                marked = false
                drawTileNow(c, r, w, h, ts, selected, ghost, isPressed)
                if (marked && burst != null && since in 0L..FX_MS) effect(c, r, burst, since / FX_MS.toFloat(), ts)
                c.restore()
            }
            if (moving) postInvalidateOnAnimation()
        }

        /** The tap effects, clipped to the plate: 1 water drop, 2 liquid, 3 light, 4 sparks, 5 radar. */
        private fun effect(c: Canvas, r: RectF, b: Burst, q: Float, ts: TS) {
            val p = plateR
            // white on glass, the icon's colour on a lit (light) plate
            val rgb = (if (ts.state == 2) QsStyles.ink(QsCfg.style, true, QsStyles.accent(ts.spec)) else -1) and 0x00FFFFFF
            fun col(a: Float) = ((255 * a).toInt().coerceIn(0, 255) shl 24) or rgb
            val x = (r.centerX() + b.ox).coerceIn(p.left, p.right)
            val y = (r.centerY() + b.oy).coerceIn(p.top, p.bottom)
            val far = kotlin.math.hypot(p.width(), p.height())
            val left = 1f - q
            val ease = 1f - left * left * left
            fx.shader = null; fx.colorFilter = null
            fx.style = Paint.Style.FILL
            c.save()
            c.clipPath(plateP)
            when (b.kind) {
                1 -> {
                    fx.color = col(0.28f * left * left)
                    c.drawCircle(x, y, far * ease, fx)
                    fx.style = Paint.Style.STROKE
                    for (i in 0..2) {
                        val k = ((q - i * 0.16f) / 0.68f).coerceIn(0f, 1f)
                        if (k <= 0f || k >= 1f) continue
                        fx.strokeWidth = (5f * (1f - k) + 0.8f) * d
                        fx.color = col(0.75f * (1f - k))
                        c.drawCircle(x, y, far * 0.85f * (1f - (1f - k) * (1f - k)), fx)
                    }
                }
                2 -> {
                    val rise = minOf(1f, q * 1.6f)
                    val level = p.bottom - p.height() * 1.15f * (1f - (1f - rise) * (1f - rise))
                    val fade = if (q < 0.6f) 1f else (1f - q) / 0.4f
                    for (layer in 0..1) {
                        wave.reset()
                        wave.moveTo(p.left, p.bottom)
                        for (i in 0..16) {
                            val t = i / 16f
                            wave.lineTo(p.left + p.width() * t, level + kotlin.math.sin(t * 7f + q * (if (layer == 0) 16f else -12f) + layer * 2f) * 5f * d * (1f - q * 0.6f))
                        }
                        wave.lineTo(p.right, p.bottom)
                        wave.close()
                        fx.color = col(0.26f * fade)
                        c.drawPath(wave, fx)
                    }
                }
                3 -> {
                    val band = p.width() * 0.7f
                    sweepM.setScale(band, 1f)
                    sweepM.postRotate(18f)
                    sweepM.postTranslate(p.left - band + (p.width() + 2f * band) * ease, p.top)
                    sweep.setLocalMatrix(sweepM)
                    fx.shader = sweep
                    fx.colorFilter = PorterDuffColorFilter(rgb or (0xFF shl 24), PorterDuff.Mode.SRC_IN)
                    fx.color = -1
                    c.drawRect(p, fx)
                    fx.shader = null; fx.colorFilter = null
                }
                4 -> {
                    fx.style = Paint.Style.STROKE
                    fx.strokeCap = Paint.Cap.ROUND
                    val reach = maxOf(p.width(), p.height()) * 0.75f
                    for (i in 0 until 16) {
                        val a = i * 2.39996f
                        val len = reach * (0.55f + 0.45f * ((i * 7) % 5) / 4f)
                        val head = len * ease
                        val tail = len * maxOf(0f, ease - 0.22f * left - 0.04f)
                        val cx = kotlin.math.cos(a)
                        val cy = kotlin.math.sin(a)
                        fx.strokeWidth = (3f * left + 0.6f) * d
                        fx.color = col(left)
                        c.drawLine(x + cx * tail, y + cy * tail, x + cx * head, y + cy * head, fx)
                    }
                    fx.strokeCap = Paint.Cap.BUTT
                }
                else -> {
                    val cx = p.centerX()
                    val cy = p.centerY()
                    val turn = -90f + 540f * ease
                    for (i in 0..3) {
                        fx.color = col(0.16f * left * (4 - i) / 2f)
                        c.drawArc(cx - far, cy - far, cx + far, cy + far, turn - (i + 1) * 22f, 22f, true, fx)
                    }
                    fx.style = Paint.Style.STROKE
                    fx.strokeWidth = 1.6f * d
                    fx.color = col(0.6f * left)
                    c.drawCircle(cx, cy, minOf(p.width(), p.height()) * 0.5f * ease, fx)
                }
            }
            c.restore()
        }

        private val barR = RectF()
        private fun colorable() = editing && sel?.spec?.startsWith("thunder_") == false

        private fun drawColorBar(c: Canvas) {
            val spec = sel?.spec ?: return
            barR.set(8f * d, height - 62f * d, width - 8f * d, height - 8f * d)
            fill.style = Paint.Style.FILL; fill.color = 0xF2202634.toInt()
            c.drawRoundRect(barR, 27f * d, 27f * d, fill)
            val step = barR.width() / TileColors.choices.size
            for ((i, col) in TileColors.choices.withIndex()) {
                val cx = barR.left + step * (i + 0.5f)
                fill.color = if (col == 0) 0x40FFFFFF else col
                c.drawCircle(cx, barR.centerY(), 13f * d, fill)
                if (col == TileColors.of(spec)) { stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 2.5f * d; c.drawCircle(cx, barR.centerY(), 17f * d, stroke) }
                if (col == 0) { ink.style = Paint.Style.FILL; ink.color = 0xFFFFFFFF.toInt(); ink.textSize = 13f * sp; ink.textAlign = Paint.Align.CENTER; c.drawText("A", cx, barR.centerY() + 5f * d, ink); ink.textAlign = Paint.Align.LEFT }
            }
        }

        private fun drawTileNow(c: Canvas, r: RectF, w: Int, h: Int, ts: TS?, selected: Boolean, ghost: Boolean, isPressed: Boolean = false) {
            if (split && !ghost && ts != null && ts.spec != Media.SPEC) { drawCc(c, r, w, h, ts, selected); return }
            if (!ghost && ts?.spec == Media.SPEC) { drawMedia(c, r, w, h, selected); return }
            if (styled) { drawStyled(c, r, w, h, ts, selected, ghost, isPressed); return }
            val on = ts != null && ts.state == 2
            fill.style = Paint.Style.FILL
            fill.color = if (ghost) 0x14FFFFFF else if (on) pal.glassOn else pal.glass
            val rad = minOf((if (w >= 2 || h >= 2) 26f else 22f) * d, r.height() / 2f, r.width() / 2f)
            ShadeGlass.under(c, r, rad, d)
            mark(r, rad)
            c.drawRoundRect(r, rad, rad, fill)
            stroke.color = if (selected) 0xFFFFFFFF.toInt() else if (editing) 0x66FFFFFF else 0x33FFFFFF
            stroke.strokeWidth = if (selected) 2f * d else d
            c.drawRoundRect(r, rad, rad, stroke)
            if (ghost || ts == null) return
            val dim = if (ts.state == 0) 0x80 else 0xFF
            val main = (if (on) 0xFFFFFFFF.toInt() else pal.onGlass).let { (it and 0x00FFFFFF) or (dim shl 24) }
            val soft = (if (on) 0xCCFFFFFF.toInt() else pal.onSub).let { (it and 0x00FFFFFF) or (dim shl 24) }
            val pad = 12f * d
            if (w == 1 && h == 1) {
                if (!QsCfg.titles) {
                    drawIcon(c, ts, r.centerX(), r.centerY(), 28f * d, main)
                } else {
                    drawIcon(c, ts, r.centerX(), r.top + r.height() * 0.36f, 26f * d, main)
                    small.color = soft
                    val lines = wrap(ts.label, small, r.width() - 10f * d, 2)
                    var y = r.top + r.height() * 0.66f + 5f * d
                    for (l in lines) { c.drawText(l, r.centerX(), y, small); y += 12f * d }
                }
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

        private fun hit(xIn: Float, yIn: Float) {
            val x = if (plated) xIn + pageX else xIn
            val y = yIn + scroll
            hitP = -1; hitTray = -1; hitKind = 0
            if (colorable() && barR.contains(xIn, yIn)) {
                hitKind = 8
                hitTray = ((xIn - barR.left) / (barR.width() / TileColors.choices.size)).toInt().coerceIn(0, TileColors.choices.size - 1)
                return
            }
            if (plated) {
                // the big tiles above the card do not move with the pages; the right end of a big tile is its chevron (details)
                for (i in headRects.indices) {
                    val hr = headRects[i]
                    if (hr.contains(xIn, yIn)) { hitP = i; hitKind = if (xIn > hr.right - 46f * d) 7 else 6; return }
                }
                if (!cardR.contains(xIn, yIn)) return
            }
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
                    if (compact && open > 0f && open < 1f) return false
                    downX = e.x; downY = e.y; lastY = e.y; lastX = e.x; changed = false
                    anim?.cancel()
                    val caught = flinging
                    stopFling()
                    tracker?.recycle()
                    tracker = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                    // a touch that stops a fling only stops it
                    if (caught && editing) { mode = 2; hitKind = 0; parent?.requestDisallowInterceptTouchEvent(true); return true }
                    hit(e.x, e.y)
                    val scrollable = contentH > height + 1f && !plated
                    val paged = plated && pages > 1
                    if (editing || scrollable || paged) parent?.requestDisallowInterceptTouchEvent(true)
                    if (!editing && hitKind == 1 && isSlider(placed[hitP].cell.spec)) {
                        mode = 6; sliding = false; parent?.requestDisallowInterceptTouchEvent(true)
                        dragLevel = shown[placed[hitP].cell.spec] ?: 0f; postDelayed(sliderHold, ViewConfiguration.getLongPressTimeout().toLong()); return true
                    }
                    if (hitKind == 0) { if (!scrollable && !editing && !paged) return false; mode = 1; return true }
                    if (hitKind == 3) { mode = 4; sel = placed[hitP].cell; sizeX = rects[hitP].left; sizeY = rects[hitP].top; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); invalidate(); return true }
                    mode = 1
                    if (!editing && hitKind == 1) { pressed = placed[hitP].cell; invalidate() }
                    else if (!editing && (hitKind == 6 || hitKind == 7)) { pressed = head.getOrNull(hitP); invalidate() }
                    postDelayed(longPress, (if (editing) 230L else ViewConfiguration.getLongPressTimeout().toLong()))
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    val dy = e.y - lastY
                    lastY = e.y
                    val dx = e.x - lastX
                    lastX = e.x
                    when (mode) {
                        6 -> if (sliding || Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) {
                            sliding = true; removeCallbacks(sliderHold); slide(e.x, e.y, false)
                        }
                        5 -> { pageX = (pageX - dx).coerceIn(0f, (pages - 1) * width.toFloat()); invalidate() }
                        1 -> if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) {
                            removeCallbacks(longPress); pressed = null
                            if (plated && pages > 1 && Math.abs(e.x - downX) > Math.abs(e.y - downY)) { mode = 5; parent?.requestDisallowInterceptTouchEvent(true) }
                            else if ((contentH > height + 1f && !plated) || editing) { mode = 2; parent?.requestDisallowInterceptTouchEvent(true) } else mode = 0
                            invalidate()
                        }
                        2 -> {
                            // the further past an end, the harder the pull
                            val past = if (scroll < 0f) -scroll else maxOf(0f, scroll - maxScroll())
                            scroll -= if (past > 0f) dy * 0.55f * (1f - past / maxOf(1f, height * 0.5f)).coerceIn(0.1f, 1f) else dy
                            invalidate()
                        }
                        3 -> { dragX = e.x; dragY = e.y; reorder(); invalidate() }
                        4 -> { resize(e.x, e.y); invalidate() }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress)
                    val m = mode
                    mode = 0
                    if (m == 1) tap()
                    if (m == 2) { tracker?.addMovement(e); tracker?.computeCurrentVelocity(1000, 8000f * d); release(tracker?.yVelocity ?: 0f) }
                    removeCallbacks(edger)
                    tracker?.recycle(); tracker = null
                    if (m == 6) {
                        removeCallbacks(sliderHold)
                        val sp = placed.getOrNull(hitP)
                        val sr = rects.getOrNull(hitP)
                        val onSun = !sliding && sp != null && sr != null && sp.cell.spec == Media.BRIGHT && run {
                            val vert = sp.cell.w <= sp.cell.h
                            val ix = if (vert) sr.centerX() else sr.left + 28f * d
                            val iy = if (vert) sr.bottom - 28f * d else sr.centerY()
                            Math.hypot((e.x - ix).toDouble(), (e.y + scroll - iy).toDouble()) < 28f * d
                        }
                        if (onSun) { Live.setAuto(context, !Live.autoBright(context)); performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); invalidate() }
                        else slide(e.x, e.y, true)
                    }
                    if (m == 5) {
                        val dd = e.x - downX
                        snap(if (Math.abs(dd) > width * 0.16f) (if (dd < 0) pageNo + 1 else pageNo - 1) else pageNo)
                    }
                    if (m == 3 || m == 4) { if (changed) save() }
                    dragCell = null; pressed = null
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress); removeCallbacks(sliderHold)
                    if ((mode == 3 || mode == 4) && changed) save()
                    if (mode == 5) snap(pageNo)
                    if (mode == 2) release(0f)
                    removeCallbacks(edger)
                    tracker?.recycle(); tracker = null
                    mode = 0; dragCell = null; pressed = null
                    invalidate()
                    return true
                }
            }
            return true
        }

        private fun save() { Layout.save(context, cells, split); changed = false }

        private fun tap() {
            if (!editing) {
                val p = placed.getOrNull(hitP)
                if (hitKind == 1 && p != null) {
                    performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    if (p.cell.spec != Media.SPEC && p.cell.spec != Media.CONN) fire(p.cell.spec, rects[hitP], if (plated) pageX else 0f, if (plated) 0f else scroll)
                    if (p.cell.spec == Media.SPEC) tapMedia(hitP) else {
                        val spec = if (p.cell.spec == Media.CONN) connAt(hitP) ?: return else p.cell.spec
                        // v179: Bluetooth opens our card on a single tap, never the stock dialog
                        if (!(NetPanel.isBluetooth(spec) && expandNet(spec, rects[hitP], scroll.toFloat()))) Src.click(context, spec, this)
                    }
                    // the tile answers a moment later: redraw a few times
                    for (t in longArrayOf(150, 400, 800, 1500)) postDelayed({ Media.refresh(context); invalidate() }, t)
                } else if (hitKind == 6) {
                    val hc = head.getOrNull(hitP)
                    if (hc != null) {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        fire(hc.spec, headRects[hitP], 0f, 0f)
                        if (!(NetPanel.isBluetooth(hc.spec) && expandNet(hc.spec, headRects[hitP], 0f))) Src.click(context, hc.spec, this)
                        for (t in longArrayOf(150, 400, 800, 1500)) postDelayed({ invalidate() }, t)
                    }
                } else if (hitKind == 7) {
                    val hc = head.getOrNull(hitP)
                    if (hc != null) {
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (!expandNet(hc.spec, headRects[hitP], 0f)) Src.longClick(context, hc.spec, this)
                    }
                }
                return
            }
            when (hitKind) {
                8 -> sel?.let { TileColors.set(context.contentResolver, it.spec, TileColors.choices[hitTray]) }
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
                    val cell = when (spec) {
                        Media.CONN, Media.SPEC -> Cell(spec, 2, 2)
                        Media.BRIGHT, Media.VOLUME -> Cell(spec, 1, 2)
                        else -> Cell(spec, 1, 1)
                    }
                    cells.add(cell); sel = cell
                    save(); rebuild()
                }
                5 -> resetLayout()
                else -> sel = null
            }
        }

        /** Back to the stock list (the reset chip, or the round reset button of the plate style editor). */
        fun resetLayout() {
            if (!editing) return
            Layout.reset(context, split)
            cells = Layout.load(context, split)
            sel = null
            tray = computeTray()
            Src.listen(context, cells.map { it.spec } + tray, true)
            rebuild()
            invalidate()
        }

        /** The dragged tile moves to the place of the tile under the finger. */
        private fun reorder() {
            val dc = dragCell ?: return
            val px = dragX
            val py = dragY + scroll
            var target: Cell? = null
            for (i in placed.indices) if (placed[i].cell !== dc && rects[i].contains(px, py)) { target = placed[i].cell; break }
            val from = cells.indexOf(dc)
            // one move per tile entered, so two sizes can never swap back and forth under a still finger
            if (target != null && target === lastTarget) return
            lastTarget = target
            if (target != null) {
                val to = cells.indexOf(target)
                if (from >= 0 && to >= 0 && from != to) { cells.add(to, cells.removeAt(from)); changed = true; rebuild(); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
            } else if (py > gridEnd && py < gridEnd + padY + 18f * d && from >= 0 && from != cells.size - 1) {
                cells.add(cells.removeAt(from)); changed = true; rebuild()
            }
        }

        /** The handle sets the size in whole cells, 1x1 .. 4x4. */
        private fun resize(x: Float, yIn: Float) {
            val sc = sel ?: return
            if (sc.spec == Media.CONN) return
            val i = placed.indexOfFirst { it.cell === sc }
            if (i < 0) return
            val y = yIn + scroll
            val slider = isSlider(sc.spec)
            // measured from where the handle was grabbed; a size changes only well past the half way point (no flicker)
            val fw = (x - sizeX + gap) / (cellS + gap)
            val fh = (y - sizeY + gap) / (cellS + gap)
            var w = if (kotlin.math.abs(fw - sc.w) > 0.65f) Math.round(fw).coerceIn(1, 4) else sc.w
            // media: half or full width only
            if (sc.spec == Media.SPEC) w = if (fw > (if (sc.w == 4) 2.8f else 3.2f)) 4 else 2
            val h = if (kotlin.math.abs(fh - sc.h) > 0.65f) Math.round(fh).coerceIn(1, if (slider) 4 else 2) else sc.h
            if (w != sc.w || h != sc.h) { sc.w = w; sc.h = h; changed = true; rebuild(); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        }
    }

    /** A pill slider: kind 0 = brightness (trailing "A" = auto brightness), kind 1 = media volume (trailing bell = ringer / vibrate),
     * v183: 2 = call, 3 = notification, 4 = alarm (the expanded rows, the level in % at the side). [flat] = inside a card. */
    private class SliderView(ctx: Context, private val pal: Pal, private val kind: Int = 0) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val box = GlassBox(pal, d, 28f)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        private val lo = if (kind == 0) 0.04f else 0f
        private var value = 0.62f
        private var lastIdx = -1
        private val stream = when (kind) { 2 -> 0; 3 -> 5; 4 -> 4; else -> 3 }
        private val accent = when (kind) { 0 -> SliderArt.ORANGE; 2 -> 0xFF1FAF6B.toInt(); 3 -> 0xFF7A5CFF.toInt(); 4 -> 0xFFFF5A5F.toInt(); else -> SliderArt.BLUE }
        private val fxKey = "pill:$kind"
        private val trackRect = RectF()
        private val clip = Path()
        private var shown = 0f
        private var shownAt = 0L
        private var loaded = false
        private var onTrail = false
        var onExpand: ((String, RectF) -> Unit)? = null
        private var startX = 0f
        private var held = false
        private var moved = false
        private val hold = Runnable { if (!moved && kind < 2) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val at = IntArray(2); getLocationOnScreen(at)
            // v94: the card grows out of the TRACK only (not the side button), so it starts exactly on the pill you pressed
            onExpand?.invoke(if (kind == 0) Media.BRIGHT else Media.VOLUME, RectF(at[0].toFloat(), at[1].toFloat(), at[0] + trackR(), (at[1] + height).toFloat())) } }
        var flat = false
            set(v) { field = v; requestLayout(); invalidate() }
        init { reload() }
        var busy = false
        /** Reads the real value (brightness: a perceptual position, see [Live.brightness]; volume: the music stream). */
        fun reload() {
            if (busy) return
            val old = value
            value = if (kind == 0) Live.brightness(context).coerceIn(lo, 1f) else try {
                val min = streamMin()
                (((am?.getStreamVolume(stream) ?: 0) - min) / (streamMax(min) - min).toFloat()).coerceIn(0f, 1f)
            } catch (_: Throwable) { 0.5f }
            // a hardware key or auto brightness moved it: the fill glides there with the effect
            if (!loaded) { loaded = true; shown = value } else if (isShown && kotlin.math.abs(value - old) > 0.02f) SliderFx.fire(fxKey, QsCfg.tap)
            invalidate()
        }
        private fun streamMin() = if (android.os.Build.VERSION.SDK_INT >= 28) try { am?.getStreamMinVolume(stream) ?: 0 } catch (_: Throwable) { 0 } else 0
        private fun streamMax(min: Int) = maxOf(min + 1, am?.getStreamMaxVolume(stream) ?: 15)

        /** The row just unfolded: the level fills up from empty. */
        fun intro() {
            reload()
            shown = 0f; shownAt = 0L
            SliderFx.fire(fxKey, QsCfg.tap)
            invalidate()
        }
        // v94: slimmer pills (was 52 / 56 dp)
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((if (flat) 40f else 44f) * d).toInt())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = box.layout(0f, 0f, w.toFloat(), h.toFloat())
        private fun trackR() = if (flat) width - height - 8f * d else width.toFloat()

        private fun autoOn() = try { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1 } catch (_: Throwable) { false }
        private fun ringerNormal() = try { (am?.ringerMode ?: 2) == 2 } catch (_: Throwable) { true }

        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
            val w = width.toFloat(); val h = height.toFloat()
            val r = h / 2f
            val tr = trackR()
            if (flat) { fill.color = SliderArt.TRACK; rect.set(0f, 0f, tr, h); ShadeGlass.under(c, rect, r, d); c.drawRoundRect(rect, r, r, fill) } else box.draw(c)
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (shownAt == 0L) 16f else (now - shownAt).coerceIn(1L, 32L).toFloat()
            shownAt = now
            if (busy) shown = value else shown += (value - shown) * (1f - kotlin.math.exp(-dt / 110f))
            if (kotlin.math.abs(value - shown) < 0.003f) { shown = value; shownAt = 0L } else postInvalidateOnAnimation()
            val fw = r * 2f + (tr - r * 2f) * shown
            c.save()
            trackRect.set(0f, 0f, tr, h); clip.reset(); clip.addRoundRect(trackRect, r, r, Path.Direction.CW)
            c.clipPath(clip)
            fill.color = SliderArt.FILL
            if (SliderFx.draw(c, fxKey, trackRect, fw, false, fill, accent, d)) postInvalidateOnAnimation()
            c.restore()
            // v94: white level on a frosted track, coloured icons (orange sun, blue speaker)
            val ic = h * 0.55f
            if (kind == 0) SliderArt.sun(c, ic, h / 2f, 19f * d, SliderArt.ORANGE)
            else OemIcons.draw(c, if (kind == 1) 0 else kind - 1, ic, h / 2f, 20f * d, accent, shown)
            if (flat && kind >= 2) {
                fill.color = SliderArt.TRACK
                c.drawCircle(w - r, r, r, fill)
                ink.color = SliderArt.ICON_OFF; ink.style = Paint.Style.FILL; ink.textAlign = Paint.Align.CENTER; ink.textSize = 12f * d; ink.typeface = face(true)
                c.drawText(Math.round(value * 100).toString(), w - r, r + 4.3f * d, ink)
                ink.textAlign = Paint.Align.LEFT
            } else if (flat) {
                // side button: white while active (auto brightness / ringer on), glass otherwise
                val on = if (kind == 0) autoOn() else ringerNormal()
                val inkCol = if (on) (if (kind == 0) SliderArt.BLUE else SliderArt.ORANGE) else SliderArt.ICON_OFF
                fill.color = if (on) SliderArt.FILL else SliderArt.TRACK
                c.drawCircle(w - r, r, r, fill)
                if (kind == 0) {
                    ink.color = inkCol; ink.style = Paint.Style.FILL; ink.textAlign = Paint.Align.CENTER; ink.textSize = 15f * d; ink.typeface = face(true)
                    c.drawText("A", w - r, r + 5.4f * d, ink)
                    ink.textAlign = Paint.Align.LEFT
                } else {
                    OemIcons.draw(c, 2, w - r, r, 18f * d, inkCol)
                    if (!on) { ink.color = SliderArt.ICON_OFF; ink.style = Paint.Style.STROKE; ink.strokeWidth = 2f * d; ink.strokeCap = Paint.Cap.ROUND; c.drawLine(w - r - 8f * d, r - 8f * d, w - r + 8f * d, r + 8f * d, ink) }
                }
            }
        }

        private fun apply(force: Boolean) {
            if (kind == 0) { Live.setBrightness(value, force); return }
            try {
                val min = streamMin()
                val idx = min + Math.round(value * (streamMax(min) - min))
                if (idx != lastIdx) { lastIdx = idx; am?.setStreamVolume(stream, idx, 0) }
            } catch (_: Throwable) {}
        }

        private fun trailClick() {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            try {
                if (kind == 0) {
                    Live.setAuto(context, !Live.autoBright(context))
                } else am?.ringerMode = if (ringerNormal()) 1 else 2
            } catch (_: Throwable) {}
            invalidate()
            postDelayed({ invalidate() }, 300)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { busy = true; lastIdx = -1; parent?.requestDisallowInterceptTouchEvent(true); onTrail = flat && e.x > trackR() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { busy = false; parent?.requestDisallowInterceptTouchEvent(false) }
            }
            if (onTrail) {
                if (e.actionMasked == MotionEvent.ACTION_UP && kind < 2) { SliderFx.fire(fxKey, QsCfg.tap); trailClick() }
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = e.x; held = false; moved = false; postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong()); return true }
                MotionEvent.ACTION_MOVE -> { if (!moved && kotlin.math.abs(e.x - startX) < 8f * d) return true; moved = true; removeCallbacks(hold) }
                else -> removeCallbacks(hold)
            }
            if (held || (e.actionMasked == MotionEvent.ACTION_CANCEL && !moved)) return true
            value = ((e.x - height / 2f) / (trackR() - height)).coerceIn(lo, 1f)
            SliderFx.fire(fxKey, QsCfg.tap)
            invalidate()
            if (e.actionMasked != MotionEvent.ACTION_CANCEL) apply(e.actionMasked == MotionEvent.ACTION_UP)
            return true
        }
    }

    /** v183: the extra sliders; unfolds by height ([f] 0..1) and never draws outside it. */
    private class Fold(ctx: Context) : LinearLayout(ctx) {
        var f = 0f
            set(v) { field = v; visibility = if (v <= 0f) View.GONE else View.VISIBLE; alpha = v; requestLayout() }
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(measuredWidth, (measuredHeight * f).toInt())
        }
        override fun dispatchDraw(c: Canvas) {
            c.save(); c.clipRect(0, 0, width, height); super.dispatchDraw(c); c.restore()
        }
    }

    /** v183: the expand button of the slider card. A thin chevron under the pills (portrait), a round button beside them ([round], landscape). */
    private class MoreHandle(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        var f = 0f
            set(v) { field = v; invalidate() }
        var round = false
            set(v) { field = v; invalidate() }
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f
            if (round) { ink.style = Paint.Style.FILL; ink.color = SliderArt.TRACK; c.drawCircle(x, y, minOf(x, y), ink) }
            ink.style = Paint.Style.STROKE; ink.color = SliderArt.ICON_OFF; ink.strokeWidth = 2.4f * d
            ink.strokeCap = Paint.Cap.ROUND; ink.strokeJoin = Paint.Join.ROUND
            val k = 3.5f * d * (1f - 2f * f) // points down, flips up when open
            path.reset(); path.moveTo(x - 8f * d, y - k); path.lineTo(x, y + k); path.lineTo(x + 8f * d, y - k)
            c.drawPath(path, ink)
        }
    }

    /** A glass card (only drawn while [styled]); with it off the children sit directly on the sheet. */
    private class Card(ctx: Context, pal: Pal) : LinearLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val box = GlassBox(pal, d, 28f)
        var styled = false
            set(v) { field = v; val p = if (v) (12f * d).toInt() else 0; setPadding(p, p, p, p); invalidate(); requestLayout() }
        init { orientation = VERTICAL; setWillNotDraw(false) }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); box.layout(0f, 0f, w.toFloat(), h.toFloat()) }
        override fun onDraw(c: Canvas) { ShadeGlass.host = this; if (styled) box.draw(c); super.onDraw(c) }
    }

    private class NotifCard(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val box = GlassBox(pal, d, 28f)
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 17f * sp; typeface = face(true) }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 12f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        /** True while something covers the card (an expanded slider / media card). */
        var covered: () -> Boolean = { false }
        private var wasLive = false
        private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; strokeWidth = 1.8f * d; strokeCap = Paint.Cap.ROUND }
        private val round = GlassBox(pal, d, 18f)
        private val history = GlassBox(pal, d, 18f)
        // v161: the empty page: a glass bell, two lines and a way to the history
        private val bell = GlassBox(pal, d, 40f)
        private val more = GlassBox(pal, d, 20f)
        private val moreAt = RectF()
        private val bellPath = Path()
        private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 16f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 13f * sp; typeface = face(false); textAlign = Paint.Align.CENTER }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = pal.text }
        private var emptyAt = 0L

        /** Bell and texts settle in with a small spring; a short card keeps only the text. */
        private fun drawEmpty(c: Canvas) {
            val now = android.os.SystemClock.uptimeMillis()
            if (emptyAt == 0L) emptyAt = now
            val t = ((now - emptyAt) / 520f).coerceIn(0f, 1f)
            val spring = 1f - Math.exp(-6.0 * t).toFloat() * Math.cos(7.0 * t).toFloat()
            val cx = width / 2f
            moreAt.setEmpty()
            if (height < 190f * d) {
                c.drawText("No notifications", cx, minOf(height / 2f, 48f * d), big)
            } else {
                val block = 190f * d
                val top = ((height - block) * 0.4f).coerceIn(0f, 140f * d)
                val n = c.save()
                c.translate(0f, (1f - spring) * 18f * d)
                val k = 0.9f + 0.1f * spring
                c.scale(k, k, cx, top + block / 2f)
                val cy = top + 44f * d
                bell.layout(cx - 40f * d, cy - 40f * d, cx + 40f * d, cy + 40f * d)
                bell.draw(c)
                // the bell swings once as it arrives
                c.save()
                c.rotate((Math.sin(t * Math.PI * 4).toFloat()) * 12f * (1f - t), cx, cy - 16f * d)
                bellPath.rewind()
                bellPath.moveTo(cx - 16f * d, cy + 9f * d)
                bellPath.cubicTo(cx - 9f * d, cy + 3f * d, cx - 13f * d, cy - 14f * d, cx, cy - 14f * d)
                bellPath.cubicTo(cx + 13f * d, cy - 14f * d, cx + 9f * d, cy + 3f * d, cx + 16f * d, cy + 9f * d)
                bellPath.close()
                c.drawPath(bellPath, line)
                c.drawLine(cx, cy - 18f * d, cx, cy - 14f * d, line)
                c.drawLine(cx - 4f * d, cy + 15f * d, cx + 4f * d, cy + 15f * d, line)
                c.restore()
                c.drawText("No notifications", cx, top + 116f * d, big)
                c.drawText("You're all caught up", cx, top + 138f * d, small)
                val half = small.measureText("Notification history") / 2f + 20f * d
                moreAt.set(cx - half, top + 156f * d, cx + half, top + 190f * d)
                more.layout(moreAt.left, moreAt.top, moreAt.right, moreAt.bottom)
                more.draw(c)
                c.drawText("Notification history", cx, moreAt.centerY() + small.textSize * 0.36f, small)
                c.restoreToCount(n)
            }
            if (t < 1f) postInvalidateOnAnimation()
        }
        /** The notification settings, read on every open. */
        fun reload() {
            emptyAt = 0L
            on = ShadeNotifs.enabled(this)
            invalidate()
        }
        private var on = true
        private val before = android.view.ViewTreeObserver.OnPreDrawListener { follow(); true }

        private fun follow() {
            try {
                if (on && isShown && alpha > 0.05f && width > 0 && !covered() && !onKeyguard()) ShadeNotifs.sync(this, 52f * d, alpha)
                else ShadeNotifs.release()
            } catch (t: Throwable) {
                Log.w(TAG, "notification list failed", t)
                on = false
                ShadeNotifs.release()
            }
            if (wasLive != ShadeNotifs.live) { wasLive = ShadeNotifs.live; invalidate() }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            reload()
            viewTreeObserver.addOnPreDrawListener(before)
        }

        override fun onDetachedFromWindow() {
            viewTreeObserver.removeOnPreDrawListener(before)
            ShadeNotifs.release()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            box.layout(0f, 0f, w.toFloat(), h.toFloat())
            round.layout(w - 40f * d, 8f * d, w - 4f * d, 44f * d)
            history.layout(w - 86f * d, 8f * d, w - 50f * d, 44f * d)
        }

        /** 1 = clear all, 2 = notification history, 0 = neither. */
        private fun button(x: Float, y: Float) = when {
            !ShadeNotifs.live || y > 50f * d -> 0
            x >= width - 45f * d -> 1
            x >= width - 91f * d -> 2
            else -> 0
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val b = if (!ShadeNotifs.live && moreAt.contains(e.x, e.y)) 2 else button(e.x, e.y)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) return b != 0
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                if (b == 1) ShadeNotifs.clearAll()
                if (b == 2) Live.openAction("android.settings.NOTIFICATION_HISTORY")
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
            if (!ShadeNotifs.live) {
                drawEmpty(c)
                return
            }
            emptyAt = 0L
            moreAt.setEmpty()
            // v142: no outer box, every notification is its own glass card (ColorOS style)
            c.drawText("Notifications", 6f * d, 33f * d, title)
            round.draw(c)
            history.draw(c)
            val x = width - 22f * d
            val y = 26f * d
            val k = 5f * d
            c.drawLine(x - k, y - k, x + k, y + k, cross)
            c.drawLine(x - k, y + k, x + k, y - k, cross)
            // clock hands for history
            val hx = width - 68f * d
            cross.style = Paint.Style.STROKE
            c.drawCircle(hx, y, 8f * d, cross)
            c.drawLine(hx, y - 4f * d, hx, y, cross)
            c.drawLine(hx, y, hx + 3f * d, y + 2f * d, cross)
            cross.style = Paint.Style.FILL
        }
    }

    // ---- the skin ----

    /**
     * v75w: long press on a slider opens that slider's own card. It grows out of the slider (and goes back into it), while the panel behind
     * fades away so only the blur is left.
     */
    private class Panel(ctx: Context, private val pal: Pal, private val grid: QsGrid, private val spec: String, private val from: RectF,
                        private val behind: (Float) -> Unit) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val bright = spec == Media.BRIGHT
        private val pt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val card = RectF()
        private val slot = RectF()
        private val cols = ArrayList<RectF>()
        private val streams = if (bright) intArrayOf(-1) else intArrayOf(3, 0, 5, 4)
        private val names = if (bright) arrayOf("Brightness") else arrayOf("Media", "Call", "Notification", "Alarm")
        private val vals = FloatArray(4)
        private var drag = -1
        private var iconDown = false
        private var downYv = 0f
        private var active = 0
        private val src = RectF()
        private val cur = RectF()
        private val box = RectF()
        private val keys = ArrayList<Pair<String, RectF>>()
        private val states = HashMap<String, TS?>()
        private val dragging get() = drag >= 0
        private var t = 0f
        private var closing = false
        private var anim: android.animation.ValueAnimator? = null
        private val specs: List<String> = (if (bright) listOf("auto", "dark", "night") else listOf("ringer", "dnd", "modes_dnd", "modes"))
            .filter { it == "auto" || it == "ringer" || Src.has(ctx, it) }.take(if (bright) 3 else 2)
        private fun own(s: String) = s == "auto" || s == "ringer"

        private fun read() {
            for (i in streams.indices) {
                if (i == drag) continue
                vals[i] = if (bright) Live.brightness(context).coerceIn(0f, 1f) else streamLevel(streams[i])
            }
            for (s in specs) if (!own(s)) states[s] = Src.state(context, s)
            invalidate()
        }
        private fun streamMin(st: Int) = if (android.os.Build.VERSION.SDK_INT >= 28) try { am.getStreamMinVolume(st) } catch (_: Throwable) { 0 } else 0
        private fun streamLevel(st: Int): Float = try {
            val lo = streamMin(st); val hi = maxOf(lo + 1, am.getStreamMaxVolume(st))
            ((am.getStreamVolume(st) - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f)
        } catch (_: Throwable) { 0.5f }
        private fun setStream(st: Int, v: Float) {
            val lo = streamMin(st); val hi = maxOf(lo + 1, am.getStreamMaxVolume(st))
            am.setStreamVolume(st, lo + Math.round(v * (hi - lo)), 0)
        }
        private fun isAuto() = Live.autoBright(context)

        private val levelCb = Runnable { read() }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); Live.addLevel(levelCb) }
        override fun onDetachedFromWindow() { Live.removeLevel(levelCb); super.onDetachedFromWindow() }

        fun open() {
            Src.listen(context, specs.filter { !own(it) }, true)
            read()
            postDelayed({ read() }, 300)
            // soft spring: about 2 % overshoot, long settle
            run(1f, 520L, android.animation.TimeInterpolator { p -> if (p >= 1f) 1f else 1f - kotlin.math.exp(-7.5f * p) * (kotlin.math.cos(6f * p) + 1.25f * kotlin.math.sin(6f * p)) }) {}
        }

        fun close() {
            if (closing) return
            closing = true
            // no bounce on the way back, so it lands exactly on its slider
            run(0f, 360L, android.animation.TimeInterpolator { p -> if (p >= 1f) 1f else (1f - (1f + 9f * p) * kotlin.math.exp(-9f * p)) / 0.99877f }) { (parent as? ViewGroup)?.removeView(this) }
        }

        private fun run(to: Float, ms: Long, curve: android.animation.TimeInterpolator, end: () -> Unit) {
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(t, to).apply {
                duration = ms
                interpolator = curve
                addUpdateListener {
                    t = it.animatedValue as Float
                    behind(1f - t.coerceIn(0f, 1f))
                    invalidate()
                    if (it.animatedFraction >= 1f) end()
                }
                start()
            }
        }

        /**
         * v94: the card is worked out from the slider it grows out of, not a fixed box in the middle of the screen: its width follows the pill (and the
         * content: columns / buttons), its height follows the content and the room left, and it sits around the pill's own centre, only pushed
         * back inside the screen where it would stick out. So it opens from the slider and lands back on it.
         */
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val m = 16f * d
            val at = IntArray(2); getLocationOnScreen(at)
            val s = RectF(from); s.offset(-at[0].toFloat(), -at[1].toFloat())
            val n = maxOf(1, specs.size)
            val pad = 18f * d
            // a slot as wide as the pill is tall x 1.8 (40 dp pill = 72 dp slot)
            val pw0 = (s.height() * 1.8f).coerceIn(60f * d, 76f * d)
            val gap = 12f * d
            val colsW = if (bright) pw0 else streams.size * (pw0 + gap) - gap
            val contentW = maxOf(colsW, n * 84f * d) + 2f * pad
            val cw = minOf(w - 2f * m, maxOf(contentW, minOf(s.width() + 16f * d, 340f * d)))
            val labelH = if (bright) 0f else 26f * d
            val extra = 173f * d + labelH
            val sh = minOf(if (bright) 190f * d else 170f * d, h * 0.34f, h - 2f * m - extra).coerceAtLeast(96f * d)
            val ch = sh + extra
            val cxMin = m + cw / 2f; val cyMin = m + ch / 2f
            val cx = s.centerX().coerceIn(cxMin, maxOf(cxMin, w - m - cw / 2f))
            val cy = s.centerY().coerceIn(cyMin, maxOf(cyMin, h - m - ch / 2f))
            card.set(cx - cw / 2f, cy - ch / 2f, cx + cw / 2f, cy + ch / 2f)
            val top = card.top + 62f * d
            cols.clear()
            if (bright) slot.set(card.centerX() - pw0 / 2f, top, card.centerX() + pw0 / 2f, top + sh)
            else {
                val colW = (cw - 2f * pad) / streams.size
                val pw = minOf(colW - 10f * d, pw0)
                for (i in streams.indices) {
                    val cxi = card.left + pad + (i + 0.5f) * colW
                    if (i == 0) slot.set(cxi - pw / 2f, top, cxi + pw / 2f, top + sh) else cols.add(RectF(cxi - pw / 2f, top, cxi + pw / 2f, top + sh))
                }
            }
            cols.add(0, slot)
            val cell = minOf(100f * d, (cw - 24f * d) / n)
            val left = card.centerX() - cell * specs.size / 2f
            keys.clear()
            val k = minOf(28f * d, cell / 2f - 6f * d)
            for ((i, s) in specs.withIndex()) { val cx = left + (i + 0.5f) * cell; keys.add(s to RectF(cx - k, slot.bottom + labelH + 18f * d, cx + k, slot.bottom + labelH + 18f * d + 2f * k)) }
        }

        private fun mix(out: RectF, a: RectF, b: RectF, f: Float) =
            out.set(a.left + (b.left - a.left) * f, a.top + (b.top - a.top) * f, a.right + (b.right - a.right) * f, a.bottom + (b.bottom - a.bottom) * f)

        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
            val at = IntArray(2); getLocationOnScreen(at)
            src.set(from); src.offset(-at[0].toFloat(), -at[1].toFloat())
            val f = t.coerceIn(0f, 1f)
            mix(box, src, card, t)
            mix(cur, src, slot, t)
            if (t > 1f) { // the overshoot never leaves the screen
                box.left = maxOf(box.left, 4f * d); box.top = maxOf(box.top, 4f * d)
                box.right = minOf(box.right, width - 4f * d); box.bottom = minOf(box.bottom, height - 4f * d)
            }
            // the corner radius goes from the pill's own (half its height) to the card's, so at t = 0 the card IS the pill
            val rad = src.height() / 2f + (36f * d - src.height() / 2f) * f
            pt.style = Paint.Style.FILL
            // same frosted tint as the media player card (pal.glass), not a dark slab
            pt.color = (pal.glass and 0x00FFFFFF) or (((pal.glass ushr 24) * f).toInt() shl 24)
            if (f > 0.3f) ShadeGlass.under(c, box, rad, d)
            c.drawRoundRect(box, rad, rad, pt)
            if (f > 0.3f) GlassFx.draw(c, box, rad, d)
            // inset and shine start at 0: the first / last frame matches the real slider underneath pixel for pixel
            grid.drawTall(c, cur, spec, false, vals[0], cur.height() > cur.width(), false, 0.09f * f, f, false)
            val a = ((f - 0.55f) / 0.45f).coerceIn(0f, 1f)
            if (a <= 0f) return
            val save = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * a).toInt())
            c.translate(0f, (1f - a) * 14f * d)
            pt.color = pal.onGlass; pt.textAlign = Paint.Align.CENTER; pt.typeface = face(true); pt.textSize = 19f * d
            c.drawText(names[active] + "  " + Math.round(vals[active] * 100) + "%", card.centerX(), card.top + 42f * d, pt)
            // the other volume streams: call, notification, alarm (same glass pill as the media one), a name under each
            if (!bright) {
                pt.textSize = 11f * d; pt.typeface = face(false)
                for (i in streams.indices) {
                    if (i > 0) mini(c, cols[i], vals[i], i)
                    pt.style = Paint.Style.FILL; pt.color = pal.onGlass; pt.textAlign = Paint.Align.CENTER; pt.textSize = 11f * d; pt.typeface = face(false)
                    c.drawText(names[i], cols[i].centerX(), cols[i].bottom + 19f * d, pt)
                }
                pt.textSize = 19f * d; pt.typeface = face(true)
            }
            for ((i, key) in keys.withIndex()) {
                val (s, r) = key
                val rise = ((f - 0.60f - 0.08f * i) / 0.24f).coerceIn(0f, 1f)
                c.save()
                c.translate(0f, (1f - rise) * 18f * d)
                val ts = states[s]
                val ringer = try { am.ringerMode } catch (_: Throwable) { 2 }
                val on = if (s == "auto") isAuto() else if (s == "ringer") ringer != 2 else ts?.state == 2
                pt.style = Paint.Style.FILL
                QsStyles.onColor = 0
                pt.color = if (on) pal.glassOn else 0x33FFFFFF
                val kr = QsStyles.radiusFrac(QsCfg.style) * r.width()
                plateUnder(c, r, QsCfg.style, kr, d)
                if (QsCfg.style == QsStyles.LEAF || QsCfg.style == QsStyles.GEM) c.drawPath(QsStyles.pathOf(QsCfg.style, r), pt) else c.drawRoundRect(r, kr, kr, pt)
                plateGlass(c, r, QsCfg.style, kr, d)
                val col = 0xFFFFFFFF.toInt()
                if (s == "auto") sunAuto(c, r.centerX(), r.centerY(), col, on)
                else if (s == "ringer") bell(c, r.centerX(), r.centerY(), col, ringer)
                else if (ts != null) grid.drawIcon(c, ts, r.centerX(), r.centerY(), r.width() * 0.44f, col)
                pt.style = Paint.Style.FILL; pt.color = pal.onGlass; pt.textSize = 12f * d; pt.typeface = face(false); pt.textAlign = Paint.Align.CENTER
                val label = when (s) { "auto" -> "Auto"; "ringer" -> if (ringer == 2) "Ring" else if (ringer == 1) "Vibrate" else "Silent"; "dark" -> "Dark"; "night" -> "Night light"; else -> "DND" }
                c.drawText(label, r.centerX(), r.bottom + 19f * d, pt)
                c.restore()
            }
            c.restoreToCount(save)
            if (SliderFx.running("tall:$spec") || (1 until streams.size).any { SliderFx.running("mini:$it") }) postInvalidateOnAnimation()
        }

        private val shape = Path()

        /** A vertical glass pill (call / notification / alarm), drawn like the tall media slider. 1 = call, 2 = notification, 3 = alarm. */
        private fun mini(c: Canvas, r0: RectF, v: Float, kind: Int) {
            // same 9 % side inset the media pill gets in drawTall, so all four pills are one width
            val r = RectF(r0.left + r0.width() * 0.09f, r0.top, r0.right - r0.width() * 0.09f, r0.bottom)
            val rad = r.width() / 2f
            pt.style = Paint.Style.FILL; pt.color = SliderArt.TRACK
            ShadeGlass.under(c, r, rad, d)
            c.drawRoundRect(r, rad, rad, pt)
            c.save()
            shape.reset(); shape.addRoundRect(r, rad, rad, Path.Direction.CW)
            c.clipPath(shape)
            pt.color = SliderArt.FILL
            SliderFx.draw(c, "mini:$kind", r, r.bottom - r.height() * v, true, pt, SliderArt.BLUE, d)
            c.restore()
            GlassFx.draw(c, r, rad, d)
            val covered = RectF(r.left, r.bottom - r.height() * v, r.right, r.bottom)
            SliderArt.dual(c, covered) { col -> OemIcons.draw(c, kind, r.centerX(), r.bottom - 32f * d, 26f * d, col) }
        }

        /** Sun with an "A": auto brightness. */
        private fun sunAuto(c: Canvas, cx: Float, cy: Float, color: Int, on: Boolean) {
            pt.color = color; pt.style = Paint.Style.STROKE; pt.strokeWidth = 2f * d; pt.strokeCap = Paint.Cap.ROUND
            for (i in 0 until 8) {
                val a = i * Math.PI / 4
                val x = Math.cos(a).toFloat(); val y = Math.sin(a).toFloat()
                c.drawLine(cx + x * 11f * d, cy + y * 11f * d, cx + x * 14f * d, cy + y * 14f * d, pt)
            }
            if (!on) c.drawCircle(cx, cy, 7.5f * d, pt)
            pt.style = Paint.Style.FILL; pt.textAlign = Paint.Align.CENTER; pt.typeface = face(true); pt.textSize = (if (on) 14f else 10f) * d
            c.drawText("A", cx, cy + pt.textSize * 0.36f, pt)
        }

        /** Ringer: 2 = bell, 1 = bell with shake lines, 0 = bell struck through. */
        private fun bell(c: Canvas, cx: Float, cy: Float, color: Int, mode: Int) {
            pt.color = color; pt.style = Paint.Style.STROKE; pt.strokeWidth = 2f * d; pt.strokeCap = Paint.Cap.ROUND; pt.strokeJoin = Paint.Join.ROUND
            shape.reset()
            shape.moveTo(cx - 9f * d, cy + 6f * d); shape.lineTo(cx - 7f * d, cy + 3f * d); shape.lineTo(cx - 7f * d, cy - 2f * d)
            shape.cubicTo(cx - 7f * d, cy - 13f * d, cx + 7f * d, cy - 13f * d, cx + 7f * d, cy - 2f * d)
            shape.lineTo(cx + 7f * d, cy + 3f * d); shape.lineTo(cx + 9f * d, cy + 6f * d); shape.close()
            c.drawPath(shape, pt)
            c.drawLine(cx - 2.5f * d, cy + 10f * d, cx + 2.5f * d, cy + 10f * d, pt)
            if (mode == 1) for (side in intArrayOf(-1, 1)) c.drawLine(cx + side * 12f * d, cy - 6f * d, cx + side * 14f * d, cy + 1f * d, pt)
            if (mode == 0) c.drawLine(cx - 11f * d, cy - 11f * d, cx + 11f * d, cy + 11f * d, pt)
        }

        private fun slide(y: Float, last: Boolean) {
            val i = drag.coerceIn(0, cols.size - 1)
            val r = cols[i]
            val v = ((r.bottom - y) / r.height()).coerceIn(0f, 1f)
            vals[i] = v; active = i
            SliderFx.fire(if (i == 0) "tall:$spec" else "mini:$i", QsCfg.tap)
            try {
                if (bright) Live.setBrightness(v.coerceAtLeast(0.04f), last) else setStream(streams[i], v)
            } catch (e: Throwable) { Log.w(TAG, "panel slider failed", e) }
            invalidate()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (closing) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    // brightness: a tap on the sun switches auto brightness, a drag from it moves the slider
                    iconDown = bright && Math.hypot((e.x - slot.centerX()).toDouble(), (e.y - (slot.bottom - 28f * d)).toDouble()) < 30f * d
                    downYv = e.y
                    drag = if (iconDown) -1 else cols.indexOfFirst { RectF(it).apply { inset(-8f * d, 0f) }.contains(e.x, e.y) }
                    if (dragging) slide(e.y, false)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (iconDown && Math.abs(e.y - downYv) > 10f * d) { iconDown = false; drag = 0 }
                    if (dragging) slide(e.y, false)
                }
                MotionEvent.ACTION_UP -> {
                    if (iconDown) {
                        iconDown = false
                        Live.setAuto(context, !isAuto())
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        invalidate(); for (ms in longArrayOf(120, 500)) postDelayed({ read() }, ms)
                        return true
                    }
                    if (dragging) slide(e.y, true)
                    else {
                        val key = keys.firstOrNull { it.second.contains(e.x, e.y) }?.first
                        try {
                            if (key == "auto") Live.setAuto(context, !isAuto())
                            else if (key == "ringer") am.ringerMode = if (am.ringerMode == 2) 1 else 2
                            else if (key != null) Src.click(context, key, this)
                            else if (!card.contains(e.x, e.y)) close()
                        } catch (x: Throwable) { Log.w(TAG, "panel key failed", x) }
                        if (key != null) { performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); invalidate(); for (ms in longArrayOf(120, 500, 1200)) postDelayed({ read() }, ms) }
                    }
                    drag = -1
                }
                MotionEvent.ACTION_CANCEL -> { drag = -1; iconDown = false }
            }
            return true
        }
    }

    /**
     * v131: long press on the media tile. A tall player card that grows out of the tile: the album art fills the top and fades into the card,
     * under it title, artist, progress, like / previous / play / next / shuffle, volume and the output switcher. The card is the same glass as
     * the other quick settings cards (no colour of its own), so it follows the panel behind it. Tap outside to close.
     */
    private class MediaPanel(ctx: Context, private val pal: Pal, private val from: RectF, private val behind: (Float) -> Unit) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        private val pt = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        /** One design unit: the card is 360 x 653 units, shrunk to fit short screens. */
        private var u = d
        private val card = RectF()
        private val box = RectF()
        private val art = RectF()
        private val badge = RectF()
        private val seek = RectF()
        private val vol = RectF()
        private val output = RectF()
        /** like, previous, play, next, shuffle */
        private val keys = Array(5) { RectF() }
        private val path = Path()
        private var shader: BitmapShader? = null
        private var shaderOf: Bitmap? = null
        private val matrix = Matrix()
        private var appPkg: String? = null
        private var appIcon: Drawable? = null
        private val actionIcons = HashMap<String, Drawable?>()
        private var marqueeTitle = ""
        private var marqueeFrom = 0L
        private var t = 0f
        private var closing = false
        private var anim: android.animation.ValueAnimator? = null
        private var drag = 0 // 1 seek, 2 volume
        private var seekTo = 0f
        private val tick = object : Runnable {
            override fun run() { Media.refresh(context); invalidate(); postDelayed(this, 500L) }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); anim?.cancel(); pressAnim?.cancel(); super.onDetachedFromWindow() }

        fun open() = run(1f, 620L, android.animation.TimeInterpolator { p ->
            if (p >= 1f) 1f else 1f - kotlin.math.exp(-7f * p) * (kotlin.math.cos(7f * p) + kotlin.math.sin(7f * p))
        }) {}
        private fun close() {
            if (closing) return
            closing = true
            run(0f, 380L, android.animation.TimeInterpolator { p -> if (p >= 1f) 1f else (1f - (1f + 9f * p) * kotlin.math.exp(-9f * p)) / 0.99877f }) { (parent as? ViewGroup)?.removeView(this) }
        }

        private fun run(to: Float, ms: Long, curve: android.animation.TimeInterpolator, end: () -> Unit) {
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(t, to).apply {
                duration = ms
                interpolator = curve
                addUpdateListener { t = it.animatedValue as Float; behind((1f - t).coerceIn(0f, 1f)); invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) { end() }
                })
                start()
            }
        }

        /** The button under the finger (0..4 = keys, 5 = media output) sinks, and springs back when let go. */
        private var held = -1
        private var press = 0f
        private var pressAnim: android.animation.ValueAnimator? = null
        private fun pressTo(to: Float) {
            pressAnim?.cancel()
            pressAnim = android.animation.ValueAnimator.ofFloat(press, to).apply {
                duration = if (to > 0f) 100L else 420L
                interpolator = if (to > 0f) android.view.animation.DecelerateInterpolator() else android.view.animation.OvershootInterpolator(3.5f)
                addUpdateListener { press = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        private fun squeeze(c: Canvas, i: Int, r: RectF) {
            if (i != held) return
            val k = 1f - 0.16f * press
            c.scale(k, k, r.centerX(), r.centerY())
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            u = minOf(d, (w - 40f * d) / 360f, (h - 32f * d) / 653f).coerceAtLeast(d * 0.5f)
            val cw = 360f * u; val ch = 653f * u
            card.set((w - cw) / 2f, (h - ch) / 2f, (w + cw) / 2f, (h + ch) / 2f)
            val l = card.left; val top = card.top; val b = card.bottom
            fun around(r: RectF, cx: Float, cy: Float, hw: Float, hh: Float) = r.set(cx - hw, cy - hh, cx + hw, cy + hh)
            around(badge, l + 319f * u, top + 42f * u, 15f * u, 15f * u)
            seek.set(l + 22f * u, b - 275.5f * u, l + 338f * u, b - 270.5f * u)
            val xs = floatArrayOf(45f, 112f, 180f, 248f, 315f)
            for (i in keys.indices) around(keys[i], l + xs[i] * u, b - 184f * u, 29f * u, 29f * u)
            vol.set(l + 62f * u, b - 110.5f * u, l + 298f * u, b - 106f * u)
            around(output, card.centerX(), b - 48f * u, 74f * u, 21f * u)
        }

        private fun duration() = Media.duration()
        private fun time(ms: Long) = String.format(Locale.US, "%02d:%02d", ms / 60000, ms / 1000 % 60)
        private fun volume() = am.getStreamVolume(3).toFloat() / maxOf(1, am.getStreamMaxVolume(3))

        private fun fade(color: Int, a: Float) = (color and 0x00FFFFFF) or (((color ushr 24) * a).toInt().coerceIn(0, 255) shl 24)

        private fun boxPath(rad: Float) { path.reset(); path.addRoundRect(box, rad, rad, Path.Direction.CW) }

        /** Cover across the whole card width. Its alpha runs out towards the bottom, so whatever the card is made of shows through. */
        private fun drawArt(c: Canvas, rad: Float, a: Float) {
            art.set(box.left, box.top, box.right, minOf(box.bottom, box.top + box.width()))
            if (art.width() <= 0f || art.height() <= 0f) return
            val cover = Media.art
            if (Media.controller == null) return
            if (cover == null) {
                pt.style = Paint.Style.FILL; pt.color = fade(pal.onSub, a); pt.textAlign = Paint.Align.CENTER; pt.textSize = 110f * u
                c.drawText("\u266A", art.centerX(), art.centerY(), pt)
                return
            }
            if (cover !== shaderOf) { shaderOf = cover; shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            val k = maxOf(box.width() / cover.width, box.width() / cover.height)
            matrix.setScale(k, k)
            matrix.postTranslate(box.centerX() - cover.width * k / 2f, box.top + (box.width() - cover.height * k) / 2f)
            shader?.setLocalMatrix(matrix)
            val save = c.saveLayer(art, null)
            c.save(); c.clipRect(art)
            boxPath(rad)
            pt.style = Paint.Style.FILL; pt.color = fade(-1, a); pt.shader = shader
            c.drawPath(path, pt)
            pt.shader = null
            c.restore()
            mask.shader = LinearGradient(0f, art.top + art.width() * 0.50f, 0f, art.top + art.width() * 0.92f, -1, 0, Shader.TileMode.CLAMP)
            c.drawRect(art, mask)
            c.restoreToCount(save)
        }

        /** The title, scrolling with soft edges when it does not fit. */
        private fun drawTitle(c: Canvas, s: String, y: Float) {
            pt.style = Paint.Style.FILL; pt.color = pal.onGlass; pt.typeface = face(true); pt.textSize = 30f * u
            val left = card.left + 26f * u; val right = card.right - 26f * u
            val w = pt.measureText(s)
            val now = android.os.SystemClock.elapsedRealtime()
            if (s != marqueeTitle) { marqueeTitle = s; marqueeFrom = now }
            if (w <= right - left) { pt.textAlign = Paint.Align.CENTER; c.drawText(s, card.centerX(), y, pt); return }
            val loop = w + 56f * u
            val x = (maxOf(0L, now - marqueeFrom - 1500L) / 1000f * 36f * u) % loop
            val area = RectF(left, y - 34f * u, right, y + 12f * u)
            val save = c.saveLayer(area, null)
            c.clipRect(area)
            pt.textAlign = Paint.Align.LEFT
            c.drawText(s, left - x, y, pt)
            c.drawText(s, left - x + loop, y, pt)
            val edge = 18f * u / area.width()
            mask.shader = LinearGradient(left, 0f, right, 0f, intArrayOf(0, -1, -1, 0), floatArrayOf(0f, edge, 1f - edge, 1f), Shader.TileMode.CLAMP)
            c.drawRect(area, mask)
            c.restoreToCount(save)
            postInvalidateOnAnimation()
        }

        private fun badgeIcon(): Drawable? {
            val pkg = Media.controller?.packageName
            if (pkg != appPkg) {
                appPkg = pkg
                actionIcons.clear()
                appIcon = try { pkg?.let { context.packageManager.getApplicationIcon(it) } } catch (t: Throwable) { null }
            }
            return appIcon
        }

        /** The icon the player itself gives its button (it shows the liked / shuffle state). */
        private fun actionIcon(a: PlaybackState.CustomAction): Drawable? = actionIcons.getOrPut(a.action + "/" + a.icon) {
            try {
                val pkg = Media.controller?.packageName ?: return@getOrPut null
                context.packageManager.getResourcesForApplication(pkg).getDrawable(a.icon, null)?.mutate()
            } catch (t: Throwable) { null }
        }

        override fun onDraw(c: Canvas) {
            ShadeGlass.host = this
            val at = IntArray(2); getLocationOnScreen(at)
            val src = RectF(from).apply { offset(-at[0].toFloat(), -at[1].toFloat()) }
            box.set(src.left + (card.left - src.left) * t, src.top + (card.top - src.top) * t,
                src.right + (card.right - src.right) * t, src.bottom + (card.bottom - src.bottom) * t)
            val rad = (46f * u * t.coerceIn(0f, 1f) + minOf(36f * d, src.height() / 2f) * (1f - t.coerceIn(0f, 1f)))
            // the same glass as every quick settings card: no fill colour of its own
            ShadeGlass.under(c, box, rad, d)
            pt.style = Paint.Style.FILL; pt.color = fade(pal.sheet, t.coerceIn(0f, 1f))
            c.drawRoundRect(box, rad, rad, pt)
            pt.color = pal.glass
            c.drawRoundRect(box, rad, rad, pt)
            val a = ((t - 0.35f) / 0.55f).coerceIn(0f, 1f)
            drawArt(c, rad, a)
            GlassFx.draw(c, box, rad, d)
            if (a <= 0f) return
            val save = c.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255 * a).toInt())
            val grow = box.width() / card.width()
            c.translate(box.centerX(), box.centerY())
            c.scale(grow, grow)
            c.translate(-card.centerX(), -card.centerY())

            if (Media.controller == null) {
                drawEmpty(c)
                c.restoreToCount(save)
                return
            }
            badgeIcon()?.let { it.setBounds(badge.left.toInt(), badge.top.toInt(), badge.right.toInt(), badge.bottom.toInt()); it.draw(c) }

            pt.setShadowLayer(8f * u, 0f, 2f * u, 0x66000000)
            drawTitle(c, Media.title.ifEmpty { "Not playing" }, card.bottom - 335f * u)
            pt.textAlign = Paint.Align.CENTER; pt.color = pal.onSub; pt.typeface = face(false); pt.textSize = 18f * u
            c.drawText(ellipsize(Media.artist.ifEmpty { "Media" }, pt, card.width() - 52f * u), card.centerX(), card.bottom - 307f * u, pt)
            pt.clearShadowLayer()

            drawSeek(c)
            drawKeys(c)
            drawVolume(c)
            c.save(); squeeze(c, 5, output); drawOutput(c); c.restore()
            c.restoreToCount(save)
        }

        /** Nothing playing: one clear message in the art area, then only what still works (play resumes the last player, volume). */
        private fun drawEmpty(c: Canvas) {
            val cx = card.centerX(); val cy = card.top + 170f * u
            pt.style = Paint.Style.FILL; pt.color = 0x26FFFFFF
            c.drawCircle(cx, cy, 64f * u, pt)
            pt.color = pal.onGlass
            val n = 70f * u
            c.drawCircle(cx - n * 0.18f, cy + n * 0.25f, n * 0.17f, pt)
            c.drawRect(cx - n * 0.07f, cy - n * 0.4f, cx + n * 0.03f, cy + n * 0.25f, pt)
            c.drawRect(cx - n * 0.07f, cy - n * 0.4f, cx + n * 0.32f, cy - n * 0.24f, pt)
            pt.textAlign = Paint.Align.CENTER; pt.typeface = face(true); pt.textSize = 26f * u
            c.drawText("Nothing playing", cx, card.top + 290f * u, pt)
            pt.color = pal.onSub; pt.typeface = face(false); pt.textSize = 16f * u
            c.drawText("Tap here to open music", cx, card.top + 320f * u, pt)
            val k = keys[2]
            pt.color = 0x1FFFFFFF
            c.drawCircle(k.centerX(), k.centerY(), 36f * u, pt)
            pt.color = pal.onGlass
            val s = 13f * u
            path.reset()
            path.moveTo(k.centerX() - s * 0.6f, k.centerY() - s); path.lineTo(k.centerX() + s, k.centerY()); path.lineTo(k.centerX() - s * 0.6f, k.centerY() + s); path.close()
            c.drawPath(path, pt)
            drawVolume(c)
        }

        private fun drawSeek(c: Canvas) {
            val len = duration()
            val f = if (drag == 1) seekTo else Media.progress()
            MediaLook.bar(c, seek, f, u)
            if (Media.playing && len > 0) postInvalidateOnAnimation()
            pt.style = Paint.Style.FILL
            pt.color = pal.onSub; pt.typeface = face(false); pt.textSize = 14f * u
            pt.textAlign = Paint.Align.LEFT; c.drawText(time(if (len > 0) (f * len).toLong() else 0L), seek.left, seek.bottom + 27f * u, pt)
            pt.textAlign = Paint.Align.RIGHT; c.drawText(time(len), seek.right, seek.bottom + 27f * u, pt)
        }

        private fun drawKeys(c: Canvas) {
            for (i in keys.indices) {
                val x = keys[i].centerX(); val y = keys[i].centerY()
                c.save()
                squeeze(c, i, keys[i])
                if (i == 0 || i == 4) { extraIcon(c, i == 4, x, y); c.restore(); continue }
                if (i == 2) {
                    pt.style = Paint.Style.FILL; pt.color = (MediaLook.accent() and 0x00FFFFFF) or 0x66000000
                    c.drawCircle(x, y, 28f * u, pt)
                }
                pt.style = Paint.Style.FILL; pt.color = pal.onGlass
                val s = 10f * u
                fun tri(px: Float, dir: Float) {
                    path.reset(); path.moveTo(px - dir * s * 0.8f, y - s); path.lineTo(px + dir * s * 0.8f, y); path.lineTo(px - dir * s * 0.8f, y + s); path.close()
                    c.drawPath(path, pt)
                }
                when {
                    i == 1 -> { tri(x + 3f * u, -1f); c.drawRect(x - s * 1.05f, y - s, x - s * 0.65f, y + s, pt) }
                    i == 3 -> { tri(x - 3f * u, 1f); c.drawRect(x + s * 0.65f, y - s, x + s * 1.05f, y + s, pt) }
                    Media.playing -> {
                        c.drawRoundRect(x - s, y - s * 1.2f, x - s * 0.3f, y + s * 1.2f, u, u, pt)
                        c.drawRoundRect(x + s * 0.3f, y - s * 1.2f, x + s, y + s * 1.2f, u, u, pt)
                    }
                    else -> tri(x + 2f * u, 1f)
                }
                c.restore()
            }
        }

        /** A round arrow with "10": forward when [ahead]. */
        private fun skipIcon(c: Canvas, ahead: Boolean, x: Float, y: Float) {
            c.save()
            if (ahead) c.scale(-1f, 1f, x, y)
            pt.style = Paint.Style.STROKE; pt.strokeWidth = 2.4f * u; pt.strokeCap = Paint.Cap.ROUND; pt.strokeJoin = Paint.Join.ROUND
            pt.color = pal.onGlass
            val r = 13f * u
            c.drawArc(x - r, y - r, x + r, y + r, -90f, -300f, false, pt)
            // the arc ends up right of the top, the head sits at the top and points back
            path.reset(); path.moveTo(x + 4f * u, y - r - 5f * u); path.lineTo(x - 1f * u, y - r); path.lineTo(x + 4f * u, y - r + 5f * u)
            c.drawPath(path, pt)
            c.restore()
            pt.style = Paint.Style.FILL; pt.textAlign = Paint.Align.CENTER; pt.typeface = face(true); pt.textSize = 10f * u
            c.drawText("10", x, y + 3.5f * u, pt)
        }

        /** Like / shuffle: the player's own icon when it has the button, else ours; faded when the player offers neither. */
        private fun extraIcon(c: Canvas, shuffle: Boolean, x: Float, y: Float) {
            val a = Media.custom(shuffle)
            val able = a != null || (!shuffle && Media.canRate())
            if (!able && duration() > 0) { skipIcon(c, shuffle, x, y); return }
            val color = if (able) pal.onGlass else fade(pal.onGlass, 0.45f)
            val icon = a?.let { actionIcon(it) }
            val s = 14f * u
            if (icon != null) {
                icon.setTint(color)
                icon.setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt())
                icon.draw(c)
                return
            }
            c.save(); c.translate(x - 12f * u * 1.15f, y - 12f * u * 1.15f); c.scale(u * 1.15f, u * 1.15f)
            pt.color = color; pt.strokeWidth = 2.2f; pt.strokeCap = Paint.Cap.ROUND; pt.strokeJoin = Paint.Join.ROUND
            path.reset()
            if (shuffle) {
                pt.style = Paint.Style.STROKE
                path.moveTo(3f, 7f); path.lineTo(7f, 7f); path.cubicTo(12f, 7f, 12f, 17f, 17f, 17f); path.lineTo(21f, 17f)
                path.moveTo(3f, 17f); path.lineTo(7f, 17f); path.cubicTo(12f, 17f, 12f, 7f, 17f, 7f); path.lineTo(21f, 7f)
                path.moveTo(18f, 4f); path.lineTo(21f, 7f); path.lineTo(18f, 10f)
                path.moveTo(18f, 14f); path.lineTo(21f, 17f); path.lineTo(18f, 20f)
            } else {
                pt.style = if (Media.liked()) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
                path.addRect(3f, 10f, 6.5f, 21f, Path.Direction.CW)
                path.moveTo(9f, 10.5f); path.lineTo(13f, 3f); path.cubicTo(15.5f, 3f, 16f, 5f, 15.2f, 7f); path.lineTo(14.3f, 9.5f)
                path.lineTo(20f, 9.5f); path.cubicTo(21.5f, 9.5f, 22f, 11f, 21.6f, 12.5f); path.lineTo(19.3f, 19.5f)
                path.cubicTo(19f, 20.5f, 18f, 21f, 17f, 21f); path.lineTo(9f, 21f); path.close()
            }
            c.drawPath(path, pt)
            c.restore()
            pt.style = Paint.Style.FILL
        }

        private fun drawVolume(c: Canvas) {
            val v = volume().coerceIn(0f, 1f)
            val h = vol.height() / 2f
            pt.style = Paint.Style.FILL; pt.color = 0x38FFFFFF
            c.drawRoundRect(vol, h, h, pt)
            path.reset(); path.addRoundRect(vol, h, h, Path.Direction.CW)
            c.save(); c.clipPath(path)
            pt.color = MediaLook.lift(MediaLook.accent(), 0.55f)
            c.drawRect(vol.left, vol.top, vol.left + vol.width() * v, vol.bottom, pt)
            c.restore()
            val dim = fade(pal.onGlass, 0.5f)
            OemIcons.draw(c, 0, card.left + 41f * u, vol.centerY(), 26f * u, dim, 0.3f)
            OemIcons.draw(c, 0, card.left + 320f * u, vol.centerY(), 26f * u, dim, 1f)
        }

        private fun drawOutput(c: Canvas) {
            val h = output.height() / 2f
            pt.style = Paint.Style.FILL; pt.color = 0x26FFFFFF
            c.drawRoundRect(output, h, h, pt)
            // two earbuds
            pt.color = pal.onGlass
            val x = output.left + 26f * u; val y = output.centerY()
            for ((dx, dy) in listOf(-6f to -4f, 7f to 1f)) {
                c.drawCircle(x + dx * u, y + dy * u, 5.5f * u, pt)
                c.drawRoundRect(x + (dx - 2f) * u, y + dy * u, x + (dx + 2f) * u, y + (dy + 13f) * u, 2f * u, 2f * u, pt)
            }
            pt.typeface = face(false); pt.textSize = 14.5f * u; pt.textAlign = Paint.Align.LEFT
            c.drawText("Media output", output.left + 48f * u, y + 5f * u, pt)
        }

        private fun slide(x: Float) {
            if (drag == 1) seekTo = ((x - seek.left) / seek.width()).coerceIn(0f, 1f)
            if (drag == 2) try {
                am.setStreamVolume(3, Math.round(((x - vol.left) / vol.width()).coerceIn(0f, 1f) * am.getStreamMaxVolume(3)), 0)
            } catch (e: Throwable) { Log.w(TAG, "volume failed", e) }
            invalidate()
        }

        private fun near(r: RectF, x: Float, y: Float) = x in r.left - 10f * u..r.right + 10f * u && y in r.top - 20f * u..r.bottom + 20f * u

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (closing) return true
            val x = e.x; val y = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    drag = if (duration() > 0 && near(seek, x, y)) 1 else if (near(vol, x, y)) 2 else 0
                    held = if (drag != 0) -1 else if (output.contains(x, y)) 5 else keys.indexOfFirst { it.contains(x, y) }
                    if (held >= 0) pressTo(1f)
                    if (drag != 0) slide(x)
                }
                MotionEvent.ACTION_MOVE -> if (drag != 0) slide(x)
                MotionEvent.ACTION_UP -> {
                    if (held >= 0) pressTo(0f)
                    if (drag == 1) Media.seek((seekTo * duration()).toLong())
                    else if (drag == 0) {
                        val k = keys.indexOfFirst { it.contains(x, y) }
                        if (k >= 0 && (Media.controller != null || k == 2)) {
                            if (k == 0 || k == 4) Media.extra(k == 4) else Media.press(context, k - 1)
                            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            postDelayed({ invalidate() }, 150L)
                        }
                        else if (Media.controller != null && output.contains(x, y)) Media.output(context)
                        else if (badge.contains(x, y) || (card.contains(x, y) && y < card.top + card.width() * 0.7f)) Media.open(context)
                        else if (!card.contains(x, y)) close()
                    }
                    drag = 0
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> { drag = 0; if (held >= 0) pressTo(0f) }
            }
            return true
        }
    }

    private class SkinView(ctx: Context, private val single: Boolean) : FrameLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        // the shade is always the night look
        private val pal = Pal(true)
            .also { QsStyles.light = false }
        private val sheet = object : FrameLayout(ctx) {
            private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            /** 0..255, only the sheet itself (not the content) fades with the open motion. */
            var fade = 255
                set(v) { if (field != v) { field = v; invalidate() } }
            private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
            private val handle = Paint(Paint.ANTI_ALIAS_FLAG)
            private val path = Path()
            private val rect = RectF()
            override fun onDraw(c: Canvas) {
                if (fade >= 255) { drawSheet(c); return }
                val r = 34f * d
                val n = c.saveLayerAlpha(-width.toFloat(), -r, 2f * width, height.toFloat(), fade)
                drawSheet(c)
                c.restoreToCount(n)
            }
            private fun drawSheet(c: Canvas) {
                ShadeGlass.host = this
                val r = 34f * d
                // landscape: the stock panel stops short of the camera cutout, the sheet goes on to the screen edges
                val at = IntArray(2); getLocationOnScreen(at)
                val screen = resources.displayMetrics.widthPixels
                val wide = screen > resources.displayMetrics.heightPixels
                val gapL = if (wide) maxOf(0, at[0]).toFloat() else 0f
                val gapR = if (wide) maxOf(0, screen - at[0] - width).toFloat() else 0f
                // v97: with no blur behind (device without it) nothing frosts what is behind, so the sheet brings its own dense frosted base;
                // with the real shade blur the tint stays light (lighter still with the liquid glass panel)
                bg.color = if (!QsCfg.blurShown() && !ShadeGlass.hasPicture) 0xDC262B36.toInt()
                    else if (QsCfg.panelGlass) (pal.sheet and 0x00FFFFFF) or (((pal.sheet ushr 24) * (if (pal.night) 2 else 3) / 4) shl 24) else pal.sheet
                path.reset(); rect.set(-gapL, -r, width + gapR, height.toFloat())
                path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                ShadeGlass.host = this
                if (ShadeGlass.backdrop(c, path)) bg.color = if (ShadeGlass.enabled) 0x2612161F else pal.sheet
                c.drawPath(path, bg)
                // v143: over a white app the blur turns the sheet almost white and the white texts vanish: a fixed dim keeps them readable
                bg.color = 0x47000000
                c.drawPath(path, bg)
                line.shader = LinearGradient(0f, height - r, 0f, height.toFloat(), pal.strokeB, pal.strokeA, Shader.TileMode.CLAMP)
                rect.set(d / 2 - gapL, -r, width + gapR - d / 2, height - d / 2)
                path.reset(); path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                if (!ShadeGlass.ready) c.drawPath(path, line)
                handle.color = pal.sub
                if (QsCfg.panelGlass && !ShadeGlass.ready) { rect.set(0f, -r, width.toFloat(), height.toFloat()); PanelGlass.draw(c, rect, r, d) }
                rect.set(width / 2f - 18f * d, height - 14f * d, width / 2f + 18f * d, height - 10f * d)
                c.drawRoundRect(rect, 2f * d, 2f * d, handle)
            }
        }
        /** Tiles scrolled up into the header's room lie outside the grid's bounds: touches there are handed to the grid. */
        private val content = object : LinearLayout(ctx) {
            private var toGrid = false
            private var startX = 0f
            private var startY = 0f
            private var startOpen = 0f
            private var onQs = false
            private var pulling = false
            private var vt: android.view.VelocityTracker? = null
            private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

            /** A vertical drag moves between the one-row and the full stage; taps and sideways drags stay with the children. */
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (!grid.compact) return pass(e)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = e.x; startY = e.y; startOpen = grid.open; pulling = false
                        stopStage()
                        onQs = e.y >= qs.top && e.y <= qs.bottom
                        vt?.recycle(); vt = android.view.VelocityTracker.obtain()
                        vt?.addMovement(e)
                        pass(e)
                        // open: a swipe up on the tiles folds them, it must not close the shade
                        if (startOpen >= 1f && onQs) parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(e)
                        val dx = e.x - startX
                        val dy = e.y - startY
                        if (!pulling && Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.3f &&
                            ((dy > 0f && startOpen < 1f) || (dy < 0f && startOpen > 0f && onQs))) {
                            pulling = true
                            startY = e.y
                            parent?.requestDisallowInterceptTouchEvent(true)
                            val stop = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                            pass(stop); stop.recycle()
                        }
                        if (pulling) { setStage(startOpen + (e.y - startY) / maxOf(120f * d, grid.travel)); return true }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (pulling || (grid.open > 0f && grid.open < 1f)) {
                            vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                            val v = vt?.yVelocity ?: 0f
                            settle(stageTarget(startOpen, v), v)
                        }
                        vt?.recycle(); vt = null
                        if (pulling) { pulling = false; return true }
                    }
                }
                pass(e)
                return true
            }

            private fun pass(e: MotionEvent): Boolean {
                val x = (qs.left + gridCard.left + grid.left).toFloat()
                val y = (qs.top + gridCard.top + grid.top).toFloat()
                if (e.actionMasked == MotionEvent.ACTION_DOWN)
                    toGrid = shift > 0f && qs.visibility == View.VISIBLE && e.y < y && e.y >= y - shift
                if (!toGrid) return super.dispatchTouchEvent(e)
                val copy = MotionEvent.obtain(e)
                copy.offsetLocation(-x, -y)
                return try { grid.dispatchTouchEvent(copy) } finally { copy.recycle() }
            }
        }
        private val parts = ArrayList<View>()
        private val qs = LinearLayout(ctx)
        private val grid = QsGrid(ctx, pal)
        private val slider = SliderView(ctx, pal, 0)
        private val volume = SliderView(ctx, pal, 1)
        private val gridCard = Card(ctx, pal)
        private val sliderCard = Card(ctx, pal)
        private val mainRow = LinearLayout(ctx)
        private val fold = Fold(ctx)
        private val extras = listOf(SliderView(ctx, pal, 2), SliderView(ctx, pal, 3), SliderView(ctx, pal, 4))
        private val handle = MoreHandle(ctx)
        private var moreOpen = false
        private var moreAnim: android.animation.ValueAnimator? = null
        private val statusRow = StatusRow(ctx, pal)
        private val header = HeaderView(ctx, pal) { toggleEdit() }
        private val notif = NotifCard(ctx, pal)
        private var curSide = 0
        val side get() = curSide
        val motion = OpenMotion(d, { resources.displayMetrics.widthPixels.toFloat() }) { applyMotion() }
        private var openF = 0f
        private val restAt = IntArray(2)
        // v172: must stay above init, init already calls setExpansion (v171 crashed here and the stock shade showed)
        private val liquid = OpenLiquid(d)
        private var fingerX = 0f
        private val chase = Runnable { applyMotion() }
        /** The configuration this instance was built for. */
        val born = Configuration(ctx.resources.configuration)
        private var editing = false
        private var seenCfg = -1
        private val liveRedraw = Runnable {
            // v75q: a changed tile style / titles / big tiles switch is applied within a second, no restart
            QsCfg.read(context)
            if (seenCfg != QsCfg.stamp) { seenCfg = QsCfg.stamp; applyLayout(); requestLayout(); sheet.invalidate(); setExpansion(openF) }
            statusRow.invalidate(); header.invalidate(); grid.tick()
        }

        init {
            tag = "thunder_skin"
            isClickable = true
            // v75d: a ViewGroup hands touches to its children by Z first (elevation + translationZ), then by child order. Stock children with a
            // positive Z (notification list, footer buttons) were asked BEFORE the skin even when hidden. A big Z puts the skin first for touches
            // and last for drawing; no outline = no shadow.
            translationZ = 2000f
            outlineProvider = null
            sheet.setWillNotDraw(false)
            clipChildren = false
            addView(sheet, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val sbId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) ctx.resources.getDimensionPixelSize(sbId) else (28 * d).toInt()
            val side = (18 * d).toInt()
            content.orientation = LinearLayout.VERTICAL
            for (g in listOf<ViewGroup>(this, sheet, content, qs, gridCard, sliderCard, mainRow)) { g.clipChildren = false; g.clipToPadding = false }
            content.setPadding(side, 0, side, (28 * d).toInt())
            sheet.addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fun add(v: View, h: Int, top: Float) {
                parts.add(v)
                content.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { topMargin = (top * d).toInt() })
            }
            // the stock status bar height: the status row takes exactly that, so the clock sits where the stock one does
            add(statusRow, maxOf(sb, (24 * d).toInt()), 0f)
            header.onReset = { grid.resetLayout() }
            grid.lead = { if (header.height > 0) (qs.top + gridCard.top + grid.top - header.top).toFloat() else 0f }
            grid.onScrolled = { px -> if (px != shift) { shift = px; placeHeader() } }
            grid.onExpand = { sp, r -> showPanel(sp, r) }
            slider.onExpand = { sp, r -> showPanel(sp, r) }
            volume.onExpand = { sp, r -> showPanel(sp, r) }
            add(header, (56 * d).toInt(), 6f)
            qs.orientation = LinearLayout.VERTICAL
            gridCard.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            qs.addView(gridCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            mainRow.gravity = android.view.Gravity.CENTER_VERTICAL
            mainRow.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            mainRow.addView(volume, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() })
            sliderCard.addView(mainRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            for (v in extras) fold.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            sliderCard.addView(fold, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            sliderCard.addView(handle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (24 * d).toInt()))
            fold.f = 0f
            handle.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); setMore(!moreOpen) }
            volume.visibility = View.GONE
            qs.addView(sliderCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
            parts.add(qs)
            content.addView(qs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() })
            notif.covered = { panel?.parent != null }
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
            focus = false
            notif.reload()
            stopStage(); setStage(0f)
            QsCfg.read(context)
            seenCfg = QsCfg.stamp
            applyLayout()
            slider.reload(); volume.reload()
            closeMore()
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
            // v75q: every plate style (Vivo, Round, iOS ...) gives the vivo control centre layout: big clock header, glass cards, brightness +
            // volume card. It is for the single shade, the quick settings side of the split shade and the editor ("Customise"). Thunder = the old box look.
            val styled = QsCfg.plate() && !notifOnly && !qsOnly
            qs.visibility = if (notifOnly || (focus && !big)) View.GONE else View.VISIBLE
            notif.visibility = if (big) View.GONE else View.VISIBLE
            sliderCard.visibility = if (editing || qsOnly) View.GONE else View.VISIBLE
            volume.visibility = if (!notifOnly && !editing) View.VISIBLE else View.GONE
            // v90: the single shade always has the same slider card (pills + A / bell buttons), whatever the tile style
            val pills = !notifOnly && !qsOnly && !editing
            slider.flat = pills; volume.flat = pills
            gridCard.styled = false // the plate grid draws its own cards (the big tiles sit above the first one)
            sliderCard.styled = pills
            // v113: landscape is too short for two stacked pills (the card was squeezed and the volume pill hung out of it): one row, side by side
            val row = land && pills
            if (!pills && moreOpen) closeMore()
            placeSliders(row, pills)
            // v183: no room for the tiles and all five sliders on a short screen: the tiles make way while the card is open
            gridCard.visibility = if (moreOpen && resources.configuration.screenHeightDp < 740) View.GONE else View.VISIBLE
            grid.split = qsOnly
            grid.styled = styled
            grid.compact = single && styled && !editing
            if (land && grid.compact && grid.open > 0.5f) sliderCard.visibility = View.GONE
            // landscape is short: a small header, the clock goes to the status row
            val bigHead = styled && (!land || editing)
            statusRow.showClock = !bigHead
            header.big = bigHead
            val hlp = header.layoutParams
            val hh = ((if (bigHead) 84 else if (land) 48 else 56) * d).toInt()
            if (hlp.height != hh) { hlp.height = hh; header.layoutParams = hlp }
            // the editor (any style) and the Thunder box grid of the split side fill the screen; the plate grid outside the editor wraps its content
            val fillH = big && !(styled && !editing)
            val wantH = if (fillH) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
            val wantW = if (fillH) 1f else 0f
            for (v in listOf<View>(qs, gridCard, grid)) {
                val lp = v.layoutParams as LinearLayout.LayoutParams
                if (lp.height != wantH || lp.weight != wantW) { lp.height = wantH; lp.weight = wantW; v.layoutParams = lp }
            }
            header.canEdit = !notifOnly
            header.editing = editing
        }

        /** Portrait: everything stacked, the chevron at the bottom. Landscape: pills side by side, the button at the end, the extras in one row. */
        private fun placeSliders(row: Boolean, pills: Boolean) {
            val gap = (8 * d).toInt()
            val side = (12 * d).toInt()
            val button = (40 * d).toInt()
            handle.visibility = if (pills) View.VISIBLE else View.GONE
            val home: ViewGroup = if (row) mainRow else sliderCard
            if (handle.parent !== home) {
                (handle.parent as? ViewGroup)?.removeView(handle)
                home.addView(handle, LinearLayout.LayoutParams(0, 0))
            }
            handle.round = row
            val hp = handle.layoutParams as LinearLayout.LayoutParams
            hp.width = if (row) button else ViewGroup.LayoutParams.MATCH_PARENT
            hp.height = if (row) button else (24 * d).toInt()
            hp.marginStart = if (row) side else 0
            hp.bottomMargin = if (row) 0 else -(8 * d).toInt()
            handle.layoutParams = hp
            fun lay(group: LinearLayout, views: List<View>, firstTop: Int) {
                group.orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                for ((i, v) in views.withIndex()) {
                    val lp = v.layoutParams as LinearLayout.LayoutParams
                    lp.width = if (row) 0 else ViewGroup.LayoutParams.MATCH_PARENT
                    lp.weight = if (row) 1f else 0f
                    lp.topMargin = if (row) firstTop else if (i == 0) firstTop else gap
                    lp.marginStart = if (row && i > 0) side else 0
                    v.layoutParams = lp
                }
            }
            lay(mainRow, listOf(slider, volume), 0)
            lay(fold, extras, gap)
            // the extra row ends where the two main pills end
            val fp = fold.layoutParams as LinearLayout.LayoutParams
            fp.marginEnd = if (row) button + side else 0
            fold.layoutParams = fp
            for (v in extras) v.flat = pills
        }

        private fun setMore(open: Boolean) {
            if (open == moreOpen) return
            moreOpen = open
            // the rows of tiles fold first, there is no height for both
            if (open && grid.compact && grid.open > 0f) settle(0f)
            applyLayout()
            if (open) for (v in extras) v.intro()
            moreAnim?.cancel()
            moreAnim = android.animation.ValueAnimator.ofFloat(fold.f, if (open) 1f else 0f).apply {
                duration = 340L
                interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener { fold.f = it.animatedValue as Float; handle.f = fold.f }
                start()
            }
        }

        /** Folded at once, no animation. */
        private fun closeMore() {
            moreOpen = false
            moreAnim?.cancel()
            fold.f = 0f
            handle.f = 0f
            gridCard.visibility = View.VISIBLE
        }

        /** v144: the notifications own the page (tiles and sliders folded away). */
        private var focus = false
        private var downY = 0f
        private var downX = 0f
        private var downTop = false
        private var tracking = false

        private var rowsFrom = 0f
        private var rowsStage = false
        private var rowsAnchor = 0f
        private var rowsTracker: android.view.VelocityTracker? = null

        /**
         * Watches (never takes) a gesture on the notification rows. v158, like ColorOS: down at the list's start pulls the quick
         * settings open with the finger, up folds them first, the next up gives the list the whole page, down brings it back.
         */
        fun watch(e: MotionEvent) {
            ShadeNotifs.touch(e.actionMasked)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    tracking = single && !editing && ShadeNotifs.hits(e.rawX, e.rawY)
                    downY = e.rawY
                    downTop = ShadeNotifs.atTop
                    rowsStage = false
                    rowsFrom = grid.open
                    rowsTracker?.recycle(); rowsTracker = null
                    if (tracking) {
                        stopStage()
                        rowsTracker = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return
                    rowsTracker?.addMovement(e)
                    val dy = e.rawY - downY
                    if (!rowsStage && !focus && grid.compact && Math.abs(dy) > ViewConfiguration.get(context).scaledTouchSlop &&
                        Math.abs(dy) > Math.abs(e.rawX - downX) * 1.3f &&
                        ((dy > 0f && downTop && rowsFrom < 1f) || (dy < 0f && rowsFrom > 0f))) {
                        rowsStage = true
                        rowsAnchor = e.rawY
                        ShadeNotifs.pinned = true
                    }
                    if (rowsStage) setStage(rowsFrom + (e.rawY - rowsAnchor) / maxOf(120f * d, grid.travel))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!tracking) return
                    tracking = false
                    rowsTracker?.addMovement(e); rowsTracker?.computeCurrentVelocity(1000)
                    val vy = rowsTracker?.yVelocity ?: 0f
                    rowsTracker?.recycle(); rowsTracker = null
                    if (rowsStage) { rowsStage = false; settle(stageTarget(rowsFrom, vy), vy); ShadeNotifs.pinned = true; return }
                    if (e.actionMasked == MotionEvent.ACTION_CANCEL) return
                    val dy = e.rawY - downY
                    val vertical = Math.abs(dy) > Math.abs(e.rawX - downX)
                    // a short quick flick counts as much as a longer drag
                    val up = vertical && (dy < -28f * d || (dy < -12f * d && vy < -600f * d))
                    val down = vertical && (dy > 56f * d || (dy > 16f * d && vy > 600f * d))
                    if (!focus && up && ShadeNotifs.live && pageOn()) setFocus(true)
                    else if (focus && down && downTop) setFocus(false)
                }
            }
        }

        private fun pageOn() = try { Settings.System.getInt(context.contentResolver, "thunder_notif_page", 1) != 0 } catch (_: Throwable) { true }

        private var turning = false

        /** v150: tiles slide away, then the list glides up; on the way back they drop in one after another. */
        private fun setFocus(value: Boolean) {
            if (turning || value == focus) return
            val parts = (0 until content.childCount).map { content.getChildAt(it) }
            val shown = parts.map { it.visibility == View.VISIBLE }
            // a dry run in the same frame tells which parts will leave and which will come back
            focus = value
            applyLayout()
            val next = parts.map { it.visibility == View.VISIBLE }
            focus = !value
            applyLayout()
            val leaving = parts.filterIndexed { i, _ -> shown[i] && !next[i] }
            val coming = parts.filterIndexed { i, _ -> !shown[i] && next[i] }
            val d = resources.displayMetrics.density
            val ease = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            val swap = Runnable {
                turning = false
                val from = notif.top
                focus = value
                setStage(0f)
                applyLayout()
                requestLayout()
                for (v in leaving) { v.animate().cancel(); v.alpha = 1f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f }
                for ((i, v) in coming.withIndex()) {
                    v.alpha = 0f; v.translationY = -28f * d; v.scaleX = 0.96f; v.scaleY = 0.96f
                    v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(60L + 35L * i)
                        .setDuration(360L).setInterpolator(ease).withEndAction { v.animate().startDelay = 0L }.start()
                }
                notif.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        notif.viewTreeObserver.removeOnPreDrawListener(this)
                        notif.translationY = (from - notif.top).toFloat()
                        notif.animate().translationY(0f).setStartDelay(0L).setDuration(420L).setInterpolator(ease).start()
                        return false
                    }
                })
            }
            if (leaving.isEmpty()) { swap.run(); return }
            turning = true
            for (v in leaving) v.animate().alpha(0f).translationY(-36f * d).scaleX(0.95f).scaleY(0.95f)
                .setStartDelay(0L).setDuration(140L).setInterpolator(ease).start()
            postDelayed(swap, 140L)
        }

        private var panel: View? = null
        private fun behind(a: Float) {
            content.alpha = a
            content.scaleX = 0.94f + 0.06f * a
            content.scaleY = content.scaleX
        }
        private fun showPanel(spec: String, from: RectF) {
            if (panel?.parent != null) return
            try {
                val p: View = if (NetPanel.handles(spec)) NetPanel(context, spec, from, ::netPlate, { c, r, rad -> GlassFx.draw(c, r, rad, d) }) { behind(it) } else if (spec == Media.SPEC) MediaPanel(context, pal, from) { behind(it) } else Panel(context, pal, grid, spec, from) { behind(it) }
                panel = p
                addView(p, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                if (p is NetPanel) p.open() else if (p is MediaPanel) p.open() else (p as Panel).open()
            } catch (t: Throwable) { behind(1f); Log.w(TAG, "panel failed", t) }
        }
        /** v177: the glass of the other expand cards, for [NetPanel]. */
        private val netPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun netPlate(host: View, c: Canvas, r: RectF, rad: Float) {
            ShadeGlass.host = host
            ShadeGlass.under(c, r, rad, d)
            netPaint.color = pal.glass
            c.drawRoundRect(r, rad, rad, netPaint)
            GlassFx.draw(c, r, rad, d)
        }
        private fun dropPanel() { panel?.let { removeView(it) }; panel = null; behind(1f) }

        private fun toggleEdit() {
            editing = !editing
            grid.setEditing(editing)
            applyLayout()
            requestLayout()
        }

        private val levelRedraw = Runnable { grid.levelsChanged(); slider.reload(); volume.reload(); if (moreOpen) for (v in extras) v.reload() }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            QsCfg.read(context)
            Live.add(context, liveRedraw)
            Live.addLevel(levelRedraw)
            // let the sheet's landscape bleed show past the stock panel
            var p = parent
            while (p is ViewGroup) { p.clipChildren = false; p.clipToPadding = false; p = p.parent }
            Live.setShown(visibility == View.VISIBLE)
            grid.setActive(visibility == View.VISIBLE)
        }

        override fun onDetachedFromWindow() {
            motion.snap(0f)
            liquid.clear()
            Live.setShown(false)
            try { if (editing) { editing = false; grid.setEditing(false) }; grid.setActive(false) } catch (_: Throwable) {}
            Live.removeLevel(levelRedraw)
            Live.remove(liveRedraw)
            super.onDetachedFromWindow()
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            if (changedView !== this) return
            try {
                val on = visibility == View.VISIBLE
                if (!on) { dropPanel(); stopStage(); setStage(0f); if (moreOpen) { closeMore(); applyLayout() } }
                Live.setShown(on)
                grid.setActive(on)
                if (!on && editing) { editing = false; grid.setEditing(false); applyLayout() }
            } catch (_: Throwable) {}
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            // colours and sizes are fixed per instance: a change swaps in a fresh skin at once
            val cfg = Configuration(newConfig ?: return)
            if (born.diff(cfg) == 0) return
            val rotated = born.orientation != cfg.orientation
            born.setTo(cfg)
            if (rotated) {
                holdF = shownF
                holdUntil = android.os.SystemClock.uptimeMillis() + 700L
                ShadeGlass.rotating()
            }
            // v115: swap before any other queued work, so the old layout is not left on screen
            handler.postAtFrontOfQueue { rebuild(this, cfg, rotated) }
        }

        /** v114: after a rotation the content settles into the new layout; the sheet stays solid, so nothing shows through. */
        fun intro() {
            content.animate().cancel()
            // v115: never fully transparent (that was the empty panel) and no start delay
            content.alpha = 0.5f; content.scaleX = 0.97f; content.scaleY = 0.97f
            content.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320L)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start()
        }

        private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

        // v158: the stage runs on a spring that starts with the finger's speed and can be caught at any time
        private var stageOn = false
        private var stageTo = 0f
        private var stageValue = 0f
        private var stageSpeed = 0f
        private var stageAt = 0L
        private val stageFrame = object : Runnable {
            override fun run() {
                if (!stageOn) return
                val now = System.nanoTime()
                var left = if (stageAt == 0L) 1f / 120f else ((now - stageAt) / 1e9f).coerceIn(0f, 0.032f)
                stageAt = now
                while (left > 0f) {
                    val h = minOf(left, 0.004f)
                    stageSpeed += (-380f * (stageValue - stageTo) - 37f * stageSpeed) * h
                    stageValue += stageSpeed * h
                    left -= h
                }
                if (Math.abs(stageValue - stageTo) < 0.002f && Math.abs(stageSpeed) < 0.05f) { stageOn = false; stageValue = stageTo; ShadeNotifs.pinned = false }
                setStage(stageValue)
                if (stageOn) postOnAnimation(this)
            }
        }
        private fun stopStage() { removeCallbacks(stageFrame); stageOn = false; ShadeNotifs.pinned = false }
        private val land get() = resources.displayMetrics.let { it.widthPixels > it.heightPixels }
        private fun setStage(v: Float) {
            grid.setOpen(v)
            // the full tile rows were pulled open: the extra sliders fold (not while they are the reason the rows are closing)
            if (moreOpen && grid.open > 0.5f && !(stageOn && stageTo == 0f)) { closeMore(); applyLayout() }
            // landscape has no height for both the full rows and the sliders
            if (land && grid.compact) sliderCard.visibility = if (grid.open > 0.5f) View.GONE else View.VISIBLE
        }
        /** [vy] = finger speed in px per second, down is positive. */
        private fun settle(to: Float, vy: Float = 0f) {
            stopStage()
            stageTo = to
            stageValue = grid.open
            stageSpeed = (vy / maxOf(120f * d, grid.travel)).coerceIn(-12f, 12f)
            stageAt = 0L
            stageOn = true
            postOnAnimation(stageFrame)
        }
        /** A flick decides by its direction, a slow drag by where it would coast to (a third of the way is enough). */
        private fun stageTarget(from: Float, vy: Float): Float {
            if (vy > 450f * d) return 1f
            if (vy < -450f * d) return 0f
            val at = grid.open + vy * 0.15f / maxOf(120f * d, grid.travel)
            return if (from < 0.5f) (if (at > 0.35f) 1f else 0f) else (if (at < 0.65f) 0f else 1f)
        }

        /** How far the header has scrolled up with the tiles. */
        private var shift = 0f
        private var headerIn = 1f
        private var headerY = 0f

        /** Where [v] rests on screen: layout positions only, so the motion never feeds back into itself. */
        private fun restOf(v: View): IntArray {
            var x = 0
            var y = 0
            var cur: View = v
            while (cur !== this) {
                x += cur.left; y += cur.top
                cur = cur.parent as? View ?: break
            }
            getLocationOnScreen(restAt)
            restAt[0] += x; restAt[1] += y
            return restAt
        }

        private fun move(v: View) {
            val at = restOf(v)
            val cx = at[0] + v.width / 2f
            val cy = at[1] + v.height / 2f
            val p = motion.progress(cx, cy)
            v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
            v.scaleX = motion.scale(p); v.scaleY = v.scaleX
            v.translationX = motion.offsetX(cx, cy, p)
            val y = motion.offsetY(cy, p)
            if (v === header) { headerY = y; headerIn = motion.alpha(p); placeHeader() }
            else { v.translationY = y; v.alpha = motion.alpha(p) }
        }


        /** The finger moved (route): the drop follows it even while the shade height stays. */
        fun follow(x: Float) {
            fingerX = x
            if ((QsCfg.motion == 2 || QsCfg.motion == 5 || QsCfg.motion == 6) && openF > 0f && openF < 0.995f) applyMotion()
        }

        private fun applyMotion() {
            if (QsCfg.motion == 0) return
            if (QsCfg.motion > 1) {
                val p = motion.current()
                val drop = QsCfg.motion == 2
                // the drop pours the whole panel; the other two leave the sheet to fade behind the content
                sheet.fade = if (drop) 255 else (255 * smooth(openF / 0.25f)).toInt()
                // the notification rows are stock views the shader cannot reach: they come in once the panel has poured past them.
                // Never below 0.06, or the list stops being updated
                notif.alpha = if (drop) 1f else 0.06f + 0.94f * smooth((p - 0.35f) / 0.65f)
                liquid.apply(if (drop) sheet else content, QsCfg.motion, p, if (fingerX > 0f) fingerX else motion.touchX)
                // one pending frame at most
                removeCallbacks(chase)
                if (liquid.chasing) postOnAnimation(chase)
                return
            }
            sheet.fade = (255 * smooth(openF / 0.25f)).toInt()
            sheet.translationY = 0f
            content.translationY = 0f
            qs.alpha = 1f; qs.translationY = 0f
            headerIn = 1f
            move(statusRow); move(header)
            if (notif.visibility == View.VISIBLE) move(notif)
            if (qs.visibility == View.VISIBLE) {
                move(sliderCard)
                val at = restOf(grid)
                grid.originX = at[0].toFloat(); grid.originY = at[1].toFloat()
                grid.invalidate()
            }
        }

        /** Switch off (also while the shade is open): everything back where setExpansion expects it. */
        private fun restMotion() {
            liquid.clear()
            sheet.fade = 255
            headerY = 0f
            for (v in listOf<View>(statusRow, header, notif, sliderCard)) { v.translationX = 0f; v.scaleX = 1f; v.scaleY = 1f }
            sliderCard.translationY = 0f; sliderCard.alpha = 1f
        }
        private fun placeHeader() {
            val gone = if (header.height > 0) (shift / header.height).coerceIn(0f, 1f) else 0f
            header.translationY = (1f - headerIn) * 16f * d - shift + headerY
            header.alpha = headerIn * (1f - gone)
            header.visibility = if (gone >= 1f) View.INVISIBLE else View.VISIBLE
        }

        fun setExpansion(f: Float) {
            openF = f
            if (QsCfg.motion == 1) {
                if (grid.motion == null) restMotion()
                grid.motion = motion
                motion.to(f)
                applyMotion()
                return
            }
            if (QsCfg.motion > 1) {
                if (grid.motion != null) { grid.motion = null; restMotion(); grid.invalidate() }
                sheet.translationY = 0f
                content.translationY = 0f
                qs.alpha = 1f; qs.translationY = 0f
                for (v in parts) if (v !== header) { v.alpha = 1f; v.translationY = 0f }
                headerIn = 1f; headerY = 0f; placeHeader()
                motion.to(f)
                applyMotion()
                return
            }
            grid.motion = null; motion.snap(f); restMotion(); grid.invalidate()
            val h = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
            sheet.translationY = -(1f - f) * h
            content.translationY = (1f - f) * h * 0.10f
            for ((i, v) in parts.withIndex()) {
                val a = smooth((f - 0.22f - 0.09f * i) / 0.4f)
                v.alpha = a
                v.translationY = (1f - a) * 16f * d
                if (v === header) { headerIn = a; placeHeader() }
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
