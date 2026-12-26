package com.thunder.systemui.hook

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.*
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import java.util.WeakHashMap

/** Glass look and layout for the stock PIN, password and pattern screens. PIN check, face unlock and the Emergency action stay stock. `thunder_pin_glass`, default 0. */
internal object PinGlass {
    const val KEY = "thunder_pin_glass"
    private val hooked = WeakHashMap<View, Boolean>()
    private val stock = WeakHashMap<View, Drawable?>()
    private val ours = WeakHashMap<View, Drawable>()
    private val arrows = WeakHashMap<View, Drawable?>()
    private val ticks = WeakHashMap<View, Drawable>()
    private val tints = WeakHashMap<View, ColorStateList?>()
    private val texts = WeakHashMap<View, ColorStateList>()
    private val moved = WeakHashMap<View, Boolean>()
    private val placed = WeakHashMap<View, IntArray>() // password field: stock gravity, top and bottom padding
    private val icons = WeakHashMap<ImageView, ColorStateList?>()
    private val paints = WeakHashMap<View, Int>()
    private val veiled = WeakHashMap<View, Boolean>()
    private val titles = WeakHashMap<View, Title>()
    private val messages = WeakHashMap<View, List<java.lang.ref.WeakReference<TextView>>>()
    private val themed = WeakHashMap<View, Boolean>()

    /** Dark theme: smoked glass, white content. Light theme: thin frost, ink content. */
    private fun ink(night: Boolean) = if (night) Color.WHITE else 0xFF15171A.toInt()

