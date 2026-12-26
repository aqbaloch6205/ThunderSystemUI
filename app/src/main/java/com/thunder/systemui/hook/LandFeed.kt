package com.thunder.systemui.hook

import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.function.Function

/**
 * Two sources beside the notifications:
 *  - the ROM's Dynamic Bar event list (`IslandEventRepository`), handed over by a small smali hook through
 *    `System.getProperties()["thunder.island.sink"]`. While Thunderland runs, the hook gets an empty list back,
 *    so the ROM's own bar stays empty.
 *  - the tethering service, for the devices on the hotspot.
 */
internal object LandFeed {
    private const val TAG = "Thunderland"
    private const val SINK = "thunder.island.sink"
    private const val HOOK = "thunder.island.hook"
    private const val BAR = "ax_dynamic_bar_enabled"
    private const val BAR_SET = "thunder_land_bar_set"
    private const val TYPES = "ax_dynamic_bar_events"          // JSON list of the event types switched off in the ROM
    private const val TYPES_OLD = "thunder_land_bar_events"
    // shown from a better source of our own, or nothing a person needs to see
    private val OWN = setOf("Media", "Call", "Notification", "AppSwitch", "RingerMode", "Torch", "Hotspot", "Charging",
        "Timer", "Stopwatch", "Bluetooth", "Alarm", "AudioRecording", "Vpn", "Clipboard", "BiometricUnlock", "NowPlaying",
        "Sports", "PromotedOngoing", "KeyguardIndication", "AospChip")

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    @Volatile private var active = false
    private var last: List<Any> = emptyList()
    private val seen = HashMap<String, String>()

    fun install(context: Context) {
        app = context
        System.getProperties()[SINK] = Function<Any?, Any?> { list ->
            try {
                val copy = (list as? List<*>)?.filterNotNull().orEmpty()
                main.post { Thunderland.safe { last = copy; if (active) { takeBar(); apply(copy) } } }
                if (active) java.util.Collections.emptyList<Any>() else list
            } catch (t: Throwable) { Log.w(TAG, "feed", t); list }
        }
    }

    fun start() {
        active = true
        if (System.getProperties()[HOOK] != null) takeBar()
        seen.clear()
        apply(last)
        startTethering()
    }

    fun stop() {
        active = false
        stopTethering()
        val cr = app?.contentResolver ?: return
        try {
            if (Settings.Secure.getInt(cr, BAR_SET, 0) == 1) {
                Settings.Secure.putInt(cr, BAR, 0); Settings.Secure.putInt(cr, BAR_SET, 0)
            }
            Settings.Secure.getString(cr, TYPES_OLD)?.takeIf { it.isNotEmpty() }?.let {
                Settings.Secure.putString(cr, TYPES, it); Settings.Secure.putString(cr, TYPES_OLD, "")
            }
        } catch (t: Throwable) { Log.w(TAG, "bar restore", t) }
    }

    /** The ROM only collects events while its bar is enabled; remember that it was us who switched it on. */
    private fun takeBar() {
        val cr = app?.contentResolver ?: return
        try {
            if (Settings.Secure.getInt(cr, BAR_SET, 0) == 2) { Settings.Secure.putInt(cr, BAR, 1); Settings.Secure.putInt(cr, BAR_SET, 0) }
            if (Settings.Secure.getInt(cr, BAR, 0) != 1) {
                Settings.Secure.putInt(cr, BAR, 1); Settings.Secure.putInt(cr, BAR_SET, 1)
            }
            // every event type on while the island shows them
            val off = Settings.Secure.getString(cr, TYPES)
            if (!off.isNullOrBlank() && off != "[]") {
                Settings.Secure.putString(cr, TYPES_OLD, off); Settings.Secure.putString(cr, TYPES, "[]")
            }
        } catch (t: Throwable) { Log.w(TAG, "bar", t) }
    }

    // ---- the ROM's events ----

    private fun field(o: Any, name: String): Any? = try {
        o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
    } catch (_: Throwable) { null }

    private fun text(o: Any, name: String) = field(o, name)?.toString().orEmpty()
    private fun long(o: Any, name: String) = field(o, name) as? Long ?: 0L
    private fun int(o: Any, name: String) = field(o, name) as? Int ?: -1
    private fun flag(o: Any, name: String) = field(o, name) as? Boolean ?: false
    private fun icon(o: Any, name: String): Drawable? = (field(o, name) as? Drawable)?.let { it.constantState?.newDrawable()?.mutate() ?: it }
    private fun key(o: Any) = field(o, "sbn")?.let { (it as? android.service.notification.StatusBarNotification)?.key }.orEmpty()

