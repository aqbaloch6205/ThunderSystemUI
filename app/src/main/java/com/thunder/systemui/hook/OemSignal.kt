package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import com.thunder.systemui.DataArt
import com.thunder.systemui.NetSpeedArt
import com.thunder.systemui.OemAdj
import com.thunder.systemui.OemArt
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/** What one mobile icon (ModernStatusBarMobileView) knows for the OEM look: type name and the two activity arrows. */
internal class OemState {
    var label: String? = null // the ROM's name for it (5G, LTE, H+ ...), null = no data type
    var romDown = false   // what the ROM says (kind 1 / 2 of the "arrow" op)
    var romUp = false
    var netDown = false   // what the mobile byte counters say (Oem.poll), for ROMs that never report activity
    var netUp = false
    /** What is drawn: the ROM's [label], or (data off / the SIM that does not carry data) the kept or telephony type. Set by [Oem.refresh]. */
    var shown: String? = null
    /** No arrows at all (not even faded): mobile data is off, or this is not the data SIM. The column then only holds the badge. */
    var noArrows = false
    /** This icon is the data SIM's (always true with one SIM). */
    var isData = true
    var seen = false // an icon drew it once: its type was worked out (lock screen / shade icons never get the ROM's type call)
    val down get() = !noArrows && (romDown || netDown)
    val up get() = !noArrows && (romUp || netUp)
    val signals: MutableSet<OemSignalDrawable> = Collections.newSetFromMap(WeakHashMap<OemSignalDrawable, Boolean>())

    fun changed(relayout: Boolean = false) {
        for (s in signals.toList()) {
            s.invalidateSelf()
            if (relayout) (s.callback as? View)?.requestLayout()
        }
    }
}

internal object Oem {
    private val states = WeakHashMap<View, OemState>()

    /** The mobile icon the hook is working on right now (set by the "type" op just before the badge drawable is made). */
    @JvmStatic var current: WeakReference<View>? = null

    /** The small type on the signal icon is the only look now (the old on / off switch is gone, a saved 0 is ignored). */
    @Suppress("UNUSED_PARAMETER")
    fun enabled(ctx: Context): Boolean = true

    /** Mobile data switched off by the person (not airplane mode): the type stays, the arrows are not drawn. */
    @android.annotation.SuppressLint("MissingPermission") // SystemUI holds READ_PHONE_STATE
    fun dataOff(ctx: Context): Boolean {
        val cr = ctx.contentResolver
        try {
            if (android.provider.Settings.Global.getInt(cr, "airplane_mode_on", 0) != 0) return false
            // the real switch (the Settings key is "mobile_data<subId>" on dual SIM phones, so it cannot be read alone)
            ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.let { return !it.isDataEnabled }
        } catch (_: Throwable) {}
        return try { android.provider.Settings.Global.getInt(cr, "mobile_data", 1) == 0 } catch (_: Throwable) { false }
    }

    /** True for the icon of the SIM that carries mobile data (the only one that shows a type). */
    fun isDataSim(ctx: Context, v: View): Boolean {
        val subs = DualSim.subs(ctx)
        if (subs.size < 2) return true
        val id = DualSim.subIdOfView(v) ?: return false
        val data = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        return id == (if (data in subs) data else subs[0])
    }

    // last type per SIM, kept in Settings.System so it survives a SystemUI restart (data off at boot still shows the type)
    private val lastTypes = java.util.HashMap<Int, String>()

    fun rememberType(ctx: Context, sub: Int, label: String) {
        if (lastTypes[sub] == label) return
        lastTypes[sub] = label
        try { android.provider.Settings.System.putString(ctx.contentResolver, StatusKeys.LAST_TYPE + sub, label) } catch (_: Throwable) {}
    }

