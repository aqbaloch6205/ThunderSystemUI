package com.thunder.systemui.hook

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v75: the Thunder shade as a SKIN on the stock shade.
 *
 * The old design (v69..v74) was a second window (TYPE_NAVIGATION_BAR_PANEL) that never reached the screen. It is gone.
 * Now the STOCK shade does everything it always did: gestures, gates, fling, window, lock screen, blur, heads-up, scrim.
 * Two small smali hooks only change what is DRAWN:
 *  - `NotificationPanelViewController.setExpandedHeightInternal` -> `ThunderSkin.update(panel, expandedHeight, barState)` -> bridge op `skinUpdate` -> [update].
 *    It adds ONE child ([SkinView], tag "thunder_skin") to the stock `NotificationPanelView` and gives it the stock expansion (0..1).
 *  - `NotificationPanelView.drawChild`: while the skin is on (returned true from [update]) every stock child is not drawn, only the skin view is.
 * The skin is on when: setting `thunder_skin` != 0 (default 1), the bar state is not KEYGUARD (1) and the shade is more than 2 % open
 * (so heads-up and the lock screen stay stock). Any failure = skin off = stock look. Log tag: ThunderSkin.
 *
 * Stage 1 is the LOOK: header, 8 quick tiles, brightness pill, notification card (skeleton rows). Nothing in it is wired yet.
 */
object ThunderSkin {
    private const val TAG = "ThunderSkin"
    const val KEY = "thunder_skin" // Settings.System 0 / 1, default 1
    private const val MIN_OPEN = 0.02f

    private var skin: SkinView? = null
    private var enabledCache = true
    private var observing = false
    private var creating = false
    private var lastOn = false
    private val handler = Handler(Looper.getMainLooper())

    /** Called on every stock expansion step. Returns true = the skin is on (the smali then hides the stock children). */
    fun update(panel: View, expandedHeight: Float, barState: Int): Boolean {
        val ctx = panel.context
        if (!observing) observe(ctx)
        if (!enabledCache) { skin?.visibility = View.GONE; return false }
        val group = panel as? ViewGroup ?: return false
        val s = skin
        if (s == null || s.parent !== group) {
            if (!creating) {
                creating = true
                // never add a view while the stock panel is in a layout pass
                group.post {
                    try {
                        skin?.let { (it.parent as? ViewGroup)?.removeView(it) }
                        val v = SkinView(group.context)
                        group.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        skin = v
                        Log.i(TAG, "skin added to ${group.javaClass.simpleName} ${group.width}x${group.height}")
                    } catch (t: Throwable) {
                        Log.e(TAG, "skin add failed", t)
                    }
                    creating = false
                }
            }
            return false
        }
        val h = group.height.toFloat()
        val f = if (h > 0f) (expandedHeight / h).coerceIn(0f, 1f) else 0f
        val on = barState != 1 && f > MIN_OPEN
        if (on != lastOn) { lastOn = on; Log.d(TAG, "skin on=$on f=$f barState=$barState") }
        if (!on) {
            if (s.visibility != View.INVISIBLE) s.visibility = View.INVISIBLE
            return false
        }
        if (s.visibility != View.VISIBLE) s.visibility = View.VISIBLE
        if (group.getChildAt(group.childCount - 1) !== s) s.bringToFront()
        s.setExpansion(f)
        return true
    }

