package com.thunder.systemui

import android.content.ContentResolver
import android.provider.Settings

/**
 * Size and position of the status bar, for the home bar and for the lock screen bar.
 * Six targets (home: left half, right half, whole bar; lock screen: the same), three numbers each:
 * size %, move x dp, move y dp. Saved as one setting; the SystemUI side (hook/BarTuner) reads the same string.
 * Part: 0 = left half, 1 = right half, 2 = whole bar.
 */
data class BarLayout(val v: List<Int> = List(18) { if (it % 3 == 0) 100 else 0 }) {
    private fun at(lock: Boolean, part: Int) = (if (lock) 9 else 0) + part * 3

    fun get(lock: Boolean, part: Int, field: Int) = v[at(lock, part) + field]

    fun with(lock: Boolean, part: Int, field: Int, value: Int) =
        BarLayout(v.toMutableList().also { it[at(lock, part) + field] = value })

    fun reset(lock: Boolean, part: Int): BarLayout {
        val l = v.toMutableList()
        for (k in 0..2) l[at(lock, part) + k] = if (k == 0) 100 else 0
        return BarLayout(l)
    }

    fun isDefault(lock: Boolean, part: Int) = get(lock, part, 0) == 100 && get(lock, part, 1) == 0 && get(lock, part, 2) == 0

    fun encode() = v.joinToString(",")

    companion object {
        const val KEY = "thunder_sb_bar_layout"
        /** 0 / 1, default 1: moving and scaling stop where the icons would be cut off by the bar's edge. */
        const val KEEP = "thunder_sb_bar_keep"
        /** Extra height of the status bar window in dp (can be negative); read when SystemUI starts. */
        const val HEIGHT = "thunder_sb_bar_height"
        const val SIZE_MIN = 50
        const val SIZE_MAX = 200
        const val X_MAX = 60
        const val Y_MAX = 30
        const val H_MIN = -6
        const val H_MAX = 24

        private fun fix(l: List<Int>) = l.mapIndexed { i, n ->
            when (i % 3) {
                0 -> n.coerceIn(SIZE_MIN, SIZE_MAX)
                1 -> n.coerceIn(-X_MAX, X_MAX)
                else -> n.coerceIn(-Y_MAX, Y_MAX)
            }
        }

        fun load(r: ContentResolver): BarLayout = try {
            val l = Settings.System.getString(r, KEY)!!.split(",").map { it.trim().toInt() }
            when (l.size) {
                18 -> BarLayout(fix(l))
                // the older 12 numbers: home left, home right, lock left, lock right; "whole bar" is new
                12 -> BarLayout(fix(l.subList(0, 6) + listOf(100, 0, 0) + l.subList(6, 12) + listOf(100, 0, 0)))
                else -> BarLayout()
            }
        } catch (_: Throwable) { BarLayout() }

        fun keep(r: ContentResolver) = StatusKeys.int(r, KEEP, 1) != 0
        fun extraHeight(r: ContentResolver) = StatusKeys.int(r, HEIGHT, 0).coerceIn(H_MIN, H_MAX)
    }
}
