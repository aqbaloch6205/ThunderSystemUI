package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.View
import com.thunder.systemui.ImsArt
import com.thunder.systemui.StatusKeys
import java.util.Collections
import java.util.WeakHashMap

/**
 * The IMS call icon (VoLTE / VoNR / VoWiFi) of the status bar and the shade. The ROM already chose which of its four icons
 * to show (one SIM, IMS on SIM 1, on SIM 2, on both); [stock] is that vector, [tech] and [kind] say which one it is.
 * The style is read live ([reloadAll]); Stock draws the ROM's own vector, so going back needs no restart.
 */
internal class ImsIconDrawable(
    private val ctx: Context,
    val res: Int,
    private val tech: Int,
    private val kind: Int,
    private val stock: Drawable?
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private var tint: ColorStateList? = null
    private var alphaValue = 255
    private var style = read()

    init { live.add(this) }

    private fun read(): Int = StatusKeys.int(ctx.contentResolver, StatusKeys.IMS_STYLE, ImsArt.STOCK)

    private val isStock get() = style <= 0 || style >= ImsArt.count

    fun reload() {
        val s = read()
        if (s != style) {
            style = s
            invalidateSelf()
            (callback as? View)?.requestLayout()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (isStock) {
            stock?.let {
                it.setBounds(b.left, b.top, b.right, b.bottom)
                it.setTintList(tint)
                it.alpha = alphaValue
                it.draw(canvas)
            }
            return
        }
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        // the box keeps the glyph's proportions: fitted into the bounds, centred
        val h = b.height().toFloat()
        val w = h * ImsArt.aspect(style, tech, kind)
        val s = if (w > b.width() && w > 0f) b.width() / w else 1f
        canvas.save()
        canvas.translate(b.left + (b.width() - w * s) / 2f, b.top + (h - h * s) / 2f)
        ImsArt.draw(canvas, style, tech, kind, h * s, color, paint)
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

    override fun getIntrinsicHeight(): Int =
        if (isStock) stock?.intrinsicHeight ?: (16 * density).toInt() else (16 * density).toInt()

    override fun getIntrinsicWidth(): Int =
        if (isStock) stock?.intrinsicWidth ?: 0
        else Math.ceil((16 * density * ImsArt.aspect(style, tech, kind)).toDouble()).toInt()

    companion object {
        private val live: MutableSet<ImsIconDrawable> = Collections.newSetFromMap(WeakHashMap<ImsIconDrawable, Boolean>())

        /** The IMS style setting changed: every IMS icon on screen redraws (and re-measures) at once. */
        fun reloadAll() {
            for (d in live.toList()) d.reload()
        }
    }
}
