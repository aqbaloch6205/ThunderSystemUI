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
 *  - `"arrow", imageView, kind, visible`: the data activity arrow (kind 1 = in / down, 2 = out / up) gets our drawable (once per view).
 *  - `"win", controller`: the status bar window controller, so a changed height can be applied without a restart.
 *  - `"barh", context, px`: the status bar window height in px, with the extra height of the Layout tab added.
 *  - `"bar", view`: the status bar view (home or lock screen), whose two halves get the size / position of BarLayout.
 * Returning null (or throwing) always means "stock": the smali falls back to the ROM's own ThemeIconController.
 */
class SysUiBridge : Function<Array<Any?>, Any?> {

    override fun apply(a: Array<Any?>): Any? = try {
        when (a[0] as String) {
            "init" -> { start(a[1] as Context, a[2] as? List<*>); null }
            "signal" -> signal(a[1] as Int, a[2] as Int, a[3] as Context)
            "wifi" -> wifi(a[1] as Int, a[2] as Context)
            "data" -> data(a[1] as Int, a[2] as Context)
            "arrow" -> { arrow(a[1] as android.widget.ImageView, a[2] as Int); null }
            "battery" -> { BatteryIconView.install(a[1] as android.view.View); null }
            "bw", "bh", "bs", "bdraw", "btint" -> BatteryRender.call(a)
            "bar" -> { BarTuner.install(a[1] as android.view.View); null }
            "win" -> { BarTuner.controller = java.lang.ref.WeakReference(a[1]); null }
            "barh" -> { // window height of the status bar: the ROM's value plus the extra dp from the Layout tab
                val ctx = a[1] as Context
                (a[2] as Int) + com.thunder.systemui.BarLayout.extraPx(ctx)
            }
            "stacked" -> { StackedIconView.install(a[1] as android.view.View); null }
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private fun int(ctx: Context, key: String, def: Int): Int =
        try { Settings.System.getInt(ctx.contentResolver, key, def) } catch (_: Throwable) { def }

    private fun signal(level: Int, levels: Int, ctx: Context): Any? {
        val style = int(ctx, StatusKeys.SIGNAL_STYLE, SignalArt.THUNDER_SIGNAL)
        val stacked = int(ctx, StatusKeys.DUAL_STACK, 0) != 0 && DualSim.subs(ctx).size >= 2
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

    /** Puts [ArrowDrawable] into the arrow view; the drawable it replaces stays inside as the Stock look. Runs on every update, acts once. */
    private fun arrow(v: android.widget.ImageView, kind: Int) {
        val cur = v.drawable
        if (cur is ArrowDrawable) return
        v.setImageDrawable(ArrowDrawable(v.context, kind == 2, cur))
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
            // tell the Thunder page which version of the code this SystemUI process really runs
            try { Settings.System.putInt(app.contentResolver, StatusKeys.BRIDGE_VER, StatusKeys.VERSION) } catch (_: Throwable) {}
            val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    try { DataIconDrawable.reloadAll(); ArrowDrawable.reloadAll() } catch (_: Throwable) {}
                    for (c in callbacks) (c as? Runnable)?.let { try { it.run() } catch (_: Throwable) {} }
                }
            }
            for (k in listOf(StatusKeys.SIGNAL_STYLE, StatusKeys.WIFI_STYLE, StatusKeys.DIM_EMPTY, StatusKeys.DUAL_STACK, StatusKeys.DATA_STYLE, StatusKeys.DATA_LABEL, StatusKeys.ARROW_STYLE)) {
                app.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, o)
            }
            observer = o
        }
    }
}