    private fun observe(ctx: Context) {
        observing = true
        fun read() { enabledCache = try { Settings.System.getInt(ctx.contentResolver, KEY, 1) != 0 } catch (_: Throwable) { true } }
        read()
        try {
            ctx.contentResolver.registerContentObserver(Settings.System.getUriFor(KEY), false, object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) { read() }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "observer failed", t)
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------
    // look
    // ------------------------------------------------------------------------------------------------------------------------------

    private class Pal(night: Boolean) {
        val night = night
        val sheet = if (night) 0xB30D1118.toInt() else 0xB8F2F4F8.toInt()
        val glass = if (night) 0x33FFFFFF else 0x8CFFFFFF.toInt()
        val glassOn = 0xFF2F6BFF.toInt()
        val strokeA = if (night) 0x55FFFFFF else 0xCCFFFFFF.toInt()
        val strokeB = if (night) 0x0DFFFFFF else 0x33FFFFFF
        val text = if (night) 0xFFF4F6FA.toInt() else 0xFF12151C.toInt()
        val sub = if (night) 0xB3F4F6FA.toInt() else 0x9912151C.toInt()
        val bar = if (night) 0x26FFFFFF else 0x1F12151C
    }

    private fun isNight(c: Context) = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** A rounded glass surface: translucent fill + a 1 dp edge light that fades from the top left to the bottom right. */
    private class GlassBox(val pal: Pal, val dens: Float, val radiusDp: Float) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dens }
        private val rect = RectF()
        private val rad = radiusDp * dens
        var color = pal.glass
        fun layout(l: Float, t: Float, r: Float, b: Float) {
            rect.set(l + dens / 2, t + dens / 2, r - dens / 2, b - dens / 2)
            edge.shader = LinearGradient(l, t, r, b, pal.strokeA, pal.strokeB, Shader.TileMode.CLAMP)
        }
        fun draw(c: Canvas) {
            fill.color = color
            val r = minOf(rad, rect.width() / 2f, rect.height() / 2f)
            c.drawRoundRect(rect, r, r, fill)
            c.drawRoundRect(rect, r, r, edge)
        }
    }

    /** Line icons on a 24 unit grid, drawn with a stroke paint. */
    private object Glyph {
        const val WIFI = 0; const val BT = 1; const val DATA = 2; const val TORCH = 3; const val ROTATE = 4
        const val PLANE = 5; const val MOON = 6; const val SAVER = 7; const val SUN = 8; const val GEAR = 9; const val PENCIL = 10
        private val path = Path()
        private val tmp = Path()
        private val oval = RectF()

        fun draw(c: Canvas, id: Int, cx: Float, cy: Float, size: Float, p: Paint) {
            val s = size / 24f
            c.save()
            c.translate(cx - size / 2f, cy - size / 2f)
            c.scale(s, s)
            val old = p.strokeWidth
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.9f
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            when (id) {
                WIFI -> {
                    for (r in floatArrayOf(4.2f, 8.2f, 12.2f)) { oval.set(12f - r, 18f - r, 12f + r, 18f + r); c.drawArc(oval, 227f, 86f, false, p) }
                    p.style = Paint.Style.FILL; c.drawCircle(12f, 18.2f, 1.5f, p)
                }
                BT -> { path.reset(); path.moveTo(7f, 8f); path.lineTo(17f, 16f); path.lineTo(12f, 20.5f); path.lineTo(12f, 3.5f); path.lineTo(17f, 8f); path.lineTo(7f, 16f); c.drawPath(path, p) }
                DATA -> {
                    c.drawLine(8f, 19f, 8f, 6f, p); c.drawLine(4.6f, 9.4f, 8f, 6f, p); c.drawLine(11.4f, 9.4f, 8f, 6f, p)
                    c.drawLine(16f, 5f, 16f, 18f, p); c.drawLine(12.6f, 14.6f, 16f, 18f, p); c.drawLine(19.4f, 14.6f, 16f, 18f, p)
                }
                TORCH -> { path.reset(); path.moveTo(13.5f, 2.8f); path.lineTo(6.2f, 13.4f); path.lineTo(11.6f, 13.4f); path.lineTo(10.5f, 21.2f); path.lineTo(17.8f, 10.6f); path.lineTo(12.4f, 10.6f); path.close(); c.drawPath(path, p) }
                ROTATE -> {
                    oval.set(5f, 5f, 19f, 19f); c.drawArc(oval, -50f, 260f, false, p)
                    c.drawLine(5.9f, 8.5f, 5.8f, 4.1f, p); c.drawLine(5.9f, 8.5f, 10.3f, 9.3f, p)
                }
                PLANE -> {
                    path.reset(); path.moveTo(12f, 2.8f); path.cubicTo(13f, 2.8f, 13.7f, 3.6f, 13.7f, 4.7f); path.lineTo(13.7f, 9f); path.lineTo(21f, 13.4f)
                    path.lineTo(21f, 15.4f); path.lineTo(13.7f, 13.3f); path.lineTo(13.7f, 18f); path.lineTo(16f, 19.8f); path.lineTo(16f, 21.2f); path.lineTo(12f, 20.2f)
                    path.lineTo(8f, 21.2f); path.lineTo(8f, 19.8f); path.lineTo(10.3f, 18f); path.lineTo(10.3f, 13.3f); path.lineTo(3f, 15.4f); path.lineTo(3f, 13.4f)
                    path.lineTo(10.3f, 9f); path.lineTo(10.3f, 4.7f); path.cubicTo(10.3f, 3.6f, 11f, 2.8f, 12f, 2.8f); path.close(); c.drawPath(path, p)
                }
                MOON -> {
                    path.reset(); path.addCircle(11f, 12.5f, 8f, Path.Direction.CW)
                    tmp.reset(); tmp.addCircle(15.6f, 9.2f, 7f, Path.Direction.CW)
                    path.op(tmp, Path.Op.DIFFERENCE); c.drawPath(path, p)
                }
                SAVER -> {
                    oval.set(7f, 5f, 17f, 21f); c.drawRoundRect(oval, 2.4f, 2.4f, p); c.drawLine(10f, 3f, 14f, 3f, p)
                    c.drawLine(12f, 10.2f, 12f, 16.2f, p); c.drawLine(9f, 13.2f, 15f, 13.2f, p)
                }
                SUN -> {
                    c.drawCircle(12f, 12f, 4f, p)
                    for (i in 0 until 8) {
                        val a = Math.toRadians(i * 45.0)
                        val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
                        c.drawLine(12f + ca * 7.2f, 12f + sa * 7.2f, 12f + ca * 9.6f, 12f + sa * 9.6f, p)
                    }
                }
                GEAR -> {
                    c.drawCircle(12f, 12f, 6.3f, p); c.drawCircle(12f, 12f, 2.5f, p)
                    for (i in 0 until 8) {
                        val a = Math.toRadians(i * 45.0)
                        val ca = Math.cos(a).toFloat(); val sa = Math.sin(a).toFloat()
                        c.drawLine(12f + ca * 6.3f, 12f + sa * 6.3f, 12f + ca * 9.2f, 12f + sa * 9.2f, p)
                    }
                }
                PENCIL -> {
                    path.reset(); path.moveTo(5f, 19.2f); path.lineTo(5.7f, 15.3f); path.lineTo(15.6f, 5.4f); path.lineTo(18.6f, 8.4f); path.lineTo(8.7f, 18.3f); path.close()
                    c.drawPath(path, p); c.drawLine(13.4f, 7.6f, 16.4f, 10.6f, p)
                }
            }
            p.strokeWidth = old
            c.restore()
        }
    }

    private fun face(medium: Boolean) = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    // ---- the four sections ----

    private class HeaderView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 22f * sp; typeface = face(true) }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 13f * sp; typeface = face(false) }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text }
        private val a = GlassBox(pal, d, 20f)
        private val b = GlassBox(pal, d, 20f)
        private val day = SimpleDateFormat("EEEE", Locale.getDefault())
        private val date = SimpleDateFormat("d MMMM", Locale.getDefault())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val s = 40f * d
            val t = (h - s) / 2f
            b.layout(w - s, t, w.toFloat(), t + s)
            a.layout(w - 2 * s - 10f * d, t, w - s - 10f * d, t + s)
        }
        override fun onDraw(c: Canvas) {
            val now = Date()
            c.drawText(day.format(now), 0f, height / 2f - 1f * d, text)
            c.drawText(date.format(now), 0f, height / 2f + 17f * d, sub)
            a.draw(c); b.draw(c)
            val s = 40f * d
            Glyph.draw(c, Glyph.PENCIL, width - s - 10f * d - s / 2f, height / 2f, 20f * d, ink)
            Glyph.draw(c, Glyph.GEAR, width - s / 2f, height / 2f, 21f * d, ink)
        }
    }

    private class TilesView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * sp; typeface = face(false); textAlign = Paint.Align.CENTER }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val names = arrayOf("Wi-Fi", "Bluetooth", "Mobile data", "Torch", "Auto-rotate", "Airplane", "Do not disturb", "Battery saver")
        private val icons = intArrayOf(Glyph.WIFI, Glyph.BT, Glyph.DATA, Glyph.TORCH, Glyph.ROTATE, Glyph.PLANE, Glyph.MOON, Glyph.SAVER)
        private val on = booleanArrayOf(true, true, true, false, true, false, false, false)
        private val boxes = Array(8) { GlassBox(pal, d, 22f) }
        private var tile = 0f
        private val gap = 12f * d
        private val labelH = 26f * d

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            tile = (w - 3 * gap) / 4f
            setMeasuredDimension(w, (2 * tile + 2 * labelH + gap).toInt())
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            for (i in 0 until 8) {
                val x = (i % 4) * (tile + gap)
                val y = (i / 4) * (tile + labelH + gap)
                boxes[i].layout(x, y, x + tile, y + tile)
            }
        }
        override fun onDraw(c: Canvas) {
            for (i in 0 until 8) {
                val x = (i % 4) * (tile + gap)
                val y = (i / 4) * (tile + labelH + gap)
                boxes[i].color = if (on[i]) pal.glassOn else pal.glass
                boxes[i].draw(c)
                ink.color = if (on[i]) 0xFFFFFFFF.toInt() else pal.text
                Glyph.draw(c, icons[i], x + tile / 2f, y + tile / 2f, tile * 0.42f, ink)
                label.color = if (on[i]) pal.text else pal.sub
                c.drawText(names[i], x + tile / 2f, y + tile + 16f * d, label)
            }
        }
    }

    private class SliderView(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val box = GlassBox(pal, d, 28f)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var value = 0.62f
        init {
            try {
                val v = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 160)
                value = (v / 255f).coerceIn(0.04f, 1f)
            } catch (_: Throwable) {}
        }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (56f * d).toInt())
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = box.layout(0f, 0f, w.toFloat(), h.toFloat())
        override fun onDraw(c: Canvas) {
            box.draw(c)
            val w = width.toFloat(); val h = height.toFloat()
            val r = h / 2f
            val fw = (r * 2f + (w - r * 2f) * value)
            c.save()
            rect.set(0f, 0f, w, h); val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
            c.clipPath(clip)
            fill.color = if (pal.night) 0xFFEAF0FF.toInt() else 0xFFFFFFFF.toInt()
            rect.set(0f, 0f, fw, h); c.drawRoundRect(rect, r, r, fill)
            c.restore()
            ink.color = 0xFF2A2F3A.toInt()
            Glyph.draw(c, Glyph.SUN, 28f * d, h / 2f, 22f * d, ink)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
            }
            value = ((e.x - height / 2f) / (width - height)).coerceIn(0.04f, 1f)
            invalidate()
            return true // stage 1: look only, the value is not written to the system yet
        }
    }

    private class NotifCard(ctx: Context, private val pal: Pal) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity
        private val box = GlassBox(pal, d, 28f)
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.text; textSize = 17f * sp; typeface = face(true) }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sub; textSize = 12f * sp; typeface = face(true); textAlign = Paint.Align.CENTER }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bar }
        private val chipBox = GlassBox(pal, d, 14f)
        private val rect = RectF()
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            box.layout(0f, 0f, w.toFloat(), h.toFloat())
            chipBox.layout(w - 96f * d, 14f * d, w - 16f * d, 14f * d + 28f * d)
        }
        override fun onDraw(c: Canvas) {
            box.draw(c)
            c.drawText("Notifications", 20f * d, 33f * d, title)
            chipBox.draw(c)
            c.drawText("Clear all", width - 56f * d, 33f * d, chip)
            var y = 62f * d
            val rowH = 64f * d
            var i = 0
            while (y + rowH < height - 8f * d && i < 4) {
                c.drawCircle(38f * d, y + 26f * d, 18f * d, bar)
                rect.set(70f * d, y + 12f * d, width - (90f + (i % 2) * 40f) * d, y + 22f * d); c.drawRoundRect(rect, 5f * d, 5f * d, bar)
                rect.set(70f * d, y + 30f * d, width - (50f + (i % 3) * 30f) * d, y + 40f * d); c.drawRoundRect(rect, 5f * d, 5f * d, bar)
                y += rowH; i++
            }
        }
    }

    // ---- the skin ----

    private class SkinView(ctx: Context) : FrameLayout(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private val pal = Pal(isNight(ctx))
        private val sheet = object : FrameLayout(ctx) {
            private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
            private val handle = Paint(Paint.ANTI_ALIAS_FLAG)
            private val path = Path()
            private val rect = RectF()
            override fun onDraw(c: Canvas) {
                val r = 34f * d
                bg.color = pal.sheet
                path.reset(); rect.set(0f, -r, width.toFloat(), height.toFloat())
                path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                c.drawPath(path, bg)
                line.shader = LinearGradient(0f, height - r, 0f, height.toFloat(), pal.strokeB, pal.strokeA, Shader.TileMode.CLAMP)
                rect.set(d / 2, -r, width - d / 2, height - d / 2)
                path.reset(); path.addRoundRect(rect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
                c.drawPath(path, line)
                handle.color = pal.sub
                rect.set(width / 2f - 18f * d, height - 14f * d, width / 2f + 18f * d, height - 10f * d)
                c.drawRoundRect(rect, 2f * d, 2f * d, handle)
            }
        }
        private val content = LinearLayout(ctx)
        private val parts = ArrayList<View>()

        init {
            tag = "thunder_skin"
            isClickable = true
            sheet.setWillNotDraw(false)
            addView(sheet, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val sbId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (sbId > 0) ctx.resources.getDimensionPixelSize(sbId) else (28 * d).toInt()
            val side = (18 * d).toInt()
            content.orientation = LinearLayout.VERTICAL
            content.setPadding(side, sb + (6 * d).toInt(), side, (28 * d).toInt())
            sheet.addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fun add(v: View, h: Int, top: Float) {
                parts.add(v)
                content.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply { topMargin = (top * d).toInt() })
            }
            add(HeaderView(ctx, pal), (56 * d).toInt(), 0f)
            add(TilesView(ctx, pal), ViewGroup.LayoutParams.WRAP_CONTENT, 10f)
            add(SliderView(ctx, pal), ViewGroup.LayoutParams.WRAP_CONTENT, 6f)
            val n = NotifCard(ctx, pal)
            parts.add(n)
            content.addView(n, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = (16 * d).toInt() })
            setExpansion(0f)
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            // colours are fixed per instance: a theme change drops this skin and the next stock update builds a fresh one
            (parent as? ViewGroup)?.post { (parent as? ViewGroup)?.removeView(this) }
        }

        private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

        fun setExpansion(f: Float) {
            val h = if (height > 0) height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
            sheet.translationY = -(1f - f) * h
            content.translationY = (1f - f) * h * 0.10f
            for ((i, v) in parts.withIndex()) {
                val a = smooth((f - 0.22f - 0.09f * i) / 0.4f)
                v.alpha = a
                v.translationY = (1f - a) * 16f * d
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean = true
    }
}
