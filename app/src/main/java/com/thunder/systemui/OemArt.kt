package com.thunder.systemui

import android.content.ContentResolver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.provider.Settings

/**
 * Person's own tweak of the type and the arrows of the OEM look (Data tab, "Type and arrows"): size in %, position in
 * steps of [UNIT] dp (x: + right, y: + down). Stored as one string in Settings.System, read live by SystemUI.
 */
class OemAdj(
    val typeSize: Int = 120, val typeX: Int = 16, val typeY: Int = -5, // size 120 %, 4.0 dp right, 1.25 dp up
    val arrowSize: Int = 110, val arrowX: Int = -4, val arrowY: Int = 2 // size 110 %, 1.0 dp left, 0.5 dp down
) {
    fun encode() = "$typeSize,$typeX,$typeY,$arrowSize,$arrowX,$arrowY"

    /** Copy with field [i] (0 type size, 1 type x, 2 type y, 3 arrow size, 4 arrow x, 5 arrow y) set. */
    fun with(i: Int, v: Int): OemAdj {
        val a = intArrayOf(typeSize, typeX, typeY, arrowSize, arrowX, arrowY)
        a[i] = v
        return OemAdj(a[0], a[1], a[2], a[3], a[4], a[5])
    }

    companion object {
        const val UNIT = 0.25f
        const val SIZE_MIN = 60
        const val SIZE_MAX = 180
        const val POS_MAX = 24 // x UNIT = 6 dp

        private var raw: String? = null
        private var cached = OemAdj()

        fun parse(s: String?): OemAdj {
            // a default saved by an earlier version (the page's Reset writes it): take the new default
            if (s?.trim() in listOf("105,0,-2,105,-4,0", "105,0,-2,110,-4,2")) return OemAdj()
            val a = s?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return OemAdj()
            if (a.size != 6) return OemAdj()
            return OemAdj(a[0].coerceIn(SIZE_MIN, SIZE_MAX), a[1].coerceIn(-POS_MAX, POS_MAX), a[2].coerceIn(-POS_MAX, POS_MAX),
                a[3].coerceIn(SIZE_MIN, SIZE_MAX), a[4].coerceIn(-POS_MAX, POS_MAX), a[5].coerceIn(-POS_MAX, POS_MAX))
        }

        fun load(cr: ContentResolver): OemAdj {
            val s = try { Settings.System.getString(cr, StatusKeys.OEM_ADJ) } catch (_: Throwable) { null }
            if (s != raw) { raw = s; cached = parse(s) }
            return cached
        }
    }
}

/**
 * "Small icon on signal", the OEM look: the network type (4G) small at the top left of the signal bars and the data
 * activity arrows (up over down, chevrons) right under it. Used by the page preview and by SystemUI (hook/OemSignalDrawable).
 * The column is [COL_W] x the icon height, the bars next to it are [BAR_W] wide (dp).
 */
object OemArt {
    const val COL_W = 11f
    /** The bars keep their full normal size (SignalArt.BOX_W x BOX_H), only the column is added on the left. */
    const val BAR_W = SignalArt.BOX_W
    /** Same height as the stock signal icon, so the ROM never scales the icon down: the bars stay exactly as big as normal. */
    const val BOX_H = SignalArt.BOX_H

    private val path = Path()

    /**
     * The type in one of the Data badge styles ([DataArt], Data tab) instead of plain text: same place as the plain text,
     * right edge at [right], visual centre of the text at [centerY]. Boxed styles (Pill, Outline, Brackets, Tag) are a bit
     * smaller and never go above the icon; the badge never grows past the left edge of the column.
     */
    private fun badge(c: Canvas, style: Int, label: String, right: Float, centerY: Float, h: Float, adj: OemAdj, color: Int, p: Paint) {
        val boxed = style == 4 || style == 5 || style == 8 || style == 9
        var bh = h * (if (boxed) 0.50f else 0.55f) * adj.typeSize / 120f
        var bw = DataArt.width(style, label, bh, p)
        if (bw > right && right > 0f) { bh *= right / bw; bw = right }
        var top = centerY - bh / 2f
        if (boxed && top < 0f) top = 0f
        c.save()
        c.translate(right - bw, top)
        DataArt.draw(c, style, label, bw, bh, color, p)
        c.restore()
        p.textSkewX = 0f
        p.xfermode = null
        p.style = Paint.Style.FILL
    }

