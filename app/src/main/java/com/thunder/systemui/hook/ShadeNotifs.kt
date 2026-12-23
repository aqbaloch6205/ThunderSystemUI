package com.thunder.systemui.hook

import android.graphics.Rect
import android.graphics.RectF
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference

/**
 * v141: the REAL stock notification list inside the Thunder notification card. No smali: the stock
 * `NotificationStackScrollLayout` (which the skin mutes) is brought back, moved so that its first row starts under the card
 * header and clipped to the card. Rows, swipe, expand and reply stay stock. `thunder_skin_notif` = 0 turns it off.
 * [sync] runs before every frame while the card is attached; [release] puts everything back.
 */
internal object ShadeNotifs {
    private const val TAG = "ThunderSkin"
    const val KEY = "thunder_skin_notif"

    private var found: WeakReference<ViewGroup>? = null
    private var held: ViewGroup? = null
    private var oldY = 0f
    private var oldClip: Rect? = null
    /** Where the first row sits inside the list when it is not scrolled. Only measured at scroll 0. */
    private var top = Float.NaN
    private val area = Rect()
    private val at = IntArray(2)

    /** v142: the visible rows in screen pixels and their alpha; the card draws one glass plate under each. */
    val plates = ArrayList<RectF>()
    val alphas = ArrayList<Float>()
    /** Changes whenever a plate moves, so the card knows when to redraw. */
    var stamp = 0
        private set
    private var sum = 0
    /** Stock row backgrounds hidden by us, and the stock footer moved away. */
    private val bare = ArrayList<WeakReference<View>>()
    private val footers = ArrayList<Pair<WeakReference<View>, Float>>()

    /** True while stock rows are shown in the card. */
    val live get() = held != null

    /** A touch that starts here belongs to the stock list. Screen coordinates. */
    fun hits(x: Float, y: Float) = held != null && area.contains(x.toInt(), y.toInt())

    fun enabled(v: View) = try { Settings.System.getInt(v.context.contentResolver, KEY, 1) != 0 } catch (_: Throwable) { true }

    /** [header] = height of the card's title row in pixels. */
    fun sync(card: View, header: Float, alpha: Float) {
        val list = list(card) ?: return release()
        val rows = firstRowY(list) ?: return release()
        val scroll = try { list.javaClass.getMethod("getOwnScrollY").invoke(list) as Int } catch (_: Throwable) { 0 }
        if (held !== list) {
            release()
            held = list
            oldY = list.translationY
            oldClip = list.clipBounds
            top = Float.NaN
        }
        if (scroll == 0 || top.isNaN()) top = rows + scroll

        card.getLocationOnScreen(at)
        val cardX = at[0]
        val cardY = at[1]
        area.set(cardX, cardY + header.toInt(), cardX + card.width, cardY + card.height)

        list.getLocationOnScreen(at)
        // position without our own translation
        val baseX = at[0] - list.translationX
        val baseY = at[1] - list.translationY
        list.translationX = 0f
        val y = area.top - (baseY + top)
        if (list.translationY != y) list.translationY = y
        list.transitionAlpha = alpha.coerceIn(0f, 1f)
        val left = (area.left - baseX).toInt()
        val t = (area.top - (baseY + y)).toInt()
        list.clipBounds = Rect(left, t, left + area.width(), t + area.height())
        dress(list)
    }

    /** v142: our glass instead of the stock row background; the stock footer (Clear all, history, settings) is replaced by the card header. */
    private fun dress(list: ViewGroup) {
        var n = 0
        var h = 17
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (name.endsWith("FooterView")) {
                if (footers.none { it.first.get() === c }) footers.add(Pair(WeakReference(c), c.translationX))
                c.translationX = 100000f
                continue
            }
            if (c.visibility != View.VISIBLE || !name.endsWith("ExpandableNotificationRow")) continue
            val bg = background(c) ?: continue
            if (bg.transitionAlpha != 0f) { bg.transitionAlpha = 0f; bare.add(WeakReference(bg)) }
            val height = int(c, "getActualHeight", c.height) - int(c, "getClipBottomAmount", 0)
            val cut = int(c, "getClipTopAmount", 0)
            if (height - cut <= 0 || c.alpha <= 0.01f) continue
            bg.getLocationOnScreen(at)
            if (n == plates.size) { plates.add(RectF()); alphas.add(0f) }
            plates[n].set(at[0].toFloat(), (at[1] + cut).toFloat(), (at[0] + bg.width).toFloat(), (at[1] + height).toFloat())
            alphas[n] = (c.alpha * list.transitionAlpha).coerceIn(0f, 1f)
            h = 31 * (31 * h + plates[n].hashCode()) + alphas[n].hashCode()
            n++
        }
        while (plates.size > n) { plates.removeAt(plates.size - 1); alphas.removeAt(alphas.size - 1) }
        h = 31 * h + area.hashCode()
        if (h != sum) { sum = h; stamp++ }
    }

    private fun background(row: View): View? = try {
        var cls: Class<*>? = row.javaClass
        var out: View? = null
        while (cls != null && out == null) {
            out = try { cls.getDeclaredField("mBackgroundNormal").apply { isAccessible = true }.get(row) as? View } catch (_: NoSuchFieldException) { null }
            cls = cls.superclass
        }
        out
    } catch (_: Throwable) { null }

    private fun int(v: View, method: String, other: Int) = try { v.javaClass.getMethod(method).invoke(v) as Int } catch (_: Throwable) { other }

    private fun undress() {
        for (r in bare) r.get()?.transitionAlpha = 1f
        bare.clear()
        for ((r, x) in footers) r.get()?.translationX = x
        footers.clear()
        plates.clear()
        alphas.clear()
        sum = 0
        stamp++
    }

    fun release() {
        val list = held ?: return
        held = null
        undress()
        area.setEmpty()
        list.translationY = oldY
        list.clipBounds = oldClip
        // muted again; if the skin is turning off, unmuteStock restores it right after
        list.transitionAlpha = 0f
        list.translationX = 100000f
    }

    /** The stock "Clear all": every row, the shade closes like stock. */
    fun clearAll() {
        val list = held ?: return
        try {
            list.javaClass.getMethod("clearNotifications", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(list, 0, true, false)
        } catch (t: Throwable) { Log.w(TAG, "clear all failed", t) }
    }

    /** Y of the highest visible notification row, null = the list has none. */
    private fun firstRowY(list: ViewGroup): Float? {
        var best: Float? = null
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            if (c.visibility != View.VISIBLE || c.height <= 0) continue
            if (!c.javaClass.name.endsWith("ExpandableNotificationRow")) continue
            if (best == null || c.y < best) best = c.y
        }
        return best
    }

    private fun list(from: View): ViewGroup? {
        found?.get()?.let { if (it.isAttachedToWindow && it.rootView === from.rootView) return it }
        val v = find(from.rootView, 0) ?: return null
        found = WeakReference(v)
        return v
    }

    private fun find(v: View, depth: Int): ViewGroup? {
        if (v !is ViewGroup || depth > 8) return null
        if (v.javaClass.name.endsWith("NotificationStackScrollLayout")) return v
        for (i in 0 until v.childCount) find(v.getChildAt(i), depth + 1)?.let { return it }
        return null
    }
}
