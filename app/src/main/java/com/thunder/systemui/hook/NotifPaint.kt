package com.thunder.systemui.hook

import android.app.KeyguardManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.Shader
import android.graphics.PixelFormat
import android.graphics.LinearGradient
import android.graphics.ColorFilter
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import java.util.WeakHashMap

/**
 * v159: ColorOS 17 style glass card, light or dark with the system theme ("Frosted" switch = milky blurred glass). The card is a drawable on the notification ROW, and the stock background view
 * is hidden as a whole (transitionAlpha 0), so nothing that view paints can show. `thunder_skin_notif` = 0 = stock.
 */
internal object NotifPaint {
    private class Look(val on: Boolean, val frost: Boolean, val split: Boolean)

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
    private val cards = WeakHashMap<View, Card>()
    private val buttons = WeakHashMap<View, Array<Any?>>()
    /** True once the group height hook ran: only then is there room for the stack cards. */
    private var roomy = false

    private fun flag(v: View, key: String, def: Int) =
        try { Settings.System.getInt(v.context.contentResolver, key, def) != 0 } catch (_: Throwable) { def != 0 }

    private fun night(v: View) =
        (v.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun look(v: View) = Look(
        flag(v, ThunderSkin.KEY, 1) && flag(v, ShadeNotifs.KEY, 1),
        flag(v, "thunder_notif_frost", 0), flag(v, "thunder_notif_split", 1))

    /** Extra height of a collapsed group, where the two cards behind it show. */
    fun stackExtra(container: View): Int {
        roomy = true
        val l = look(container)
        return if (l.on && !locked(container)) (16f * container.resources.displayMetrics.density).toInt() else 0
    }

    /** v152: no stack cards on the lock screen: space is tight there and the extra height squeezed the next row. */
    private fun locked(v: View) = try {
        v.context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (_: Throwable) { false }

    /** Hook in the stock background view. true = stock must not draw; the card itself is painted by [Card] on the row. */
    fun draw(bg: View, @Suppress("UNUSED_PARAMETER") c: Canvas): Boolean {
        val row = bg.parent as? View ?: return false
        val name = row.javaClass.name
        if (!name.endsWith("ExpandableNotificationRow") && !name.endsWith("NotificationShelf")) return false
        watch(bg)
        if (!look(bg).on) return false
        bg.post { try { attach(bg, row, true) } catch (t: Throwable) { Log.w("ThunderNotif", "attach failed", t) } }
        return true
    }

    private fun attach(bg: View, row: View, on: Boolean) {
        if (on) {
            val card = cards.getOrPut(row) { Card(row, bg) }
            if (row.background !== card) row.background = card
            if (bg.transitionAlpha != 0f) bg.transitionAlpha = 0f
        } else cards.remove(row)?.let {
            if (row.background === it) row.background = null
            bg.transitionAlpha = 1f
            bg.invalidate()
        }
    }

    /** Stock wants its blur behind a row: the answer is no while the Thunder card is on. */
    fun blur(bg: View, wanted: Boolean): Boolean {
        if (!wanted || !look(bg).on) return wanted
        hidden[bg] = true // give it back when the card is turned off
        return false
    }

    private class Card(private val row: View, private val bg: View) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val r = RectF()
        private val away = Path()

        override fun draw(c: Canvas) {
            val saved = c.saveCount
            try { paintCard(c) } catch (t: Throwable) { c.restoreToCount(saved); Log.w("ThunderNotif", "card failed", t) }
        }

        private fun paintCard(c: Canvas) {
            val l = look(row)
            if (!l.on) return
            val growing = field(bg, "mExpandAnimationRunning") == true
            val d = row.resources.displayMetrics.density
            val cut = if (growing) 0 else maxOf(int(bg, "mClipTopAmount"), int(bg, "mTopOverlap"))
            val under = if (growing) 0 else maxOf(int(bg, "mClipBottomAmount"), int(bg, "mBottomOverlap"))
            val actual = int(bg, "mActualHeight", -1)
            val height = if (growing) int(bg, "mExpandAnimationHeight", row.height) else if (actual > -1) actual else row.height
            val width = if (growing) int(bg, "mExpandAnimationWidth", row.width) else row.width
            if (cut + under >= height) return

            if (!growing && call(row, "isChildInGroup") == true) {
                val parent = field(row, "mNotificationParent")
                if (!l.split || parent == null || call(parent, "isGroupExpanded") != true) return
            }
            val kids = call(row, "getAttachedChildren") as? List<*>
            val group = !kids.isNullOrEmpty()
            val open = group && call(row, "isGroupExpanded") == true

            var bottom = (height - under).toFloat()
            if (!growing && open && l.split) head(row, kids!!)?.let { bottom = minOf(bottom, it.toFloat()) }
            val stack = !growing && group && !open && roomy && !locked(row)
            if (stack) bottom -= 16f * d

            // swipe moves the stock background view: the card goes with it
            val x = (row.width - width) / 2f + bg.translationX
            r.set(x + d / 2f, 3f * d, x + width - d / 2f, bottom - 3f * d)
            if (r.height() <= 0f) return
            val night = night(row)
            val pinned = call(row, "isPinned") == true
            // a heads-up sits on a bright app: nearly solid. Frosted = blur + milky tint, still see-through; default = clear glass
            val color = if (pinned) (if (night) 0xF5232428.toInt() else 0xF5E4E6EC.toInt())
                else if (l.frost) (if (night) 0x5C8A8C94 else 0xBFDADDE4.toInt())
                else (if (night) 0x2EFFFFFF else 0xB3D4D7DF.toInt())
            val clear = !pinned && !l.frost
            val radius = minOf(22f * d, r.height() / 2f)

            c.save()
            c.clipRect(r.left - d, cut.toFloat(), r.right + d, (height - under).toFloat())
            // v164: in a deck the card in front covers part of this one: that part is left out, along the front card's round corners
            val deck = ShadeNotifs.deck[row]
            if (deck != null) {
                val corner = 22f * d
                if (deck[0] > 0) { away.rewind(); away.addRoundRect(r.left - d, -height.toFloat(), r.right + d, deck[0] + 3f * d, corner, corner, Path.Direction.CW); c.clipOutPath(away) }
                if (deck[1] > 0) { away.rewind(); away.addRoundRect(r.left - d, height - deck[1] - 3f * d, r.right + d, 2f * height, corner, corner, Path.Direction.CW); c.clipOutPath(away) }
            }
            // a collapsed group: two whole cards behind, each narrower and 8 dp lower, only their lower edge shows
            if (stack) for (k in 2 downTo 1) {
                c.save()
                c.clipRect(r.left, r.bottom + (k - 1) * 8f * d, r.right, r.bottom + k * 8f * d)
                val inset = k * 12f * d
                fill.color = (color and 0x00FFFFFF) or ((Color.alpha(color) * (if (k == 1) 0.8f else 0.55f)).toInt() shl 24)
                c.drawRoundRect(r.left + inset, r.top, r.right - inset, r.bottom + k * 8f * d, radius, radius, fill)
                rim.strokeWidth = d
                rim.shader = null
                rim.color = if (night) 0x33FFFFFF else 0x66FFFFFF
                c.drawRoundRect(r.left + inset, r.top, r.right - inset, r.bottom + k * 8f * d, radius, radius, rim)
                c.restore()
            }
            fill.color = color
            if (clear) { ShadeGlass.host = row; ShadeGlass.light = !night; ShadeGlass.under(c, r, radius, d); ShadeGlass.light = false }
            if (!pinned && l.frost) {
                ShadeGlass.host = row
                // the blurred picture first, pulled down a little on dark so white text stays readable over bright screens
                if (ShadeGlass.frost(c, r, radius)) {
                    if (night) { fill.color = 0x40000000; c.drawRoundRect(r, radius, radius, fill) }
                } else if (night) { fill.color = 0x66282A30; c.drawRoundRect(r, radius, radius, fill) }
                fill.color = color
            }
            c.drawRoundRect(r, radius, radius, fill)
            // a card lying deeper is a little more solid, so the layers can be told apart
            if (deck != null && deck[2] > 0) {
                val a = 0x50 * deck[2] / 1000
                fill.color = (a shl 24) or (if (night) 0x2A2B30 else 0xD4D7DF)
                c.drawRoundRect(r, radius, radius, fill)
            }
            rim.strokeWidth = d
            rim.color = -1
            // the same edge light as the panel's plates: from the top left to the bottom right
            rim.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
                if (night) 0x66FFFFFF else 0x99FFFFFF.toInt(), if (night) 0x0DFFFFFF else 0x26FFFFFF, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, radius, radius, rim)
            if (!pinned) ThunderSkin.shine(c, r, radius, d)
            c.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Action buttons (Like, Reply, Mute) as glass pills. */
    private fun pills(v: View, on: Boolean, depth: Int) {
        if (v is Button && v.javaClass.name.contains("Button") && !v.javaClass.name.endsWith("ExpandButton")) {
            val d = v.resources.displayMetrics.density
            val ink = if (night(v)) -1 else 0xFF171B24.toInt()
            if (on && (!buttons.containsKey(v) || v.currentTextColor != ink)) {
                if (!buttons.containsKey(v)) buttons[v] = arrayOf(v.background, v.textColors)
                val pill = GradientDrawable().apply { cornerRadius = 100f * d; setColor(if (night(v)) 0x24FFFFFF else 0x14000000) }
                // v162: the pill ends inside the card (stock cuts the row at its height), the text moves up with it
                v.background = InsetDrawable(pill, (3 * d).toInt(), (4 * d).toInt(), (3 * d).toInt(), (13 * d).toInt())
                v.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (8 * d).toInt())
                v.setTextColor(ink)
            } else if (!on) buttons.remove(v)?.let { v.background = it[0] as? Drawable; (it[1] as? ColorStateList)?.let(v::setTextColor) }
        } else if (v is ViewGroup && depth < 14) for (i in 0 until v.childCount) pills(v.getChildAt(i), on, depth + 1)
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
        attach(bg, row, l.on)
        pills(row, l.on, 0)
        paint(row, l.on && night(bg), l.on, 0)
        flat(bg, row, l.on)
        val box = field(row, "mChildrenContainer")
        var head = 0
        var open = false
        if (box != null) {
            val kids = call(row, "getAttachedChildren") as? List<*>
            open = !kids.isNullOrEmpty() && call(row, "isGroupExpanded") == true
            if (open) head = head(bg, kids!!) ?: 0
            group(box, l.on, l.on && open && l.split)
        }
        val now = "${night(bg)} ${ShadeGlass.stamp} ${ShadeGlass.ready} ${l.on} ${l.frost} ${l.split} $open $head ${call(row, "isPinned")} ${bg.translationX} " +
            "${int(bg, "mActualHeight")} ${int(bg, "mClipTopAmount")} ${int(bg, "mClipBottomAmount")} ${field(bg, "mExpandAnimationRunning")}"
        if (now != seen) row.invalidate()
        return now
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
        if (v.background != null || v.width >= 900) out.append(" | ${v.javaClass.simpleName} ${v.width}x${v.height} v=${v.visibility} a=${v.alpha} ${v.background?.javaClass?.simpleName}")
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
        val ink = if (night(v)) -1 else 0xFF171B24.toInt()
        val white = ColorStateList.valueOf(ink)
        if (depth > 0 && v.background != null) {
            val glass = ColorStateList.valueOf(if (night(v)) 0x30FFFFFF else 0x14000000)
            if (on) {
                if (v.backgroundTintList?.defaultColor != glass.defaultColor) {
                    if (!pills.containsKey(v)) pills[v] = arrayOf(v.backgroundTintList)
                    v.backgroundTintList = glass
                }
            } else pills.remove(v)?.let { v.backgroundTintList = it[0] }
        }
        if (v is ImageView) {
            if (on) {
                if (v.imageTintList?.defaultColor != ink) {
                    if (!icons.containsKey(v)) icons[v] = arrayOf(v.imageTintList)
                    v.imageTintList = white
                }
            } else icons.remove(v)?.let { v.imageTintList = it[0] }
        } else if (v is TextView) {
            if (on) {
                if (v.currentTextColor != ink) { if (!inks.containsKey(v)) inks[v] = v.textColors; v.setTextColor(ink) }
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
