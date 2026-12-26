package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/** One button of a card. */
/** [icon] is a [LandIcons] name; without one the [label] is written. */
internal class LandButton(val label: String, val color: Int, val icon: String? = null, val run: () -> Unit)

/** One live activity. [type] is one of [Thunderland.PRIORITY]; there is at most one per type. */
internal class LandAct(val type: String) {
    var key = ""                       // notification key, "" = not from a notification
    var title = ""
    var sub = ""
    var color = 0
    var glyph: String? = null          // a LandIcons name, when the type alone does not say which
    var expand = true                  // a new one opens into its card by itself
    var icon: Drawable? = null
    var art: Bitmap? = null
    var ringing = false
    var playing = false
    var buttons: List<LandButton> = emptyList()
    var open: PendingIntent? = null
    var side: () -> String = { "" }    // short live text: right wing and capsule
    var progress: () -> Float = { -1f } // 0..1, -1 = no bar
}

/**
 * Thunderland: live activities around the waterdrop notch, inside SystemUI (no smali change, started from
 * SysUiBridge "init"). Settings.System: `thunder_land` (0 off, default), `thunder_land_style` (0 Cloud, 1 Thunder Naag),
 * `thunder_land_naag_out` (1 = the Naag roams the screen).
 * Data: media sessions, the battery, and the notifications of calls, timers and navigation.
 */
@SuppressLint("StaticFieldLeak")
internal object Thunderland {
    const val KEY_ON = "thunder_land"
    const val KEY_STYLE = "thunder_land_style"
    const val KEY_OUT = "thunder_land_naag_out"
    const val KEY_NOTCH_W = "thunder_land_notch_w"   // notch width in dp, 0 = from the display cutout
    const val KEY_NOTCH_H = "thunder_land_notch_h"   // notch height in dp, 0 = from the display cutout
    const val KEY_WING = "thunder_land_wing"         // side wing length in dp, default 52
    const val KEY_TIME = "thunder_land_time"         // how fast things close: 0 = 2 s, 1 = 3 s (default), 2 = 5 s
    const val KEY_NOTIF = "thunder_land_notif"   // notification popups, default on
    const val KEY_TEST = "thunder_land_test"         // the settings page writes a new number to ask for a test activity
    private const val TAG = "Thunderland"
    val PRIORITY = listOf("call", "alert", "notif", "charge", "record", "record_screen", "privacy", "nav", "timer", "torch", "progress", "ongoing", "music", "sports", "hotspot", "test")

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var running = false
    private var broken = false
    private var shade = false
    private var window: LandWindow? = null

    val acts = LinkedHashMap<String, LandAct>()
    var focus: String? = null
    var open = false
    var hidden = false
    var naag = false
    var naagOut = false
    var notchW = 0
        private set
    var notchHt = 0
        private set
    var wingLen = 52
        private set
    private var wait = 3000L
    private var lastTest = 0

    val current: LandAct? get() = focus?.let { acts[it] }
    val ringing: Boolean get() = acts["call"]?.ringing == true

