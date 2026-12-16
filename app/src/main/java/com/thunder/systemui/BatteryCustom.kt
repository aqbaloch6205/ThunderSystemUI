package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/** The editor's choices, saved as one setting. Colour 0 = automatic. */
data class BatteryCustom(
    val colors: List<Int> = List(6) { 0 },
    val size: Int = 100,
    val lowAt: Int = 20,
) {
    val fill get() = colors[0]
    val empty get() = colors[1]
    val text get() = colors[2]
    val low get() = colors[3]
    val charge get() = colors[4]
    val saver get() = colors[5]

    fun encode() = (colors + size + lowAt).joinToString(",")

    companion object {
        const val KEY = "thunder_sb_battery_custom"

        fun load(r: ContentResolver): BatteryCustom = try {
            val v = Settings.System.getString(r, KEY)!!.split(",").map { it.toInt() }
            BatteryCustom(v.take(6), v[6].coerceIn(70, 130), v[7].coerceIn(5, 50))
        } catch (_: Throwable) { BatteryCustom() }
    }
}
