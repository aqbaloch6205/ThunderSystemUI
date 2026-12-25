package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * v176: the expand card of the Wi-Fi and the mobile data tile. It grows out of the tile, tap outside to close.
 * Wi-Fi: switch, networks in range, tap to join a saved or an open one. Data: switch, both SIMs, tap picks the data SIM.
 */
@Suppress("DEPRECATION", "MissingPermission")
class NetPanel(context: Context, private val wifi: Boolean, private val from: RectF, private val behind: (Float) -> Unit) :
    FrameLayout(context) {

    private val d = resources.displayMetrics.density
    private val wm = context.getSystemService(WifiManager::class.java)
    private val subs = context.getSystemService(SubscriptionManager::class.java)
    private val tm = context.getSystemService(TelephonyManager::class.java)
    private val title = label(if (wifi) "Wi-Fi" else "Mobile data", 20f, true)
    private val switch = TextView(context)
    private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val card = LinearLayout(context)
    private var anim: ValueAnimator? = null
    private var t = 0f
    private var closing = false
    private var shown = ""
    /** What the user just asked for, shown until the system reports it (-1 = nothing pending). */
    private var asked = -1
    private var askedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            fill()
            postDelayed(this, 1500L)
        }
    }

    init {
        setOnClickListener { close() }
        card.orientation = LinearLayout.VERTICAL
        card.background = round(0xF0232833.toInt(), 32f).apply { setStroke(dp(1f), 0x40FFFFFF) }
        card.setPadding(dp(16f), dp(18f), dp(16f), dp(14f))
        card.isClickable = true

        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6f) })
        switch.textSize = 13f
        switch.typeface = Typeface.DEFAULT_BOLD
        switch.setTextColor(Color.WHITE)
        switch.gravity = Gravity.CENTER
        switch.setOnClickListener { click(it); toggle() }
        head.addView(switch, LinearLayout.LayoutParams(dp(68f), dp(36f)))
        card.addView(head)

        val scroll = object : ScrollView(context) {
            override fun onMeasure(w: Int, h: Int) =
                super.onMeasure(w, MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * 0.46f).toInt(), MeasureSpec.AT_MOST))
        }
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(rows)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })

        val more = label(if (wifi) "Wi-Fi settings" else "Mobile network settings", 14f, true)
        more.gravity = Gravity.CENTER
        more.background = round(0x26FFFFFF, 18f)
        more.setOnClickListener { click(it); settings() }
        card.addView(more, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44f)).apply { topMargin = dp(12f) })

        addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            leftMargin = dp(20f); rightMargin = dp(20f)
        })
        card.alpha = 0f
    }

    fun open() {
        if (wifi) try { wm?.startScan() } catch (_: Throwable) {}
        post(tick)
        post { run(1f, 460L, OvershootInterpolator(0.9f)) {} }
    }

    fun close() {
        if (closing) return
        closing = true
        run(0f, 240L, DecelerateInterpolator(1.6f)) { (parent as? ViewGroup)?.removeView(this) }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    private fun run(to: Float, ms: Long, curve: android.animation.TimeInterpolator, end: () -> Unit) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(t, to).apply {
            duration = ms
            interpolator = curve
            addUpdateListener {
                t = it.animatedValue as Float
                place()
                if (it.animatedFraction >= 1f) end()
            }
            start()
        }
    }

    /** t = 0: the card sits on its tile, tile sized. t = 1: in the middle, full size. */
    private fun place() {
        if (card.width == 0) return
        val at = IntArray(2)
        getLocationOnScreen(at)
        val k = 1f - t
        card.pivotX = card.width / 2f
        card.pivotY = card.height / 2f
        card.translationX = (from.centerX() - at[0] - (card.left + card.width / 2f)) * k
        card.translationY = (from.centerY() - at[1] - (card.top + card.height / 2f)) * k
        card.scaleX = 1f - k * (1f - from.width() / card.width).coerceIn(0f, 0.8f)
        card.scaleY = 1f - k * (1f - from.height() / card.height).coerceIn(0f, 0.85f)
        card.alpha = (t * 2.2f).coerceIn(0f, 1f)
        behind((1f - t * 0.85f).coerceIn(0f, 1f))
    }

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
        shown = ""
        fill()
    }

    private class Item(val name: String, val sub: String, val level: Int, val on: Boolean, val tap: () -> Unit)

    private fun fill() {
        val on = isOn()
        switch.text = if (on) "ON" else "OFF"
        switch.background = round(if (on) BLUE else 0x40FFFFFF, 18f)
        val items = try { if (wifi) networks(on) else sims(on) } catch (t: Throwable) {
            Log.w("ThunderSkin", "net panel list failed", t)
            emptyList()
        }
        // rebuilt only when something shown changes, so the list does not flicker
        val key = "$on|" + items.joinToString("|") { "${it.name},${it.sub},${it.level},${it.on}" }
        if (key == shown) return
        val first = shown.isEmpty()
        shown = key
        rows.removeAllViews()
        if (items.isEmpty()) {
            val none = label(if (!wifi) "No SIM found" else if (on) "Searching for networks…" else "Wi-Fi is off", 14f, false)
            none.alpha = 0.7f
            none.gravity = Gravity.CENTER
            rows.addView(none, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72f)))
            return
        }
        for ((i, item) in items.withIndex()) {
            val row = row(item)
            rows.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = if (i == 0) 0 else dp(6f) })
            if (first) {
                row.alpha = 0f
                row.translationY = 14f * d
                row.animate().alpha(1f).translationY(0f).setStartDelay(90L + 35L * minOf(i, 8)).setDuration(260L).start()
            }
        }
    }

    private fun row(item: Item): View {
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = round(if (item.on) BLUE else 0x1AFFFFFF, 20f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        }
        val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        words.addView(label(item.name, 15f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        words.addView(label(item.sub, 12f, false).apply { alpha = 0.75f })
        row.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label("▮".repeat(item.level.coerceIn(0, 4)) + "▯".repeat(4 - item.level.coerceIn(0, 4)), 11f, false))
        row.setOnClickListener { click(it); item.tap() }
        return row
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
                val caps = r.capabilities.orEmpty()
                val locked = listOf("WPA", "WEP", "PSK", "SAE", "EAP").any { caps.contains(it) }
                val here = r.SSID == joined
                val id = saved[r.SSID]
                val sub = when {
                    here -> "Connected"
                    id != null -> "Saved"
                    locked -> "Secured"
                    else -> "Open"
                }
                Item(r.SSID, sub, w.calculateSignalLevel(r.level).coerceIn(0, 4), here) {
                    if (here) settings()
                    else if (id != null) join(id)
                    else if (!locked) {
                        val c = WifiConfiguration()
                        c.SSID = "\"${r.SSID}\""
                        c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                        val added = w.addNetwork(c)
                        if (added >= 0) join(added) else settings()
                    } else settings()     // the password is typed in Settings
                }
            }
    }

    private fun join(id: Int) {
        try {
            wm?.disconnect()
            wm?.enableNetwork(id, true)
            wm?.reconnect()
        } catch (t: Throwable) { Log.w("ThunderSkin", "join failed", t) }
    }

    private fun sims(on: Boolean): List<Item> {
        val data = SubscriptionManager.getDefaultDataSubscriptionId()
        return subs?.activeSubscriptionInfoList.orEmpty().map { s ->
            val own = tm?.createForSubscriptionId(s.subscriptionId)
            val used = s.subscriptionId == data
            val type = try { typeName(own?.dataNetworkType ?: 0) } catch (_: Throwable) { "" }
            val level = try { own?.signalStrength?.level ?: 0 } catch (_: Throwable) { 0 }
            val use = if (!used) "Tap to use for data" else if (on) "Using data" else "Data SIM (off)"
            val name = "SIM ${s.simSlotIndex + 1}  ·  ${s.displayName}"
            Item(name, if (type.isEmpty()) use else "$type  ·  $use", level, used) {
                if (!used && call(subs, "setDefaultDataSubId", s.subscriptionId)) {
                    if (on) call(own, "setDataEnabled", true)
                    postDelayed({ fill() }, 700L)
                }
            }
        }.sortedBy { it.name }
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

    private fun click(v: View) = v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    private fun dp(v: Float) = (v * d).toInt()
    private fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius * d }
    private fun label(s: String, size: Float, bold: Boolean) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    companion object {
        private const val BLUE = 0xFF2F6BFF.toInt()
        fun isWifi(spec: String) = spec == "wifi" || spec == "internet"
        fun handles(spec: String) = isWifi(spec) || spec == "cell" || spec == "data"
    }
}