    /**
     * Width in dp of the column when it only holds the badge (no arrows: data off, or not the data SIM): the badge's left
     * edge sits at 0 and nothing is wasted beside it. The badge hangs [overlap] dp over the bars, like in the normal column.
     */
    fun slimCol(label: String, style: Int, stacked: Boolean, adj: OemAdj, density: Float, p: Paint): Float {
        val look = if (style in 1 until DataArt.count) style else DataArt.THUNDER
        val boxed = look == 4 || look == 5 || look == 8 || look == 9
        val bh = BOX_H * density * (if (boxed) 0.50f else 0.55f) * adj.typeSize / 120f
        val bw = DataArt.width(look, label, bh, p) / density
        val overlap = COL_W * (if (stacked) 0.22f else 0.14f) + adj.typeX * OemAdj.UNIT
        return (bw - overlap).coerceIn(2f, COL_W)
    }

    /** Draws the column into (0,0)-(w,h). [label] null = nothing (no mobile data type). Lit arrow = data moving that way. */
    fun draw(c: Canvas, label: String?, down: Boolean, up: Boolean, w: Float, h: Float, color: Int, p: Paint, stacked: Boolean = false, adj: OemAdj = OemAdj(), style: Int = 0, arrows: Boolean = true, dpPx: Float = 0f) {
        if (label == null) return
        // stacked (two SIM rows): the type sits higher and a little further right; single: a little right, close to the bars
        val lift = if (stacked) h * 0.10f else 0f
        // dpPx > 0: [w] may be narrower than the normal column (badge only), the scale comes from the density then
        val dp = if (dpPx > 0f) dpPx else w / COL_W
        val shift = dp * COL_W * (if (stacked) 0.22f else 0.14f)
        val u = OemAdj.UNIT * dp
        p.style = Paint.Style.FILL
        p.xfermode = null
        p.textSkewX = 0f
        p.strokeWidth = 0f
        p.textAlign = Paint.Align.LEFT
        p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        var size = h * 0.46f
        p.textSize = size
        val tw0 = p.measureText(label)
        if (arrows && tw0 > w) { size *= w / tw0; p.textSize = size }
        val base = p.measureText(label)
        val x0 = w - base + shift
        // the person's size for the type
        p.textSize = size * adj.typeSize / 100f
        p.color = color
        // Stock / unknown = the Thunder look (the default), so the type is always a badge
        val look = if (style in 1 until DataArt.count) style else DataArt.THUNDER
        badge(c, look, label, w + shift + adj.typeX * u, h * 0.44f - lift + adj.typeY * u - p.textSize * 0.36f, h, adj, color, p)

        if (!arrows) { p.style = Paint.Style.FILL; return }

        // arrows: two chevrons, lit = data moves that way. The shape is the reference vector (arms 1.155 wide, 1.25 high,
        // stroke 1.0, 1.9 apart), scaled by ONE factor in both directions, so it is never stretched.
        val dim = (color and 0x00FFFFFF) or ((((color ushr 24) * 0.30f).toInt()) shl 24)
        val s = dp * adj.arrowSize / 100f   // 1 vector unit in px
        val cx = x0 + base * 0.36f + adj.arrowX * u
        val yc = h * 0.80f - lift + adj.arrowY * u
        val hw = 1.155f * s
        val baseY = 0.95f * s
        val apexY = 2.20f * s
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = s
        p.color = if (up) color else dim
        path.reset()
        path.moveTo(cx - hw, yc - baseY); path.lineTo(cx, yc - apexY); path.lineTo(cx + hw, yc - baseY)
        c.drawPath(path, p)
        p.color = if (down) color else dim
        path.reset()
        path.moveTo(cx - hw, yc + baseY); path.lineTo(cx, yc + apexY); path.lineTo(cx + hw, yc + baseY)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        p.strokeCap = Paint.Cap.BUTT
        p.strokeWidth = 0f
    }
}
