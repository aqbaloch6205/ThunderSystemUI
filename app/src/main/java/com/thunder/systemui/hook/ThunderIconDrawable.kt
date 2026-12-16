package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import com.thunder.systemui.SignalArt

/**
 * Status bar icon drawn by [SignalArt]. SystemUI puts it into the same ImageView the stock icon uses; the dark /
 * light status bar tint (ImageView.imageTintList -> setTintList) is followed.
 */
class ThunderIconDrawable(
    private val mobile: Boolean,
    private val widthPx: Int,
    private val heightPx: Int,
    private val style: Int,
    private val dimEmpty: Boolean,
    private val level: Int,
    private val stack: Context? = null // set = dual SIM stacking is on
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tint: ColorStateList? = null
    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        when (stack?.let { DualSim.role(this, it) } ?: DualSim.SINGLE) {
            DualSim.PRIMARY -> {
                val (one, two) = DualSim.levels(stack!!)
                SignalArt.drawStacked(canvas, style, one, two, w, h, color, dimEmpty, paint)
            }
            DualSim.SINGLE -> SignalArt.draw(canvas, style, mobile, level, w, h, color, dimEmpty, paint)
        }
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
        if (stack != null && DualSim.role(this, stack) == DualSim.SECONDARY) 1 else widthPx
    override fun getIntrinsicHeight(): Int = heightPx
}
