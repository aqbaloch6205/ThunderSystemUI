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
import android.widget.TextView
import android.widget.Toast

/**
 * Quick settings page (opened from the System UI list).
 * Thunder shade: `thunder_shade_block` (Settings.System, default 1). While it is 1 the stock notification shade and
 * quick settings cannot be pulled down anywhere (lock screen, home, any app), nor opened by taps / commands, and the
 * Thunder shade (hook/ThunderShade.kt) opens instead. Turn it off and the stock shade works again.
 * `thunder_shade_single`: 0 notifications left + quick settings right, 1 quick settings top 40 % + notifications 60 %.
 * SystemUI reads both live (smali: NotificationPanelViewController.thunderBlocked, bridge op shadeTouch / shadeOpen).
 */
class QuickSettingsActivity : Activity() {
    private lateinit var pal: Pal

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        val night = isNight(this)
        pal = Pal(night)
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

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
            text = "THUNDER OS"
            textSize = 12f
            letterSpacing = 0.18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.accent)
            setPadding(dp(4), dp(20), 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "Quick settings"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "Shade and quick settings panel"
            textSize = 14f
            setTextColor(pal.sub)
            setPadding(dp(4), dp(2), 0, dp(16))
        })

        col.addView(toggleCard(
            "Thunder shade",
            "On: the stock shade and quick settings are blocked everywhere (lock screen, home, apps) and the Thunder shade opens instead. Off: the stock shade works again.",
            StatusKeys.int(contentResolver, StatusKeys.SHADE_BLOCK, 1) != 0,
            StatusKeys.SHADE_BLOCK
        ), LinearLayout.LayoutParams(full, wrap))

        col.addView(toggleCard(
            "Single shade",
            "On: quick settings on the top 40 %, notifications on the bottom 60 %. Off: notifications on the left, quick settings on the right.",
            StatusKeys.int(contentResolver, StatusKeys.SHADE_SINGLE, 0) != 0,
            StatusKeys.SHADE_SINGLE
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(TextView(this).apply {
            text = "Thunder OS  \u00b7  Powered by QcloudFx"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(pal.sub)
            setPadding(0, dp(26), 0, 0)
        })

        setContentView(root)
        barsFor(night)
    }

    private fun toggleCard(title: String, sub: String, checked: Boolean, key: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@QuickSettingsActivity, pal.night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        texts.addView(TextView(this).apply {
            text = sub
            textSize = 12f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, 0)
        })
        box.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(12) })
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (pal.night) 0x66FFFFFF else 0x40000000
        sw.setChecked(checked, animate = false, notify = false)
        sw.onChange = { on ->
            if (!put(key, if (on) 1 else 0)) sw.setChecked(!on, animate = true, notify = false)
        }
        box.addView(sw)
        return box
    }

    /** Writes a Settings.System int; when that is not allowed, sends the person to the permission screen. */
    private fun put(key: String, value: Int): Boolean {
        val ok = try { Settings.System.putInt(contentResolver, key, value) } catch (_: Throwable) { false }
        if (!ok) {
            Toast.makeText(this, "Allow \"Modify system settings\" for this app, then try again", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {
            }
        }
        return ok
    }
}
