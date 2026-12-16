package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/**
 * Settings.System keys written by this app and read live by SystemUI (hook/SysUiBridge).
 * Same pattern as the unlock style keys of Thunder Styles.
 */
object StatusKeys {
    const val SIGNAL_STYLE = "thunder_sb_signal_style"   // 0 Stock, 1 iOS, 2 One UI, 3 HyperOS, 4 Dots, 5 Nothing
    const val WIFI_STYLE = "thunder_sb_wifi_style"       // 0 Stock, 1 iOS, 2 Pixel, 3 One UI, 4 HyperOS, 5 Nothing
    const val DIM_EMPTY = "thunder_sb_dim_empty"         // 0 / 1, default 1

    fun int(cr: ContentResolver, key: String, def: Int): Int =
        try { Settings.System.getInt(cr, key, def) } catch (_: Throwable) { def }
}
