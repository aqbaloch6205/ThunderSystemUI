package com.thunder.systemui.hook

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys
import java.util.function.Function

/**
 * The one entry point SystemUI calls (smali `ThunderHooks`, through createPackageContext). The call is
 * `apply(arrayOf(op, ...))`:
 *  - `"init", context, refreshCallbacks`: starts watching the settings; on a change every Runnable of
 *    ThemeIconController.refreshCallbacks is run, so the icons redraw at once.
 *  - `"signal", level, numberOfLevels, context`: a cellular icon drawable, or null = leave it stock.
 *  - `"wifi", drawableRes, context`: a Wi-Fi icon drawable, or null = leave it stock.
 *  - `"data", drawableRes, context`: the network type badge (5G, LTE ...) drawable, or null = not a badge, leave it stock.
 *  - `"type", mobileIconView, resId`: the network type icon the ROM shows now (resId, -1 = none); the OEM look draws it on the signal.
 *  - `"arrow", imageView, kind, visible`: the data activity arrow (kind 1 = in / down, 2 = out / up) turned on / off by the ROM.
 *  - `"ims", icon, imageView`: the ROM has just bound the IMS call icon (VoLTE / VoNR / VoWiFi) into [imageView]; it is wrapped into [ImsIconDrawable]
 *    (v66: and hidden while our style sits in the ROM's old VoLTE icon, see [ImsHub]).
 *  - `"win", controller`: the status bar window controller, so a changed height can be applied without a restart.
 *  - `"barh", context, px`: the status bar window height in px, with the extra height of the Layout tab added.
 *  - `"bar", view`: the status bar view (home or lock screen), whose two halves get the size / position of BarLayout.
 *  - `"skinRoute", windowView, motionEvent`: v75h, from `NotificationShadeWindowView.dispatchTouchEvent`: Int -1 = stock dispatch, 0 / 1 = the skin gesture was dispatched straight to the panel. See [ThunderSkin.route].
 *  - `"skinUpdate", panelView, expandedHeightPx (Float), barState (Int), maxPanelDistancePx (Int), mode (Int, v75c: -1 touch, 0 notifications, 1 quick settings), downX (Float)`: the stock shade moved; returns Boolean true = the Thunder skin is on
 *    (stock children not drawn). See [ThunderSkin]. (The old shade ops shadeTouch / shadeArm / shadeOpen / shadeClose are gone.)
 * Returning null (or throwing) always means "stock": the smali falls back to the ROM's own ThemeIconController.
 */
class SysUiBridge : Function<Array<Any?>, Any?> {

    override fun apply(a: Array<Any?>): Any? = try {
        when (a[0] as String) {
            "init" -> {
                start(a[1] as Context, a[2] as? List<*>)
                null
            }
            "signal" -> signal(a[1] as Int, a[2] as Int, a[3] as Context)
            "wifi" -> wifi(a[1] as Int, a[2] as Context)
            "data" -> data(a[1] as Int, a[2] as Context)
            "type" -> { type(a[1] as android.view.View, a[2] as Int); null }
            "arrow" -> { arrow(a[1] as android.widget.ImageView, a[2] as Int, a[3] as Boolean); null }
            "ims" -> { ims(a[1], a[2] as android.widget.ImageView); null }
            "battery" -> { BatteryIconView.install(a[1] as android.view.View); null }
            "bw", "bh", "bs", "bdraw", "btint" -> BatteryRender.call(a)
            "bar" -> { BarTuner.install(a[1] as android.view.View); null }
            "win" -> { BarTuner.controller = java.lang.ref.WeakReference(a[1]); null }
            "barh" -> { // window height of the status bar: the ROM's value plus the extra dp from the Layout tab
                val ctx = a[1] as Context
                (a[2] as Int) + com.thunder.systemui.BarLayout.extraPx(ctx)
            }
            "pin" -> { PinGlass.install(a[1] as android.view.View); null }
            "skinUpdate" -> {
                Thunderland.shade((a[2] as Float) > 1f)
                ThunderSkin.update(a[1] as android.view.View, a[2] as Float, a[3] as Int, (a.getOrNull(4) as? Int) ?: 0, (a.getOrNull(5) as? Int) ?: -1, (a.getOrNull(6) as? Float) ?: 0f)
            }
            "volume" -> VolumePanel.show(a[1], a[2] as Int)
            "power" -> PowerMenu.toggle(a[1]!!)
            "shutdownUi" -> PowerMenu.shutdownUi(a[1] as Boolean, a[2] as? String)
            "skinDrag" -> ThunderSkin.drag(a[1] as Float, (a.getOrNull(2) as? Int) ?: 1)
            "skinQs" -> ThunderSkin.qs(a[1] as Float, a[2] as Int, a[3] as Boolean)
            "skinState" -> ThunderSkin.state(a[1] as Int)
            "skinRoute" -> ThunderSkin.route(a[1] as android.view.View, a[2] as android.view.MotionEvent)
            "notifBg" -> NotifPaint.draw(a[1] as android.view.View, a[2] as android.graphics.Canvas)
            "notifBlur" -> NotifPaint.blur(a[1] as android.view.View, a[2] as Boolean)
            "notifStack" -> NotifPaint.stackExtra(a[1] as android.view.View)
            "stacked" -> { StackedIconView.install(a[1] as android.view.View); null }
            else -> null
        }
    } catch (t: Throwable) {
        if ((a.firstOrNull() as? String)?.startsWith("skin") == true) android.util.Log.e("ThunderSkin", "bridge op failed: ${a[0]}", t)
        null
    }