    /** Hooked from KeyguardInputView.onFinishInflate (all bouncer views) and KeyguardPINView.onFinishInflate. */
    fun install(pin: View) {
        val screen = pin.javaClass.simpleName
        val password = screen == "KeyguardPasswordView"
        val pattern = screen == "KeyguardPatternView"
        // SIM screens stay stock
        if (!password && !pattern && screen != "KeyguardPINView") return
        if (hooked.put(pin, true) != null) return
        // Pre-draw, not global layout: whatever SystemUI changes is corrected before the frame is shown.
        val ids = HashMap<String, Int>()
        fun find(name: String): View? {
            val id = ids.getOrPut(name) { pin.resources.getIdentifier(name, "id", pin.context.packageName) }
            return if (id != 0) pin.findViewById(id) else null
        }
        val motion = PinMotion(pin)
        val draw = ViewTreeObserver.OnPreDrawListener {
            try {
                val on = Settings.System.getInt(pin.context.contentResolver, KEY, 0) != 0
                val entry = find(if (password) "passwordEntry" else if (pattern) "lockPatternView" else "pinEntry")
                val night = pin.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                // theme switched: build the glass again (the stock backgrounds stay saved)
                if (themed.put(pin, night) == !night) ours.keys.toList().forEach { ours.remove(it) }
                walk(pin, on, night, entry, find("emergency_call_button"))
                (find("key_enter") as? ImageView)?.let { tick(it, on, night) }
                // the password field draws its own dots and letters: only their colour changes
                if (entry != null) {
                    if (pattern) patternInk(entry, on, night)
                    else if (!password) ownDots(entry, on, night)
                    else if (on) content(entry, ink(night))
                    if (password && entry is TextView) middle(entry, on)
                }
                if (pin is ViewGroup) {
                    if (!password && !pattern) arrange(pin, on, entry, find("key1"))
                    val title = ownTitle(pin, on, night, entry, password, pattern)
                    motion.frame(on, entry, find("emergency_call_button"), title, pattern, if (pattern) ours[entry] as? Board else null)
                }
            } catch (t: Throwable) { Log.w("ThunderPin", "sync", t) }
            true
        }
        pin.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnPreDrawListener(draw) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnPreDrawListener(draw); motion.finish() }
        })
        if (pin.isAttachedToWindow) pin.viewTreeObserver.addOnPreDrawListener(draw)
    }

    /**
     * Portrait: the input box sits just above the keypad.
     * offsetTopAndBottom moves the layout position, so it does not fight SystemUI's translationY animations.
     */
    private fun arrange(pin: ViewGroup, on: Boolean, entry: View?, first: View?) {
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
                        v.javaClass.simpleName == "LockPatternView" -> Board(v, night)
                        else -> Glass(d, Shape.BOX, night)
                    }
                }
                if (v.background !== mine) {
                    if (!stock.containsKey(v)) stock[v] = v.background
                    setBack(v, mine)
                }
                if (pill || v === entry) {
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

    private val patternStock = WeakHashMap<View, IntArray>()

    /** LockPatternView draws the dots and the path itself: only give it the theme's colour. */
    private fun patternInk(v: View, on: Boolean, night: Boolean) {
        val names = arrayOf("mRegularColor", "mErrorColor", "mSuccessColor", "mDotColor", "mDotActivatedColor")
        val now = names.map { field(v, it) as? Int ?: return }.toIntArray()
        val want = if (on) {
            val before = patternStock.getOrPut(v) { now.copyOf() }
            // wrong-pattern and success colours stay stock
            intArrayOf(ink(night), before[1], before[2], ink(night), ink(night))
        } else patternStock.remove(v) ?: return
        if (want.contentEquals(now)) return
        val int = Int::class.javaPrimitiveType
        v.javaClass.getMethod("setColors", int, int, int).invoke(v, want[0], want[1], want[2])
        v.javaClass.getMethod("setDotColors", int, int).invoke(v, want[3], want[4])
        v.invalidate()
    }

    /** A frosted card with one glass circle under each of the nine dots (same grid maths as LockPatternView). */
    class Board(private val v: View, night: Boolean) : Drawable() {
        private val d = v.resources.displayMetrics.density
        private val body = if (night) 0x38000000 else 0x40FFFFFF
        private val cell = if (night) 0x26FFFFFF else 0x52FFFFFF
        private val edge = if (night) 0x33FFFFFF else 0x73FFFFFF
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val spring = OvershootInterpolator(2f)

        /** 0 to 1: the circles grow in one after another, corner to corner. */
        var enter = 1f
            set(value) { if (field != value) { field = value; invalidateSelf() } }

        override fun draw(c: Canvas) {
            r.set(bounds)
            r.inset(d, d)
            paint(c, body) { c.drawRoundRect(r, 28 * d, 28 * d, p) }
            val w = (bounds.width() - v.paddingLeft - v.paddingRight) / 3f
            val h = (bounds.height() - v.paddingTop - v.paddingBottom) / 3f
            val radius = minOf(w, h) * 0.34f
            for (row in 0..2) for (col in 0..2) {
                val local = ((enter - (row + col) * 0.1f) / 0.6f).coerceIn(0f, 1f)
                if (local <= 0f) continue
                val x = v.paddingLeft + col * w + w / 2f
                val y = v.paddingTop + row * h + h / 2f
                val size = radius * spring.getInterpolation(local)
                paint(c, cell) { c.drawCircle(x, y, size, p) }
            }
        }

        /** Fill, then the bright rim. */
        private inline fun paint(c: Canvas, fill: Int, shape: () -> Unit) {
            p.style = Paint.Style.FILL; p.color = fill; shape()
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = edge; shape()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Stock dots and rings are hidden whatever view draws them; the box draws one dot per typed digit. */
    private fun ownDots(entry: View, on: Boolean, night: Boolean) {
        val paint = field(entry, "mDrawPaint") as? Paint
        if (entry is ViewGroup) for (i in 0 until entry.childCount) veil(entry.getChildAt(i), on)
        if (on) {
            if (paint != null && paint.alpha != 0) {
                paints[entry] = paint.color
                paint.alpha = 0
                entry.invalidate()
            }
            (ours[entry] as? Glass)?.dots((field(entry, "mText") as? CharSequence)?.length ?: 0, ink(night))
        } else paints.remove(entry)?.let { paint?.color = it; entry.invalidate() }
    }

    /** transitionAlpha is separate from alpha, so stock animations cannot bring the view back. */
    private fun veil(v: View, on: Boolean) {
        if (on) {
            veiled[v] = true
            if (v.transitionAlpha != 0f) v.transitionAlpha = 0f
        } else if (veiled.remove(v) != null) v.transitionAlpha = 1f
    }

    /** The bouncer's message can live outside KeyguardPINView, so look a few parents up. */
    private fun stockMessages(pin: View): List<TextView> {
        messages[pin]?.mapNotNull { it.get() }?.takeIf { l -> l.isNotEmpty() && l.all { it.isAttachedToWindow } }?.let { return it }
        val found = ArrayList<TextView>()
        fun scan(v: View) {
            if (v is TextView) {
                val id = if (v.id == View.NO_ID) "" else try { v.resources.getResourceEntryName(v.id) } catch (_: Exception) { "" }
                if (v.javaClass.simpleName.contains("MessageArea") || id.contains("message_area")) found.add(v)
            } else if (v is ViewGroup) for (i in 0 until v.childCount) scan(v.getChildAt(i))
        }
        var top: View = pin
        for (level in 0..4) {
            scan(top)
            if (found.isNotEmpty()) break
            top = top.parent as? View ?: break
        }
        messages[pin] = found.map { java.lang.ref.WeakReference(it) }
        return found
    }

    /** Stock title hidden; its text (also "Wrong PIN" and countdowns) is redrawn just above the box. */
    private fun ownTitle(pin: ViewGroup, on: Boolean, night: Boolean, entry: View?, password: Boolean, pattern: Boolean): Title? {
        val stockViews = stockMessages(pin)
        stockViews.forEach { veil(it, on) }
        if (!on || entry == null || stockViews.isEmpty() || entry.height == 0) {
            titles.remove(pin)?.let { pin.overlay.remove(it) }
            return null
        }
        val d = pin.resources.displayMetrics.density
        val title = titles.getOrPut(pin) { Title(d, 20 * d * pin.resources.configuration.fontScale).also { pin.overlay.add(it) } }
        val text = stockViews.filter { it.isShown }.map { it.text.toString().trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        // the pattern grid is a whole square, the input boxes are 58dp high in the middle of their view
        val boxTop = if (pattern) place(pin, entry).top + 8 * d else place(pin, entry).exactCenterY() - minOf(entry.height.toFloat(), 58 * d) / 2f
        title.setBounds(0, 0, pin.width, pin.height)
        title.style(password || pattern, night)
        title.show(text, boxTop - 24 * d)
        return title
    }

    /**
     * PIN: white with a soft shadow. Password (tag): the text sits on a frosted tag in the theme's colours,
     * because the keyboard screen is often pale and white text gets lost there.
     */
    class Title(private val d: Float, size: Float) : Drawable() {
        private val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = size; setShadowLayer(6 * d, 0f, d, 0xB0000000.toInt())
        }
        private var text = ""
        val message: String get() = text
        private var bottom = 0f
        private var lines: StaticLayout? = null

        private val back = Paint(Paint.ANTI_ALIAS_FLAG)
        private var tag = false

        /** 0 = hidden and a little low, 1 = in place. */
        var enter = 1f
            set(value) { if (field != value) { field = value; invalidateSelf() } }

        fun style(frost: Boolean, night: Boolean) {
            val text = if (frost && !night) 0xFF15171A.toInt() else Color.WHITE
            val fill = if (night) 0x66000000 else 0x99FFFFFF.toInt()
            if (tag == frost && p.color == text && back.color == fill) return
            tag = frost
            p.color = text
            back.color = fill
            if (frost) p.clearShadowLayer() else p.setShadowLayer(6 * d, 0f, d, 0xB0000000.toInt())
            invalidateSelf()
        }

        fun show(t: String, b: Float) {
            val wide = (bounds.width() - 48 * d).toInt().coerceAtLeast(1)
            if (t == text && b == bottom && lines?.width == wide) return
            text = t; bottom = b
            // lines after the first are the smaller hint
            val styled = SpannableString(t)
            val second = t.indexOf('\n')
            if (second >= 0) styled.setSpan(RelativeSizeSpan(0.78f), second + 1, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            lines = StaticLayout.Builder.obtain(styled, 0, styled.length, p, wide).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            invalidateSelf()
        }

        override fun draw(c: Canvas) {
            val l = lines ?: return
            if (enter <= 0f) return
            if (enter < 1f) c.saveLayerAlpha(null, (255 * enter).toInt()) else c.save()
            c.translate(24 * d, bottom - l.height + (1f - enter) * 18 * d)
            if (tag) {
                var most = 0f
                for (i in 0 until l.lineCount) most = maxOf(most, l.getLineWidth(i))
                if (most > 0f) {
                    val half = most / 2f + 18 * d
                    c.drawRoundRect(l.width / 2f - half, -8 * d, l.width / 2f + half, l.height + 8 * d, 20 * d, 20 * d, back)
                }
            }
            l.draw(c)
            c.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** The stock field keeps room under the text for its underline: share it, so the dots sit in the middle of the box. */
    private fun middle(v: TextView, on: Boolean) {
        if (on) {
            val before = placed.getOrPut(v) { intArrayOf(v.gravity, v.paddingTop, v.paddingBottom) }
            val sum = before[1] + before[2]
            if (v.gravity != Gravity.CENTER) v.gravity = Gravity.CENTER
            if (v.paddingTop != sum / 2 || v.paddingBottom != sum - sum / 2) v.setPadding(v.paddingLeft, sum / 2, v.paddingRight, sum - sum / 2)
        } else placed.remove(v)?.let {
            v.gravity = it[0]
            v.setPadding(v.paddingLeft, it[1], v.paddingRight, it[2])
        }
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
        // thin frost: the wallpaper shows through, a sheen and a bright rim give the glass look
        private val body = if (night) 0x52000000 else 0x66FFFFFF
        private val edge = if (night) 0x40FFFFFF else 0x80FFFFFF.toInt()
        private val sheen = if (night) 0x1AFFFFFF else 0x33FFFFFF
        private var shade: LinearGradient? = null
        private var shadeTop = 0f
        private var count = 0
        private var dot = Color.WHITE

        private var pop = 1f
        private var popper: ValueAnimator? = null

        fun dots(n: Int, color: Int) {
            if (n == count && color == dot) return
            val typed = n > count
            count = n; dot = color
            if (typed) {
                popper?.cancel()
                popper = ValueAnimator.ofFloat(0.2f, 1f).apply {
                    duration = 220
                    interpolator = OvershootInterpolator(3f)
                    addUpdateListener { pop = it.animatedValue as Float; invalidateSelf() }
                    start()
                }
            } else pop = 1f
            invalidateSelf()
        }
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
            if (shade == null || shadeTop != r.top) {
                shadeTop = r.top
                shade = LinearGradient(0f, r.top, 0f, r.bottom, sheen, 0x00FFFFFF, Shader.TileMode.CLAMP)
            }
            p.color = Color.BLACK
            p.alpha = fade
            p.shader = shade
            c.drawRoundRect(r, round, round, p)
            p.shader = null
            p.style = Paint.Style.STROKE
            p.strokeWidth = d
            p.color = edge
            p.alpha = Color.alpha(edge) * fade / 255
            c.drawRoundRect(r, round, round, p)
            if (count > 0) {
                p.style = Paint.Style.FILL
                p.color = dot
                p.alpha = fade
                // long PINs close up so they stay inside the box
                val step = minOf(24 * d, (r.width() - 32 * d) / count)
                var x = r.centerX() - step * (count - 1) / 2f
                for (i in 0 until count) {
                    c.drawCircle(x, r.centerY(), minOf(5.5f * d, step * 0.32f) * (if (i == count - 1) pop else 1f), p)
                    x += step
                }
            }
        }

        private var fade = 255
        override fun setAlpha(alpha: Int) { if (alpha != fade) { fade = alpha; invalidateSelf() } }
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
