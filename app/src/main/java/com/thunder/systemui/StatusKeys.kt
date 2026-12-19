package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/**
 * Settings.System keys written by this app and read live by SystemUI (hook/SysUiBridge).
 * Same pattern as the unlock style keys of Thunder Styles.
 */
object StatusKeys {
    const val SIGNAL_STYLE = "thunder_sb_signal_style"   // names and ids: SignalArt
    const val WIFI_STYLE = "thunder_sb_wifi_style"       // names and ids: SignalArt
    const val DATA_STYLE = "thunder_sb_data_style"       // names and ids: DataArt, default Thunder
    const val DATA_LABEL = "thunder_sb_data_label"       // 0 as the ROM, 1 numbers (2G 3G 4G), 2 letters (E H LTE): DataArt.relabel
    const val SMALL_TYPE = "thunder_sb_small_type"       // 0 / 1, default 1: network type + data arrows on the signal icon (OEM look, OemArt)
    const val OEM_ADJ = "thunder_sb_oem_adj"             // "typeSize,typeX,typeY,arrowSize,arrowX,arrowY": OemAdj
    const val SPEED = "thunder_sb_speed"                 // 0 / 1, default 0: network speed in the status bar (NetSpeedArt)
    const val SPEED_STYLE = "thunder_sb_speed_style"     // 0 number, 1 up / down, 2 one line: NetSpeedArt
    const val SPEED_IDLE = "thunder_sb_speed_idle"       // 1 = hidden while nothing moves, default 0
    const val DIM_EMPTY = "thunder_sb_dim_empty"         // 0 / 1, default 1

    const val DUAL_STACK = "thunder_sb_dual_stack"       // 0 / 1, default 1: both SIMs in one icon

    const val BATTERY_STYLE = "thunder_sb_battery_style"     // ids: BatteryArt, default Thunder
    const val BATTERY_PIN = "thunder_sb_battery_pct_inside" // 0 / 1, default 1
    const val BATTERY_PERCENT = "thunder_sb_battery_percent" // 0 / 1, default 1

    /** The SystemUI side (SysUiBridge.init) writes the VERSION of the code it loaded; the page compares it. */
    const val BRIDGE_VER = "thunder_sb_bridge_ver"

    /** Bump with every release of the hook / art code. Same number as versionCode in app/build.gradle.kts. */
    const val VERSION = 52

    fun int(cr: ContentResolver, key: String, def: Int): Int =
        try { Settings.System.getInt(cr, key, def) } catch (_: Throwable) { def }
}
