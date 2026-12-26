package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.DownloadManager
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
import android.hardware.display.DisplayManager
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
import android.provider.AlarmClock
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
    var owner = ""                     // package of the app behind it, for opening
    var appName = ""                   // its name, shown on a notification card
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
    var times: (() -> Pair<String, String>)? = null   // played and full length, under the music bar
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
    const val KEY_ALWAYS = "thunder_land_always"   // 1 = the wings stay when nothing is going on
    const val KEY_RECENT = "thunder_land_recent" // recent apps under an opened card, default on
    const val KEY_REMIND = "thunder_land_remind" // reminders about hotspot and torch, default on
    const val KEY_PLAY = "thunder_land_play"     // the resting Naag plays between the wings, default on
    const val KEY_TEST = "thunder_land_test"         // the settings page writes a new number to ask for a test activity
    private const val TAG = "Thunderland"
    private const val HEADS_UP = "heads_up_notifications_enabled"
    val PRIORITY = listOf("call", "alert", "notif", "charge", "record", "record_screen", "privacy", "nav", "timer", "torch", "progress", "ongoing", "music", "sports", "hotspot", "test", "idle")

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var running = false
    private var broken = false
    private var failures = 0
    private val dismissed = HashMap<String, String>()   // type -> the one the user swiped away
    private var shade = false
    private var window: LandWindow? = null

    val acts = LinkedHashMap<String, LandAct>()
    var focus: String? = null
    var open = false
    var userOpen = false               // the person opened the card: only then the other activities are listed
    var hidden = false
    var naag = false
    var naagOut = false
    var notchW = 0
        private set
    var notchHt = 0
        private set
    var wingLen = 50
        private set
    private var wait = 3000L
    private var lastTest = 0
    private var always = false
    private var recentOn = true
    private var remindOn = true
    var playOn = true
        private set
    var recent: List<Pair<Drawable, () -> Unit>> = emptyList()   // recent apps, under an opened card
        private set
    private var recentAt = 0L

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
        for (k in listOf(KEY_ON, KEY_STYLE, KEY_OUT, KEY_NOTCH_W, KEY_NOTCH_H, KEY_WING, KEY_TIME, KEY_TEST, KEY_NOTIF, KEY_ALWAYS, KEY_RECENT, KEY_REMIND, KEY_PLAY))
            context.contentResolver.registerContentObserver(Settings.System.getUriFor(k), false, o)
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(HEADS_UP), false, object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) { safe { syncHeadsUp() } }
        })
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
        main.post {
            try { stop() } catch (e: Throwable) { Log.e(TAG, "stop", e) }
            // try again a few times: one bad notification must not switch the island off until a restart
            if (++failures <= 5) main.postDelayed({ broken = false; safe { settings() } }, 4000L)
        }
    }

    private fun int(key: String, def: Int): Int = Settings.System.getInt(app!!.contentResolver, key, def)

    private fun settings() {
        if (broken) return
        val on = int(KEY_ON, 0) != 0
        naag = int(KEY_STYLE, 0) == 1
        naagOut = naag && int(KEY_OUT, 0) != 0
        always = int(KEY_ALWAYS, 0) != 0
        recentOn = int(KEY_RECENT, 1) != 0
        remindOn = int(KEY_REMIND, 1) != 0
        playOn = int(KEY_PLAY, 1) != 0
        if (!recentOn) recent = emptyList()
        wait = longArrayOf(2000L, 3000L, 5000L)[int(KEY_TIME, 1).coerceIn(0, 2)]
        val w = int(KEY_NOTCH_W, 45)
        val h = int(KEY_NOTCH_H, 31)
        val wing = int(KEY_WING, 50).coerceIn(40, 70)
        // the windows measure the notch once: build them again when the size changes
        if (w != notchW || h != notchHt || wing != wingLen) { notchW = w; notchHt = h; wingLen = wing; window?.remove(); window = null }
        if (on && !running) start() else if (!on && running) stop()
        refresh()
        val test = int(KEY_TEST, 0)
        if (test != lastTest) { lastTest = test; if (running) test() }
        syncHeadsUp()
    }

    /** While the island shows the notifications the stock heads-up is off; it comes back with either switch off. */
    private fun syncHeadsUp() {
        val cr = app?.contentResolver ?: return
        try {
            val want = running && !broken && listener != null && int(KEY_NOTIF, 1) != 0
            // read by the smali hook in PeekDisabledSuppressor.shouldSuppress (same process)
            System.getProperties()["thunder.hun.off"] = want
            val ours = Settings.Secure.getInt(cr, "thunder_land_hun_set", 0) == 1
            if (want && Settings.Global.getInt(cr, HEADS_UP, 1) != 0) {
                Settings.Global.putInt(cr, HEADS_UP, 0); Settings.Secure.putInt(cr, "thunder_land_hun_set", 1)
            } else if (!want && ours) {
                Settings.Global.putInt(cr, HEADS_UP, 1); Settings.Secure.putInt(cr, "thunder_land_hun_set", 0)
            }
        } catch (t: Throwable) { Log.w(TAG, "heads-up", t) }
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
        armedAt = SystemClock.uptimeMillis()
        val a = app!!
        val f = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply {
            addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        a.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
        a.registerComponentCallbacks(config)
        a.getSystemService(DisplayManager::class.java).registerDisplayListener(display, main)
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
        try { a.getSystemService(DisplayManager::class.java).unregisterDisplayListener(display) } catch (_: Throwable) {}
        stopMedia()
        stopNotifications()
        stopEvents()
        LandReply.close()
        LandFeed.stop()
        hotspotOn = false
        acts.clear(); focus = null; open = false; hidden = false
        dismissed.clear()
        window?.remove(); window = null
        syncHeadsUp()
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
        return !a.getSystemService(PowerManager::class.java).isInteractive
    }

    /** Shows or removes the windows to match the state. */
    fun refresh() {
        if (!running || broken) { window?.remove(); window = null; return }
        idle()
        if (focus !in acts) focus = PRIORITY.firstOrNull { it in acts }
        if (focus == null) { open = false; hidden = false }
        if (blocked()) { window?.remove(); window = null; return }
        if (focus == null && !naagOut && window?.naagBusy() != true) {
            // nothing left: shrink back into the notch first, then take the windows away
            window?.leave { safe { if (current == null) { window?.remove(); window = null } } }
            return
        }
        if (open && userOpen) loadRecent()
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
            userOpen = false; open = true; refresh(); rest()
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

    /** A tap anywhere else only shrinks the open card to the pill, which then stays for its own time. */
    fun outside() {
        if (!open || ringing) return
        hold()
        open = false
        refresh()
        rest()
    }

    /** Swiped away: it stays away until it ends or changes. */
    fun dismiss(act: LandAct) {
        if (act.ringing || act.type == "idle") return
        hold()
        dismissed[act.type] = act.key + act.title
        acts.remove(act.type)
        if (focus == act.type) { focus = null; open = false }
        refresh()
        if (focus != null) { hidden = true; refresh() }
    }

    /** The pill comes out of the notch first, then opens. */
    private fun pop(act: LandAct) {
        hold()
        rest()
        if (act.expand && !act.ringing) main.postDelayed(autoOpen, if (naag && !naagOut) 1400L else 420L)
    }

    fun put(act: LandAct) {
        if (dismissed[act.type] == act.key + act.title) return
        dismissed.remove(act.type)
        val old = acts[act.type]
        // what was already running when SystemUI started comes back quietly, in the wings
        val restored = old == null && !act.ringing && act.type != "test" && SystemClock.uptimeMillis() - armedAt < 2500L
        val fresh = old == null || (act.ringing && !old.ringing) || ((act.type == "alert" || act.type == "notif") && old.key != act.key)
        val newSong = !fresh && act.type == "music" && (old?.title != act.title || old?.playing != act.playing) &&
            !(open && focus == "music")   // never close the card under the finger
        acts[act.type] = act
        // nothing may cover or collapse a ringing call
        val take = (fresh || newSong) && (!ringing || act.ringing)
        if (take) {
            focus = act.type
            hidden = false
            userOpen = false
            open = act.ringing
            if (restored) hidden = true
        }
        if (old != null && old.ringing && !act.ringing) open = false
        refresh()
        if (take) { window?.visit(); if (restored) return; if (fresh) pop(act) else rest() }
    }

    fun drop(type: String) {
        dismissed.remove(type)
        if (acts.remove(type) == null) return
        if (focus == type) { open = false; focus = null }
        refresh()
        rest()
    }

    fun send(p: PendingIntent?): Boolean {
        if (p == null) return false
        return try {
            val o = ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
            p.send(o.toBundle())
            true
        } catch (t: Throwable) { Log.w(TAG, "send", t); false }
    }

    /** A tap on a card: the notification's own screen, else the app, else the matching Settings page. */
    fun openAct(act: LandAct) {
        if (act.type == "idle") return   // the resting card has only its buttons
        unlock()
        if (!send(act.open)) {
            val i = fallback(act)
            if (i != null) try { app!!.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (t: Throwable) { Log.w(TAG, "open", t) }
        }
        if (act.type == "notif") drop("notif")
    }

    private fun unlock() {
        if (!app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
        try {
            val wms = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            wms.javaClass.methods.first { it.name == "dismissKeyguard" }.invoke(wms, null, null)
        } catch (t: Throwable) { Log.w(TAG, "unlock", t) }
    }

    private fun fallback(act: LandAct): Intent? {
        if (act.owner.isNotEmpty()) app!!.packageManager.getLaunchIntentForPackage(act.owner)?.let { return it }
        val id = if (act.type == "alert") act.key.substringBefore(':') else act.type
        val action = when (id) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bt", "btpower", "headset" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot", "client" -> "android.settings.TETHER_SETTINGS"
            "plane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "ringer" -> Settings.ACTION_SOUND_SETTINGS
            "dnd" -> "android.settings.ZEN_MODE_SETTINGS"
            "saver" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "saverdata" -> "android.settings.DATA_SAVER_SETTINGS"
            "charge", "low", "full" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "nfc" -> Settings.ACTION_NFC_SETTINGS
            "vpn" -> Settings.ACTION_VPN_SETTINGS
            "rotate" -> Settings.ACTION_DISPLAY_SETTINGS
            "alarm", "timer" -> AlarmClock.ACTION_SHOW_ALARMS
            "progress", "done" -> DownloadManager.ACTION_VIEW_DOWNLOADS
            "record", "record_screen", "privacy" -> Settings.ACTION_PRIVACY_SETTINGS
            "music", "now" -> return Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            "call" -> Intent.ACTION_DIAL
            else -> Settings.ACTION_SETTINGS
        }
        return Intent(action)
    }

    /** Stop on the recording card: the recorder's own Stop action (it saves the file), else end the projection. */
    fun stopCapture(record: Boolean) {
        if (record) {
            val stop = try {
                listener?.activeNotifications?.filter {
                    val who = "${it.packageName} ${it.notification.channelId}".lowercase()
                    "record" in who && ("screen" in who || it.packageName == app!!.packageName)
                }?.flatMap { it.notification.actions?.toList().orEmpty() }
                    ?.firstOrNull { it.title?.toString()?.contains("stop", true) == true }
            } catch (t: Throwable) { Log.w(TAG, "record stop", t); null }
            if (stop != null && send(stop.actionIntent)) return
        }
        try {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "media_projection")
            val service = Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
            val m = service.javaClass.methods.first { it.name == "stopActiveProjection" }
            // newer Android wants a stop reason (0 = unknown)
            if (m.parameterTypes.isEmpty()) m.invoke(service) else m.invoke(service, 0)
        } catch (t: Throwable) { Log.w(TAG, "projection stop", t) }
    }

    // ---- always on: the resting island ----

    /** With "Always on" and nothing else going on, a quiet activity holds the wings. Upright screen only. */
    private fun idle() {
        val want = always && app!!.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE &&
            acts.keys.none { it != "idle" }
        if (!want) {
            if (acts.remove("idle") != null && focus == "idle") { focus = null; open = false }
            return
        }
        if ("idle" in acts) return
        val act = LandAct("idle")
        var read = 0L
        var short = ""
        act.title = "Thunderland"
        act.glyph = "bolt"
        act.expand = false
        // read again at most every 5 s: this is asked for on every frame
        act.side = {
            val now = SystemClock.elapsedRealtime()
            if (read == 0L || now - read > 5000L) { read = now; short = glance(act) }
            short
        }
        act.buttons = listOf(
            LandButton("Torch", 0, null) { torchOn() },
            LandButton("Camera", 0, null) { start(Intent("android.media.action.STILL_IMAGE_CAMERA")) },
            LandButton("Alarms", 0, null) { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)) })
        act.side()
        acts["idle"] = act
        focus = "idle"; open = false; hidden = true
    }

    /** What matters right now: a low battery first, then waiting notifications, else the battery. */
    private fun glance(act: LandAct): String {
        val battery = app!!.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val locked = app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val notes = try {
            listener?.activeNotifications?.filter { it.isClearable && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.orEmpty()
        } catch (_: Throwable) { emptyList() }
        val waiting = notes.size
        // who they are from, busiest first; no app names on the lock screen
        val from = if (locked) "" else notes.groupingBy { it.packageName }.eachCount().entries.sortedByDescending { it.value }
            .take(2).joinToString(", ") { "${label(it.key)} ${it.value}" }
        val alarm = app!!.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock
            ?.takeIf { it.triggerTime - System.currentTimeMillis() < 12 * 3600_000L }
            ?.let { android.text.format.DateFormat.getTimeFormat(app!!).format(java.util.Date(it.triggerTime)) }
        val low = battery <= 20
        act.color = if (low) 0xFFFF453A.toInt() else 0xFF8FA8FF.toInt()
        act.title = if (waiting > 0) "$waiting notifications" else "All caught up"
        act.sub = listOfNotNull(if (low) "Charge me: $battery%" else null, from.ifEmpty { null },
            alarm?.let { "Alarm $it" }, if (low) null else "Battery $battery%").joinToString("  ·  ")
        return if (!low && waiting > 0) "$waiting new" else "$battery%"
    }

    private fun label(pkg: String): String = try {
        val pm = app!!.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg.substringAfterLast('.') }

    /** Read again when a card is opened, at most every 2 s; nothing on the lock screen. */
    private fun loadRecent() {
        if (!recentOn) { recent = emptyList(); return }
        if (app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked) { recent = emptyList(); return }
        val now = SystemClock.elapsedRealtime()
        if (recent.isNotEmpty() && now - recentAt < 2000L) return
        recentAt = now
        recent = recents()
    }

    /** Up to twelve recent apps, newest first; a tap switches to that task. */
    private fun recents(): List<Pair<Drawable, () -> Unit>> = try {
        val pm = app!!.packageManager
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        @Suppress("DEPRECATION")
        val tasks = app!!.getSystemService(android.app.ActivityManager::class.java)
            .getRecentTasks(30, android.app.ActivityManager.RECENT_IGNORE_UNAVAILABLE)
        tasks.mapNotNull { task ->
            val pkg = task.baseIntent.component?.packageName ?: return@mapNotNull null
            if (pkg == home || pkg == app!!.packageName) return@mapNotNull null
            val icon = try { pm.getApplicationIcon(pkg) } catch (_: Throwable) { return@mapNotNull null }
            val id = task.taskId
            pkg to (icon to { switchTo(id) })
        }.distinctBy { it.first }.take(12).map { it.second }
    } catch (t: Throwable) { Log.w(TAG, "recents", t); emptyList() }

    private fun switchTo(id: Int) {
        unlock()
        try {
            val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
            Class.forName("android.app.IActivityTaskManager")
                .getMethod("startActivityFromRecents", Int::class.javaPrimitiveType, android.os.Bundle::class.java)
                .invoke(service, id, null)
        } catch (t: Throwable) { Log.w(TAG, "switch", t) }
    }

    private fun torchOn() {
        try {
            val cm = app!!.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            cm.setTorchMode(id, true)
        } catch (t: Throwable) { Log.w(TAG, "torch", t) }
    }

    private fun start(i: Intent) {
        unlock()
        try { app!!.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (t: Throwable) { Log.w(TAG, "start", t) }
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
                else -> { if (i?.action == Intent.ACTION_SCREEN_OFF) LandReply.close(); refresh() }
            }
        }
    }

    private val relayout = Runnable {
        safe { if (window?.stale() == true) { window?.remove(); window = null; refresh() } }
    }

    /** After a turn of the screen (also 90 to 270, which is no configuration change) the windows are built again. */
    private fun relayoutSoon() {
        main.removeCallbacks(relayout)
        main.post(relayout); main.postDelayed(relayoutAgain, 350L)
    }
    private val relayoutAgain = Runnable { relayout.run() }

    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) { if (displayId == 0) relayoutSoon() }
    }

    private val config = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) { relayoutSoon() }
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

    /** Asks once, after a while, about something that was left on. */
    private fun remind(title: String, sub: String, glyph: String, off: () -> Unit) {
        if (!remindOn) return
        main.removeCallbacks(alertDone)
        put(LandAct("alert").apply {
            key = "remind:$title"; this.title = title; this.sub = sub; this.glyph = glyph
            color = 0xFFFF9F1C.toInt(); side = { "On" }
            buttons = listOf(
                LandButton("Turn off", 0xFFFF453A.toInt(), null) { off(); drop("alert") },
                LandButton("Keep on", 0, null) { drop("alert") })
        })
        main.postDelayed(alertDone, 12_000L)
    }

    private val hotspotUnused = Runnable {
        safe {
            if (hotspotOn && LandFeed.clients.isEmpty())
                remind("Hotspot unused", "No one is connected", "hotspot") { LandFeed.turnHotspotOff() }
        }
    }

    private fun hotspot() {
        main.removeCallbacks(hotspotUnused)
        if (!hotspotOn) { drop("hotspot"); return }
        val names = LandFeed.clients
        if (names.isEmpty()) main.postDelayed(hotspotUnused, 2 * 60_000L)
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

    private var torchId = ""
    private val torchLeft = Runnable {
        safe {
            remind("Flashlight still on", "On for 3 minutes", "torch") {
                try { app!!.getSystemService(CameraManager::class.java).setTorchMode(torchId, false) }
                catch (t: Throwable) { Log.w(TAG, "torch", t) }
            }
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) = safe {
            main.removeCallbacks(torchLeft)
            if (!enabled) { if (acts["torch"]?.key == cameraId) drop("torch"); return@safe }
            torchId = cameraId
            main.postDelayed(torchLeft, 3 * 60_000L)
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
                owner = who
                key = "privacy"; title = if (camera) "Camera in use" else "Microphone in use"; sub = label
                glyph = if (camera) "camera" else "mic"; color = if (camera) 0xFF30D158.toInt() else 0xFFFF9F1C.toInt()
                expand = false; side = { label.take(9) }
            })
        }
    }

    private fun startEvents() {
        try {
            val a = app!!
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
        val justStarted = SystemClock.uptimeMillis() - armedAt < 2500L &&
            SystemClock.elapsedRealtime() - state.lastPositionUpdateTime < 10 * 60 * 1000L
        if (paused && "music" !in acts && !justStarted) return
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
            owner = c.packageName
            if (length > 0) progress = { position().toFloat() / length }
            fun clock(ms: Long): String {
                val s = ms / 1000
                return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format("%d:%02d", s / 60, s % 60)
            }
            if (length > 0) times = { clock(position()) to clock(length) }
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
    private var quietKey = ""
    private var quietUntil = 0L
    private val told = HashMap<String, String>()     // key -> what was already shown for it
    private val notifDone: Runnable = Runnable {
        safe {
            if (open && userOpen && focus == "notif") main.postDelayed(notifAgain, 2000L) else drop("notif")
        }
    }
    private val notifAgain: Runnable = Runnable { notifDone.run() }

    /** A new message or other notification pops out of the notch. */
    private fun message(sbn: StatusBarNotification, n: Notification) {
        val x = n.extras ?: return
        val name = x.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (!loud || int(KEY_NOTIF, 1) == 0) return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // a ringing alarm is ongoing but must still be seen
        if (n.category != Notification.CATEGORY_ALARM &&
            n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        if (n.category == Notification.CATEGORY_TRANSPORT || sbn.packageName == app!!.packageName) return
        if (name.isEmpty() && body.isEmpty()) return
        val seen = "$name|$body"
        val before = told.put(sbn.key, seen)
        if (before == seen || (before != null && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)) return
        if (sbn.key == quietKey && SystemClock.elapsedRealtime() < quietUntil) return
        val pm = app!!.packageManager
        val from = try { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() } catch (_: Throwable) { "" }
        val locked = app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        main.removeCallbacks(notifDone); main.removeCallbacks(notifAgain)
        acts.remove("notif")
        put(LandAct("notif").apply {
            key = sbn.key
            // no names or text on the lock screen
            title = if (locked) from else name.ifEmpty { from }
            sub = if (locked) "New notification" else x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.replace('\n', ' ') ?: body
            color = tint(n.color)
            owner = sbn.packageName; appName = from
            open = n.contentIntent ?: n.fullScreenIntent
            icon = try {
                (if (locked) null else n.getLargeIcon()?.loadDrawable(app!!)) ?: pm.getApplicationIcon(sbn.packageName)
            } catch (_: Throwable) { null }
            side = { from.take(10) }
            val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
            val who = title
            val said = sub
            val key = sbn.key
            buttons = if (locked) emptyList() else listOfNotNull(reply?.let { a ->
                LandButton("Reply", 0xFF2F7BFF.toInt(), null) {
                    drop("notif")
                    // the app updates its notification after a reply: that is not news
                    LandReply.open(app!!, who, said, a) { quietKey = key; quietUntil = SystemClock.elapsedRealtime() + 5000L }
                }
            }) + n.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() }.take(2).map { a ->
                LandButton(a.title?.toString().orEmpty().take(18), 0, null) { send(a.actionIntent); drop("notif") }
            }
        })
        main.postDelayed(notifDone, wait + 4000L)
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
            key = sbn.key; owner = sbn.packageName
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
