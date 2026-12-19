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
import android.widget.ImageView
import com.thunder.systemui.ImsArt
import com.thunder.systemui.StatusKeys
import java.util.Collections
import java.util.WeakHashMap

/**
 * The IMS call icon (VoLTE / VoNR / VoWiFi) of the status bar and the shade. Two kinds of host:
 *  - the ROM's IMS pipeline icon (`legacy` = false): the ROM already chose which of its four icons to show (one SIM,
 *    IMS on SIM 1, on SIM 2, on both); [stock] is that vector, [tech] and [kind] say which one it is.
 *  - the ROM's older VoLTE icon inside the mobile signal group (`legacy` = true, see [ImsHub]): one per SIM, [kind] comes
 *    from the SIM. With a style picked and "One icon only" on, this is the icon that is shown and the pipeline one
 *    ([hidden]) draws nothing and takes no room, so there is exactly one call icon per SIM.
 * The style is read live ([reloadAll]); Stock draws the ROM's own vector, so going back needs no restart.
 */
internal class ImsIconDrawable(
    private val ctx: Context,
    val res: Int,
    tech: Int,
    kind: Int,
    val stock: Drawable?,
    val legacy: Boolean = false
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private var tint: ColorStateList? = null
    private var alphaValue = 255
    private var style = read()
    var tech = tech
        private set
    var kind = kind
        private set

    /** Pipeline icon only: our style lives in the ROM's VoLTE slot, so this one shows nothing. */
    private var hidden = wantHidden()

    init { live.add(this) }

    private fun read(): Int = StatusKeys.int(ctx.contentResolver, StatusKeys.IMS_STYLE, ImsArt.STOCK)

    private val isStock get() = style <= 0 || style >= ImsArt.count

    private fun wantHidden(): Boolean = !legacy && !isStock && ImsHub.pipelineHidden(ctx)

    /** Puts the visibility of the host view in line with [hidden] (the ROM never touches the inner ImageView's visibility). */
    fun applyHost() {
        val v = callback as? ImageView ?: return
        if (legacy || v.drawable !== this) return
        val vis = if (hidden) View.GONE else View.VISIBLE
        if (v.visibility != vis) v.visibility = vis
    }

    fun reload() {
        val s = read()
        val h = wantHidden()
        if (s != style || h != hidden) {
            style = s
            val hiddenChanged = h != hidden
            hidden = h
            invalidateSelf()
            (callback as? View)?.requestLayout()
            if (hiddenChanged) applyHost()
        }
    }

    /** Legacy icon: the technology / SIM may change (a SIM was removed). */
    fun setLook(tech: Int, kind: Int) {
        if (tech == this.tech && kind == this.kind) return
        this.tech = tech
        this.kind = kind
        invalidateSelf()
        (callback as? View)?.requestLayout()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty || hidden) return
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
        if (hidden) 0 else if (isStock) stock?.intrinsicHeight ?: (16 * density).toInt() else (16 * density).toInt()

    override fun getIntrinsicWidth(): Int =
        if (hidden) 0
        else if (isStock) stock?.intrinsicWidth ?: 0
        else Math.ceil((16 * density * ImsArt.aspect(style, tech, kind)).toDouble()).toInt()

    companion object {
        private val live: MutableSet<ImsIconDrawable> = Collections.newSetFromMap(WeakHashMap<ImsIconDrawable, Boolean>())

        /** The IMS style setting changed: every IMS icon on screen redraws (and re-measures) at once. */
        fun reloadAll() {
            for (d in live.toList()) d.reload()
        }
    }
}
