package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.content.Context
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The network type of every SIM, live from telephony (not from the ROM's own icon state, which can be stale: it kept LTE
 * with "2G only", and 4G with emergency calls only). Runs inside SystemUI, which holds READ_PHONE_STATE. One callback per
 * subscription: service state (in service / emergency only / off) and the display info (5G+, 4G+ carrier aggregation).
 * Every icon (home bar, lock screen bar, shade) asks the same table, so the three places always agree.
 */
internal object LiveNet {
    /** [label] in the ROM's naming (5G, 5G+, 4G+, 4G, H+, H, 3G, E, G, 1X), null = no service (emergency only, off, none). */
    class Net(val label: String?)

    private val nets = ConcurrentHashMap<Int, Net>()
    private val regs = HashMap<Int, Reg>()
    private var failed = false

    /** The live type of SIM [sub], null = not known (yet, or telephony cannot be listened to): use the ROM's own state then. */
    fun of(sub: Int): Net? = if (failed) null else nets[sub]

    private class Reg(val tm: TelephonyManager, val cb: Cb)

    private class Cb(val sub: Int, val tm: TelephonyManager, val onChange: () -> Unit) : TelephonyCallback(),
        TelephonyCallback.DisplayInfoListener, TelephonyCallback.ServiceStateListener {
        var rat = TelephonyManager.NETWORK_TYPE_UNKNOWN
        var override = 0
        var inService: Boolean? = null

        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            rat = info.networkType
            override = info.overrideNetworkType
            publish()
        }

        override fun onServiceStateChanged(state: ServiceState) {
            inService = state.state == ServiceState.STATE_IN_SERVICE && !emergencyOnly(state)
            publish()
        }

        @SuppressLint("MissingPermission")
        private fun publish() {
            val svc = inService
            val label: String? = when {
                svc == false -> null
                else -> {
                    var r = rat
                    if (r == TelephonyManager.NETWORK_TYPE_UNKNOWN) r = try { tm.voiceNetworkType } catch (_: Throwable) { r }
                    when {
                        r == TelephonyManager.NETWORK_TYPE_UNKNOWN || r == TelephonyManager.NETWORK_TYPE_IWLAN -> null
                        override == 4 -> "5G+"                    // NR advanced (mmWave / wide band)
                        override == 3 || r == 20 -> "5G"          // NR NSA on LTE, or NR itself
                        override == 1 || override == 2 -> "4G+"   // LTE carrier aggregation / advanced pro
                        else -> map(r)
                    }
                }
            }
            val old = nets[sub]
            if (old == null || old.label != label) {
                nets[sub] = Net(label)
                onChange()
            }
        }
    }

    /** ServiceState.isEmergencyOnly() is a hidden API (not in the SDK): call it by reflection, false when it is not there. */
    private fun emergencyOnly(s: ServiceState): Boolean = try {
        ServiceState::class.java.getMethod("isEmergencyOnly").invoke(s) as? Boolean ?: false
    } catch (_: Throwable) { false }

    private fun map(r: Int): String? = when (r) {
        13 -> "4G"
        15 -> "H+"
        8, 9, 10 -> "H"
        3, 5, 6, 12, 14, 17 -> "3G"
        1 -> "G"
        2 -> "E"
        4, 7, 11 -> "1X"
        else -> null
    }

    /** Makes sure there is a callback for each of [subs] and none for SIMs that are gone. [onChange] runs on the main thread. */
    @Synchronized
    fun ensure(ctx: Context, subs: List<Int>, onChange: () -> Unit) {
        if (failed) return
        try {
            val base = ctx.getSystemService(TelephonyManager::class.java) ?: return
            for (s in subs) {
                if (regs.containsKey(s)) continue
                val tm = base.createForSubscriptionId(s)
                val cb = Cb(s, tm, onChange)
                tm.registerTelephonyCallback(ctx.mainExecutor, cb)
                regs[s] = Reg(tm, cb)
            }
            for (s in regs.keys.toList()) if (s !in subs) {
                regs.remove(s)?.let { try { it.tm.unregisterTelephonyCallback(it.cb) } catch (_: Throwable) {} }
                nets.remove(s)
            }
        } catch (_: Throwable) {
            failed = true // no permission / no telephony: the ROM's own state is used, as before
            nets.clear()
        }
    }
}
