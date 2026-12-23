package com.thunder.systemui.hook

import android.app.KeyguardManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import java.util.WeakHashMap

/**
 * v151: the Thunder card drawn INSTEAD of the stock row background (smali `ThunderNotif` in `NotificationBackgroundView.onDraw`),
 * so shade, lock screen and heads-up all get it. Off (panel off or `thunder_skin_notif` = 0) = stock drawing, and the text,
 * arrows, group header and dividers go back to their stock colours.
 */
internal object NotifPaint {
    private class Look(val on: Boolean, val dark: Boolean, val frost: Boolean, val split: Boolean)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()
    private val watched = WeakHashMap<View, Boolean>()
    private val inks = WeakHashMap<TextView, ColorStateList>()
    private val icons = WeakHashMap<ImageView, Array<ColorStateList?>>()
    private val pills = WeakHashMap<View, Array<ColorStateList?>>()
    private val headers = WeakHashMap<View, Drawable>()
    private val hidden = WeakHashMap<View, Boolean>()
    private val logged = WeakHashMap<View, Boolean>()
    /** v155: what the card covers: left, top, right, bottom, radius, stack (1/0), density. */
    private val shapes = WeakHashMap<View, List<Float>>()
    private val clipped = WeakHashMap<View, List<Float>>()
    /** True once the group height hook ran: only then is there room for the stack cards. */
    private var roomy = false

    private fun flag(v: View, key: String, def: Int) =
        try { Settings.System.getInt(v.context.contentResolver, key, def) != 0 } catch (_: Throwable) { def != 0 }

    private fun look(v: View) = Look(
        flag(v, ThunderSkin.KEY, 1) && flag(v, ShadeNotifs.KEY, 1),
        flag(v, "thunder_notif_dark", 1), flag(v, "thunder_notif_frost", 0), flag(v, "thunder_notif_split", 1))

    /** Extra height of a collapsed group, where the two cards behind it show. */
    fun stackExtra(container: View): Int {
        roomy = true
        val l = look(container)
        return if (l.on && !locked(container)) (14f * container.resources.displayMetrics.density).toInt() else 0
    }

