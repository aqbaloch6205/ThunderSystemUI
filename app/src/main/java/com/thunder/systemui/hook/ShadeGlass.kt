package com.thunder.systemui.hook

import android.graphics.*
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceControl
import android.view.View
import android.view.ViewTreeObserver
import java.util.WeakHashMap
import java.util.function.ObjIntConsumer

/**
 * v98: real glass, the ThunderGlassEngine way. The screen behind the shade is captured (own window excluded), blurred here and drawn
 * through a lens shader, so it does not need the window blur at all. One capture per shade open.
 */
object ShadeGlass {
    private const val TAG = "ThunderShadeGlass"
    private const val SCALE = 0.25f
    private const val TILE_BLUR_DP = 8f
    private const val SHEET_BLUR_DP = 18f

    private val main = Handler(Looper.getMainLooper())
    private val worker by lazy { Handler(HandlerThread("ShadeGlass").apply { start() }.looper) }
    private var tile: Bitmap? = null
    private var sheet: Bitmap? = null
    private var generation = 0
    /** v115: no capture before this time: during a rotation the display shows the system's snapshot of the OLD screen, our shade included. */
    private var notBefore = 0L
    private var old: Bitmap? = null
    private var fadeStart = 0L
    private const val ROTATE_SETTLE_MS = 700L
    private const val FADE_MS = 220f

    fun rotating() { generation++; notBefore = SystemClock.uptimeMillis() + ROTATE_SETTLE_MS }

    /** The view whose onDraw is running; its screen position maps the capture under each plate. */
    var host: View? = null
        set(v) { field = v; dx = 0f; dy = 0f }
    /** The canvas translation inside [host] (grid scroll, pager), so a plate samples where it really is on screen. */
    var dx = 0f
    var dy = 0f
    private val hosts = WeakHashMap<View, IntArray>()
    private var watched: View? = null
    private val tmp = IntArray(2)

    /** Follows the "Liquid glass panel" switch. Off = nothing is captured or drawn. */
    var enabled = false
        set(v) { field = v }

    val ready get() = enabled && tile != null
    val hasPicture get() = sheet != null

    /** The open motion is running: views only move, their pictures are not recorded again. */
    var frozen = false

    /** The sheet (blurred backdrop, cheap) follows every frame. */
    private var live: View? = null
    /** The sheet is sampled where it is now; every other view where its layout puts it, whatever animation is moving it. */
    private fun place(v: View, out: IntArray) {
        if (v === live) { v.getLocationOnScreen(out); return }
        var x = 0
        var y = 0
        var cur: View = v
        while (true) {
            val p = cur.parent as? View ?: break
            x += cur.left - p.scrollX; y += cur.top - p.scrollY
            cur = p
        }
        cur.getLocationOnScreen(out)
        out[0] += x; out[1] += y
    }

    private val follow = ViewTreeObserver.OnPreDrawListener {
        if (enabled) for ((v, at) in hosts) {
            if (!v.isAttachedToWindow) continue
            place(v, tmp)
            if (tmp[0] != at[0] || tmp[1] != at[1]) { at[0] = tmp[0]; at[1] = tmp[1]; v.invalidate() }
        }
        true
    }

    /** Call when the shade starts to open. */
    fun grab(skin: View) {
        // v119: with the switch off nothing is captured or blurred (it ran on every open and cost frames)
        if (!enabled) { drop(); return }
        if (watched !== skin) { skin.viewTreeObserver.addOnPreDrawListener(follow); watched = skin }
        attempt(skin, ++generation, 0)
    }

    private fun attempt(skin: View, gen: Int, tries: Int) {
        if (gen != generation) return
        val wait = notBefore - SystemClock.uptimeMillis()
        if (wait > 0) { main.postDelayed({ attempt(skin, gen, tries) }, wait); return }
        val d = skin.resources.displayMetrics.density
        val displayId = skin.display?.displayId ?: 0
        try {
            val own = View::class.java.getMethod("getViewRootImpl").invoke(skin)
            val surface = own?.javaClass?.getMethod("getSurfaceControl")?.invoke(own) as? SurfaceControl
            // v115: without a valid own surface the capture fails ("Exclude layer is null") or contains the shade itself: try again shortly
            if (surface == null || !surface.isValid) {
                if (tries < 20) main.postDelayed({ attempt(skin, gen, tries + 1) }, 32L)
                else Log.w(TAG, "no window surface, capture skipped")
                return
            }
            capture(displayId, surface) { shot ->
                worker.post {
                    try {
                        val a = blur(shot, TILE_BLUR_DP * d * SCALE)
                        val b = blur(shot, SHEET_BLUR_DP * d * SCALE)
                        main.post {
                            if (gen == generation) {
                                old = sheet; fadeStart = SystemClock.uptimeMillis()
                                shaders.clear(); tile = a; sheet = b; picture++; redraw(skin)
                            }
                        }
                    } catch (t: Throwable) { Log.w(TAG, "blur failed", t) }
                }
            }
        } catch (t: Throwable) { Log.w(TAG, "capture failed", t) }
    }

