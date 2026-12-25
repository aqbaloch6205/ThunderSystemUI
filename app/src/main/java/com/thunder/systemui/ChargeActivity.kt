package com.thunder.systemui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import com.thunder.systemui.hook.ChargeArt

/** Charging animation page: on / off, a looping preview, a full screen preview and the style grid. */
class ChargeActivity : Activity() {
    private lateinit var pal: Pal
    private var cur = ChargeArt.PARTICLES
    private val chips = ArrayList<View>()
    private lateinit var preview: Stage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        val night = isNight(this)
        pal = Pal(night)
        cur = StatusKeys.int(contentResolver, ChargeArt.KEY_STYLE, ChargeArt.PARTICLES).coerceIn(0, ChargeArt.NAMES.size - 1)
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

        col.addView(label("THUNDER OS", 12f, pal.accent, true).apply { letterSpacing = 0.18f; setPadding(dp(4), dp(20), 0, 0) })
        col.addView(label("Charging", 34f, pal.text, true).apply { setPadding(dp(4), 0, 0, 0) })
        col.addView(label("Shown for a few seconds when the charger is plugged in", 14f, pal.sub, false).apply {
            setPadding(dp(4), dp(2), 0, dp(16))
        })

        preview = Stage(this, cur, loop = true)
        preview.setOnClickListener { fullPreview() }
        col.addView(preview, LinearLayout.LayoutParams(full, dp(420)))
        col.addView(label("Tap the preview to see it full screen", 12f, pal.sub, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(14))
        })

        col.addView(switchCard(), LinearLayout.LayoutParams(full, wrap))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@ChargeActivity, night, 28)
            setPadding(dp(12), dp(16), dp(12), dp(12))
        }
        grid.addView(label("Style", 16f, pal.text, true).apply { setPadding(dp(8), 0, 0, dp(10)) })
        var row: LinearLayout? = null
        for (i in ChargeArt.NAMES.indices) {
            if (i == 16) grid.addView(label("S Tier \u2726 Premium", 16f, pal.text, true).apply { setPadding(dp(8), dp(18), 0, 0) })
            if (i % 4 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row, LinearLayout.LayoutParams(full, wrap).apply { topMargin = if (i == 0) 0 else dp(10) })
            }
            row?.addView(chip(i), LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        col.addView(grid, LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })

        if (StatusKeys.int(contentResolver, StatusKeys.BRIDGE_VER, 0) != StatusKeys.VERSION) {
            col.addView(label("SystemUI is still running older code. Restart it once (tap here, then Restart SystemUI) or reboot.", 13f, pal.accent, true).apply {
                background = FrostDrawable(this@ChargeActivity, night, 28)
                setPadding(dp(20), dp(16), dp(20), dp(16))
                setOnClickListener { startActivity(Intent(this@ChargeActivity, StatusBarActivity::class.java)) }
            }, LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        }

        setContentView(root)
        barsFor(night)
    }

    private fun label(s: String, size: Float, color: Int, bold: Boolean) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun switchCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@ChargeActivity, pal.night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        card.addView(label("Charging animation", 16f, pal.text, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (pal.night) 0x66FFFFFF else 0x40000000
        sw.setChecked(StatusKeys.int(contentResolver, ChargeArt.KEY_ON, 1) != 0, animate = false, notify = false)
        sw.onChange = { on -> if (!put(ChargeArt.KEY_ON, if (on) 1 else 0)) sw.setChecked(!on, animate = true, notify = false) }
        card.addView(sw)
        return card
    }

    private fun chip(id: Int): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val thumb = Stage(this, id, loop = false)
        val name = label(ChargeArt.NAMES[id], 11f, pal.text, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(4), 0, 0)
        }
        box.addView(thumb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))
        box.addView(name)
        thumb.selectedColor = pal.accent
        thumb.isSelected = id == cur
        chips.add(thumb)
        box.setOnClickListener {
            if (put(ChargeArt.KEY_STYLE, id)) {
                cur = id
                chips.forEachIndexed { i, v -> v.isSelected = i == id; v.invalidate() }
                preview.show(id)
            }
        }
        box.pressScale()
        return box
    }

    private fun fullPreview() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val stage = Stage(this, cur, loop = true, full = true)
        stage.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(stage)
        dialog.show()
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

    /**
     * A small copy of the screen running the real drawing code: the art is laid out at screen size and scaled down.
     * loop = plays again and again; otherwise one still frame (the style grid).
     */
    private class Stage(ctx: Context, style: Int, private val loop: Boolean, private val full: Boolean = false) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val screenW = resources.displayMetrics.widthPixels
        private val screenH = resources.displayMetrics.heightPixels
        private var art = ChargeArt(ctx, style).also { it.layout(screenW, screenH) }
        private var born = SystemClock.uptimeMillis()
        private val frame = Path()
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
        var selectedColor = 0

        fun show(id: Int) {
            art = ChargeArt(context, id).also { it.layout(screenW, screenH) }
            born = SystemClock.uptimeMillis()
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            // big preview: a whole phone screen; grid: cropped around the middle of the animation
            val scale: Float
            val boxW: Float
            if (loop) {
                scale = minOf(w / screenW, h / screenH)
                boxW = screenW * scale
            } else {
                scale = w / screenW
                boxW = w
            }
            val boxH = if (loop) screenH * scale else h
            val left = (w - boxW) / 2f
            val top = (h - boxH) / 2f
            val radius = if (full) 0f else (if (loop) 26f else 16f) * d
            frame.reset()
            frame.addRoundRect(left, top, left + boxW, top + boxH, radius, radius, Path.Direction.CW)
            c.save()
            c.clipPath(frame)
            c.drawColor(if (full) Color.BLACK else 0xFF0A0F1A.toInt())
            c.translate(left, if (loop) top else h * 0.45f - screenH * 0.43f * scale)
            c.scale(scale, scale)
            var t = 3.2f
            var out = 0f
            if (loop) {
                t = ((SystemClock.uptimeMillis() - born) % 5600L) / 1000f
                out = ((t - 4.8f) / 0.75f).coerceIn(0f, 1f)
            }
            art.draw(c, t, out)
            c.restore()
            if (isSelected) {
                ring.color = selectedColor
                ring.strokeWidth = 2.5f * d
                c.drawRoundRect(left + d, top + d, left + boxW - d, top + boxH - d, radius, radius, ring)
            }
            if (loop && isShown) postInvalidateOnAnimation()
        }
    }
}
