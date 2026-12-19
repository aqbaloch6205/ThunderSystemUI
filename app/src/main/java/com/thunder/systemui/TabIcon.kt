package com.thunder.systemui

import android.graphics.*
import android.graphics.drawable.Drawable

/** Line icons for the editor tabs: 0 style, 1 colour, 2 size, 3 wallpaper, 4 edit, 15 IMS. */
internal class TabIcon(private val kind: Int, private val d: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    init { setBounds(0, 0, getIntrinsicWidth(), getIntrinsicHeight()) }

    fun color(c: Int) { p.color = c; invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val path = Path()
        when (kind) {
            0 -> for (x in 0..1) for (y in 0..1) path.addRoundRect(3f + x * 10, 3f + y * 10, 11f + x * 10, 11f + y * 10, 2f, 2f, Path.Direction.CW)
            1 -> { path.moveTo(12f, 3f); path.cubicTo(12f, 3f, 19f, 10f, 19f, 15f); path.arcTo(5f, 8f, 19f, 22f, 0f, 180f, false); path.cubicTo(5f, 10f, 12f, 3f, 12f, 3f) }
            2 -> { path.moveTo(5f, 19f); path.lineTo(19f, 5f); path.moveTo(11f, 5f); path.lineTo(19f, 5f); path.lineTo(19f, 13f); path.moveTo(5f, 11f); path.lineTo(5f, 19f); path.lineTo(13f, 19f) }
            3 -> { path.addRoundRect(3f, 4f, 21f, 20f, 3f, 3f, Path.Direction.CW); path.moveTo(4f, 17f); path.lineTo(10f, 11f); path.lineTo(14f, 15f); path.lineTo(17f, 12f); path.lineTo(20f, 15f) }
            10 -> { path.moveTo(4f, 19.5f); path.lineTo(4f, 16.5f); path.moveTo(9.3f, 19.5f); path.lineTo(9.3f, 12.5f); path.moveTo(14.6f, 19.5f); path.lineTo(14.6f, 8.5f); path.moveTo(20f, 19.5f); path.lineTo(20f, 4.5f) }
            11 -> { for (r in listOf(4f, 8f, 12f)) path.addArc(RectF(12f - r, 18f - r, 12f + r, 18f + r), 225f, 90f); path.moveTo(12f, 17.5f); path.lineTo(12f, 17.6f) }
            12 -> { path.moveTo(8f, 20f); path.lineTo(8f, 5f); path.moveTo(4f, 9f); path.lineTo(8f, 5f); path.lineTo(12f, 9f); path.moveTo(16f, 4f); path.lineTo(16f, 19f); path.moveTo(12f, 15f); path.lineTo(16f, 19f); path.lineTo(20f, 15f) }
            13 -> { path.addRoundRect(2f, 7f, 20f, 17f, 2.5f, 2.5f, Path.Direction.CW); path.moveTo(22.5f, 10.5f); path.lineTo(22.5f, 13.5f); path.moveTo(11f, 9.5f); path.lineTo(8.5f, 12.5f); path.lineTo(13.5f, 12.5f); path.lineTo(11f, 15.5f) }
            14 -> { path.addRoundRect(3f, 4f, 21f, 20f, 3f, 3f, Path.Direction.CW); path.moveTo(3f, 10f); path.lineTo(21f, 10f); path.moveTo(10f, 10f); path.lineTo(10f, 20f) }
            15 -> { // an "HD" box
                path.addRoundRect(2.5f, 5f, 21.5f, 19f, 4f, 4f, Path.Direction.CW)
                path.moveTo(7f, 9f); path.lineTo(7f, 15f); path.moveTo(7f, 12f); path.lineTo(10.5f, 12f); path.moveTo(10.5f, 9f); path.lineTo(10.5f, 15f)
                path.moveTo(13.5f, 9f); path.lineTo(13.5f, 15f); path.lineTo(14.8f, 15f); path.arcTo(RectF(11.8f, 9f, 17.8f, 15f), 90f, -180f, false); path.lineTo(13.5f, 9f)
            }
            5 -> alignLines(path, 4f, false)
            6 -> alignLines(path, 12f, true)
            7 -> alignLines(path, 20f, false, true)
            else -> { path.moveTo(4f, 20f); path.lineTo(5f, 15f); path.lineTo(16f, 4f); path.lineTo(20f, 8f); path.lineTo(9f, 19f); path.close() }
        }
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(d, d)
        val width = p.strokeWidth
        p.strokeWidth = 2f
        canvas.drawPath(path, p)
        p.strokeWidth = width
        canvas.restore()
    }

    /** Four text lines of alternating length, hanging from the left, centred, or hanging from the right. */
    private fun alignLines(path: Path, anchor: Float, centred: Boolean, right: Boolean = false) {
        listOf(5f to 16f, 10f to 10f, 15f to 16f, 20f to 10f).forEach { (y, len) ->
            val l = if (centred) anchor - len / 2 else if (right) anchor - len else anchor
            path.moveTo(l, y); path.lineTo(l + len, y)
        }
    }

    override fun getIntrinsicWidth() = (24 * d).toInt()
    override fun getIntrinsicHeight() = (24 * d).toInt()
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { p.colorFilter = filter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