    fun install(context: Context) {
        if (app != null) return
        app = context
        safe { LandFeed.install(context) }
        val o = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) { safe { settings() } }
        }
        lastTest = Settings.System.getInt(context.contentResolver, KEY_TEST, 0)
        for (k in listOf(KEY_ON, KEY_STYLE, KEY_OUT, KEY_NOTCH_W, KEY_NOTCH_H, KEY_WING, KEY_TIME, KEY_TEST))
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, o)
        main.post { safe { settings() } }
    }

    /** Any failure turns Thunderland off until SystemUI restarts: it must never take SystemUI down. */
    inline fun safe(block: () -> Unit) {
        try { block() } catch (t: Throwable) { fail(t) }
    }

    fun fail(t: Throwable) {
        Log.e(TAG, "disabled after an error", t)
        if (broken) return
        broken = true
        main.post { try { stop() } catch (e: Throwable) { Log.e(TAG, "stop", e) } }
    }

    private fun int(key: String, def: Int): Int = Settings.System.getInt(app!!.contentResolver, key, def)

    private fun settings() {
        if (broken) return
        val on = int(KEY_ON, 0) != 0
        naag = int(KEY_STYLE, 0) == 1
        naagOut = naag && int(KEY_OUT, 0) != 0
        wait = longArrayOf(2000L, 3000L, 5000L)[int(KEY_TIME, 1).coerceIn(0, 2)]
        val w = int(KEY_NOTCH_W, 0)
        val h = int(KEY_NOTCH_H, 0)
        val wing = int(KEY_WING, 52).coerceIn(40, 70)
        // the windows measure the notch once: build them again when the size changes
        if (w != notchW || h != notchHt || wing != wingLen) { notchW = w; notchHt = h; wingLen = wing; window?.remove(); window = null }
        if (on && !running) start() else if (!on && running) stop()
        refresh()
        val test = int(KEY_TEST, 0)
        if (test != lastTest) { lastTest = test; if (running) test() }
    }

    private val testDone = Runnable { safe { drop("test") } }

    /** A sample activity resting in the wings, to fit the notch size from the settings page. */
    private fun test() {
        main.removeCallbacks(testDone)
        acts.remove("test")
        put(LandAct("test").apply { title = "Thunderland"; sub = "Notch test"; color = 0xFF4DA3FF.toInt(); side = { "Test" } })
        focus = "test"; hidden = false; open = false
        refresh()
        pop(current!!)
        main.postDelayed(testDone, 8000)
    }

    private fun start() {
        running = true
        val a = app!!
        val f = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
            addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        a.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        a.registerComponentCallbacks(config)
        startMedia()
        startNotifications()
        startEvents()
        LandFeed.start()
    }

    private fun stop() {
        running = false
        val a = app ?: return
        main.removeCallbacksAndMessages(null)
        try { a.unregisterReceiver(receiver) } catch (_: Throwable) {}
        try { a.unregisterComponentCallbacks(config) } catch (_: Throwable) {}
        stopMedia()
        stopNotifications()
        stopEvents()
        LandFeed.stop()
        hotspotOn = false
        acts.clear(); focus = null; open = false; hidden = false
        window?.remove(); window = null
    }

    /** The shade moved: put the windows back in step. */
    fun shade(expanded: Boolean) {
        if (expanded == shade) return
        shade = expanded
        if (running) main.post { safe { refresh() } }
    }

    private fun blocked(): Boolean {
        val a = app!!
        // the shade and the lock screen keep the island; it sits above both
        return !a.getSystemService(PowerManager::class.java).isInteractive ||
            a.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    /** Shows or removes the windows to match the state. */
    fun refresh() {
        if (!running || broken) { window?.remove(); window = null; return }
        if (focus !in acts) focus = PRIORITY.firstOrNull { it in acts }
        if (focus == null) { open = false; hidden = false }
        if (blocked()) { window?.remove(); window = null; return }
        if (focus == null && !naagOut && window?.naagBusy() != true) {
            // nothing left: shrink back into the notch first, then take the windows away
            window?.leave { safe { if (current == null) { window?.remove(); window = null } } }
            return
        }
        val w = window ?: LandWindow(app!!).also { window = it; it.add() }
        w.changed()
    }

    private val autoRest: Runnable = Runnable {
        safe {
            if (focus == null || ringing) return@safe
            if (open) {
                // the card goes back to the pill, and the pill tucks away shortly after
                open = false; refresh(); main.postDelayed(autoRestAgain, 700L)
            } else if (!hidden) {
                val w = window
                if (naag && !naagOut && w != null) w.tuck { hidden = true; refresh() }
                else { hidden = true; refresh() }
            }
        }
    }
    private val autoRestAgain: Runnable = Runnable { autoRest.run() }

    private val autoOpen: Runnable = Runnable {
        safe {
            if (current?.expand != true || ringing || hidden) return@safe
            open = true; refresh(); rest()
        }
    }

    /** A finger is on the island: nothing may move by itself. */
    fun hold() {
        main.removeCallbacks(autoRest); main.removeCallbacks(autoRestAgain); main.removeCallbacks(autoOpen)
    }

    /** Card goes back to the capsule, the capsule goes to the wings, after a while. */
    fun rest() {
        main.removeCallbacks(autoRest); main.removeCallbacks(autoRestAgain)
        if (focus == null || hidden || ringing) return
        main.postDelayed(autoRest, if (open) wait + 1000L else wait)
    }

    /** A tap anywhere else closes the island, like on stock phones. A ringing call stays. */
    fun outside() {
        if (focus == null || ringing || (hidden && !open)) return
        hold()
        open = false; hidden = true
        refresh()
    }

    /** The pill comes out of the notch first, then opens. */
    private fun pop(act: LandAct) {
        hold()
        rest()
        if (act.expand && !act.ringing) main.postDelayed(autoOpen, if (naag && !naagOut) 1400L else 420L)
    }

    fun put(act: LandAct) {
        val old = acts[act.type]
        val fresh = old == null || (act.ringing && !old.ringing) || ((act.type == "alert" || act.type == "notif") && old.key != act.key)
        val newSong = !fresh && act.type == "music" && (old?.title != act.title || old?.playing != act.playing) &&
            !(open && focus == "music")   // never close the card under the finger
        acts[act.type] = act
        // nothing may cover or collapse a ringing call
        val take = (fresh || newSong) && (!ringing || act.ringing)
        if (take) {
            focus = act.type
            hidden = false
            open = act.ringing
        }
        if (old != null && old.ringing && !act.ringing) open = false
        refresh()
        if (take) { window?.visit(); if (fresh) pop(act) else rest() }
    }

    fun drop(type: String) {
        if (acts.remove(type) == null) return
        if (focus == type) { open = false; focus = null }
        refresh()
        rest()
    }

    fun send(p: PendingIntent?) {
        if (p == null) return
        try {
            val o = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            p.send(o.toBundle())
        } catch (t: Throwable) { Log.w(TAG, "send", t) }
    }

    // ---- battery, screen, rotation ----

    private val chargeDone = Runnable { safe { drop("charge") } }

    private var chargeLeft = ""
    private var wireless = false

    /** Time to full from the ROM, shown on the charging card. */
    fun chargeInfo(left: String, noWire: Boolean) {
        chargeLeft = left; wireless = noWire
        val act = acts["charge"] ?: return
        act.sub = left
        if (noWire) act.title = "Wireless charging"
        refresh()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = safe {
            when (i?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    val b = app!!.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    main.removeCallbacks(chargeDone)
                    put(LandAct("charge").apply {
                        title = if (wireless) "Wireless charging" else "Charging"; sub = chargeLeft
                        color = 0xFF35F08A.toInt(); side = { "$b%" }; progress = { b / 100f }
                    })
                    main.postDelayed(chargeDone, wait + 2500L)
                }
                Intent.ACTION_POWER_DISCONNECTED -> drop("charge")
                else -> refresh()
            }
        }
    }

    private val config = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) { main.post { safe { window?.remove(); window = null; refresh() } } }
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() {}
    }

    // ---- system events: ringer, airplane, hotspot, Bluetooth, headphones, low battery, torch ----

    private val alertDone = Runnable { safe { drop("alert") } }

    /** A short notice. [expand] = it also opens into a card. */
    fun alert(id: String, title: String, short: String, glyph: String, color: Int, sub: String = "", expand: Boolean = false) {
        // switching Thunderland on replays the present state: that is not news
        if (SystemClock.uptimeMillis() - armedAt < 2500L) return
        main.removeCallbacks(alertDone)
        put(LandAct("alert").apply {
            key = "$id:$short"; this.title = title; this.sub = sub.ifEmpty { short }; this.glyph = glyph
            this.color = color; this.expand = expand; side = { short }
        })
        main.postDelayed(alertDone, wait + if (expand) 2000L else 500L)
    }

    /** Battery levels from the ROM: fills the card that is already up instead of popping a second one. */
    fun bluetooth(name: String, short: String, info: String) {
        val act = acts["alert"]
        if (act != null && act.key.startsWith("bt:")) {
            act.title = name; act.sub = info; act.side = { short }
            refresh()
        } else alert("bt", name, short, "bt", 0xFF4DA3FF.toInt(), info, true)
    }

    private var hotspotOn = false
    private var armedAt = 0L
    private var full = false

    private fun hotspot() {
        if (!hotspotOn) { drop("hotspot"); return }
        val names = LandFeed.clients
        put(LandAct("hotspot").apply {
            key = "hotspot"; title = "Hotspot"; glyph = "hotspot"; color = 0xFF35F08A.toInt()
            sub = if (names.isEmpty()) "No devices connected" else "${names.size} connected: ${names.joinToString(", ")}"
            side = { "${names.size}" }
            buttons = listOf(LandButton("Turn off", 0, null) { LandFeed.turnHotspotOff() })
        })
    }

    fun hotspotClients(before: List<String>, now: List<String>) {
        if (!hotspotOn) return
        hotspot()
        if (now.size == before.size) return
        val joined = now.size > before.size
        val name = (if (joined) now.toMutableList().also { l -> before.forEach { l.remove(it) } }
            else before.toMutableList().also { l -> now.forEach { l.remove(it) } }).firstOrNull() ?: "Device"
        alert("client", name, if (joined) "Joined" else "Left", "hotspot", if (joined) 0xFF35F08A.toInt() else 0xFFB0B6C3.toInt(),
            "${now.size} on your hotspot", true)
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = safe {
            // the value that is replayed on registering is not an event
            if (i == null || (isInitialStickyBroadcast && i.action != "android.net.wifi.WIFI_AP_STATE_CHANGED")) return@safe
            val grey = 0xFFB0B6C3.toInt()
            val blue = 0xFF4DA3FF.toInt()
            val green = 0xFF35F08A.toInt()
            when (i.action) {
                AudioManager.RINGER_MODE_CHANGED_ACTION -> when (i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)) {
                    AudioManager.RINGER_MODE_SILENT -> alert("ringer", "Sound", "Silent", "mute", 0xFFFF453A.toInt())
                    AudioManager.RINGER_MODE_VIBRATE -> alert("ringer", "Sound", "Vibrate", "vibrate", 0xFFFF9F1C.toInt())
                    AudioManager.RINGER_MODE_NORMAL -> alert("ringer", "Sound", "Ring", "bell", green)
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val on = app!!.getSystemService(PowerManager::class.java).isPowerSaveMode
                    alert("saver", "Battery saver", if (on) "On" else "Off", "battery", if (on) 0xFFFF9F1C.toInt() else grey)
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    val on = app!!.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
                    alert("dnd", "Do Not Disturb", if (on) "On" else "Off", if (on) "mute" else "bell", if (on) 0xFF9B8CFF.toInt() else grey)
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val now = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL &&
                        i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    if (now && !full) alert("full", "Fully charged", "100%", "battery", green, "You can unplug", true)
                    full = now
                }
                LocationManager.MODE_CHANGED_ACTION -> {
                    val on = app!!.getSystemService(LocationManager::class.java).isLocationEnabled
                    alert("location", "Location", if (on) "On" else "Off", "nav", if (on) blue else grey)
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                    BluetoothAdapter.STATE_ON -> alert("btpower", "Bluetooth", "On", "bt", blue)
                    BluetoothAdapter.STATE_OFF -> alert("btpower", "Bluetooth", "Off", "bt", grey)
                }
                "android.nfc.action.ADAPTER_STATE_CHANGED" -> when (i.getIntExtra("android.nfc.extra.ADAPTER_STATE", 0)) {
                    3 -> alert("nfc", "NFC", "On", "nfc", blue)
                    1 -> alert("nfc", "NFC", "Off", "nfc", grey)
                }
                ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED -> {
                    val on = app!!.getSystemService(ConnectivityManager::class.java).restrictBackgroundStatus ==
                        ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
                    alert("saverdata", "Data saver", if (on) "On" else "Off", "download", if (on) green else grey)
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val on = i.getBooleanExtra("state", false)
                    alert("plane", "Airplane mode", if (on) "On" else "Off", "plane", if (on) 0xFFFF9F1C.toInt() else grey)
                }
                "android.net.wifi.WIFI_AP_STATE_CHANGED" -> when (i.getIntExtra("wifi_state", 0)) {
                    13 -> { hotspotOn = true; hotspot() }
                    11 -> { hotspotOn = false; hotspot() }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val on = i.action == BluetoothDevice.ACTION_ACL_CONNECTED
                    val dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    val name = try { dev?.alias ?: dev?.name } catch (_: SecurityException) { null } ?: "Bluetooth device"
                    alert("bt", name, if (on) "Linked" else "Lost", "bt", if (on) blue else grey,
                        if (on) "Connected" else "Disconnected", on)
                }
                Intent.ACTION_HEADSET_PLUG ->
                    if (i.getIntExtra("state", 0) == 1) alert("headset", "Headphones", "In", "headset", blue, "Plugged in", true)
                    else alert("headset", "Headphones", "Out", "headset", grey)
                Intent.ACTION_BATTERY_LOW -> {
                    val b = app!!.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    alert("low", "Low battery", "$b%", "battery", 0xFFFF453A.toInt(), "Connect the charger", true)
                }
            }
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) = safe {
            if (!enabled) { if (acts["torch"]?.key == cameraId) drop("torch"); return@safe }
            put(LandAct("torch").apply {
                key = cameraId; title = "Flashlight"; sub = "On"; color = 0xFFFFD60A.toInt(); side = { "On" }
                buttons = listOf(LandButton("Turn off", 0, null) {
                    try { app!!.getSystemService(CameraManager::class.java).setTorchMode(cameraId, false) }
                    catch (t: Throwable) { Log.w(TAG, "torch", t) }
                })
            })
        }
    }

    private val wifiNet = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = safe {
            @Suppress("DEPRECATION")
            val ssid = try { app!!.getSystemService(WifiManager::class.java).connectionInfo?.ssid?.trim('"') } catch (_: Throwable) { null }
            val name = ssid?.takeIf { it.isNotEmpty() && !it.startsWith("<") } ?: "Wi-Fi"
            alert("wifi", name, "Wi-Fi", "wifi", 0xFF4DA3FF.toInt(), "Connected")
        }
        override fun onLost(network: Network) = safe { alert("wifi", "Wi-Fi", "Lost", "wifi", 0xFFB0B6C3.toInt(), "Disconnected") }
    }

    private val rotation = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = safe {
            val auto = Settings.System.getInt(app!!.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) != 0
            alert("rotate", "Auto rotate", if (auto) "On" else "Off", "rotate", if (auto) 0xFF4DA3FF.toInt() else 0xFFB0B6C3.toInt())
        }
    }

    private val using = LinkedHashMap<String, String>()     // "op|package" -> op

    /** Camera or microphone in use by an app. */
    private val ops = AppOpsManager.OnOpActiveChangedListener { op, _, pkg, active ->
        safe {
            // the assistant listens all the time, that is not news
            if (pkg == app!!.packageName || pkg == "com.google.android.googlequicksearchbox" || pkg == "com.google.android.as") return@safe
            if (active) using["$op|$pkg"] = op else using.remove("$op|$pkg")
            val last = using.entries.lastOrNull()
            if (last == null) { drop("privacy"); return@safe }
            val who = last.key.substringAfter('|')
            val pm = app!!.packageManager
            val label = try { pm.getApplicationLabel(pm.getApplicationInfo(who, 0)).toString() } catch (_: Throwable) { who }
            val camera = last.value == AppOpsManager.OPSTR_CAMERA
            put(LandAct("privacy").apply {
                key = "privacy"; title = if (camera) "Camera in use" else "Microphone in use"; sub = label
                glyph = if (camera) "camera" else "mic"; color = if (camera) 0xFF30D158.toInt() else 0xFFFF9F1C.toInt()
                expand = false; side = { label.take(9) }
            })
        }
    }

    private fun startEvents() {
        try {
            val a = app!!
            armedAt = SystemClock.uptimeMillis()
            val f = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION).apply {
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED); addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(Intent.ACTION_HEADSET_PLUG); addAction(Intent.ACTION_BATTERY_LOW)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED); addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED); addAction(LocationManager.MODE_CHANGED_ACTION)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED); addAction("android.nfc.action.ADAPTER_STATE_CHANGED")
                addAction(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED)
            }
            a.registerReceiver(events, f, Context.RECEIVER_EXPORTED)
            a.getSystemService(CameraManager::class.java).registerTorchCallback(torch, main)
        } catch (t: Throwable) { Log.w(TAG, "events", t) }
        // each on its own: one that the ROM refuses must not take the others with it
        try { app!!.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiNet, main) }
        catch (t: Throwable) { Log.w(TAG, "wifi", t) }
        try { app!!.getSystemService(AppOpsManager::class.java).startWatchingActive(
            arrayOf(AppOpsManager.OPSTR_CAMERA, AppOpsManager.OPSTR_RECORD_AUDIO), { main.post(it) }, ops) }
        catch (t: Throwable) { Log.w(TAG, "privacy", t) }
        app!!.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, rotation)
    }

    private fun stopEvents() {
        val a = app ?: return
        try { a.unregisterReceiver(events) } catch (_: Throwable) {}
        try { a.getSystemService(CameraManager::class.java).unregisterTorchCallback(torch) } catch (_: Throwable) {}
        try { a.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiNet) } catch (_: Throwable) {}
        try { a.getSystemService(AppOpsManager::class.java).stopWatchingActive(ops) } catch (_: Throwable) {}
        try { a.contentResolver.unregisterContentObserver(rotation) } catch (_: Throwable) {}
        using.clear(); told.clear()
    }

    // ---- music ----

    private var controller: MediaController? = null
    private val musicGone = Runnable { safe { drop("music") } }

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> safe { pick(list) } }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = safe { music() }
        override fun onMetadataChanged(metadata: MediaMetadata?) = safe { music() }
        override fun onSessionDestroyed() = safe { pick(activeSessions()) }
    }

    private fun activeSessions(): List<MediaController>? = try {
        app!!.getSystemService(MediaSessionManager::class.java).getActiveSessions(null)
    } catch (t: Throwable) { Log.w(TAG, "media", t); null }

    private fun startMedia() {
        try {
            app!!.getSystemService(MediaSessionManager::class.java).addOnActiveSessionsChangedListener(sessions, null, main)
            pick(activeSessions())
        } catch (t: Throwable) { Log.w(TAG, "media", t) }
    }

    private fun stopMedia() {
        try { app!!.getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessions) } catch (_: Throwable) {}
        controller?.unregisterCallback(mediaCallback); controller = null
    }

    private fun pick(list: List<MediaController>?) {
        // whoever plays wins; else stay with the player we already show
        val next = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list?.firstOrNull { it.sessionToken == controller?.sessionToken }
            ?: list?.firstOrNull()
        if (next?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(mediaCallback)
            controller = next
            next?.registerCallback(mediaCallback, main)
        }
        music()
    }

    private fun music() {
        val c = controller
        val state = c?.playbackState
        val playing = state != null && state.state in intArrayOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING, PlaybackState.STATE_SKIPPING_TO_NEXT, PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING)
        val paused = state?.state == PlaybackState.STATE_PAUSED
        main.removeCallbacks(musicGone)
        // players report "stopped" for a moment between two songs: wait before believing it
        if (c == null || state == null || (!playing && !paused)) { if ("music" in acts) main.postDelayed(musicGone, 1500L); return }
        // a paused player that was never shown stays hidden
        if (paused && "music" !in acts) return
        val meta = c.metadata
        val length = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        fun position(): Long = (state.position +
            if (state.state == PlaybackState.STATE_PLAYING) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0L)
            .coerceIn(0L, if (length > 0) length else Long.MAX_VALUE)
        put(LandAct("music").apply {
            title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Music"
            sub = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
            color = 0xFFFF5FA2.toInt()
            art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            this.playing = playing
            open = c.sessionActivity
            if (length > 0) progress = { position().toFloat() / length }
            buttons = listOf(
                LandButton("Previous", 0, "prev") { c.transportControls.skipToPrevious() },
                LandButton("Play or pause", 0, if (playing) "pause" else "play") { if (playing) c.transportControls.pause() else c.transportControls.play() },
                LandButton("Next", 0, "next") { c.transportControls.skipToNext() })
        })
        // paused music rests in the wings; it leaves only after a long silence
        if (paused) main.postDelayed(musicGone, 10 * 60 * 1000L)
    }

    // ---- notifications: calls, timers, navigation ----

    private var listener: NotificationListenerService? = null

    private fun startNotifications() {
        try {
            val l = object : NotificationListenerService() {
                override fun onListenerConnected() = safe { activeNotifications?.forEach { posted(it) } }
                override fun onNotificationPosted(sbn: StatusBarNotification?) = safe { if (sbn != null) posted(sbn) }
                override fun onNotificationPosted(sbn: StatusBarNotification?, map: NotificationListenerService.RankingMap?) = safe {
                    if (sbn == null) return@safe
                    val r = NotificationListenerService.Ranking()
                    // only what would really make a sound, and nothing Do Not Disturb holds back
                    loud = map != null && map.getRanking(sbn.key, r) && r.importance >= NotificationManager.IMPORTANCE_DEFAULT &&
                        r.matchesInterruptionFilter()
                    posted(sbn)
                    loud = false
                }
                override fun onNotificationRemoved(sbn: StatusBarNotification?) = safe { if (sbn != null) removed(sbn.key) }
            }
            NotificationListenerService::class.java
                .getMethod("registerAsSystemService", Context::class.java, ComponentName::class.java, Int::class.javaPrimitiveType)
                .invoke(l, app, ComponentName(app!!.packageName, "ThunderlandListener"), -1)
            listener = l
        } catch (t: Throwable) { Log.w(TAG, "notifications", t) }
    }

    private fun stopNotifications() {
        try { listener?.let { NotificationListenerService::class.java.getMethod("unregisterAsSystemService").invoke(it) } } catch (_: Throwable) {}
        listener = null
    }

    private val rates = HashMap<String, Pair<Long, Float>>()   // download key -> first time and fraction seen

    /** Time left, worked out from how fast the bar has moved so far. */
    private fun left(key: String, done: Float): String {
        val now = SystemClock.elapsedRealtime()
        val first = rates[key]?.takeIf { it.second <= done } ?: (now to done).also { rates[key] = it }
        val moved = done - first.second
        if (moved < .02f || now - first.first < 3000L) return ""
        val s = ((1f - done) / moved * (now - first.first) / 1000f).toLong()
        return if (s >= 3600) "${s / 3600} h ${s / 60 % 60} min left" else if (s >= 60) "${s / 60} min left" else "$s s left"
    }

    private var loud = false
    private val told = HashMap<String, String>()     // key -> what was already shown for it
    private val notifDone = Runnable { safe { drop("notif") } }

    /** A new message or other notification pops out of the notch. */
    private fun message(sbn: StatusBarNotification, n: Notification) {
        val x = n.extras ?: return
        val name = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (!loud || int(KEY_NOTIF, 1) == 0) return
        if (n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || sbn.packageName == app!!.packageName) return
        if (name.isEmpty() && body.isEmpty()) return
        val seen = "$name|$body"
        val before = told.put(sbn.key, seen)
        if (before == seen || (before != null && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) return
        val pm = app!!.packageManager
        val from = try { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { "" }
        val locked = app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        main.removeCallbacks(notifDone)
        acts.remove("notif")
        put(LandAct("notif").apply {
            key = sbn.key
            // no names or text on the lock screen
            title = if (locked) from else name.ifEmpty { from }
            sub = if (locked) "New notification" else body
            color = tint(n.color)
            open = n.contentIntent
            icon = try {
                (if (locked) null else n.getLargeIcon()?.loadDrawable(app!!)) ?: pm.getApplicationIcon(sbn.packageName)
            } catch (_: Throwable) { null }
            side = { from.take(10) }
            buttons = if (locked) emptyList() else n.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() }.take(2).map { a ->
                LandButton(a.title?.toString().orEmpty().take(18), 0, null) { send(a.actionIntent); drop("notif") }
            }
        })
        main.postDelayed(notifDone, wait + 3000L)
    }

    /** The app's own colour, brightened until it reads on black. */
    fun tint(color: Int): Int {
        if (color == 0) return 0xFF4DA3FF.toInt()
        var c = color or 0xFF000000.toInt()
        var tries = 0
        while (Color.luminance(c) < .25f && tries++ < 6) c = Color.rgb(
            Color.red(c) + (255 - Color.red(c)) / 4, Color.green(c) + (255 - Color.green(c)) / 4, Color.blue(c) + (255 - Color.blue(c)) / 4)
        return c
    }

    private fun removed(key: String, updated: Boolean = false) {
        rates.remove(key)
        val done = acts["progress"]?.takeIf { it.key == key && it.progress() >= .95f }
        if (done != null) alert("done", done.title, "Done", "done", 0xFF35F08A.toInt(), "Download complete", true)
        for (type in acts.values.filter { it.key == key && !(updated && (it.type == "notif" || it.type == "ongoing")) }.map { it.type }) drop(type)
    }

    private fun posted(sbn: StatusBarNotification) {
        if (!running) return
        val n = sbn.notification ?: return
        val x = n.extras ?: return
        val chrono = x.getBoolean("android.showChronometer")
        val down = x.getBoolean("android.chronometerCountDown")
        val ongoing = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0
        val callType = x.getInt("android.callType", 0)
        fun intent(k: String) = x.getParcelable(k, PendingIntent::class.java)
        val answer = intent("android.answerIntent")
        val max = x.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val type = when {
            n.category == Notification.CATEGORY_CALL && (ongoing || callType != 0 || n.fullScreenIntent != null) -> "call"
            n.category == Notification.CATEGORY_NAVIGATION && ongoing -> "nav"
            ongoing && ((chrono && down) || n.category == Notification.CATEGORY_STOPWATCH ||
                (sbn.packageName.contains("deskclock") && !n.actions.isNullOrEmpty())) -> "timer"
            ongoing && max > 0 && n.category != Notification.CATEGORY_TRANSPORT -> "progress"
            else -> {
                // a paused timer or download keeps its place while its notification still looks alive
                acts.values.firstOrNull { it.key == sbn.key && it.type in listOf("nav", "timer", "progress") }
                    ?.takeIf { ongoing || max > 0 }?.type
                    ?: run { removed(sbn.key, updated = true); message(sbn, n); return }
            }
        }
        val name = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val at = n.`when`
        fun clock(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format("%02d:%02d", s / 60, s % 60)
        }
        val own = n.actions?.take(3)?.map { a ->
            val label = a.title?.toString().orEmpty().filter { it.isLetterOrDigit() || it in " +:.-" }.trim()
            LandButton(label, 0, LandIcons.forAction(label)) { send(a.actionIntent) }
        }.orEmpty()
        put(LandAct(type).apply {
            key = sbn.key
            title = name.ifEmpty { if (type == "call") "Call" else if (type == "nav") "Navigation" else if (type == "progress") "Download" else "Timer" }
            sub = text
            open = n.contentIntent ?: n.fullScreenIntent
            icon = try { (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(app!!) } catch (_: Throwable) { null }
            color = when (type) { "call" -> 0xFF30D158.toInt(); "nav" -> 0xFF4DA3FF.toInt(); "progress" -> 0xFF4DA3FF.toInt(); else -> 0xFFFF9F1C.toInt() }
            if (type == "progress") {
                glyph = "download"
                val now = x.getInt(Notification.EXTRA_PROGRESS, 0)
                val part = (now.toFloat() / max).coerceIn(0f, 1f)
                progress = { part }
                val pm = app!!.packageManager
                val from = try { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { "" }
                icon = try { pm.getApplicationIcon(sbn.packageName) } catch (_: Throwable) { icon }
                sub = listOf(from, "${(part * 100).toInt()}%", left(sbn.key, part), text).filter { it.isNotEmpty() }.joinToString("  ·  ")
            }
            side = when {
                type == "progress" -> { val pc = (progress() * 100).toInt(); { "$pc%" } }
                chrono && down -> { { clock(at - System.currentTimeMillis()) } }
                chrono || (type == "call" && answer == null && x.getBoolean("android.showWhen")) -> { { clock(System.currentTimeMillis() - at) } }
                type == "nav" -> { { name.take(9) } }
                else -> { { title.take(9) } }
            }
            ringing = type == "call" && (callType == 1 || (callType == 0 && answer != null))
            buttons = if (ringing) {
                val no = intent("android.declineIntent")
                if (answer != null && no != null) listOf(
                    LandButton("Decline", 0xFFFF453A.toInt(), "close") { send(no) },
                    LandButton("Answer", 0xFF30D158.toInt(), "phone") { send(answer) })
                else own.take(2)
            } else {
                val end = intent("android.hangUpIntent")
                if (end != null) own.take(2) + LandButton("Hang up", 0xFFFF453A.toInt(), "hangup") { send(end) } else own
            }
        })
    }
}