    /** 5G -> 5, 4G / LTE -> 4, 3G / H -> 3, E / G / 1X -> 2: same generation = the ROM's more exact name (4G+, 5G+) is kept. */
    private fun gen(l: String?): Int = when {
        l == null -> 0
        l.startsWith("5") -> 5
        l.startsWith("4") || l.startsWith("LTE") -> 4
        l.startsWith("3") || l.startsWith("H") -> 3
        else -> 2
    }

    /** What telephony says about one SIM right now: registered for normal service (not emergency calls only) and the radio technology. */
    private class Radio(val inService: Boolean, val rat: Int)

    @android.annotation.SuppressLint("MissingPermission") // SystemUI holds READ_PHONE_STATE
    private fun radio(ctx: Context, sub: Int): Radio? = try {
        val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.createForSubscriptionId(sub)
        if (tm == null) null else {
            var rat = tm.dataNetworkType
            if (rat == android.telephony.TelephonyManager.NETWORK_TYPE_UNKNOWN) rat = tm.voiceNetworkType
            // IN_SERVICE only: emergency calls only / no service / radio off show no type (like OEM ROMs)
            Radio(tm.serviceState?.state == android.telephony.ServiceState.STATE_IN_SERVICE, rat)
        }
    } catch (_: Throwable) { null }

    /** The ROM style name of a radio technology, null = unknown / Wi-Fi calling. */
    private fun ratName(rat: Int): String? = when (rat) {
        20 -> "5G"
        19 -> "4G+"
        13 -> "4G"
        15 -> "H+"
        8, 9, 10 -> "H"
        3, 5, 6, 12, 14, 17 -> "3G"
        1 -> "G"
        2 -> "E"
        4, 7, 11 -> "1X"
        else -> null
    }

    /**
     * Type for an icon the ROM gives none (mobile data off, or the SIM that does not carry data): what telephony says NOW
     * (so 2G only shows 2G, and a SIM with emergency calls only / no service shows nothing); the name the ROM used before
     * ([keep], or the one saved for this SIM) only when it is the same generation, because it is more exact (4G+).
     */
    fun offType(ctx: Context, sub: Int, keep: String?): String? {
        val saved = try { android.provider.Settings.System.getString(ctx.contentResolver, StatusKeys.LAST_TYPE + sub) } catch (_: Throwable) { null }
        val old = keep ?: lastTypes[sub] ?: saved?.takeIf { it.isNotEmpty() }
        val r = radio(ctx, sub) ?: return old // telephony cannot be asked: keep what was shown
        if (!r.inService) return null
        val live = ratName(r.rat) ?: return null // unknown right now (searching, switching): no type, live like OEMs
        return if (old != null && gen(old) == gen(live)) old else live
    }

    /**
     * Works out what the icon of [g] draws: the ROM's type, or (the ROM gives none) the type of a SIM with mobile data off, or of
     * the SIM that does not carry data (non stacked: every SIM shows its own type). Arrows only on the data SIM with data on.
     * The ROM's type is checked against telephony too: no type while the SIM has no normal service (emergency calls only), and
     * 3G / 2G from the radio beats a stale 4G / 5G name (2G only mode). Called when the ROM reports the type and once a second
     * by [poll], so a SystemUI restart or a late telephony state is caught too.
     */
    fun refresh(ctx: Context, g: View, st: OemState) {
        if (appCtx == null) appCtx = ctx.applicationContext ?: ctx
        val subs = DualSim.subs(ctx)
        LiveNet.ensure(ctx, subs) { main.post { refreshAll() } }
        val viewSub = DualSim.subIdOfView(g)
        val multi = subs.size >= 2
        // dual SIM and this icon's SIM is unknown: never borrow the data SIM's type (it showed 4G+ on a 3G SIM), use the ROM's own
        val sub = viewSub ?: android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        val dataSim = isDataSim(ctx, g)
        val off = dataOff(ctx) && dataSim
        var noArrows = off || (multi && !dataSim)
        // live from telephony (the same for home, lock screen and shade); the ROM's own state only when telephony cannot be listened to
        val live = if (viewSub == null && multi) null else LiveNet.of(sub)
        var shown = if (live != null) live.label else st.label
        if (live == null && shown == null && noArrows) shown = offType(ctx, sub, st.shown)
        if (shown == null) noArrows = false
        val old = st.shown
        val width = (old != null) != (shown != null) || st.noArrows != noArrows
        st.shown = shown
        st.noArrows = noArrows
        st.isData = dataSim
        if (width) st.changed(true) else if (old != shown) st.changed()
    }

