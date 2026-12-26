package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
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
    const val KEY_TEST = "thunder_land_test"         // the settings page writes a new number to ask for a test activity
    private const val TAG = "Thunderland"
    val PRIORITY = listOf("call", "charge", "nav", "timer", "music", "test")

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
        put(LandAct("test").apply { title = "Thunderland"; sub = "Notch test"; color = 0xFF4DA3FF.toInt(); side = { "Test" } })
        focus = "test"; hidden = true; open = false
        refresh()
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
    }

    private fun stop() {
        running = false
        val a = app ?: return
        main.removeCallbacksAndMessages(null)
        try { a.unregisterReceiver(receiver) } catch (_: Throwable) {}
        try { a.unregisterComponentCallbacks(config) } catch (_: Throwable) {}
        stopMedia()
        stopNotifications()
        acts.clear(); focus = null; open = false; hidden = false
        window?.remove(); window = null
    }

    /** The notification shade is open (from the stock shade's expanded height): stay out of its way. */
    fun shade(expanded: Boolean) {
        if (expanded == shade) return
        shade = expanded
        if (running) main.post { safe { refresh() } }
    }

    private fun blocked(): Boolean {
        val a = app!!
        return shade || !a.getSystemService(PowerManager::class.java).isInteractive ||
            a.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            a.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    /** Shows or removes the windows to match the state. */
    fun refresh() {
        if (!running || broken) { window?.remove(); window = null; return }
        if (focus !in acts) focus = PRIORITY.firstOrNull { it in acts }
        if (focus == null) { open = false; hidden = false }
        if ((focus == null && !naagOut && window?.naagBusy() != true) || blocked()) { window?.remove(); window = null; return }
        val w = window ?: LandWindow(app!!).also { window = it; it.add() }
        w.changed()
    }

    private val autoRest = Runnable {
        safe {
            if (focus == null || ringing) return@safe
            if (open) { open = false; refresh(); rest() }
            else if (!hidden) {
                val w = window
                if (naag && !naagOut && w != null) w.tuck { hidden = true; refresh() }
                else { hidden = true; refresh() }
            }
        }
    }

    /** Card goes back to the capsule, the capsule goes to the wings, after a while. */
    fun rest() {
        main.removeCallbacks(autoRest)
        if (focus == null || hidden || ringing) return
        main.postDelayed(autoRest, if (open) wait + 1000L else wait)
    }

    private fun put(act: LandAct) {
        val old = acts[act.type]
        val fresh = old == null || (act.ringing && !old.ringing)
        acts[act.type] = act
        if (fresh) {
            focus = if (ringing) "call" else act.type
            hidden = false
            open = act.ringing
        }
        if (old != null && old.ringing && !act.ringing) open = false
        refresh()
        if (fresh) { window?.visit(); rest() }
    }

    private fun drop(type: String) {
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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = safe {
            when (i?.action) {
                Intent.ACTION_POWER_CONNECTED -> {
                    val b = app!!.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    main.removeCallbacks(chargeDone)
                    put(LandAct("charge").apply {
                        title = "Charging"; color = 0xFF35F08A.toInt(); side = { "$b%" }; progress = { b / 100f }
                    })
                    main.postDelayed(chargeDone, wait + 1000L)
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

    // ---- music ----

    private var controller: MediaController? = null
    private val musicGone = Runnable { safe { drop("music") } }

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> safe { pick(list) } }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = safe { music() }
        override fun onMetadataChanged(metadata: MediaMetadata?) = safe { music() }
        override fun onSessionDestroyed() = safe { pick(null) }
    }

    private fun startMedia() {
        try {
            val m = app!!.getSystemService(MediaSessionManager::class.java)
            m.addOnActiveSessionsChangedListener(sessions, null, main)
            pick(m.getActiveSessions(null))
        } catch (t: Throwable) { Log.w(TAG, "media", t) }
    }

    private fun stopMedia() {
        try { app!!.getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(sessions) } catch (_: Throwable) {}
        controller?.unregisterCallback(mediaCallback); controller = null
    }

    private fun pick(list: List<MediaController>?) {
        val next = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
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
        val playing = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING
        // a paused player that was never shown stays hidden
        if (c == null || state == null || (!playing && (state.state != PlaybackState.STATE_PAUSED || "music" !in acts))) {
            main.removeCallbacks(musicGone); drop("music"); return
        }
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
        main.removeCallbacks(musicGone)
        if (!playing) main.postDelayed(musicGone, wait)
    }

    // ---- notifications: calls, timers, navigation ----

    private var listener: NotificationListenerService? = null

    private fun startNotifications() {
        try {
            val l = object : NotificationListenerService() {
                override fun onListenerConnected() = safe { activeNotifications?.forEach { posted(it) } }
                override fun onNotificationPosted(sbn: StatusBarNotification?) = safe { if (sbn != null) posted(sbn) }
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

    private fun removed(key: String) {
        for (type in acts.values.filter { it.key == key }.map { it.type }) drop(type)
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
        val type = when {
            n.category == Notification.CATEGORY_CALL && (ongoing || callType != 0 || n.fullScreenIntent != null) -> "call"
            n.category == Notification.CATEGORY_NAVIGATION && ongoing -> "nav"
            ongoing && ((chrono && down) || n.category == Notification.CATEGORY_STOPWATCH ||
                (sbn.packageName.contains("deskclock") && !n.actions.isNullOrEmpty())) -> "timer"
            else -> { removed(sbn.key); return }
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
            title = name.ifEmpty { if (type == "call") "Call" else if (type == "nav") "Navigation" else "Timer" }
            sub = text
            open = n.contentIntent ?: n.fullScreenIntent
            icon = try { (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(app!!) } catch (_: Throwable) { null }
            color = when (type) { "call" -> 0xFF30D158.toInt(); "nav" -> 0xFF4DA3FF.toInt(); else -> 0xFFFF9F1C.toInt() }
            side = when {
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
