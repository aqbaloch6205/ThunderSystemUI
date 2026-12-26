package com.thunder.systemui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.thunder.systemui.hook.Thunderland

/** The Thunderland page (opened from the System UI list): switches, notch fitting and closing speed, all read live by SystemUI. */
class LandActivity : Activity() {
    private lateinit var pal: Pal
    private val full = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        val night = isNight(this)
        pal = Pal(night)
        val root = FrameLayout(this)
        root.addView(Aurora(this, night), FrameLayout.LayoutParams(full, full))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(28))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(col)
        }
        root.addView(scroll, FrameLayout.LayoutParams(full, full))
        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            scroll.setPadding(0, b.top, 0, b.bottom)
            WindowInsets.CONSUMED
        }

        col.addView(TextView(this).apply {
            text = "Thunderland"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), dp(24), 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "Live activities around the notch"
            textSize = 14f
            setTextColor(pal.sub)
            setPadding(dp(4), dp(2), 0, dp(8))
        })

        section(col, "General")
        col.addView(toggle("Thunderland", "Music, calls, timer, navigation, charging, downloads, hotspot and system alerts", Thunderland.KEY_ON), top())
        col.addView(toggle("Always on", "Wings stay on the upright screen; with Thunder Naag it plays between them", Thunderland.KEY_ALWAYS), top())
        col.addView(toggle("Recent apps", "Under a card you open yourself", Thunderland.KEY_RECENT, 1), top())
        col.addView(toggle("Reminders", "Asks about an unused hotspot or a torch left on", Thunderland.KEY_REMIND, 1), top())
        col.addView(toggle("Naag plays", "Between the wings while resting (needs Always on and Thunder Naag)", Thunderland.KEY_PLAY, 1), top())
        col.addView(toggle("Notification popups", "Shown on the notch; the stock heads-up is off meanwhile", Thunderland.KEY_NOTIF, 1), top())
        col.addView(toggle("Thunder Naag", "The Naag style", Thunderland.KEY_STYLE), top())
        col.addView(toggle("Naag bulao", "It roams the screen (needs Thunder Naag)", Thunderland.KEY_OUT), top())

        section(col, "Fit to your notch")
        col.addView(slider("Notch width", Thunderland.KEY_NOTCH_W, 32, 140, 45), top())
        col.addView(slider("Notch height", Thunderland.KEY_NOTCH_H, 20, 60, 31), top())
        col.addView(slider("Wing length", Thunderland.KEY_WING, 40, 70, 50), top())
        col.addView(button("Show test on the notch") {
            if (StatusKeys.int(contentResolver, Thunderland.KEY_ON, 0) == 0) Toast.makeText(this, "Turn Thunderland on first", Toast.LENGTH_SHORT).show()
            else put(Thunderland.KEY_TEST, (System.currentTimeMillis() % 1000000).toInt())
        }, top())

        section(col, "Close after")
        val speeds = LinearLayout(this)
        val names = listOf("2 sec", "3 sec", "5 sec")
        fun paintSpeeds() {
            val now = StatusKeys.int(contentResolver, Thunderland.KEY_TIME, 1)
            for (i in 0 until speeds.childCount) (speeds.getChildAt(i) as TextView).apply {
                background = rounded(if (i == now) pal.accent else if (pal.night) 0x26FFFFFF else 0x14000000, 100)
                setTextColor(if (i == now) -1 else pal.text)
            }
        }
        names.forEachIndexed { i, n ->
            speeds.addView(button(n) { put(Thunderland.KEY_TIME, i); paintSpeeds() },
                LinearLayout.LayoutParams(0, wrap, 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
        paintSpeeds()
        col.addView(speeds, top())

        setContentView(root)
        barsFor(night)
    }

    private fun top() = LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(10) }

    private fun section(col: LinearLayout, title: String) {
        col.addView(TextView(this).apply {
            text = title
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.sub)
            setPadding(dp(4), dp(18), 0, 0)
        })
    }

    private fun card() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = FrostDrawable(this@LandActivity, pal.night, 28)
        setPadding(dp(20), dp(16), dp(20), dp(16))
    }

    private fun button(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(pal.text)
        background = rounded(if (pal.night) 0x26FFFFFF else 0x14000000, 100)
        setPadding(dp(12), dp(14), dp(12), dp(14))
        setOnClickListener { click() }
        pressScale()
    }

    private fun put(key: String, v: Int): Boolean {
        val ok = try { Settings.System.putInt(contentResolver, key, v) } catch (_: Throwable) { false }
        if (!ok) {
            Toast.makeText(this, "Allow \"Modify system settings\" for this app, then try again", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
        }
        return ok
    }

    private fun toggle(title: String, sub: String, key: String, def: Int = 0): LinearLayout {
        val box = card()
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply { text = title; textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text) })
        texts.addView(TextView(this).apply { text = sub; textSize = 12f; setTextColor(pal.sub) })
        box.addView(texts, LinearLayout.LayoutParams(0, wrap, 1f).apply { rightMargin = dp(12) })
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (pal.night) 0x66FFFFFF else 0x40000000
        sw.setChecked(StatusKeys.int(contentResolver, key, def) != 0, animate = false, notify = false)
        sw.onChange = { on -> if (!put(key, if (on) 1 else 0)) sw.setChecked(!on, animate = true, notify = false) }
        box.addView(sw)
        return box
    }

    /** A dp slider; until it is moved the key stays unset (0 = the value the system reports, [auto]). */
    private fun slider(title: String, key: String, lo: Int, hi: Int, auto: Int): LinearLayout {
        val box = card().apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.NO_GRAVITY }
        val saved = StatusKeys.int(contentResolver, key, 0)
        val label = TextView(this).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text) }
        label.text = "$title  ${if (saved > 0) saved else auto} dp"
        box.addView(label)
        val bar = GlassSlider(this)
        bar.max = hi - lo
        bar.progress = (if (saved > 0) saved else auto).coerceIn(lo, hi) - lo
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) { label.text = "$title  ${progress + lo} dp" }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            // written on release, then a test activity shows the new shape
            override fun onStopTrackingTouch(s: SeekBar?) {
                if (put(key, bar.progress + lo)) put(Thunderland.KEY_TEST, (System.currentTimeMillis() % 1000000).toInt())
            }
        })
        box.addView(bar, LinearLayout.LayoutParams(full, wrap))
        return box
    }
}
