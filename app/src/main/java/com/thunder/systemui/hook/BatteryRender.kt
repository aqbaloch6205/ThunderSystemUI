package com.thunder.systemui.hook

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import com.thunder.systemui.BatteryArt
import com.thunder.systemui.StatusKeys

/** Draws for the ROM's ThunderRenderer smali. Null = our style is Stock, the old smali styles stay. */
internal object BatteryRender {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private var app: Context? = null
    private val paint = Paint()
    private var style = BatteryArt.THUNDER
    private var percent = true
    private var pin = true
    private var level = 100
    private var charging = false
    private var fast = false
    private var tall = false // the patched SystemUI asked for "bs", so the slot can grow in height
    private var color = 0xFFFFFFFF.toInt()
    private var barColor: Int? = null // Wi-Fi / signal tint of the home bar, the best source

    /** Black, white or grey. The ROM's battery colour is green / yellow / red in some states: never use that as ink. */
    private fun neutral(c: Int): Boolean {
        val r = c shr 16 and 255
        val g = c shr 8 and 255
        val b = c and 255
        return maxOf(r, g, b) - minOf(r, g, b) < 48
    }

    fun barTint(c: Int) {
        if (c == barColor) return
        barColor = c
        app?.let { ctx -> Handler(Looper.getMainLooper()).post { redraw(ctx) } }
    }

    @Synchronized
    private fun start(ctx: Context) {
        if (app != null) return
        app = ctx
        // until a black/white tint arrives (e.g. started while charging), follow the system theme
        val night = ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        color = if (night == android.content.res.Configuration.UI_MODE_NIGHT_YES) WHITE else BLACK
        val handler = Handler(Looper.getMainLooper())
        val settings = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { load(ctx); redraw(ctx) }
        }
        for (k in listOf(StatusKeys.BATTERY_STYLE, StatusKeys.BATTERY_PERCENT, StatusKeys.BATTERY_PIN, com.thunder.systemui.BatteryCustom.KEY)) {
            ctx.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, settings)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_BATTERY_CHANGED) read(i)
                redraw(ctx)
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) }
        ctx.registerReceiver(receiver, filter)?.let { read(it) }
        load(ctx)
    }

    private fun load(ctx: Context) {
        fun int(k: String, def: Int) = try { Settings.System.getInt(ctx.contentResolver, k, def) } catch (_: Throwable) { def }
        BatteryArt.custom = com.thunder.systemui.BatteryCustom.load(ctx.contentResolver)
        style = int(StatusKeys.BATTERY_STYLE, BatteryArt.THUNDER)
        percent = int(StatusKeys.BATTERY_PERCENT, 1) != 0
        pin = int(StatusKeys.BATTERY_PIN, 1) != 0
    }

    private fun read(i: Intent) {
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
        val s = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        charging = s == BatteryManager.BATTERY_STATUS_CHARGING ||
            (s == BatteryManager.BATTERY_STATUS_FULL && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        fast = charging && isFast(i)
    }

    /** 15 W or more, from the charger limits the system reports (microamps, microvolts). */
    fun isFast(i: Intent): Boolean {
        val ua = i.getIntExtra("max_charging_current", 0)
        val uv = i.getIntExtra("max_charging_voltage", 0).let { if (it > 0) it else 5_000_000 }
        return ua / 1000L * (uv / 1000L) >= 15_000_000L
    }

    /** ThunderRenderer.bump() makes the Compose battery measure and draw again. */
    private fun redraw(ctx: Context) {
        try {
            Class.forName("com.android.systemui.thunder.ThunderRenderer", true, ctx.classLoader).getMethod("bump").invoke(null)
        } catch (_: Throwable) {}
    }

    /**
     * One tint for every bar is not enough: the lock screen bar and the home bar both report their tint into the same
     * [color], and the home bar (dark icons on a light theme) won, so the lock screen showed a black battery on a dark
     * wallpaper. While the keyguard is up the other lock screen icons are white, so the battery is white too.
     */
    private fun tint(ctx: Context): Int =
        if (ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) WHITE else barColor ?: color

    private val ours get() = style in 1 until BatteryArt.count

    fun call(a: Array<Any?>): Any? {
        val ctx = a[1] as Context
        start(ctx)
        val d = ctx.resources.displayMetrics.density
        return when (a[0]) {
            "btint" -> {
                // the very tint the signal and Wi-Fi icons get (colour and alpha, in every state: dark/light bar,
                // dark-intensity fade, charging, lock screen), not a snapped white or black
                val c = a[2] as Int
                if (neutral(c) && c != color) { color = c; Handler(Looper.getMainLooper()).post { redraw(ctx) } }
                null
            }
            // without the patch only the width could grow past 100%: keep it at 100% then
            "bw" -> if (ours) {
                val max = if (tall) 1f else minOf(1f, 100f / BatteryArt.custom.size)
                BatteryArt.width(style, charging, percent, pin, fast) * d * max
            } else null
            // the ROM only uses bw:bh as a ratio and fits it into its 13dp high slot, so report the
            // 13dp body (16dp for the upright battery, which is taller) to get the preview's size
            "bh" -> if (ours) (if (style == 5) BatteryArt.HEIGHT else 13f) * d else null
            // size for the patched BatteryMeasurePolicy, which makes the slot this much taller
            "bs" -> {
                if (!tall) { tall = true; Handler(Looper.getMainLooper()).post { redraw(ctx) } }
                // the upright battery gets a taller slot than the flat ones
                if (ours) (BatteryArt.custom.size / 100f * (if (style == 5) 1.3f else 1f)).coerceAtLeast(0.25f) else null
            }
            "bdraw" -> if (!ours) null else {
                val c = a[2] as Canvas
                val saver = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                val ink = tint(ctx)
                val al = ink ushr 24
                if (al in 1..254) c.saveLayerAlpha(-4000f, -4000f, 8000f, 8000f, al) else c.save()
                val have = a[3] as Int
                val room = a[4] as Int
                val need = BatteryArt.width(style, charging, percent, pin, fast) * d
                // the slot is (13sp x icon scale) high and the patched SystemUI scales it with the size slider:
                // fill it like the old Thunder does, so the body is as high as the slot (up and down)
                val body = (if (style == 5) BatteryArt.height else 13f * BatteryArt.custom.size / 100f) * d
                var k = if (room > 0 && body > 0f) (room / body).coerceIn(0.2f, 4f) else 1f
                // never wider than the room the ROM gave: shrink instead of being cut off
                if (have > 0 && need * k > have + 1) k = have / need
                c.translate(0f, ((a[4] as Int) - BatteryArt.height * d * k) / 2f)
                c.scale(k, k)
                BatteryArt.draw(c, style, level, charging, saver, percent, d, ink or 0xFF000000.toInt(), paint, pin, fast)
                c.restore()
                true
            }
            else -> null
        }
    }
}
