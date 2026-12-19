package com.thunder.systemui.hook

import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import com.thunder.systemui.StatusKeys
import java.util.WeakHashMap

/**
 * The ROM has its own speed view (`NetworkTraffic`, tuner key `network_traffic_enabled`). While ours is on, which is drawn
 * on the signal icon ([OemSignalDrawable], so it needs the OEM look), the ROM's one is kept GONE; ours off, it comes back.
 */
internal object StockSpeed {
    private val hidden = WeakHashMap<View, Boolean>()

    private fun find(v: View): View? {
        if (v.javaClass.simpleName.startsWith("NetworkTraffic")) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    fun sync(root: View) {
        val cr = root.context.contentResolver
        val on = try {
            Settings.System.getInt(cr, StatusKeys.SPEED, 0) != 0 && Settings.System.getInt(cr, StatusKeys.SMALL_TYPE, 1) != 0
        } catch (_: Throwable) { false }
        val v = find(root) ?: return
        if (on) {
            hidden[v] = true
            if (v.visibility != View.GONE) v.visibility = View.GONE
        } else if (hidden.remove(v) != null) {
            val enabled = try { Settings.System.getInt(cr, "network_traffic_enabled", 0) } catch (_: Throwable) { 0 }
            if (enabled != 0) v.visibility = View.VISIBLE // the ROM fixes the rest (auto hide) on its next update
        }
    }
}
