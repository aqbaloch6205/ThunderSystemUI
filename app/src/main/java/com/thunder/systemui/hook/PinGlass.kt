package com.thunder.systemui.hook

import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import java.util.WeakHashMap

/** Glass look for the stock PIN screen. Only backgrounds change: PIN check, face unlock and Emergency stay stock. `thunder_pin_glass`, default 0. */
internal object PinGlass {
    const val KEY = "thunder_pin_glass"
    private val hooked = WeakHashMap<View, Boolean>()
    private val stock = WeakHashMap<View, Drawable?>()
    private val ours = WeakHashMap<View, Drawable>()
    private val unhinted = WeakHashMap<View, Boolean>()
    private val arrows = WeakHashMap<View, Drawable?>()
    private val ticks = WeakHashMap<View, Drawable>()

    /** Hooked from KeyguardPINView.onFinishInflate. */
    fun install(pin: View) {
        if (hooked.put(pin, true) != null) return
        val layout = ViewTreeObserver.OnGlobalLayoutListener {
            try {
                val on = Settings.System.getInt(pin.context.contentResolver, KEY, 0) != 0
                val entry = pin.resources.getIdentifier("pinEntry", "id", pin.context.packageName)
                walk(pin, on, entry)
                if (entry != 0) pin.findViewById<View>(entry)?.let { placeholders(it, on) }
                val enter = pin.resources.getIdentifier("key_enter", "id", pin.context.packageName)
                if (enter != 0) (pin.findViewById<View>(enter) as? ImageView)?.let { tick(it, on) }
            } catch (t: Throwable) { Log.w("ThunderPin", "sync", t) }
        }
        pin.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnGlobalLayoutListener(layout) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnGlobalLayoutListener(layout) }
        })
        if (pin.isAttachedToWindow) pin.viewTreeObserver.addOnGlobalLayoutListener(layout)
    }

    /** The hollow placeholder dots come from the "hinting" shape view: switch to the plain one while the box is empty. */
    private fun placeholders(v: View, on: Boolean) {
        val hinting = field(v, "mIsPinHinting") as? Boolean ?: return
        if ((field(v, "mText") as? String).orEmpty().isNotEmpty()) return
        if (on && hinting) unhinted[v] = true
        val want = if (on && hinting) false else if (!on && unhinted.remove(v) != null) true else return
        v.javaClass.getMethod("setIsPinHinting", Boolean::class.javaPrimitiveType).invoke(v, want)
    }

    private fun field(o: Any, name: String): Any? {
        var cls: Class<*>? = o.javaClass
        while (cls != null) {
            try { return cls.getDeclaredField(name).apply { isAccessible = true }.get(o) } catch (_: NoSuchFieldException) { cls = cls.superclass }
        }
        return null
    }

    /** A tick on the enter key instead of the stock arrow. */
    private fun tick(v: ImageView, on: Boolean) {
        if (on) {
            val mine = ticks.getOrPut(v) { Tick(v.resources.displayMetrics.density) }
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

    private fun walk(v: View, on: Boolean, entry: Int) {
        val name = v.javaClass.simpleName
        val key = name == "NumPadKey" || name == "NumPadButton"
        val box = entry != 0 && v.id == entry
        if (key || box) {
            if (on) {
                val mine = ours.getOrPut(v) { if (key) keyGlass(v) else Glass(v.resources.displayMetrics.density, false) }
                if (v.background !== mine) {
                    if (!stock.containsKey(v)) stock[v] = v.background
                    v.background = mine
                }
            } else if (stock.containsKey(v)) {
                v.background = stock.remove(v)
                ours.remove(v)
            }
        } else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), on, entry)
    }

    private fun keyGlass(v: View): Drawable {
        val glass = Glass(v.resources.displayMetrics.density, true)
        val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        return RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), glass, mask)
    }

    /** circle = a key, else the PIN input pill. */
    private class Glass(private val d: Float, private val circle: Boolean) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()

        override fun draw(c: Canvas) {
            val b = bounds
            val w = if (circle) minOf(b.width(), b.height()).toFloat() else minOf(b.width().toFloat(), 320 * d)
            val h = if (circle) w else minOf(b.height().toFloat(), 58 * d)
            r.set(b.exactCenterX() - w / 2f, b.exactCenterY() - h / 2f, b.exactCenterX() + w / 2f, b.exactCenterY() + h / 2f)
            r.inset(d, d)
            val round = if (circle) r.height() / 2f else 14 * d
            p.style = Paint.Style.FILL
            p.color = 0x22FFFFFF
            p.alpha = 0x22 * fade / 255
            c.drawRoundRect(r, round, round, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = d
            p.color = 0x30FFFFFF
            p.alpha = 0x30 * fade / 255
            c.drawRoundRect(r, round, round, p)
        }

        private var fade = 255
        override fun setAlpha(alpha: Int) { if (alpha != fade) { fade = alpha; p.alpha = alpha; invalidateSelf() } }
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
