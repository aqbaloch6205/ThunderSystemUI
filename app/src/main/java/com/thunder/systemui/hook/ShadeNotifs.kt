package com.thunder.systemui.hook

import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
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
    private const val PULL = 0.75f
    private const val FADE_TOP = 40f
    private const val FADE_BOTTOM = 64f
    private const val STIFFNESS = 320f
    private val DAMPING = 2f * 0.78f * kotlin.math.sqrt(STIFFNESS)

    private var found: WeakReference<ViewGroup>? = null
    private var held: ViewGroup? = null
    private var oldY = 0f
    private var oldClip: Rect? = null
    /** v158: where stock has the first row at scroll 0 (updated every frame at the top of the list). */
    private var home = Float.NaN
    /** v158: how far we show the rows away from their rest place; a spring always brings it back to 0. */
    private var offset = 0f
    private var velocity = 0f
    private var frameAt = 0L
    private var reach = 600f
    /** v158: the finger is dragging the quick settings stage: the rows stick to the card. */
    var pinned = false
    private val area = Rect()
    private val at = IntArray(2)

    /** Section titles ("Silent") turned white by us, with their stock colour. */
    private val titles = ArrayList<Pair<WeakReference<TextView>, ColorStateList>>()
    /** v144: the rows do not fit in the card / the list is at its start. */
    var overflow = false
        private set
    var atTop = true
        private set
    private val footers = ArrayList<Pair<WeakReference<View>, Float>>()
    private var touching = false
    private var touched = false
    private var faded = -1
    private var blank = 0
    private var shelf: WeakReference<View>? = null

    /** v162: our own pull at the top of the list. Stock never sees it, so nothing but this can push the rows down. */
    private var pulling = false
    private var downX = 0f
    private var lastY = 0f
    private var run = 0f
    private var takeY = 0f
    private var takeRaw = 0f
    private var onRows = false
    private var calm = 0
    private var last = 0f
    /** How far the cards reach past the top / bottom edge right now. */
    private var overTop = 0f
    private var overBottom = 0f

    fun touch(action: Int) {
        if (action == MotionEvent.ACTION_DOWN) { touching = true; touched = true; pinned = false }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) { touching = false; held?.postInvalidateOnAnimation() }
    }

    /**
     * v162: a pull down that starts (or arrives) at the top of the list is ours. 0 = leave the event to stock, 1 = stock must
     * get it as CANCEL (the takeover), 2 = swallow it. Scrolling is never touched, the spring only runs after the finger lifts.
     */
    fun pull(e: MotionEvent): Int {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pulling = false; run = 0f
                downX = e.rawX; lastY = e.rawY
                onRows = hits(e.rawX, e.rawY)
            }
            MotionEvent.ACTION_MOVE -> {
                val list = held ?: return if (pulling) 2 else 0
                if (pulling) {
                    val raw = takeRaw + e.rawY - takeY
                    offset = if (pinned) 0f else rubber(raw)
                    list.postInvalidateOnAnimation()
                    return 2
                }
                if (!onRows) return 0
                val dy = e.rawY - lastY
                lastY = e.rawY
                run = if (scrollOf(list) <= 0 && dy > 0f) run + dy else 0f
                if (run > ViewConfiguration.get(list.context).scaledTouchSlop * 0.8f && run > kotlin.math.abs(e.rawX - downX)) {
                    pulling = true
                    takeY = e.rawY
                    takeRaw = unrubber(offset) // a running spring is caught where it is
                    velocity = 0f; frameAt = 0L
                    return 1
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pulling) {
                pulling = false; frameAt = 0L
                held?.postInvalidateOnAnimation()
                return 2
            }
        }
        return if (pulling) 2 else 0
    }

    private fun scrollOf(list: View) = try { list.javaClass.getMethod("getOwnScrollY").invoke(list) as Int } catch (_: Throwable) { 0 }

    private fun rubber(x: Float): Float { val a = kotlin.math.abs(x) * PULL; return Math.copySign(reach * a / (reach + a), x) }

    private fun unrubber(o: Float): Float {
        val a = kotlin.math.abs(o).coerceAtMost(reach * 0.9f)
        return Math.copySign(reach * a / ((reach - a) * PULL), o)
    }

    /** One frame of the spring back to rest. */
    private fun settle() {
        val now = System.nanoTime()
        var left = if (frameAt == 0L) 1f / 120f else ((now - frameAt) / 1e9f).coerceIn(0f, 0.032f)
        frameAt = now
        while (left > 0f) {
            val h = kotlin.math.min(left, 0.004f)
            velocity += (-STIFFNESS * offset - DAMPING * velocity) * h
            offset += velocity * h
            left -= h
        }
        if (kotlin.math.abs(offset) < 0.5f && kotlin.math.abs(velocity) < 12f) { offset = 0f; velocity = 0f; frameAt = 0L }
    }

    /** True while stock rows are shown in the card. */
    val live get() = held != null

    /** A touch that starts here belongs to the stock list. Screen coordinates. */
    fun hits(x: Float, y: Float) = held != null && area.contains(x.toInt(), y.toInt())

    fun enabled(v: View) = try { Settings.System.getInt(v.context.contentResolver, KEY, 1) != 0 } catch (_: Throwable) { true }

    /** [header] = height of the card's title row in pixels. */
    fun sync(card: View, header: Float, alpha: Float) {
        val list = list(card) ?: return release()
        val rows = firstRowY(list)
        // rows that are only hidden for a moment keep the list; an empty list lets it go
        if (rows == null && (held !== list || !hasRows(list))) return release()
        val scroll = scrollOf(list)
        if (held !== list) {
            release()
            held = list
            oldY = list.translationY
            oldClip = list.clipBounds
            home = Float.NaN
            offset = 0f; velocity = 0f; frameAt = 0L; calm = 0
        }
        // v162: the rest place is held while anything moves. Only when the finger is off and the rows have been still for a few
        // frames somewhere else, the spring carries the list there. Nothing is corrected during a scroll.
        var waiting = false
        if (rows != null && scroll <= 0) {
            val anchor = rows + scroll
            calm = if (kotlin.math.abs(anchor - last) < 0.5f) calm + 1 else 0
            last = anchor
            if (home.isNaN() || !touched) { home = anchor; offset = 0f; velocity = 0f }
            else if (!touching && kotlin.math.abs(anchor - home) > 0.5f) {
                if (calm >= 6 && offset == 0f) { offset = anchor - home; home = anchor } else waiting = true
            }
        } else if (home.isNaN()) home = (rows ?: 0f) + scroll
        reach = 220f * card.resources.displayMetrics.density
        if (!pulling && (offset != 0f || velocity != 0f)) settle()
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
        val y = area.top - (baseY + home) + offset
        // v152: the rows rise into place while the shade opens
        val rise = (1f - alpha.coerceIn(0f, 1f)) * 28f * card.resources.displayMetrics.density
        if (list.translationY != y + rise) list.translationY = y + rise
        list.transitionAlpha = alpha.coerceIn(0f, 1f)
        val left = (area.left - baseX).toInt()
        val t = (area.top - (baseY + y)).toInt()
        // v152: only top and bottom are clipped; stock rows are wider than our card, a side clip cut their corners
        list.clipBounds = Rect(left - area.width(), t, left + area.width() * 2, t + area.height())
        slow(list)
        dress(list)
        val d = card.resources.displayMetrics.density
        // v161: how strong each edge fade is grows with what is hidden behind it, so it never pops on or off
        val range = scrollRange(list)
        val seen = motion(list, baseY + y - area.top, area.height().toFloat(), alpha.coerceIn(0f, 1f), d,
            if (range < 0) -1f else maxOf(0, range - scroll).toFloat(), scroll > 0)
        // v164: rows exist but none of them can be seen: the rest place is wrong. Take it again from where the rows are now
        if (seen == 0 && rows != null && !touching && alpha > 0.95f) {
            if (++blank == 8) {
                Log.w(TAG, "list blank: home=$home rows=$rows scroll=$scroll offset=$offset areaH=${area.height()}")
                home = Float.NaN; offset = 0f; velocity = 0f
            }
            if (blank <= 8) list.postInvalidateOnAnimation()
        } else blank = 0
        // stock moved every row into its shelf: then the shelf is all there is, so it stays
        shelf?.get()?.let { val a = if (rows == null) 1f else 0f; if (it.transitionAlpha != a) it.transitionAlpha = a }
        // v162: the edge is see-through as soon as a card reaches it (12 dp is enough for the full fade), whatever moved it there
        // at rest nothing is faded at the top, only when the list is scrolled or pushed up
        val above = if (scroll > 0 || offset < 0f) overTop else 0f
        fade(list, t, area.height(), (above / (12f * d)).coerceIn(0f, 1f), (overBottom / (12f * d)).coerceIn(0f, 1f), d)
        // keep the frames coming until the spring rests
        if (waiting || (!pulling && offset != 0f)) { list.postInvalidateOnAnimation(); card.postInvalidateOnAnimation() }
    }

    private var oldVelocity = 0

    /** v153: a calmer fling; v158: less damped, so a flick glides further. */
    private fun slow(list: View) {
        if (oldVelocity != 0) return
        try {
            val f = list.javaClass.getDeclaredField("mMaximumVelocity").apply { isAccessible = true }
            oldVelocity = f.getInt(list)
            f.setInt(list, (oldVelocity * 0.6f).toInt())
        } catch (t: Throwable) { Log.w(TAG, "fling speed not changed", t) }
    }

    private fun restore(list: View) {
        if (oldVelocity != 0) try {
            list.javaClass.getDeclaredField("mMaximumVelocity").apply { isAccessible = true }.setInt(list, oldVelocity)
        } catch (_: Throwable) {}
        oldVelocity = 0
    }

    /** Rows melt away at the top (scrolled) and at the bottom (more below) instead of being cut. [above] / [below] = 0..1. */
    private fun fade(list: View, t: Int, h: Int, above: Float, below: Float, d: Float) {
        val top = (above * 32f).toInt()
        val bottom = (below * 32f).toInt()
        val key = if (top == 0 && bottom == 0) -1 else 31 * (31 * (31 * t + h) + top) + bottom
        if (key == faded) return
        faded = key
        if (key == -1 || h <= 0) { list.setRenderEffect(null); return }
        val up = (FADE_TOP * d / h).coerceAtMost(0.3f)
        val down = (FADE_BOTTOM * d / h).coerceAtMost(0.4f)
        fun ink(a: Float) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or 0x00FFFFFF
        val a0 = 1f - top / 32f
        val a1 = 1f - bottom / 32f
        // three steps on each side follow an S curve, so there is no visible line where the fade starts
        val mask = LinearGradient(0f, t.toFloat(), 0f, (t + h).toFloat(),
            intArrayOf(ink(a0), ink(a0 + (1f - a0) * 0.16f), ink(a0 + (1f - a0) * 0.62f), -1,
                -1, ink(a1 + (1f - a1) * 0.62f), ink(a1 + (1f - a1) * 0.16f), ink(a1)),
            floatArrayOf(0f, up * 0.25f, up * 0.6f, up, 1f - down, 1f - down * 0.6f, 1f - down * 0.25f, 1f), Shader.TileMode.CLAMP)
        list.setRenderEffect(RenderEffect.createBlendModeEffect(RenderEffect.createOffsetEffect(0f, 0f),
            RenderEffect.createShaderEffect(mask), BlendMode.DST_IN))
    }

    /** What we last put on a row. */
    private val moved = WeakHashMap<View, IntArray>()
    private val matrix = Matrix()

    /**
     * v164: for a card in a deck, what [NotifPaint] has to know: pixels of the plate hidden at the top and at the bottom by
     * the card in front, and how deep it lies (0..1000).
     */
    val deck = WeakHashMap<View, IntArray>()

    private class Place(val view: View, val row: Boolean, val h: Float, val top: Float) {
        var shown = top
        var scale = 1f
        var alpha = 1f
        var low = 0f // depth in the bottom deck
        var high = 0f // depth in the top deck
    }

    /**
     * v164: a deck at both ends. At the bottom a card stops on a line and the following ones slide in behind it, each a bit
     * narrower and lower. At the top a card stops under the header and the next one slides over it. A covered card shows only
     * the part of its glass that sticks out: the plate is clipped by the card in front ([deck]) and its content fades, so
     * nothing is read through another card and no edge is cut straight. Stock never sets the animation matrix or the
     * transition alpha of a row. [shift] = y of the list's origin inside the area, [remaining] = how far stock can still
     * scroll (-1 = unknown). Returns how many cards can be seen.
     */
    private fun motion(list: ViewGroup, shift: Float, areaH: Float, open: Float, d: Float, remaining: Float, scrolled: Boolean): Int {
        val cards = ArrayList<Place>()
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            val row = name.endsWith("ExpandableNotificationRow")
            if (!row && !name.endsWith("SectionHeaderView")) continue
            if (c.visibility != View.VISIBLE || c.width <= 0 || c.height <= 0) continue
            if (row && pinned(c)) { still(c); continue }
            cards.add(Place(c, row, (actualHeight(c) ?: c.height).toFloat(), shift + c.y))
        }
        cards.sortBy { it.top }
        // the line the bottom deck stands on; it moves down at the end of the list, so the last card always comes out
        var line = areaH - 48f * d
        val lowest = cards.lastOrNull()
        if (lowest != null && remaining >= 0f) line = (lowest.top + lowest.h - remaining).coerceIn(line, maxOf(line, areaH - 8f * d))
        for (p in cards) {
            // a tall card is held by 120 dp of it
            val hold = kotlin.math.min(p.h, 120f * d)
            val under = p.top - (line - hold)
            val over = hold - (p.top + p.h)
            if (under > 0f) {
                p.low = if (p.row) under / (hold + 8f * d) else 1f
                val deep = kotlin.math.min(p.low, 2f)
                p.scale = 1f - 0.05f * deep
                p.shown = line - hold + 14f * d * deep
                p.alpha = if (p.row) (3f - p.low).coerceIn(0f, 1f) else (1f - under / hold).coerceIn(0f, 1f)
            } else if (over > 0f && scrolled) {
                p.high = over / (hold + 8f * d)
                val deep = kotlin.math.min(p.high, 1f)
                p.scale = 1f - 0.08f * deep
                p.shown = hold - p.h // held: its lower edge stays
                p.alpha = (1f - p.high).coerceIn(0f, 1f)
            }
        }
        var past = 0f
        var above = 0f
        var seen = 0
        for ((index, p) in cards.withIndex()) {
            val c = p.view
            val swipe = if (p.row) (kotlin.math.abs(swiped(c)) / c.width).coerceIn(0f, 1f) else 0f
            val scale = p.scale * (1f - 0.04f * swipe)
            val rise = (1f - open) * kotlin.math.min(index, 6) * 16f * d
            val alpha = p.alpha * (1f - 0.45f * swipe)
            val top = p.shown + rise
            val bottom = top + p.h * scale
            // bottom deck: the card above is in front. Top deck: the card below is in front.
            var cutTop = 0f
            var cutBottom = 0f
            if (p.low > 0f) cards.getOrNull(index - 1)?.let { f -> cutTop = (f.shown + rise + f.h * f.scale - top).coerceAtLeast(0f) }
            if (p.high > 0f) cards.getOrNull(index + 1)?.let { f -> cutBottom = (bottom - (f.shown + rise)).coerceAtLeast(0f) }
            if (alpha > 0.05f && bottom > 0f && top < areaH && cutTop + cutBottom < p.h) {
                seen++
                above = maxOf(above, -top)
                past = maxOf(past, bottom - areaH)
            }
            if (p.row) {
                val depth = (maxOf(p.low, p.high).coerceAtMost(1f) * 1000).toInt()
                val hidden = intArrayOf((cutTop / scale).toInt(), (cutBottom / scale).toInt(), depth)
                val had = deck[c]
                if (had == null || !had.contentEquals(hidden)) { deck[c] = hidden; c.invalidate() }
                content(c, (1f - (cutTop + cutBottom) / (p.h * 0.3f)).coerceIn(0f, 1f))
            }
            val now = intArrayOf((scale * 1000).toInt(), (top - p.top).toInt(), (alpha * 255).toInt(), c.width)
            if (moved[c]?.contentEquals(now) == true && c.transitionAlpha == now[2] / 255f) continue
            moved[c] = now
            matrix.setScale(scale, scale, c.width / 2f, 0f)
            matrix.postTranslate(0f, top - p.top)
            c.animationMatrix = matrix
            c.transitionAlpha = now[2] / 255f
        }
        overTop = above
        overBottom = past
        return seen
    }

    /** The row's content (not its background view, which stays hidden behind our glass). */
    private fun content(row: View, a: Float) {
        val g = row as? ViewGroup ?: return
        for (i in 0 until g.childCount) {
            val k = g.getChildAt(i)
            if (!k.javaClass.name.endsWith("BackgroundView") && k.transitionAlpha != a) k.transitionAlpha = a
        }
    }

    private fun scrollRange(list: View) = try {
        list.javaClass.getDeclaredMethod("getScrollRange").apply { isAccessible = true }.invoke(list) as Int
    } catch (_: Throwable) { -1 }

    private fun still(c: View) {
        if (moved.remove(c) == null) return
        c.animationMatrix = null
        c.transitionAlpha = 1f
        content(c, 1f)
        if (deck.remove(c) != null) c.invalidate()
    }

    private fun pinned(c: View) = try { c.javaClass.getMethod("isPinned").invoke(c) == true } catch (_: Throwable) { false }

    private fun swiped(c: View) = try { c.javaClass.getMethod("getTranslation").invoke(c) as Float } catch (_: Throwable) { 0f }

    private fun actualHeight(c: View): Int? {
        var cls: Class<*>? = c.javaClass
        while (cls != null) {
            try { return (cls.getDeclaredField("mActualHeight").apply { isAccessible = true }.get(c) as Int).takeIf { it > 0 } }
            catch (_: NoSuchFieldException) { cls = cls.superclass }
            catch (_: Throwable) { return null }
        }
        return null
    }

    /** The stock footer is replaced by the card header; the rows themselves are skinned by [NotifPaint]. */
    private fun dress(list: ViewGroup) {
        var over = false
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
            // v163: the deck replaces the stock shelf
            if (name.endsWith("NotificationShelf")) { shelf = WeakReference(c); continue }
            if (name.endsWith("SectionHeaderView")) { whiten(c, 0); continue }
            if (c.visibility == View.VISIBLE && name.endsWith("ExpandableNotificationRow") && c.y + listY + c.height > area.bottom) over = true
        }
        overflow = over
    }

    private fun whiten(v: View, depth: Int) {
        if (v is TextView) {
            if (titles.none { it.first.get() === v }) titles.add(Pair(WeakReference(v), v.textColors))
            if (v.currentTextColor != -1) v.setTextColor(-1)
        } else if (v is ViewGroup && depth < 4) for (i in 0 until v.childCount) whiten(v.getChildAt(i), depth + 1)
    }

    private fun undress() {
        overflow = false
        shelf?.get()?.transitionAlpha = 1f
        shelf = null
        for ((r, x) in footers) r.get()?.translationX = x
        footers.clear()
        for ((r, color) in titles) r.get()?.setTextColor(color)
        titles.clear()
    }

    fun release() {
        val list = held ?: return
        held = null
        undress()
        restore(list)
        for (c in moved.keys.toList()) still(c)
        area.setEmpty()
        list.translationY = oldY
        list.clipBounds = oldClip
        list.setRenderEffect(null)
        faded = -1
        touched = false
        touching = false
        pinned = false
        offset = 0f; velocity = 0f; frameAt = 0L
        pulling = false; onRows = false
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

    private fun hasRows(list: ViewGroup) = (0 until list.childCount).any { list.getChildAt(it).javaClass.name.endsWith("ExpandableNotificationRow") }

    /** Y of the highest visible notification row, null = the list has none. */
    private fun firstRowY(list: ViewGroup): Float? {
        var best: Float? = null
        var header: Float? = null
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            if (c.visibility != View.VISIBLE || c.height <= 0) continue
            val name = c.javaClass.name
            // v163: a section header ("Silent") above the first row is part of the list's start, it must not be cut off
            if (name.endsWith("SectionHeaderView")) { if (c.alpha > 0.01f && (header == null || c.y < header)) header = c.y; continue }
            if (!name.endsWith("ExpandableNotificationRow")) continue
            if (best == null || c.y < best) best = c.y
        }
        val first = best ?: return null
        return header?.let { kotlin.math.min(it, first) } ?: first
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
