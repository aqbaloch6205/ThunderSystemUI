package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/**
 * Settings.System keys written by this app and read live by SystemUI (hook/SysUiBridge).
 * Same pattern as the unlock style keys of Thunder Styles.
 */
object StatusKeys {
    const val SIGNAL_STYLE = "thunder_sb_signal_style"   // 0 Stock, 1 Bars, 2 Wedge, 3 Fan, 4 Dots
    const val WIFI_STYLE = "thunder_sb_wifi_style"       // same ids
    const val DIM_EMPTY = "thunder_sb_dim_empty"         // 0 / 1, default 1

    fun int(cr: ContentResolver, key: String, def: Int): Int =
        try { Settings.System.getInt(cr, key, def) } catch (_: Throwable) { def }
}
