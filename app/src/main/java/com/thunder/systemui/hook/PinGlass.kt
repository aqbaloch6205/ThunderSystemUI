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
import java.util.WeakHashMap

/** Glass look for the stock PIN screen. Only backgrounds change: PIN check, face unlock and Emergency stay stock. `thunder_pin_glass`, default 0. */
internal object PinGlass {
    const val KEY = "thunder_pin_glass"
    private val hooked = WeakHashMap<View, Boolean>()
    private val stock = WeakHashMap<View, Drawable?>()
    private val ours = WeakHashMap<View, Drawable>()

    /** Hooked from KeyguardPINView.onFinishInflate. */
    fun install(pin: View) {
        if (hooked.put(pin, true) != null) return
        val layout = ViewTreeObserver.OnGlobalLayoutListener {
            try {
                val on = Settings.System.getInt(pin.context.contentResolver, KEY, 0) != 0
                walk(pin, on, pin.resources.getIdentifier("pinEntry", "id", pin.context.packageName))
            } catch (t: Throwable) { Log.w("ThunderPin", "sync", t) }
        }
        pin.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnGlobalLayoutListener(layout) }
            override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnGlobalLayoutListener(layout) }
        })
        if (pin.isAttachedToWindow) pin.viewTreeObserver.addOnGlobalLayoutListener(layout)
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
            val w = if (circle) minOf(b.width(), b.height()).toFloat() else minOf(b.width().toFloat(), 280 * d)
            val h = if (circle) w else minOf(b.height().toFloat(), 58 * d)
            r.set(b.exactCenterX() - w / 2f, b.exactCenterY() - h / 2f, b.exactCenterX() + w / 2f, b.exactCenterY() + h / 2f)
            r.inset(d, d)
            val round = r.height() / 2f
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
            p.alpha = fade
            p.shader = LinearGradient(r.left, r.top, r.left, r.bottom, 0x33FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, round, round, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.2f * d
            p.alpha = fade
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xB3FFFFFF.toInt(), 0x14FFFFFF, 0x66FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, round, round, p)
            p.shader = null
        }

        private var fade = 255
        override fun setAlpha(alpha: Int) { if (alpha != fade) { fade = alpha; p.alpha = alpha; invalidateSelf() } }
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