    /** Every icon again (a SIM's network changed). */
    fun refreshAll() {
        val c = appCtx ?: return
        for (e in states.entries.toList()) { val g = e.key ?: continue; try { refresh(c, g, e.value) } catch (_: Throwable) {} }
    }

    /** The ModernStatusBarMobileView above [v] (or [v] itself), null when [v] is not inside one. */
    fun group(v: View?): View? {
        var p: View? = v
        var i = 0
        while (p != null && i < 8) {
            if (p.javaClass.name.endsWith("ModernStatusBarMobileView")) return p
            p = p.parent as? View
            i++
        }
        return null
    }

    fun state(group: View): OemState = states.getOrPut(group) { OemState() }

    // ---- data activity from the mobile byte counters --------------------------------------------------------------
    // The arrows used to light only when the ROM reported activity, and some ROMs never do: they stayed grey. Now the
    // counters are read once a second and the arrow of the data SIM lights when bytes moved (ROM OR counters).
    private val main = Handler(Looper.getMainLooper())
    private var polling = false
    private var lastRx = -1L
    private var lastTx = -1L

    // network speed (all interfaces), shared by every signal icon that draws it
    @Volatile var speedDown = 0L
    @Volatile var speedUp = 0L
    private var lastTRx = -1L
    private var lastTTx = -1L
    private var lastTAt = 0L

    /**
     * Every icon that shows the network type (the data SIM's) draws the speed: the home bar, the lock screen bar and the
     * shade have each their own icons, so there is no single owner. Stacked or not, the data SIM's icon is the one.
     */
    fun speedOwner(st: OemState): Boolean = st.shown != null && st.isData

    private val poll = object : Runnable {
        override fun run() {
            val list = states.values.toList()
            if (list.isEmpty()) { // nothing draws: stop, the next draw starts it again
                polling = false
                lastRx = -1L; lastTx = -1L; lastTRx = -1L; lastTTx = -1L
                return
            }
            // what each icon draws (type kept / telephony type, arrows or not): also catches a SystemUI restart and late telephony state
            refreshAll()
            // speed
            val now = SystemClock.elapsedRealtime()
            val trx = TrafficStats.getTotalRxBytes()
            val ttx = TrafficStats.getTotalTxBytes()
            var sd = 0L
            var su = 0L
            if (trx >= 0 && ttx >= 0 && lastTRx >= 0 && now > lastTAt) {
                val dt = (now - lastTAt).coerceAtLeast(1)
                sd = (trx - lastTRx).coerceAtLeast(0) * 1000L / dt
                su = (ttx - lastTTx).coerceAtLeast(0) * 1000L / dt
            }
            lastTRx = trx; lastTTx = ttx; lastTAt = now
            val idleFlip = (speedDown + speedUp == 0L) != (sd + su == 0L)
            val moved = sd != speedDown || su != speedUp
            speedDown = sd; speedUp = su
            // arrows from the mobile counters
            val rx = TrafficStats.getMobileRxBytes()
            val tx = TrafficStats.getMobileTxBytes()
            if (rx < 0 || tx < 0) {
                for (st in list) if (st.netDown || st.netUp) { st.netDown = false; st.netUp = false; st.changed() }
            } else {
                val dn = lastRx >= 0 && rx > lastRx
                val upl = lastTx >= 0 && tx > lastTx
                lastRx = rx
                lastTx = tx
                for (st in list) {
                    val d = dn && st.shown != null && st.isData // only the data SIM that shows a type
                    val u = upl && st.shown != null && st.isData
                    if (d != st.netDown || u != st.netUp) { st.netDown = d; st.netUp = u; st.changed() }
                }
            }
            // Wi-Fi / mobile data gone or back: the speed column appears / disappears (width changes)
            val on = checkOnline()
            val onlineFlip = on != online
            online = on
            // a new speed number (and a changed width when "hide when idle" flips) reaches the icon that draws it
            if (moved || idleFlip || onlineFlip) for (st in list) if (speedOwner(st)) st.changed(relayout = idleFlip || onlineFlip) // all bars
            main.postDelayed(this, 1000)
        }
    }

