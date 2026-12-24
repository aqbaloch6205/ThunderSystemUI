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
    private const val FADE_TOP = 56f
    private const val FADE_BOTTOM = 44f
    /** v163: blur radius of the rows inside the edge fades, in dp. */
    private const val EDGE_BLUR = 14f
    /** v163: room under the rows for the deck, in dp. */
    const val DECK = 18f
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
    private var dumped = false

    /** v163: the deck under the list, 0..1 for the first and the second card, and where the cards sit (card coordinates). */
    var deckOne = 0f
        private set
    var deckTwo = 0f
        private set
    var deckLeft = 0f
        private set
    var deckWidth = 0f
        private set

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
        val deckRoom = (DECK * card.resources.displayMetrics.density).toInt()
        area.set(cardX, cardY + header.toInt(), cardX + card.width, cardY + card.height - deckRoom)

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
        motion(list, baseY + y - area.top, area.height().toFloat(), alpha.coerceIn(0f, 1f), d)
        // v162: the edge is see-through as soon as a card reaches it (12 dp is enough for the full fade), whatever moved it there
        val above = maxOf(overTop, scroll.toFloat())
        fade(list, t, area.height(), (above / (12f * d)).coerceIn(0f, 1f), (overBottom / (12f * d)).coerceIn(0f, 1f), d)
        deck(card, list, baseX - cardX, d)
        if (!dumped && !touching && calm >= 30) { dumped = true; dump(list, card) }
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

    /**
     * v163: rows melt away at both edges and go out of focus on the way (progressive blur): a sharp copy and a blurred copy
     * of the list are cross faded inside the edge zones. [above] / [below] = 0..1.
     */
    private fun fade(list: View, t: Int, h: Int, above: Float, below: Float, d: Float) {
        val top = (above * 32f).toInt()
        val bottom = (below * 32f).toInt()
        val key = if (top == 0 && bottom == 0) -1 else 31 * (31 * (31 * t + h) + top) + bottom
        if (key == faded) return
        faded = key
        if (key == -1 || h <= 0) { list.setRenderEffect(null); return }
        val up = (FADE_TOP * d / h).coerceAtMost(0.3f)
        val down = (FADE_BOTTOM * d / h).coerceAtMost(0.3f)
        // u = 0 at the edge, 1 where the zone ends; smoothstep, so neither end of the fade shows a line
        val u = floatArrayOf(0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f)
        val pos = FloatArray(12) { if (it < 6) up * u[it] else 1f - down * u[11 - it] }
        // how much of a row is left at each stop; the top goes to nothing, the bottom keeps a little to meet the deck
        val left = FloatArray(12) {
            val x = u[if (it < 6) it else 11 - it]
            val gone = 1f - x * x * (3f - 2f * x)
            1f - gone * if (it < 6) top / 32f else bottom / 32f * 0.85f
        }
        fun mask(a: (Float) -> Float) = RenderEffect.createShaderEffect(LinearGradient(0f, t.toFloat(), 0f, (t + h).toFloat(),
            IntArray(12) { ((a(left[it]).coerceIn(0f, 1f) * 255).toInt() shl 24) or 0x00FFFFFF }, pos, Shader.TileMode.CLAMP))
        val sharp = RenderEffect.createBlendModeEffect(RenderEffect.createOffsetEffect(0f, 0f), mask { it * it }, BlendMode.DST_IN)
        val soft = RenderEffect.createBlendModeEffect(
            RenderEffect.createBlurEffect(EDGE_BLUR * d, EDGE_BLUR * d, Shader.TileMode.DECAL),
            mask { it * (1f - it) }, BlendMode.DST_IN)
        list.setRenderEffect(RenderEffect.createBlendModeEffect(sharp, soft, BlendMode.PLUS))
    }

    /** v163: how many cards wait below the edge decides the deck; it grows with the scroll, so it never pops. */
    private fun deck(card: View, list: ViewGroup, listX: Float, d: Float) {
        fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        var row: View? = null
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            if (c.visibility == View.VISIBLE && c.width > 0 && c.javaClass.name.endsWith("ExpandableNotificationRow") && !pinned(c)) { row = c; break }
        }
        val one = if (row == null) 0f else ease(overBottom / (24f * d))
        val two = if (row == null) 0f else ease((overBottom - 80f * d) / (24f * d))
        val x = if (row == null) deckLeft else listX + row.left
        val w = row?.width?.toFloat() ?: deckWidth
        if (one == deckOne && two == deckTwo && x == deckLeft && w == deckWidth) return
        deckOne = one; deckTwo = two; deckLeft = x; deckWidth = w
        card.invalidate()
    }

    /**
     * v164, diagnosis only: once per open, after the list rests, the numbers stock lays it out with (tag ThunderDump).
     * Stock ends the stack above the card's bottom; these show which value does it.
     */
    private fun dump(list: ViewGroup, card: View) {
        fun say(s: String) { s.chunked(900).forEach { Log.i("ThunderDump", it) } }
        fun numbers(o: Any, stopAt: String): String {
            val out = StringBuilder()
            var cls: Class<*>? = o.javaClass
            while (cls != null && cls.name != stopAt) {
                for (f in cls.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    if (f.type != Int::class.javaPrimitiveType && f.type != Float::class.javaPrimitiveType && f.type != Boolean::class.javaPrimitiveType) continue
                    try { f.isAccessible = true; out.append(f.name).append('=').append(f.get(o)).append(' ') } catch (_: Throwable) {}
                }
                cls = cls.superclass
            }
            return out.toString()
        }
        fun rows(group: ViewGroup, depth: Int) {
            for (i in 0 until group.childCount) {
                val c = group.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                val row = c.javaClass.name.endsWith("ExpandableNotificationRow")
                if (row) say("row depth=$depth y=${c.y} h=${c.height} actual=${actualHeight(c)} clip=${c.clipBounds}")
                if (c is ViewGroup && depth < 4) rows(c, if (row) depth + 1 else depth)
            }
        }
        try {
            val at = IntArray(2)
            card.getLocationOnScreen(at)
            say("card top=${at[1]} h=${card.height} list h=${list.height} ty=${list.translationY} area=$area home=$home")
            say("list: " + numbers(list, "android.view.ViewGroup"))
            var cls: Class<*>? = list.javaClass
            while (cls != null && cls.name != "android.view.ViewGroup") {
                for (f in cls.declaredFields) if (f.type.name.endsWith("AmbientState")) {
                    f.isAccessible = true
                    f.get(list)?.let { say("ambient: " + numbers(it, "java.lang.Object")) }
                }
                cls = cls.superclass
            }
            rows(list, 0)
        } catch (t: Throwable) { Log.w("ThunderDump", "dump failed", t) }
    }

    /** What we last put on a row: scale, shift, opacity. */
    private val moved = WeakHashMap<View, IntArray>()
    private val matrix = Matrix()

    /**
     * v161: every card moves on its own. It shrinks and dims as it leaves through the top or bottom edge (and grows back as
     * it comes in), gives way while it is swiped, and the cards rise one after another while the shade opens. Only the
     * animation matrix and the transition alpha are used: stock never sets them, so its own animations stay untouched.
     * [shift] = y of the list's origin inside the area.
     */
    private fun motion(list: ViewGroup, shift: Float, areaH: Float, open: Float, d: Float) {
        var past = 0f
        var above = 0f
        var index = 0
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            val row = name.endsWith("ExpandableNotificationRow")
            if (!row && !name.endsWith("SectionHeaderView")) continue
            if (c.visibility != View.VISIBLE || c.width <= 0 || c.height <= 0) continue
            if (row && pinned(c)) { still(c); continue }
            val h = (actualHeight(c) ?: c.height).toFloat()
            val top = shift + c.y
            past = maxOf(past, top + h - areaH)
            above = maxOf(above, -top)
            // only the last part of a card (at most 96 dp) drives the effect: a tall card does not shrink while mostly visible
            val zone = kotlin.math.min(h, 96f * d).coerceAtLeast(1f)
            val inTop = ((top + h) / zone).coerceIn(0f, 1f)
            val inBottom = ((areaH - top) / zone).coerceIn(0f, 1f)
            val atTopEdge = inTop < inBottom
            val seen = kotlin.math.min(inTop, inBottom).let { it * it * (3f - 2f * it) }
            val swipe = if (row) (kotlin.math.abs(swiped(c)) / c.width).coerceIn(0f, 1f) else 0f
            // v163: at the bottom a card narrows to the width of the deck's first card and stays visible longer
            val small = if (atTopEdge) 0.9f else 0.92f
            val dim = if (atTopEdge) 0.15f else 0.4f
            val scale = (small + (1f - small) * seen) * (1f - 0.04f * swipe)
            val rise = (1f - open) * kotlin.math.min(index, 6) * 16f * d
            val alpha = (dim + (1f - dim) * seen) * (1f - 0.45f * swipe)
            index++
            val now = intArrayOf((scale * 1000).toInt(), rise.toInt(), (alpha * 255).toInt(), if (atTopEdge) h.toInt() else 0, c.width)
            if (moved[c]?.contentEquals(now) == true && c.transitionAlpha == now[2] / 255f) continue
            moved[c] = now
            matrix.setScale(scale, scale, c.width / 2f, if (atTopEdge) h else 0f)
            matrix.postTranslate(0f, rise)
            c.animationMatrix = matrix
            c.transitionAlpha = now[2] / 255f
        }
        overTop = above
        overBottom = past
    }

    private fun still(c: View) {
        if (moved.remove(c) == null) return
        c.animationMatrix = null
        c.transitionAlpha = 1f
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
        dumped = false
        deckOne = 0f; deckTwo = 0f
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
