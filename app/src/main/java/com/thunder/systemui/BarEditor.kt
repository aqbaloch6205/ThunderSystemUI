package com.thunder.systemui

import android.app.Activity
import android.graphics.Typeface
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

/**
 * Size and position of the status bar: pick home / lock screen and the left / right half, then three sliders
 * (size, left-right, up-down). Every change is written at once and SystemUI moves the real bar (hook/BarTuner).
 */
internal fun barEditor(a: Activity, pal: Pal): View {
    val d = a.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    var cur = BarLayout.load(a.contentResolver)
    var lock = false
    var part = 0
    var keep = BarLayout.keep(a.contentResolver)
    var extra = BarLayout.extraHeight(a.contentResolver)
    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    fun save(v: BarLayout) {
        cur = v
        try { Settings.System.putString(a.contentResolver, BarLayout.KEY, v.encode()) }
        catch (_: Throwable) { Toast.makeText(a, "Allow \"Modify system settings\"", Toast.LENGTH_SHORT).show() }
    }
    fun label(s: String) = TextView(a).apply { text = s; textSize = 15f; setTextColor(pal.text) }
    fun button(s: String, click: () -> Unit) = TextView(a).apply {
        text = s; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setTextColor(pal.text); background = glassButton(pal.chip, d); setPadding(0, dp(13), 0, dp(13))
        setOnClickListener { click() }
        pressScale()
    }

    fun build() {
        body.removeAllViews()
        fun slider(name: String, min: Int, max: Int, field: Int, show: (Int) -> String) {
            val now = cur.get(lock, part, field)
            val t = label("$name: ${show(now)}").apply { setPadding(0, dp(10), 0, 0) }
            body.addView(t)
            body.addView(GlassSlider(a).apply {
                accent = pal.accent
                setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
                this.max = max - min
                progress = now - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { t.text = "$name: ${show(p + min)}" }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) = save(cur.with(lock, part, field, s.progress + min))
                })
            })
        }
        slider("Size", BarLayout.SIZE_MIN, BarLayout.SIZE_MAX, 0) { "$it%" }
        slider("Left / right", -BarLayout.X_MAX, BarLayout.X_MAX, 1) { if (it < 0) "left ${-it} dp" else if (it > 0) "right $it dp" else "as is" }
        slider("Up / down", -BarLayout.Y_MAX, BarLayout.Y_MAX, 2) { if (it < 0) "up ${-it} dp" else if (it > 0) "down $it dp" else "as is" }
        body.addView(button(if (keep) "Keep inside the bar: ON" else "Keep inside the bar: OFF") {
            keep = !keep
            try { Settings.System.putInt(a.contentResolver, BarLayout.KEEP, if (keep) 1 else 0) }
            catch (_: Throwable) { Toast.makeText(a, "Allow \"Modify system settings\"", Toast.LENGTH_SHORT).show() }
            build()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        body.addView(TextView(a).apply {
            text = "ON: up/down and size stop where the icons would touch the edge of the bar, so nothing is cut. OFF: free, but icons can be cut."
            textSize = 12f; setTextColor(pal.sub); setPadding(0, dp(4), 0, 0)
        })
        body.addView(button(if (part == 2) "Reset the whole bar" else "Reset this half") { save(cur.reset(lock, part)); build() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        body.addView(button("Reset everything") { save(BarLayout()); extra = 0; try { Settings.System.putInt(a.contentResolver, BarLayout.HEIGHT, 0) } catch (_: Throwable) {}; build() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    box.addView(label("Status bar size and position").apply { textSize = 17f; typeface = Typeface.DEFAULT_BOLD })
    box.addView(TextView(a).apply {
        text = "Left half: clock and notification icons (carrier name on the lock screen). Right half: status icons and battery. Whole bar: both together. Changes show on the real bar at once."
        textSize = 13f; setTextColor(pal.sub); setPadding(0, dp(4), 0, dp(10))
    })
    box.addView(Segment(a, listOf("Home screen", "Lock screen"), pal) { lock = it == 1; build() },
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    box.addView(Segment(a, listOf("Left half", "Right half", "Whole bar"), pal) { part = it; build() })
    box.addView(body)
    // height of the bar window itself: more room above and below the icons
    val ht = label("Bar height: " + (if (extra > 0) "+$extra dp" else if (extra < 0) "$extra dp" else "as is")).apply { setPadding(0, dp(16), 0, 0) }
    box.addView(ht)
    box.addView(TextView(a).apply {
        text = "Makes the status bar itself taller or shorter (apps move down / up with it). Applies after \"Restart SystemUI\"."
        textSize = 12f; setTextColor(pal.sub)
    })
    box.addView(GlassSlider(a).apply {
        accent = pal.accent
        setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
        max = BarLayout.H_MAX - BarLayout.H_MIN
        progress = extra - BarLayout.H_MIN
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                val v = p + BarLayout.H_MIN
                ht.text = "Bar height: " + (if (v > 0) "+$v dp" else if (v < 0) "$v dp" else "as is")
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {
                extra = s.progress + BarLayout.H_MIN
                try { Settings.System.putInt(a.contentResolver, BarLayout.HEIGHT, extra) }
                catch (_: Throwable) { Toast.makeText(a, "Allow \"Modify system settings\"", Toast.LENGTH_SHORT).show() }
            }
        })
    })
    build()
    box.setPadding(dp(16), dp(14), dp(16), dp(14))
    box.background = FrostDrawable(a, pal.night, 28)
    return box
}
