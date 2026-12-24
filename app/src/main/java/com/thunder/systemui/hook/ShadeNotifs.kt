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
    /** v165: how far each card of the bottom stack shows below the one in front of it, in dp. */
    private const val STRIP = 22f
    /** v165: a card taller than this (dp) is never held back in the stack, it just scrolls through. */
    private const val TALL = 240f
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
        motion(list, baseY + y - area.top, area.height().toFloat(), alpha.coerceIn(0f, 1f), d)
        // v162: the edge is see-through as soon as a card reaches it (12 dp is enough for the full fade), whatever moved it there
        val above = maxOf(overTop, scroll.toFloat())
        // v165: no fade at the bottom any more, the cards stack there
        fade(list, t, area.height(), (above / (12f * d)).coerceIn(0f, 1f), 0f, d)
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
        // how much of a row is left at each stop; the top goes to nothing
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

    /** What we last put on a row: scale, shift, opacity, cut. */
    private val moved = WeakHashMap<View, IntArray>()
    /** v165: the clip a row had from stock (first) and the one we put on it (second). */
    private val clips = WeakHashMap<View, Array<Rect?>>()
    private val matrix = Matrix()

    /** One card on screen. [view] null = the header of an open group: it takes room but is not moved. */
    private class Piece(val view: View?, val top: Float, val h: Float)

    /**
     * v165: the cards are the real notifications. At the bottom they are held on a line and slide behind each other (the
     * stack), narrower and fainter the deeper they are; scrolling pulls them out from under the card above, one by one. At
     * the top they shrink and dim as they leave, as before. Only the animation matrix, the transition alpha and the clip
     * bounds are used. A held card is only ever shown below the card in front of it, so glass never lies on glass and
     * touches still land on the right row. [shift] = y of the list's origin inside the area.
     */
    private fun motion(list: ViewGroup, shift: Float, areaH: Float, open: Float, d: Float) {
        val seenNow = HashSet<View>()
        val units = ArrayList<Piece>()
        val titles = ArrayList<View>()
        var above = 0f
        val split = try { Settings.System.getInt(list.context.contentResolver, "thunder_notif_split", 1) != 0 } catch (_: Throwable) { true }
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (c.visibility != View.VISIBLE || c.width <= 0 || c.height <= 0) continue
            if (name.endsWith("SectionHeaderView")) { titles.add(c); continue }
            if (!name.endsWith("ExpandableNotificationRow") || pinned(c)) continue
            val h = (actualHeight(c) ?: c.height).toFloat()
            val top = shift + c.y
            above = maxOf(above, -top)
            val kids = if (split && call(c, "isGroupExpanded") == true)
                (call(c, "getAttachedChildren") as? List<*>)?.filterIsInstance<View>()?.filter { it.visibility == View.VISIBLE && it.height > 0 }
                else null
            if (kids.isNullOrEmpty()) { units.add(Piece(c, top, h)); continue }
            val inner = kids.map { Piece(it, top + within(it, c), (actualHeight(it) ?: it.height).toFloat()) }.sortedBy { it.top }
            units.add(Piece(null, top, inner.first().top - top - 6f * d))
            units.addAll(inner)
        }
        units.sortBy { it.top }

        // the line the front card of the stack rests on; near the end of the list it moves down so the last card gets free
        var line = areaH - (2f * STRIP + 4f) * d
        val left = scrollLeft(list)
        val lastBottom = units.lastOrNull()?.let { it.top + it.h } ?: 0f
        if (left != null) line = maxOf(line, lastBottom - left)

        var past = 0f
        var depth = 0f       // how deep the next held card sits
        var stacking = false // the card in front is itself past the line
        var drawn = -1e6f    // drawn bottom of the card in front
        var index = 0
        for ((n, u) in units.withIndex()) {
            val bottom = u.top + u.h
            val over = bottom - line
            past = maxOf(past, bottom - areaH)
            val v = u.view
            val hold = v != null && over > 0f && u.h <= TALL * d && (left != null || n < units.size - 1)
            val deep = if (hold && stacking) depth else 0f
            val place = if (hold) minOf(bottom, line + STRIP * d * minOf(deep, 2f)) else bottom
            if (v != null) {
                seenNow.add(v)
                val zone = kotlin.math.min(u.h, 96f * d).coerceAtLeast(1f)
                val inTop = if (v.parent === list) (bottom / zone).coerceIn(0f, 1f) else 1f
                val seen = inTop * inTop * (3f - 2f * inTop)
                val swipe = (kotlin.math.abs(swiped(v)) / v.width).coerceIn(0f, 1f)
                val narrow = 1f - 0.07f * minOf(deep, 2f)
                val scale = (0.9f + 0.1f * seen) * narrow * (1f - 0.04f * swipe)
                val rise = (1f - open) * kotlin.math.min(index, 6) * 16f * d
                val alpha = (0.15f + 0.85f * seen) * (1f - 0.45f * swipe) * (1f - 0.18f * minOf(deep, 2f)) * (3f - deep).coerceIn(0f, 1f)
                val shiftY = place - bottom
                // only what lies below the card in front is shown (in the row's own coordinates)
                val cutTop = if (hold) (u.h + (drawn + 2f * d - place) / scale).coerceIn(0f, u.h) else 0f
                val fromTop = hold || bottom < areaH / 2f
                index++
                put(v, scale, shiftY + rise, alpha, cutTop.toInt(), if (fromTop) u.h else 0f, u.h.toInt())
            }
            drawn = maxOf(drawn, place - 3f * d)
            if (over > 0f) {
                depth = deep + (over / (48f * d)).coerceIn(0f, 1f)
                stacking = true
            }
        }
        for (t in titles) {
            val a = ((line - (shift + t.y)) / t.height).coerceIn(0f, 1f)
            seenNow.add(t)
            put(t, 1f, 0f, a, 0, 0f, t.height)
        }
        for (c in moved.keys.toList()) if (c !in seenNow) still(c)
        overTop = above
        overBottom = past
    }

    private fun put(c: View, scale: Float, ty: Float, alpha: Float, cutTop: Int, pivotY: Float, h: Int) {
        val now = intArrayOf((scale * 1000).toInt(), ty.toInt(), (alpha.coerceIn(0f, 1f) * 255).toInt(), pivotY.toInt(), c.width)
        if (moved[c]?.contentEquals(now) != true || c.transitionAlpha != now[2] / 255f) {
            moved[c] = now
            matrix.setScale(scale, scale, c.width / 2f, pivotY)
            matrix.postTranslate(0f, ty)
            c.animationMatrix = matrix
            c.transitionAlpha = now[2] / 255f
        }
        clip(c, cutTop, h)
    }

    /** Cuts the top [cutTop] pixels off a held card, inside whatever clip stock has on it; 0 = give stock's clip back. */
    private fun clip(c: View, cutTop: Int, h: Int) {
        val kept = clips[c]
        val now = c.clipBounds
        // stock may set a new clip at any time: that one is the base from then on
        val stock = if (kept != null && now == kept[1]) kept[0] else now
        if (cutTop <= 0) {
            if (kept != null) { if (now == kept[1]) c.clipBounds = stock; clips.remove(c) }
            return
        }
        val bottom = if (stock != null) minOf(stock.bottom, h) else h
        val mine = Rect(0, minOf(cutTop, bottom), c.width, bottom)
        if (now != mine) c.clipBounds = mine
        clips[c] = arrayOf(stock, mine)
    }

    private fun still(c: View) {
        clip(c, 0, 0)
        if (moved.remove(c) == null) return
        c.animationMatrix = null
        c.transitionAlpha = 1f
    }

    /** y of [v] inside [root], one of its parents. */
    private fun within(v: View, root: View): Float {
        var y = 0f
        var at: View? = v
        while (at != null && at !== root) { y += at.y; at = at.parent as? View }
        return y
    }

    private fun call(v: View, name: String): Any? = try { v.javaClass.getMethod(name).invoke(v) } catch (_: Throwable) { null }

    /** How far the list can still scroll, null = this ROM does not tell. */
    private fun scrollLeft(list: View): Float? {
        var cls: Class<*>? = list.javaClass
        while (cls != null) {
            try {
                val range = cls.getDeclaredMethod("getScrollRange").apply { isAccessible = true }.invoke(list) as Int
                return (range - scrollOf(list)).coerceAtLeast(0).toFloat()
            } catch (_: NoSuchMethodException) { cls = cls.superclass }
            catch (_: Throwable) { return null }
        }
        return null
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