    private fun int(ctx: Context, key: String, def: Int): Int =
        try { Settings.System.getInt(ctx.contentResolver, key, def) } catch (_: Throwable) { def }

    private fun signal(level: Int, levels: Int, ctx: Context): Any? {
        val style = int(ctx, StatusKeys.SIGNAL_STYLE, SignalArt.THUNDER_SIGNAL)
        val stacked = int(ctx, StatusKeys.DUAL_STACK, 1) != 0 && DualSim.subs(ctx).size >= 2
        val oem = Oem.enabled(ctx)
        // the OEM look is our own drawing (type + arrows + bars), whatever the style
        if (oem) return OemSignalDrawable(ctx, style.coerceIn(0, SignalArt.count(true) - 1), int(ctx, StatusKeys.DIM_EMPTY, 1) != 0,
            Math.round(level.coerceIn(0, (levels - 1).coerceAtLeast(1)) * SignalArt.LEVELS / (levels - 1).coerceAtLeast(1).toFloat()),
            if (stacked) ctx else null).also { if (stacked) DualSim.track(it) }
        // Stock keeps the ROM's icon, except while stacking (that is our own drawing)
        if (!stacked && (style <= 0 || style >= SignalArt.count(true))) return null
        val max = (levels - 1).coerceAtLeast(1)
        val ours = Math.round(level.coerceIn(0, max) * SignalArt.LEVELS / max.toFloat())
        val d = ctx.resources.displayMetrics.density
        return ThunderIconDrawable(true, (SignalArt.BOX_W * d).toInt(), (SignalArt.BOX_H * d).toInt(), style, int(ctx, StatusKeys.DIM_EMPTY, 1) != 0, ours,
            if (stacked) ctx else null).also { if (stacked) DualSim.track(it) }
    }

    private fun data(res: Int, ctx: Context): Any? {
        val name = try { ctx.resources.getResourceEntryName(res) } catch (_: Throwable) { return null }
        val label = com.thunder.systemui.DataArt.label(name) ?: return null
        // always ours (it draws the stock vector itself when Stock is picked), so a style change needs no restart
        return DataIconDrawable(ctx, res, label)
    }

    /** Remembers the type name for the OEM look and keeps [Oem.current] for the badge drawable that is made next. */
    private fun type(v: android.view.View, res: Int) {
        val g = Oem.group(v)
        Oem.current = g?.let { java.lang.ref.WeakReference(it) }
        if (g == null) return
        val label = if (res == -1) null else try { com.thunder.systemui.DataArt.label(v.context.resources.getResourceEntryName(res)) } catch (_: Throwable) { null }
        val st = Oem.state(g)
        val ctx = v.context
        val sub = DualSim.subIdOfView(v) ?: android.telephony.SubscriptionManager.getDefaultDataSubscriptionId()
        if (label != null && (DualSim.subIdOfView(v) != null || DualSim.subs(ctx).size < 2)) Oem.rememberType(ctx, sub, label)
        st.label = label
        try { ImsHub.attach(g) } catch (_: Throwable) {} // the ROM's old VoLTE icon in this group (one call icon per SIM)
        // what is really drawn (the ROM's type, or the kept / telephony type with no arrows) is worked out in one place
        Oem.refresh(ctx, g, st)
        if (Oem.enabled(v.context)) g.post { Oem.tightenViews(g) }
    }

