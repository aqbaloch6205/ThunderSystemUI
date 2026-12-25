package com.thunder.systemui.hook

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.lang.reflect.Proxy

/**
 * v181: the hotspot for the card. Every call is a system API reached by name (SystemUI may use them); what a ROM does not have
 * or refuses gives false / empty, and the card then points to Settings.
 */
class Hotspot(private val context: Context, private val changed: () -> Unit) {
    /** A device on the hotspot. */
    class Client(val mac: String, val name: String, val address: String)

    private val wm = context.getSystemService(WifiManager::class.java)
    private val tethering: Any? = try { context.getSystemService("tethering") } catch (_: Throwable) { null }
    private var listener: Any? = null
    var clients: List<Client> = emptyList()
        private set
    /** Set when the system refused to start it. */
    var failed = false
        private set

    fun isOn(): Boolean = get(wm, "isWifiApEnabled") == true

    private fun config(): Any? = get(wm, "getSoftApConfiguration")

    fun name(): String {
        val c = config() ?: return ""
        return (get(c, "getSsid") as? String) ?: get(c, "getWifiSsid")?.toString()?.removeSurrounding("\"") ?: ""
    }

    fun password(): String = config()?.let { get(it, "getPassphrase") as? String }.orEmpty()

    /** New name and password. An empty password makes it open. */
    fun save(name: String, pass: String): Boolean = try {
        val old = config() ?: throw IllegalStateException("no configuration")
        val oldClass = Class.forName("android.net.wifi.SoftApConfiguration")
        val builderClass = Class.forName("android.net.wifi.SoftApConfiguration\$Builder")
        val b = builderClass.getConstructor(oldClass).newInstance(old)
        builderClass.getMethod("setSsid", String::class.java).invoke(b, name)
        // keep the security the phone had; an open one gets WPA2 once it has a password
        val had = get(old, "getSecurityType") as? Int ?: WPA2
        val type = if (pass.isEmpty()) OPEN else if (had == OPEN) WPA2 else had
        builderClass.getMethod("setPassphrase", String::class.java, Int::class.javaPrimitiveType).invoke(b, pass.ifEmpty { null }, type)
        val made = builderClass.getMethod("build").invoke(b)
        wm?.javaClass?.getMethod("setSoftApConfiguration", oldClass)?.invoke(wm, made) == true
    } catch (t: Throwable) { Log.w("ThunderSkin", "hotspot save failed: ${(t.cause ?: t).javaClass.simpleName}"); false }

    fun start(): Boolean {
        failed = false
        val t = tethering ?: return false
        return try {
            val callback = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val m = t.javaClass.methods.first {
                it.name == "startTethering" && it.parameterTypes.size == 3 && it.parameterTypes[0] == Int::class.javaPrimitiveType
            }
            m.invoke(t, WIFI, context.mainExecutor, proxy(callback) { name, _ ->
                if (name == "onTetheringFailed") failed = true
                changed()
            })
            true
        } catch (x: Throwable) { Log.w("ThunderSkin", "hotspot start failed: ${x.cause ?: x}"); false }
    }

    fun stop(): Boolean {
        val t = tethering ?: return false
        return try {
            t.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType).invoke(t, WIFI)
            true
        } catch (x: Throwable) { Log.w("ThunderSkin", "hotspot stop failed: ${x.cause ?: x}"); false }
    }

    /** Listens for who is connected, until [unwatch]. */
    fun watch() {
        val t = tethering ?: return
        if (listener != null) return
        try {
            val callback = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val l = proxy(callback) { name, args ->
                if (name == "onClientsChanged") {
                    clients = (args?.getOrNull(0) as? Collection<*>).orEmpty().mapNotNull { client(it) }
                    changed()
                }
            }
            t.javaClass.getMethod("registerTetheringEventCallback", java.util.concurrent.Executor::class.java, callback).invoke(t, context.mainExecutor, l)
            listener = l
        } catch (x: Throwable) { Log.w("ThunderSkin", "hotspot clients unavailable: ${x.cause ?: x}") }
    }

    fun unwatch() {
        val t = tethering ?: return
        val l = listener ?: return
        listener = null
        try {
            val callback = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            t.javaClass.getMethod("unregisterTetheringEventCallback", callback).invoke(t, l)
        } catch (x: Throwable) { Log.w("ThunderSkin", "hotspot unwatch failed: ${x.cause ?: x}") }
    }

    private fun client(o: Any?): Client? {
        if (o == null || get(o, "getTetheringType") != WIFI) return null
        val mac = get(o, "getMacAddress")?.toString() ?: return null
        val addresses = (get(o, "getAddresses") as? List<*>).orEmpty().filterNotNull()
        val name = addresses.firstNotNullOfOrNull { get(it, "getHostname") as? String }.orEmpty()
        // "192.168.x.y/24": the address part, IPv4 first
        val all = addresses.mapNotNull { get(it, "getAddress")?.toString()?.substringBefore('/') }
        return Client(mac, name, all.firstOrNull { '.' in it } ?: all.firstOrNull().orEmpty())
    }

    /** A callback interface that is hidden from the SDK: every method lands in [on]. */
    private fun proxy(type: Class<*>, on: (String, Array<out Any?>?) -> Unit): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args?.getOrNull(0)
                "toString" -> "ThunderHotspot"
                else -> {
                    try { on(method.name, args) } catch (t: Throwable) { Log.w("ThunderSkin", "hotspot event failed", t) }
                    null
                }
            }
        }

    private fun get(o: Any?, name: String): Any? = if (o == null) null else try {
        o.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.isEmpty() }?.invoke(o)
    } catch (_: Throwable) { null }

    private companion object {
        const val WIFI = 0
        const val OPEN = 0
        const val WPA2 = 1
    }
}
