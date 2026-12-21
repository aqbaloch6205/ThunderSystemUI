package com.thunder.systemui

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
 * Quick settings page (opened from the System UI list).
 * Thunder shade: `thunder_skin` (Settings.System, default 1). On = the stock shade is dressed in the Thunder glass look (hook/ThunderSkin.kt),
 * the stock shade itself (gestures, lock screen, heads-up, blur) is untouched. Off = the stock look.
 * `thunder_shade_single` (default 1): 1 = one panel (quick settings on top, notifications below), 0 = split (notifications left, quick settings right).
 * SystemUI reads both live, no restart.
 */
class QuickSettingsActivity : Activity() {
    private lateinit var pal: Pal
    private var curStyle = QsStyles.VIVO
    private val chips = ArrayList<View>()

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
            "On: the shade and quick settings get the Thunder frosted glass look. Off: the stock look. Pulling, lock screen and heads-up always stay stock.",
            StatusKeys.int(contentResolver, StatusKeys.SKIN, 1) != 0,
            StatusKeys.SKIN
        ), LinearLayout.LayoutParams(full, wrap))

        col.addView(toggleCard(
            "Single shade",
            "On: one panel, quick settings on top and notifications below. Off: split, a pull from the left half opens only notifications, a pull from the right half opens only quick settings.",
            StatusKeys.int(contentResolver, StatusKeys.SHADE_SINGLE, 1) != 0,
            StatusKeys.SHADE_SINGLE
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        curStyle = QsStyles.clamp(StatusKeys.int(contentResolver, StatusKeys.QS_STYLE, QsStyles.VIVO))
        col.addView(styleCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Liquid glass",
            "On: tiles, cards and sliders get the AGSL glass shine. Off: plain frosted.",
            StatusKeys.int(contentResolver, StatusKeys.QS_GLASS, 1) != 0,
            StatusKeys.QS_GLASS
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Liquid glass panel",
            "Glass light over the whole panel and a lighter tint behind it.",
            StatusKeys.int(contentResolver, StatusKeys.QS_PANEL_GLASS, 0) != 0,
            StatusKeys.QS_PANEL_GLASS
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(colorCard("Enabled tile colour", StatusKeys.QS_ON_COLOR,
            longArrayOf(0, 0xFF2F6BFF, 0xFF30B85A, 0xFF7C5CFF, 0xFFFF4F8B, 0xFFFF8A1F, 0xFF12B5C9, 0xFFFFFFFF)),
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        col.addView(colorCard("Enabled icon colour", StatusKeys.QS_ON_ICON,
            longArrayOf(0, 0xFFFFFFFF, 0xFF14171F, 0xFF2F6BFF, 0xFF30B85A, 0xFFFF4F8B, 0xFFFF8A1F, 0xFFFFD60A)),
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Show tile titles",
            "On: the name sits under every small tile. Off: icons only (big tiles always show their name).",
            StatusKeys.int(contentResolver, StatusKeys.QS_TITLES, 1) != 0,
            StatusKeys.QS_TITLES
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Big Wi-Fi and data tiles",
            "On: Wi-Fi and mobile data are two big tiles on top, like the vivo control centre. Off: normal small tiles.",
            StatusKeys.int(contentResolver, StatusKeys.QS_BIG_TOP, 1) != 0,
            StatusKeys.QS_BIG_TOP
        ) { on -> QsStyles.applyBigTop(contentResolver, on) }, LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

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

    /** A row of colour dots; the first one (with "A") = automatic. */
    private fun colorCard(title: String, key: String, colors: LongArray): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@QuickSettingsActivity, pal.night, 28)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, dp(12))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dots = ArrayList<TextView>()
        fun paint() {
            val cur = StatusKeys.int(contentResolver, key, 0)
            for ((i, dot) in dots.withIndex()) {
                val c = colors[i].toInt()
                dot.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (c == 0) 0x40808080 else c)
                    setStroke(dp(if (c == cur) 3 else 1), if (c == cur) pal.accent else 0x66808080)
                }
            }
        }
        for (v in colors) {
            val dot = TextView(this).apply {
                gravity = Gravity.CENTER
                text = if (v == 0L) "A" else ""
                setTextColor(pal.text)
                setOnClickListener { if (put(key, v.toInt())) paint() }
            }
            dots.add(dot)
            val cell = FrameLayout(this)
            cell.addView(dot, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            row.addView(cell, LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        paint()
        box.addView(row)
        return box
    }

    private fun toggleCard(title: String, sub: String, checked: Boolean, key: String, after: ((Boolean) -> Unit)? = null): LinearLayout {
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
            if (!put(key, if (on) 1 else 0)) sw.setChecked(!on, animate = true, notify = false) else after?.invoke(on)
        }
        box.addView(sw)
        return box
    }

    /** The "Tile style" card: a preview chip per style, tap = apply (live, no restart). */
    private fun styleCard(): LinearLayout {
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@QuickSettingsActivity, pal.night, 28)
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        box.addView(TextView(this).apply {
            text = "Tile style"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, 0)
        })
        box.addView(TextView(this).apply {
            text = "Quick settings tiles in the shade and in the tile editor. The editor follows the style you pick."
            textSize = 12f
            setTextColor(pal.sub)
            setPadding(dp(4), dp(2), 0, dp(10))
        })
        var row: LinearLayout? = null
        for (i in 0 until QsStyles.COUNT) {
            if (i % 4 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(row, LinearLayout.LayoutParams(full, wrap).apply { topMargin = if (i == 0) 0 else dp(8) })
            }
            val chip = StyleChip(i)
            chip.setOnClickListener {
                if (put(StatusKeys.QS_STYLE, i)) { curStyle = i; for (c in chips) c.invalidate() }
            }
            chip.pressScale()
            chips.add(chip)
            row?.addView(chip, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        return box
    }

    /** One style: a dark mini panel with an off and an on tile drawn by the same code the shade uses ([QsStyles.drawPlate]), and the name. */
    private inner class StyleChip(private val id: Int) : View(this@QuickSettingsActivity) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12f * resources.displayMetrics.scaledDensity
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val r = RectF()

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (92f * d).toInt())

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val sel = curStyle == id
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(pal.chip, pal.accent, 0.28f) else pal.chip
            c.drawRoundRect(r, 16f * d, 16f * d, p)
            if (sel) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 2f * d; p.color = pal.accent
                r.set(d, d, w - d, h - d)
                c.drawRoundRect(r, 15f * d, 15f * d, p)
            }
            val panel = RectF(6f * d, 6f * d, w - 6f * d, 6f * d + 54f * d)
            p.style = Paint.Style.FILL; p.color = 0xFF2B303B.toInt()
            c.drawRoundRect(panel, 12f * d, 12f * d, p)
            val ps = 26f * d
            val gap = 8f * d
            val x0 = panel.centerX() - ps - gap / 2f
            for (i in 0..1) {
                val on = i == 1
                val acc = QsStyles.accent(if (on) "cell" else "wifi")
                val pr = RectF(x0 + i * (ps + gap), panel.centerY() - ps / 2f, x0 + i * (ps + gap) + ps, panel.centerY() + ps / 2f)
                if (id == QsStyles.THUNDER) {
                    // the old glass box: icon and a name bar inside
                    p.style = Paint.Style.FILL; p.color = QsStyles.fill(id, on, acc)
                    c.drawRoundRect(pr, 8f * d, 8f * d, p)
                    p.color = QsStyles.ink(id, on, acc)
                    c.drawCircle(pr.centerX(), pr.centerY() - 3f * d, 3f * d, p)
                    c.drawRoundRect(RectF(pr.centerX() - 6f * d, pr.bottom - 8f * d, pr.centerX() + 6f * d, pr.bottom - 6f * d), d, d, p)
                } else {
                    QsStyles.drawPlate(c, pr, id, on, acc, d, p)
                    p.style = Paint.Style.FILL; p.color = QsStyles.ink(id, on, acc)
                    c.drawCircle(pr.centerX(), pr.centerY(), 3.4f * d, p)
                }
            }
            tp.color = pal.text
            c.drawText(QsStyles.NAMES[id], w / 2f, h - 11f * d, tp)
        }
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
