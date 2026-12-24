package com.thunder.systemui.hook

import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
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
    private const val PULL = 0.75f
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
    /** The unresisted pull behind [offset] while the finger is down. */
    private var raw = 0f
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

    /** The finger on the shade: it pulls the rows with resistance, letting go hands them to the spring. */
    fun touch(action: Int) {
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true; touched = true; pinned = false
            velocity = 0f; raw = unrubber(offset) // catching a running spring does not jump
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touching = false; raw = 0f; frameAt = 0L
            held?.postInvalidateOnAnimation()
        }
    }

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
        val rows = firstRowY(list) ?: return release()
        val scroll = try { list.javaClass.getMethod("getOwnScrollY").invoke(list) as Int } catch (_: Throwable) { 0 }
        if (held !== list) {
            release()
            held = list
            oldY = list.translationY
            oldClip = list.clipBounds
            home = Float.NaN
            offset = 0f; velocity = 0f; raw = 0f; frameAt = 0L
        }
        // v158: at the top of the list every move stock makes on its own (overscroll, the hidden quick settings pushing the
        // rows down, a removed first row) is taken out of the list position and goes into our spring instead. So the list
        // always comes back to start right under the header. Scrolled, the anchor is held.
        if (scroll <= 0 || home.isNaN()) {
            val anchor = rows + scroll
            val moved = if (home.isNaN()) 0f else anchor - home
            home = anchor
            if (!touched || pinned) { offset = 0f; velocity = 0f; raw = 0f }
            else if (moved != 0f) {
                if (touching) { raw += moved; offset = rubber(raw) } else offset += moved
            }
        }
        reach = 220f * card.resources.displayMetrics.density
        if (!touching && (offset != 0f || velocity != 0f)) settle()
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
        fade(list, t, area.height(), scroll > 0, false, 12f * card.resources.displayMetrics.density)
        // keep the frames coming until the spring rests
        if (!touching && offset != 0f) { list.postInvalidateOnAnimation(); card.postInvalidateOnAnimation() }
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

    /** Rows melt away at the top (scrolled) and at the bottom (more below) instead of being cut. */
    private fun fade(list: View, t: Int, h: Int, above: Boolean, below: Boolean, length: Float) {
        val key = if (!above && !below) -1 else 31 * (31 * t + h) + (if (above) 1 else 0) + (if (below) 2 else 0)
        if (key == faded) return
        faded = key
        if (key == -1 || h <= 0) { list.setRenderEffect(null); return }
        val part = (length / h).coerceAtMost(0.4f)
        val mask = LinearGradient(0f, t.toFloat(), 0f, (t + h).toFloat(),
            intArrayOf(if (above) 0 else -1, -1, -1, if (below) 0 else -1), floatArrayOf(0f, part, 1f - part, 1f), Shader.TileMode.CLAMP)
        list.setRenderEffect(RenderEffect.createBlendModeEffect(RenderEffect.createOffsetEffect(0f, 0f),
            RenderEffect.createShaderEffect(mask), BlendMode.DST_IN))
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
            val night = (v.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val ink = if (night) -1 else 0xFF171B24.toInt()
            if (v.currentTextColor != ink) v.setTextColor(ink)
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
        area.setEmpty()
        list.translationY = oldY
        list.clipBounds = oldClip
        list.setRenderEffect(null)
        faded = -1
        touched = false
        touching = false
        pinned = false
        offset = 0f; velocity = 0f; raw = 0f; frameAt = 0L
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
