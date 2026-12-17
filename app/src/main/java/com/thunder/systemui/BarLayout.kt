package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/**
 * Size and position of the two halves of the status bar, for the home bar and for the lock screen bar.
 * Four targets (home start, home end, lock start, lock end), three numbers each: size %, move x dp, move y dp.
 * Saved as one setting; the SystemUI side (hook/BarTuner) reads the same string.
 */
data class BarLayout(val v: List<Int> = List(12) { if (it % 3 == 0) 100 else 0 }) {
    private fun at(lock: Boolean, end: Boolean) = (if (lock) 6 else 0) + (if (end) 3 else 0)

    fun get(lock: Boolean, end: Boolean, field: Int) = v[at(lock, end) + field]

    fun with(lock: Boolean, end: Boolean, field: Int, value: Int) =
        BarLayout(v.toMutableList().also { it[at(lock, end) + field] = value })

    fun reset(lock: Boolean, end: Boolean): BarLayout {
        val l = v.toMutableList()
        for (k in 0..2) l[at(lock, end) + k] = if (k == 0) 100 else 0
        return BarLayout(l)
    }

    fun isDefault(lock: Boolean, end: Boolean) = get(lock, end, 0) == 100 && get(lock, end, 1) == 0 && get(lock, end, 2) == 0

    fun encode() = v.joinToString(",")

    companion object {
        const val KEY = "thunder_sb_bar_layout"
        const val SIZE_MIN = 50
        const val SIZE_MAX = 200
        const val X_MAX = 60
        const val Y_MAX = 30

        fun load(r: ContentResolver): BarLayout = try {
            val l = Settings.System.getString(r, KEY)!!.split(",").map { it.trim().toInt() }
            if (l.size != 12) BarLayout() else BarLayout(l.mapIndexed { i, n ->
                when (i % 3) {
                    0 -> n.coerceIn(SIZE_MIN, SIZE_MAX)
                    1 -> n.coerceIn(-X_MAX, X_MAX)
                    else -> n.coerceIn(-Y_MAX, Y_MAX)
                }
            })
        } catch (_: Throwable) { BarLayout() }
    }
}
