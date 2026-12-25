package com.thunder.systemui

import com.thunder.systemui.hook.ThunderGlyphs

import android.app.Activity
import android.view.animation.OvershootInterpolator
import android.view.animation.DecelerateInterpolator
import android.graphics.drawable.GradientDrawable
import android.animation.ValueAnimator
import android.animation.ArgbEvaluator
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
            "Thunder power menu",
            "On: glass power slider, drag up to restart, down to power off. Off: the stock menu.",
            StatusKeys.int(contentResolver, "thunder_power_menu", 1) != 0,
            "thunder_power_menu"
        ), LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = dp(12) })

        col.addView(toggleCard(
            "Single shade",
            "On: one panel, quick settings on top and notifications below. Off: split, a pull from the left half opens only notifications, a pull from the right half opens only quick settings.",
            StatusKeys.int(contentResolver, StatusKeys.SHADE_SINGLE, 1) != 0,
            StatusKeys.SHADE_SINGLE
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(choiceCard("QS open motion", StatusKeys.QS_MOTION, 2, arrayOf(
            "Off" to "The sheet slides down",
            "Fly in" to "Tiles and cards fly in from your finger",
            "Water drop" to "The panel pours down and follows your finger",
            "Bloom" to "Comes into focus with blur and fade",
            "Cascade" to "A soft blurred wave from the top",
            "Ripple" to "Rings of water spread from your finger",
            "Vortex" to "Unwinds out of a swirl",
            "Shutters" to "Glass slats slide in one by one",
            "Pixels" to "Blocks sharpen into the panel"
        )), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(choiceCard("Tile tap effect", StatusKeys.QS_TAP, 1, arrayOf(
            "Off" to "No effect",
            "Water drop" to "Rings from your finger, neighbours ripple",
            "Liquid" to "The tile fills with a wave",
            "Light" to "A streak of light crosses it",
            "Sparks" to "Sparks burst inside the tile",
            "Radar" to "A beam sweeps around",
            "Mix" to "A different one on every tap"
        )), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        curStyle = QsStyles.clamp(StatusKeys.int(contentResolver, StatusKeys.QS_STYLE, QsStyles.VIVO))
        col.addView(styleCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(iconCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Liquid glass",
            "On: tiles, cards and sliders get the AGSL glass shine. Off: plain frosted.",
            StatusKeys.int(contentResolver, StatusKeys.QS_GLASS, 1) != 0,
            StatusKeys.QS_GLASS
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Liquid glass panel",
            "On: real glass (the screen behind is blurred and bent through every tile). Off: the normal look.",
            StatusKeys.int(contentResolver, StatusKeys.QS_PANEL_GLASS, 0) != 0,
            StatusKeys.QS_PANEL_GLASS
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        col.addView(toggleCard(
            "Curved glass",
            "On: curved lens edge with a carved centre (clean white light). Off: standard Thunder glass. Needs Liquid glass on.",
            StatusKeys.int(contentResolver, StatusKeys.QS_GLASS_TYPE, 0) == 1,
            StatusKeys.QS_GLASS_TYPE
        ), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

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

        for ((key, title, sub, def) in listOf(
            Note("thunder_notif_frost", "Frosted notification cards", "On: milky blurred glass. Off: clear glass like the panel.", 0),
            Note("thunder_notif_split", "Separate cards when expanded", "On: every notification of an open group is its own card. Off: one card with hairlines.", 1),
            Note("thunder_notif_page", "Full page notifications", "Swipe up on a long list to give it the whole shade, swipe down at its start to bring the tiles back.", 1)
        )) col.addView(toggleCard(title, sub, StatusKeys.int(contentResolver, key, def) != 0, key),
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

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

    private data class Note(val key: String, val title: String, val sub: String, val def: Int)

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
    /** v171: one row per choice (open motion, tap effect). */
    private fun choiceCard(heading: String, key: String, def: Int, names: Array<Pair<String, String>>): LinearLayout {
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@QuickSettingsActivity, pal.night, 28)
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        box.addView(TextView(this).apply {
            text = heading
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, dp(6))
        })
        var cur = StatusKeys.int(contentResolver, key, def).coerceIn(0, names.size - 1)
        val rows = ArrayList<(Boolean, Boolean) -> Unit>()
        val colors = ArgbEvaluator()
        fun mix(t: Float, from: Int, to: Int) = colors.evaluate(t, from, to) as Int
        for (i in names.indices) {
            val plate = GradientDrawable().apply { cornerRadius = dp(18).toFloat() }
            val title = TextView(this).apply {
                text = names[i].first
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
            }
            val sub = TextView(this).apply {
                text = names[i].second
                textSize = 12f
            }
            val words = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(sub)
            }
            val tick = TextView(this).apply {
                text = "\u2713"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(-1)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = plate
                setPadding(dp(16), dp(12), dp(16), dp(12))
                addView(words, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(tick)
            }
            // t: 0 = plain row, 1 = blue row
            var t = if (i == cur) 1f else 0f
            var run: ValueAnimator? = null
            fun draw(v: Float) {
                t = v
                val on = v.coerceIn(0f, 1f)
                plate.setColor(mix(on, pal.accent and 0x00FFFFFF, pal.accent or (0xFF shl 24)))
                title.setTextColor(mix(on, pal.text, -1))
                sub.setTextColor(mix(on, pal.sub, 0xD9FFFFFF.toInt()))
                words.translationX = dp(4) * v
                tick.alpha = on
                tick.scaleX = v; tick.scaleY = v
            }
            draw(t)
            rows.add { on, bounce ->
                run?.cancel()
                run = ValueAnimator.ofFloat(t, if (on) 1f else 0f).apply {
                    duration = if (on) 360L else 220L
                    interpolator = if (on) OvershootInterpolator(2f) else DecelerateInterpolator()
                    addUpdateListener { draw(it.animatedValue as Float) }
                    start()
                }
                if (bounce) {
                    row.scaleX = 0.95f; row.scaleY = 0.95f
                    row.animate().scaleX(1f).scaleY(1f).setDuration(380L).setInterpolator(OvershootInterpolator(3f)).start()
                }
            }
            row.setOnClickListener {
                if (i != cur && put(key, i)) {
                    rows[cur](false, false)
                    cur = i
                    rows[i](true, true)
                }
            }
            box.addView(row, LinearLayout.LayoutParams(full, wrap).apply { topMargin = if (i == 0) 0 else dp(4) })
        }
        return box
    }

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
        for ((k, i) in QsStyles.ORDER.withIndex()) {
            if (k % 4 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(row, LinearLayout.LayoutParams(full, wrap).apply { topMargin = if (k == 0) 0 else dp(8) })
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
                QsStyles.onColor = 0
                QsStyles.drawPlate(c, pr, id, on, acc, d, p)
                p.style = Paint.Style.FILL; p.color = QsStyles.ink(id, on, acc)
                c.drawCircle(pr.centerX(), pr.centerY(), 3.4f * d, p)
            }
            tp.color = pal.text
            c.drawText(QsStyles.NAMES[id], w / 2f, h - 11f * d, tp)
        }
    }

    /** The "Icon style" card: live previews drawn by the shade's own icon code. */
    private fun iconCard(): LinearLayout {
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@QuickSettingsActivity, pal.night, 28)
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        box.addView(TextView(this).apply {
            text = "Icon style"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, dp(10))
        })
        var cur = StatusKeys.int(contentResolver, "thunder_qs_icon_style", ThunderGlyphs.SOLID)
        val all = ArrayList<View>()
        var row: LinearLayout? = null
        for (i in ThunderGlyphs.STYLE_NAMES.indices) {
            if (i % 3 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(row, LinearLayout.LayoutParams(full, wrap).apply { topMargin = if (i == 0) 0 else dp(8) })
            }
            val chip = object : View(this@QuickSettingsActivity) {
                private val d = resources.displayMetrics.density
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (76f * d).toInt())
                override fun onDraw(c: Canvas) {
                    p.color = if (cur == i) 0xFF3D4A75.toInt() else 0xFF2B303B.toInt()
                    c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 16f * d, 16f * d, p)
                    for ((k, n) in arrayOf("wifi", "torch", "plane").withIndex())
                        ThunderGlyphs.draw(c, n, true, width * (0.22f + 0.28f * k), 28f * d, 24f * d, -1, i)
                    p.color = -1; p.textAlign = Paint.Align.CENTER; p.textSize = 12f * d
                    c.drawText(ThunderGlyphs.STYLE_NAMES[i], width / 2f, height - 12f * d, p)
                }
            }
            chip.setOnClickListener {
                if (put("thunder_qs_icon_style", i)) { cur = i; for (v in all) v.invalidate() }
            }
            chip.pressScale()
            all.add(chip)
            row?.addView(chip, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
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
