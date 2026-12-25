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
        val NAMES = arrayOf("Particles", "Liquid", "Neon ring", "Bolt", "Bubbles", "Warp", "Aurora", "Cells",
            "Color flow", "Origin orb", "Hyper beam", "Island", "Chai", "Matrix", "Rocket", "Disco",
            "Titanium", "Halo", "Horizon", "Champagne", "Crystal")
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
            1 -> liquid(c, t, stay, cx, cy, r)
            2 -> ring(c, t, stay, cx, cy, r)
            3 -> bolt(c, t, stay, cx, cy, r)
            4 -> bubbles(c, t, stay, cx, cy, size)
            5 -> warp(c, t, stay, cx, cy, size)
            6 -> aurora(c, t, stay, cx, cy, size)
            7 -> cells(c, t, stay, cx, cy, r)
            8 -> flow(c, t, stay, cx, cy, size)
            9 -> orb(c, t, stay, cx, cy, r)
            10 -> beam(c, t, stay, cx, cy, size)
            11 -> foot = island(c, t, stay, cx, cy, r)
            12 -> chai(c, t, stay, cx, cy, r)
            13 -> matrix(c, t, stay, cx, cy, size)
            14 -> rocket(c, t, stay, cx, cy, r)
            15 -> disco(c, t, stay, cx, cy, r)
            16 -> titanium(c, t, stay, cx, cy, r)
            17 -> halo(c, t, stay, cx, cy, r)
            18 -> horizon(c, t, stay, cx, cy, size)
            19 -> champagne(c, t, stay, cx, cy, r)
            20 -> crystal(c, t, stay, cx, cy, r)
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

    private fun liquid(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val grow = r * (0.8f + 0.2f * ease(t / 0.6f))
        fill(fade(Color.WHITE, 0.08f * stay)); c.drawCircle(cx, cy, grow, p)
        c.save()
        shape.reset(); shape.addCircle(cx, cy, grow - 6 * d, Path.Direction.CW); c.clipPath(shape)
        val top = cy + grow - 2f * grow * filled(t)
        for (k in 0..1) {
            shape.reset(); shape.moveTo(cx - grow, cy + grow)
            for (i in 0..40) {
                val x = cx - grow + 2f * grow * i / 40f
                val y = top + sin(i / 40f * 2f * PI.toFloat() * 1.3f + t * (2.6f + k) + k * 2f) * 9 * d
                shape.lineTo(x, y)
            }
            shape.lineTo(cx + grow, cy + grow); shape.close()
            fill(fade(color, (if (k == 0) 0.35f else 0.75f) * stay)); c.drawPath(shape, p)
        }
        c.restore()
        line(3 * d, fade(color, stay)); c.drawCircle(cx, cy, grow, p)
        number(c, t, stay, cx, cy, r * 0.56f)
    }

    private fun ring(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        box.set(cx - r, cy - r, cx + r, cy + r)
        line(10 * d, fade(Color.WHITE, 0.1f * stay)); c.drawCircle(cx, cy, r, p)
        val sweep = 360f * filled(t)
        line(30 * d, fade(color, 0.1f * stay)); c.drawArc(box, -90f, sweep, false, p)
        line(19 * d, fade(color, 0.24f * stay)); c.drawArc(box, -90f, sweep, false, p)
        line(10 * d, fade(color, stay)); c.drawArc(box, -90f, sweep, false, p)
        box.inset(-24 * d, -24 * d)
        for (k in 0..1) for (i in 0 until 14) {
            line(2.5f * d, fade(color, (1f - i / 14f) * 0.8f * stay * ease(t / 0.5f)))
            c.drawArc(box, t * 150f + k * 180f - i * 5f, -4f, false, p)
        }
        number(c, t, stay, cx, cy, r * 0.58f)
    }

    private fun bolt(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val top = cy - r
        val tall = r * 1.45f
        fun x(v: Float) = cx + (v - 0.5f) * tall * 0.72f
        fun y(v: Float) = top + v * tall
        shape.reset()
        shape.moveTo(x(0.62f), y(0f)); shape.lineTo(x(0.08f), y(0.57f)); shape.lineTo(x(0.45f), y(0.57f))
        shape.lineTo(x(0.34f), y(1f)); shape.lineTo(x(0.92f), y(0.4f)); shape.lineTo(x(0.54f), y(0.4f)); shape.close()
        fill(fade(Color.WHITE, 0.1f * stay)); c.drawPath(shape, p)
        c.save(); c.clipPath(shape)
        fill(fade(color, stay)); c.drawRect(x(0f), y(1f - filled(t)), x(1f), y(1f), p)
        c.restore()
        val beat = 0.5f + 0.5f * sin(t * 5f)
        p.strokeJoin = Paint.Join.ROUND
        line((8 + 10 * beat) * d, fade(color, 0.18f * stay)); c.drawPath(shape, p)
        line(2 * d, fade(Color.WHITE, 0.9f * stay * ease(t / 0.3f))); c.drawPath(shape, p)
        // short electric arcs that jump 12 times a second
        val step = (t * 12f).toInt()
        val mid = y(0.5f)
        for (a in 0 until 4) {
            val n = (step * 17 + a * 53) % 390
            val angle = seed[n] * 2f * PI.toFloat()
            var px = cx + cos(angle) * r * 0.55f
            var py = mid + sin(angle) * r * 0.7f
            piece.reset(); piece.moveTo(px, py)
            for (i in 1..4) {
                px += cos(angle) * 12 * d + (seed[n + i] - 0.5f) * 22 * d
                py += sin(angle) * 12 * d + (seed[n + i + 4] - 0.5f) * 22 * d
                piece.lineTo(px, py)
            }
            line(1.6f * d, fade(color, 0.85f * stay * ease((t - 0.3f) / 0.4f))); c.drawPath(piece, p)
        }
        number(c, t, stay, cx, cy + r * 0.82f, r * 0.34f)
    }

    private fun bubbles(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        fill(Color.WHITE)
        p.shader = LinearGradient(0f, h, 0f, h * 0.55f, fade(color, 0.55f * stay * ease(t / 0.6f)), fade(color, 0f), Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.55f, w, h, p)
        p.shader = null
        for (i in 0 until 60) {
            val speed = 0.18f + seed[i] * 0.3f
            val k = (t * speed + seed[i + 60]) % 1f
            val x = seed[i + 120] * w + sin(t * 2f + i) * 10 * d
            val y = h - k * h * 0.9f
            val rad = (3f + seed[i + 180] * 13f) * d
            val a = (1f - k) * stay * ease(t / 0.5f)
            fill(fade(color, 0.22f * a)); c.drawCircle(x, y, rad, p)
            line(1.2f * d, fade(Color.WHITE, 0.6f * a)); c.drawCircle(x, y, rad, p)
        }
        number(c, t, stay, cx, cy, size)
    }

    private fun warp(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val far = height * 0.65f
        val near = size * 1.1f
        for (i in 0 until 130) {
            val angle = seed[i] * 2f * PI.toFloat()
            val k = (t * (0.35f + seed[i + 130] * 0.55f) + seed[i + 260]) % 1f
            val from = near + k * k * far
            val to = from + (6f + 70f * k) * d
            line((1f + 2.2f * k) * d, fade(if (i % 3 == 0) Color.WHITE else color, k * 1.6f * stay * ease(t / 0.5f)))
            c.drawLine(cx + cos(angle) * from, cy + sin(angle) * from, cx + cos(angle) * to, cy + sin(angle) * to, p)
        }
        number(c, t, stay, cx, cy, size)
    }

    private fun aurora(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val w = width.toFloat()
        val tones = intArrayOf(color, 0xFF8E63FF.toInt(), 0xFFFF6B9A.toInt(), 0xFF3A86FF.toInt())
        for (k in 0 until 4) {
            shape.reset()
            for (i in 0..48) {
                val u = i / 48f
                val y = cy + sin(u * 5f + t * (1.1f + k * 0.25f) + k * 1.7f) * size * 0.45f + sin(u * 11f - t * 1.6f + k) * size * 0.12f
                if (i == 0) shape.moveTo(0f, y) else shape.lineTo(u * w, y)
            }
            val a = stay * ease((t - k * 0.12f) / 0.7f)
            for ((wide, alpha) in listOf(54f to 0.07f, 26f to 0.14f, 3f to 0.85f)) {
                line(wide * d, fade(tones[k], alpha * a)); c.drawPath(shape, p)
            }
        }
        number(c, t, stay, cx, cy - size * 1.1f, size)
    }

    private fun cells(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val h = height.toFloat()
        val half = r * 0.42f
        // light pulses travel up from the port into the cell
        for (i in 0 until 4) {
            val k = (t * 0.7f + i / 4f) % 1f
            val y = h + (cy + r - h) * k
            line(3 * d, fade(color, sin(k * PI.toFloat()) * stay))
            c.drawLine(cx, y, cx, y + 26 * d, p)
        }
        box.set(cx - half, cy - r * 0.72f, cx + half, cy + r)
        line(3 * d, fade(Color.WHITE, 0.8f * stay)); c.drawRoundRect(box, 18 * d, 18 * d, p)
        fill(fade(Color.WHITE, 0.8f * stay))
        c.drawRoundRect(cx - half * 0.36f, box.top - 12 * d, cx + half * 0.36f, box.top - 4 * d, 4 * d, 4 * d, p)
        val inner = box.height() - 16 * d
        val one = inner / 10f
        val lit = filled(t) * 10f
        for (i in 0 until 10) {
            val bottom = box.bottom - 8 * d - i * one
            val part = (lit - i).coerceIn(0f, 1f)
            val blink = if (part > 0f && i + 1 >= lit) 0.6f + 0.4f * sin(t * 6f) else 1f
            fill(fade(if (part > 0f) color else Color.WHITE, (if (part > 0f) (0.35f + 0.65f * part) * blink else 0.08f) * stay))
            c.drawRoundRect(box.left + 8 * d, bottom - one + 4 * d, box.right - 8 * d, bottom, 6 * d, 6 * d, p)
        }
        number(c, t, stay, cx, cy - r * 1.15f, r * 0.42f)
    }

    /** ColorOS feel: fat mint-to-blue ribbons rush up from the port and wrap the number. */
    private fun flow(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val h = height.toFloat()
        val tones = intArrayOf(0xFF00F5A0.toInt(), 0xFF00D9F5.toInt(), 0xFF4C6FFF.toInt())
        for (i in 0 until 21) {
            val k = (t * (0.6f + seed[i] * 0.6f) + seed[i + 30]) % 1f
            val side = (seed[i + 60] - 0.5f) * width * 0.9f
            shape.reset(); shape.moveTo(cx + side * 0.1f, h)
            shape.cubicTo(cx + side * 0.1f, h * 0.75f, cx + side, h * 0.65f, cx + side * 0.3f, cy + size)
            val m = PathMeasure(shape, false)
            piece.reset(); m.getSegment(m.length * maxOf(0f, k - 0.3f), m.length * k, piece, true)
            val a = sin(k * PI.toFloat()) * stay * ease(t / 0.4f)
            line(12 * d, fade(tones[i % 3], 0.18f * a)); c.drawPath(piece, p)
            line(3.5f * d, fade(tones[i % 3], a)); c.drawPath(piece, p)
        }
        number(c, t, stay, cx, cy, size)
    }

    /** OriginOS feel: drops of light orbit and melt into one breathing ball. */
    private fun orb(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val tones = intArrayOf(0xFFFF8A3D.toInt(), 0xFFFF3D8B.toInt(), 0xFF7B5CFF.toInt(), 0xFF2EC5FF.toInt())
        val spread = r * (1.5f - 1.1f * ease(t / 1.4f))
        for (i in 0 until 8) {
            val angle = t * (0.9f + seed[i]) + i * PI.toFloat() / 4f
            val x = cx + cos(angle) * spread
            val y = cy + sin(angle) * spread
            val rad = r * (0.55f + 0.08f * sin(t * 3f + i))
            fill(Color.WHITE)
            p.shader = RadialGradient(x, y, rad, fade(tones[i % 4], 0.75f * stay), fade(tones[i % 4], 0f), Shader.TileMode.CLAMP)
            c.drawCircle(x, y, rad, p)
            p.shader = null
        }
        line(2 * d, fade(Color.WHITE, 0.5f * stay)); c.drawCircle(cx, cy, r * (0.82f + 0.03f * sin(t * 3f)), p)
        number(c, t, stay, cx, cy, r * 0.55f)
    }

    /** HyperOS feel: a soft column of light from the port with rising sparks. */
    private fun beam(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val h = height.toFloat()
        val grow = ease(t / 0.9f)
        val top = h - (h - cy - size) * grow
        for ((half, a) in listOf(70f to 0.18f, 34f to 0.3f, 6f to 0.95f)) {
            fill(Color.WHITE)
            p.shader = LinearGradient(0f, h, 0f, top, fade(0xFF3D7BFF.toInt(), a * stay), fade(0xFF9BE8FF.toInt(), 0f), Shader.TileMode.CLAMP)
            c.drawRoundRect(cx - half * d, top, cx + half * d, h, half * d, half * d, p)
            p.shader = null
        }
        for (i in 0 until 40) {
            val k = (t * (0.3f + seed[i] * 0.5f) + seed[i + 40]) % 1f
            val x = cx + (seed[i + 80] - 0.5f) * 150 * d * (1f - k)
            fill(fade(Color.WHITE, sin(k * PI.toFloat()) * stay * grow)); c.drawCircle(x, h - (h - top) * k, (1f + 2f * seed[i + 120]) * d, p)
        }
        number(c, t, stay, cx, cy, size)
    }

    /** A black pill that springs open with a green battery inside. */
    private fun island(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float): Float {
        val k = ease(t / 0.55f)
        val spring = k + 0.08f * sin(k * PI.toFloat())
        val half = 30 * d + (minOf(width * 0.43f, 180 * d) - 30 * d) * spring
        val tall = 36 * d
        val green = if (level < 20) 0xFFFF453A.toInt() else 0xFF30D158.toInt()
        fill(fade(Color.BLACK, stay)); c.drawRoundRect(cx - half, cy - tall, cx + half, cy + tall, tall, tall, p)
        val a = stay * ease((t - 0.4f) / 0.3f)
        number(c, t, a, cx + half * 0.52f, cy, 26 * d)
        val left = cx - half * 0.8f
        val w = half * 0.85f
        fill(fade(Color.WHITE, 0.18f * a)); c.drawRoundRect(left, cy - 9 * d, left + w, cy + 9 * d, 9 * d, 9 * d, p)
        fill(fade(green, a)); c.drawRoundRect(left, cy - 9 * d, left + w * filled(t), cy + 9 * d, 9 * d, 9 * d, p)
        return tall
    }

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

    private fun matrix(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val h = height.toFloat()
        val step = 18 * d
        val cols = (width / step).toInt()
        fill(Color.GREEN); p.textSize = 15 * d; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.MONOSPACE
        for (i in 0..cols) {
            val head = ((t * (0.25f + seed[i % 100] * 0.45f) + seed[(i + 100) % 400]) % 1f) * (h + 14 * step)
            for (j in 0 until 14) {
                val bit = if (seed[(i * 13 + j * 7 + (t * 8f).toInt()) % 400] > 0.5f) "1" else "0"
                p.color = fade(if (j == 0) Color.WHITE else 0xFF00FF66.toInt(), (1f - j / 14f) * 0.8f * stay * ease(t / 0.4f))
                c.drawText(bit, i * step, head - j * step, p)
            }
        }
        fill(fade(Color.BLACK, 0.7f * stay)); c.drawRoundRect(cx - size * 1.2f, cy - size * 0.6f, cx + size * 1.2f, cy + size * 0.6f, 20 * d, 20 * d, p)
        number(c, t, stay, cx, cy, size * 0.85f)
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

    private fun disco(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val tones = intArrayOf(0xFFFF2D95.toInt(), 0xFFFFE600.toInt(), 0xFF00F0FF.toInt(), 0xFF7CFF4D.toInt(), 0xFFB14DFF.toInt())
        box.set(cx - r * 2.4f, cy - r * 2.4f, cx + r * 2.4f, cy + r * 2.4f)
        for (i in 0 until 10) {
            fill(fade(tones[i % 5], 0.2f * stay * ease(t / 0.4f))); c.drawArc(box, t * 45f + i * 36f, 14f, true, p)
        }
        // dancing bars round the number
        for (i in 0 until 48) {
            val angle = i / 48f * 2f * PI.toFloat()
            val len = (8f + 30f * kotlin.math.abs(sin(t * 6f + seed[i] * 9f))) * d
            line(5 * d, fade(tones[i % 5], stay))
            c.drawLine(cx + cos(angle) * r * 0.75f, cy + sin(angle) * r * 0.75f,
                cx + cos(angle) * (r * 0.75f + len), cy + sin(angle) * (r * 0.75f + len), p)
        }
        number(c, t, stay, cx, cy, r * 0.5f)
    }

    /* S tier: two tones at most, thin lines, slow motion. */

    private fun thin(c: Canvas, t: Float, a: Float, x: Float, y: Float, size: Float) {
        fill(fade(Color.WHITE, a * ease((t - 0.2f) / 0.8f)))
        p.textSize = size; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        c.drawText("${(level * ease((t - 0.2f) / 1.6f) + 0.5f).toInt()}%", x, y + size * 0.36f, p)
    }

    /** A watch dial: fine ticks light up to the battery level. */
    private fun titanium(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val lit = filled(t) * 90f
        for (i in 0 until 90) {
            val angle = (i / 90f * 2f - 0.5f) * PI.toFloat()
            val on = i < lit
            val inner = r * (if (i % 15 == 0) 0.86f else 0.91f)
            line(1.5f * d, fade(if (on) 0xFFE8E6E1.toInt() else 0xFF8A8D93.toInt(), (if (on) 1f else 0.3f) * stay * ease(t / 0.6f)))
            c.drawLine(cx + cos(angle) * inner, cy + sin(angle) * inner, cx + cos(angle) * r, cy + sin(angle) * r, p)
        }
        thin(c, t, stay, cx, cy, r * 0.6f)
    }

    /** One soft light travelling slowly round a hairline circle. */
    private fun halo(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        line(1f * d, fade(Color.WHITE, 0.18f * stay)); c.drawCircle(cx, cy, r, p)
        box.set(cx - r, cy - r, cx + r, cy + r)
        val head = -90f + t * 70f
        for (i in 0 until 40) {
            line(2.5f * d, fade(0xFFBFD7FF.toInt(), (1f - i / 40f) * stay * ease(t / 0.6f)))
            c.drawArc(box, head - i * 3f, -2f, false, p)
        }
        thin(c, t, stay, cx, cy, r * 0.62f)
    }

    /** A quiet sunrise: the lit part of the line is the battery level. */
    private fun horizon(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, size: Float) {
        val y = cy + size * 0.55f
        val half = width * 0.34f
        fill(Color.WHITE)
        p.shader = RadialGradient(cx, y, half, fade(0xFFFFB68A.toInt(), 0.35f * stay * ease(t / 1.4f)), fade(0xFFFFB68A.toInt(), 0f), Shader.TileMode.CLAMP)
        c.save(); c.clipRect(0f, 0f, width.toFloat(), y); c.drawCircle(cx, y, half, p); c.restore()
        p.shader = null
        line(1.5f * d, fade(Color.WHITE, 0.2f * stay)); c.drawLine(cx - half, y, cx + half, y, p)
        line(2f * d, fade(0xFFFFD9C2.toInt(), stay)); c.drawLine(cx - half, y, cx - half + 2f * half * filled(t), y, p)
        thin(c, t, stay, cx, cy, size)
    }

    /** A gold ring with a little dust drifting upwards. */
    private fun champagne(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val gold = 0xFFE9CF9A.toInt()
        for (i in 0 until 36) {
            val k = (t * (0.05f + seed[i] * 0.08f) + seed[i + 40]) % 1f
            val x = cx + (seed[i + 80] - 0.5f) * r * 2.6f
            fill(fade(gold, sin(k * PI.toFloat()) * 0.7f * stay * ease(t / 0.8f)))
            c.drawCircle(x, cy + r * 1.2f - k * r * 2.4f, (0.6f + 1.4f * seed[i + 120]) * d, p)
        }
        box.set(cx - r, cy - r, cx + r, cy + r)
        line(1f * d, fade(gold, 0.25f * stay)); c.drawCircle(cx, cy, r, p)
        line(3f * d, fade(gold, stay)); c.drawArc(box, -90f, 360f * filled(t), false, p)
        thin(c, t, stay, cx, cy, r * 0.6f)
    }

    /** A slim glass capsule that fills from the bottom, with one slow glint. */
    private fun crystal(c: Canvas, t: Float, stay: Float, cx: Float, cy: Float, r: Float) {
        val half = r * 0.4f
        box.set(cx - half, cy - r, cx + half, cy + r)
        fill(fade(Color.WHITE, 0.08f * stay)); c.drawRoundRect(box, half, half, p)
        shape.reset(); shape.addRoundRect(box, half, half, Path.Direction.CW)
        c.save(); c.clipPath(shape)
        val y = box.bottom - box.height() * filled(t)
        fill(Color.WHITE)
        p.shader = LinearGradient(0f, box.bottom, 0f, y, fade(0xFF6FA8C9.toInt(), 0.75f * stay), fade(0xFFD8F1FF.toInt(), 0.75f * stay), Shader.TileMode.CLAMP)
        c.drawRect(box.left, y, box.right, box.bottom, p)
        p.shader = null
        val glint = box.bottom + half - ((t * 0.35f) % 1f) * (box.height() + 2 * half)
        line(10 * d, fade(Color.WHITE, 0.14f * stay)); c.drawLine(box.left, glint + half * 0.5f, box.right, glint - half * 0.5f, p)
        c.restore()
        line(1f * d, fade(Color.WHITE, 0.6f * stay)); c.drawRoundRect(box, half, half, p)
        thin(c, t, stay, cx, cy, r * 0.3f)
    }
}
