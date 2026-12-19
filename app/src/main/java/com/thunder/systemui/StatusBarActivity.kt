package com.thunder.systemui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * "Status bar" page (opened from the Status bar card in Thunder Styles). Tap a tile = pick it; the value goes to
 * Settings.System where SystemUI reads it live. The preview stays at the top (it does not scroll) and plays a signal
 * that goes up and down; the floating Signal / Wi-Fi switch at the bottom picks which list is shown.
 */
class StatusBarActivity : Activity() {
    private lateinit var pal: Pal
    private var night = false
    private var signalStyle = SignalArt.STOCK
    private var wifiStyle = SignalArt.STOCK
    private var dimEmpty = true
    private var previewDark = true
    private var tab = 0 // 0 = signal, 1 = Wi-Fi, 2 = data, 3 = battery, 4 = layout, 5 = IMS
    private var dataStyle = DataArt.THUNDER
    private lateinit var pData: DataBadgeView
    private lateinit var pIms: ImsPreviewView
    private var imsStyle = ImsArt.STOCK
    private val imsTiles = ArrayList<View>()
    private val dataTiles = ArrayList<View>()
    private val dataLabels = listOf("5G", "4G", "LTE", "H+", "H", "E")
    private var dataBase = "5G"
    private var labelMode = DataArt.LABEL_ROM
    private var dataGridBox: View? = null
    private lateinit var labelNote: TextView
    private var stacked = false
    private var speedOn = false
    private lateinit var pSpeed: SpeedPreviewView

    private lateinit var previewBar: FrameLayout
    private lateinit var pSignal: StatusIconView
    private lateinit var pWifi: StatusIconView
    private lateinit var pBattery: BatteryView
    private var batteryStyle = BatteryArt.THUNDER
    private var batteryPercent = true
    private var batteryPin = true
    private var pinCard: View? = null
    private var charge = 100
    private lateinit var pClock: TextView
    private lateinit var demoNote: TextView
    private var dualIcon: StatusIconView? = null
    private lateinit var applyBox: View
    private val tiles = ArrayList<StyleTile>()

    private val handler = Handler(Looper.getMainLooper())
    private var step = 0
    private val tick = object : Runnable {
        override fun run() {
            // 0 1 2 3 4 3 2 1 ... so the bars visibly fill and empty
            val seq = intArrayOf(4, 3, 2, 1, 0, 1, 2, 3)
            val lv = seq[step % seq.size]
            pSignal.level = lv
            pWifi.level = seq[(step + 2) % seq.size]
            dataBase = dataLabels[(step / 3) % dataLabels.size]
            pData.label = DataArt.relabel(dataBase, labelMode)
            val act = step % 3 // 0 both arrows lit, 1 only down, 2 only up
            pSignal.oemLabel = pData.label
            pSignal.oemDown = act != 2
            pSignal.oemUp = act != 1
            if (stacked) pSignal.sim2 = seq[(step + 3) % seq.size]
            pIms.kind = (step / 2) % 4 // single, SIM 1, SIM 2, both
            charge = if (charge <= 10) 100 else charge - 10
            pBattery.level = charge
            pBattery.charging = (step / 8) % 2 == 1
            pBattery.fast = (step / 16) % 2 == 1
            step++
            handler.postDelayed(this, 750)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.oem_page_in, R.anim.oem_page_behind)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.oem_page_back_in, R.anim.oem_page_out)

        night = isNight(this)
        pal = Pal(night)
        previewDark = night
        signalStyle = StatusKeys.int(contentResolver, StatusKeys.SIGNAL_STYLE, SignalArt.THUNDER_SIGNAL).coerceIn(0, SignalArt.count(true) - 1)
        wifiStyle = StatusKeys.int(contentResolver, StatusKeys.WIFI_STYLE, SignalArt.THUNDER_WIFI).coerceIn(0, SignalArt.count(false) - 1)
        dataStyle = StatusKeys.int(contentResolver, StatusKeys.DATA_STYLE, DataArt.THUNDER).coerceIn(0, DataArt.count - 1)
        labelMode = StatusKeys.int(contentResolver, StatusKeys.DATA_LABEL, DataArt.LABEL_ROM).coerceIn(0, 2)
        imsStyle = StatusKeys.int(contentResolver, StatusKeys.IMS_STYLE, ImsArt.STOCK).coerceIn(0, ImsArt.count - 1)
        oemAdj = OemAdj.parse(try { Settings.System.getString(contentResolver, StatusKeys.OEM_ADJ) } catch (_: Throwable) { null })
        dimEmpty = StatusKeys.int(contentResolver, StatusKeys.DIM_EMPTY, 1) != 0
        speedOn = StatusKeys.int(contentResolver, StatusKeys.SPEED, 1) != 0
        stacked = StatusKeys.int(contentResolver, StatusKeys.DUAL_STACK, 1) != 0

