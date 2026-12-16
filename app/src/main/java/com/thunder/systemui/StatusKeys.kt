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

    /** The SystemUI side (SysUiBridge.init) writes the VERSION of the code it loaded; the page compares it. */
    const val BRIDGE_VER = "thunder_sb_bridge_ver"

    /** Bump with every release of the hook / art code. Same number as versionCode in app/build.gradle.kts. */
    const val VERSION = 6

    fun int(cr: ContentResolver, key: String, def: Int): Int =
        try { Settings.System.getInt(cr, key, def) } catch (_: Throwable) { def }
}
