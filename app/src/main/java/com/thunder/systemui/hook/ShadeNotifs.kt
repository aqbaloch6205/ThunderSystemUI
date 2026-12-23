package com.thunder.systemui.hook

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.content.res.ColorStateList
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
    /** v143: true = a collapsed group, the card draws it as a stack. */
    val stacks = ArrayList<Boolean>()
    /** Section titles ("Silent") turned white by us, with their stock colour. */
    private val titles = ArrayList<Pair<WeakReference<TextView>, ColorStateList>>()
    /** Changes whenever a plate moves, so the card knows when to redraw. */
    var stamp = 0
        private set
    private var sum = 0
    private var sum2 = 0
    private var count = 0
    private val headers = ArrayList<Pair<WeakReference<View>, Drawable>>()
    /** v144: an open group = one card per notification (else one card with hairlines). Set by the card from the settings. */
    var split = true
    /** v144: the rows do not fit in the card / the list is at its start. */
    var overflow = false
        private set
    var atTop = true
        private set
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
        atTop = scroll <= 0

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
        count = 0
        sum2 = 17
        var over = false
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (name.endsWith("FooterView")) {
                if (footers.none { it.first.get() === c }) footers.add(Pair(WeakReference(c), c.translationX))
                c.translationX = 100000f
                continue
            }
            if (name.endsWith("SectionHeaderView")) { whiten(c, 0); continue }
            if (c.visibility != View.VISIBLE || !name.endsWith("ExpandableNotificationRow")) continue
            val row = strip(c) ?: continue
            if (row.bottom - row.top <= 0f || c.alpha <= 0.01f) continue
            if (row.bottom > area.bottom) over = true
            val alpha = (c.alpha * list.transitionAlpha).coerceIn(0f, 1f)
            val kids = children(c)
            if (kids.isEmpty()) { plate(row, alpha, false); continue }
            val open = expanded(c)
            unheader(c)
            // the stock dividers are the hairlines of the combined card; separate cards need none
            dividers(c, !(open && split))
            var head = row.bottom
            val cards = ArrayList<RectF>()
            for (kid in kids) {
                val r = strip(kid) ?: continue
                if (!open || kid.visibility != View.VISIBLE) continue
                if (r.bottom > row.bottom) r.bottom = row.bottom
                if (r.bottom - r.top <= 0f) continue
                head = minOf(head, r.top)
                cards.add(r)
            }
            if (!open) { plate(row, alpha, true); continue }
            if (!split) { plate(row, alpha, false); continue }
            if (head - row.top > 0f) plate(RectF(row.left, row.top, row.right, head), alpha, false)
            for (r in cards) plate(r, alpha, false)
        }
        while (plates.size > count) { plates.removeAt(plates.size - 1); alphas.removeAt(alphas.size - 1); stacks.removeAt(stacks.size - 1) }
        overflow = over
        val h = 31 * sum2 + area.hashCode()
        if (h != sum) { sum = h; stamp++ }
    }

    private fun plate(r: RectF, alpha: Float, stack: Boolean) {
        if (count == plates.size) { plates.add(RectF()); alphas.add(0f); stacks.add(false) }
        plates[count].set(r.left, r.top, r.right, r.bottom)
        alphas[count] = alpha
        stacks[count] = stack
        sum2 = 31 * (31 * (31 * sum2 + plates[count].hashCode()) + alpha.hashCode()) + stack.hashCode()
        count++
    }

    /** Hides the stock background of [row] and returns where it would have been drawn (screen pixels). */
    private fun strip(row: View): RectF? {
        val bg = field(row, "mBackgroundNormal") as? View ?: return null
        hide(bg)
        // the same numbers the stock background draws with (NotificationBackgroundView.onDraw); view.height is the expanded size
        val actual = field(bg, "mActualHeight") as? Int
        val height = if (actual != null && actual >= 0) actual else bg.height
        val cut = maxOf((field(bg, "mClipTopAmount") as? Int) ?: 0, (field(bg, "mTopOverlap") as? Int) ?: 0)
        val under = maxOf((field(bg, "mClipBottomAmount") as? Int) ?: 0, (field(bg, "mBottomOverlap") as? Int) ?: 0)
        bg.getLocationOnScreen(at)
        return RectF(at[0].toFloat(), (at[1] + cut).toFloat(), (at[0] + bg.width).toFloat(), (at[1] + height - under).toFloat())
    }

    private fun hide(v: View) {
        if (v.transitionAlpha != 0f) { v.transitionAlpha = 0f; bare.add(WeakReference(v)) }
    }

    /** The coloured strip behind the header of an open group. */
    private fun unheader(row: View) {
        val box = field(row, "mChildrenContainer") ?: return
        val header = field(box, "mGroupHeader") as? View ?: return
        val old = field(header, "mBackground") as? Drawable ?: return
        if (setHeader(header, old, null)) headers.add(Pair(WeakReference(header), old))
    }

    private fun setHeader(header: View, old: Drawable, value: Drawable?): Boolean = try {
        header.javaClass.getMethod("setHeaderBackgroundDrawable", Drawable::class.java).invoke(header, value)
        true
    } catch (t: Throwable) {
        false
    }

    private fun dividers(row: View, shown: Boolean) {
        val box = field(row, "mChildrenContainer") ?: return
        val list = field(box, "mDividers") as? List<*> ?: return
        for (d in list) if (d is View) {
            if (!shown) hide(d) else if (d.transitionAlpha == 0f) d.transitionAlpha = 1f
        }
    }

    private fun children(row: View): List<View> {
        return try {
            val kids: Any? = row.javaClass.getMethod("getAttachedChildren").invoke(row)
            if (kids is List<*>) kids.filterIsInstance<View>() else emptyList()
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun expanded(row: View): Boolean {
        return try {
            row.javaClass.getMethod("isGroupExpanded").invoke(row) == true
        } catch (t: Throwable) {
            field(row, "mChildrenExpanded") == true
        }
    }

    /** A field of [o] or of one of its parent classes, null = not there. */
    private fun field(o: Any, name: String): Any? {
        var cls: Class<*>? = o.javaClass
        while (cls != null) {
            try { return cls.getDeclaredField(name).apply { isAccessible = true }.get(o) } catch (_: NoSuchFieldException) { cls = cls.superclass } catch (_: Throwable) { return null }
        }
        return null
    }

    private fun whiten(v: View, depth: Int) {
        if (v is TextView) {
            if (titles.none { it.first.get() === v }) titles.add(Pair(WeakReference(v), v.textColors))
            if (v.currentTextColor != -1) v.setTextColor(-1)
        } else if (v is ViewGroup && depth < 4) for (i in 0 until v.childCount) whiten(v.getChildAt(i), depth + 1)
    }

    private fun undress() {
        for (r in bare) r.get()?.transitionAlpha = 1f
        bare.clear()
        for ((v, old) in headers) v.get()?.let { setHeader(it, old, old) }
        headers.clear()
        overflow = false
        for ((r, x) in footers) r.get()?.translationX = x
        footers.clear()
        for ((r, color) in titles) r.get()?.setTextColor(color)
        titles.clear()
        stacks.clear()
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
