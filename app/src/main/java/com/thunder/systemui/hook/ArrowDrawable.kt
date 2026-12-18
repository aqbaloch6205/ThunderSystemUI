package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import com.thunder.systemui.ArrowArt
import com.thunder.systemui.StatusKeys
import java.util.Collections
import java.util.WeakHashMap

/**
 * Data activity arrow (in = down, out = up) of the mobile icon, drawn by [ArrowArt]. SystemUI puts it into the ImageView
 * that held the ROM's arrow; [stock] is that old drawable, drawn again while Stock is picked. The style is read live.
 */
internal class ArrowDrawable(private val ctx: Context, private val up: Boolean, private val stock: Drawable?) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private var tint: ColorStateList? = null
    private var alphaValue = 255
    private var style = read()

    init { live.add(this) }

    private fun read(): Int = StatusKeys.int(ctx.contentResolver, StatusKeys.ARROW_STYLE, ArrowArt.STOCK)

    // no vector of the ROM to fall back to: the plain Arrow is drawn instead of nothing
    private val stockStyle get() = (style <= 0 || style >= ArrowArt.count) && stock != null

    fun reload() {
        val s = read()
        if (s != style) {
            style = s
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (stockStyle) {
            stock?.let {
                it.setBounds(b.left, b.top, b.right, b.bottom)
                it.setTintList(tint)
                it.alpha = alphaValue
                it.draw(canvas)
            }
            return
        }
        val s = if (style <= 0 || style >= ArrowArt.count) 1 else style
        // Same size on Wi-Fi and mobile: the art has one fixed size (ArrowArt.BOX), centred in the slot the ROM gave the
        // view, so the arrow stays exactly where the stock one was and only its look changes
        val aw = Math.min(ArrowArt.BOX_W * density, b.width().toFloat())
        val ah = Math.min(ArrowArt.BOX_H * density, b.height().toFloat())
        val k = Math.min(aw / (ArrowArt.BOX_W * density), ah / (ArrowArt.BOX_H * density))
        val w = ArrowArt.BOX_W * density * k
        val h = ArrowArt.BOX_H * density * k
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        canvas.save()
        canvas.translate(b.left + (b.width() - w) / 2f, b.top + (b.height() - h) / 2f)
        ArrowArt.draw(canvas, s, up, w, h, color, paint)
        canvas.restore()
    }

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        invalidateSelf()
    }

    override fun setTintMode(tintMode: PorterDuff.Mode?) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun isStateful(): Boolean = true
    override fun onStateChange(stateSet: IntArray): Boolean = tint != null
    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int =
        stock?.intrinsicWidth?.takeIf { it > 0 } ?: Math.ceil((ArrowArt.BOX_W * density).toDouble()).toInt()

    override fun getIntrinsicHeight(): Int =
        stock?.intrinsicHeight?.takeIf { it > 0 } ?: Math.ceil((ArrowArt.BOX_H * density).toDouble()).toInt()

    companion object {
        private val live: MutableSet<ArrowDrawable> = Collections.newSetFromMap(WeakHashMap<ArrowDrawable, Boolean>())

        fun reloadAll() {
            for (d in live.toList()) d.reload()
        }
    }
}
