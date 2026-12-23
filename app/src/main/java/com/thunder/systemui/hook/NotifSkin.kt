package com.thunder.systemui.hook

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable

/**
 * v150: the card look drawn BY the stock row background, so card and content are one view and always scroll together.
 * It has to be a [LayerDrawable] with a [GradientDrawable] inside: stock `NotificationBackgroundView.setTint` and
 * `updateBackgroundRadii` cast it to that.
 */
internal class NotifSkin(private val d: Float) : LayerDrawable(arrayOf<Drawable>(GradientDrawable())) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
    private val r = RectF()
    private var color = 0
    /** Bottom limit in the background view's pixels (header of an open group); -1 = all. 0 = draw nothing. */
    private var limit = -1

    fun style(dark: Boolean, frost: Boolean, newLimit: Int): Boolean {
        val c = if (dark) (if (frost) 0xE01C1F27.toInt() else 0x8014161E.toInt()) else (if (frost) 0xD9F2F4F8.toInt() else 0x73FFFFFF)
        if (c == color && newLimit == limit) return false
        color = c
        limit = newLimit
        fill.color = c
        rim.color = if (dark) 0x24FFFFFF else 0x66FFFFFF
        return true
    }

    override fun draw(canvas: Canvas) {
        if (limit == 0) return
        val b = bounds
        val bottom = if (limit > 0) minOf(limit, b.bottom) else b.bottom
        r.set(b.left + d / 2f, b.top + 3f * d, b.right - d / 2f, bottom - 3f * d)
        if (r.height() <= 0f || Color.alpha(color) == 0) return
        val radius = minOf(24f * d, r.height() / 2f)
        canvas.drawRoundRect(r, radius, radius, fill)
        canvas.drawRoundRect(r, radius, radius, rim)
    }
}