    private fun buttons(o: Any): List<LandButton> = (field(o, "actions") as? List<*>).orEmpty().take(3).mapNotNull { item ->
        val a = item?.let { field(it, "action") } as? Notification.Action ?: return@mapNotNull null
        val label = a.title?.toString().orEmpty().filter { it.isLetterOrDigit() || it in " +:.-" }.trim()
        LandButton(label, 0, LandIcons.forAction(label)) { Thunderland.send(a.actionIntent) }
    }

    private fun since(start: Long): String {
        // the ROM may count from boot or from 1970
        val now = if (start > 1_000_000_000_000L) System.currentTimeMillis() else SystemClock.elapsedRealtime()
        val s = ((now - start) / 1000).coerceAtLeast(0)
        return String.format("%02d:%02d", s / 60, s % 60)
    }

    /** True once per new [value] of an event. */
    private fun changed(kind: String, value: String): Boolean = seen.put(kind, value) != value

    private fun apply(list: List<Any>) {
        val byKind = list.associateBy { it.javaClass.name.substringAfterLast('$') }
        val t = Thunderland

        chip(byKind["AospChip"])
        byKind["KeyguardIndication"]?.let { e ->
            val words = text(e, "text")
            val kind = text(e, "indicationType").uppercase()
            if (words.isNotEmpty() && "CHARG" !in kind && "BATTERY" !in kind &&
                app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
                changed("hint", words.replace(Regex("\\d+"), ""))) t.alert("hint", words, "Info", "bell", 0xFFB0B6C3.toInt())
        }
        for ((kind, e) in byKind) if (kind !in OWN) generic(kind, e)

        byKind["Charging"]?.let { e -> t.chargeInfo(text(e, "timeRemaining"), flag(e, "isWireless")) }

        byKind["Bluetooth"].let { e ->
            if (e == null) { seen.remove("bt"); return@let }
            val parts = listOf("leftBatteryLevel" to "L", "rightBatteryLevel" to "R", "caseBatteryLevel" to "Case")
                .mapNotNull { (f, n) -> (field(e, f) as? Int)?.takeIf { it in 0..100 }?.let { "$n $it%" } }
            val level = int(e, "batteryLevel")
            val info = parts.joinToString("  ·  ").ifEmpty { if (level in 0..100) "Battery $level%" else "Connected" }
            if (changed("bt", text(e, "address") + info))
                t.bluetooth(text(e, "deviceName").ifEmpty { "Bluetooth device" }, if (level in 0..100) "$level%" else "Linked", info)
        }

        byKind["Alarm"].let { e ->
            if (e == null || !flag(e, "isRinging")) { seen.remove("alarm"); return@let }
            if (changed("alarm", long(e, "triggerTimeMs").toString()))
                t.alert("alarm", text(e, "label").ifEmpty { "Alarm" }, "Alarm", "timer", 0xFFFF9F1C.toInt(), "Ringing now", true)
        }

        byKind["AudioRecording"].let { e ->
            if (e == null) { t.drop("record"); return@let }
            val from = long(e, "startTimeMs")
            t.put(LandAct("record").apply {
                key = "record"; title = text(e, "appName").ifEmpty { "Recording" }; sub = "Recording audio"
                color = 0xFFFF453A.toInt(); glyph = "record"; side = { since(from) }; buttons = buttons(e)
            })
        }

        byKind["Vpn"].let { e ->
            if (e != null) { if (changed("vpn", "on")) t.alert("vpn", "VPN", "On", "vpn", 0xFF35F08A.toInt(), "Connected") }
            else if (seen.remove("vpn") != null) t.alert("vpn", "VPN", "Off", "vpn", 0xFFB0B6C3.toInt(), "Disconnected")
        }

        byKind["Clipboard"]?.let { e ->
            val preview = text(e, "preview").ifEmpty { if (flag(e, "isImage")) "Image" else "" }
            if (preview.isNotEmpty() && changed("clip", preview)) {
                val locked = app!!.getSystemService(KeyguardManager::class.java).isKeyguardLocked
                t.alert("clip", "Copied", "Copied", "copy", 0xFF4DA3FF.toInt(), if (locked) "Unlock to see it" else preview.take(80))
            }
        }

        byKind["BiometricUnlock"].let { e ->
            if (e == null) seen.remove("unlock")
            else if (changed("unlock", "on")) t.alert("unlock", "Unlocked", "Unlocked", "unlock", 0xFF35F08A.toInt(), text(e, "sourceName"))
        }

        byKind["NowPlaying"]?.let { e ->
            val song = text(e, "songTitle")
            if (song.isNotEmpty() && changed("now", song + text(e, "artist")))
                t.alert("now", song, "Found", "music", 0xFFFF5FA2.toInt(), text(e, "artist"), true)
        }

        byKind["Sports"].let { e ->
            if (e == null) { t.drop("sports"); return@let }
            val score = "${text(e, "score1")}-${text(e, "score2")}"
            t.put(LandAct("sports").apply {
                key = text(e, "key"); title = "${text(e, "team1Name")} vs ${text(e, "team2Name")}"; sub = text(e, "statusDetail")
                color = 0xFFFFD60A.toInt(); glyph = "bolt"; side = { score }
            })
        }

        byKind["PromotedOngoing"].let { e ->
            val id = e?.let { key(it) }.orEmpty()
            // the same notification may already be shown as navigation, timer or download
            if (e == null || t.acts.values.any { it.type != "ongoing" && it.key == id }) { t.drop("ongoing"); return@let }
            val done = field(e, "progress") as? Float ?: -1f
            val short = text(e, "shortText")
            t.put(LandAct("ongoing").apply {
                key = id; title = text(e, "title").ifEmpty { text(e, "appName") }; sub = text(e, "text")
                color = 0xFF4DA3FF.toInt(); icon = icon(e, "appIcon"); side = { short.take(9) }
                if (done >= 0f) progress = { if (done > 1f) done / 100f else done }
                buttons = buttons(e)
            })
        }
    }

