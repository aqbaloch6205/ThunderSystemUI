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
                18 -> synced(BarLayout(fix(l)))
                // the older 12 numbers: home left, home right, lock left, lock right; "whole bar" is new
                12 -> synced(BarLayout(fix(l.subList(0, 6) + listOf(100, 0, 0) + l.subList(0, 6) + listOf(100, 0, 0))))
                else -> BarLayout()
            }
        } catch (_: Throwable) { BarLayout() }

        /** Home and lock screen always share the home numbers, so the two bars look the same. */
        private fun synced(l: BarLayout) = BarLayout(l.v.subList(0, 9) + l.v.subList(0, 9))

        /**
         * Extra pixels for the status bar window (and the lock screen bar): what the scaled icons and the battery need
         * on top of the ROM's own height, plus the manual extra from the Layout tab. Home and lock use the same value.
         */
        fun extraPx(ctx: android.content.Context): Int {
            val r = ctx.contentResolver
            val d = ctx.resources.displayMetrics.density
            val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val h0 = if (id > 0) ctx.resources.getDimension(id) else 24f * d
            val cfg = load(r)
            val whole = if (keep(r)) minOf(cfg.get(false, 2, 0), 100) else cfg.get(false, 2, 0)
            val icons = 18f * d * maxOf(cfg.get(false, 0, 0), cfg.get(false, 1, 0)) / 100f * whole / 100f
            val battery = 13f * d * BatteryCustom.load(r).size / 100f *
                (if (StatusKeys.int(r, StatusKeys.BATTERY_STYLE, BatteryArt.THUNDER) == 5) 1.3f else 1f)
            val auto = (maxOf(icons, battery) + 6f * d - h0).coerceAtLeast(0f)
            return Math.round(auto + extraHeight(r) * d)
        }

        fun keep(r: ContentResolver) = StatusKeys.int(r, KEEP, 1) != 0
        fun extraHeight(r: ContentResolver) = StatusKeys.int(r, HEIGHT, 0).coerceIn(H_MIN, H_MAX)
    }
}
