package com.thunder.systemui

import android.app.Activity
import android.app.AlertDialog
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
            val body = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
                addView(grid); addView(hex)
            }
            val dialog = AlertDialog.Builder(a).setTitle(title).setView(body)
                .setPositiveButton("Use hex") { _, _ ->
                    try { setColor(i, Color.parseColor(hex.text.toString().trim())) }
                    catch (_: IllegalArgumentException) { Toast.makeText(a, "Wrong colour code", Toast.LENGTH_SHORT).show() }
                }
                .setNeutralButton("Auto") { _, _ -> setColor(i, 0) }
                .setNegativeButton("Cancel", null).show()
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
            box.addView(SeekBar(a).apply {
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
        box.addView(Button(a).apply { text = "Reset to default"; setOnClickListener { save(BatteryCustom()); build() } })
    }
    BatteryArt.custom = BatteryCustom.load(a.contentResolver)
    build()
    box.setPadding(dp(16), dp(12), dp(16), dp(12))
    box.background = GradientDrawable().apply { setColor(pal.card); cornerRadius = 24 * d }
    return box
}
