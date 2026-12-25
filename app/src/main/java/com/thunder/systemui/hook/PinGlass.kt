package com.thunder.systemui.hook

import android.content.res.ColorStateList
import android.graphics.*
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import java.util.WeakHashMap

/** Glass look and layout for the stock PIN screen. PIN check, face unlock and the Emergency action stay stock. `thunder_pin_glass`, default 0. */
internal object PinGlass {
    const val KEY = "thunder_pin_glass"
    private val hooked = WeakHashMap<View, Boolean>()
    private val stock = WeakHashMap<View, Drawable?>()
    private val ours = WeakHashMap<View, Drawable>()
    private val unhinted = WeakHashMap<View, Boolean>()
    private val arrows = WeakHashMap<View, Drawable?>()
    private val ticks = WeakHashMap<View, Drawable>()
    private val tints = WeakHashMap<View, ColorStateList?>()
    private val texts = WeakHashMap<View, ColorStateList>()
    private val moved = WeakHashMap<View, Boolean>()
    private val icons = WeakHashMap<ImageView, ColorStateList?>()
    private val dots = WeakHashMap<View, Int>()
    private val themed = WeakHashMap<View, Boolean>()

    /** Dark theme: smoked glass, white content. Light theme: frosted white glass, ink content. */
    private fun ink(night: Boolean) = if (night) Color.WHITE else 0xFF15171A.toInt()

