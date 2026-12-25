package com.thunder.systemui.hook

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.os.BatteryManager
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Draws every charging animation style. Used by the SystemUI overlay (ChargeAnim) and by the app preview. */
internal class ChargeArt(ctx: Context, val style: Int) {
    companion object {
        const val KEY_ON = "thunder_charge_anim"       // 0 / 1, default 1
        const val KEY_STYLE = "thunder_charge_style"   // index in NAMES, ids are append only
        const val PARTICLES = 0
        val NAMES = arrayOf("Particles", "", "", "", "", "", "", "", "", "", "", "", "Chai", "", "Rocket", "", "", "", "", "", "",
            "Vortex", "Prism", "Toxic drip", "Gulu", "Eclipse",
            "Thunderstrike", "Big type", "Living sky", "Energy balls")
        /** Removed styles keep their ids (blank name) and fall back to Particles. */
        fun valid(id: Int) = if (NAMES.getOrNull(id).isNullOrEmpty()) PARTICLES else id
    }

    private class Bit(val tx: Float, val ty: Float, val mx: Float, val my: Float, val delay: Float, val group: Int)

    private val d = ctx.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var bits = emptyList<Bit>()
    private var buffers = Array(3) { FloatArray(0) }
    private val edgeL = Path()
    private val edgeR = Path()
    private val piece = Path()
    private val shape = Path()
    private val box = RectF()
    private var width = 0
    private var height = 0
    private val battery = ctx.getSystemService(BatteryManager::class.java)
    private val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    private val color = if (level < 20) 0xFFFF4D6A.toInt() else if (level < 80) 0xFF5CE1FF.toInt() else 0xFF4DFFB4.toInt()
    private val wireless = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_WIRELESS
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    /** Fixed random numbers, so a particle keeps its lane from frame to frame. */
    private val seed = Random(11).let { r -> FloatArray(400) { r.nextFloat() } }

    private fun fade(c: Int, a: Float) = (c and 0xFFFFFF) or ((255 * a.coerceIn(0f, 1f)).toInt() shl 24)
    private fun ease(v: Float) = v.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private fun line(width: Float, c: Int) { p.style = Paint.Style.STROKE; p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND; p.color = c }
    private fun fill(c: Int) { p.style = Paint.Style.FILL; p.color = c }

    private fun digits(size: Float) {
        p.textSize = size; p.textAlign = Paint.Align.CENTER
        p.typeface = medium
    }

