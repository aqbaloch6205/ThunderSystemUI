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
import com.thunder.systemui.DataArt
import com.thunder.systemui.OemArt
import com.thunder.systemui.SignalArt
import com.thunder.systemui.StatusKeys
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/** What one mobile icon (ModernStatusBarMobileView) knows for the OEM look: type name and the two activity arrows. */
internal class OemState {
    var label: String? = null // the ROM's name for it (5G, LTE, H+ ...), null = no data type
    var down = false
    var up = false
    val signals: MutableSet<OemSignalDrawable> = Collections.newSetFromMap(WeakHashMap<OemSignalDrawable, Boolean>())

    fun changed() {
        for (s in signals.toList()) s.invalidateSelf()
    }
}

internal object Oem {
    private val states = WeakHashMap<View, OemState>()

    /** The mobile icon the hook is working on right now (set by the "type" op just before the badge drawable is made). */
    @JvmStatic var current: WeakReference<View>? = null

    fun enabled(ctx: Context): Boolean = StatusKeys.int(ctx.contentResolver, StatusKeys.SMALL_TYPE, 1) != 0

    /** The ModernStatusBarMobileView above [v] (or [v] itself), null when [v] is not inside one. */
    fun group(v: View?): View? {
        var p: View? = v
        var i = 0
        while (p != null && i < 8) {
            if (p.javaClass.name.endsWith("ModernStatusBarMobileView")) return p
            p = p.parent as? View
            i++
        }
        return null
    }

    fun state(group: View): OemState = states.getOrPut(group) { OemState() }

    /** The ROM's own type / arrow view is 1px wide while the OEM look is on: drop its margins and padding too, so no gap is left. */
    fun tighten(v: View?) {
        if (v == null || v.getTag(TIGHT_TAG) != null) return
        v.setTag(TIGHT_TAG, true)
        v.post {
            (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
                it.setMargins(0, 0, 0, 0)
                it.marginStart = 0
                it.marginEnd = 0
                v.layoutParams = it
            }
            v.setPadding(0, 0, 0, 0)
        }
    }

    private const val TIGHT_TAG = 0x7f0b7001
}

/**
 * Signal icon with the network type and the activity arrows on its left ([OemArt]), bars on the right ([SignalArt]).
 * It finds its state through the ImageView it sits in; the ROM's own type / arrow views draw nothing meanwhile.
 */
internal class OemSignalDrawable(
    private val ctx: Context,
    private val style: Int,
    private val dimEmpty: Boolean,
    private val level: Int,
    private val stack: Context? = null // set = dual SIM stacking is on: the data SIM's icon draws both SIMs
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = ctx.resources.displayMetrics.density
    private val mode = StatusKeys.int(ctx.contentResolver, StatusKeys.DATA_LABEL, DataArt.LABEL_ROM)
    private var tint: ColorStateList? = null
    private var alphaValue = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val role = stack?.let { DualSim.role(this, it) } ?: DualSim.SINGLE
        if (role == DualSim.SECONDARY) return
        val t = tint
        val base = if (t != null) t.getColorForState(state, t.defaultColor) else 0xFFFFFFFF.toInt()
        val a = (base ushr 24) * alphaValue / 255
        val color = (base and 0x00FFFFFF) or (a shl 24)
        val st = (callback as? View)?.let { Oem.group(it) }?.let { Oem.state(it) }
        st?.signals?.add(this)
        val total = b.width().toFloat()
        val h = b.height().toFloat()
        val colW = total * OemArt.COL_W / (OemArt.COL_W + OemArt.BAR_W)
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        OemArt.draw(canvas, st?.label?.let { DataArt.relabel(it, mode) }, st?.down == true, st?.up == true, colW, h, color, paint, role == DualSim.PRIMARY)
        val barH = (h * SignalArt.BOX_H / OemArt.BOX_H).coerceAtMost(h)
        canvas.translate(colW, (h - barH) / 2f)
        if (role == DualSim.PRIMARY) {
            val (one, two) = DualSim.levels(stack!!)
            SignalArt.drawStacked(canvas, style, one, two, total - colW, barH, color, dimEmpty, paint)
        } else {
            SignalArt.draw(canvas, style, true, level, total - colW, barH, color, dimEmpty, paint)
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

    override fun getIntrinsicWidth(): Int = if (stack != null && DualSim.role(this, stack) == DualSim.SECONDARY) 1 else Math.ceil(((OemArt.COL_W + OemArt.BAR_W) * density).toDouble()).toInt()
    override fun getIntrinsicHeight(): Int = Math.ceil((OemArt.BOX_H * density).toDouble()).toInt()
}
