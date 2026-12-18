package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import java.util.Collections
import java.util.WeakHashMap

/**
 * Put into the ROM's data activity arrow views. While the OEM look is on ([linked] = the view sits in a mobile icon that
 * draws the arrows itself, see [OemSignalDrawable]) it draws nothing and takes 1 px; otherwise it draws the ROM's own
 * arrow ([stock]) as before. Read live.
 */
internal class ArrowDrawable(private val ctx: Context, private val stock: Drawable?, private val linked: Boolean) : Drawable() {
    private var tint: ColorStateList? = null
    private var alphaValue = 255
    private var oem = linked && Oem.enabled(ctx)

    init { live.add(this) }

    fun reload() {
        val o = linked && Oem.enabled(ctx)
        if (o != oem) {
            oem = o
            if (!o) Oem.untighten(callback as? android.view.View)
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (oem) { Oem.tighten(callback as? android.view.View); return }
        if (b.isEmpty) return
        stock?.let {
            it.setBounds(b.left, b.top, b.right, b.bottom)
            it.setTintList(tint)
            it.alpha = alphaValue
            it.draw(canvas)
        }
    }

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        invalidateSelf()
    }

    override fun setTintMode(tintMode: PorterDuff.Mode?) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    override fun isStateful(): Boolean = true
    override fun onStateChange(stateSet: IntArray): Boolean = tint != null
    override fun setAlpha(alpha: Int) { alphaValue = alpha; invalidateSelf() }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = if (oem) 1 else stock?.intrinsicWidth ?: 0
    override fun getIntrinsicHeight(): Int = if (oem) 1 else stock?.intrinsicHeight ?: 0

    companion object {
        private val live: MutableSet<ArrowDrawable> = Collections.newSetFromMap(WeakHashMap<ArrowDrawable, Boolean>())

        fun reloadAll() {
            for (d in live.toList()) d.reload()
        }
    }
}
