package com.thunder.systemui.hook

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.net.wifi.SupplicantState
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
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.exp

/**
 * v181: a third tab, the hotspot: switch, name, password and who is connected.
 *
 * v178: the Wi-Fi card also holds Bluetooth (switch on top), has a refresh button, and connects inside itself: the tapped row
 * rises into a sheet (password with the phone's keyboard, progress, details) and the card resizes with it.
 *
 * v177: the expand card of the Wi-Fi and the mobile data tile, in the language of the media card and the sliders: the same
 * glass ([plate] / [shine] come from the skin), it grows out of its tile on a soft spring, what is active is solid white.
 */
@Suppress("DEPRECATION", "MissingPermission")
class NetPanel(
    context: Context,
    spec: String,
    private val from: RectF,
    private val plate: (View, Canvas, RectF, Float) -> Unit,
    private val shine: (Canvas, RectF, Float) -> Unit,
    private val behind: (Float) -> Unit
) : ViewGroup(context) {

    private val d = resources.displayMetrics.density
    /** The card of the mobile data tile has the SIMs; the other one has Wi-Fi and Bluetooth. */
    private val mobile = !isWifi(spec) && !isBluetooth(spec) && !isHotspot(spec)
    /** The tab shown: Wi-Fi, Bluetooth or hotspot. */
    private var page = if (isBluetooth(spec)) BT_PAGE else if (isHotspot(spec)) HOT_PAGE else WIFI_PAGE
    private val wifi get() = !mobile && page == WIFI_PAGE
    private val bt get() = !mobile && page == BT_PAGE
    private val hot get() = !mobile && page == HOT_PAGE
    private val ap = Hotspot(context) { post { fill() } }
    private var passShown = false
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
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
    private val footer = Pill(context, { if (mobile) "Mobile network settings" else if (wifi) "Wi-Fi settings" else if (bt) "Bluetooth settings" else "Hotspot settings" }) { settings() }
    private val tabs = if (mobile) null else Tabs(context)
    private val sheet = Sheet(context)
    private val field = EditText(context)
    private val imm = context.getSystemService(InputMethodManager::class.java)
    /** The keyboard: asked for, the window bits taken off for it, how much of the screen it covers and how far the card moved up. */
    private var typing = false
    private var removed = 0
    private var askedKeys = 0L
    private var sawKeys = false
    private var lift = 0f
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

    /** Card height glides to what the current page needs (0 = not measured yet). */
    private var cardH = 0f
    private var heightTo = 0f
    private var heightAnim: ValueAnimator? = null
    /** 0 = the list, 1 = the sheet over it. */
    private var sp = 0f
    private var sheetAnim: ValueAnimator? = null
    private var spinUntil = 0L
    private var listTouched = false
    private var listening = false
    /** Devices seen by the running Bluetooth search, by address. */
    private val found = LinkedHashMap<String, BluetoothDevice>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            try {
                if (i.action == BluetoothDevice.ACTION_FOUND) {
                    val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                    found[dev.address] = dev
                }
                removeCallbacks(refill)
                postDelayed(refill, 150L)
            } catch (t: Throwable) { Log.w("ThunderSkin", "net panel event failed", t) }
        }
    }
    private val refill = Runnable { fill() }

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
        tabs?.let { body.addView(it, LinearLayout.LayoutParams(MATCH, dp(42f)).apply { topMargin = dp(12f) }) }
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(dp(24f))
        scroll.overScrollMode = View.OVER_SCROLL_ALWAYS
        scroll.addView(rows)
        body.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(14f) })
        body.addView(footer, LinearLayout.LayoutParams(MATCH, dp(48f)).apply { topMargin = dp(12f) })
        body.alpha = 0f
        addView(body)
        sheet.visibility = View.GONE
        addView(sheet)
        setupField()
        addView(field)
    }

    private fun setupField() {
        field.visibility = View.GONE
        field.background = null
        field.setPadding(0, 0, 0, 0)
        field.gravity = android.view.Gravity.CENTER_VERTICAL
        field.setSingleLine(true)
        field.textSize = 17f
        field.setTextColor(INK)
        field.setHintTextColor(0x80F4F6FA.toInt())
        field.hint = "Password"
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        field.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        field.filters = arrayOf(InputFilter.LengthFilter(64))
        field.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) sheet.submit(); true }
        field.setOnClickListener { showKeys() }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { sheet.typed() }
        })
    }

    private fun showKeys() {
        if (!typing || closing) return
        field.requestFocus()
        imm?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    private val openKeys = Runnable { showKeys() }

    /**
     * The shade's window does not take a keyboard by itself (ALT_FOCUSABLE_IM, as for everything but an inline reply).
     * While the password field is up those bits are taken off; SystemUI may write them back, so each frame checks.
     */
    private fun unlockWindow() {
        try {
            val root = rootView
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
            val bits = lp.flags and (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            if (bits == 0) return
            removed = removed or bits
            lp.flags = lp.flags and bits.inv()
            context.getSystemService(WindowManager::class.java)?.updateViewLayout(root, lp)
            postDelayed(openKeys, 60L)
        } catch (t: Throwable) { Log.w("ThunderSkin", "keyboard window failed", t) }
    }

    private fun lockWindow() {
        if (removed == 0) return
        try {
            val root = rootView
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
            lp.flags = lp.flags or removed
            removed = 0
            context.getSystemService(WindowManager::class.java)?.updateViewLayout(root, lp)
        } catch (t: Throwable) { Log.w("ThunderSkin", "keyboard window failed", t) }
    }

    private val watchKeys = ViewTreeObserver.OnPreDrawListener {
        if (typing) unlockWindow()
        follow()
        true
    }

    /** Moves the card above the keyboard, a little each frame. */
    private fun follow() {
        var over = 0f
        if (typing) {
            val root = rootView
            val ime = root.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
            if (ime > 0) {
                sawKeys = true
                val a = IntArray(2); val b = IntArray(2)
                getLocationOnScreen(a); root.getLocationOnScreen(b)
                over = maxOf(0f, (a[1] - b[1] + height - (root.height - ime)).toFloat())
            } else if (!sawKeys && android.os.SystemClock.uptimeMillis() - askedKeys > 700L) {
                // this window was told nothing about the keyboard: make room for a usual one
                over = resources.displayMetrics.heightPixels * 0.4f
            }
        }
        if (over == lift) return
        lift = if (kotlin.math.abs(over - lift) < 1f) over else lift + (over - lift) * 0.2f
        requestLayout()
        invalidate()
    }

    private fun keyboard(on: Boolean) {
        if (on == typing) return
        typing = on
        removeCallbacks(openKeys)
        if (on) {
            sawKeys = false
            askedKeys = android.os.SystemClock.uptimeMillis()
            field.visibility = View.VISIBLE
            unlockWindow()
            postDelayed(openKeys, 140L)
            postDelayed(openKeys, 420L)
            invalidate()
        } else {
            imm?.hideSoftInputFromWindow(windowToken, 0)
            field.clearFocus()
            field.visibility = View.GONE
            lockWindow()
            invalidate()
        }
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val h = MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
        val cw = minOf(w - dp(32f), dp(380f))
        val pad = dp(16f)
        // room left above the keyboard
        val max = maxOf(dp(120f), h - lift.toInt() - dp(24f))
        // header + tabs + footer + gaps, then as many rows as fit (the rest scrolls)
        val extra = if (tabs == null) 0f else 54f
        val count = maxOf(if (mobile) 1 else 4, rows.childCount)
        val list = minOf(dp(68f) * count, (h * 0.46f).toInt())
        val listH = minOf(max, dp(60f + extra + 14f + 12f + 48f + 32f) + list)
        val want = (if (sheet.open) minOf(max, sheet.wanted()) else listH).toFloat()
        if (cardH <= 0f || t < 0.99f) { cardH = want; heightTo = want } else if (want != heightTo) glideHeight(want)
        val ch = minOf(max, cardH.toInt())
        body.measure(exactly(cw - 2 * pad), exactly(listH - 2 * pad))
        sheet.measure(exactly(cw - 2 * pad), exactly(maxOf(0, ch - 2 * pad)))
        val top = maxOf(0f, (h - lift - ch) / 2f)
        card.set((w - cw) / 2f, top, (w + cw) / 2f, top + ch)
        field.measure(exactly(maxOf(0, cw - 2 * pad - dp(92f))), exactly(dp(50f)))
    }

    private fun exactly(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)

    private fun glideHeight(to: Float) {
        heightTo = to
        heightAnim?.cancel()
        heightAnim = ValueAnimator.ofFloat(cardH, to).apply {
            duration = 440L
            interpolator = EASE
            addUpdateListener {
                cardH = it.animatedValue as Float
                requestLayout()
                invalidate()
            }
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, tp: Int, r: Int, b: Int) {
        val pad = dp(16f)
        val x = card.left.toInt() + pad
        val y = card.top.toInt() + pad
        body.layout(x, y, x + body.measuredWidth, y + body.measuredHeight)
        // the list page keeps its own height; while the card is shorter than it, nothing may stick out below
        body.clipBounds = android.graphics.Rect(0, -pad, body.measuredWidth, maxOf(0, card.height().toInt() - 2 * pad))
        sheet.layout(x, y, x + sheet.measuredWidth, y + sheet.measuredHeight)
        val fx = x + dp(18f)
        field.layout(fx, y + dp(70f), fx + field.measuredWidth, y + dp(70f) + field.measuredHeight)
    }

    /** The shade's window must not take a swipe inside the card: the list scrolls, the shade stays. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); listTouched = true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> listTouched = false
        }
        return super.dispatchTouchEvent(e)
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
        viewTreeObserver.addOnPreDrawListener(watchKeys)
        listen()
        if (!mobile) { ap.watch(); scan() }
        post(tick)
        // the media card's spring
        post { run(1f, 620L, TimeInterpolator { p -> if (p >= 1f) 1f else 1f - exp(-7f * p) * (kotlin.math.cos(7f * p) + kotlin.math.sin(7f * p)) }) {} }
    }

    fun close() {
        if (closing) return
        closing = true
        keyboard(false)
        heightAnim?.cancel()
        sheetAnim?.cancel()
        stopSearch()
        sheet.animate().alpha(0f).setDuration(120L).start()
        run(0f, 380L, TimeInterpolator { p -> if (p >= 1f) 1f else (1f - (1f + 9f * p) * exp(-9f * p)) / 0.99877f }) { (parent as? ViewGroup)?.removeView(this) }
    }

    override fun onDetachedFromWindow() {
        keyboard(false)
        viewTreeObserver.removeOnPreDrawListener(watchKeys)
        removeCallbacks(tick)
        removeCallbacks(refill)
        anim?.cancel()
        heightAnim?.cancel()
        sheetAnim?.cancel()
        sheet.stop()
        stopSearch()
        ap.unwatch()
        if (listening) { listening = false; try { context.unregisterReceiver(receiver) } catch (_: Throwable) {} }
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
                body.alpha = a * (1f - sp)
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

    private fun listen() {
        if (mobile || listening) return
        try {
            val f = IntentFilter()
            for (x in arrayOf(BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_BOND_STATE_CHANGED, BluetoothDevice.ACTION_ACL_CONNECTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED, BluetoothAdapter.ACTION_STATE_CHANGED, BluetoothAdapter.ACTION_DISCOVERY_FINISHED,
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION, "android.net.wifi.WIFI_AP_STATE_CHANGED")) f.addAction(x)
            // exported: the Bluetooth process is not the system uid; these actions are protected broadcasts
            context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            listening = true
        } catch (t: Throwable) { Log.w("ThunderSkin", "net panel receiver failed", t) }
    }

    private fun scan() {
        spinUntil = android.os.SystemClock.uptimeMillis() + if (bt) 12000L else if (hot) 900L else 3500L
        try {
            if (wifi) wm?.startScan()
            else if (bt && adapter?.isEnabled == true) { adapter.cancelDiscovery(); found.clear(); adapter.startDiscovery() }
        } catch (t: Throwable) { Log.w("ThunderSkin", "scan failed", t) }
        header.invalidate()
    }

    private fun stopSearch() { try { if (!mobile && adapter?.isDiscovering == true) adapter.cancelDiscovery() } catch (_: Throwable) {} }

    private fun refresh() {
        order = ""
        made.clear()
        rows.removeAllViews()
        scroll.scrollTo(0, 0)
        if (!mobile) scan() else spinUntil = android.os.SystemClock.uptimeMillis() + 900L
        fill()
    }

    private fun scanning(): Boolean {
        if (android.os.SystemClock.uptimeMillis() >= spinUntil) return false
        return isOn()
    }

    private fun pick(to: Int) {
        if (mobile || to == page) return
        stopSearch()
        val side = if (to < page) -1f else 1f
        page = to
        busy = ""
        asked = -1
        passShown = false
        tabs?.move()
        footer.invalidate()
        scroll.animate().cancel()
        scroll.animate().alpha(0f).translationX(-side * 40f * d).setStartDelay(0L).setDuration(110L).withEndAction {
            refresh()
            scroll.translationX = side * 40f * d
            scroll.animate().alpha(1f).translationX(0f).setStartDelay(0L).setDuration(300L).setInterpolator(EASE).withEndAction(null).start()
        }.start()
    }

    private fun isOn(): Boolean {
        val real = try {
            if (mobile) dataTm()?.isDataEnabled == true else if (wifi) wm?.isWifiEnabled == true else if (hot) ap.isOn() else adapter?.isEnabled == true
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
        val ok = if (mobile) call(dataTm(), "setDataEnabled", want) else if (wifi) call(wm, "setWifiEnabled", want)
            else if (hot) { if (want) ap.start() else ap.stop() }
            else call(adapter, if (want) "enable" else "disable")
        // no way to switch it from here: the settings page has the switch
        if (!ok && hot) settings()
        if (!ok) return
        asked = if (want) 1 else 0
        askedAt = android.os.SystemClock.uptimeMillis()
        if (!mobile && want) postDelayed({ if (!closing) scan() }, 1600L)
        fill()
    }

    /** [info] is what the small button at the right end opens; null = no such button. */
    private class Item(val id: String, val name: String, val sub: String, val level: Int, val on: Boolean, val locked: Boolean,
                       val info: (() -> Unit)? = null, val kind: Int = 0, val tap: () -> Unit)

    private fun fill() {
        if (closing) return
        val on = isOn()
        if (hot && ap.failed) asked = -1
        var items = try { if (mobile) sims(on) else if (wifi) networks(on) else if (hot) hotspot(on) else devices(on) } catch (t: Throwable) {
            Log.w("ThunderSkin", "net panel list failed", t)
            emptyList()
        }
        if (busy.isNotEmpty() && (items.any { it.id == busy && it.on } || android.os.SystemClock.uptimeMillis() - busyAt > 15000L)) busy = ""
        val active = items.firstOrNull { it.on }
        header.set(on, when {
            hot && ap.failed -> "Could not start"
            !on -> "Off"
            hot -> if (ap.clients.size == 1) "1 device connected" else if (ap.clients.isEmpty()) "On" else "${ap.clients.size} devices connected"
            busy.isNotEmpty() -> "Connecting…"
            active != null -> active.name
            else -> if (mobile) "On" else "Not connected"
        })
        // rows keep their places while the signal changes; only what connects, or is new, moves
        if (order.isNotEmpty() && !hot) {
            val was = order.split('\n')
            items = items.sortedWith(compareBy<Item> { if (it.on) 0 else 1 }.thenBy { val i = was.indexOf(it.id); if (i < 0) Int.MAX_VALUE else i })
        }
        val key = items.joinToString("\n") { it.id }
        val opening = order.isEmpty()
        if ((key != order && !listTouched) || items.isEmpty()) {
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
            if (items.isEmpty()) rows.addView(Note(context, when {
                mobile -> "No SIM found"
                hot -> "Hotspot is not available"
                !on -> if (wifi) "Wi-Fi is off" else "Bluetooth is off"
                wifi -> "Searching for networks…"
                else -> if (scanning()) "Searching for devices…" else "No devices found, tap refresh"
            }), LinearLayout.LayoutParams(MATCH, dp(60f)))
            requestLayout()
        } else for (item in items) made[item.id]?.set(item, true)
        sheet.sync()
    }

    // ---- hotspot ----

    private fun hotspot(on: Boolean): List<Item> {
        val name = ap.name()
        if (name.isEmpty()) return emptyList()
        val pass = ap.password()
        val rows = ArrayList<Item>()
        rows.add(Item("ap-name", name, "Name · tap to change", 4, false, false, null, K_NAME) { sheet.edit(true, rowBounds("ap-name")) })
        val secret = if (pass.isEmpty()) "No password" else if (passShown) pass else "•".repeat(minOf(pass.length, 12))
        val eye: (() -> Unit)? = if (pass.isEmpty()) null else ({ passShown = !passShown; fill() })
        rows.add(Item("ap-pass", secret, "Password · tap to change" + if (eye != null) ", dots to show" else "", 4, false, false, eye, K_KEY) {
            sheet.edit(false, rowBounds("ap-pass"))
        })
        if (on) for (x in ap.clients) {
            val label = x.name.ifEmpty { "Device" }
            rows.add(Item("ap-${x.mac}", label, listOf(x.address, x.mac).filter { it.isNotEmpty() }.joinToString(" · "), 4, false, false, null, K_PHONE) {})
        }
        return rows
    }

    /** Saves and, when it runs, starts it again so the change takes. */
    private fun saveHotspot(name: String, pass: String): Boolean {
        if (!ap.save(name, pass)) return false
        if (ap.isOn() && ap.stop()) {
            asked = 1
            askedAt = android.os.SystemClock.uptimeMillis()
            postDelayed({ if (!closing) ap.start() }, 1200L)
        }
        return true
    }

    private fun joined(): String {
        val i = wm?.connectionInfo ?: return ""
        if (i.supplicantState != SupplicantState.COMPLETED) return ""
        return i.ssid.orEmpty().removeSurrounding("\"").takeIf { it != "<unknown ssid>" }.orEmpty()
    }

    private fun savedNetworks(): Map<String, Int> = try {
        wm?.configuredNetworks.orEmpty().associate { it.SSID.orEmpty().removeSurrounding("\"") to it.networkId }
    } catch (_: Throwable) { emptyMap() }

    private fun networks(on: Boolean): List<Item> {
        val w = wm ?: return emptyList()
        if (!on) return emptyList()
        val here = joined()
        val saved = savedNetworks()
        return w.scanResults.orEmpty()
            .filter { !it.SSID.isNullOrBlank() }
            .sortedByDescending { it.level }
            .distinctBy { it.SSID }
            .sortedByDescending { if (it.SSID == here) 2 else if (it.SSID in saved) 1 else 0 }
            .take(30)
            .map { r ->
                val name = r.SSID.toString()
                val net = Net(name, r.capabilities.orEmpty(), w.calculateSignalLevel(r.level).coerceIn(0, 4), r.level, r.frequency)
                val active = name == here
                val id = saved[name]
                val sub = if (active) "Connected" else if (name == busy) "Connecting…" else if (id != null) "Saved" else if (net.locked) "Secured" else "Open"
                val row = { rowBounds(name) }
                val info = if (active || id != null) ({ sheet.details(net, row()) }) else null
                Item(name, name, sub, net.level, active, net.locked, info) {
                    when {
                        active -> sheet.details(net, row())
                        id != null -> sheet.connect(net, row(), id)
                        net.unsupported -> settings()     // enterprise and WEP sign-in stays in Settings
                        net.locked -> sheet.password(net, row())
                        else -> sheet.connect(net, row(), add(net, ""), true)
                    }
                }
            }
    }

    private class Net(val name: String, val caps: String, val level: Int, val dbm: Int, val mhz: Int) {
        val sae = caps.contains("SAE") && !caps.contains("PSK")
        val psk = caps.contains("PSK") || caps.contains("SAE")
        val unsupported = !psk && (caps.contains("EAP") || caps.contains("WEP"))
        val locked = psk || unsupported
        val owe = !locked && caps.contains("OWE") && !caps.contains("OWE_TRANSITION")
        val security = when {
            sae -> "WPA3"
            caps.contains("SAE") -> "WPA2 / WPA3"
            psk -> "WPA2"
            caps.contains("EAP") -> "Enterprise"
            caps.contains("WEP") -> "WEP"
            owe -> "Enhanced open"
            else -> "Open"
        }
    }

    /** Saves the network and gives its id, or -1. */
    private fun add(net: Net, pass: String): Int = try {
        val c = WifiConfiguration()
        c.SSID = "\"${net.name}\""
        when {
            net.sae -> c.setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE)
            net.psk -> c.setSecurityParams(WifiConfiguration.SECURITY_TYPE_PSK)
            net.owe -> c.setSecurityParams(WifiConfiguration.SECURITY_TYPE_OWE)
            else -> c.setSecurityParams(WifiConfiguration.SECURITY_TYPE_OPEN)
        }
        // 64 hex digits are the key itself, anything else is a passphrase and goes in quotes
        if (net.psk) c.preSharedKey = if (!net.sae && pass.length == 64 && pass.all { it in "0123456789abcdefABCDEF" }) pass else "\"$pass\""
        wm?.addNetwork(c) ?: -1
    } catch (t: Throwable) { Log.w("ThunderSkin", "add network failed: ${t.javaClass.simpleName}"); -1 }

    private fun join(name: String, id: Int): Boolean {
        busy = name
        busyAt = android.os.SystemClock.uptimeMillis()
        return try {
            wm?.disconnect()
            val ok = wm?.enableNetwork(id, true) == true
            wm?.reconnect()
            ok
        } catch (t: Throwable) { Log.w("ThunderSkin", "join failed", t); false }
    }

    // ---- Bluetooth ----

    private fun linked(dev: BluetoothDevice) = invoke(dev, "isConnected") == true

    private fun nameOf(dev: BluetoothDevice): String? = try { dev.alias ?: dev.name } catch (_: Throwable) { null }

    /** 0 = other, 1 = audio, 2 = phone, 3 = computer, 4 = keyboard / mouse, 5 = watch */
    private fun kindOf(dev: BluetoothDevice) = when (try { dev.bluetoothClass?.majorDeviceClass } catch (_: Throwable) { null }) {
        BluetoothClass.Device.Major.AUDIO_VIDEO -> 1
        BluetoothClass.Device.Major.PHONE -> 2
        BluetoothClass.Device.Major.COMPUTER -> 3
        BluetoothClass.Device.Major.PERIPHERAL -> 4
        BluetoothClass.Device.Major.WEARABLE -> 5
        else -> 0
    }

    private fun devices(on: Boolean): List<Item> {
        val a = adapter ?: return emptyList()
        if (!on) return emptyList()
        val bonded = a.bondedDevices.orEmpty()
        val paired = bonded.map { it.address }.toSet()
        val near = found.values.filter { it.address !in paired && !nameOf(it).isNullOrBlank() }
        return (bonded.sortedByDescending { if (linked(it)) 1 else 0 } + near).take(30).map { dev ->
            val address = dev.address
            val mine = address in paired
            val here = mine && linked(dev)
            val battery = if (here) (invoke(dev, "getBatteryLevel") as? Int ?: -1) else -1
            val sub = when {
                here -> "Connected" + if (battery >= 0) " · $battery% battery" else ""
                busy == address -> if (mine) "Connecting…" else "Pairing…"
                mine -> "Paired"
                else -> "Tap to pair"
            }
            val name = nameOf(dev) ?: address
            val info = if (mine) ({ sheet.details(dev, rowBounds(address)) }) else null
            Item(address, name, sub, 0, here, false, info, kindOf(dev)) {
                if (here) sheet.details(dev, rowBounds(address)) else sheet.connect(dev, rowBounds(address))
            }
        }
    }

    /** Pairs first when needed, then connects all profiles. */
    private fun link(dev: BluetoothDevice) {
        busy = dev.address
        busyAt = android.os.SystemClock.uptimeMillis()
        try {
            adapter?.cancelDiscovery()
            spinUntil = 0L
            if (dev.bondState == BluetoothDevice.BOND_BONDED) call(dev, "connect") else dev.createBond()
        } catch (t: Throwable) { Log.w("ThunderSkin", "bluetooth connect failed", t) }
    }

    /** Where the row of [id] sits inside the card's padding, so the sheet can rise out of it. */
    private fun rowBounds(id: String): RectF {
        val row = made[id] ?: return RectF(0f, 0f, body.width.toFloat(), 60f * d)
        val top = (scroll.top + row.top - scroll.scrollY).toFloat()
        return RectF(0f, top, row.width.toFloat(), top + row.height)
    }

    private fun showSheet(show: Boolean) {
        sheetAnim?.cancel()
        if (show) { sheet.visibility = View.VISIBLE; sheet.alpha = 1f } else body.visibility = View.VISIBLE
        sheetAnim = ValueAnimator.ofFloat(sp, if (show) 1f else 0f).apply {
            duration = 440L
            interpolator = EASE
            addUpdateListener {
                sp = it.animatedValue as Float
                body.alpha = (1f - sp * 1.8f).coerceAtLeast(0f)
                body.scaleX = 1f - 0.05f * sp
                body.scaleY = body.scaleX
                sheet.invalidate()
                if (it.animatedFraction >= 1f) {
                    // the hidden list must not take touches beside a shorter card
                    if (sheet.open) body.visibility = View.INVISIBLE else { sheet.visibility = View.GONE; fill() }
                }
            }
            start()
        }
        requestLayout()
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
            val action = if (mobile) Settings.ACTION_NETWORK_OPERATOR_SETTINGS else if (wifi) Settings.ACTION_WIFI_SETTINGS
                else if (hot) "android.settings.TETHER_SETTINGS" else Settings.ACTION_BLUETOOTH_SETTINGS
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

    /** Like [call], but gives what the method returned (null when it failed). */
    private fun invoke(o: Any, name: String): Any? = try {
        o.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.isEmpty() }?.invoke(o)
    } catch (_: Throwable) { null }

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
        if (!mobile) {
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

    /** Name and what is active, the refresh button and the round power button (white when on). */
    private inner class Header(context: Context) : Touch(context) {
        private val glow = Glide(this)
        private var sub = ""
        private var downX = 0f
        private var turn = 0f
        fun set(on: Boolean, s: String) {
            sub = s
            glow.go(if (on) 1f else 0f, width > 0)
            invalidate()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) downX = e.x
            // only the two round buttons react
            if (e.actionMasked == MotionEvent.ACTION_DOWN && downX < width - 116f * d) return false
            return super.onTouchEvent(e)
        }

        override fun hit() { if (downX > width - 58f * d) toggle() else refresh() }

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
            // refresh: the arrow turns while a search runs
            val rx = cx - rad - 32f * d
            val small = 22f * d
            r.set(rx - small, h / 2f - small, rx + small, h / 2f + small)
            pt.style = Paint.Style.FILL
            pt.color = 0x26FFFFFF
            c.drawCircle(rx, h / 2f, small, pt)
            shine(c, r, small)
            val spinning = scanning()
            turn = if (spinning) (android.os.SystemClock.uptimeMillis() % 1000L) * 0.36f else 0f
            c.save()
            c.rotate(turn, rx, h / 2f)
            pt.style = Paint.Style.STROKE
            pt.strokeWidth = 2.2f * d
            pt.color = INK
            val a = 8.5f * d
            c.drawArc(rx - a, h / 2f - a, rx + a, h / 2f + a, 20f, 300f, false, pt)
            val tx = rx + a * 0.766f
            val ty = h / 2f - a * 0.643f
            c.drawLine(tx, ty, tx + 0.5f * d, ty - 5.5f * d, pt)
            c.drawLine(tx, ty, tx - 5.5f * d, ty - 0.5f * d, pt)
            c.restore()
            if (spinning) postInvalidateOnAnimation()
            val room = width - 2f * rad - 70f * d
            text(c, if (mobile) "Mobile data" else if (wifi) "Wi-Fi" else if (bt) "Bluetooth" else "Hotspot", 6f * d, h / 2f - 3f * d, room, 22f, INK, true)
            text(c, sub, 6f * d, h / 2f + 19f * d, room, 13f, 0xB3F4F6FA.toInt(), false)
        }
    }

    /** The Wi-Fi | Bluetooth switch: a white thumb slides to the chosen side. */
    private inner class Tabs(context: Context) : Touch(context) {
        private val at = Glide(this)
        private var downX = 0f
        init { at.go(page.toFloat(), false) }
        fun move() = at.go(page.toFloat(), true)

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) downX = e.x
            return super.onTouchEvent(e)
        }

        override fun hit() = pick((downX / (width / 3f)).toInt().coerceIn(0, 2))

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val rad = h / 2f
            pt.style = Paint.Style.FILL
            pt.color = 0x1FFFFFFF
            r.set(0f, 0f, w, h)
            c.drawRoundRect(r, rad, rad, pt)
            val part = w / 3f
            val x = at.v * part
            r.set(x + 3f * d, 3f * d, x + part - 3f * d, h - 3f * d)
            pt.color = 0xF5FFFFFF.toInt()
            c.drawRoundRect(r, rad, rad, pt)
            for ((i, label) in arrayOf("Wi-Fi", "Bluetooth", "Hotspot").withIndex()) {
                val lit = (1f - kotlin.math.abs(at.v - i)).coerceIn(0f, 1f)
                text(c, label, part * (i + 0.5f), h / 2f + 5f * d, part, 13f, mix(INK, DARK, lit), true, true)
            }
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

        private var downX = 0f
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) downX = e.x
            return super.onTouchEvent(e)
        }

        override fun hit() {
            val i = item ?: return
            if (i.info != null && downX > width - 52f * d) i.info.invoke() else i.tap.invoke()
        }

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
            if (bt || hot) glyph(c, pt, cx, h / 2f, i.kind, Color.WHITE) else signal(c, pt, cx, h / 2f, i.level, Color.WHITE)
            val ink = mix(INK, 0xFF151A24.toInt(), g)
            val x = 63f * d
            val tail = if (i.info != null) 82f * d else 46f * d
            text(c, i.name, x, h / 2f - 3f * d, w - x - tail, 15f, ink, true)
            text(c, i.sub, x, h / 2f + 16f * d, w - x - tail, 12f, (ink and 0x00FFFFFF) or 0xA6000000.toInt(), false)
            var ex = w - 28f * d
            if (i.info != null) {
                // three dots: details
                pt.style = Paint.Style.FILL
                pt.color = ink
                for (k in -1..1) c.drawCircle(ex, h / 2f + k * 6f * d, 1.9f * d, pt)
                ex -= 34f * d
            }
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

    private inner class Pill(context: Context, private val words: () -> String, private val act: () -> Unit) : Touch(context) {
        override fun hit() = act()
        override fun onDraw(c: Canvas) {
            r.set(d, d, width - d, height - d)
            val rad = r.height() / 2f
            pt.style = Paint.Style.FILL
            pt.color = 0x26FFFFFF
            c.drawRoundRect(r, rad, rad, pt)
            shine(c, r, rad)
            text(c, words(), width / 2f, height / 2f + 5f * d, width.toFloat(), 14f, INK, true, true)
        }
    }

    /**
     * The page over the list: password with its own keys (the shade's window gets no keyboard), progress, or details.
     * Its top pill starts where the tapped row was and rises into place.
     */
    private inner class Sheet(context: Context) : View(context) {
        private val pt = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val path = Path()
        var open = false
            private set
        private var mode = PASSWORD
        private var net: Net? = null
        private var dev: BluetoothDevice? = null
        private val start = RectF()
        private var shown = false
        private var error = ""
        private var netId = -1
        /** The network was saved by this attempt: forgotten again if it fails. */
        private var fresh = false
        private var since = 0L
        private var doneAt = 0L
        private var shakeAt = 0L
        /** This attempt started by pairing; connecting is asked once the bond is there. */
        private var pairing = false
        private var asked = false

        private inner class Key(val box: RectF, val label: String, val act: () -> Unit)
        private val keys = ArrayList<Key>()
        private var down: Key? = null

        private val watch = object : Runnable {
            override fun run() {
                if (!open || mode != CONNECTING) return
                check()
                if (mode == CONNECTING) postDelayed(this, 500L)
            }
        }
        private val leave = Runnable { dismiss() }
        /** Hotspot editing: the name (true) or the password. */
        private var editName = false

        fun edit(name: Boolean, from: RectF) {
            net = null; dev = null; editName = name; shown = name
            field.hint = if (name) "Hotspot name" else "Password"
            field.filters = arrayOf(InputFilter.LengthFilter(if (name) 32 else 63))
            field.setText(if (name) ap.name() else ap.password())
            field.transformationMethod = if (name) null else PasswordTransformationMethod.getInstance()
            field.setSelection(field.text.length)
            field.alpha = 0f
            begin(EDIT, from)
        }

        private fun ready(): Boolean {
            val v = field.text.toString()
            return if (mode != EDIT) v.length >= 8 else if (editName) v.isNotBlank() else v.isEmpty() || v.length >= 8
        }

        fun wanted(): Int = dp(32f) + dp(when (mode) {
            PASSWORD, EDIT -> 244f
            DETAILS -> if (dev != null) 300f else 396f
            else -> 280f
        })

        private fun begin(m: Int, from: RectF) {
            stop()
            mode = m
            start.set(from)
            error = ""
            doneAt = 0L
            down = null
            if (!open) { open = true; showSheet(true) } else requestLayout()
            keyboard(m == PASSWORD || m == EDIT)
            invalidate()
        }

        fun password(n: Net, from: RectF) {
            net = n; dev = null; netId = -1; fresh = false
            field.hint = "Password"
            field.filters = arrayOf(InputFilter.LengthFilter(64))
            field.setText(""); shown = false
            field.transformationMethod = PasswordTransformationMethod.getInstance()
            field.alpha = 0f
            begin(PASSWORD, from)
        }

        fun details(n: Net, from: RectF) { net = n; dev = null; begin(DETAILS, from) }
        fun details(x: BluetoothDevice, from: RectF) { dev = x; net = null; begin(DETAILS, from) }

        fun connect(n: Net, from: RectF, id: Int, added: Boolean = false) {
            net = n; dev = null; netId = id
            fresh = added
            begin(CONNECTING, from)
            attempt()
        }

        fun connect(x: BluetoothDevice, from: RectF) {
            dev = x; net = null
            begin(CONNECTING, from)
            attempt()
        }

        private fun attempt() {
            since = android.os.SystemClock.uptimeMillis()
            val n = net
            val x = dev
            if (n != null) { if (netId < 0 || !join(n.name, netId)) { fail("Could not save this network"); return } }
            else if (x != null) {
                pairing = x.bondState != BluetoothDevice.BOND_BONDED
                asked = !pairing
                link(x)
            }
            postDelayed(watch, 500L)
        }

        private fun check() {
            val n = net
            val x = dev
            val waited = android.os.SystemClock.uptimeMillis() - since
            val bonded = x != null && x.bondState == BluetoothDevice.BOND_BONDED
            if (x != null && bonded && !asked) { asked = true; call(x, "connect") }
            // some devices (another phone) pair but keep no connection: pairing alone is the success then
            val ok = if (n != null) joined() == n.name else x != null && (linked(x) || (pairing && bonded && waited > 15000L))
            if (ok) {
                mode = DONE
                busy = ""
                doneAt = android.os.SystemClock.uptimeMillis()
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                postDelayed(leave, 1100L)
                fill()
            } else if (n != null && waited > 15000L) fail(if (n.locked) "Could not connect. Check the password" else "Could not connect")
            // pairing waits for the person to answer the system's own dialog
            else if (x != null && waited > 30000L) fail("Could not connect. Is the device on and near?")
            invalidate()
        }

        private fun fail(why: String) {
            removeCallbacks(watch)
            busy = ""
            val n = net
            if (n != null && fresh && netId >= 0) try { wm?.removeNetwork(netId) } catch (_: Throwable) {}
            performHapticFeedback(HapticFeedbackConstants.REJECT)
            mode = if (n != null && n.psk) PASSWORD else FAILED
            error = why
            keyboard(mode == PASSWORD)
            shakeAt = android.os.SystemClock.uptimeMillis()
            requestLayout()
            invalidate()
        }

        fun dismiss() {
            if (!open) return
            stop()
            open = false
            keyboard(false)
            field.setText("")
            showSheet(false)
        }

        fun stop() {
            removeCallbacks(watch)
            removeCallbacks(leave)
        }

        /** The list was read again: details may have changed under us. */
        fun sync() { if (open) invalidate() }

        fun typed() {
            if (error.isNotEmpty() && field.text.isNotEmpty()) error = ""
            invalidate()
        }

        fun submit() {
            if (mode == EDIT) {
                if (!ready()) return
                val v = field.text.toString()
                val ok = if (editName) saveHotspot(v.trim(), ap.password()) else saveHotspot(ap.name(), v)
                if (ok) { performHapticFeedback(HapticFeedbackConstants.CONFIRM); dismiss() }
                else {
                    error = "Could not save. Use Hotspot settings"
                    shakeAt = android.os.SystemClock.uptimeMillis()
                    invalidate()
                }
                return
            }
            val n = net ?: return
            val pass = field.text.toString()
            if (mode != PASSWORD || pass.length < 8) return
            keyboard(false)
            fresh = n.name !in savedNetworks()
            netId = add(n, pass)
            mode = CONNECTING
            error = ""
            requestLayout()
            attempt()
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    down = keys.lastOrNull { it.box.contains(e.x, e.y) }
                    if (down != null) buzz(this)
                }
                MotionEvent.ACTION_UP -> {
                    val k = down
                    down = null
                    if (k != null && k.box.contains(e.x, e.y)) k.act()
                }
                MotionEvent.ACTION_CANCEL -> down = null
            }
            invalidate()
            return true
        }

        private fun words(c: Canvas, s: String, x: Float, y: Float, room: Float, size: Float, color: Int, bold: Boolean, centre: Boolean) {
            pt.style = Paint.Style.FILL
            pt.textSize = size * d
            pt.color = color
            pt.typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            pt.textAlign = if (centre) Paint.Align.CENTER else Paint.Align.LEFT
            c.drawText(TextUtils.ellipsize(s, pt, maxOf(0f, room), TextUtils.TruncateAt.END).toString(), x, y, pt)
        }

        private fun fade(color: Int, a: Float) = (color and 0x00FFFFFF) or ((Color.alpha(color) * a.coerceIn(0f, 1f)).toInt() shl 24)

        /** A rounded key or button, drawn and remembered for touches. */
        private fun button(c: Canvas, box: RectF, label: String, a: Float, solid: Boolean, size: Float, enabled: Boolean = true, act: () -> Unit) {
            val held = down?.label == label
            val rad = minOf(box.height() / 2f, if (box.height() > 46f * d) box.height() / 2f else 12f * d)
            pt.style = Paint.Style.FILL
            pt.color = fade(if (solid) 0xF5FFFFFF.toInt() else if (held) 0x55FFFFFF else 0x24FFFFFF, if (enabled) a else a * 0.4f)
            c.drawRoundRect(box, rad, rad, pt)
            val ink = fade(if (solid) DARK else INK, if (enabled) a else a * 0.6f)
            words(c, label, box.centerX(), box.centerY() + size * 0.36f * d, box.width(), size, ink, true, true)
            if (enabled && a > 0.9f) keys.add(Key(RectF(box).apply { inset(-2.5f * d, -3f * d) }, label, act))
        }

        override fun onDraw(c: Canvas) {
            keys.clear()
            val w = width.toFloat()
            val h = height.toFloat()
            val p = sp
            val now = android.os.SystemClock.uptimeMillis()
            // the row rises into the title
            r.set(start.left, start.top * (1f - p), start.right + (w - start.right) * p, start.top * (1f - p) + 60f * d)
            val rad = r.height() / 2f
            pt.style = Paint.Style.FILL
            pt.color = fade(0x1FFFFFFF, p * 2f)
            c.drawRoundRect(r, rad, rad, pt)
            val top = r.top
            val icon = r.left + 31f * d
            val mid = top + 30f * d
            val n = net
            val x = dev
            pt.color = fade(BLUE, p * 2f)
            c.drawCircle(icon, mid, 21f * d, pt)
            val editing = mode == EDIT
            if (p > 0.05f) if (editing) glyph(c, pt, icon, mid, if (editName) K_NAME else K_KEY, fade(Color.WHITE, p * 2f))
                else if (x != null) glyph(c, pt, icon, mid, kindOf(x), fade(Color.WHITE, p * 2f))
                else signal(c, pt, icon, mid, n?.level ?: 0, fade(Color.WHITE, p * 2f))
            val name = if (editing) (if (editName) "Hotspot name" else "Hotspot password") else n?.name ?: x?.let { nameOf(it) ?: it.address } ?: ""
            val here = if (n != null) joined() == n.name else x != null && linked(x)
            words(c, name, r.left + 63f * d, mid - 3f * d, r.width() - 118f * d, 16f, fade(INK, p * 2f), true, false)
            words(c, if (editing) "Hotspot" else if (here) "Connected" else n?.security ?: "Bluetooth", r.left + 63f * d, mid + 16f * d, r.width() - 118f * d, 12f, fade(0xB3F4F6FA.toInt(), p * 2f), false, false)
            // close: back to the list
            val bx = r.right - 30f * d
            pt.style = Paint.Style.STROKE
            pt.strokeWidth = 2.2f * d
            pt.strokeCap = Paint.Cap.ROUND
            pt.color = fade(INK, p * 2f - 1f)
            val k = 6f * d
            c.drawLine(bx - k, mid - k, bx + k, mid + k, pt)
            c.drawLine(bx + k, mid - k, bx - k, mid + k, pt)
            if (p > 0.9f && open) keys.add(Key(RectF(bx - 24f * d, mid - 24f * d, bx + 24f * d, mid + 24f * d), "close") { dismiss() })

            val a = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
            if (a <= 0f) return
            c.save()
            val rise = (1f - a) * 36f * d
            c.translate(0f, rise)
            when (mode) {
                PASSWORD, EDIT -> drawPassword(c, w, h, a, now)
                DETAILS -> drawDetails(c, w, h, a, here)
                else -> drawProgress(c, w, h, a, now)
            }
            c.restore()
        }

        private fun drawPassword(c: Canvas, w: Float, h: Float, a: Float, now: Long) {
            val since = now - shakeAt
            val shake = if (since < 420L) (kotlin.math.sin(since / 22.0) * 9.0 * (1.0 - since / 420.0)).toFloat() * d else 0f
            val top = 68f * d
            r.set(shake, top, w + shake, top + 54f * d)
            pt.style = Paint.Style.FILL
            pt.color = fade(0x26FFFFFF, a)
            c.drawRoundRect(r, 18f * d, 18f * d, pt)
            // the real field (system keyboard) rides along with the drawn box
            field.alpha = a
            field.translationX = shake
            field.translationY = (1f - a) * 36f * d
            val isName = mode == EDIT && editName
            r.set(w - 66f * d, top + 10f * d, w - 8f * d, top + 44f * d)
            if (!isName) button(c, r, if (shown) "Hide" else "Show", a, false, 12f) {
                shown = !shown
                val at = field.selectionEnd
                field.transformationMethod = if (shown) null else PasswordTransformationMethod.getInstance()
                field.setSelection(at.coerceIn(0, field.text.length))
            }
            val tip = if (isName) "The name other devices see" else if (mode == EDIT) "At least 8 characters, empty = open" else "At least 8 characters"
            words(c, if (error.isNotEmpty()) error else tip, w / 2f, top + 73f * d, w, 12f,
                fade(if (error.isNotEmpty()) 0xFFFF8A80.toInt() else 0x99F4F6FA.toInt(), a), false, true)
            val ready = ready()
            // on a very short screen the keyboard's Done key is the button
            if (h >= 196f * d) {
                r.set(0f, h - 48f * d, w, h - d)
                button(c, r, if (mode == EDIT) "Save" else "Connect", a, ready, 15f, ready) { submit() }
            }
            if (since < 420L) postInvalidateOnAnimation()
        }

        /** A turning ring while it connects; it closes and draws a tick when it did. */
        private fun drawProgress(c: Canvas, w: Float, h: Float, a: Float, now: Long) {
            val cx = w / 2f
            val cy = 72f * d + (h - 72f * d - 52f * d) / 2f - 10f * d
            val rr = 34f * d
            val done = if (mode == DONE) ((now - doneAt) / 420f).coerceIn(0f, 1f) else 0f
            pt.style = Paint.Style.STROKE
            pt.strokeCap = Paint.Cap.ROUND
            pt.strokeWidth = 4f * d
            pt.color = fade(0x26FFFFFF, a)
            c.drawCircle(cx, cy, rr, pt)
            pt.color = fade(if (mode == FAILED) 0xFFFF8A80.toInt() else Color.WHITE, a)
            if (mode == CONNECTING) c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, (now % 1100L) / 1100f * 360f, 100f, false, pt)
            else c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, -90f, if (mode == DONE) 360f * done else 360f, false, pt)
            if (mode == DONE) {
                val q = (done * 2f - 0.6f).coerceIn(0f, 1f)
                path.reset()
                path.moveTo(cx - 14f * d, cy + d)
                val first = (q * 2f).coerceAtMost(1f)
                path.lineTo(cx - 14f * d + 10f * d * first, cy + d + 10f * d * first)
                val second = (q * 2f - 1f).coerceAtLeast(0f)
                if (second > 0f) path.lineTo(cx - 4f * d + 19f * d * second, cy + 11f * d - 21f * d * second)
                if (q > 0f) c.drawPath(path, pt)
            } else if (mode == FAILED) {
                c.drawLine(cx, cy - 13f * d, cx, cy + 4f * d, pt)
                c.drawPoint(cx, cy + 13f * d, pt)
            }
            val say = when {
                mode == DONE -> dev?.let { if (linked(it)) "Connected" else "Paired" } ?: "Connected"
                mode == FAILED -> error
                dev?.bondState != null && dev?.bondState != BluetoothDevice.BOND_BONDED -> "Pairing… confirm on both devices"
                else -> "Connecting…"
            }
            words(c, say, cx, cy + rr + 30f * d, w, 14f, fade(INK, a), true, true)
            if (mode != DONE) {
                r.set(0f, h - 47f * d, w, h - d)
                button(c, r, if (mode == FAILED) "Back" else "Cancel", a, false, 14f) {
                    val n = net
                    if (mode == CONNECTING && n != null && fresh && netId >= 0) try { wm?.removeNetwork(netId) } catch (_: Throwable) {}
                    busy = ""
                    dismiss()
                }
            }
            if (mode == CONNECTING || (mode == DONE && done < 1f)) postInvalidateOnAnimation()
        }

        private fun drawDetails(c: Canvas, w: Float, h: Float, a: Float, here: Boolean) {
            val n = net
            val x = dev
            val facts = ArrayList<Pair<String, String>>()
            if (n != null) {
                val info = if (here) wm?.connectionInfo else null
                facts.add("Signal" to "${arrayOf("Very weak", "Weak", "Fair", "Good", "Excellent")[n.level]} · ${info?.rssi ?: n.dbm} dBm")
                facts.add("Band" to if (n.mhz >= 5925) "6 GHz" else if (n.mhz >= 4900) "5 GHz" else "2.4 GHz")
                facts.add("Security" to n.security)
                if (info != null) {
                    if (info.linkSpeed > 0) facts.add("Link speed" to "${info.linkSpeed} Mbps")
                    val ip = info.ipAddress
                    if (ip != 0) facts.add("IP address" to "${ip and 255}.${ip shr 8 and 255}.${ip shr 16 and 255}.${ip shr 24 and 255}")
                }
            } else if (x != null) {
                val battery = if (here) invoke(x, "getBatteryLevel") as? Int ?: -1 else -1
                if (battery >= 0) facts.add("Battery" to "$battery%")
                facts.add("Status" to if (here) "Connected" else "Paired")
                facts.add("Address" to x.address)
            }
            var y = 92f * d
            val step = minOf(34f * d, (h - 72f * d - 112f * d) / maxOf(1, facts.size))
            for ((label, value) in facts) {
                words(c, label, 8f * d, y, w / 2f, 13f, fade(0x99F4F6FA.toInt(), a), false, false)
                pt.textSize = 14f * d
                val room = w * 0.62f
                words(c, value, w - 8f * d - minOf(room, pt.measureText(value)), y, room + d, 14f, fade(INK, a), true, false)
                y += step
            }
            r.set(0f, h - 103f * d, w, h - 57f * d)
            button(c, r, if (here) "Disconnect" else "Connect", a, !here, 15f) {
                if (n != null) {
                    val id = savedNetworks()[n.name]
                    if (here) {
                        // disabled so the phone does not join it again at once; "Connect" turns it back on
                        try { if (id != null) wm?.disableNetwork(id); wm?.disconnect() } catch (_: Throwable) {}
                        dismiss()
                    } else if (id != null) { netId = id; fresh = false; mode = CONNECTING; requestLayout(); attempt() }
                } else if (x != null) {
                    if (here) { call(x, "disconnect"); dismiss() } else { mode = CONNECTING; requestLayout(); attempt() }
                }
            }
            val half = (w - 8f * d) / 2f
            r.set(0f, h - 47f * d, half, h - d)
            button(c, r, "Forget", a, false, 14f) {
                if (n != null) savedNetworks()[n.name]?.let { try { wm?.removeNetwork(it) } catch (_: Throwable) {} }
                else if (x != null) call(x, "removeBond")
                busy = ""
                order = ""
                dismiss()
            }
            r.set(w - half, h - 47f * d, w, h - d)
            button(c, r, "Settings", a, false, 14f) { settings() }
        }
    }

    /** What a Bluetooth device is, or the Bluetooth mark. */
    private fun glyph(c: Canvas, p: Paint, cx: Float, cy: Float, kind: Int, color: Int) {
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 2.1f * d
        p.color = color
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(cx + x1 * d, cy + y1 * d, cx + x2 * d, cy + y2 * d, p)
        fun box(l: Float, t: Float, r: Float, b: Float, k: Float) = c.drawRoundRect(cx + l * d, cy + t * d, cx + r * d, cy + b * d, k * d, k * d, p)
        when (kind) {
            1 -> { c.drawArc(cx - 9f * d, cy - 9f * d, cx + 9f * d, cy + 9f * d, 180f, 180f, false, p); box(-10f, 0f, -5f, 8f, 2f); box(5f, 0f, 10f, 8f, 2f) }
            2 -> { box(-6f, -10f, 6f, 10f, 2.5f); line(-2f, 7f, 2f, 7f) }
            3 -> { box(-8f, -8f, 8f, 4f, 2f); line(-11f, 8f, 11f, 8f) }
            4 -> { box(-7f, -10f, 7f, 10f, 7f); line(0f, -10f, 0f, -3f) }
            K_NAME -> { line(0f, 1f, 0f, 9f); c.drawCircle(cx, cy - 2f * d, 2.2f * d, p); c.drawArc(cx - 7f * d, cy - 9f * d, cx + 7f * d, cy + 5f * d, 135f, 270f, false, p) }
            K_KEY -> { c.drawCircle(cx - 4f * d, cy, 4.5f * d, p); line(0.5f, 0f, 10f, 0f); line(10f, 0f, 10f, 5f); line(6f, 0f, 6f, 4f) }
            5 -> { box(-7f, -7f, 7f, 7f, 4f); line(-3f, -10f, 3f, -10f); line(-3f, 10f, 3f, 10f) }
            else -> { line(0f, -10f, 0f, 10f); line(0f, -10f, 5.5f, -5f); line(5.5f, -5f, -5.5f, 5f); line(0f, 10f, 5.5f, 5f); line(5.5f, 5f, -5.5f, -5f) }
        }
    }

    companion object {
        private const val BLUE = 0xFF2F6BFF.toInt()
        private const val INK = 0xFFF4F6FA.toInt()
        private const val DARK = 0xFF151A24.toInt()
        private const val PASSWORD = 0
        private const val CONNECTING = 1
        private const val DONE = 2
        private const val FAILED = 3
        private const val DETAILS = 4
        private const val EDIT = 5
        private const val WIFI_PAGE = 0
        private const val BT_PAGE = 1
        private const val HOT_PAGE = 2
        private const val K_PHONE = 2
        private const val K_NAME = 6
        private const val K_KEY = 7
        private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        fun isWifi(spec: String) = spec == "wifi" || spec == "internet"
        fun isBluetooth(spec: String) = spec == "bt" || spec == "bluetooth"
        fun isHotspot(spec: String) = spec == "hotspot"
        fun handles(spec: String) = isWifi(spec) || isBluetooth(spec) || isHotspot(spec) || spec == "cell" || spec == "data"
    }
}
