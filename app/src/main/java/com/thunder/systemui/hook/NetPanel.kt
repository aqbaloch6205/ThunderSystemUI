package com.thunder.systemui.hook

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.exp

/**
 * v177: the expand card of the Wi-Fi and the mobile data tile, in the language of the media card and the sliders: the same
 * glass ([plate] / [shine] come from the skin), it grows out of its tile on a soft spring, what is active is solid white.
 */
@Suppress("DEPRECATION", "MissingPermission")
class NetPanel(
    context: Context,
    private val wifi: Boolean,
    private val from: RectF,
    private val plate: (View, Canvas, RectF, Float) -> Unit,
    private val shine: (Canvas, RectF, Float) -> Unit,
    private val behind: (Float) -> Unit
) : ViewGroup(context) {

    private val d = resources.displayMetrics.density
    private val wm = context.getSystemService(WifiManager::class.java)
    private val subs = context.getSystemService(SubscriptionManager::class.java)
    private val tm = context.getSystemService(TelephonyManager::class.java)

    private val card = RectF()
    private val box = RectF()
    private val src = RectF()
    private val body = LinearLayout(context)
    private val header = Header(context)
    private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context)
    private val footer = Pill(context, if (wifi) "Wi-Fi settings" else "Mobile network settings") { settings() }
    private val made = HashMap<String, Row>()
    private var order = ""

    private var t = 0f
    private var closing = false
    private var anim: ValueAnimator? = null
    /** What the user just asked for, shown until the system reports it (-1 = nothing pending). */
    private var asked = -1
    private var askedAt = 0L
    private var busy = ""
    private var busyAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            fill()
            postDelayed(this, 1200L)
        }
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        body.orientation = LinearLayout.VERTICAL
        body.addView(header, LinearLayout.LayoutParams(MATCH, dp(60f)))
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(dp(24f))
        scroll.overScrollMode = View.OVER_SCROLL_ALWAYS
        scroll.addView(rows)
        body.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(14f) })
        body.addView(footer, LinearLayout.LayoutParams(MATCH, dp(48f)).apply { topMargin = dp(12f) })
        body.alpha = 0f
        addView(body)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
        val cw = minOf(w - dp(32f), dp(380f))
        // header + footer + gaps, then as many rows as fit (the rest scrolls)
        val count = maxOf(1, rows.childCount)
        val list = minOf(dp(68f) * count, (h * 0.46f).toInt())
        val ch = minOf(h - dp(32f), dp(60f + 14f + 12f + 48f + 32f) + list)
        val pad = dp(16f)
        body.measure(MeasureSpec.makeMeasureSpec(cw - 2 * pad, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch - 2 * pad, MeasureSpec.EXACTLY))
        card.set((w - cw) / 2f, (h - ch) / 2f, (w + cw) / 2f, (h + ch) / 2f)
    }

    override fun onLayout(changed: Boolean, l: Int, tp: Int, r: Int, b: Int) {
        val pad = dp(16f)
        val x = card.left.toInt() + pad
        val y = card.top.toInt() + pad
        body.layout(x, y, x + body.measuredWidth, y + body.measuredHeight)
    }

    override fun onDraw(c: Canvas) {
        val at = IntArray(2)
        getLocationOnScreen(at)
        src.set(from)
        src.offset(-at[0].toFloat(), -at[1].toFloat())
        box.set(src.left + (card.left - src.left) * t, src.top + (card.top - src.top) * t,
            src.right + (card.right - src.right) * t, src.bottom + (card.bottom - src.bottom) * t)
        val f = t.coerceIn(0f, 1f)
        val rad = src.height() / 2f + (36f * d - src.height() / 2f) * f
        plate(this, c, box, rad)
    }

    fun open() {
        if (wifi) scan()
        post(tick)
        // the media card's spring
        post { run(1f, 620L, TimeInterpolator { p -> if (p >= 1f) 1f else 1f - exp(-7f * p) * (kotlin.math.cos(7f * p) + kotlin.math.sin(7f * p)) }) {} }
    }

    fun close() {
        if (closing) return
        closing = true
        run(0f, 380L, TimeInterpolator { p -> if (p >= 1f) 1f else (1f - (1f + 9f * p) * exp(-9f * p)) / 0.99877f }) { (parent as? ViewGroup)?.removeView(this) }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun run(to: Float, ms: Long, curve: TimeInterpolator, end: () -> Unit) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(t, to).apply {
            duration = ms
            interpolator = curve
            addUpdateListener {
                t = it.animatedValue as Float
                val a = ((t - 0.5f) / 0.5f).coerceIn(0f, 1f)
                body.alpha = a
                body.translationY = (1f - a) * 18f * d
                behind((1f - t).coerceIn(0f, 1f))
                invalidate()
                if (it.animatedFraction >= 1f) end()
            }
            start()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && !card.contains(e.x, e.y)) close()
        return true
    }

    private fun scan() { try { wm?.startScan() } catch (_: Throwable) {} }

    private fun isOn(): Boolean {
        val real = try {
            if (wifi) wm?.isWifiEnabled == true else dataTm()?.isDataEnabled == true
        } catch (_: Throwable) { false }
        if (asked >= 0 && (real == (asked == 1) || android.os.SystemClock.uptimeMillis() - askedAt > 4000L)) asked = -1
        return if (asked >= 0) asked == 1 else real
    }

    private fun dataTm(): TelephonyManager? {
        val sub = SubscriptionManager.getDefaultDataSubscriptionId()
        return if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) tm?.createForSubscriptionId(sub) else tm
    }

    private fun toggle() {
        val want = !isOn()
        val ok = if (wifi) call(wm, "setWifiEnabled", want) else call(dataTm(), "setDataEnabled", want)
        if (!ok) return
        asked = if (want) 1 else 0
        askedAt = android.os.SystemClock.uptimeMillis()
        if (wifi && want) postDelayed({ try { wm?.startScan() } catch (_: Throwable) {} }, 1200L)
        fill()
    }

    private class Item(val id: String, val name: String, val sub: String, val level: Int, val on: Boolean, val locked: Boolean, val tap: () -> Unit)

    private fun fill() {
        if (closing) return
        val on = isOn()
        val items = try { if (wifi) networks(on) else sims(on) } catch (t: Throwable) {
            Log.w("ThunderSkin", "net panel list failed", t)
            emptyList()
        }
        if (busy.isNotEmpty() && (items.any { it.id == busy && it.on } || android.os.SystemClock.uptimeMillis() - busyAt > 9000L)) busy = ""
        val active = items.firstOrNull { it.on }
        header.set(on, when {
            !on -> "Off"
            busy.isNotEmpty() -> "Connecting…"
            active != null -> active.name
            else -> if (wifi) "Not connected" else "On"
        })
        val key = items.joinToString("|") { it.id }
        val opening = order.isEmpty()
        if (key != order || items.isEmpty()) {
            order = key
            rows.removeAllViews()
            for ((i, item) in items.withIndex()) {
                val old = made[item.id]
                val row = old ?: Row(context).also { made[item.id] = it }
                row.set(item, false)
                rows.addView(row, LinearLayout.LayoutParams(MATCH, dp(60f)).apply { bottomMargin = dp(8f) })
                if (old == null) {
                    row.alpha = 0f
                    row.translationY = 22f * d
                    row.animate().alpha(1f).translationY(0f).setStartDelay((if (opening) 180L else 0L) + 40L * minOf(i, 8))
                        .setDuration(380L).setInterpolator(OvershootInterpolator(1.4f)).start()
                }
            }
            if (items.isEmpty()) rows.addView(Note(context, if (!wifi) "No SIM found" else if (on) "Searching for networks…" else "Wi-Fi is off"), LinearLayout.LayoutParams(MATCH, dp(60f)))
            requestLayout()
        } else for (item in items) made[item.id]?.set(item, true)
    }

    private fun networks(on: Boolean): List<Item> {
        val w = wm ?: return emptyList()
        if (!on) return emptyList()
        val joined = w.connectionInfo?.ssid.orEmpty().removeSurrounding("\"").takeIf { it != "<unknown ssid>" }.orEmpty()
        val saved = try { w.configuredNetworks.orEmpty().associate { it.SSID.orEmpty().removeSurrounding("\"") to it.networkId } } catch (_: Throwable) { emptyMap() }
        return w.scanResults.orEmpty()
            .filter { !it.SSID.isNullOrBlank() }
            .sortedByDescending { it.level }
            .distinctBy { it.SSID }
            .sortedByDescending { if (it.SSID == joined) 2 else if (it.SSID in saved) 1 else 0 }
            .take(20)
            .map { r ->
                val name = r.SSID.toString()
                val caps = r.capabilities.orEmpty()
                val locked = listOf("WPA", "WEP", "PSK", "SAE", "EAP").any { caps.contains(it) }
                val here = name == joined
                val id = saved[name]
                val sub = if (here) "Connected" else if (name == busy) "Connecting…" else if (id != null) "Saved" else if (locked) "Secured" else "Open"
                Item(name, name, sub, w.calculateSignalLevel(r.level).coerceIn(0, 4), here, locked) {
                    when {
                        here -> settings()
                        id != null -> join(name, id)
                        !locked -> {
                            val c = WifiConfiguration()
                            c.SSID = "\"$name\""
                            c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                            val added = w.addNetwork(c)
                            if (added >= 0) join(name, added) else settings()
                        }
                        else -> settings()     // the password is typed in Settings
                    }
                }
            }
    }

    private fun join(name: String, id: Int) {
        busy = name
        busyAt = android.os.SystemClock.uptimeMillis()
        fill()
        try {
            wm?.disconnect()
            wm?.enableNetwork(id, true)
            wm?.reconnect()
        } catch (t: Throwable) { Log.w("ThunderSkin", "join failed", t) }
    }

    private fun sims(on: Boolean): List<Item> {
        val data = SubscriptionManager.getDefaultDataSubscriptionId()
        return subs?.activeSubscriptionInfoList.orEmpty().sortedBy { it.simSlotIndex }.map { s ->
            val own = tm?.createForSubscriptionId(s.subscriptionId)
            val used = s.subscriptionId == data
            val type = try { typeName(own?.dataNetworkType ?: 0) } catch (_: Throwable) { "" }
            val level = try { own?.signalStrength?.level ?: 0 } catch (_: Throwable) { 0 }
            val use = if (!used) "Tap to use for data" else if (on) "Using data" else "Data SIM, data is off"
            val id = "sim${s.subscriptionId}"
            Item(id, s.displayName?.toString() ?: "SIM ${s.simSlotIndex + 1}", "SIM ${s.simSlotIndex + 1}" + (if (type.isEmpty()) "" else " · $type") + " · $use",
                level, used && on, false) {
                if (!used && call(subs, "setDefaultDataSubId", s.subscriptionId)) {
                    if (on) call(own, "setDataEnabled", true)
                    busy = id
                    busyAt = android.os.SystemClock.uptimeMillis()
                    postDelayed({ fill() }, 700L)
                }
            }
        }
    }

    private fun typeName(t: Int) = when (t) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G"
        TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA -> "H+"
        TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
        TelephonyManager.NETWORK_TYPE_EDGE -> "E"
        TelephonyManager.NETWORK_TYPE_GPRS -> "G"
        else -> ""
    }

    private fun settings() {
        try {
            val action = if (wifi) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_NETWORK_OPERATOR_SETTINGS
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            call(context.getSystemService("statusbar"), "collapsePanels")
            close()
        } catch (t: Throwable) { Log.w("ThunderSkin", "settings failed", t) }
    }

    /** A system / hidden method by name and argument count. False when it is missing or refused. */
    private fun call(o: Any?, name: String, vararg a: Any): Boolean {
        if (o == null) return false
        return try {
            val m = o.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == a.size } ?: return false
            m.invoke(o, *a)
            true
        } catch (t: Throwable) { Log.w("ThunderSkin", "$name failed: ${t.cause ?: t}"); false }
    }

    private fun buzz(v: View) = v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    private fun dp(v: Float) = (v * d).toInt()

    /** A glass piece that sinks under the finger and springs back, like the media keys. */
    private abstract inner class Touch(context: Context) : View(context) {
        protected val pt = TextPaint(Paint.ANTI_ALIAS_FLAG)
        protected val r = RectF()
        abstract fun hit()

        fun text(c: Canvas, s: String, x: Float, y: Float, room: Float, size: Float, color: Int, bold: Boolean, centre: Boolean = false) {
            pt.style = Paint.Style.FILL
            pt.textSize = size * d
            pt.color = color
            pt.typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            pt.textAlign = if (centre) Paint.Align.CENTER else Paint.Align.LEFT
            c.drawText(TextUtils.ellipsize(s, pt, room, TextUtils.TruncateAt.END).toString(), x, y, pt)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> animate().scaleX(0.94f).scaleY(0.94f).setStartDelay(0L).setDuration(100L).setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_UP -> {
                    release()
                    if (e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()) { buzz(this); hit() }
                }
                // the list took the finger to scroll
                MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }

        private fun release() = animate().scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(420L).setInterpolator(OvershootInterpolator(3.5f)).start()
    }

    /** A value that glides to where it is sent. */
    private class Glide(private val view: View) {
        var v = 0f
            private set
        private var to = 0f
        private var run: ValueAnimator? = null
        fun go(target: Float, move: Boolean) {
            if (!move) { run?.cancel(); to = target; v = target; view.invalidate(); return }
            if (target == to) return
            to = target
            run?.cancel()
            run = ValueAnimator.ofFloat(v, target).apply {
                duration = 360L
                interpolator = DecelerateInterpolator(1.8f)
                addUpdateListener { v = it.animatedValue as Float; view.invalidate() }
                start()
            }
        }
    }

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * f).toInt()
        return Color.argb(m(Color.alpha(a), Color.alpha(b)), m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }

    /** Signal as Wi-Fi arcs or as SIM bars; the missing part stays faint. */
    private fun signal(c: Canvas, p: Paint, cx: Float, cy: Float, level: Int, color: Int) {
        val faint = (color and 0x00FFFFFF) or 0x45000000
        if (wifi) {
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = 2.4f * d
            val base = cy + 6f * d
            for (i in 1..3) {
                p.color = if (level > i) color else faint
                val rr = i * 4.8f * d
                c.drawArc(cx - rr, base - rr, cx + rr, base + rr, 225f, 90f, false, p)
            }
            p.style = Paint.Style.FILL
            p.color = color
            c.drawCircle(cx, base, 1.8f * d, p)
        } else {
            p.style = Paint.Style.FILL
            for (i in 0 until 4) {
                p.color = if (level > i) color else faint
                val x = cx - 9f * d + i * 5f * d
                val h = (5f + i * 3.4f) * d
                c.drawRoundRect(x, cy + 8f * d - h, x + 3.2f * d, cy + 8f * d, 1.6f * d, 1.6f * d, p)
            }
        }
    }

    /** Round power button (white when on), the name and what is active. */
    private inner class Header(context: Context) : Touch(context) {
        private val glow = Glide(this)
        private var sub = ""
        fun set(on: Boolean, s: String) {
            sub = s
            glow.go(if (on) 1f else 0f, width > 0)
            invalidate()
        }

        override fun hit() = toggle()

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            val rad = 26f * d
            val cx = width - rad - 2f * d
            r.set(cx - rad, h / 2f - rad, cx + rad, h / 2f + rad)
            val g = glow.v
            pt.style = Paint.Style.FILL
            pt.color = mix(0x26FFFFFF, Color.WHITE, g)
            c.drawCircle(cx, h / 2f, rad, pt)
            shine(c, r, rad)
            // power sign
            pt.style = Paint.Style.STROKE
            pt.strokeWidth = 2.6f * d
            pt.strokeCap = Paint.Cap.ROUND
            pt.color = mix(Color.WHITE, BLUE, g)
            c.drawArc(cx - 10f * d, h / 2f - 9f * d, cx + 10f * d, h / 2f + 11f * d, -60f, 300f, false, pt)
            c.drawLine(cx, h / 2f - 12f * d, cx, h / 2f - 1f * d, pt)
            val room = width - 2f * rad - 24f * d
            text(c, if (wifi) "Wi-Fi" else "Mobile data", 6f * d, h / 2f - 3f * d, room, 22f, INK, true)
            text(c, sub, 6f * d, h / 2f + 19f * d, room, 13f, 0xB3F4F6FA.toInt(), false)
        }
    }

    /** One network or SIM: a glass pill that turns solid white when it is the active one, like a filled slider. */
    private inner class Row(context: Context) : Touch(context) {
        private val on = Glide(this)
        private var item: Item? = null
        fun set(i: Item, move: Boolean) {
            item = i
            on.go(if (i.on) 1f else 0f, move)
            invalidate()
        }

        override fun hit() { item?.tap?.invoke() }

        override fun onDraw(c: Canvas) {
            val i = item ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            val g = on.v
            r.set(d, d, w - d, h - d)
            val rad = r.height() / 2f
            pt.style = Paint.Style.FILL
            pt.color = mix(0x1FFFFFFF, 0xF5FFFFFF.toInt(), g)
            c.drawRoundRect(r, rad, rad, pt)
            shine(c, r, rad)
            val cx = 31f * d
            pt.color = mix(0x2EFFFFFF, BLUE, g)
            c.drawCircle(cx, h / 2f, 21f * d, pt)
            signal(c, pt, cx, h / 2f, i.level, Color.WHITE)
            val ink = mix(INK, 0xFF151A24.toInt(), g)
            val x = 63f * d
            text(c, i.name, x, h / 2f - 3f * d, w - x - 46f * d, 15f, ink, true)
            text(c, i.sub, x, h / 2f + 16f * d, w - x - 46f * d, 12f, (ink and 0x00FFFFFF) or 0xA6000000.toInt(), false)
            val ex = w - 28f * d
            pt.style = Paint.Style.STROKE
            pt.strokeWidth = 2.2f * d
            pt.strokeCap = Paint.Cap.ROUND
            pt.color = ink
            when {
                busy == i.id && !i.on -> {
                    val a = (android.os.SystemClock.uptimeMillis() % 900L) / 900f * 360f
                    c.drawArc(ex - 9f * d, h / 2f - 9f * d, ex + 9f * d, h / 2f + 9f * d, a, 250f, false, pt)
                    postInvalidateOnAnimation()
                }
                g > 0.5f -> {
                    c.drawLine(ex - 7f * d, h / 2f, ex - 2f * d, h / 2f + 5f * d, pt)
                    c.drawLine(ex - 2f * d, h / 2f + 5f * d, ex + 8f * d, h / 2f - 6f * d, pt)
                }
                i.locked -> {
                    c.drawArc(ex - 4.5f * d, h / 2f - 10f * d, ex + 4.5f * d, h / 2f, 180f, 180f, false, pt)
                    pt.style = Paint.Style.FILL
                    c.drawRoundRect(ex - 7f * d, h / 2f - 4f * d, ex + 7f * d, h / 2f + 7f * d, 3f * d, 3f * d, pt)
                }
            }
        }
    }

    private inner class Note(context: Context, private val words: String) : Touch(context) {
        override fun hit() {}
        override fun onDraw(c: Canvas) = text(c, words, width / 2f, height / 2f + 5f * d, width.toFloat(), 14f, 0xB3F4F6FA.toInt(), false, true)
    }

    private inner class Pill(context: Context, private val words: String, private val act: () -> Unit) : Touch(context) {
        override fun hit() = act()
        override fun onDraw(c: Canvas) {
            r.set(d, d, width - d, height - d)
            val rad = r.height() / 2f
            pt.style = Paint.Style.FILL
            pt.color = 0x26FFFFFF
            c.drawRoundRect(r, rad, rad, pt)
            shine(c, r, rad)
            text(c, words, width / 2f, height / 2f + 5f * d, width.toFloat(), 14f, INK, true, true)
        }
    }

    companion object {
        private const val BLUE = 0xFF2F6BFF.toInt()
        private const val INK = 0xFFF4F6FA.toInt()
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        fun isWifi(spec: String) = spec == "wifi" || spec == "internet"
        fun handles(spec: String) = isWifi(spec) || spec == "cell" || spec == "data"
    }
}