    /** Changes with every new picture. */
    var picture = 0
        private set

    /** Shade closed: cancel a running capture, keep the last picture (the next open swaps in the new one). */
    fun closed() { generation++; old = null }

    fun drop() { generation++; tile = null; sheet = null; old = null; shaders.clear() }

    private fun redraw(v: View) {
        v.invalidate()
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) redraw(v.getChildAt(i))
    }

    // ---- capture (hidden API, we run inside SystemUI) ----

    private var pending: Any? = null

    private fun cls(suffix: String): Class<*> =
        try { Class.forName("android.window.ScreenCaptureInternal$suffix") }
        catch (_: ClassNotFoundException) { Class.forName("android.window.ScreenCapture$suffix") }

    private fun capture(displayId: Int, exclude: SurfaceControl, done: (Bitmap) -> Unit) {
        val consumer = ObjIntConsumer<Any?> { buffer, status ->
            if (buffer == null) { Log.w(TAG, "no buffer, status $status"); return@ObjIntConsumer }
            try {
                val bmp = buffer.javaClass.getMethod("asBitmap").invoke(buffer) as? Bitmap
                (buffer.javaClass.getMethod("getHardwareBuffer").invoke(buffer) as? HardwareBuffer)?.close()
                if (bmp != null) done(bmp)
            } catch (t: Throwable) { Log.w(TAG, "result failed", t) }
        }
        val listener = cls("\$ScreenCaptureListener").declaredConstructors
            .first { it.parameterTypes.singleOrNull() == ObjIntConsumer::class.java }
            .apply { isAccessible = true }.newInstance(consumer)
        pending = listener
        val builder = cls("\$CaptureArgs\$Builder").getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        fun set(name: String, value: Any) {
            builder.javaClass.methods.first { it.name == name && it.parameterTypes.size == 1 }.invoke(builder, value)
        }
        set("setFrameScale", SCALE)
        set("setExcludeLayers", arrayOf(exclude))
        val args = builder.javaClass.getMethod("build").invoke(builder)
        val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
        wm.javaClass.methods.first { it.name == "captureDisplay" && it.parameterTypes.size == 3 }.invoke(wm, displayId, args, listener)
    }

    // ---- blur ----

    private val images = ArrayDeque<Pair<Image, ImageReader>>()

    /** Creating a renderer is expensive: one is kept (worker thread only). */
    private val renderer by lazy { HardwareRenderer() }

    private fun blur(src: Bitmap, radius: Float): Bitmap {
        val reader = ImageReader.newInstance(src.width, src.height, PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        val node = RenderNode("shadeBlur")
        node.setPosition(0, 0, src.width, src.height)
        node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        node.beginRecording().drawBitmap(src, 0f, 0f, null)
        node.endRecording()
        val r = renderer
            r.setSurface(reader.surface)
            r.setContentRoot(node)
            r.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image = reader.acquireNextImage()!!
            val buffer = image.hardwareBuffer!!
            val out = Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB))!!
            buffer.close()
            images.addLast(image to reader)
            while (images.size > 6) images.removeFirst().let { it.first.close(); it.second.close() }
        node.discardDisplayList()
        return out
    }

    // ---- draw ----

    private val lens by lazy {
        RuntimeShader("""
            uniform shader image;
            uniform float2 origin;
            uniform float2 size;
            uniform float radius;
            uniform float edge;
            uniform float rimWidth;
            float shape(float2 p) {
                float2 q = abs(p - origin - size * 0.5) - (size * 0.5 - radius);
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            }
            half4 main(float2 p) {
                float2 e = float2(1.0, 0.0);
                float d = shape(p);
                // inside the plate nothing bends and nothing shines: one sample and done (most pixels)
                if (d < -edge) {
                    half4 m = image.eval(p);
                    half ml = dot(m.rgb, half3(0.2126, 0.7152, 0.0722));
                    m.rgb = clamp(mix(half3(ml), m.rgb, 1.15), 0.0, 1.0) * (1.0 - mix(0.04, 0.34, smoothstep(0.45, 0.95, float(ml))));
                    m.a = 1.0;
                    return m;
                }
                float2 n = float2(shape(p + e.xy) - shape(p - e.xy), shape(p + e.yx) - shape(p - e.yx));
                n = n / max(length(n), 0.0001);
                float band = clamp(1.0 + d / max(edge, 1.0), 0.0, 1.0);
                float bend = band * band * band;
                float2 off = -n * edge * bend;
                half4 c;
                c.r = image.eval(p + off * 1.06).r;
                c.g = image.eval(p + off).g;
                c.b = image.eval(p + off * 0.94).b;
                c.a = 1.0;
                half luma = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
                c.rgb = clamp(mix(half3(luma), c.rgb, 1.15), 0.0, 1.0);
                // bright screens behind are pulled down more, so white icons and text stay readable
                c.rgb *= 1.0 - mix(0.04, 0.34, smoothstep(0.45, 0.95, float(luma)));
                float light = clamp(dot(n, float2(-0.55, -0.835)), 0.0, 1.0);
                // clear glass edge: bright from both diagonal ends, tinted by the colour behind it
                float back = clamp(dot(n, float2(0.55, 0.835)), 0.0, 1.0);
                float lit = smoothstep(-rimWidth, 0.0, d) * (0.30 + 0.55 * light + 0.40 * back) + bend * 0.14 * (light + back);
                half3 glow = mix(half3(1.0), clamp(c.rgb * 1.8, 0.0, 1.0), 0.35);
                c.rgb = mix(c.rgb, glow, half(clamp(lit, 0.0, 1.0)));
                return c;
            }
        """)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val shaders = WeakHashMap<Bitmap, BitmapShader>()
    private val sheetPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.25f) })
    }

    private fun source(bmp: Bitmap): BitmapShader? {
        val v = host ?: return null
        val at = hosts.getOrPut(v) { IntArray(2) }
        place(v, at)
        val m = v.resources.displayMetrics
        if ((bmp.width > bmp.height) == (m.widthPixels > m.heightPixels)) {
            matrix.setScale(1f / SCALE, 1f / SCALE)
            matrix.postTranslate(-at[0] - dx, -at[1] - dy)
        } else {
            // the picture from before the rotation, shown until the new one arrives: center crop, so it covers the screen
            val k = maxOf(m.widthPixels / bmp.width.toFloat(), m.heightPixels / bmp.height.toFloat())
            matrix.setScale(k, k)
            matrix.postTranslate((m.widthPixels - bmp.width * k) / 2f - at[0] - dx, (m.heightPixels - bmp.height * k) / 2f - at[1] - dy)
        }
        // one shader per picture (two pictures), only the matrix changes: no allocation per plate per frame
        val sh = shaders.getOrPut(bmp) { BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR } }
        sh.setLocalMatrix(matrix)
        return sh
    }

    /** The lens under a plate. Draw it BEFORE the plate's tint. Returns false = no picture yet. */
    fun under(c: Canvas, r: RectF, rad: Float, d: Float): Boolean {
        val bmp = tile?.takeIf { enabled } ?: return false
        if (!c.isHardwareAccelerated || r.width() <= 0f || r.height() <= 0f) return false
        return try {
            val src = source(bmp) ?: return false
            val radius = minOf(rad, r.width() / 2f, r.height() / 2f)
            lens.setInputShader("image", src)
            lens.setFloatUniform("origin", r.left, r.top)
            lens.setFloatUniform("size", r.width(), r.height())
            lens.setFloatUniform("radius", radius)
            lens.setFloatUniform("edge", minOf(minOf(r.width(), r.height()) * 0.28f, 16f * d).coerceAtLeast(1f))
            lens.setFloatUniform("rimWidth", 1.6f * d)
            paint.shader = lens
            c.drawRoundRect(r, radius, radius, paint)
            true
        } catch (t: Throwable) { Log.w(TAG, "lens failed", t); false }
    }

    /** The blurred screen behind the whole sheet. */
    fun backdrop(c: Canvas, path: Path): Boolean {
        val bmp = sheet ?: return false
        if (!c.isHardwareAccelerated) return false
        live = host
        val t = ((SystemClock.uptimeMillis() - fadeStart) / FADE_MS).coerceIn(0f, 1f)
        val prev = old?.takeIf { t < 1f }
        if (prev != null) {
            sheetPaint.shader = source(prev) ?: return false
            c.drawPath(path, sheetPaint)
        } else old = null
        sheetPaint.shader = source(bmp) ?: return false
        sheetPaint.alpha = if (prev != null) (t * 255).toInt() else 255
        c.drawPath(path, sheetPaint)
        sheetPaint.alpha = 255
        if (prev != null) host?.postInvalidateOnAnimation()
        return true
    }
}
