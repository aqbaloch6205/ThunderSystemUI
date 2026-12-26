package com.thunder.systemui.hook

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A spring driven rounded box, in dp. [x] is the centre. */
internal class Blob(var x: Float, var y: Float, var w: Float, var h: Float, var r: Float) {
    private val v = FloatArray(5)
    var speed = 0f
        private set

    fun step(to: FloatArray, dt: Float, k: Float, d: Float) {
        val p = floatArrayOf(x, y, w, h, r)
        speed = 0f
        for (i in 0 until 5) {
            v[i] += ((to[i] - p[i]) * k - v[i] * d) * dt
            p[i] += v[i] * dt
            speed = max(speed, abs(v[i]))
        }
        x = p[0]; y = p[1]; w = p[2]; h = p[3]; r = p[4]
    }

    fun rect(out: RectF): RectF = out.apply { set(x - w / 2, y, x + w / 2, y + h) }
}

/**
 * The three windows of Thunderland: the black liquid shapes (blurred and thresholded so they merge like drops),
 * the content / Naag on top (both untouchable), and one small transparent window that takes the touches.
 */
@SuppressLint("ViewConstructor")
internal class LandWindow(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val d = ctx.resources.displayMetrics.density
    private val screen = wm.maximumWindowMetrics.bounds
    private fun rotation() = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation
    private val rot = rotation()
    private val land = screen.width() > screen.height()
    private val onLeft = rot != Surface.ROTATION_270      // landscape: the side the notch is on
    private val cutout = wm.maximumWindowMetrics.windowInsets.displayCutout?.let {
        if (!land) it.boundingRectTop else if (onLeft) it.boundingRectLeft else it.boundingRectRight
    }
    private val noCut = cutout == null || cutout.isEmpty

    private val screenW = screen.width() / d
    private val screenH = screen.height() / d

    // notch geometry in dp, from the real cutout. [cx] is its centre along the edge it sits on.
    val cx = (if (noCut) (if (land) screen.height() else screen.width()) / 2f
        else if (land) cutout!!.exactCenterY() else cutout!!.exactCenterX()) / d
    // the size picked on the Thunderland page wins over what the ROM declares
    private val notchH = if (Thunderland.notchHt > 0) Thunderland.notchHt.toFloat()
        else if (noCut) 32f else ((if (!land) cutout!!.bottom else cutout!!.width()) / d).coerceIn(20f, 56f)
    private val notchHalf = if (Thunderland.notchW > 0) Thunderland.notchW / 2f
        else if (noCut) 28f else ((if (!land) cutout!!.width() else cutout!!.height()) / d / 2f).coerceIn(16f, 70f)
    private val wingIn = notchHalf + 10f
    private val wingLen = Thunderland.wingLen.toFloat()
    private var drawH = 0

    /** A distance from the notch's edge, as a screen x in landscape. */
    private fun edge(v: Float) = if (onLeft) v else screenW - v

    private fun home(size: Float = 22f): FloatArray = if (land) floatArrayOf(edge(12f), cx - 10f, size, 20f, 10f)
        else floatArrayOf(cx, 4f, size, 20f, 10f)

    /** Draws the notch and the wings, written for the top edge, on the side the notch really is. */
    private fun framed(c: Canvas, draw: () -> Unit) {
        c.save()
        if (land) {
            if (onLeft) { c.translate(0f, cx); c.rotate(-90f) } else { c.translate(screenW, cx); c.rotate(90f) }
            c.translate(-cx, 0f)
        }
        draw()
        c.restore()
    }

    /** Inside [framed]: turns icons and words back so they read upright. */
    private fun upright(c: Canvas, x: Float, y: Float, draw: () -> Unit) {
        c.save()
        if (land) c.rotate(if (onLeft) 90f else -90f, x, y)
        draw()
        c.restore()
    }

    fun stale(): Boolean {
        val now = wm.maximumWindowMetrics.bounds
        return rotation() != rot || now.width() != screen.width() || now.height() != screen.height()
    }

    private val a = home().let { Blob(it[0], it[1], it[2], it[3], it[4]) }
    private val b = home(20f).let { Blob(it[0], it[1], it[2], it[3], it[4]) }
    private var wing = 0f
    private var wingV = 0f
    private var last = 0L
    private var t = 0f
    private var fade = 0f
    private var shownKey = ""
    private var second: String? = null
    private var added = false
    private var dragX = 0f
    private var dragY = 0f
    private val buttonAt = ArrayList<Pair<RectF, LandButton>>()

    private val naag = LandNaag(cx) { a }

    private val goo = object : View(ctx) {
        override fun onDraw(c: Canvas) = Thunderland.safe { drawShapes(c) }
    }
    private val top = object : View(ctx) {
        override fun onDraw(c: Canvas) = Thunderland.safe { frame(c) }
    }
    private val touch = object : View(ctx) {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { Thunderland.safe { touched(e) }; return true }
    }
    private val touchLp = params(1, 1, true)
    private val dot = object : View(ctx) {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) Thunderland.safe {
                val other = second ?: return@safe
                Thunderland.hold()
                Thunderland.focus = other; Thunderland.hidden = false; Thunderland.userOpen = true; Thunderland.open = true
                Thunderland.refresh(); Thunderland.rest()
            }
            return true
        }
    }
    private val dotLp = params(1, 1, true).apply { flags = flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv() }

    private fun params(w: Int, h: Int, touchable: Boolean) = WindowManager.LayoutParams(w, h, 2020,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            (if (touchable) WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        title = "Thunderland"
        trust(this)
    }

    /**
     * Without this Android counts a large overlay as "obscuring" and drops the touches meant for the app under it.
     * SystemUI may mark its own windows as trusted.
     */
    private fun trust(lp: WindowManager.LayoutParams) {
        try { WindowManager.LayoutParams::class.java.getMethod("setTrustedOverlay").invoke(lp) }
        catch (_: Throwable) {
            try {
                val f = WindowManager.LayoutParams::class.java.getField("privateFlags")
                f.setInt(lp, f.getInt(lp) or (1 shl 29))
            } catch (t: Throwable) { android.util.Log.w("Thunderland", "trusted overlay", t) }
        }
    }

    /** The drawing windows are only as tall as what they draw; the whole screen only while the Naag is out. */
    private fun fit() {
        if (!added) return
        val s = Thunderland
        val full = land || s.naag && !naag.gone && !naag.local || s.naagOut
        val to = target()
        val need = if (full) screen.height() else ((max(to[1] + to[3], a.y + a.h) + 40f) * d).toInt().coerceAtLeast(((notchH + 90f) * d).toInt())
        // grow at once, shrink only when clearly smaller, so the windows are not resized every frame
        if (need == drawH || (!full && need < drawH && drawH - need < 40 * d)) return
        drawH = need
        for (v in listOf(goo, top)) {
            val lp = v.layoutParams as WindowManager.LayoutParams
            lp.height = need
            wm.updateViewLayout(v, lp)
        }
    }

    fun add() {
        val alphaCut = ColorMatrixColorFilter(floatArrayOf(
            1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 22f, -2550f))
        goo.setRenderEffect(RenderEffect.createColorFilterEffect(alphaCut,
            RenderEffect.createBlurEffect(7f * d, 7f * d, Shader.TileMode.DECAL)))
        drawH = if (land) screen.height() else ((notchH + 90f) * d).toInt()
        wm.addView(goo, params(screen.width(), drawH, false))
        wm.addView(top, params(screen.width(), drawH, false))
        wm.addView(touch, touchLp)
        wm.addView(dot, dotLp)
        added = true
        if (Thunderland.naagOut) naag.emerge()
    }

    fun remove() {
        if (!added) return
        added = false
        for (v in listOf(goo, top, touch, dot)) try { wm.removeViewImmediate(v) } catch (_: Throwable) {}
    }

    // ---- leaving ----

    private var ghost: LandAct? = null      // the last activity, still drawn while it shrinks away
    private var ghostWings = false
    private var leaveDone: (() -> Unit)? = null
    private var leftAt = 0L

    /** Shrinks back into the notch, then runs [done]. */
    fun leave(done: () -> Unit) {
        if (leaveDone != null) return
        leaveDone = done
        leftAt = SystemClock.uptimeMillis()
        changed()
    }

    fun naagBusy() = Thunderland.naag && !land && !naag.gone
    fun visit() { if (Thunderland.naag) naag.visit(1f, null) }
    fun tuck(done: () -> Unit) = naag.visit(.8f, done)

    private var nextPlay = SystemClock.uptimeMillis() + 3000L

    fun changed() {
        if (Thunderland.current != null) leaveDone = null
        if (Thunderland.naagOut) naag.emerge() else if (naag.roaming || (Thunderland.focus == null && !naag.gone)) naag.goHome()
        if (Thunderland.open && !Thunderland.ringing && !Thunderland.naagOut && Thunderland.focus != "charge") naag.goHome()
        placeTouch()
        fit()
        top.invalidate()
    }

    // ---- targets ----

    private fun cardH(act: LandAct): Float = when {
        act.type == "music" -> 188f
        act.type == "charge" -> 112f
        act.type == "notif" -> if (act.buttons.isEmpty()) 104f else 164f
        act.type == "progress" && act.buttons.isEmpty() -> 100f
        act.ringing -> 88f
        act.buttons.isEmpty() -> 88f
        else -> 152f
    }

    private fun stripH(act: LandAct): Float =
        if (!act.ringing && Thunderland.userOpen && Thunderland.recent.isNotEmpty()) STRIP else 0f

    /** The other live activities, listed under the open card: as many as fit, three at most. */
    private fun others(act: LandAct): List<LandAct> {
        if (act.ringing || !Thunderland.userOpen) return emptyList()
        val room = ((screenH - (if (land) 12f else notchH + 12f) - cardH(act) - stripH(act) - 16f) / ROW).toInt().coerceIn(0, 3)
        return Thunderland.PRIORITY.filter { it != act.type }.mapNotNull { Thunderland.acts[it] }.take(room)
    }

    private fun target(): FloatArray {
        val s = Thunderland
        val act = s.current
        if (act == null || s.hidden) return home()
        if (s.open) return floatArrayOf(screenW / 2f, if (land) 12f else notchH + 12f, min(400f, screenW - 10f), cardH(act) + others(act).size * ROW + stripH(act), 34f)
        if (land) {
            val h = min(170f, screenH - 140f)
            return floatArrayOf(edge(notchH + 31f), cx - h / 2 - (if (second != null) 24f else 0f), 36f, h, 18f)
        }
        return floatArrayOf(if (second != null) cx - 24f else cx, notchH + 13f, min(196f, screenW - 80f), 36f, 18f)
    }

    /** Where the bubble of the second activity sits: beside the pill, or small under the notch while in the wings. */
    private fun bubble(to: FloatArray): FloatArray = when {
        second == null -> home(20f)
        Thunderland.hidden -> if (land) floatArrayOf(edge(notchH + 18f), cx - 11f, 22f, 22f, 11f)
            else floatArrayOf(cx, notchH + 6f, 22f, 22f, 11f)
        land -> floatArrayOf(to[0], to[1] + to[3] + 10f, 36f, 36f, 18f)
        else -> floatArrayOf(to[0] + to[2] / 2 + 28f, notchH + 13f, 36f, 36f, 18f)
    }

    private fun place(v: View, lp: WindowManager.LayoutParams, r: RectF) {
        lp.x = (r.left * d).toInt(); lp.y = (r.top * d).toInt()
        lp.width = max(1, (r.width() * d).toInt()); lp.height = max(1, (r.height() * d).toInt())
        // nothing to touch = the window takes no touch at all
        lp.flags = if (r.isEmpty) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        wm.updateViewLayout(v, lp)
    }

    private fun placeTouch() {
        if (!added) return
        val s = Thunderland
        second = if (!s.open && s.current != null) s.PRIORITY.firstOrNull { it != s.focus && it in s.acts } else null
        val to = target()
        val span = wingIn + wingLen
        val r = when {
            s.current == null -> RectF()
            s.hidden && land -> RectF(if (onLeft) 0f else screenW - 30f, cx - span, if (onLeft) 30f else screenW, cx + span)
            s.hidden -> RectF(cx - span, 0f, cx + span, 30f)
            else -> RectF(to[0] - to[2] / 2, to[1], to[0] + to[2] / 2 + (if (second != null && !land) 46f else 0f),
                to[1] + to[3] + (if (second != null && land) 46f else 0f))
        }
        place(touch, touchLp, r)
        val o = bubble(to)
        place(dot, dotLp, if (s.hidden && second != null) RectF(o[0] - 14f, o[1] - 3f, o[0] + 14f, o[1] + 25f) else RectF())
    }

    // ---- gestures ----

    private var downX = 0f
    private var downY = 0f
    private var longDone = false
    private val stripBox = RectF()
    private var scroll = 0f
    private var scrollMax = 0f
    private var scrollFrom = 0f
    private var onStrip = false
    private var slid = false
    private val longPress = Runnable {
        Thunderland.safe {
            longDone = true
            Thunderland.userOpen = true; Thunderland.open = true
            touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Thunderland.refresh(); Thunderland.rest()
        }
    }

    private fun touched(e: MotionEvent) {
        val s = Thunderland
        val x = e.rawX / d
        val y = e.rawY / d
        val dx = x - downX
        val dy = y - downY
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> s.outside()
            MotionEvent.ACTION_DOWN -> {
                s.hold()
                downX = x; downY = y; longDone = false
                onStrip = s.open && stripBox.contains(x, y); slid = false; scrollFrom = scroll
                if (!s.open && !s.hidden) touch.postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(dx, dy) > 8f) touch.removeCallbacks(longPress)
                if (onStrip) {
                    if (abs(dx) > 8f) slid = true
                    if (slid) { scroll = (scrollFrom - dx).coerceIn(0f, scrollMax); top.invalidate() }
                    return
                }
                if (!s.hidden && (!land || s.open)) {
                    dragY = if (s.open) min(0f, dy * .4f) else (dy * .5f).coerceIn(0f, 40f)
                    dragX = if (s.open) 0f else dx * .5f
                    top.invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> { touch.removeCallbacks(longPress); dragX = 0f; dragY = 0f; s.rest() }
            MotionEvent.ACTION_UP -> {
                touch.removeCallbacks(longPress)
                dragX = 0f; dragY = 0f
                if (longDone) return
                // a slide of the apps is neither a tap nor a swipe of the card
                if (slid) { s.rest(); return }
                released(x, y, dx, dy)
            }
        }
    }

    private fun released(x: Float, y: Float, sx: Float, sy: Float) {
        val s = Thunderland
        // the pill and wings are turned in landscape: "down" is away from the notch's edge
        val turned = land && !s.open
        val dx = if (turned) sy else sx
        val dy = if (turned) (if (onLeft) sx else -sx) else sy
        val act = s.current ?: return
        val tap = hypot(dx, dy) < 10f
        val side = abs(dx) > 40f && abs(dx) > abs(dy)
        fun next() {
            val keys = s.PRIORITY.filter { it in s.acts }
            s.focus = keys[(keys.indexOf(s.focus) + (if (dx < 0) 1 else keys.size - 1)) % keys.size]
        }
        if (s.hidden) {
            if (dy < -14f && !act.ringing) { s.dismiss(act); return }
            if (dy > 20f) s.hidden = false
            else if (tap) { s.hidden = false; s.userOpen = true; s.open = true }
            else if (side) next()
        } else if (!s.open && second != null && tap && (if (land) y > a.y + a.h + 4f else x > a.x + a.w / 2 + 4f)) {
            s.focus = second
        } else {
            if (tap && s.open) {
                val hit = buttonAt.firstOrNull { it.first.contains(x, y) }
                if (hit != null) {
                    touch.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    hit.second.run(); s.rest(); return
                }
                if (onStrip) { s.rest(); return }
                s.open = false; s.openAct(act)
            } else if (act.ringing) {
                return
            } else if (s.open && act.type == "notif" && dy < -20f) {
                s.dismiss(act); return
            } else if (side) {
                if (s.open) next() else s.hidden = true
            } else if (dy < -20f) {
                if (s.open) s.open = false else s.hidden = true
            } else if (tap || dy > 24f) { s.userOpen = true; s.open = true }
        }
        s.refresh()
        s.rest()
    }

    // ---- drawing ----

    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val box = RectF()
    private val notch = Path()

    private fun notchPath(): Path {
        val h = notchH
        val w = notchHalf
        notch.reset()
        notch.moveTo(cx - w - 9f, 0f)
        notch.cubicTo(cx - w - 2f, 0f, cx - w, h * .06f, cx - w + 1f, h * .34f)
        notch.cubicTo(cx - w + 3f, h * .8f, cx - w * .55f, h, cx, h)
        notch.cubicTo(cx + w * .55f, h, cx + w - 3f, h * .8f, cx + w - 1f, h * .34f)
        notch.cubicTo(cx + w, h * .06f, cx + w + 2f, 0f, cx + w + 9f, 0f)
        return notch
    }

    private fun drawShapes(c: Canvas) {
        c.scale(d, d)
        if (Thunderland.current == null && leaveDone == null) return
        framed(c) { c.drawPath(notchPath(), black) }
        if (a.h > 21f || a.w > 24f) c.drawRoundRect(a.rect(box), min(a.r, a.h / 2), min(a.r, a.h / 2), black)
        if (b.w > 21f) c.drawRoundRect(b.rect(box), b.r, b.r, black)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val measure = PathMeasure()
    private val dash = Path()

    private fun write(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, maxW: Float = 300f,
                      align: Paint.Align = Paint.Align.LEFT, bold: Boolean = false) {
        text.textSize = size; text.color = color; text.textAlign = align
        text.alpha = (Color.alpha(color) * fade).toInt()
        text.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.fontFeatureSettings = "tnum"
        c.drawText(TextUtils.ellipsize(s, text, max(0f, maxW), TextUtils.TruncateAt.END).toString(), x, y, text)
    }

    /** Album art, notification icon, or the live mark of the activity, in a square of side [s]. */
    private fun mark(c: Canvas, act: LandAct, x: Float, y: Float, s: Float, alpha: Int) {
        box.set(x, y, x + s, y + s)
        val art = act.art
        val icon = act.icon
        // a picture only for album art, a caller's photo and the turn arrow; everything else is a drawn icon
        val photo = art != null && !art.isRecycled
        if (photo) {
            c.save()
            val clip = Path().apply { addRoundRect(box, s * .3f, s * .3f, Path.Direction.CW) }
            c.clipPath(clip)
            fill.alpha = alpha
            c.drawBitmap(art!!, null, box, fill)
            c.restore()
        } else if (icon != null && act.type in listOf("nav", "call", "progress", "ongoing", "notif")) {
            val p = (s * .5f)
            c.save()
            val clip = Path().apply { addCircle(x + p, y + p, p, Path.Direction.CW) }
            c.clipPath(clip)
            icon.setBounds(0, 0, 96, 96)
            icon.alpha = alpha
            c.translate(x, y); c.scale(s / 96f, s / 96f);             icon.draw(c)
            c.restore()
            // downloads: a small arrow badge on the big card
            if (act.type == "progress" && s > 30f) {
                fill.color = act.color; fill.alpha = alpha
                c.drawCircle(x + s - 6f, y + s - 6f, 10f, fill)
                LandIcons.draw(c, "download", x + s - 6f, y + s - 6f, 13f, Color.WHITE, alpha)
            }
        } else {
            val kind = act.glyph ?: when (act.type) { "charge" -> "bolt"; "call" -> "phone"; "nav" -> "nav"; "timer" -> "timer"; "music" -> "music"; "torch" -> "torch"; else -> "bolt" }
            // on the big card the icon sits on a tinted circle
            if (s > 30f) {
                fill.color = act.color; fill.alpha = (alpha * .18f).toInt()
                c.drawCircle(x + s / 2, y + s / 2, s / 2, fill)
                LandIcons.draw(c, kind, x + s / 2, y + s / 2, s * .55f, act.color, alpha)
            } else LandIcons.draw(c, kind, x + s / 2, y + s / 2, s, act.color, alpha)
        }
    }

    /** A thin ring around the small icon that fills with the download. */
    private fun ring(c: Canvas, act: LandAct, cx: Float, cy: Float, r: Float) {
        val p = act.progress()
        if (act.type != "progress" || p < 0f) return
        line.color = act.color; line.strokeWidth = 2f; line.alpha = (60 * fade).toInt()
        c.drawCircle(cx, cy, r, line)
        line.alpha = (255 * fade).toInt()
        c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * p.coerceIn(0f, 1f), false, line)
    }

    private fun bars(c: Canvas, act: LandAct, right: Float, cy: Float, k: Float) {
        fill.color = act.color; fill.alpha = (255 * fade).toInt()
        for (i in 0 until 4) {
            val h = if (act.playing) 4f + 11f * abs(sin(t * 6f + i * 1.7f)) else 4f
            val x = right - (3 - i) * 5.5f * k
            c.drawRoundRect(x - 3f * k, cy - h * k / 2, x, cy + h * k / 2, 2f, 2f, fill)
        }
    }

    private fun drawWings(c: Canvas, act: LandAct) {
        val k = max(0f, wing)
        if (k < .02f) return
        val shape = Path().apply { // the drop shaped wing of the original Thunder Drop, 60 x 24, tip towards the notch
            moveTo(52f, 4f); cubicTo(42f, 3f, 34f, 0f, 22f, 0f); lineTo(12f, 0f)
            cubicTo(5.4f, 0f, 0f, 5.4f, 0f, 12f); cubicTo(0f, 18.6f, 5.4f, 24f, 12f, 24f); lineTo(22f, 24f)
            cubicTo(34f, 24f, 42f, 21f, 52f, 20f); cubicTo(62f, 20f, 62f, 4f, 52f, 4f); close()
        }
        val sx = wingLen / 60f
        for (side in intArrayOf(-1, 1)) {
            c.save()
            c.translate(cx + side * wingIn, 2f)
            c.scale(-side * k * sx, 1f)
            c.translate(-60f, 0f)
            c.drawPath(shape, black)
            c.restore()
        }
        fade = ((wing - .7f) * 3.3f).coerceIn(0f, 1f)
        if (fade <= 0f) return
        val ix = cx - wingIn - wingLen + 17f
        upright(c, ix, 14f) {
            mark(c, act, ix - 9f, 5f, 18f, (255 * fade).toInt())
            ring(c, act, ix, 14f, 11.5f)
        }
        val tx = cx + wingIn + wingLen - 19f
        upright(c, tx, 14f) {
            if (act.type == "music") bars(c, act, tx + 9f, 14f, .9f)
            else write(c, act.side(), tx, 18f, 12f, Color.WHITE, if (land) 24f else wingLen - 14f, Paint.Align.CENTER, true)
        }
    }

    private fun drawCapsule(c: Canvas, act: LandAct) {
        a.rect(box)
        val l = box.left
        val top = box.top
        val r = box.right
        val bottom = box.bottom
        if (land) {
            mark(c, act, a.x - 11f, top + 9f, 22f, (255 * fade).toInt())
            ring(c, act, a.x, top + 20f, 14f)
            if (act.type == "music") bars(c, act, a.x + 9f, bottom - 18f, 1f)
            else write(c, act.side(), a.x, bottom - 12f, 11f, act.color, 34f, Paint.Align.CENTER, true)
            return
        }
        mark(c, act, l + 9f, top + 7f, 22f, (255 * fade).toInt())
        ring(c, act, l + 20f, top + 18f, 14f)
        if (act.type == "music") bars(c, act, r - 13f, top + 18f, 1f)
        else write(c, act.side(), r - 14f, top + 23f, 13f, act.color, a.w - 60f, Paint.Align.RIGHT, true)
    }

    /** [s] on up to two lines of width [w]. */
    private fun twoLines(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, w: Float) {
        text.textSize = size; text.typeface = Typeface.DEFAULT
        var n = text.breakText(s, true, w, null)
        if (n < s.length) s.lastIndexOf(' ', n).let { if (it > n / 2) n = it }
        write(c, s.substring(0, n), x, y, size, color, w)
        if (n < s.length) write(c, s.substring(n).trim(), x, y + size + 4f, size, color, w)
    }

    /** A notification: app icon, app name, title, two lines of text and its buttons. */
    private fun drawNotice(c: Canvas, act: LandAct, l: Float, y: Float, w: Float) {
        mark(c, act, l + 18f, y + 24f, 46f, (255 * fade).toInt())
        val x = l + 78f
        val room = w - 96f
        write(c, act.appName, x, y + 25f, 11f, act.color, room, bold = true)
        write(c, act.title, x, y + 45f, 15f, Color.WHITE, room, bold = true)
        twoLines(c, act.sub, x, y + 64f, 12.5f, 0xB3FFFFFF.toInt(), room)
        val n = act.buttons.size
        if (n > 0) {
            val bw = (w - 36f - (n - 1) * 10f) / n
            act.buttons.forEachIndexed { i, btn ->
                val bl = l + 18f + i * (bw + 10f)
                button(c, btn, RectF(bl, y + 108f, bl + bw, y + 150f))
            }
        }
    }

    private fun button(c: Canvas, btn: LandButton, r: RectF) {
        if (btn.color != 0) { fill.color = btn.color } else fill.color = 0x1CFFFFFF
        fill.alpha = (Color.alpha(fill.color) * fade).toInt()
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        val icon = btn.icon
        if (icon != null) LandIcons.draw(c, icon, r.centerX(), r.centerY(), 22f, Color.WHITE, (255 * fade).toInt())
        else write(c, btn.label, r.centerX(), r.centerY() + 5f, 13f, Color.WHITE, r.width() - 10f, Paint.Align.CENTER, true)
        buttonAt.add(RectF(r) to btn)
    }

    private fun drawCard(c: Canvas, act: LandAct) {
        buttonAt.clear()
        stripBox.setEmpty()
        c.save()
        c.clipRect(a.rect(box))
        drawMain(c, act)
        val w = target()[2]
        val l = a.x - w / 2
        others(act).forEachIndexed { i, other ->
            val top = a.y + cardH(act) + i * ROW
            val row = RectF(l + 10f, top, l + w - 10f, top + ROW - 8f)
            fill.color = Color.WHITE; fill.alpha = (24 * fade).toInt()
            c.drawRoundRect(row, 22f, 22f, fill)
            mark(c, other, row.left + 8f, top + 6f, 36f, (255 * fade).toInt())
            write(c, other.title, row.left + 54f, top + 21f, 13f, Color.WHITE, w - 150f, bold = true)
            write(c, other.sub, row.left + 54f, top + 38f, 11f, 0x99FFFFFF.toInt(), w - 150f)
            write(c, other.side(), row.right - 14f, top + 29f, 13f, other.color, 64f, Paint.Align.RIGHT, true)
            // a tap on a row brings that activity up as the main card
            buttonAt.add(row to LandButton(other.title, 0, null) { Thunderland.focus = other.type; Thunderland.refresh() })
        }
        if (stripH(act) > 0f) drawStrip(c, l, a.y + cardH(act) + others(act).size * ROW, w)
        c.restore()
    }

    /** Recent apps in one line that slides left and right. */
    private fun drawStrip(c: Canvas, l: Float, top: Float, w: Float) {
        val apps = Thunderland.recent
        stripBox.set(l + 14f, top, l + w - 14f, top + STRIP - 8f)
        scrollMax = max(0f, apps.size * TILE - stripBox.width())
        scroll = scroll.coerceIn(0f, scrollMax)
        c.save()
        c.clipRect(stripBox)
        apps.forEachIndexed { i, (icon, run) ->
            val x = stripBox.left + i * TILE - scroll + (TILE - 42f) / 2f
            if (x > stripBox.right || x + 42f < stripBox.left) return@forEachIndexed
            c.save()
            c.translate(x, top + 4f); c.scale(42f / 96f, 42f / 96f)
            icon.setBounds(0, 0, 96, 96); icon.alpha = (255 * fade).toInt(); icon.draw(c)
            c.restore()
            val hit = RectF(x - 6f, top, x + 48f, top + 50f)
            if (hit.intersect(stripBox)) buttonAt.add(hit to LandButton("", 0, null, run))
        }
        c.restore()
    }

    private fun drawMain(c: Canvas, act: LandAct) {
        val to = target()
        val w = to[2]
        val l = a.x - w / 2
        val y = a.y
        val gray = 0x99FFFFFF.toInt()
        if (act.type == "notif") { drawNotice(c, act, l, y, w); return }
        mark(c, act, l + 18f, y + 18f, 52f, (255 * fade).toInt())
        val reserve = if (act.ringing) 140f else if (act.type == "music") 50f else 70f
        write(c, act.title, l + 82f, y + 40f, 16f, Color.WHITE, w - 82f - reserve, bold = true)
        write(c, if (act.ringing) act.sub.ifEmpty { "Incoming call" } else act.sub.ifEmpty { act.side() }, l + 82f, y + 60f, 12f, gray, w - 82f - reserve)
        val p = act.progress()
        fun bar(top: Float) {
            fill.color = 0x26FFFFFF; fill.alpha = (38 * fade).toInt()
            c.drawRoundRect(l + 18f, top, l + w - 18f, top + 6f, 3f, 3f, fill)
            fill.color = if (act.type == "music") Color.WHITE else act.color; fill.alpha = (255 * fade).toInt()
            c.drawRoundRect(l + 18f, top, l + 18f + (w - 36f) * p.coerceIn(0f, 1f), top + 6f, 3f, 3f, fill)
        }
        when {
            act.type == "music" -> {
                bars(c, act, l + w - 20f, y + 44f, 1f)
                if (p >= 0f) bar(y + 88f)
                act.times?.invoke()?.let { (played, full) ->
                    write(c, played, l + 18f, y + 110f, 11f, gray, 70f)
                    write(c, full, l + w - 18f, y + 110f, 11f, gray, 70f, Paint.Align.RIGHT)
                }
                act.buttons.forEachIndexed { i, btn ->
                    val mid = a.x + (i - 1) * 76f
                    LandIcons.draw(c, btn.icon ?: "play", mid, y + 140f, 30f, Color.WHITE, (255 * fade).toInt())
                    buttonAt.add(RectF(mid - 30f, y + 112f, mid + 30f, y + 170f) to btn)
                }
            }
            act.type == "charge" -> {
                write(c, act.side(), l + w - 20f, y + 54f, 30f, act.color, 100f, Paint.Align.RIGHT, true)
                bar(y + 86f)
            }
            act.ringing -> act.buttons.forEachIndexed { i, btn ->
                val right = l + w - 18f - (act.buttons.size - 1 - i) * 60f
                button(c, btn, RectF(right - 48f, y + 20f, right, y + 68f))
            }
            act.type == "progress" && act.buttons.isEmpty() -> {
                write(c, act.side(), l + w - 18f, y + 49f, 17f, act.color, 64f, Paint.Align.RIGHT, true)
                bar(y + 76f)
            }
            else -> {
                write(c, act.side(), l + w - 18f, y + 49f, 17f, act.color, 64f, Paint.Align.RIGHT, true)
                if (p >= 0f) bar(y + 74f)
                val n = act.buttons.size
                if (n > 0) {
                    val bw = (w - 36f - (n - 1) * 10f) / n
                    act.buttons.forEachIndexed { i, btn ->
                        val bl = l + 18f + i * (bw + 10f)
                        button(c, btn, RectF(bl, y + 86f, bl + bw, y + 134f))
                    }
                }
            }
        }
    }

    private fun frame(c: Canvas) {
        val s = Thunderland
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) .016f else min((now - last) / 1000f, .032f)
        last = now
        t += dt
        val live = s.current
        if (live != null) { ghost = live; ghostWings = s.hidden }
        val leaving = live == null && leaveDone != null
        val act = live ?: if (leaving) ghost else null
        val to = target()
        to[3] += dragY; to[2] -= abs(dragY) * .5f; to[0] += dragX
        val bTo = bubble(to)
        // opening overshoots a little, closing settles without a bounce
        val closing = to[2] < a.w - 1f
        repeat(4) { a.step(to, dt / 4, if (closing) 320f else 260f, if (closing) 34f else 25f); b.step(bTo, dt / 4, 190f, 22f) }
        val wingTo = if (s.hidden && live != null) 1f else 0f
        wingV += ((wingTo - wing) * 240f - wingV * 19f) * dt
        wing += wingV * dt
        goo.invalidate()

        c.scale(d, d)
        val key = "${s.focus}${s.open}${s.hidden}${act?.ringing}"
        if (!leaving && key != shownKey) { shownKey = key; fade = 0f; shownAt = t }
        if (act != null) {
            framed(c) { drawWings(c, act) }
            fade = if (leaving) (1f - (now - leftAt) / 160f).coerceIn(0f, 1f)
                else ((t - shownAt - .08f) * 7f).coerceIn(0f, 1f)
            // the content grows with the shape and never spills out of it
            val showBody = if (leaving) !ghostWings else !s.hidden
            if (showBody && fade > 0f) {
                c.save()
                c.clipRect(a.rect(box))
                val grow = .88f + .12f * fade
                c.scale(grow, grow, a.x, a.y + a.h / 2)
                if (s.open) drawCard(c, act) else drawCapsule(c, act)
                c.restore()
            }
            val other = second?.let { s.acts[it] }
            if (other != null) {
                if (s.hidden) { if (b.w > 21f) mark(c, other, b.x - 7f, b.y + 4f, 14f, 255) }
                else if (b.w > 30f) mark(c, other, b.x - 11f, b.y + 7f, 22f, 255)
            }
            // the thunder line on the notch: it keeps running in the Naag style, in Cloud only while no card is open
            if ((s.naag || !s.open) && act.type != "idle") framed(c) {
                val path = notchPath()
                line.color = act.color; line.strokeWidth = 2f; line.alpha = 70
                c.drawPath(path, line)
                measure.setPath(path, false)
                val len = measure.length
                val from = (t * .45f % 1.35f - .35f) * len
                dash.reset()
                measure.getSegment(max(0f, from), min(len, from + len * .35f), dash, true)
                line.alpha = 255; line.strokeWidth = 2.5f
                c.drawPath(dash, line)
            }
        }
        val resting = live?.type == "idle" && s.hidden
        if (resting && s.playOn && s.naag && !land && naag.gone && now > nextPlay) {
            naag.play(wingIn + wingLen - 6f)
            nextPlay = now + 20_000L
        }
        if (s.naag && !land) {   // the Naag lives on the upright screen only
            naag.frame(c, dt, act?.color ?: 0xFF8FA8FF.toInt(), s.ringing && s.focus == "call")
            if (naag.gone && act == null && !s.naagOut) top.post { s.safe { s.refresh() } }
        }
        if (leaving && (now - leftAt > 450L || (a.w < 25f && a.h < 22f && abs(wing) < .03f))) {
            val done = leaveDone
            top.post { s.safe { done?.invoke() } }
        }
        val moving = leaving || a.speed > 1f || b.speed > 1f || abs(wingV) > .02f || fade < 1f || (s.naag && !land && !naag.gone) || s.open
        val tall = land || s.naag && !naag.gone && !naag.local || s.naagOut
        if (tall != (drawH == screen.height())) top.post { s.safe { fit() } }
        // at rest with nothing going on, a slow tick saves the battery
        if (moving) top.postInvalidateOnAnimation() else top.postInvalidateDelayed(if (resting) 500L else 33L)
    }

    private var shownAt = 0f

    private companion object { const val ROW = 56f; const val STRIP = 60f; const val TILE = 56f }
}