    /** Remembers which arrow is lit for the OEM look, and puts [ArrowDrawable] into the view (acts once per view). */
    private fun arrow(v: android.widget.ImageView, kind: Int, visible: Boolean) {
        val g = Oem.group(v)
        if (g != null) {
            val st = Oem.state(g)
            if (kind == 1) st.romDown = visible else st.romUp = visible
            st.changed()
        }
        if (g != null && Oem.enabled(v.context)) Oem.tighten(v)
        val cur = v.drawable
        if (cur is ArrowDrawable) return
        v.setImageDrawable(ArrowDrawable(v.context, cur, g != null))
    }

    /** The ROM bound an IMS icon (Icon.Resource) into [v]: the drawable it put there is kept as the Stock look, ours draws the style. */
    private fun ims(icon: Any?, v: android.widget.ImageView) {
        if (icon == null) return
        var res: Int? = null
        try { res = icon.javaClass.getMethod("getRes").invoke(icon) as? Int } catch (_: Throwable) {}
        if (res == null) return
        val info = com.thunder.systemui.ImsArt.classify(res) ?: return
        val cur = v.drawable ?: return
        if (cur is ImsIconDrawable && cur.res == res) { cur.reload(); cur.applyHost(); return }
        val d = ImsIconDrawable(v.context, res, info.first, info.second, cur.mutate())
        v.setImageDrawable(d)
        d.applyHost()
        try { ImsHub.attachAll(v) } catch (_: Throwable) {} // finds the ROM's old VoLTE icon of every SIM, the pipeline icon hides itself when it is there
    }

    private fun wifi(res: Int, ctx: Context): Any? {
        val style = int(ctx, StatusKeys.WIFI_STYLE, SignalArt.THUNDER_WIFI)
        if (style <= 0 || style >= SignalArt.count(false)) return null
        val name = try { ctx.resources.getResourceEntryName(res) } catch (_: Throwable) { return null }
        // keep the stock look for "no internet", "unavailable" and other special icons
        if (name.contains("no_internet") || name.contains("unavailable") || name.contains("warning") || name.contains("disabled")) return null
        // ic_wifi_signal_3, ic_wifi_3_bar ...: the last digit is the level; "full" = 4
        val digit = Regex("(\\d)(?!.*\\d)").find(name)?.value?.toInt()?.takeIf { it in 0..4 }
            ?: (if (name.contains("full")) 4 else return null)
        val d = ctx.resources.displayMetrics.density
        return ThunderIconDrawable(false, (SignalArt.BOX_W * d).toInt(), (SignalArt.BOX_H * d).toInt(), style, int(ctx, StatusKeys.DIM_EMPTY, 1) != 0, digit)
    }

    companion object {
        @Volatile private var observer: ContentObserver? = null

        @Synchronized
        private fun start(ctx: Context, callbacks: List<*>?) {
            if (observer != null || callbacks == null) return
            val app = ctx.applicationContext ?: ctx
            ChargeAnim.install(app)
            try { Thunderland.install(app) } catch (t: Throwable) { android.util.Log.e("Thunderland", "install", t) }
            // tell the Thunder page which version of the code this SystemUI process really runs
            try { Settings.System.putInt(app.contentResolver, StatusKeys.BRIDGE_VER, StatusKeys.VERSION) } catch (_: Throwable) {}
            val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    try { ImsHub.reloadAll() } catch (_: Throwable) {}
                    try { DataIconDrawable.reloadAll(); ArrowDrawable.reloadAll(); Oem.restoreAll(app); Oem.reloadAll() } catch (_: Throwable) {}
                    for (c in callbacks) (c as? Runnable)?.let { try { it.run() } catch (_: Throwable) {} }
                }
            }
            for (k in listOf(StatusKeys.SIGNAL_STYLE, StatusKeys.WIFI_STYLE, StatusKeys.DIM_EMPTY, StatusKeys.DUAL_STACK, StatusKeys.DATA_STYLE, StatusKeys.DATA_LABEL, StatusKeys.IMS_STYLE, StatusKeys.IMS_ONE, StatusKeys.SMALL_TYPE, StatusKeys.OEM_ADJ, StatusKeys.SPEED, StatusKeys.SPEED_IDLE)) {
                app.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, o)
            }
            observer = o
        }
    }
}
