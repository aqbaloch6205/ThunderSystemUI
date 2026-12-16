package com.thunder.systemui.hook

import android.annotation.SuppressLint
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
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import com.thunder.systemui.BatteryArt
import com.thunder.systemui.StatusKeys

/** Sits next to the ROM's Compose battery and replaces it while a Thunder style is picked. */
@SuppressLint("ViewConstructor")
internal class BatteryIconView private constructor(ctx: Context, private val original: View) : View(ctx) {
    private val paint = Paint()
    private var style = BatteryArt.STOCK
    private var percent = true
    private var pin = true
    private var level = 100
    private var charging = false
    private var fast = false
    private var color = 0xFFFFFFFF.toInt()

    private val settings = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = read(i)
    }
    // the status bar tint is not passed to us: follow the clock, which is tinted with the other icons
    private val tintWatch = ViewTreeObserver.OnPreDrawListener {
        val id = resources.getIdentifier("clock", "id", "com.android.systemui")
        val c = (if (id != 0) rootView.findViewById<View>(id) as? TextView else null)?.currentTextColor ?: 0xFFFFFFFF.toInt()
        if (c != color) {
            color = c
            invalidate()
        }
        true
    }

    private fun read(i: Intent) {
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (status == BatteryManager.BATTERY_STATUS_FULL && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        fast = charging && BatteryRender.isFast(i)
        requestLayout()
        invalidate()
    }

    private fun int(key: String, def: Int): Int =
        try { Settings.System.getInt(context.contentResolver, key, def) } catch (_: Throwable) { def }

    fun refresh() {
        style = int(StatusKeys.BATTERY_STYLE, BatteryArt.THUNDER)
        percent = int(StatusKeys.BATTERY_PERCENT, 1) != 0
        pin = int(StatusKeys.BATTERY_PIN, 1) != 0
        BatteryArt.custom = com.thunder.systemui.BatteryCustom.load(context.contentResolver)
        val ours = style in 1 until BatteryArt.count
        visibility = if (ours) VISIBLE else GONE
        original.visibility = if (ours) GONE else VISIBLE
        requestLayout()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        for (k in listOf(StatusKeys.BATTERY_STYLE, StatusKeys.BATTERY_PERCENT, StatusKeys.BATTERY_PIN, com.thunder.systemui.BatteryCustom.KEY)) {
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, settings)
        }
        // sticky broadcast: the current state comes back at once
        context.registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { read(it) }
        viewTreeObserver.addOnPreDrawListener(tintWatch)
        refresh()
    }

    override fun onDetachedFromWindow() {
        context.contentResolver.unregisterContentObserver(settings)
        try { context.unregisterReceiver(battery) } catch (_: Throwable) {}
        viewTreeObserver.removeOnPreDrawListener(tintWatch)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension(
            (BatteryArt.width(style, charging, percent, pin, fast) * d).toInt(),
            resolveSize((BatteryArt.height * d).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        c.save()
        c.translate(0f, (height - BatteryArt.height * d) / 2f)
        BatteryArt.draw(c, style, level, charging, saver, percent, d, color, paint, pin, fast)
        c.restore()
    }

    companion object {
        /** [compose] is the ComposeView of the ROM's battery; SystemUI may set its content again, so this repeats. */
        fun install(compose: View) {
            compose.post {
                val parent = compose.parent as? ViewGroup ?: return@post
                val old = (0 until parent.childCount).map { parent.getChildAt(it) }.filterIsInstance<BatteryIconView>().firstOrNull()
                if (old != null) {
                    old.refresh()
                    return@post
                }
                parent.addView(
                    BatteryIconView(parent.context, compose), parent.indexOfChild(compose) + 1,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            }
        }
    }
}