        batteryStyle = StatusKeys.int(contentResolver, StatusKeys.BATTERY_STYLE, BatteryArt.THUNDER).coerceIn(0, BatteryArt.count - 1)
        batteryPercent = StatusKeys.int(contentResolver, StatusKeys.BATTERY_PERCENT, 1) != 0
        batteryPin = StatusKeys.int(contentResolver, StatusKeys.BATTERY_PIN, 1) != 0

        tab = savedInstanceState?.getInt("tab") ?: 0
        val full = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        val root = FrameLayout(this)
        root.addView(Aurora(this, night), FrameLayout.LayoutParams(full, full))
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(page, FrameLayout.LayoutParams(full, full))

        // fixed part: title + preview
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        head.addView(TextView(this).apply {
            text = "Status bar"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
            setPadding(dp(4), 0, 0, dp(10))
        })
        head.addView(previewCard(), LinearLayout.LayoutParams(full, wrap))
        page.addView(head, LinearLayout.LayoutParams(full, wrap))

        // scrolling part: one list at a time
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), dp(92)) // room for the floating switch
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
        // own box: the glass Segment switches clipChildren off on its parents, the list would draw over the preview
        val viewport = FrameLayout(this)
        viewport.addView(scroll, FrameLayout.LayoutParams(full, full))
        page.addView(viewport, LinearLayout.LayoutParams(full, 0, 1f))

        applyBox = applyCard()
        col.addView(applyBox, LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = dp(12) })
        val signalPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        signalPage.addView(dualCard(), LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = dp(12) })
        signalPage.addView(styleGrid(mobile = true), LinearLayout.LayoutParams(full, wrap))
        val batteryPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        batteryPage.addView(toggleCard("Show percentage", batteryPercent, StatusKeys.BATTERY_PERCENT) { batteryPercent = it }, LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = dp(12) })
        pinCard = toggleCard("Percentage inside battery", batteryPin, StatusKeys.BATTERY_PIN) { batteryPin = it }
        batteryPage.addView(pinCard, LinearLayout.LayoutParams(full, wrap).apply { bottomMargin = dp(12) })
        batteryPage.addView(batteryGrid(), LinearLayout.LayoutParams(full, wrap))
        batteryPage.addView(batteryEditor(this, pal) { applyPreview(); pBattery.requestLayout(); pBattery.invalidate() },
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        val layoutPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layoutPage.addView(barEditor(this, pal), LinearLayout.LayoutParams(full, wrap))
        val dataPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dataGridBox = dataGrid()
        dataPage.addView(dataGridBox, LinearLayout.LayoutParams(full, wrap))
        dataPage.addView(labelCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        dataPage.addView(oemAdjCard(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        dataPage.addView(toggleCard("Network speed", speedOn, StatusKeys.SPEED) { speedOn = it },
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        dataPage.addView(toggleCard("Hide speed when idle", StatusKeys.int(contentResolver, StatusKeys.SPEED_IDLE, 0) != 0, StatusKeys.SPEED_IDLE) {},
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        val imsPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        imsPage.addView(imsGrid(), LinearLayout.LayoutParams(full, wrap))
        imsPage.addView(toggleCard("One call icon only", StatusKeys.int(contentResolver, StatusKeys.IMS_ONE, 1) != 0, StatusKeys.IMS_ONE) {},
            LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        imsPage.addView(imsNote(), LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(12) })
        val grids = listOf(signalPage, styleGrid(mobile = false), dataPage, batteryPage, layoutPage, imsPage)
        grids.forEachIndexed { i, g ->
            g.visibility = if (i == tab) View.VISIBLE else View.GONE
            col.addView(g, LinearLayout.LayoutParams(full, wrap))
        }
        val dimBox = dimCard() // signal / Wi-Fi only
        dimBox.visibility = if (tab >= 2) View.GONE else View.VISIBLE
        col.addView(dimBox, LinearLayout.LayoutParams(full, wrap).apply { topMargin = dp(18) })
        col.addView(TextView(this).apply {
            text = "Thunder OS  ·  Powered by QcloudFx"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(pal.sub)
            setPadding(0, dp(18), 0, 0)
        })

        val tabs = Segment(this, listOf("Signal", "Wi-Fi", "Data", "Battery", "Layout", "IMS"), pal, icons = listOf(10, 11, 12, 13, 14, 15)) { i ->
            tab = i
            grids.forEachIndexed { k, g -> g.visibility = if (k == i) View.VISIBLE else View.GONE }
            dimBox.visibility = if (i >= 2) View.GONE else View.VISIBLE
            scroll.scrollTo(0, 0)
        }
        tabs.select(tab, notify = false)
        tabs.elevation = dp(10).toFloat()
        val float = FrameLayout.LayoutParams(dp(372), wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(16)
        }
        root.addView(tabs, float)

        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            page.setPadding(0, b.top, 0, b.bottom)
            float.bottomMargin = b.bottom + dp(16)
            tabs.layoutParams = float
            WindowInsets.CONSUMED
        }

        setContentView(root)
        barsFor(night)
        applyPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
        refreshApplyCard()
        refreshImsDiag()
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ---- preview ---------------------------------------------------------------------------------------------------

    private fun previewCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        previewBar = FrameLayout(this)
        pClock = TextView(this).apply {
            text = "9:41"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        previewBar.addView(pClock, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            leftMargin = dp(18)
        })
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pData = DataBadgeView(this)
        pIms = ImsPreviewView(this)
        pSignal = StatusIconView(this, true)
        pWifi = StatusIconView(this, false)
        pBattery = BatteryView(this)
        pSpeed = SpeedPreviewView(this)
        right.addView(pIms, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(13)).apply { rightMargin = dp(6) })
        right.addView(pSpeed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26)).apply { rightMargin = dp(4) })
        right.addView(pData, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(13)).apply { rightMargin = dp(3) })
        right.addView(pSignal, LinearLayout.LayoutParams(dp(18), dp(13)).apply { rightMargin = dp(8) })
        right.addView(pWifi, LinearLayout.LayoutParams(dp(18), dp(13)).apply { rightMargin = dp(10) })
        right.addView(pBattery, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        previewBar.addView(right, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(18)
        })
        previewBar.clipToOutline = true
        previewBar.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(20).toFloat())
        }
        card.addView(previewBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        demoNote = TextView(this).apply {
            text = "Dual SIM demo: this phone does not have two SIMs ready"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(pal.sub)
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(demoNote, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val seg = Segment(this, listOf("Dark", "Light"), pal, false) { i ->
            previewDark = i == 0
            applyPreview()
        }
        seg.select(if (previewDark) 0 else 1, notify = false)
        card.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(12) })
        return card
    }

    private fun applyPreview() {
        val bg = if (previewDark) 0xFF0B0D12.toInt() else 0xFFE9ECF2.toInt()
        val fg = if (previewDark) Color.WHITE else 0xFF11131A.toInt()
        previewBar.setBackgroundColor(bg)
        pClock.setTextColor(fg)
        pSignal.style = signalStyle
        dualIcon?.style = signalStyle
        pSignal.sim2 = if (stacked) (pSignal.sim2 ?: 2) else null
        demoNote.visibility = if (stacked && !twoSims()) View.VISIBLE else View.GONE
        pWifi.style = wifiStyle
        pData.style = dataStyle
        pIms.style = imsStyle
        pIms.color = fg
        pData.label = DataArt.relabel(dataBase, labelMode)
        pData.color = fg
        pSpeed.color = fg
        pSpeed.visibility = if (speedOn) View.VISIBLE else View.GONE
        // OEM look: the type and the arrows move onto the signal, the separate badge goes away
        pSignal.oem = true
        pSignal.oemStyle = dataStyle
        pSignal.oemAdj = oemAdj
        pSignal.layoutParams = (pSignal.layoutParams as LinearLayout.LayoutParams).apply {
            width = dp(28)
            height = dp(13)
        }
        pData.visibility = View.GONE
        labelNote.text = sample()
        pSignal.color = fg
        pWifi.color = fg
        pSignal.dimEmpty = dimEmpty
        pWifi.dimEmpty = dimEmpty
        pBattery.color = fg
        pBattery.style = batteryStyle
        pBattery.percent = batteryPercent
        pBattery.pin = batteryPin
        pinCard?.visibility = if (batteryPercent && BatteryArt.canPin(batteryStyle)) View.VISIBLE else View.GONE
        batteryTiles.forEach { it.invalidate() }
        tiles.forEach { it.invalidate() }
        dataTiles.forEach { it.invalidate() }
        imsTiles.forEach { it.invalidate() }
    }

    // ---- style pickers ---------------------------------------------------------------------------------------------

    private fun styleGrid(mobile: Boolean): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        for (styles in SignalArt.order(mobile).chunked(3)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 3) {
                val style = styles.getOrNull(k)
                val cell = if (style == null) View(this) else StyleTile(style, mobile).also { tiles += it }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(92), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            box.addView(row)
        }
        return box
    }

    private inner class StyleTile(val style: Int, val mobile: Boolean) : View(this@StatusBarActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        init {
            isClickable = true
            pressScale()
            setOnClickListener {
                if (put(if (mobile) StatusKeys.SIGNAL_STYLE else StatusKeys.WIFI_STYLE, style)) {
                    if (mobile) signalStyle = style else wifiStyle = style
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    applyPreview()
                }
            }
        }

        private val selected get() = style == (if (mobile) signalStyle else wifiStyle)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val sel = selected
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(pal.chip, pal.accent, if (night) 0.30f else 0.14f) else pal.chip
            c.drawRoundRect(r, dp(20).toFloat(), dp(20).toFloat(), p)
            if (sel) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2).toFloat()
                p.color = pal.accent
                r.inset(dp(1).toFloat(), dp(1).toFloat())
                c.drawRoundRect(r, dp(19).toFloat(), dp(19).toFloat(), p)
            }
            val iw = dp(35).toFloat()
            val ih = dp(35) * SignalArt.BOX_H / SignalArt.BOX_W
            c.save()
            c.translate((w - iw) / 2f, dp(22).toFloat())
            // with stacking on, every signal tile shows how its own stack looks
            if (mobile && stacked) SignalArt.drawStacked(c, style, 3, 2, iw, ih, pal.text, true, p)
            else SignalArt.draw(c, style, mobile, 3, iw, ih, pal.text, true, p)
            c.restore()
            p.style = Paint.Style.FILL
            p.color = if (sel) pal.accent else pal.sub
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(12).toFloat() * (resources.configuration.fontScale.coerceAtMost(1.2f))
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            c.drawText(SignalArt.name(style, mobile), w / 2f, h - dp(14).toFloat(), p)
        }
    }

    // ---- data (network type badge) ---------------------------------------------------------------------------------

    private fun dataGrid(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        for (styles in (0 until DataArt.count).chunked(3)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 3) {
                val style = styles.getOrNull(k)
                val cell = if (style == null) View(this) else DataTile(style).also { dataTiles += it }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(92), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            box.addView(row)
        }
        return box
    }

    private inner class DataTile(val style: Int) : View(this@StatusBarActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        init {
            isClickable = true
            pressScale()
            setOnClickListener {
                if (put(StatusKeys.DATA_STYLE, style)) {
                    dataStyle = style
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    applyPreview()
                }
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val sel = style == dataStyle
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(pal.chip, pal.accent, if (night) 0.30f else 0.14f) else pal.chip
            c.drawRoundRect(r, dp(20).toFloat(), dp(20).toFloat(), p)
            if (sel) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2).toFloat()
                p.color = pal.accent
                r.inset(dp(1).toFloat(), dp(1).toFloat())
                c.drawRoundRect(r, dp(19).toFloat(), dp(19).toFloat(), p)
            }
            // Stock has no art of its own on the page: the tile shows a plain badge
            val art = if (style == DataArt.STOCK) 1 else style
            val bh = dp(18).toFloat()
            val bw = DataArt.width(art, "5G", bh, p)
            c.save()
            c.translate((w - bw) / 2f, dp(20).toFloat())
            DataArt.draw(c, art, "5G", bw, bh, pal.text, p)
            c.restore()
            p.style = Paint.Style.FILL
            p.xfermode = null
            p.textSkewX = 0f
            p.strokeWidth = 0f
            p.color = if (sel) pal.accent else pal.sub
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(12).toFloat() * (resources.configuration.fontScale.coerceAtMost(1.2f))
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            c.drawText(DataArt.name(style), w / 2f, h - dp(14).toFloat(), p)
        }
    }

    // ---- IMS call icon (VoLTE / VoNR / VoWiFi) ----------------------------------------------------------------------

    private fun imsGrid(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        for (styles in (0 until ImsArt.count).chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 2) {
                val style = styles.getOrNull(k)
                val cell = if (style == null) View(this) else ImsTile(style).also { imsTiles += it }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(104), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            box.addView(row)
        }
        return box
    }

    private var imsDiag: TextView? = null

    private fun imsNote(): View {
        val box = sectionCard("One SIM, SIM 1, SIM 2, both",
            "The ROM shows two call icons: the old VOLTE icon next to the signal and a second one (HD) further left. " +
                "With \"One call icon only\" on, your style takes the place of the VOLTE icon next to the signal (one per SIM, with the SIM number " +
                "when two SIMs are in) and the second icon is hidden. Off: both icons get the style. " +
                "Stock changes nothing. The preview above runs through one SIM, SIM 1, SIM 2 and both.")
        imsDiag = TextView(this).apply {
            textSize = 11.5f
            setTextColor(pal.sub)
            typeface = Typeface.MONOSPACE
        }
        box.addView(imsDiag)
        refreshImsDiag()
        return box
    }

    /** What SystemUI found (written by ImsHub): shown so a "still two icons" can be told at a glance. */
    private fun refreshImsDiag() {
        val t = try { Settings.System.getString(contentResolver, StatusKeys.IMS_DIAG) } catch (_: Throwable) { null }
        imsDiag?.text = if (t.isNullOrEmpty()) "SystemUI: no report yet (pick a style and restart SystemUI once)" else "SystemUI: $t"
    }

    private inner class ImsTile(val style: Int) : View(this@StatusBarActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        init {
            isClickable = true
            pressScale()
            setOnClickListener {
                if (put(StatusKeys.IMS_STYLE, style)) {
                    imsStyle = style
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    applyPreview()
                }
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val sel = style == imsStyle
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(pal.chip, pal.accent, if (night) 0.30f else 0.14f) else pal.chip
            c.drawRoundRect(r, dp(20).toFloat(), dp(20).toFloat(), p)
            if (sel) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2).toFloat()
                p.color = pal.accent
                r.inset(dp(1).toFloat(), dp(1).toFloat())
                c.drawRoundRect(r, dp(19).toFloat(), dp(19).toFloat(), p)
            }
            // Stock has no art of its own on the page: the tile shows the VoLTE look
            val ih = dp(20).toFloat()
            val one = ImsArt.aspect(style, ImsArt.TECH_LTE, ImsArt.SIM1) * ih
            val both = ImsArt.aspect(style, ImsArt.TECH_LTE, ImsArt.DUAL) * ih
            val gap = dp(14).toFloat()
            var x = (w - (one + gap + both)) / 2f
            c.save(); c.translate(x, dp(18).toFloat()); ImsArt.draw(c, style, ImsArt.TECH_LTE, ImsArt.SIM1, ih, pal.text, p); c.restore()
            x += one + gap
            c.save(); c.translate(x, dp(18).toFloat()); ImsArt.draw(c, style, ImsArt.TECH_LTE, ImsArt.DUAL, ih, pal.text, p); c.restore()
            p.style = Paint.Style.FILL
            p.xfermode = null
            p.textSkewX = 0f
            p.strokeWidth = 0f
            p.color = if (sel) pal.accent else pal.sub
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(12).toFloat() * (resources.configuration.fontScale.coerceAtMost(1.2f))
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            c.drawText(ImsArt.name(style), w / 2f, h - dp(14).toFloat(), p)
        }
    }

    // ---- 2G / 3G names ---------------------------------------------------------------------------------------------

    private fun sample(): String {
        val s = listOf("E", "H", "H+", "LTE").joinToString("  ·  ") { DataArt.relabel(it, labelMode) }
        return when (labelMode) {
            DataArt.LABEL_NUMBERS -> "E · H · H+ · LTE are shown as:  $s"
            DataArt.LABEL_LETTERS -> "2G · 3G · 3G+ · 4G are shown as:  " + listOf("2G", "3G", "3G+", "4G").joinToString("  ·  ") { DataArt.relabel(it, labelMode) }
            else -> "Names stay as the ROM and the operator report them"
        }
    }

    private fun sectionCard(title: String, sub: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        box.addView(TextView(this).apply {
            text = sub
            textSize = 12.5f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, dp(12))
        })
        return box
    }

    private var oemAdj = OemAdj()

    /** Size and position of the type (4G) and of the arrows on the signal, each on its own. Saved when the finger lifts. */
    private fun oemAdjCard(): View {
        oemAdj = OemAdj.parse(try { Settings.System.getString(contentResolver, StatusKeys.OEM_ADJ) } catch (_: Throwable) { null })
        val box = sectionCard("Type and arrows", "Make the network type and the arrows bigger, smaller or move them")
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(body)
        fun save(v: OemAdj) {
            oemAdj = v
            val ok = try { Settings.System.putString(contentResolver, StatusKeys.OEM_ADJ, v.encode()) } catch (_: Throwable) { false }
            if (!ok) Toast.makeText(this, "Allow \"Modify system settings\", then try again", Toast.LENGTH_LONG).show()
            applyPreview()
        }
        fun build() {
            body.removeAllViews()
            fun slider(name: String, min: Int, max: Int, now: Int, show: (Int) -> String, set: (Int) -> OemAdj) {
                val t = TextView(this).apply { text = "$name: ${show(now)}"; textSize = 14f; setTextColor(pal.text); setPadding(0, dp(10), 0, 0) }
                body.addView(t)
                body.addView(GlassSlider(this).apply {
                    accent = pal.accent
                    setOnTouchListener { v, _ -> v.parent.requestDisallowInterceptTouchEvent(true); false }
                    this.max = max - min
                    progress = now - min
                    setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(s: android.widget.SeekBar, p: Int, user: Boolean) { t.text = "$name: ${show(p + min)}" }
                        override fun onStartTrackingTouch(s: android.widget.SeekBar) {}
                        override fun onStopTrackingTouch(s: android.widget.SeekBar) = save(set(s.progress + min))
                    })
                })
            }
            val size = { v: Int -> "$v%" }
            val lr = { v: Int -> val d = v * OemAdj.UNIT; if (v < 0) "left ${-d} dp" else if (v > 0) "right $d dp" else "as is" }
            val ud = { v: Int -> val d = v * OemAdj.UNIT; if (v < 0) "up ${-d} dp" else if (v > 0) "down $d dp" else "as is" }
            val o = oemAdj
            val pm = OemAdj.POS_MAX
            body.addView(TextView(this).apply { text = "Network type (4G)"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text); setPadding(0, dp(4), 0, 0) })
            slider("Size", OemAdj.SIZE_MIN, OemAdj.SIZE_MAX, o.typeSize, size) { oemAdj.with(0, it) }
            slider("Left / right", -pm, pm, o.typeX, lr) { oemAdj.with(1, it) }
            slider("Up / down", -pm, pm, o.typeY, ud) { oemAdj.with(2, it) }
            body.addView(TextView(this).apply { text = "Arrows"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(pal.text); setPadding(0, dp(16), 0, 0) })
            slider("Size", OemAdj.SIZE_MIN, OemAdj.SIZE_MAX, o.arrowSize, size) { oemAdj.with(3, it) }
            slider("Left / right", -pm, pm, o.arrowX, lr) { oemAdj.with(4, it) }
            slider("Up / down", -pm, pm, o.arrowY, ud) { oemAdj.with(5, it) }
            body.addView(TextView(this).apply {
                text = "Reset"; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                setTextColor(pal.text); background = FrostDrawable(this@StatusBarActivity, night, 22); setPadding(0, dp(13), 0, dp(13))
                setOnClickListener { save(OemAdj()); build() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        build()
        return box
    }

    private fun labelCard(): View {
        val box = sectionCard("2G / 3G / 4G names", "Numbers (2G, 3G) or letters (E, H) for the slow networks")
        val seg = Segment(this, listOf("As ROM", "Numbers", "Letters"), pal) { i ->
            if (put(StatusKeys.DATA_LABEL, i)) {
                labelMode = i
                applyPreview()
            }
        }
        seg.select(labelMode, notify = false)
        box.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        labelNote = TextView(this).apply {
            textSize = 12.5f
            setTextColor(pal.sub)
            setPadding(dp(4), dp(10), 0, 0)
        }
        box.addView(labelNote)
        return box
    }

    // ---- SystemUI runs the code of the version it started with --------------------------------------------------------

    /**
     * SystemUI loads this app's icon code once and keeps it until SystemUI restarts, so after an update it can still
     * run the old copy (wrong icons, new styles missing). The bridge writes the version it loaded; when it is not this
     * one, this card shows up with a restart button.
     */
    private fun applyCard(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        box.addView(TextView(this).apply {
            text = "Status bar runs older code"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        box.addView(TextView(this).apply {
            text = "SystemUI loads the icon code once. Restart it to use this version and the new styles."
            textSize = 12.5f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, 0)
        })
        val btn = TextView(this).apply {
            text = "Restart SystemUI"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(pal.accent, 22)
            setPadding(dp(20), dp(11), dp(20), dp(11))
            isClickable = true
            pressScale()
            setOnClickListener { restartSystemUi() }
        }
        box.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        return box
    }

    private fun refreshApplyCard() {
        val loaded = StatusKeys.int(contentResolver, StatusKeys.BRIDGE_VER, 0)
        applyBox.visibility = if (loaded == StatusKeys.VERSION) View.GONE else View.VISIBLE
    }

    /**
     * SystemUI is a persistent process, so force-stop alone leaves it running; `am crash` makes Android start it again.
     * Both run as this app first, and through su only when that is refused (rooted phone).
     */
    private fun restartSystemUi() {
        Toast.makeText(this, "Restarting SystemUI...", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val cmd = "am force-stop com.android.systemui; am crash com.android.systemui"
            val ok = shell("sh", "-c", cmd) || shell("su", "-c", cmd)
            handler.post {
                if (!ok) Toast.makeText(app, "Could not restart it from here: reboot the phone once", Toast.LENGTH_LONG).show()
                handler.postDelayed({ refreshApplyCard() }, 4000)
                handler.postDelayed({ refreshApplyCard() }, 9000)
            }
        }.start()
    }

    /** True when the last command ran without an error. */
    private fun shell(vararg cmd: String): Boolean = try {
        val pr = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = pr.inputStream.bufferedReader().readText()
        pr.waitFor() == 0 && !out.contains("Exception") && !out.contains("denied", ignoreCase = true)
    } catch (_: Throwable) {
        false
    }

    // ---- dual SIM --------------------------------------------------------------------------------------------------

    /** Both slots hold a ready SIM (needs no permission). */
    private fun twoSims(): Boolean = try {
        val tm = getSystemService(android.telephony.TelephonyManager::class.java)
        (0..1).all { tm.getSimState(it) == android.telephony.TelephonyManager.SIM_STATE_READY }
    } catch (_: Throwable) {
        false
    }

    private fun dualCard(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        val icon = StatusIconView(this, true).apply {
            style = signalStyle
            color = pal.text
            level = 3
            sim2 = 2
        }
        dualIcon = icon
        box.addView(icon, LinearLayout.LayoutParams(dp(30), dp(21)).apply { rightMargin = dp(14) })
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(TextView(this).apply {
            this.text = "Stack dual SIM"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        text.addView(TextView(this).apply {
            this.text = "SIM 1 in your signal style on top, SIM 2 below, while two SIMs are on."
            textSize = 12.5f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, 0)
        })
        box.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(12) })
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (night) 0x66FFFFFF else 0x40000000
        sw.setChecked(stacked, animate = false, notify = false)
        sw.onChange = { on ->
            if (put(StatusKeys.DUAL_STACK, if (on) 1 else 0)) {
                stacked = on
                applyPreview()
            } else {
                sw.setChecked(!on, animate = true, notify = false)
            }
        }
        box.addView(sw)
        return box
    }

    // ---- dim empty levels ------------------------------------------------------------------------------------------

    private fun dimCard(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(TextView(this).apply {
            this.text = "Show empty levels"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        })
        text.addView(TextView(this).apply {
            this.text = "Unused bars stay visible but faded"
            textSize = 12.5f
            setTextColor(pal.sub)
            setPadding(0, dp(2), 0, 0)
        })
        box.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(12) })
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (night) 0x66FFFFFF else 0x40000000
        sw.setChecked(dimEmpty, animate = false, notify = false)
        sw.onChange = { on ->
            if (put(StatusKeys.DIM_EMPTY, if (on) 1 else 0)) {
                dimEmpty = on
                applyPreview()
            } else {
                sw.setChecked(!on, animate = true, notify = false)
            }
        }
        box.addView(sw)
        return box
    }

    // ---- battery ---------------------------------------------------------------------------------------------------

    private val batteryTiles = ArrayList<View>()

    private fun batteryGrid(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        for (styles in (0 until BatteryArt.count).chunked(3)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 3) {
                val style = styles.getOrNull(k)
                val cell = if (style == null) View(this) else BatteryTile(style).also { batteryTiles += it }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(92), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            box.addView(row)
        }
        return box
    }

    private inner class BatteryTile(val style: Int) : View(this@StatusBarActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val art = Paint()
        private val r = RectF()

        init {
            isClickable = true
            pressScale()
            setOnClickListener {
                if (put(StatusKeys.BATTERY_STYLE, style)) {
                    batteryStyle = style
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    applyPreview()
                }
            }
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val sel = style == batteryStyle
            r.set(0f, 0f, w, h)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(pal.chip, pal.accent, if (night) 0.30f else 0.14f) else pal.chip
            c.drawRoundRect(r, dp(20).toFloat(), dp(20).toFloat(), p)
            if (sel) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp(2).toFloat()
                p.color = pal.accent
                r.inset(dp(1).toFloat(), dp(1).toFloat())
                c.drawRoundRect(r, dp(19).toFloat(), dp(19).toFloat(), p)
            }
            val d = resources.displayMetrics.density * 1.4f
            c.save()
            c.translate((w - BatteryArt.width(style, false, batteryPercent, batteryPin) * d) / 2f, dp(24).toFloat())
            BatteryArt.draw(c, style, 70, false, false, batteryPercent, d, pal.text, art, batteryPin)
            c.restore()
            p.style = Paint.Style.FILL
            p.color = if (sel) pal.accent else pal.sub
            p.textAlign = Paint.Align.CENTER
            p.textSize = dp(12).toFloat() * (resources.configuration.fontScale.coerceAtMost(1.2f))
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            c.drawText(BatteryArt.name(style), w / 2f, h - dp(14).toFloat(), p)
        }
    }

    private fun toggleCard(title: String, checked: Boolean, key: String, set: (Boolean) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = FrostDrawable(this@StatusBarActivity, night, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(pal.text)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = OemSwitch(this, 0xFF30D158.toInt())
        sw.offTrack = if (night) 0x66FFFFFF else 0x40000000
        sw.setChecked(checked, animate = false, notify = false)
        sw.onChange = { on ->
            if (put(key, if (on) 1 else 0)) {
                set(on)
                applyPreview()
            } else {
                sw.setChecked(!on, animate = true, notify = false)
            }
        }
        box.addView(sw)
        return box
    }

    // ---- settings --------------------------------------------------------------------------------------------------

    /** Writes a Settings.System int; when that is not allowed, sends the person to the permission screen. */
    private fun put(key: String, value: Int): Boolean {
        val ok = try { Settings.System.putInt(contentResolver, key, value) } catch (_: Throwable) { false }
        if (!ok) {
            // a debug-signed install has no WRITE_SETTINGS until the person allows it (the platform-signed ROM build has it)
            Toast.makeText(this, "Allow \"Modify system settings\" for this app, then try again", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {
            }
        }
        return ok
    }
}
