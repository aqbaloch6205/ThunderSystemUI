package com.thunder.systemui.hook

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.util.Log
import android.view.View

/**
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
                    // water drop: opens out of the side that was touched, and closes back into it
                    float2 a = float2(dropX, 0.0);
                    float reach = length(float2(max(dropX, res.x - dropX), res.y * 0.75));
                    float far = length((q - a) * float2(1.0, 0.75)) / reach;
                    float l = smoothstep(0.0, 1.0, clamp(p * 1.5 - far * 0.5, 0.0, 1.0));
                    float k = (q.x - dropX) / (res.x * 0.3);
                    float bell = exp(-k * k);
                    float front = p * (res.y + 100.0 * d) + 150.0 * d * sin(p * 3.14159) * bell;
                    float edge = front - q.y;
                    vis = smoothstep(0.0, 170.0 * d, edge) * smoothstep(0.0, 0.85, l);
                    s = a + (q - a) * (1.0 + 0.22 * (1.0 - l));
                    s.y -= 30.0 * d * t * bell;
                    blur = 8.0 * d * (1.0 - l) * (1.0 - l);
                    float r = (edge - 14.0 * d) / (8.0 * d);
                    rim = exp(-r * r) * t * bell * 0.1;
                } else if (style < 3.5) {
                    // bloom: everything comes into focus out of the upper middle
                    float2 c = float2(res.x * 0.5, res.y * 0.3);
                    s = c + (q - c) * (1.0 + 0.14 * t);
                    blur = 10.0 * d * t * t;
                    vis = smoothstep(0.0, 0.7, p);
                } else {
                    // cascade: a soft wave from the top, each line settles after the one above
                    float l = smoothstep(0.0, 1.0, p * 1.6 - (q.y / res.y) * 0.6);
                    s.y = q.y + 70.0 * d * (1.0 - l);
                    blur = 10.0 * d * (1.0 - l) * (1.0 - l);
                    vis = l;
                }
                half4 col = img.eval(s);
                if (blur > 0.5) {
                    // gaussian weights: the far samples count less, so there are no doubled edges
                    float total = 1.0;
                    for (int i = 0; i < 28; i++) {
                        float a = float(i) * 2.399963;
                        float f = (float(i) + 0.5) / 28.0;
                        float w = exp(-2.0 * f);
                        col += img.eval(s + float2(cos(a), sin(a)) * sqrt(f) * blur) * w;
                        total += w;
                    }
                    col /= total;
                }
                col *= vis;
                return col + half4(rim) * (1.0 - col.a);
            }
        """
    }
}
