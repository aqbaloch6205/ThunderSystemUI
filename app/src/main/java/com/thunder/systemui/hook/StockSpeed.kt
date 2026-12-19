package com.thunder.systemui.hook

import android.view.View
import android.view.ViewGroup

/**
 * The ROM's own speed view (`com.android.systemui.statusbar.NetworkTraffic`, inside a `CustomStatusBarItemHolder`) is not
 * used any more: the speed is drawn on the signal icon ([OemSignalDrawable]). So it is kept GONE, always, on the home and
 * the lock screen bar (the view stays in the layout, so the ROM code that holds it keeps working, it just never shows).
 * [BarTuner.apply] calls this at inflate and on every layout of the bar, so a ROM that makes it visible again is undone at once.
 */
internal object StockSpeed {
    private fun find(v: View): View? {
        if (v.javaClass.simpleName.startsWith("NetworkTraffic")) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    fun sync(root: View) {
        val v = find(root) ?: return
        val holder = (v.parent as? View)?.takeIf { it.javaClass.simpleName == "CustomStatusBarItemHolder" }
        if (v.visibility != View.GONE) v.visibility = View.GONE
        if (holder != null && holder.visibility != View.GONE) holder.visibility = View.GONE
    }
}
