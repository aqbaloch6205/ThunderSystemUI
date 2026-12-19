package com.thunder.systemui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * "System UI" page: the entry of this app (`com.thunder.systemui.action.OPEN`, the System UI card in Thunder Styles).
 * One list of sections, grouped. A new option is one line in [groups]: give it a [Entry.target] and it opens that
 * page, leave it out and the row shows "Soon". The Status bar page ([StatusBarActivity]) is the first live entry.
 */
class SystemUiActivity : Activity() {
    private lateinit var pal: Pal

    private class Entry(
        val title: String,
        val sub: String,
        val kind: String,
        val c1: Int,
        val c2: Int,
        val target: Class<*>? = null
    )

    private class Group(val title: String, val entries: List<Entry>)

    private val groups = listOf(
        Group("Status bar", listOf(
            Entry("Status bar", "Signal, Wi-Fi, battery, size and position", "bar", 0xFF38BDF8.toInt(), 0xFF3A86FF.toInt(), StatusBarActivity::class.java)
        )),
        Group("Notifications and panels", listOf(
            Entry("Notifications", "Shade, cards and grouping", "bell", 0xFFFF6B9A.toInt(), 0xFFFF8E5E.toInt()),
            Entry("Quick settings", "Tiles, layout and brightness bar", "tiles", 0xFF6C7BFF.toInt(), 0xFF9B6BFF.toInt()),
            Entry("Heads-up and island", "Pop-up style, position and animation", "island", 0xFFFFA24C.toInt(), 0xFFFF6B6B.toInt())
        )),
        Group("System", listOf(
            Entry("Navigation bar", "Gesture bar and back gesture", "nav", 0xFF2EC4B6.toInt(), 0xFF3A86FF.toInt()),
            Entry("Volume panel", "Style and position", "volume", 0xFF8E63FF.toInt(), 0xFF5B7CFF.toInt()),
            Entry("Power menu", "Layout and blur", "power", 0xFF475569.toInt(), 0xFF6C7BFF.toInt())
        ))
    )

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
            text = "System UI"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, 0)
        })
        col.addView(TextView(this).apply {
            text = "Status bar, notifications and panels"
            textSize = 14f
            setTextColor(pal.sub)
            setPadding(dp(4), dp(2), 0, dp(8))
        })

        for (g in groups) {
            col.addView(TextView(this).apply {
                text = g.title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(pal.sub)
                setPadding(dp(4), dp(20), 0, dp(10))
            })
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = FrostDrawable(this@SystemUiActivity, night, 28)
            }
            g.entries.forEachIndexed { i, e ->
                if (i > 0) card.addView(View(this).apply { setBackgroundColor(if (night) 0x1FFFFFFF else 0x14000000) },
                    LinearLayout.LayoutParams(full, 1).apply { leftMargin = dp(76); rightMargin = dp(18) })
                card.addView(row(e), LinearLayout.LayoutParams(full, wrap))
            }
            col.addView(card, LinearLayout.LayoutParams(full, wrap))
        }

        col.addView(TextView(this).apply {
            text = "Thunder panel"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.sub)
            setPadding(dp(4), dp(20), 0, dp(10))
        })
        col.addView(panelCard(night), LinearLayout.LayoutParams(full, wrap))

        col.addView(TextView(this).apply {
            text = "Thunder OS  ·  Powered by QcloudFx"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(pal.sub)
            setPadding(0, dp(26), 0, 0)
        })

        setContentView(root)
        barsFor(night)
    }

    /** Switch for the Thunder panel (thunder_panel_enabled): on = swipe down opens it, off = the stock shade. */
    private fun panelCard(night: Boolean): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@SystemUiActivity, night, 28)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = "Use Thunder panel"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        texts.addView(TextView(this).apply {
            text = "The stock shade opens as always; the Thunder panel shows inside it: pulled from the right = QS panel, from the left = Notification Center. Off = stock."
            textSize = 12f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, 0)
        })
        box.addView(texts, LinearLayout.LayoutParams(0, wrapH(), 1f).apply { rightMargin = dp(12) })
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (night) 0x66FFFFFF else 0x40000000
        sw.setChecked(StatusKeys.int(contentResolver, StatusKeys.PANEL, 0) != 0, animate = false, notify = false)
        sw.onChange = { on ->
            val ok = try { Settings.System.putInt(contentResolver, StatusKeys.PANEL, if (on) 1 else 0) } catch (_: Throwable) { false }
            if (!ok) {
                Toast.makeText(this, "Allow \"Modify system settings\" for this app, then try again", Toast.LENGTH_LONG).show()
                sw.setChecked(!on, animate = true, notify = false)
            }
        }
        box.addView(sw)
        return box
    }

    private fun row(e: Entry): View {
        val live = e.target != null
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setOnClickListener {
                if (e.target != null) try {
                    startActivity(Intent(this@SystemUiActivity, e.target))
                } catch (_: android.content.ActivityNotFoundException) {
                    Toast.makeText(this@SystemUiActivity, "Reboot once to finish the update", Toast.LENGTH_LONG).show()
                }
                else Toast.makeText(this@SystemUiActivity, "${e.title}: coming soon", Toast.LENGTH_SHORT).show()
            }
            pressScale()
        }
        val badge = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(e.c1, e.c2))
                .apply { cornerRadius = dp(14).toFloat() }
            alpha = if (live) 1f else 0.72f
        }
        badge.addView(SysGlyph(this, e.kind), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        row.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)))

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = e.title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        texts.addView(TextView(this).apply {
            text = e.sub
            textSize = 12f
            setTextColor(pal.sub)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, wrapH(), 1f).apply { leftMargin = dp(14); rightMargin = dp(10) })

        if (live) row.addView(SysGlyph(this, "chevron", pal.sub), LinearLayout.LayoutParams(dp(18), dp(18)))
        else row.addView(TextView(this).apply {
            text = "Soon"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.sub)
            background = rounded(if (pal.night) 0x26FFFFFF else 0x14000000, 100)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun wrapH() = ViewGroup.LayoutParams.WRAP_CONTENT
}