    /** The particles' targets are the lit pixels of the percentage itself; also builds the two edge light paths. */
    fun layout(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (w == width && h == height)) return
        width = w; height = h
        if (style != PARTICLES) return
        val size = minOf(w * 0.34f, h * 0.2f)
        val cy = h * 0.43f
        val bmp = Bitmap.createBitmap(w, (size * 1.4f).toInt(), Bitmap.Config.ALPHA_8)
        digits(size); p.style = Paint.Style.FILL; p.color = Color.WHITE
        Canvas(bmp).drawText("$level%", w / 2f, size, p)
        val step = maxOf(3, (size / 46).toInt())
        val rnd = Random(7)
        val out = ArrayList<Bit>()
        for (y in 0 until bmp.height step step) for (x in 0 until w step step) if (Color.alpha(bmp.getPixel(x, y)) > 128)
            out.add(Bit(x.toFloat(), cy + size * 0.36f - size + y, rnd.nextFloat() * w, cy + (rnd.nextFloat() - 0.2f) * h * 0.55f,
                rnd.nextFloat() * 0.6f, rnd.nextInt(3)))
        bmp.recycle()
        bits = out
        buffers = Array(3) { g -> FloatArray(2 * out.count { it.group == g }) }
        val r = 40 * d
        for ((path, x) in listOf(edgeL to 0f, edgeR to w.toFloat())) {
            val dir = if (x == 0f) 1 else -1
            path.reset(); path.moveTo(w / 2f, h.toFloat()); path.lineTo(x + dir * r, h.toFloat())
            path.quadTo(x, h.toFloat(), x, h - r); path.lineTo(x, r); path.quadTo(x, 0f, x + dir * r, 0f); path.lineTo(w / 2f, 0f)
        }
    }

    private fun text(c: Canvas, s: String, y: Float, sp: Float, a: Float, spacing: Float) {
        fill(fade(Color.WHITE, a))
        p.textSize = sp * d; p.textAlign = Paint.Align.CENTER; p.letterSpacing = spacing
        p.typeface = light
        c.drawText(s, width / 2f, y, p)
        p.letterSpacing = 0f
    }

    /** t = seconds since plug-in, out = 0..1 while closing. The background is drawn by the caller. */
    fun draw(c: Canvas, t: Float, out: Float) {
        if (width <= 0) return
        val stay = 1f - ease(out * 1.6f)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h * 0.43f
        val size = minOf(w * 0.34f, h * 0.2f)
        val r = minOf(w * 0.36f, h * 0.2f)
        // a soft shade behind the number keeps it readable over bright wallpapers
        fill(Color.BLACK)
        p.shader = RadialGradient(cx, cy, w * 0.75f, fade(0x000000, 0.45f * ease(t / 0.45f) * (1f - ease(out))), 0, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, w * 0.75f, p)
        p.shader = null

        var foot = r
        when (style) {
            12 -> chai(c, t, stay, cx, cy, r)
            14 -> rocket(c, t, stay, cx, cy, r)
            21 -> vortex(c, t, stay, cx, cy, r)
            22 -> prism(c, t, stay, cx, cy, r)
            23 -> drip(c, t, stay, cx, cy, r)
            24 -> gulu(c, t, stay, cx, cy, r)
            25 -> eclipse(c, t, stay, cx, cy, r)
            26 -> strike(c, t, stay, cx, cy, r)
            27 -> bigType(c, t, stay, cx, cy)
            28 -> sky(c, t, stay, cx, cy, size)
            29 -> balls(c, t, stay, cx, cy, r)
            else -> foot = particles(c, t, out, stay, w, h, cx, cy, size)
        }

        val label = ease((t - (if (style == PARTICLES) 2f else 0.8f)) / 0.5f) * stay
        val rise = (1f - label) * 14 * d
        text(c, if (level == 100) "FULLY CHARGED" else if (wireless) "WIRELESS CHARGING" else "CHARGING", cy + foot + 58 * d + rise, 15f, label, 0.35f)
        val rest = try { battery.computeChargeTimeRemaining() } catch (_: Throwable) { -1L }
        if (rest > 0) {
            val min = rest / 60000
            text(c, (if (min >= 60) "${min / 60} h " else "") + "${min % 60} min until full", cy + foot + 84 * d + rise, 13f, 0.55f * label, 0.02f)
        }
    }

    /** The original style. Returns how far below the centre the label starts. */
    private fun particles(c: Canvas, t: Float, out: Float, stay: Float, w: Float, h: Float, cx: Float, cy: Float, size: Float): Float {
        // two comets of light leave the port and race round the screen edges
        val head = ease(t / 1.3f)
        for (path in listOf(edgeL, edgeR)) {
            val m = PathMeasure(path, false)
            piece.reset(); m.getSegment(0f, m.length * head, piece, true)
            line(3 * d, fade(color, 0.22f * stay)); c.drawPath(piece, p)
            piece.reset(); m.getSegment(m.length * maxOf(0f, head - 0.25f), m.length * head, piece, true)
            val a = (1f - ease((t - 1.1f) / 0.5f)) * stay
            line(14 * d, fade(color, 0.3f * a)); c.drawPath(piece, p)
            line(3 * d, fade(Color.WHITE, a)); c.drawPath(piece, p)
        }

        // particles: port -> swarm -> digits, and on exit -> the status bar battery
        val index = IntArray(3)
        val solid = ease((t - 1.6f) / 0.4f)
        for (b in bits) {
            val k = ease((t - 0.25f - b.delay) / 1.0f)
            val u = 1f - k
            var x = u * u * cx + 2 * u * k * b.mx + k * k * b.tx
            var y = u * u * h + 2 * u * k * b.my + k * k * b.ty
            val e = ease(out * 1.5f - b.delay * 0.8f)
            x += (w - 44 * d - x) * e
            y += (20 * d - y) * e * e
            val buf = buffers[b.group]
            buf[index[b.group]++] = x; buf[index[b.group]++] = y
        }
        for (g in 0..2) {
            val tone = if (g == 0) Color.WHITE else color
            val alpha = if (out > 0f) 1f - ease((out - 0.8f) * 5f) else 1f - solid * 0.85f
            line((1.6f + g * 0.5f) * d, fade(tone, alpha * ease(t / 0.3f)))
            c.drawPoints(buffers[g], p)
        }

        // the number turns solid, then a light sweeps across it
        val a = solid * stay
        if (a > 0f) {
            digits(size); p.style = Paint.Style.FILL; p.color = fade(Color.WHITE, a)
            val sweep = -w * 0.5f + ((t - 2f) / 1.1f).coerceIn(0f, 1f) * w * 2f
            p.shader = LinearGradient(sweep, 0f, sweep + w * 0.28f, size * 0.5f,
                intArrayOf(Color.WHITE, color, Color.WHITE), null, Shader.TileMode.CLAMP)
            c.drawText("$level%", cx, cy + size * 0.36f, p)
            p.shader = null
        }
        // shockwave at the moment it locks
        val wave = (t - 1.65f) / 0.8f
        if (wave > 0f && wave < 1f) { line(2 * d, fade(color, (1f - wave) * stay)); c.drawCircle(cx, cy, size + wave * w, p) }
        // 72 ticks light up to the level
        val radius = minOf(w * 0.43f, size * 1.55f) * (1f + 0.25f * ease(out))
        val lit = 72 * level / 100f * ease((t - 1.5f) / 1.4f)
        for (i in 0 until 72) {
            val on = i < lit
            val tip = on && i + 1 >= lit
            c.save(); c.rotate(i * 5f, cx, cy)
            line((if (on) 2.6f else 1.2f) * d, fade(if (tip) Color.WHITE else if (on) color else Color.WHITE, (if (on) 1f else 0.14f) * ease((t - 1.2f - i * 0.006f) / 0.3f) * stay))
            c.drawLine(cx, cy - radius, cx, cy - radius - (if (tip) 18 else 10) * d, p)
            c.restore()
        }

        return radius
    }

    /** The percentage counting up from 0, centred on y. */
    private fun number(c: Canvas, t: Float, a: Float, x: Float, y: Float, size: Float) {
        fill(fade(Color.WHITE, a * ease(t / 0.4f)))
        digits(size)
        c.drawText("${(level * ease((t - 0.2f) / 1.4f) + 0.5f).toInt()}%", x, y + size * 0.36f, p)
    }

    private fun filled(t: Float) = level / 100f * ease((t - 0.3f) / 1.6f)












    /** A cup of chai that fills up to the battery level. */
    private fun chai(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val half = r * 0.6f
        val top = cy - r * 0.3f
        val bottom = cy + r * 0.85f
        line(9 * d, fade(Color.WHITE, 0.85f * stay))
        box.set(cx + half * 0.6f, top + r * 0.15f, cx + half * 1.55f, top + r * 0.75f); c.drawArc(box, -90f, 180f, false, p)
        shape.reset(); box.set(cx - half, top - half, cx + half, bottom)
        shape.addRoundRect(box, floatArrayOf(0f, 0f, 0f, 0f, half * 0.7f, half * 0.7f, half * 0.7f, half * 0.7f), Path.Direction.CW)
        c.save(); c.clipPath(shape); c.clipRect(cx - half, top, cx + half, bottom)
        fill(fade(0xFFFFFF, 0.12f * stay)); c.drawRect(cx - half, top, cx + half, bottom, p)
        val y = bottom - (bottom - top) * filled(t)
        fill(fade(0xFFC47A3D.toInt(), stay)); c.drawRect(cx - half, y, cx + half, bottom, p)
        fill(fade(0xFFF0C28A.toInt(), stay)); c.drawRect(cx - half, y, cx + half, y + 7 * d, p)
        c.restore()
        line(3 * d, fade(Color.WHITE, 0.9f * stay)); c.drawLine(cx - half, top, cx + half, top, p)
        for (i in -1..1) {
            shape.reset()
            for (j in 0..20) {
                val u = j / 20f
                val x = cx + i * half * 0.5f + sin(u * 8f - t * 4f + i) * 8 * d * u
                if (j == 0) shape.moveTo(x, top - 10 * d) else shape.lineTo(x, top - 10 * d - u * r * 0.6f)
            }
            line(4 * d, fade(Color.WHITE, 0.35f * stay * ease(t / 1f))); c.drawPath(shape, p)
        }
        number(c, t, stay, cx, cy + r * 0.3f, r * 0.34f)
    }


    /** The rocket climbs as high as the battery is full. */
    private fun rocket(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val h = height.toFloat()
        for (i in 0 until 60) {
            val y = ((seed[i] + t * (0.15f + seed[i + 60] * 0.4f)) % 1f) * h
            val x = seed[i + 120] * width
            line(2 * d, fade(Color.WHITE, 0.6f * stay)); c.drawLine(x, y, x, y + 14 * d * seed[i + 180], p)
        }
        val s = r * 0.2f
        val y = cy + r * 0.6f - r * 1.2f * filled(t) + sin(t * 9f) * 2 * d
        val flick = 1f + 0.3f * sin(t * 30f)
        for ((tone, len) in listOf(0xFFFF5A1F.toInt() to 2.4f, 0xFFFFD23F.toInt() to 1.4f)) {
            shape.reset(); shape.moveTo(cx - s * 0.4f, y + s); shape.lineTo(cx, y + s + s * len * flick); shape.lineTo(cx + s * 0.4f, y + s); shape.close()
            fill(fade(tone, stay)); c.drawPath(shape, p)
        }
        shape.reset(); shape.moveTo(cx - s * 0.5f, y); shape.lineTo(cx - s, y + s * 1.2f); shape.lineTo(cx + s, y + s * 1.2f); shape.lineTo(cx + s * 0.5f, y); shape.close()
        fill(fade(0xFFFF3B5C.toInt(), stay)); c.drawPath(shape, p)
        shape.reset(); shape.moveTo(cx, y - s * 1.8f)
        shape.quadTo(cx + s, y - s * 0.6f, cx + s * 0.55f, y + s); shape.lineTo(cx - s * 0.55f, y + s)
        shape.quadTo(cx - s, y - s * 0.6f, cx, y - s * 1.8f); shape.close()
        fill(fade(Color.WHITE, stay)); c.drawPath(shape, p)
        fill(fade(0xFF2EC5FF.toInt(), stay)); c.drawCircle(cx, y - s * 0.35f, s * 0.26f, p)
        number(c, t, stay, cx, cy + r, r * 0.3f)
    }

    /** Thunder's signature: one bolt hits the number, then the ring stays charged. */
    private fun strike(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val blue = 0xFF8FB8FF.toInt()
        val hit = ease(t / 0.25f)
        // a single soft flash, never a repeating one
        if (t in 0.25f..0.6f) c.drawColor(fade(Color.WHITE, 0.22f * (1f - (t - 0.25f) / 0.35f) * stay))
        val step = (t * 10f).toInt()
        fun jag(x0: Float, y0: Float, x1: Float, y1: Float, n: Int, amp: Float, key: Int) {
            piece.reset(); piece.moveTo(x0, y0)
            for (i in 1..n) {
                val u = i / n.toFloat()
                val off = if (i == n) 0f else (seed[(key + i * 7) % 400] - 0.5f) * amp
                piece.lineTo(x0 + (x1 - x0) * u + off, y0 + (y1 - y0) * u + off * 0.4f)
            }
        }
        val a = (1f - ease((t - 0.7f) / 0.5f)) * stay
        jag(cx, 0f, cx, (cy - r) * hit, 14, 60 * d, step * 13)
        line(16 * d, fade(blue, 0.25f * a)); c.drawPath(piece, p)
        line(3 * d, fade(Color.WHITE, a)); c.drawPath(piece, p)
        val on = ease((t - 0.3f) / 0.4f) * stay
        box.set(cx - r, cy - r, cx + r, cy + r)
        line(2 * d, fade(Color.WHITE, 0.14f * on)); c.drawCircle(cx, cy, r, p)
        line(14 * d, fade(blue, 0.22f * on)); c.drawArc(box, -90f, 360f * filled(t), false, p)
        line(4 * d, fade(Color.WHITE, on)); c.drawArc(box, -90f, 360f * filled(t), false, p)
        for (k in 0 until 3) {
            val from = seed[(step / 2 * 11 + k * 97) % 400] * 2f * PI.toFloat()
            jag(cx + cos(from) * r, cy + sin(from) * r, cx + cos(from + 0.6f) * r, cy + sin(from + 0.6f) * r, 7, 22 * d, step + k * 31)
            line(1.5f * d, fade(blue, on)); c.drawPath(piece, p)
        }
        number(c, t, stay, cx, cy, r * 0.56f)
    }

    /** Huge digits that fill up like a glass. */
    private fun bigType(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float) {
        val s = minOf(width * 0.5f, height * 0.25f)
        val text = "$level"
        p.textSize = s; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        shape.reset(); p.getTextPath(text, 0, text.length, cx, cy + s * 0.36f, shape)
        fill(fade(Color.WHITE, 0.14f * stay)); c.drawPath(shape, p)
        c.save(); c.clipPath(shape)
        val top = cy + s * 0.36f - s * 0.74f * filled(t)
        piece.reset(); piece.moveTo(0f, cy + s)
        for (i in 0..40) piece.lineTo(width * i / 40f, top + sin(i * 0.45f + t * 3f) * 6 * d)
        piece.lineTo(width.toFloat(), cy + s); piece.close()
        fill(fade(color, stay)); c.drawPath(piece, p)
        c.restore()
    }

    /** The sky follows the clock: sun by day, moon and stars by night. The hills are the battery. */
    private fun sky(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = java.util.Calendar.getInstance()
        val hour = now.get(java.util.Calendar.HOUR_OF_DAY) + now.get(java.util.Calendar.MINUTE) / 60f
        val night = hour < 6f || hour >= 19f
        val dusk = !night && (hour < 8f || hour >= 17f)
        val top = if (night) 0xFF070B24.toInt() else if (dusk) 0xFF3B2A6B.toInt() else 0xFF1668C7.toInt()
        val low = if (night) 0xFF23386B.toInt() else if (dusk) 0xFFFF8A5B.toInt() else 0xFF8FD3FF.toInt()
        val a = stay * ease(t / 0.6f)
        fill(Color.WHITE)
        p.shader = LinearGradient(0f, 0f, 0f, h, fade(top, a), fade(low, a), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        if (night) for (i in 0 until 60) {
            fill(fade(Color.WHITE, (0.4f + 0.4f * sin(t * 3f + i)) * a)); c.drawCircle(seed[i] * w, seed[i + 60] * h * 0.6f, 1.5f * d, p)
        }
        val day = if (night) ((hour + 5f) % 24f) / 11f else (hour - 6f) / 13f
        val x = w * (0.12f + 0.76f * day.coerceIn(0f, 1f))
        val y = h * (0.24f - 0.12f * sin(day.coerceIn(0f, 1f) * PI.toFloat()))
        val orb = if (night) 0xFFEAF0FF.toInt() else 0xFFFFD76A.toInt()
        fill(fade(orb, 0.25f * a)); c.drawCircle(x, y, 38 * d, p)
        fill(fade(orb, a)); c.drawCircle(x, y, 22 * d, p)
        val ground = h - h * 0.4f * filled(t)
        for (k in 0..1) {
            shape.reset(); shape.moveTo(0f, h)
            for (i in 0..32) shape.lineTo(w * i / 32f, ground + k * 34 * d + sin(i * 0.22f + k * 2.5f) * 22 * d)
            shape.lineTo(w, h); shape.close()
            fill(fade(if (k == 0) 0xFF1F6B57.toInt() else 0xFF0F3D35.toInt(), a)); c.drawPath(shape, p)
        }
        number(c, t, stay, cx, cy, size)
    }

    /** Balls drop into a jar and bounce; each one is 2% of battery. */
    private fun balls(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val rad = r * 0.11f
        val floor = cy + r
        val tones = intArrayOf(0xFF5CE1FF.toInt(), 0xFF7C8CFF.toInt(), 0xFF4DFFB4.toInt())
        line(3 * d, fade(Color.WHITE, 0.5f * stay))
        val half = rad * 7.4f
        c.drawLine(cx - half, floor - rad * 15f, cx - half, floor, p)
        c.drawLine(cx - half, floor, cx + half, floor, p)
        c.drawLine(cx + half, floor, cx + half, floor - rad * 15f, p)
        for (i in 0 until level / 2) {
            val pair = i / 13
            val n = i % 13
            val upper = n >= 7
            val x = cx - rad * 6f + (if (upper) (n - 7) * 2f + 1f else n * 2f) * rad
            val rest = floor - rad - (pair * 2 + if (upper) 1 else 0) * rad * 1.75f
            val k = ((t - i * 0.03f) / 0.6f).coerceIn(0f, 1f)
            if (k == 0f) continue
            val fall = if (k < 0.7f) (k / 0.7f) * (k / 0.7f) else 1f - 0.08f * sin((k - 0.7f) / 0.3f * PI.toFloat())
            val y = cy - r * 2f + (rest - (cy - r * 2f)) * fall
            fill(fade(tones[i % 3], stay)); c.drawCircle(x, y, rad * 0.94f, p)
            fill(fade(Color.WHITE, 0.55f * stay)); c.drawCircle(x - rad * 0.3f, y - rad * 0.3f, rad * 0.2f, p)
        }
        number(c, t, stay, cx, cy - r * 1.25f, r * 0.45f)
    }

    /** Ribbons of plasma spiral in and settle into a ring. */
    private fun vortex(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val tones = intArrayOf(0xFF1E6BFF.toInt(), 0xFF35D6FF.toInt(), 0xFF8A5CFF.toInt(), Color.WHITE)
        val open = 1f + 0.8f * (1f - ease(t / 1.2f))
        for (i in 0 until 16) {
            val rr = r * (0.86f + seed[i] * 0.26f) * open
            val dx = (seed[i + 20] - 0.5f) * r * 0.12f
            val dy = (seed[i + 40] - 0.5f) * r * 0.12f
            box.set(cx - rr + dx, cy - rr + dy, cx + rr + dx, cy + rr + dy)
            val start = seed[i + 60] * 360f + t * (90f + seed[i + 80] * 160f)
            val tone = tones[i % 4]
            for (k in 0 until 8) {
                line((1f + (8 - k) * 0.7f) * d, fade(tone, (1f - k / 8f) * 0.75f * stay * ease(t / 0.4f)))
                c.drawArc(box, start - k * 11f, -11f, false, p)
            }
        }
        number(c, t, stay, cx, cy, r * 0.5f)
    }

    /** A wobbling soap-glass ring with rainbow edges and glitter inside. */
    private fun prism(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val rainbow = SweepGradient(cx, cy, intArrayOf(0xFFFF9AD5.toInt(), 0xFFFFE29A.toInt(), 0xFF9AFFD0.toInt(), 0xFF9AC8FF.toInt(), 0xFFD3A0FF.toInt(), 0xFFFF9AD5.toInt()), null)
        val turn = Matrix().apply { setRotate(t * 60f, cx, cy) }
        rainbow.setLocalMatrix(turn)
        for ((wide, a) in listOf(22f to 0.18f, 9f to 0.45f, 3f to 1f)) {
            line(wide * d, fade(Color.WHITE, a * stay * ease(t / 0.5f)))
            p.shader = rainbow
            val wob = r * 0.025f * sin(t * 3f)
            box.set(cx - r - wob, cy - r + wob, cx + r + wob, cy + r - wob); c.drawOval(box, p)
            p.shader = null
        }
        for (i in 0 until 55) {
            val angle = seed[i] * 2f * PI.toFloat() + t * 0.15f
            val far = r * 0.93f * kotlin.math.sqrt(seed[i + 60])
            fill(fade(Color.WHITE, (0.5f + 0.5f * sin(t * 4f + i)) * 0.8f * stay))
            c.drawCircle(cx + cos(angle) * far, cy + sin(angle) * far, (0.7f + seed[i + 120] * 1.6f) * d, p)
        }
        number(c, t, stay, cx, cy, r * 0.55f)
    }

    /** A neon slime ring that drips, with lightning climbing from the port. */
    private fun drip(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val neon = 0xFF8CFF1A.toInt()
        val rr = r * 0.82f
        box.set(cx - rr, cy - rr, cx + rr, cy + rr)
        line(30 * d, fade(neon, 0.12f * stay)); c.drawCircle(cx, cy, rr, p)
        line(14 * d, fade(neon, 0.22f * stay)); c.drawCircle(cx, cy, rr, p)
        line(14 * d, fade(neon, stay)); c.drawArc(box, -90f, 360f * filled(t), false, p)
        for (i in -2..2) {
            val x = cx + i * rr * 0.32f
            val from = cy + kotlin.math.sqrt(rr * rr - (x - cx) * (x - cx))
            val k = (t * (0.45f + seed[i + 10] * 0.3f) + seed[i + 20]) % 1f
            val len = (14f + 30f * seed[i + 30]) * d * ease(t / 0.8f)
            line(6 * d, fade(neon, stay)); c.drawLine(x, from, x, from + len, p)
            fill(fade(neon, (1f - k) * stay)); c.drawCircle(x, from + len + k * k * r, 5 * d, p)
        }
        val h = height.toFloat()
        val step = (t * 14f).toInt()
        piece.reset(); piece.moveTo(cx, h)
        for (i in 1..12) piece.lineTo(cx + (seed[(step * 13 + i * 7) % 400] - 0.5f) * 50 * d * sin(i / 12f * PI.toFloat()), h + (cy + r * 1.45f - h) * i / 12f)
        line(9 * d, fade(neon, 0.25f * stay)); c.drawPath(piece, p)
        line(2 * d, fade(Color.WHITE, 0.9f * stay)); c.drawPath(piece, p)
        number(c, t, stay, cx, cy, r * 0.48f)
    }

    /** Gulu, a three-eyed fuzz ball that munches sparks and grows as the battery fills. */
    private fun gulu(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val body = r * (0.62f + 0.22f * filled(t)) * ease(t / 0.5f)
        val y = cy + sin(t * 5f) * 5 * d
        val fur = 0xFFFF7A3D.toInt()
        for (i in 0 until 70) {
            val angle = i / 70f * 2f * PI.toFloat()
            val len = body * (1.08f + 0.1f * seed[i] + 0.03f * sin(t * 8f + i))
            line(7 * d, fade(fur, stay))
            c.drawLine(cx + cos(angle) * body * 0.9f, y + sin(angle) * body * 0.9f, cx + cos(angle) * len, y + sin(angle) * len, p)
        }
        fill(fade(fur, stay)); c.drawCircle(cx, y, body, p)
        val blink = if (t % 2.2f > 2.05f) 0.15f else 1f
        for (i in -1..1) {
            val ex = cx + i * body * 0.45f
            val ey = y - body * (if (i == 0) 0.45f else 0.28f)
            val er = body * (if (i == 0) 0.23f else 0.17f)
            fill(fade(Color.WHITE, stay)); c.drawOval(ex - er, ey - er * blink, ex + er, ey + er * blink, p)
            fill(fade(0xFF23123D.toInt(), stay)); c.drawCircle(ex, ey + er * 0.2f * blink, er * 0.45f * blink, p)
        }
        val open = body * (0.12f + 0.14f * kotlin.math.abs(sin(t * 7f)))
        fill(fade(0xFF23123D.toInt(), stay)); c.drawOval(cx - body * 0.42f, y + body * 0.28f - open, cx + body * 0.42f, y + body * 0.28f + open, p)
        fill(fade(Color.WHITE, stay))
        for (i in -1..1 step 2) c.drawRect(cx + i * body * 0.18f - 5 * d, y + body * 0.28f - open, cx + i * body * 0.18f + 5 * d, y + body * 0.28f - open * 0.35f, p)
        val h = height.toFloat()
        for (i in 0 until 7) {
            val k = (t * 0.9f + i / 7f) % 1f
            fill(fade(0xFFFFE45C.toInt(), stay)); c.drawCircle(cx + sin(k * 9f) * 14 * d * (1f - k), h + (y + body * 0.3f - h) * k, (7f - 4f * k) * d, p)
        }
        number(c, t, stay, cx, cy - r * 1.35f, r * 0.42f)
    }

    /** Premium: a black moon with a breathing corona; the bright arc is the level. */
    private fun eclipse(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val gold = 0xFFFFC978.toInt()
        val glow = r * (1.45f + 0.05f * sin(t * 2f))
        fill(Color.WHITE)
        p.shader = RadialGradient(cx, cy, glow, intArrayOf(fade(gold, 0.8f * stay), fade(gold, 0.6f * stay), fade(gold, 0f)), floatArrayOf(0f, r / glow, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, glow * ease(t / 1f), p)
        p.shader = null
        fill(fade(0xFF05060A.toInt(), stay)); c.drawCircle(cx, cy, r, p)
        box.set(cx - r, cy - r, cx + r, cy + r)
        val sweep = 360f * filled(t)
        line(3 * d, fade(0xFFFFF1DA.toInt(), stay)); c.drawArc(box, -90f, sweep, false, p)
        val end = (sweep - 90f) / 180f * PI.toFloat()
        fill(fade(gold, 0.35f * stay)); c.drawCircle(cx + cos(end) * r, cy + sin(end) * r, 11 * d, p)
        fill(fade(Color.WHITE, stay)); c.drawCircle(cx + cos(end) * r, cy + sin(end) * r, 4 * d, p)
        number(c, t, stay, cx, cy, r * 0.5f)
    }
}