    /** Screen recording and casting come as a stock status chip. */
    private fun chip(e: Any?) {
        val active = e?.let { field(it, "active") }
        val id = active?.let { text(it, "key") }.orEmpty().lowercase()
        val record = "record" in id
        if (active == null || (!record && "cast" !in id && "share" !in id && "projection" !in id)) { Thunderland.drop("record_screen"); return }
        if (Thunderland.acts["record_screen"]?.key == id) return
        val start = SystemClock.elapsedRealtime()
        Thunderland.put(LandAct("record_screen").apply {
            key = id; title = if (record) "Screen recording" else "Screen sharing"; sub = "Running"
            color = 0xFFFF453A.toInt(); glyph = "record"; side = { since(start) }
            buttons = listOf(LandButton("Stop", 0xFFFF453A.toInt(), null) { Thunderland.stopCapture(record) })
        })
    }

    /** An event type this code does not know yet: shown from whatever words it carries. */
    private fun generic(kind: String, e: Any) {
        fun first(vararg names: String) = names.firstNotNullOfOrNull { text(e, it).ifEmpty { null } }.orEmpty()
        val title = first("title", "label", "appName", "deviceName").ifEmpty { kind.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ") }
        val body = first("text", "shortText", "preview", "statusDetail", "sourceName")
        if (changed("new:$kind", title + body)) Thunderland.alert(kind, title, "New", "bell", 0xFF4DA3FF.toInt(), body, true)
    }

    // ---- hotspot devices ----

    private var tether: Any? = null
    private var tetherCallback: Any? = null
    var clients: List<String> = emptyList()
        private set

    private fun startTethering() {
        try {
            val manager = app!!.getSystemService("tethering") ?: return
            val type = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val callback = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.get(0)
                    "toString" -> "ThunderlandTether"
                    "onClientsChanged" -> { Thunderland.safe { onClients(args!![0] as Collection<*>) }; null }
                    else -> null
                }
            }
            manager.javaClass.getMethod("registerTetheringEventCallback", Executor::class.java, type)
                .invoke(manager, Executor { main.post(it) }, callback)
            tether = manager; tetherCallback = callback
        } catch (t: Throwable) { Log.w(TAG, "tethering", t) }
    }

    private fun stopTethering() {
        val m = tether ?: return
        try {
            val type = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            m.javaClass.getMethod("unregisterTetheringEventCallback", type).invoke(m, tetherCallback)
        } catch (_: Throwable) {}
        tether = null; tetherCallback = null; clients = emptyList()
    }

    /** One name per device: its host name, or "Device" when it did not send one. */
    private fun onClients(list: Collection<*>) {
        val next = list.filterNotNull().map { c ->
            val addresses = try { c.javaClass.getMethod("getAddresses").invoke(c) as? List<*> } catch (_: Throwable) { null }
            addresses.orEmpty().firstNotNullOfOrNull { a ->
                a?.let { try { it.javaClass.getMethod("getHostname").invoke(it) as? String } catch (_: Throwable) { null } }
            } ?: "Device"
        }
        val before = clients
        clients = next
        Thunderland.hotspotClients(before, next)
    }

    fun turnHotspotOff() {
        try { tether?.let { it.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(it, 0) } }
        catch (t: Throwable) { Log.w(TAG, "hotspot off", t) }
    }
}
