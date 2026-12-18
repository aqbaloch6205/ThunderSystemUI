package com.thunder.systemui.hook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import com.thunder.systemui.DataArt
import com.thunder.systemui.StatusKeys
import java.util.Collections
import java.util.WeakHashMap

/**
 * Network type badge (5G, LTE ...) of the mobile icon, drawn by [DataArt]. SystemUI puts it into the ImageView the stock
 * vector used. The style is read live (see [reloadAll]); with Stock picked it draws the ROM's own vector itself, so
 * switching back to Stock needs no restart either.
 */
internal class DataIconDrawable(private val ctx: Context, private val resId: Int, private val label: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private var tint: ColorStateList? = null
    private var alphaValue = 255
    private var style = read()
    private var mode = readMode()
    // the mobile icon this badge sits in (set by the "type" op right before): with the OEM look on, that icon draws the type itself
    private val linked = Oem.current?.get() != null
    private var oem = linked && Oem.enabled(ctx)
    private val stock: Drawable? by lazy { try { ctx.getDrawable(resId)?.mutate() } catch (_: Throwable) { null } }

    init { live.add(this) }

    private fun read(): Int = StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_STYLE, DataArt.THUNDER)
    private fun readMode(): Int = StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_LABEL, DataArt.LABEL_ROM)

    /** The text drawn: the ROM's own name, or E / 2G ... as picked on the page. */
    private val shown get() = DataArt.relabel(label, mode)

    private val noStyle get() = style <= 0 || style >= DataArt.count

    // the ROM's vector can only say what the ROM says: a renamed badge is drawn as plain text
    private val stockStyle get() = noStyle && shown == label
    private val artStyle get() = if (noStyle) 1 else style

    fun reload() {
        val s = read()
        val m = readMode()
        val o = linked && Oem.enabled(ctx)
        if (s != style || m != mode || o != oem) {
            style = s
            mode = m
            oem = o
            if (!o) Oem.untighten(callback as? android.view.View)
            invalidateSelf()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (oem) { Oem.tighten(callback as? android.view.View); return }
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
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        DataArt.draw(canvas, artStyle, shown, b.width().toFloat(), b.height().toFloat(), color, paint)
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
        if (oem) 1 else if (stockStyle) stock?.intrinsicWidth ?: 0
        else Math.ceil(DataArt.width(artStyle, shown, DataArt.BOX_H * density, paint).toDouble()).toInt()

    override fun getIntrinsicHeight(): Int =
        if (oem) 1 else if (stockStyle) stock?.intrinsicHeight ?: 0 else (DataArt.BOX_H * density).toInt()

    companion object {
        private val live: MutableSet<DataIconDrawable> = Collections.newSetFromMap(WeakHashMap<DataIconDrawable, Boolean>())

        /** The data style setting changed: every badge on screen redraws (and re-measures) at once. */
        fun reloadAll() {
            for (d in live.toList()) d.reload()
        }
    }
}
