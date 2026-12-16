package com.thunder.glass.plugin

import android.content.Context

/**
 * What the plugin may ask the host (SystemUI process) to do.
 * [context] is SystemUI's own application context: every system service must come from it, never from the plugin's
 * context (the plugin runs with SystemUI's uid, but its op package would be the plugin's and the checks would fail).
 */
interface PanelHost {
    val context: Context

    fun collapse()

    /** [qs] true = open straight on the QS tiles. */
    fun expand(qs: Boolean)

    fun dismiss(key: String)

    fun dismissAll()

    /** Settings.System thunder_glass_<name> as float (same keys as the rest of the engine). */
    fun setting(name: String, default: Float): Float
}
