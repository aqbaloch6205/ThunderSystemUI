package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.view.View
import java.util.Collections
import java.util.WeakHashMap

/**
 * Dual SIM for the stacked icon, runs inside SystemUI. The smali only passes a level, so the SIM of an icon is read
 * from the view it sits in (drawable callback -> parents -> the mobile view's subId) and both levels come from
 * telephony. Whenever something cannot be found the icon stays a normal single SIM icon, nothing is hidden.
 */
internal object DualSim {
    const val SINGLE = 0 // draw the normal icon
    const val PRIMARY = 1 // draw both SIMs
    const val SECONDARY = 2 // draw nothing, the primary shows it

    private val live: MutableSet<Drawable> = Collections.newSetFromMap(WeakHashMap<Drawable, Boolean>())

    fun track(d: Drawable) {
        live.add(d)
        // one SIM changed: the other icon (the stacked one) has to redraw too
        for (x in live.toList()) x.invalidateSelf()
    }

    /** Active subscription ids in slot order. */
    @SuppressLint("MissingPermission") // SystemUI holds READ_PHONE_STATE
    fun subs(ctx: Context): List<Int> = try {
        ctx.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList
            ?.sortedBy { it.simSlotIndex }?.map { it.subscriptionId }.orEmpty()
    } catch (_: Throwable) {
        emptyList()
    }

    /** The subId of the mobile icon view this drawable sits in, or null. */
    private fun subIdOf(d: Drawable): Int? = subIdOfView(d.callback as? View)

    /** The subId of [view] or the mobile icon view above it, or null. */
    fun subIdOfView(view: View?): Int? {
        var v: Any? = view
        var steps = 0
        while (v is View && steps++ < 6) {
            val id = try {
                v.javaClass.getMethod("getSubId").invoke(v) as? Int
            } catch (_: Throwable) {
                try {
                    v.javaClass.getDeclaredField("subId").apply { isAccessible = true }.getInt(v)
                } catch (_: Throwable) {
                    null
                }
            }
            if (id != null && id >= 0) return id // -1 = not bound yet (the shade's inner icon): keep looking up the parents
            v = v.parent
        }
        return null
    }

    fun role(d: Drawable, ctx: Context): Int {
        val subs = subs(ctx)
        if (subs.size < 2) return SINGLE
        val id = subIdOf(d) ?: return SINGLE
        if (id !in subs) return SINGLE
        val data = SubscriptionManager.getDefaultDataSubscriptionId()
        val primary = if (data in subs) data else subs[0]
        return if (id == primary) PRIMARY else SECONDARY
    }

    /** Level 0..4 of SIM 1 and SIM 2. */
    fun levels(ctx: Context): Pair<Int, Int> {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        val l = subs(ctx).take(2).map {
            try { tm?.createForSubscriptionId(it)?.signalStrength?.level ?: 0 } catch (_: Throwable) { 0 }
        }
        return (l.getOrElse(0) { 0 }) to (l.getOrElse(1) { 0 })
    }
}