    /** Some network (Wi-Fi or mobile data) is connected: without one the speed is not shown and takes no room. */
    @Volatile var online = true
    private var appCtx: Context? = null

    private fun checkOnline(): Boolean {
        val c = appCtx ?: return true
        return try {
            val cm = c.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))
        } catch (_: Throwable) { true }
    }

    /** Called whenever an OEM signal draws: makes sure the counters are watched. */
    fun trackTraffic(ctx: Context) {
        if (polling) return
        polling = true
        appCtx = ctx.applicationContext ?: ctx
        online = checkOnline()
        main.postDelayed(poll, 1000)
    }

    private val tightened = WeakHashMap<View, IntArray>()

    /** The ROM's own type / arrow view draws nothing while the OEM look is on: make it 1x1 px without margins or padding, no room wasted. */
    fun tighten(v: View?) {
        if (v == null || tightened.containsKey(v)) return
        val lp = v.layoutParams ?: return
        val m = lp as? android.view.ViewGroup.MarginLayoutParams
        tightened[v] = intArrayOf(lp.width, lp.height, m?.marginStart ?: 0, m?.marginEnd ?: 0, v.paddingStart, v.paddingEnd)
        v.post {
            lp.width = 1
            lp.height = 1
            m?.let { it.marginStart = 0; it.marginEnd = 0 }
            v.layoutParams = lp
            v.setPaddingRelative(0, v.paddingTop, 0, v.paddingBottom)
        }
    }

    /** OEM look switched off: the ROM's view gets its size back. */
    fun untighten(v: View?) {
        val o = tightened.remove(v ?: return) ?: return
        v.post {
            v.layoutParams?.let {
                it.width = o[0]
                it.height = o[1]
                (it as? android.view.ViewGroup.MarginLayoutParams)?.let { m -> m.marginStart = o[2]; m.marginEnd = o[3] }
                v.layoutParams = it
            }
            v.setPaddingRelative(o[4], v.paddingTop, o[5], v.paddingBottom)
        }
    }

    /** All the ROM's type / arrow ImageViews inside a mobile icon (they hold our hidden drawables). */
    fun tightenViews(group: View?) {
        val g = group as? android.view.ViewGroup ?: return
        for (i in 0 until g.childCount) {
            val c = g.getChildAt(i)
            if (c is android.widget.ImageView && (c.drawable is DataIconDrawable || c.drawable is ArrowDrawable)) tighten(c)
            else if (c is android.view.ViewGroup) tightenViews(c)
        }
    }

    /** Groups collapsed by [collapse] with their original width / margins, so they can come back when stacking is switched off. */
    private val collapsed = WeakHashMap<View, IntArray>()

    /** The second SIM's whole icon while stacked: it draws nothing, so take no room at all (no margins, no leftover views). */
    fun collapse(group: View?) {
        if (group == null || collapsed.containsKey(group)) return
        val lp = group.layoutParams ?: return
        val m = lp as? android.view.ViewGroup.MarginLayoutParams
        collapsed[group] = intArrayOf(lp.width, m?.marginStart ?: 0, m?.marginEnd ?: 0, group.visibility)
        group.post {
            lp.width = 0
            m?.let { it.marginStart = 0; it.marginEnd = 0 }
            group.layoutParams = lp
            (group as? android.view.ViewGroup)?.clipChildren = true
            group.visibility = View.GONE // a visible 0 px icon still gets spacing from the icon container
        }
    }

    private fun relayout(v: View) {
        v.requestLayout()
        (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) relayout(g.getChildAt(i)) }
    }

    /** Stacking is off (or one SIM): every collapsed icon gets its room back. */
    fun restoreAll(ctx: Context) {
        if (collapsed.isEmpty()) return
        val stacking = StatusKeys.int(ctx.contentResolver, StatusKeys.DUAL_STACK, 1) != 0 && DualSim.subs(ctx).size >= 2
        if (stacking) return
        for ((g, o) in collapsed.entries.toList()) {
            g.post {
                g.layoutParams?.let {
                    it.width = o[0]
                    (it as? android.view.ViewGroup.MarginLayoutParams)?.let { m -> m.marginStart = o[1]; m.marginEnd = o[2] }
                    g.layoutParams = it
                }
                if (o.size > 3) g.visibility = o[3]
                relayout(g)
            }
        }
        collapsed.clear()
    }

    /** The type / arrow tweak changed: every OEM signal redraws. */
    fun reloadAll() {
        for (st in states.values.toList()) st.changed()
    }

    /** The mobile icon itself (non stacked): the ROM's margins / padding around the signal view are dropped, a small gap of [gapDp] stays between icons. */
    fun tightGroup(group: View?, signalView: View?, gapDp: Float) {
        if (group == null || group.getTag(GROUP_TAG) != null) return
        group.setTag(GROUP_TAG, true)
        val gap = (gapDp * group.resources.displayMetrics.density).toInt()
        group.post {
            (group.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
                it.marginStart = gap
                it.marginEnd = 0
                group.layoutParams = it
            }
            group.setPaddingRelative(0, group.paddingTop, 0, group.paddingBottom)
            signalView?.let { s ->
                (s.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { m -> m.marginStart = 0; m.marginEnd = 0; s.layoutParams = m }
                s.setPaddingRelative(0, s.paddingTop, 0, s.paddingBottom)
            }
        }
    }

    private const val GROUP_TAG = 0x7f0b7003
}

