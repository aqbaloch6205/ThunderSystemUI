package com.thunder.systemui.hook

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import android.view.View

/**
 * v180: 5 ripple, 6 vortex, 7 shutters, 8 pixels.
 *
 * v171: the AGSL open styles of the shade. One shader over the whole panel, so blur, fade and stretch move together.
 * p = how far the shade is open (0..1, from the spring), drop = the finger.
 */
class OpenLiquid(private val density: Float) {
    private var shader: RuntimeShader? = null
    private var failed = false
    private var on: View? = null
    private var follow = Float.NaN

    /** True while the drop is still sliding towards the finger. */
    var chasing = false
        private set

    fun apply(v: View, style: Int, p: Float, fingerX: Float) {
        if (p >= 0.995f || failed || v.width <= 0 || v.height <= 0) { clear(); return }
        try {
            val s = shader ?: RuntimeShader(SRC).also { shader = it }
            if (on !== v) { clear(); on = v }
            val at = IntArray(2)
            v.getLocationOnScreen(at)
            val x = if (fingerX > 0f) fingerX - at[0] else v.width / 2f
            // the drop lags a little behind the finger, like water
            follow = if (follow.isNaN()) x else follow + (x - follow) * 0.2f
            chasing = kotlin.math.abs(x - follow) > 1f
            s.setFloatUniform("res", v.width.toFloat(), v.height.toFloat())
            s.setFloatUniform("dropX", follow)
            s.setFloatUniform("p", p.coerceIn(0f, 1f))
            s.setFloatUniform("d", density)
            s.setFloatUniform("style", style.toFloat())
            v.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "img"))
        } catch (t: Throwable) {
            failed = true
            Log.w("ThunderSkin", "open shader failed", t)
            clear()
        }
    }

    fun clear() {
        on?.setRenderEffect(null)
        on = null
        follow = Float.NaN
        chasing = false
    }

    private companion object {
        const val SRC = """
            uniform shader img;
            uniform float2 res;
            uniform float dropX;
            uniform float p;
            uniform float d;
            uniform float style;

            half4 main(float2 q) {
                float t = 1.0 - p;
                float2 s = q;
                float blur = 0.0;
                float vis = 1.0;
                float rim = 0.0;
                if (style < 2.5) {
                    // water drop: the lower edge bulges under the finger and pours the panel down
                    float k = (q.x - dropX) / (res.x * 0.26);
                    float bell = exp(-k * k);
                    float front = p * (res.y + 100.0 * d) + 170.0 * d * sin(p * 3.14159) * bell;
                    float edge = front - q.y;
                    vis = smoothstep(0.0, 70.0 * d, edge) * smoothstep(0.0, 0.18, p);
                    blur = d * (12.0 * t + 24.0 * t * (1.0 - smoothstep(0.0, 260.0 * d, edge)));
                    s.x = dropX + (q.x - dropX) * (1.0 + 0.22 * t * bell);
                    s.y = q.y - 40.0 * d * t * bell;
                    float r = (edge - 14.0 * d) / (8.0 * d);
                    rim = exp(-r * r) * t * bell * 0.3;
                } else if (style < 3.5) {
                    // bloom: everything comes into focus out of the upper middle
                    float2 c = float2(res.x * 0.5, res.y * 0.3);
                    s = c + (q - c) * (1.0 + 0.14 * t);
                    blur = 10.0 * d * t * t;
                    vis = smoothstep(0.0, 0.7, p);
                } else if (style < 4.5) {
                    // cascade: a soft wave from the top, each line settles after the one above
                    float l = smoothstep(0.0, 1.0, p * 1.6 - (q.y / res.y) * 0.6);
                    s.y = q.y + 70.0 * d * (1.0 - l);
                    blur = 10.0 * d * (1.0 - l) * (1.0 - l);
                    vis = l;
                } else if (style < 5.5) {
                    // ripple: rings of water run out from under the finger and set the panel down
                    float2 c = float2(dropX, res.y * 0.16);
                    float2 v = q - c;
                    float dist = max(length(v), 1.0);
                    float edge = p * (length(res) + 120.0 * d) - dist;
                    float w = sin(edge / (17.0 * d)) * exp(-max(edge, 0.0) / (150.0 * d)) * t;
                    s = q + v / dist * w * 22.0 * d;
                    vis = smoothstep(0.0, 90.0 * d, edge) * smoothstep(0.0, 0.12, p);
                    blur = 8.0 * d * t * t;
                    rim = max(w, 0.0) * 0.35 * vis;
                } else if (style < 6.5) {
                    // vortex: the panel unwinds out of a swirl
                    float2 c = float2(dropX, res.y * 0.34);
                    float2 v = q - c;
                    float a = t * t * 2.6 * exp(-length(v) / (res.x * 0.75));
                    float2 rv = float2(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a));
                    s = c + rv * (1.0 + 0.3 * t * t);
                    blur = 8.0 * d * t;
                    vis = smoothstep(0.0, 0.65, p);
                } else if (style < 7.5) {
                    // shutters: six glass slats slide in, one after another, from above and below
                    float sw = res.x / 6.0;
                    float i = floor(q.x / sw);
                    float l = smoothstep(0.0, 1.0, p * 1.75 - i * 0.14);
                    float k = 1.0 - l;
                    float dir = mod(i, 2.0) < 0.5 ? 1.0 : -1.0;
                    float mid = (i + 0.5) * sw;
                    s = float2(mid + (q.x - mid) * (1.0 + 0.55 * k), q.y + dir * 150.0 * d * k * k);
                    vis = l;
                    blur = 4.0 * d * k;
                    float e = (q.x - i * sw - sw * l) / (5.0 * d);
                    rim = exp(-e * e) * k * l * 0.6;
                } else {
                    // pixels: big blocks sharpen into the panel
                    float size = 1.0 + 34.0 * d * t * t;
                    s = (floor(q / size) + 0.5) * size;
                    vis = smoothstep(0.0, 0.55, p);
                }
                half4 col = img.eval(s);
                if (blur > 0.5) {
                    for (int i = 0; i < 16; i++) {
                        float a = float(i) * 2.399963;
                        float rr = sqrt((float(i) + 0.5) / 16.0) * blur;
                        col += img.eval(s + float2(cos(a), sin(a)) * rr);
                    }
                    col /= 17.0;
                }
                col *= vis;
                return col + half4(rim) * (1.0 - col.a);
            }
        """
    }
}
