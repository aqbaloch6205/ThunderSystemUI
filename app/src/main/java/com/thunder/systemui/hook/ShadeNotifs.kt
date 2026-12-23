package com.thunder.systemui.hook

import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.TextView
import android.content.res.ColorStateList
import java.lang.ref.WeakReference
import java.util.WeakHashMap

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

    /** Section titles ("Silent") turned white by us, with their stock colour. */
    private val titles = ArrayList<Pair<WeakReference<TextView>, ColorStateList>>()
    private val headers = ArrayList<Pair<WeakReference<View>, Drawable>>()
    /** v144: an open group = one card per notification (else one card with hairlines). Set by the card from the settings. */
    var split = true
    /** v150: dark glass cards with white text / light cards, and dense or clear. */
    var dark = true
    var frost = false
    /** v144: the rows do not fit in the card / the list is at its start. */
    var overflow = false
        private set
    var atTop = true
        private set
    /** Dividers hidden by us, and the stock footer moved away. */
    private val bare = ArrayList<WeakReference<View>>()
    private val footers = ArrayList<Pair<WeakReference<View>, Float>>()
    /** Background views wearing our skin, with their stock drawables (background, blur). */
    private val skinned = WeakHashMap<View, Pair<Drawable?, Any?>>()
    private val inks = WeakHashMap<TextView, ColorStateList>()
    private val tucked = WeakHashMap<View, Boolean>()
    private var oldOutline: ViewOutlineProvider? = null
    private var oldOutlineClip = false
    private var round: Rounded? = null

    private class Rounded(private val radius: Float) : ViewOutlineProvider() {
        val rect = Rect()
        override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(rect, radius) }
    }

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
            oldOutline = list.outlineProvider
            oldOutlineClip = list.clipToOutline
            round = Rounded(24f * card.resources.displayMetrics.density).also { list.outlineProvider = it }
            list.clipToOutline = true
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
        val clip = Rect(left, t, left + area.width(), t + area.height())
        list.clipBounds = clip
        round?.let { if (it.rect != clip) { it.rect.set(clip); list.invalidateOutline() } }
        dress(list)
    }

    /** v150: the stock row background wears our skin; the stock footer is replaced by the card header. */
    private fun dress(list: ViewGroup) {
        var over = false
        val d = list.resources.displayMetrics.density
        list.getLocationOnScreen(at)
        val listY = at[1]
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
            if (c.y + listY + c.height > area.bottom) over = true
            ink(c, 0)
            val kids = children(c)
            val open = kids.isNotEmpty() && expanded(c)
            if (kids.isEmpty()) {
                skin(c, d, -1)
                tuck(c, listY + c.y, d)
                continue
            }
            unheader(c)
            // the stock dividers are the hairlines of the combined card; separate cards need none
            dividers(c, !(open && split))
            var limit = -1
            if (open && split) {
                // the group's own card only sits behind its header
                val bg = field(c, "mBackgroundNormal") as? View
                if (bg != null) {
                    bg.getLocationOnScreen(at)
                    val base = at[1]
                    var head = Int.MAX_VALUE
                    for (kid in kids) if (kid.visibility == View.VISIBLE) { kid.getLocationOnScreen(at); head = minOf(head, at[1] - base) }
                    if (head != Int.MAX_VALUE) limit = maxOf(0, head)
                }
            }
            skin(c, d, limit)
            for (kid in kids) skin(kid, d, if (open && split) -1 else 0)
            if (open) for (kid in kids) { kid.getLocationOnScreen(at); tuck(kid, at[1].toFloat(), d) }
            else tuck(c, listY + c.y, d)
        }
        overflow = over
    }

    /** Puts our drawable into the background view of [row]; stock swaps it back on a theme change, so this runs every frame. */
    private fun skin(row: View, d: Float, limit: Int) {
        val bg = field(row, "mBackgroundNormal") as? View ?: return
        val now = field(bg, "mBackground") as? Drawable
        val blur = field(bg, "mBackgroundBlurDrawable")
        val mine = if (now is NotifSkin) now else {
            NotifSkin(d).also {
                skinned[bg] = Pair(now, blur)
                it.callback = bg
                set(bg, "mBackground", it)
                bg.invalidate()
            }
        }
        // a blur drawable would be drawn instead of ours
        if (blur != null) { set(bg, "mBackgroundBlurDrawable", null); bg.invalidate() }
        if (mine.style(dark, frost, limit)) bg.invalidate()
    }

    /** A card leaving the top or bottom edge shrinks and fades instead of being cut. */
    private fun tuck(v: View, top: Float, d: Float) {
        val h = v.height.toFloat()
        var alpha = 1f
        var scale = 1f
        if (h > 0f && h < 220f * d) {
            val above = ((area.top - top) / h).coerceIn(0f, 1f)
            val below = ((top + h - area.bottom) / h).coerceIn(0f, 1f)
            alpha = 1f - maxOf(above, below * 0.7f)
            scale = 1f - 0.08f * maxOf(above, below)
        }
        if (alpha >= 1f && scale >= 1f && !tucked.containsKey(v)) return
        tucked[v] = true
        v.transitionAlpha = alpha
        v.scaleX = scale
        v.scaleY = scale
        if (alpha >= 1f && scale >= 1f) tucked.remove(v)
    }

    /** White text on dark cards (the light system theme inflates the rows with dark text). */
    private fun ink(v: View, depth: Int) {
        if (v.javaClass.name.endsWith("NotificationExpandButton")) return
        if (v is TextView) {
            val color = v.currentTextColor
            if (dark && Color.luminance(color) < 0.45f) {
                if (!inks.containsKey(v)) inks[v] = v.textColors
                v.setTextColor(if (Color.luminance(color) < 0.05f) 0xF2FFFFFF.toInt() else 0xBFFFFFFF.toInt())
            } else if (!dark) inks.remove(v)?.let { v.setTextColor(it) }
        } else if (v is ViewGroup && depth < 12) for (i in 0 until v.childCount) ink(v.getChildAt(i), depth + 1)
    }

    private fun set(o: Any, name: String, value: Any?) {
        var cls: Class<*>? = o.javaClass
        while (cls != null) {
            try { cls.getDeclaredField(name).apply { isAccessible = true }.set(o, value); return }
            catch (_: NoSuchFieldException) { cls = cls.superclass }
            catch (_: Throwable) { return }
        }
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
        for ((bg, stock) in skinned) {
            set(bg, "mBackground", stock.first)
            set(bg, "mBackgroundBlurDrawable", stock.second)
            bg.invalidate()
        }
        skinned.clear()
        for ((v, color) in inks) v.setTextColor(color)
        inks.clear()
        for (v in tucked.keys) { v.transitionAlpha = 1f; v.scaleX = 1f; v.scaleY = 1f }
        tucked.clear()
        for (r in bare) r.get()?.transitionAlpha = 1f
        bare.clear()
        for ((v, old) in headers) v.get()?.let { setHeader(it, old, old) }
        headers.clear()
        overflow = false
        for ((r, x) in footers) r.get()?.translationX = x
        footers.clear()
        for ((r, color) in titles) r.get()?.setTextColor(color)
        titles.clear()
    }

    fun release() {
        val list = held ?: return
        held = null
        undress()
        area.setEmpty()
        list.translationY = oldY
        list.clipBounds = oldClip
        list.outlineProvider = oldOutline
        list.clipToOutline = oldOutlineClip
        round = null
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
