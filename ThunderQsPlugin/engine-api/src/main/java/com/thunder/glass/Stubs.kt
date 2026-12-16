@file:Suppress("UNUSED_PARAMETER", "unused")

package com.thunder.glass

import android.graphics.Canvas
import android.view.View

// COMPILE-TIME STUBS of the real engine (ThunderGlassEngine, framework.jar). Same names and signatures, no logic.
// Never packaged: qsplugin uses compileOnly. At run time the real classes come from the boot classpath.

object GlassEngine {
    @JvmStatic fun isEnabled(surface: String): Boolean = error("stub")
    @JvmStatic fun tint(key: String): Float = error("stub")

    @JvmStatic
    fun drawRegionAt(
        view: View, canvas: Canvas, surface: String, left: Float, top: Float, width: Float, height: Float,
        radii: FloatArray, viewX: Float, viewY: Float
    ): Boolean = error("stub")

    @JvmStatic
    fun drawFrost(
        view: View, canvas: Canvas, left: Float, top: Float, width: Float, height: Float,
        radii: FloatArray, viewX: Float, viewY: Float, blurRadiusPx: Float, saturation: Float
    ): Boolean = error("stub")
}

object ViewGlass {
    fun addFrameListener(listener: Runnable): Unit = error("stub")
    fun removeFrameListener(listener: Runnable): Unit = error("stub")
}

class KyantThumb {
    fun sliderInset(density: Float): Float = error("stub")

    fun drawToggle(
        canvas: Canvas, left: Float, top: Float, width: Float, height: Float, position: Float, press: Float,
        velocity: Float, density: Float, trackColor: Int, surfaceColor: Int, alpha: Float,
        boundsStart: Float = Float.NEGATIVE_INFINITY, boundsEnd: Float = Float.POSITIVE_INFINITY,
        boundsTop: Float = Float.NEGATIVE_INFINITY, boundsBottom: Float = Float.POSITIVE_INFINITY
    ): Unit = error("stub")

    fun drawSlider(
        canvas: Canvas, boundsStart: Float, boundsEnd: Float, centerY: Float, fraction: Float, rtl: Boolean,
        press: Float, velocity: Float, density: Float, activeColor: Int, inactiveColor: Int, surfaceColor: Int,
        alpha: Float, ticks: Int = 0, tickActiveColor: Int = inactiveColor, tickInactiveColor: Int = activeColor,
        boundsTop: Float = Float.NEGATIVE_INFINITY, boundsBottom: Float = Float.POSITIVE_INFINITY
    ): Unit = error("stub")
}
