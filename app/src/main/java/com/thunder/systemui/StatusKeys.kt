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
    const val IMS_STYLE = "thunder_sb_ims_style"         // IMS call icon (VoLTE / VoNR / VoWiFi): ids of ImsArt (0 Stock, 1 VoLTE, 2 HD, 3 4K, 4 2K ... 13 Call HD), default Stock
    const val IMS_ONE = "thunder_sb_ims_one"             // 0 / 1, default 1: one call icon per SIM (the style replaces the ROM's VoLTE icon, the second icon is hidden)
    const val IMS_DIAG = "thunder_sb_ims_diag"           // text, written by SystemUI (ImsHub): what it found, shown on the IMS tab
    const val DATA_LABEL = "thunder_sb_data_label"       // 0 as the ROM, 1 numbers (2G 3G 4G), 2 letters (E H LTE): DataArt.relabel
    /** Prefix of the last network type name per SIM (+ subId), written by SystemUI so it survives a restart. */
    const val LAST_TYPE = "thunder_sb_last_type_"
    const val SMALL_TYPE = "thunder_sb_small_type"       // no longer used (v59): the small type on the signal icon is always on, a saved value is ignored
    const val OEM_ADJ = "thunder_sb_oem_adj"             // "typeSize,typeX,typeY,arrowSize,arrowX,arrowY": OemAdj
    const val SPEED = "thunder_sb_speed"                 // 0 / 1, default 1: network speed on the signal icon (NetSpeedArt); the ROM's own speed view is always hidden
    const val SPEED_IDLE = "thunder_sb_speed_idle"       // 1 = hidden while nothing moves, default 0
    const val SHADE_SINGLE = "thunder_shade_single"      // 0 / 1, default 1: skin layout, 1 = single (quick settings on top, notifications below), 0 = split (notifications left, quick settings right). Read live by hook/ThunderSkin
    const val SKIN = "thunder_skin"                      // 0 / 1, default 1: the "Thunder shade" switch, the Thunder glass look on the stock shade; 0 = stock look. Read live by hook/ThunderSkin
    const val QS_GLASS = "thunder_qs_glass"             // 0 / 1, default 1: AGSL glass light on the plates, 0 = plain frosted
    const val QS_PANEL_GLASS = "thunder_qs_panel_glass" // 0 / 1, default 0: liquid glass light over the whole panel
    const val QS_MOTION = "thunder_qs_motion"           // 0 off, 1 fly in, 2 water drop (default), 3 bloom, 4 cascade, 5 ripple, 6 vortex, 7 shutters, 8 pixels. Read live by hook/ThunderSkin
    const val QS_TAP = "thunder_qs_tap"                 // tile tap effect: 0 off, 1 water drop (default), 2 liquid, 3 light, 4 sparks, 5 radar, 6 mix
    const val QS_GLASS_TYPE = "thunder_qs_glass_type"   // 0 standard Thunder glass (default), 1 curved glass (clean, no colour fringe)
    const val QS_TILE_COLORS = "thunder_qs_tile_colors" // "spec|argb;..." colour of single tiles while on, picked in the panel editor
    const val QS_STYLE = "thunder_qs_style"             // tile style, ids: QsStyles (0 Vivo default, 1 Thunder, 2 Round, 3 Square, 4 iOS, 5 Squircle, 6 Outline, 7 Flat). Read live by hook/ThunderSkin
    const val QS_TITLES = "thunder_qs_titles"           // 0 / 1, default 1: name under every 1x1 tile
    const val QS_BIG_TOP = "thunder_qs_big_top"         // 0 / 1, default 1: Wi-Fi + mobile data as two big tiles on top
    const val DIM_EMPTY = "thunder_sb_dim_empty"         // 0 / 1, default 1

    const val DUAL_STACK = "thunder_sb_dual_stack"       // 0 / 1, default 1: both SIMs in one icon

    const val BATTERY_STYLE = "thunder_sb_battery_style"     // ids: BatteryArt, default Thunder
    const val BATTERY_PIN = "thunder_sb_battery_pct_inside" // 0 / 1, default 1
    const val BATTERY_PERCENT = "thunder_sb_battery_percent" // 0 / 1, default 1

    /** The SystemUI side (SysUiBridge.init) writes the VERSION of the code it loaded; the page compares it. */
    const val BRIDGE_VER = "thunder_sb_bridge_ver"

    /** Bump with every release of the hook / art code. Same number as versionCode in app/build.gradle.kts. */
    const val VERSION = 183

    fun int(cr: ContentResolver, key: String, def: Int): Int =
        try { Settings.System.getInt(cr, key, def) } catch (_: Throwable) { def }
}
