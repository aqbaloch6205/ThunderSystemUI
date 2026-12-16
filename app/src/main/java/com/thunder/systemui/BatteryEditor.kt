package com.thunder.systemui

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.View
import android.widget.*

/** Colours, size and low level for every Thunder battery style. [changed] redraws the preview. */
internal fun batteryEditor(a: Activity, pal: Pal, changed: () -> Unit): View {
    val d = a.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    fun shape(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = r * d; setStroke(dp(1), pal.sub)
    }
    fun button(s: String, fill: Int, fg: Int, click: () -> Unit) = TextView(a).apply {
        text = s; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setTextColor(fg); background = glassButton(fill, d); setPadding(0, dp(13), 0, dp(13))
        setOnClickListener { click() }
        pressScale()
    }
    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    fun save(v: BatteryCustom) {
        BatteryArt.custom = v
        try { Settings.System.putString(a.contentResolver, BatteryCustom.KEY, v.encode()) }
        catch (_: Throwable) { Toast.makeText(a, "Allow \"Modify system settings\"", Toast.LENGTH_SHORT).show() }
        changed()
    }

    fun label(s: String) = TextView(a).apply { text = s; textSize = 15f; setTextColor(pal.text) }

    fun build() {
        box.removeAllViews()
        val c = BatteryArt.custom
        fun setColor(i: Int, color: Int) {
            save(BatteryArt.custom.let { it.copy(colors = it.colors.toMutableList().also { l -> l[i] = color }) })
            build()
        }
        fun pick(i: Int, title: String) {
            val hex = EditText(a).apply {
                hint = "#RRGGBB or #AARRGGBB"
                if (c.colors[i] != 0) setText("#%08X".format(c.colors[i]))
            }
            val grid = GridLayout(a).apply { columnCount = 5 }
            val dialog = Dialog(a)
            val body = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(16))
                background = GradientDrawable().apply { setColor(pal.card); cornerRadius = 32 * d }
            }
            body.addView(label(title).apply { textSize = 19f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER })
            body.addView(grid, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(12) })
            hex.setTextColor(pal.text); hex.setHintTextColor(pal.sub); hex.isSingleLine = true
            hex.background = GradientDrawable().apply { setColor(pal.chip); cornerRadius = 18 * d }
            hex.setPadding(dp(16), dp(12), dp(16), dp(12))
            body.addView(hex, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            val row = LinearLayout(a)
            fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            add(button("Auto", pal.chip, pal.text) { dialog.dismiss(); setColor(i, 0) })
            add(button("Cancel", pal.chip, pal.text) { dialog.dismiss() })
            add(button("Apply", pal.accent, Color.WHITE) {
                try { val v = Color.parseColor(hex.text.toString().trim()); dialog.dismiss(); setColor(i, v) }
                catch (_: RuntimeException) { Toast.makeText(a, "Wrong colour code", Toast.LENGTH_SHORT).show() }
            })
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            dialog.setContentView(body)
            dialog.show()
            dialog.window?.apply {
                setBackgroundDrawableResource(android.R.color.transparent)
                setGravity(Gravity.BOTTOM)
                setLayout(a.resources.displayMetrics.widthPixels - dp(24), ViewGroup.LayoutParams.WRAP_CONTENT)
                attributes = attributes.apply { y = dp(16) }
            }
            for (s in listOf("#FFFFFF", "#000000", "#9E9E9E", "#F44336", "#FF9800", "#FFC400", "#4CAF50", "#3DDC84",
                    "#00BCD4", "#2196F3", "#4F6BFF", "#9C27B0", "#E91E63", "#80FFFFFF", "#40000000")) {
                val v = View(a).apply {
                    background = shape(Color.parseColor(s), 20)
                    setOnClickListener { setColor(i, Color.parseColor(s)); dialog.dismiss() }
                }
                grid.addView(v, GridLayout.LayoutParams().apply { width = dp(40); height = dp(40); setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
        }
        listOf("Fill", "Empty part (surface)", "Number", "Low battery", "Charging", "Power saver").forEachIndexed { i, name ->
            val row = LinearLayout(a).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(9))
                setOnClickListener { pick(i, name) }
            }
            row.addView(label(name), LinearLayout.LayoutParams(0, -2, 1f))
            if (c.colors[i] == 0) row.addView(label("Auto"))
            else row.addView(View(a).apply { background = shape(c.colors[i], 14) }, LinearLayout.LayoutParams(dp(28), dp(28)))
            box.addView(row)
        }
        fun slider(name: String, unit: String, min: Int, max: Int, now: Int, set: (Int) -> Unit) {
            val t = label("$name: $now$unit")
            box.addView(t)
            box.addView(GlassSlider(a).apply {
                accent = pal.accent
                setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
                this.max = max - min
                progress = now - min
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { t.text = "$name: ${p + min}$unit" }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) = set(s.progress + min)
                })
            })
        }
        slider("Size", "%", 70, 130, c.size) { save(BatteryArt.custom.copy(size = it)) }
        slider("Low battery at", "%", 5, 50, c.lowAt) { save(BatteryArt.custom.copy(lowAt = it)) }
        box.addView(button("Reset to default", pal.chip, pal.text) { save(BatteryCustom()); build() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }
    BatteryArt.custom = BatteryCustom.load(a.contentResolver)
    build()
    box.setPadding(dp(16), dp(12), dp(16), dp(12))
    box.background = FrostDrawable(a, pal.night, 28)
    return box
}