    /** Hooked from KeyguardPINView.onFinishInflate. */
    fun install(pin: View) {
        if (hooked.put(pin, true) != null) return
        // Pre-draw, not global layout: whatever SystemUI changes is corrected before the frame is shown.
        val ids = HashMap<String, Int>()
        fun find(name: String): View? {
            val id = ids.getOrPut(name) { pin.resources.getIdentifier(name, "id", pin.context.packageName) }
            return if (id != 0) pin.findViewById(id) else null
        }
        val draw = ViewTreeObserver.OnPreDrawListener {
            var pass = true
            try {
                val on = Settings.System.getInt(pin.context.contentResolver, KEY, 0) != 0
                val entry = find("pinEntry")
                val night = pin.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                // theme switched: build the glass again (the stock backgrounds stay saved)
                if (themed.put(pin, night) == !night) ours.keys.toList().forEach { ours.remove(it) }
                walk(pin, on, night, entry, find("emergency_call_button"))
                if (entry != null && placeholders(entry, on)) pass = false
                (find("key_enter") as? ImageView)?.let { tick(it, on, night) }
                if (entry != null) entryInk(entry, on, night)
                (find("bouncer_message_area") as? TextView)?.let { title(it, on, night) }
                if (pin is ViewGroup) arrange(pin, on, entry, find("key1"), find("bouncer_message_area"))
            } catch (t: Throwable) { Log.w("ThunderPin", "sync", t) }
            pass
        }
        pin.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnPreDrawListener(draw) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnPreDrawListener(draw) }
        })
        if (pin.isAttachedToWindow) pin.viewTreeObserver.addOnPreDrawListener(draw)
    }

    /** The hollow placeholder dots come from the "hinting" shape view: use the plain one, so dots show only for typed digits. True = changed. */
    private fun placeholders(v: View, on: Boolean): Boolean {
        val hinting = field(v, "mIsPinHinting") as? Boolean ?: return false
        if ((field(v, "mText") as? String).orEmpty().isNotEmpty()) return false
        if (on && hinting) unhinted[v] = true
        val want = if (on && hinting) false else if (!on && unhinted.remove(v) != null) true else return false
        v.javaClass.getMethod("setIsPinHinting", Boolean::class.javaPrimitiveType).invoke(v, want)
        return true
    }

    /**
     * Portrait: the input box sits just above the keypad and the title just above the box.
     * offsetTopAndBottom moves the layout position, so it does not fight SystemUI's translationY animations.
     */
    private fun arrange(pin: ViewGroup, on: Boolean, entry: View?, first: View?, title: View?) {
        val portrait = pin.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (!on || !portrait) {
            if (moved.isNotEmpty()) {
                moved.keys.toList().forEach { it.requestLayout() }
                moved.clear()
            }
            return
        }
        if (entry == null || first == null || entry.height == 0 || first.height == 0) return
        val d = pin.resources.displayMetrics.density
        val half = minOf(entry.height.toFloat(), 58 * d) / 2f
        val box = place(pin, entry)
        val down = (place(pin, first).top - 44 * d - (box.exactCenterY() + half)).toInt()
        // only ever downwards: on a short screen the stock position stays
        if (down > 0 || (down < 0 && moved.containsKey(entry))) shift(pin, entry, down)
        if (title == null || title.height == 0) return
        val boxTop = place(pin, entry).exactCenterY() - half
        val delta = (boxTop - 28 * d).toInt() - place(pin, title).bottom
        if (delta != 0) shift(pin, title, delta)
    }

    private fun place(root: ViewGroup, v: View) = Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) }

    private fun shift(root: ViewGroup, v: View, dy: Int) {
        var parent = v.parent
        while (parent is ViewGroup) {
            if (parent.clipChildren) parent.clipChildren = false
            if (parent.clipToPadding) parent.clipToPadding = false
            if (parent === root) break
            parent = parent.parent
        }
        moved[v] = true
        v.offsetTopAndBottom(dy)
    }

    private fun field(o: Any, name: String): Any? {
        var cls: Class<*>? = o.javaClass
        while (cls != null) {
            try { return cls.getDeclaredField(name).apply { isAccessible = true }.get(o) } catch (_: NoSuchFieldException) { cls = cls.superclass }
        }
        return null
    }

    /** A tick on the enter key instead of the stock arrow. */
    private fun tick(v: ImageView, on: Boolean, night: Boolean) {
        if (on) {
            val mine = ticks.getOrPut(v) { Tick(v.resources.displayMetrics.density) }
            (mine as Tick).color(ink(night))
            if (v.drawable !== mine) {
                if (!arrows.containsKey(v)) arrows[v] = v.drawable
                v.setImageDrawable(mine)
            }
        } else if (arrows.containsKey(v)) {
            v.setImageDrawable(arrows.remove(v))
            ticks.remove(v)
        }
    }

    private class Tick(private val d: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.6f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
        }
        private val path = Path()
        fun color(c: Int) { if (p.color != c) { p.color = c; invalidateSelf() } }
        override fun getIntrinsicWidth() = (28 * d).toInt()
        override fun getIntrinsicHeight() = (28 * d).toInt()
        override fun draw(c: Canvas) {
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            path.reset(); path.moveTo(x - 10 * d, y); path.lineTo(x - 3 * d, y + 7 * d); path.lineTo(x + 11 * d, y - 7 * d)
            c.drawPath(path, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { p.colorFilter = filter }
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun walk(v: View, on: Boolean, night: Boolean, entry: View?, emergency: View?) {
        val name = v.javaClass.simpleName
        val key = name == "NumPadKey" || name == "NumPadButton"
        val pill = name == "EmergencyButton" || v === emergency
        if (key || pill || v === entry) {
            if (on) {
                val mine = ours.getOrPut(v) {
                    val d = v.resources.displayMetrics.density
                    when {
                        key -> keyGlass(v, night)
                        pill -> pillGlass(d, night)
                        else -> Glass(d, Shape.BOX, night)
                    }
                }
                if (v.background !== mine) {
                    if (!stock.containsKey(v)) stock[v] = v.background
                    setBack(v, mine)
                }
                if (pill) {
                    // the theme's tint would paint the glass solid grey again
                    if (v.backgroundTintList != null) {
                        if (!tints.containsKey(v)) tints[v] = v.backgroundTintList
                        v.backgroundTintList = null
                    }
                }
                if (key || pill) content(v, ink(night))
            } else if (stock.containsKey(v)) {
                setBack(v, stock.remove(v))
                ours.remove(v)
                if (tints.containsKey(v)) v.backgroundTintList = tints.remove(v)
                uncontent(v)
            }
        } else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), on, night, entry, emergency)
    }

    /** Digits, letters and icons inside a view, in the theme's colour. */
    private fun content(v: View, color: Int) {
        if (v is TextView && v.currentTextColor != color) {
            if (!texts.containsKey(v)) texts[v] = v.textColors
            v.setTextColor(color)
        }
        if (v is ImageView && v.imageTintList?.defaultColor != color) {
            if (!icons.containsKey(v)) icons[v] = v.imageTintList
            v.imageTintList = ColorStateList.valueOf(color)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) content(v.getChildAt(i), color)
    }

    private fun uncontent(v: View) {
        if (v is TextView) texts.remove(v)?.let { v.setTextColor(it) }
        if (v is ImageView && icons.containsKey(v)) v.imageTintList = icons.remove(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) uncontent(v.getChildAt(i))
    }

    /** Typed dots: shape images, or the paint of the plain dot drawing. */
    private fun entryInk(v: View, on: Boolean, night: Boolean) {
        val paint = field(v, "mDrawPaint") as? Paint
        if (on) {
            content(v, ink(night))
            if (paint != null && paint.color != ink(night)) {
                if (!dots.containsKey(v)) dots[v] = paint.color
                paint.color = ink(night)
                v.invalidate()
            }
        } else {
            uncontent(v)
            dots.remove(v)?.let { paint?.color = it; v.invalidate() }
        }
    }

    /** The title has no box behind it: white with a soft shadow in dark, ink on a frosted tag in light. */
    private fun title(v: TextView, on: Boolean, night: Boolean) {
        if (!on) {
            if (stock.containsKey(v)) {
                setBack(v, stock.remove(v))
                ours.remove(v)
                v.setShadowLayer(0f, 0f, 0f, 0)
                uncontent(v)
            }
            return
        }
        val d = v.resources.displayMetrics.density
        val mine = ours.getOrPut(v) { if (night) Empty() else Tag(v, d) }
        if (v.background !== mine) {
            if (!stock.containsKey(v)) stock[v] = v.background
            setBack(v, mine)
            if (night) v.setShadowLayer(6 * d, 0f, d, 0x99000000.toInt()) else v.setShadowLayer(0f, 0f, 0f, 0)
        }
        content(v, ink(night))
    }

    private class Empty : Drawable() {
        override fun draw(c: Canvas) {}
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSPARENT
    }

    /** A rounded tag as wide as the text, not as wide as the view. */
    private class Tag(private val v: TextView, private val d: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xC0FFFFFF.toInt() }
        private val r = RectF()
        override fun draw(c: Canvas) {
            val text = v.layout ?: return
            var wide = 0f
            for (i in 0 until text.lineCount) wide = maxOf(wide, text.getLineWidth(i))
            if (wide <= 0f) return
            val half = minOf(wide / 2f + 16 * d, bounds.width() / 2f)
            val tall = text.height / 2f + 6 * d
            r.set(bounds.exactCenterX() - half, bounds.exactCenterY() - tall, bounds.exactCenterX() + half, bounds.exactCenterY() + tall)
            c.drawRoundRect(r, 18 * d, 18 * d, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = 0xC0 * alpha / 255 }
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** setBackground may take the drawable's padding: keep the view's own. */
    private fun setBack(v: View, d: Drawable?) {
        val l = v.paddingLeft; val t = v.paddingTop; val r = v.paddingRight; val b = v.paddingBottom
        v.background = d
        v.setPadding(l, t, r, b)
    }

    private fun pillGlass(d: Float, night: Boolean): Drawable {
        val mask = GradientDrawable().apply { cornerRadius = 100 * d; setColor(Color.WHITE) }
        return RippleDrawable(ripple(night), Glass(d, Shape.PILL, night), mask)
    }

    private fun ripple(night: Boolean) = ColorStateList.valueOf(if (night) 0x55FFFFFF else 0x33000000)

    private fun keyGlass(v: View, night: Boolean): Drawable {
        val glass = Glass(v.resources.displayMetrics.density, Shape.KEY, night)
        val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        return RippleDrawable(ripple(night), glass, mask)
    }

    private enum class Shape { KEY, BOX, PILL }

    private class Glass(private val d: Float, private val shape: Shape, night: Boolean) : Drawable() {
        // enough body under the content to read it on any wallpaper
        private val body = if (night) 0x52000000 else 0xB8FFFFFF.toInt()
        private val edge = if (night) 0x40FFFFFF else 0x26000000
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun draw(c: Canvas) {
            val b = bounds
            val w = when (shape) {
                Shape.KEY -> minOf(b.width(), b.height()).toFloat()
                Shape.BOX -> minOf(b.width().toFloat(), 320 * d)
                Shape.PILL -> b.width().toFloat()
            }
            val h = when (shape) {
                Shape.KEY -> w
                Shape.BOX -> minOf(b.height().toFloat(), 58 * d)
                Shape.PILL -> minOf(b.height().toFloat(), 48 * d)
            }
            r.set(b.exactCenterX() - w / 2f, b.exactCenterY() - h / 2f, b.exactCenterX() + w / 2f, b.exactCenterY() + h / 2f)
            r.inset(d, d)
            val round = if (shape == Shape.BOX) 14 * d else r.height() / 2f
            p.style = Paint.Style.FILL
            p.color = body
            p.alpha = Color.alpha(body) * fade / 255
            c.drawRoundRect(r, round, round, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = d
            p.color = edge
            p.alpha = Color.alpha(edge) * fade / 255
            c.drawRoundRect(r, round, round, p)
        }

        private var fade = 255
        override fun setAlpha(alpha: Int) { if (alpha != fade) { fade = alpha; invalidateSelf() } }
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
