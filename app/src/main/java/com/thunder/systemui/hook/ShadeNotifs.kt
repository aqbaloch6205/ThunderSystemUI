package com.thunder.systemui.hook

import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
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
    /** v164: how much of each card behind shows (dp), and the height a tall card has while it waits in the stack. */
    private const val PEEK = 28f
    private const val FACE = 100f
    private const val NO_IME = -100000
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

    /** v144: the rows do not fit in the card / the list is at its start. */
    var overflow = false
        private set
    var atTop = true
        private set
    private val footers = ArrayList<Pair<WeakReference<View>, Float>>()
    private var touching = false
    private var touched = false
    private var faded = -1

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
    /** How far the cards reach past the top edge right now. */
    private var overTop = 0f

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
        // v163: stock's stack ends where the card ends, not where the stock shade would end
        val dp = card.resources.displayMetrics.density
        reachDown(list, (home + area.height() - (2f * PEEK + 4f) * dp + closed).toInt(), dp)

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
        fade(list, t, area.height(), (above / (12f * d)).coerceIn(0f, 1f), 0f, d)
        // keep the frames coming until the spring rests
        if (waiting || (!pulling && offset != 0f)) { list.postInvalidateOnAnimation(); card.postInvalidateOnAnimation() }
    }

    /**
     * v164: the list itself is made as tall as all its rows, so stock lays every row out at full size: no shelf, no squeezed
     * last rows. Only `mMaxLayoutHeight` (what stock scrolls against) stays at the card's end; the stack is drawn by [motion].
     * [end] = where the last card has to rest, in the list's own coordinates. A stock relayout puts its height back, the next
     * frame sets ours again.
     */
    private fun reachDown(list: ViewGroup, end: Int, d: Float) {
        if (stuck || end <= 0) return
        try {
            fun field(name: String) = list.javaClass.getDeclaredField(name).apply { isAccessible = true }
            val max = field("mMaxLayoutHeight")
            val ime = field("mImeInset")
            val tall = maxOf(end, field("mContentHeight").getInt(list) + home.toInt() + (200 * d).toInt()).coerceAtMost(9000)
            // without this the extra height would be counted as a keyboard overlap and scroll too far; a real keyboard wins
            val typing = ime.getInt(list) > 0
            if (!typing && ime.getInt(list) != NO_IME) ime.setInt(list, NO_IME)
            if (list.height == tall && max.getInt(list) == end) return
            list.bottom = list.top + tall
            max.setInt(list, end)
            val state = field("mAmbientState").get(list)!!
            val open = state.javaClass.getDeclaredField("mExpansionFraction").apply { isAccessible = true }.getFloat(state)
            list.javaClass.getMethod("updateAlgorithmHeightAndPadding").invoke(list)
            list.javaClass.getMethod("updateStackEndHeightAndStackHeight", Float::class.javaPrimitiveType).invoke(list, open)
            list.javaClass.getMethod("requestChildrenUpdate").invoke(list)
            list.postInvalidateOnAnimation()
        } catch (t: Throwable) {
            stuck = true
            Log.w(TAG, "list height not changed", t)
        }
    }

    private var stuck = false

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

    /** What we last put on a row: scale, shift, opacity. */
    private val moved = WeakHashMap<View, IntArray>()
    private val matrix = Matrix()

    /** A card we cut or tucked: [bottom] = where it ends, [front] = the card lying over it, both in the row's pixels. */
    class Tuck(val bottom: Int, val front: RectF?, val label: String?, val ink: Int)
    /** v165: rows whose content we faded out while they wait behind another card. */
    private val blanked = WeakHashMap<View, Float>()
    private val tucks = WeakHashMap<View, Tuck>()
    fun tuck(row: View): Tuck? = tucks[row]

    /** Rows we moved up over a hidden section title: [0] = what we set, [1] = where stock had it. */
    private val lifted = WeakHashMap<View, FloatArray>()
    /** The height taken out by hidden section titles. */
    private var closed = 0f

    private fun natural(c: View): Float {
        val l = lifted[c] ?: return c.translationY
        return if (c.translationY == l[0]) l[1] else c.translationY
    }

    /**
     * v166: the ColorOS rule. Cards follow each other at full size. The first one that does not fit above [line] slips
     * behind the last full card and shows as a strip UNDER it, the next one as a smaller strip under that, the rest are
     * hidden. A strip is always placed from the card in front of it, so it can never lie on top of a card. A tall card
     * (open group, long text) is not stacked while enough of it shows: it is cut at [line] and scrolls.
     * [shift] = y of the list's origin inside the area.
     */
    private fun motion(list: ViewGroup, shift: Float, areaH: Float, open: Float, d: Float) {
        val rows = ArrayList<View>()
        var next = Float.NaN       // where the next row starts, in the list
        var title = 0f
        var taken = 0f
        val places = ArrayList<Float>()
        val heights = ArrayList<Float>()
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (c.visibility == View.GONE || c.width <= 0) continue
            // the space of a section title is closed, so silent cards follow the others like any card
            if (name.endsWith("SectionHeaderView")) { title = c.height + 2f * d; continue }
            if (!name.endsWith("ExpandableNotificationRow")) continue
            if (pinned(c)) { still(c); continue }
            val h = fullHeight(c)
            if (h <= 0) continue
            noCut(c)
            // only the first row's place comes from stock (it carries the scroll), every other row follows from it
            val y = natural(c)
            val target = if (next.isNaN()) y else next
            if (!next.isNaN()) taken += title
            title = 0f
            next = target + h + 2f * d
            if (kotlin.math.abs(target - y) > 0.5f) { lifted[c] = floatArrayOf(target, y); c.translationY = target }
            else lifted.remove(c)?.let { if (c.translationY == it[0]) c.translationY = it[1] }
            rows.add(c); places.add(target); heights.add(h.toFloat())
        }

        val line = areaH - (2f * PEEK + 4f) * d
        var above = 0f
        var depth = 0f
        var frontBottom = 0f       // shown bottom and scale of the card in front
        var frontScale = 1f
        var rest = 0
        val from = LinkedHashSet<String>()
        var third: Pair<View, Tuck>? = null
        for ((index, c) in rows.withIndex()) {
            val h = heights[index]
            val top = shift + places[index]
            val short = kotlin.math.min(h, FACE * d)
            above = maxOf(above, -top)
            // a tall card with enough room above the line is only cut there
            val tall = h > short && line - top >= short
            val part = if (index == 0 || tall) 0f else ((top + short - line) / (24f * d)).coerceIn(0f, 1f)
            depth = if (part > 0f) depth + part else 0f
            val deep = depth.coerceAtMost(2f)

            val natural = if (tall) kotlin.math.min(top + h, line) else top + h
            val bottom = if (part > 0f) short else natural - top           // in the card's own pixels
            val shownBottom = if (part > 0f) natural + (frontBottom + PEEK * d - natural) * part else natural
            val gone = ((top + h) / short.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val swipe = (kotlin.math.abs(swiped(c)) / c.width).coerceIn(0f, 1f)
            val scale = (0.92f + 0.08f * gone) * (1f - 0.09f * deep) * (1f - 0.04f * swipe)
            val rise = (1f - open) * kotlin.math.min(index, 6) * 16f * d
            val alpha = gone * (1f - 0.45f * swipe) * (3f - depth).coerceIn(0f, 1f)

            if (depth > 1.5f) { rest += count(c); appName(c)?.let { from.add(it) } }
            // only the plate shows behind another card, never its icon or text
            blank(c, (1f - part * 2f).coerceIn(0f, 1f) * if (depth > 1f) 0f else 1f)
            if (alpha > 0f && c.visibility != View.VISIBLE) c.visibility = View.VISIBLE

            var front: RectF? = null
            var clipTop = 0
            if (part > 0f) {
                val half = c.width / 2f
                fun lx(x: Float) = half + (x - half) / scale
                fun ly(v: Float) = bottom + (v - shownBottom) / scale
                val edge = frontBottom - 3f * d
                front = RectF(lx(half - half * frontScale), ly(edge - 2000f * d), lx(half + half * frontScale), ly(edge))
                clipTop = ly(edge - 22f * d).toInt().coerceAtLeast(0)
            }

            if (part > 0f || bottom < h) {
                val want = Rect(-c.width, clipTop, c.width * 2, bottom.toInt().coerceAtLeast(clipTop))
                if (c.clipBounds != want) c.clipBounds = want
                val text = if (depth > 0.5f && depth <= 1.5f) count(c).let { if (it == 1) "1 notification" else "$it notifications" } else null
                val ink = (((depth - 0.5f) * 2f).coerceIn(0f, 1f) * 255).toInt()
                if (depth > 1.5f && third == null) third = c to Tuck(bottom.toInt(), front, null, 0)
                else keep(c, bottom.toInt(), front, text, ink)
            } else unclip(c)
            if (depth < 2.5f) { frontBottom = shownBottom; frontScale = scale }

            val move = shownBottom - (top + bottom) + rise
            val now = intArrayOf((scale * 1000).toInt(), move.toInt(), (alpha * 255).toInt(), bottom.toInt(), c.width)
            if (moved[c]?.contentEquals(now) == true && c.transitionAlpha == now[2] / 255f) continue
            moved[c] = now
            matrix.setScale(scale, scale, c.width / 2f, bottom)
            matrix.postTranslate(0f, move)
            c.animationMatrix = matrix
            c.transitionAlpha = now[2] / 255f
        }
        overTop = above
        // one line for the last strip and everything hidden under it
        third?.let { (row, t) ->
            val names = from.take(3).joinToString(", ")
            val text = if (rest == 1) "1 notification" else if (names.isEmpty()) "$rest more" else "$rest more, from $names"
            keep(row, t.bottom, t.front, text, 255)
        }
        if (kotlin.math.abs(closed - taken) > 1f) { closed = taken; list.postInvalidateOnAnimation() }
    }

    /** The row's whole height (an open group with all its children); stock shrinks rows past the card's end. */
    private fun fullHeight(c: View): Int {
        val now = actualHeight(c) ?: c.height
        val full = try { c.javaClass.getMethod("getIntrinsicHeight").invoke(c) as Int } catch (_: Throwable) { 0 }
        if (full <= 0) return now
        if (full != now) try {
            c.javaClass.getMethod("setActualHeight", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).invoke(c, full, false)
        } catch (_: Throwable) { return now }
        return full
    }

    private fun keep(c: View, bottom: Int, front: RectF?, label: String?, ink: Int) {
        val old = tucks[c]
        if (old != null && old.bottom == bottom && old.front == front && old.label == label && old.ink == ink) return
        tucks[c] = Tuck(bottom, front, label, ink)
        c.invalidate()
    }

    /** Stock cuts rows it thinks overlap; we place them ourselves, so nothing overlaps. */
    private fun noCut(c: View) {
        for ((field, setter) in arrayOf("mClipTopAmount" to "setClipTopAmount", "mClipBottomAmount" to "setClipBottomAmount")) try {
            var cls: Class<*>? = c.javaClass
            while (cls != null && cls.declaredFields.none { it.name == field }) cls = cls.superclass
            val f = cls?.getDeclaredField(field)?.apply { isAccessible = true } ?: continue
            if (f.getInt(c) != 0) c.javaClass.getMethod(setter, Int::class.javaPrimitiveType).invoke(c, 0)
        } catch (_: Throwable) {}
    }

    /** [k] = how much of the row's content shows. The stock background view stays as [NotifPaint] left it. */
    private fun blank(c: View, k: Float) {
        if (c !is ViewGroup || (k == 1f && blanked.remove(c) == null)) return
        if (k < 1f) blanked[c] = k
        for (i in 0 until c.childCount) {
            val kid = c.getChildAt(i)
            if (!kid.javaClass.name.endsWith("NotificationBackgroundView") && kid.transitionAlpha != k) kid.transitionAlpha = k
        }
    }

    private fun count(row: View): Int = try {
        (row.javaClass.getMethod("getAttachedChildren").invoke(row) as? List<*>)?.size?.takeIf { it > 0 } ?: 1
    } catch (_: Throwable) { 1 }

    private fun appName(row: View): String? = try {
        (row.javaClass.getDeclaredField("mAppName").apply { isAccessible = true }.get(row) as? String)?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) { null }

    /** Gives a row back to stock's own clipping. */
    private fun unclip(c: View) {
        if (tucks.remove(c) == null) return
        c.clipBounds = null
        try { c.javaClass.getMethod("updateClipping\$1").invoke(c) } catch (_: Throwable) {}
        c.invalidate()
    }

    private fun still(c: View) {
        blank(c, 1f)
        unclip(c)
        lifted.remove(c)?.let { if (c.translationY == it[0]) c.translationY = it[1] }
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

    /** The card header replaces the stock footer; section titles and the shelf go too: the cards are one list. */
    private fun dress(list: ViewGroup) {
        var over = false
        list.getLocationOnScreen(at)
        val listY = at[1]
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (name.endsWith("FooterView") || name.endsWith("SectionHeaderView") || name.endsWith("NotificationShelf")) {
                if (footers.none { it.first.get() === c }) footers.add(Pair(WeakReference(c), c.translationX))
                c.translationX = 100000f
                continue
            }
            if (c.visibility == View.VISIBLE && name.endsWith("ExpandableNotificationRow") && c.y + listY + c.height > area.bottom) over = true
        }
        overflow = over
    }

    private fun undress() {
        overflow = false
        for ((r, x) in footers) r.get()?.translationX = x
        footers.clear()
    }

    fun release() {
        val list = held ?: return
        held = null
        undress()
        restore(list)
        for (c in (moved.keys + lifted.keys + tucks.keys + blanked.keys).toList()) still(c)
        closed = 0f
        try {
            val ime = list.javaClass.getDeclaredField("mImeInset").apply { isAccessible = true }
            if (ime.getInt(list) == NO_IME) ime.setInt(list, 0)
        } catch (_: Throwable) {}
        area.setEmpty()
        list.requestLayout() // v163: stock's own height comes back in onLayout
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
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            if (c.visibility == View.GONE || c.height <= 0) continue
            if (!c.javaClass.name.endsWith("ExpandableNotificationRow")) continue
            val y = natural(c)
            if (best == null || y < best) best = y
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