    /** v152: no stack cards on the lock screen: space is tight there and the extra height squeezed the next row. */
    private fun locked(v: View) = try {
        v.context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (_: Throwable) { false }

    /** true = drawn here, stock must not draw its background. */
    fun draw(bg: View, c: Canvas): Boolean {
        val row = bg.parent as? View ?: return false
        val name = row.javaClass.name
        if (!name.endsWith("ExpandableNotificationRow") && !name.endsWith("NotificationShelf")) return false
        watch(bg)
        shapes.remove(bg)
        val l = look(bg)
        if (!l.on) return false
        // v156: with the Thunder card on, stock never paints: not during the expand animation, not after an error here
        val saved = c.saveCount
        return try { card(bg, row, c, l) } catch (t: Throwable) {
            c.restoreToCount(saved)
            Log.w("ThunderNotif", "card failed", t)
            true
        }
    }

    /** Stock wants its blur behind a row: the answer is no while the Thunder card is on. */
    fun blur(bg: View, wanted: Boolean): Boolean {
        if (!wanted || !look(bg).on) return wanted
        hidden[bg] = true // give it back when the card is turned off
        return false
    }

    private fun card(bg: View, row: View, c: Canvas, l: Look): Boolean {
        val growing = field(bg, "mExpandAnimationRunning") == true
        val d = bg.resources.displayMetrics.density
        val cut = maxOf(int(bg, "mClipTopAmount"), int(bg, "mTopOverlap"))
        val under = maxOf(int(bg, "mClipBottomAmount"), int(bg, "mBottomOverlap"))
        val actual = int(bg, "mActualHeight", -1)
        val height = if (growing) int(bg, "mExpandAnimationHeight", bg.height) else if (actual > -1) actual else bg.height
        val width = if (growing) int(bg, "mExpandAnimationWidth", bg.width) else bg.width
        val x = (bg.width - width) / 2f
        if (!growing && cut + under >= height) return true

        // a child of a group that shows as one card draws nothing of its own
        if (!growing && call(row, "isChildInGroup") == true) {
            val parent = field(row, "mNotificationParent")
            if (!l.split || parent == null || call(parent, "isGroupExpanded") != true) return true
        }
        val kids = call(row, "getAttachedChildren") as? List<*>
        val group = !kids.isNullOrEmpty()
        val open = group && call(row, "isGroupExpanded") == true

        var bottom = (height - if (growing) 0 else under).toFloat()
        if (!growing && open && l.split) head(bg, kids!!)?.let { bottom = minOf(bottom, it.toFloat()) }
        val stack = !growing && group && !open && roomy && !locked(bg)
        if (stack) bottom -= 14f * d

        val pinned = call(row, "isPinned") == true
        // a heads-up sits on an app with no blur behind it: nearly solid
        val color = if (l.dark) (if (pinned) 0xF21C1F27.toInt() else if (l.frost) 0xE01C1F27.toInt() else 0x8014161E.toInt())
        else (if (pinned) 0xF5F2F4F8.toInt() else if (l.frost) 0xD9F2F4F8.toInt() else 0x73FFFFFF)

        r.set(x + d / 2f, 3f * d, x + width - d / 2f, bottom - 3f * d)
        if (r.height() <= 0f) return true
        if (!growing) shapes[bg] = listOf(r.left, r.top, r.right, r.bottom, minOf(24f * d, r.height() / 2f), if (stack) 1f else 0f, d)
        val save = c.save()
        if (!growing) c.clipRect(0f, cut.toFloat(), bg.width.toFloat(), (height - under).toFloat())
        val radius = minOf(24f * d, r.height() / 2f)
        if (stack) for (k in 2 downTo 1) {
            // only the slice that peeks out under the card in front
            val part = c.save()
            c.clipRect(0f, r.bottom + (k - 1) * 6f * d, bg.width.toFloat(), r.bottom + k * 6f * d)
            val inset = k * 14f * d
            fill.color = (color and 0x00FFFFFF) or ((Color.alpha(color) * (if (k == 1) 0.8f else 0.55f)).toInt() shl 24)
            c.drawRoundRect(r.left + inset, r.top, r.right - inset, r.bottom + k * 6f * d, radius, radius, fill)
            c.restoreToCount(part)
        }
        fill.color = color
        rim.color = if (l.dark) 0x2EFFFFFF else 0x73FFFFFF
        rim.strokeWidth = d
        c.drawRoundRect(r, radius, radius, fill)
        c.drawRoundRect(r, radius, radius, rim)
        c.restoreToCount(save)
        return true
    }

    /** Top of the first child card of an open group, in the background view's pixels. */
    private fun head(bg: View, kids: List<*>): Int? {
        val a = IntArray(2)
        bg.getLocationInWindow(a)
        val base = a[1]
        var best = Int.MAX_VALUE
        for (k in kids) if (k is View && k.visibility == View.VISIBLE) { k.getLocationInWindow(a); best = minOf(best, a[1] - base) }
        return if (best == Int.MAX_VALUE) null else maxOf(0, best)
    }

    private fun watch(bg: View) {
        if (watched.put(bg, true) != null) return
        var seen = ""
        val frame = ViewTreeObserver.OnPreDrawListener {
            try { seen = tidy(bg, seen) } catch (_: Throwable) {}
            true
        }
        bg.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnPreDrawListener(frame) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnPreDrawListener(frame) }
        })
        if (bg.isAttachedToWindow) bg.viewTreeObserver.addOnPreDrawListener(frame)
    }

    /** Before each frame: colours of the row's content, and a redraw when something the card depends on changed. */
    private fun tidy(bg: View, seen: String): String {
        val row = bg.parent as? View ?: return seen
        if (!row.isShown) return seen
        val l = look(bg)
        paint(row, l.on && l.dark, l.on, 0)
        flat(bg, row, l.on)
        clip(bg)
        val box = field(row, "mChildrenContainer")
        var head = 0
        var open = false
        if (box != null) {
            val kids = call(row, "getAttachedChildren") as? List<*>
            open = !kids.isNullOrEmpty() && call(row, "isGroupExpanded") == true
            if (open) head = head(bg, kids!!) ?: 0
            group(box, l.on, l.on && open && l.split)
        }
        val now = "${l.on} ${l.dark} ${l.frost} ${l.split} $open $head ${call(row, "isPinned")}"
        if (now != seen) bg.invalidate()
        return now
    }

    /**
     * v155: cut the whole background view to the card shape, so anything else painted in it (the square bottom corners)
     * cannot show outside the rounded card.
     */
    private fun clip(bg: View) {
        val now = shapes[bg]
        if (now == clipped[bg]) return
        if (now == null) {
            clipped.remove(bg)
            bg.clipToOutline = false
            bg.outlineProvider = ViewOutlineProvider.BACKGROUND
            return
        }
        clipped[bg] = now
        bg.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                val (left, top, right, bottom, radius) = now
                val d = now[6]
                val path = Path()
                path.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW)
                if (now[5] == 1f) for (k in 1..2) {
                    val part = Path()
                    val inset = k * 14f * d
                    part.addRoundRect(left + inset, top, right - inset, bottom + k * 6f * d, radius, radius, Path.Direction.CW)
                    path.op(part, Path.Op.UNION)
                }
                o.setPath(path)
            }
        }
        bg.clipToOutline = true
        bg.invalidateOutline()
    }

    /** v152: no shadow or blur fill behind a glass card (suspected cause of the square corners). Logged once per row. */
    private fun flat(bg: View, row: View, on: Boolean) {
        val want = if (on) 0 else Color.BLACK
        if (row.outlineSpotShadowColor != want) { row.outlineSpotShadowColor = want; row.outlineAmbientShadowColor = want }
        val blur = field(bg, "mBackgroundBlurDrawable")
        // v154: destroy the stock blur (its bottom corners stay square), create it again when the card is off
        if (on && blur != null) { if (setBlur(bg, false)) hidden[bg] = true }
        else if (!on && hidden.remove(bg) != null) setBlur(bg, true)
        if (!on) return
        if (logged.put(row, true) == null) {
            val out = StringBuilder("row ${row.width}x${row.height} z=${row.z} blur=${blur != null}")
            dump(row, out, 0)
            Log.d("ThunderNotif", out.toString())
            // v155: who else paints behind the card
            val stock = field(bg, "mBackground") as? Drawable
            Log.d("ThunderNotif", "bg ${bg.javaClass.name} ${bg.width}x${bg.height} stock=${stock?.javaClass?.name} ${stock?.bounds} " +
                "blurNow=${field(bg, "mBackgroundBlurDrawable")?.javaClass?.name} fg=${row.foreground?.javaClass?.name} " +
                "kids=" + (row as? ViewGroup)?.let { g -> (0 until g.childCount).joinToString { i -> g.getChildAt(i).let { "${it.javaClass.simpleName} ${it.width}x${it.height} v=${it.visibility}" } } })
        }
    }

    private fun setBlur(bg: View, value: Boolean) = try {
        bg.javaClass.getMethod("setBlurBackgroundEnabled", Boolean::class.javaPrimitiveType).invoke(bg, value)
        bg.invalidate()
        true
    } catch (t: Throwable) { Log.w("ThunderNotif", "blur switch failed", t); false }

    private fun dump(v: View, out: StringBuilder, depth: Int) {
        v.background?.let { out.append(" | ${v.javaClass.simpleName} ${v.width}x${v.height} ${it.javaClass.simpleName}") }
        if (v is ViewGroup && depth < 4) for (i in 0 until v.childCount) dump(v.getChildAt(i), out, depth + 1)
    }

    /** The coloured strip behind an open group's header, and the hairlines between separate cards. */
    private fun group(box: Any, on: Boolean, apart: Boolean) {
        val header = field(box, "mGroupHeader") as? View
        if (header != null) {
            val now = field(header, "mBackground") as? Drawable
            if (on && now != null) { headers[header] = now; setHeader(header, now, null) }
            else if (!on) headers.remove(header)?.let { setHeader(header, it, it) }
        }
        for (line in (field(box, "mDividers") as? List<*>).orEmpty()) if (line is View) {
            val want = if (apart) 0f else 1f
            if (line.transitionAlpha != want) line.transitionAlpha = want
        }
    }

    private fun setHeader(header: View, old: Drawable, value: Drawable?) {
        try { header.javaClass.getMethod("setHeaderBackgroundDrawable", Drawable::class.java).invoke(header, value) } catch (_: Throwable) {}
    }

    /** White text on dark cards, and glass arrow pills. */
    private fun paint(v: View, white: Boolean, on: Boolean, depth: Int) {
        if (v.javaClass.name.endsWith("NotificationExpandButton")) { arrow(v, on, 0); return }
        if (v is TextView) {
            if (white) {
                val color = v.currentTextColor
                if (Color.luminance(color) < 0.45f) {
                    if (!inks.containsKey(v)) inks[v] = v.textColors
                    v.setTextColor(if (Color.luminance(color) < 0.05f) 0xF2FFFFFF.toInt() else 0xBFFFFFFF.toInt())
                }
            } else inks.remove(v)?.let { v.setTextColor(it) }
        } else if (v is ViewGroup && depth < 14) for (i in 0 until v.childCount) paint(v.getChildAt(i), white, on, depth + 1)
    }

    private fun arrow(v: View, on: Boolean, depth: Int) {
        val white = ColorStateList.valueOf(-1)
        if (depth > 0 && v.background != null) {
            val glass = ColorStateList.valueOf(0x30FFFFFF)
            if (on) {
                if (v.backgroundTintList?.defaultColor != glass.defaultColor) {
                    if (!pills.containsKey(v)) pills[v] = arrayOf(v.backgroundTintList)
                    v.backgroundTintList = glass
                }
            } else pills.remove(v)?.let { v.backgroundTintList = it[0] }
        }
        if (v is ImageView) {
            if (on) {
                if (v.imageTintList?.defaultColor != -1) {
                    if (!icons.containsKey(v)) icons[v] = arrayOf(v.imageTintList)
                    v.imageTintList = white
                }
            } else icons.remove(v)?.let { v.imageTintList = it[0] }
        } else if (v is TextView) {
            if (on) {
                if (v.currentTextColor != -1) { if (!inks.containsKey(v)) inks[v] = v.textColors; v.setTextColor(-1) }
            } else inks.remove(v)?.let { v.setTextColor(it) }
        } else if (v is ViewGroup && depth < 4) for (i in 0 until v.childCount) arrow(v.getChildAt(i), on, depth + 1)
    }

    private fun int(o: Any, name: String, def: Int = 0) = field(o, name) as? Int ?: def

    private fun call(o: Any, name: String): Any? = try { o.javaClass.getMethod(name).invoke(o) } catch (_: Throwable) { null }

    private fun field(o: Any, name: String): Any? {
        var cls: Class<*>? = o.javaClass
        while (cls != null) {
            try { return cls.getDeclaredField(name).apply { isAccessible = true }.get(o) } catch (_: NoSuchFieldException) { cls = cls.superclass } catch (_: Throwable) { return null }
        }
        return null
    }
}