/**
 * Signal icon with the network type and the activity arrows on its left ([OemArt]), bars on the right ([SignalArt]).
 * It finds its state through the ImageView it sits in; the ROM's own type / arrow views draw nothing meanwhile.
 */
internal class OemSignalDrawable(
    private val ctx: Context,
    private val style: Int,
    private val dimEmpty: Boolean,
    private val level: Int,
    private val stack: Context? = null // set = dual SIM stacking is on: the data SIM's icon draws both SIMs
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private val speedOn = StatusKeys.int(ctx.contentResolver, StatusKeys.SPEED, 1) != 0
    private val hideIdle = StatusKeys.int(ctx.contentResolver, StatusKeys.SPEED_IDLE, 0) != 0
    private var relaid = false
    private val mode = StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_LABEL, DataArt.LABEL_ROM)
    private var tint: ColorStateList? = null
    private var alphaValue = 255

    /** Width of the speed column on the left of this icon (px, gap included), 0 = this icon does not draw the speed now. */
    private fun speedPx(): Float {
        if (!speedOn || !Oem.online) return 0f
        val st = (callback as? View)?.let { Oem.group(it) }?.let { Oem.state(it) } ?: return 0f
        if (!Oem.speedOwner(st)) return 0f
        if (hideIdle && Oem.speedDown + Oem.speedUp == 0L) return 0f
        return (NetSpeedArt.width(density, speedPaint) + SPEED_GAP * density)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val role = stack?.let { DualSim.role(this, it) } ?: DualSim.SINGLE
        if (role == DualSim.SECONDARY) { Oem.collapse((callback as? View)?.let { Oem.group(it) }); return }
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        val st = (callback as? View)?.let { Oem.group(it) }?.let { Oem.state(it) }
        st?.signals?.add(this)
        if (st != null && !st.seen) {
            st.seen = true
            val gv = (callback as? View)?.let { Oem.group(it) }
            if (gv != null) gv.post { Oem.refresh(ctx, gv, st) }
        }
        Oem.trackTraffic(ctx)
        if (role != DualSim.PRIMARY) Oem.tightGroup((callback as? View)?.let { Oem.group(it) }, callback as? View, 1.7f)
        val speedPx = speedPx()
        if (!relaid && b.width() + 1 < intrinsicWidth) { // the column was not known when the ROM measured this icon
            relaid = true
            (callback as? View)?.let { v -> v.post { v.requestLayout() } }
        }
        val total = b.width().toFloat() - speedPx
        val h = b.height().toFloat()
        val shownLabel = st?.shown?.let { DataArt.relabel(it, mode) }
        val dStyle = StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_STYLE, DataArt.THUNDER) // read live: a style change needs no restart
        val adj = OemAdj.load(ctx.contentResolver)
        // no arrows (data off / not the data SIM): the column only holds the badge, no empty room beside it
        val colW = when {
            shownLabel == null -> 0f
            st?.noArrows == true -> OemArt.slimCol(shownLabel, dStyle, role == DualSim.PRIMARY, adj, density, paint) * density
            else -> total * OemArt.COL_W / (OemArt.COL_W + OemArt.BAR_W)
        }
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        if (speedPx > 0f) {
            NetSpeedArt.draw(canvas, Oem.speedDown, Oem.speedUp, speedPx - SPEED_GAP * density, h, density, color, speedPaint)
            canvas.translate(speedPx, 0f)
        }
        OemArt.draw(canvas, shownLabel, st?.down == true, st?.up == true, colW, h, color, paint, role == DualSim.PRIMARY, adj, dStyle,
            st?.noArrows != true, density)
        val barH = (h * SignalArt.BOX_H / OemArt.BOX_H).coerceAtMost(h)
        canvas.translate(colW, (h - barH) / 2f)
        if (role == DualSim.PRIMARY) {
            val (one, two) = DualSim.levels(stack!!)
            SignalArt.drawStacked(canvas, style, one, two, total - colW, barH, color, dimEmpty, paint)
        } else {
            SignalArt.draw(canvas, style, true, level, total - colW, barH, color, dimEmpty, paint)
        }
        canvas.restore()
    }

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        invalidateSelf()
    }

    override fun setTintMode(tintMode: PorterDuff.Mode?) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun isStateful(): Boolean = true
    override fun onStateChange(stateSet: IntArray): Boolean = tint != null
    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int {
        if (stack != null && DualSim.role(this, stack) == DualSim.SECONDARY) return 1
        // no data type on this SIM (or on Wi-Fi): no empty column, the bars only
        val st = (callback as? View)?.let { Oem.group(it) }?.let { Oem.state(it) }
        val shownLabel = st?.shown?.let { DataArt.relabel(it, mode) }
        val col = when {
            shownLabel == null -> 0f
            st?.noArrows == true -> OemArt.slimCol(shownLabel, StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_STYLE, DataArt.THUNDER),
                stack != null && DualSim.role(this, stack) == DualSim.PRIMARY, OemAdj.load(ctx.contentResolver), density, paint)
            else -> OemArt.COL_W
        }
        return Math.ceil((col + OemArt.BAR_W) * density.toDouble() + speedPx()).toInt()
    }
    override fun getIntrinsicHeight(): Int = Math.ceil((OemArt.BOX_H * density).toDouble()).toInt()

    private companion object {
        const val SPEED_GAP = 0f // dp added between the speed and the network column; the type text already sits ~5 dp inside its column = the stock gap
    }
}
