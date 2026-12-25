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
import android.os.SystemClock
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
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
                // v174: stock moved its rows with no finger down: take the new place in this same frame, so nothing is seen to move
                home = anchor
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
        reachDown(list, (home + area.height() - 8f * dp + closed).toInt(), dp)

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
        dress(list)
        val d = card.resources.displayMetrics.density
        // v161: how strong each edge fade is grows with what is hidden behind it, so it never pops on or off
        val shift = baseY + y - area.top
        val height = area.height().toFloat()
        val open = alpha.coerceIn(0f, 1f)
        val below = motion(list, shift, height, open, d)
        again = {
            // stock may have moved its rows after the pre-draw: hold the list where it was before they are placed
            var held = shift
            val first = firstRowY(list)
            if (first != null && !touching && scrollOf(list) <= 0 && !home.isNaN()) {
                val moveBy = first + scrollOf(list) - home
                if (kotlin.math.abs(moveBy) > 0.5f) {
                    home += moveBy
                    last = home
                    list.translationY -= moveBy
                    held -= moveBy
                }
            }
            motion(list, held, height, open, d)
        }
        watchDraw(list)
        // v162: the edge is see-through as soon as a card reaches it (12 dp is enough for the full fade), whatever moved it there
        val above = maxOf(overTop, scroll.toFloat())
        fade(list, t, area.height(), (above / (12f * d)).coerceIn(0f, 1f), (below / (24f * d)).coerceIn(0f, 1f), d)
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
    /**
     * v168: stock writes its own row positions from a pre-draw listener that is added after ours, so it won for single
     * frames and the rows jumped. The draw listener runs after every pre-draw listener: the rows are placed again there.
     */
    private var again: (() -> Unit)? = null
    private var drawOn: ViewTreeObserver? = null
    private val drawHook = ViewTreeObserver.OnDrawListener {
        try { again?.invoke() } catch (t: Throwable) { Log.w(TAG, "rows not placed", t) }
    }

    private fun watchDraw(list: View) {
        val now = list.viewTreeObserver
        if (now === drawOn) return
        unwatchDraw()
        now.addOnDrawListener(drawHook)
        drawOn = now
    }

    private fun unwatchDraw() {
        drawOn?.let { if (it.isAlive) it.removeOnDrawListener(drawHook) }
        drawOn = null
    }

    // v169: our own easing. Stock's height animation is lost because we set the heights ourselves
    private class Ease(var height: Float, var gap: Float, var at: Long)
    private val eases = WeakHashMap<View, Ease>()
    private var before: List<View> = emptyList()
    private val clipped = WeakHashMap<View, Boolean>()
    /** When "Clear all" was pressed, 0 = not clearing. */
    private var clearAt = 0L

    private val moved = WeakHashMap<View, Boolean>()
    private val matrix = Matrix()

    /** Rows we moved up over a hidden section title: [0] = what we set, [1] = where stock had it. */
    private val lifted = WeakHashMap<View, FloatArray>()
    /** The height taken out by hidden section titles. */
    private var closed = 0f

    private fun natural(c: View): Float {
        val l = lifted[c] ?: return c.translationY
        return if (c.translationY == l[0]) l[1] else c.translationY
    }

    /**
     * v167: a plain list, no stacking. Every row sits under the one before it at full size; only the first row's place
     * comes from stock (it carries the scroll), because stock piles up the rows past the card's end.
     * [shift] = y of the list's origin inside the area. Returns how far the rows reach below the card.
     */
    private fun motion(list: ViewGroup, shift: Float, areaH: Float, open: Float, d: Float): Float {
        var next = Float.NaN
        var title = 0f
        var taken = 0f
        var index = 0
        var above = 0f
        var below = 0f
        val now = SystemClock.uptimeMillis()
        var moving = false
        val rows = ArrayList<View>()
        // a card that left (swiped or cleared): its space closes slowly over the card after it
        val here = HashSet<View>()
        for (i in 0 until list.childCount) list.getChildAt(i).let { if (it.visibility != View.GONE) here.add(it) }
        var hole = 0f
        for (old in before) {
            if (old !in here) hole += eases.remove(old)?.let { it.height + it.gap + 2f * d } ?: 0f
            else if (hole > 0f) { eases[old]?.let { it.gap += hole }; hole = 0f }
        }
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            val name = c.javaClass.name
            if (c.visibility == View.GONE || c.width <= 0) continue
            // the space of a section title is closed, so silent cards follow the others like any card
            if (name.endsWith("SectionHeaderView")) { title = c.height + 2f * d; continue }
            if (!name.endsWith("ExpandableNotificationRow")) continue
            if (pinned(c)) { still(c); continue }
            val full = fullHeight(c)
            if (full <= 0) continue
            noCut(c)
            rows.add(c)
            val ease = eases.getOrPut(c) { Ease(full.toFloat(), 0f, now) }
            // at most one frame per step, so an animation never starts with a jump
            val k = 1f - kotlin.math.exp(-(now - ease.at).coerceIn(0L, 17L) / 75f)
            ease.at = now
            ease.height += (full - ease.height) * k
            ease.gap -= ease.gap * k
            if (kotlin.math.abs(full - ease.height) < 1f) ease.height = full.toFloat() else moving = true
            if (ease.gap < 1f) ease.gap = 0f else moving = true
            val h = ease.height.toInt()
            resize(c, h, full)
            val y = natural(c)
            val target = (if (next.isNaN()) y else next) + ease.gap
            if (!next.isNaN()) taken += title
            title = 0f
            next = target + h + 2f * d
            if (kotlin.math.abs(target - y) > 0.5f) { lifted[c] = floatArrayOf(target, y); c.translationY = target }
            else lifted.remove(c)?.let { if (c.translationY == it[0]) c.translationY = it[1] }
            if (c.visibility != View.VISIBLE) c.visibility = View.VISIBLE
            above = maxOf(above, -(shift + target))
            below = maxOf(below, shift + target + h - areaH)
            // the rows come up one after another while the shade opens
            val rise = (1f - open) * kotlin.math.min(index, 6) * 16f * d
            // cards grow into place as they scroll in at the bottom and shrink away at the top
            val top = shift + target
            val edge = 90f * d
            val low = ((areaH - top) / edge).coerceIn(0f, 1f)
            val high = ((top + h) / kotlin.math.min(h.toFloat(), edge)).coerceIn(0f, 1f)
            val e = smooth(kotlin.math.min(low, high))
            var scale = 0.92f + 0.08f * e
            var alpha = 0.35f + 0.65f * e
            var side = 0f
            if (clearAt > 0L && canClear(c)) {
                val t = smooth(((now - clearAt - kotlin.math.min(index, 8) * 35L) / 240f).coerceIn(0f, 1f))
                side = t * c.width * 1.1f
                alpha *= 1f - t
                scale *= 1f - 0.06f * t
                moving = true
            }
            index++
            if (c.transitionAlpha != alpha) c.transitionAlpha = alpha
            if (rise > 0.5f || scale < 0.999f || side > 0f) {
                moved[c] = true
                matrix.setScale(scale, scale, c.width / 2f, if (low < high) 0f else h.toFloat())
                matrix.postTranslate(side, rise)
                c.animationMatrix = matrix
            } else if (moved.remove(c) != null) c.animationMatrix = null
        }
        before = rows
        if (moving) list.postInvalidateOnAnimation()
        overTop = above
        if (kotlin.math.abs(closed - taken) > 1f) { closed = taken; list.postInvalidateOnAnimation() }
        return below
    }

    private fun smooth(x: Float) = x * x * (3f - 2f * x)

    private fun canClear(c: View) = try {
        c.javaClass.getMethod("canViewBeDismissed").invoke(c) as Boolean
    } catch (_: Throwable) { true }

    /** The card shows [h] pixels of its [full] height while it opens or closes. */
    private fun resize(c: View, h: Int, full: Int) {
        if (actualHeight(c) != h) try {
            c.javaClass.getMethod("setActualHeight", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).invoke(c, h, false)
            c.invalidate()
        } catch (_: Throwable) {}
        if (h != full) {
            clipped[c] = true
            c.clipBounds = Rect(-c.width, 0, c.width * 2, h)
        } else if (clipped.remove(c) != null) c.clipBounds = null
    }

    /** The row's whole height (an open group with all its children); stock shrinks rows past the card's end. */
    private fun fullHeight(c: View): Int {
        val now = actualHeight(c) ?: c.height
        val full = try { c.javaClass.getMethod("getIntrinsicHeight").invoke(c) as Int } catch (_: Throwable) { 0 }
        return if (full > 0) full else now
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

    private fun still(c: View) {
        lifted.remove(c)?.let { if (c.translationY == it[0]) c.translationY = it[1] }
        c.transitionAlpha = 1f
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
        again = null
        eases.clear()
        before = emptyList()
        for (c in clipped.keys.toList()) c.clipBounds = null
        clipped.clear()
        // release can be called while drawing, where a draw listener must not be removed
        list.post { if (held == null) unwatchDraw() }
        undress()
        for (c in (moved.keys + lifted.keys).toList()) still(c)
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
        if (clearAt > 0L) return
        clearAt = SystemClock.uptimeMillis()
        list.postInvalidateOnAnimation()
        // the cards slide out first, then stock clears them; cards that stay come back
        list.postDelayed({ clearNow(list) }, 540L)
        list.postDelayed({ clearAt = 0L; list.postInvalidateOnAnimation() }, 900L)
    }

    private fun clearNow(list: View) {
        try {
            list.javaClass.getMethod("clearNotifications", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(list, 0, true, false)
        } catch (t: Throwable) { Log.w(TAG, "clear all failed", t) }
    }

    private fun hasRows(list: ViewGroup) = (0 until list.childCount).any { list.getChildAt(it).javaClass.name.endsWith("ExpandableNotificationRow") }

    /** Y of the highest visible notification row, null = the list has none. */
    private fun firstRowY(list: ViewGroup): Float? {
        // v174: the same row [motion] starts from (the first in order), not the highest: a new row not yet laid out sits at 0
        for (i in 0 until list.childCount) {
            val c = list.getChildAt(i)
            if (c.visibility == View.GONE || c.height <= 0) continue
            if (!c.javaClass.name.endsWith("ExpandableNotificationRow")) continue
            if (pinned(c)) continue
            return natural(c)
        }
        return null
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
