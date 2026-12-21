package com.thunder.systemui.hook

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/** v88: Thunder OS tile icons in several looks, our own set on a 24 unit box. Generated; path data uses absolute M L C Q Z only. */
object ThunderGlyphs {
    /** width 0 = filled (even-odd, so inner shapes are holes); onOnly = drawn only while the tile is on. */
    private class Part(val width: Float, data: String, val alpha: Float, val onOnly: Boolean) { val path = parse(data) }

    private fun parse(data: String): Path {
        val p = Path().apply { fillType = Path.FillType.EVEN_ODD }
        val t = data.split(' ').filter { it.isNotEmpty() }
        var i = 0
        fun n() = t[i++].toFloat()
        while (i < t.size) when (t[i++]) {
            "M" -> p.moveTo(n(), n())
            "L" -> p.lineTo(n(), n())
            "C" -> p.cubicTo(n(), n(), n(), n(), n(), n())
            "Q" -> p.quadTo(n(), n(), n(), n())
            "Z" -> p.close()
        }
        return p
    }

    private val icons: Map<String, List<Part>> by lazy {
        mapOf(
            "wifi" to listOf(
                Part(2.5f, "M 2.81 9.31 C 7.88 4.23 16.12 4.23 21.19 9.31", 1.0f, false),
                Part(2.5f, "M 6.13 12.63 C 9.37 9.39 14.63 9.39 17.87 12.63", 1.0f, false),
                Part(0.0f, "M 12 21.2 L 8.6 17.4 Q 12 14.6 15.4 17.4 Z", 1.0f, false)),
            "data" to listOf(
                Part(2.6f, "M 8 19.5 L 8 5 M 3.8 9 L 8 4.8 L 12 9", 1.0f, false),
                Part(2.6f, "M 16 4.5 L 16 19 M 12 15 L 16 19.2 L 20.2 15", 1.0f, false)),
            "bt" to listOf(
                Part(2.2f, "M 6.8 7.6 L 17 16.2 L 12 21 L 12 3 L 17 7.8 L 6.8 16.4", 1.0f, false)),
            "torch" to listOf(
                Part(0.0f, "M 6.5 6.5 L 17.5 6.5 L 17.5 9 L 15 12.2 L 15 20 Q 15 22 13 22 L 11 22 Q 9 22 9 20 L 9 12.2 L 6.5 9 Z M 12.75 12.05 L 9.75 16.40 L 11.78 16.40 L 11.25 19.55 L 14.25 15.20 L 12.22 15.20 Z", 1.0f, false),
                Part(2.0f, "M 7.5 4.3 L 16.5 4.3", 1.0f, false),
                Part(1.8f, "M 12 .9 L 12 1.6 M 5 1.4 L 6 2.3 M 19 1.4 L 18 2.3", 1.0f, true)),
            "plane" to listOf(
                Part(0.0f, "M 12 2 C 13.2 2 14 3 14 4.4 L 14 8.8 L 21.4 13.2 Q 22 13.6 22 14.4 L 22 15.8 L 14 13.4 L 14 17.8 L 16.6 19.8 L 16.6 21.8 L 12 20.6 L 7.4 21.8 L 7.4 19.8 L 10 17.8 L 10 13.4 L 2 15.8 L 2 14.4 Q 2 13.6 2.6 13.2 L 10 8.8 L 10 4.4 C 10 3 10.8 2 12 2 Z", 1.0f, false)),
            "rotate" to listOf(
                Part(2.0f, "M 9.2 4.6 L 4.6 9.2 Q 3.6 10.2 4.6 11.2 L 12.8 19.4 Q 13.8 20.4 14.8 19.4 L 19.4 14.8 Q 20.4 13.8 19.4 12.8 L 11.2 4.6 Q 10.2 3.6 9.2 4.6 Z", 1.0f, false),
                Part(2.0f, "M 13.81 1.76 C 17.79 2.46 21.00 5.40 22.05 9.31", 1.0f, false),
                Part(2.0f, "M 10.19 22.24 C 6.21 21.54 3.00 18.60 1.95 14.69", 1.0f, false)),
            "moon" to listOf(
                Part(0.0f, "M 11 3 C 5.9 3.5 2.5 7.5 2.5 12.3 C 2.5 17.4 6.6 21.5 11.7 21.5 C 16 21.5 19.6 18.6 20.7 14.6 C 19.5 15.3 18.1 15.7 16.6 15.7 C 12.2 15.7 8.6 12.1 8.6 7.7 C 8.6 5.9 9.5 4.3 11 3 Z", 1.0f, false),
                Part(0.0f, "M 18.00 2.00 L 14.00 7.80 L 16.70 7.80 L 16.00 12.00 L 20.00 6.20 L 17.30 6.20 Z", 1.0f, false)),
            "saver" to listOf(
                Part(0.0f, "M 8.5 4 L 15.5 4 Q 19 4 19 7.5 L 19 18.5 Q 19 22 15.5 22 L 8.5 22 Q 5 22 5 18.5 L 5 7.5 Q 5 4 8.5 4 Z M 10.7 9 L 13.3 9 L 13.3 11.7 L 16 11.7 L 16 14.3 L 13.3 14.3 L 13.3 17 L 10.7 17 L 10.7 14.3 L 8 14.3 L 8 11.7 L 10.7 11.7 Z", 1.0f, false),
                Part(0.0f, "M 10 1.5 L 14 1.5 Q 15 1.5 15 2.5 L 15 3.8 Q 15 4.8 14 4.8 L 10 4.8 Q 9 4.8 9 3.8 L 9 2.5 Q 9 1.5 10 1.5 Z", 1.0f, false)),
            "hotspot" to listOf(
                Part(0.0f, "M 14.60 12.00 C 14.60 13.44 13.44 14.60 12.00 14.60 C 10.56 14.60 9.40 13.44 9.40 12.00 C 9.40 10.56 10.56 9.40 12.00 9.40 C 13.44 9.40 14.60 10.56 14.60 12.00 Z", 1.0f, false),
                Part(2.2f, "M 7.76 16.24 C 5.41 13.90 5.41 10.10 7.76 7.76 C 10.10 5.41 13.90 5.41 16.24 7.76 C 18.59 10.10 18.59 13.90 16.24 16.24", 1.0f, false),
                Part(2.2f, "M 5.57 19.66 C 2.35 16.96 1.17 12.53 2.60 8.58 C 4.04 4.63 7.80 2.00 12.00 2.00 C 16.20 2.00 19.96 4.63 21.40 8.58 C 22.83 12.53 21.65 16.96 18.43 19.66", 1.0f, false)),
            "cast" to listOf(
                Part(2.2f, "M 3 8 L 3 7 Q 3 4.5 5.5 4.5 L 18.5 4.5 Q 21 4.5 21 7 L 21 17 Q 21 19.5 18.5 19.5 L 14.5 19.5", 1.0f, false),
                Part(2.2f, "M 3.00 15.80 C 5.21 15.80 7.00 17.59 7.00 19.80", 1.0f, false),
                Part(2.2f, "M 3.00 11.80 C 7.42 11.80 11.00 15.38 11.00 19.80", 1.0f, false),
                Part(0.0f, "M 5.00 19.40 C 5.00 20.28 4.28 21.00 3.40 21.00 C 2.52 21.00 1.80 20.28 1.80 19.40 C 1.80 18.52 2.52 17.80 3.40 17.80 C 4.28 17.80 5.00 18.52 5.00 19.40 Z", 1.0f, false)),
            "nfc" to listOf(
                Part(2.4f, "M 4 16.5 L 4 8 L 10 16 L 10 7.5", 1.0f, false),
                Part(2.2f, "M 13.20 7.32 C 15.60 9.98 15.60 14.02 13.20 16.68", 1.0f, false),
                Part(2.2f, "M 16.77 4.10 C 20.81 8.59 20.81 15.41 16.77 19.90", 1.0f, false)),
            "location" to listOf(
                Part(0.0f, "M 12 2 C 7.6 2 4.5 5.3 4.5 9.6 C 4.5 14.8 10 20.3 12 22 C 14 20.3 19.5 14.8 19.5 9.6 C 19.5 5.3 16.4 2 12 2 Z M 15.00 9.60 C 15.00 11.26 13.66 12.60 12.00 12.60 C 10.34 12.60 9.00 11.26 9.00 9.60 C 9.00 7.94 10.34 6.60 12.00 6.60 C 13.66 6.60 15.00 7.94 15.00 9.60 Z", 1.0f, false)),
            "record" to listOf(
                Part(2.2f, "M 21.20 12.00 C 21.20 17.08 17.08 21.20 12.00 21.20 C 6.92 21.20 2.80 17.08 2.80 12.00 C 2.80 6.92 6.92 2.80 12.00 2.80 C 17.08 2.80 21.20 6.92 21.20 12.00 Z", 1.0f, false),
                Part(0.0f, "M 16.60 12.00 C 16.60 14.54 14.54 16.60 12.00 16.60 C 9.46 16.60 7.40 14.54 7.40 12.00 C 7.40 9.46 9.46 7.40 12.00 7.40 C 14.54 7.40 16.60 9.46 16.60 12.00 Z", 1.0f, false)),
            "dark" to listOf(
                Part(2.2f, "M 21.00 12.00 C 21.00 16.97 16.97 21.00 12.00 21.00 C 7.03 21.00 3.00 16.97 3.00 12.00 C 3.00 7.03 7.03 3.00 12.00 3.00 C 16.97 3.00 21.00 7.03 21.00 12.00 Z", 1.0f, false),
                Part(0.0f, "M 12 3 C 16.97 3 21 7.03 21 12 C 21 16.97 16.97 21 12 21 Z", 1.0f, false)),
            "alarm" to listOf(
                Part(2.2f, "M 19.80 13.20 C 19.80 17.51 16.31 21.00 12.00 21.00 C 7.69 21.00 4.20 17.51 4.20 13.20 C 4.20 8.89 7.69 5.40 12.00 5.40 C 16.31 5.40 19.80 8.89 19.80 13.20 Z", 1.0f, false),
                Part(2.2f, "M 12 9.2 L 12 13.4 L 15 15.2", 1.0f, false),
                Part(2.4f, "M 3 6.4 L 6.6 3 M 21 6.4 L 17.4 3", 1.0f, false)),
            "wallet" to listOf(
                Part(0.0f, "M 6.0 5 L 18.0 5 Q 21.5 5 21.5 8.5 L 21.5 16.5 Q 21.5 20 18.0 20 L 6.0 20 Q 2.5 20 2.5 16.5 L 2.5 8.5 Q 2.5 5 6.0 5 Z M 15.5 10.5 L 19.5 10.5 Q 21.5 10.5 21.5 12.5 L 21.5 13.5 Q 21.5 15.5 19.5 15.5 L 15.5 15.5 Q 13.5 15.5 13.5 13.5 L 13.5 12.5 Q 13.5 10.5 15.5 10.5 Z", 1.0f, false),
                Part(0.0f, "M 17.80 13.00 C 17.80 13.72 17.22 14.30 16.50 14.30 C 15.78 14.30 15.20 13.72 15.20 13.00 C 15.20 12.28 15.78 11.70 16.50 11.70 C 17.22 11.70 17.80 12.28 17.80 13.00 Z", 1.0f, false),
                Part(1.8f, "M 5.5 3.2 L 17 3.2", 0.55f, false)),
            "home" to listOf(
                Part(0.0f, "M 10.6 2.9 Q 12 1.8 13.4 2.9 L 20.3 8.4 Q 21 9 21 10 L 21 19 Q 21 21.5 18.5 21.5 L 5.5 21.5 Q 3 21.5 3 19 L 3 10 Q 3 9 3.7 8.4 Z M 13.15 7.75 L 8.55 14.42 L 11.65 14.42 L 10.85 19.25 L 15.45 12.58 L 12.35 12.58 Z", 1.0f, false)),
        )
    }

    /** Icon name for a tile spec, null = keep the ROM's own drawable. */
    fun nameFor(spec: String, label: String = ""): String? = when (spec.lowercase()) {
        "night" -> "night"
        "inversion" -> "invert"
        "qr_code_scanner" -> "qr"
        "work" -> "work"
        "onehanded" -> "onehand"
        "reduce_brightness" -> "dim"
        "wifi", "internet" -> "wifi"
        "cell", "data" -> "data"
        "bt", "bluetooth" -> "bt"
        "flashlight", "torch" -> "torch"
        "airplane", "plane" -> "plane"
        "rotation", "rotate" -> "rotate"
        "dnd", "modes" -> "moon"
        "battery" -> "saver"
        // AOSP's "saver" is Data Saver; the built-in fallback tiles use it for Battery saver
        "saver" -> if (label.contains("data", true)) "datasaver" else "saver"
        "hotspot" -> "hotspot"
        "cast" -> "cast"
        "nfc" -> "nfc"
        "location" -> "location"
        "screenrecord" -> "record"
        "dark" -> "dark"
        "alarm" -> "alarm"
        "wallet" -> "wallet"
        "controls" -> "home"
        "ringer", "ringmode", "ring_mode" -> "bell"
        "mictoggle" -> "mic"
        "cameratoggle" -> "camera"
        // ROM / app tiles have custom(...) specs, so they are told apart by their name
        else -> label.lowercase().let {
            when {
                "quad dac" in it -> "dac"
                "data card" in it -> "sim"
                it == "blur" -> "blur"
                else -> null
            }
        }
    }

    /** v89: filled OEM icons (ColorOS / vivo manner), the default. */
    const val SOLID = 6
    const val TOON = 0
    const val DOTS = 1
    const val PIXEL = 2
    const val GLITCH = 3
    const val NEON = 4
    const val CLEAN = 5
    val STYLE_NAMES = arrayOf("Toon", "Dots", "Pixel", "Glitch", "Neon", "Clean", "Solid")
    /** `thunder_qs_icon_style`, set by the shade's config read. */
    var style = SOLID

    private val solid: Map<String, List<Part>> by lazy {
            mapOf(
                "wifi" to listOf(Part(2.9f, "M 2.50 9.43 C 4.99 6.85 8.42 5.40 12.00 5.40 C 15.58 5.40 19.01 6.85 21.50 9.43", 1.0f, false), Part(2.9f, "M 6.10 12.90 C 7.65 11.30 9.78 10.40 12.00 10.40 C 14.22 10.40 16.35 11.30 17.90 12.90", 1.0f, false), Part(0.0f, "M 12 21.6 L 8.2 17 Q 12 13.8 15.8 17 Z", 1.0f, false)),
                "data" to listOf(Part(0.0f, "M 10.4 3 L 10.4 21 L 7.2 21 L 7.2 10 L 3 10 Z", 1.0f, false), Part(0.0f, "M 13.6 21 L 13.6 3 L 16.8 3 L 16.8 14 L 21 14 Z", 1.0f, false)),
                "bt" to listOf(Part(2.7f, "M 6.6 7.4 L 17 16.4 L 12 21 L 12 3 L 17 7.6 L 6.6 16.6", 1.0f, false)),
                "torch" to listOf(Part(0.0f, "M 8 2 L 16 2 Q 17 2 17 3 L 17 4 Q 17 5 16 5 L 8 5 Q 7 5 7 4 L 7 3 Q 7 2 8 2 Z", 1.0f, false), Part(0.0f, "M 7 6.3 L 17 6.3 L 17 8.5 L 15 12 L 15 20 Q 15 22 13 22 L 11 22 Q 9 22 9 20 L 9 12 L 7 8.5 Z M 12.0 12.6 L 12.0 12.6 Q 13.1 12.6 13.1 13.7 L 13.1 15.9 Q 13.1 17 12.0 17 L 12.0 17 Q 10.9 17 10.9 15.9 L 10.9 13.7 Q 10.9 12.6 12.0 12.6 Z", 1.0f, false)),
                "plane" to listOf(Part(0.0f, "M 12 2 C 13.2 2 14 3 14 4.4 L 14 8.8 L 21.4 13.2 Q 22 13.6 22 14.4 L 22 15.8 L 14 13.4 L 14 17.8 L 16.6 19.8 L 16.6 21.8 L 12 20.6 L 7.4 21.8 L 7.4 19.8 L 10 17.8 L 10 13.4 L 2 15.8 L 2 14.4 Q 2 13.6 2.6 13.2 L 10 8.8 L 10 4.4 C 10 3 10.8 2 12 2 Z", 1.0f, false)),
                "rotate" to listOf(Part(2.2f, "M 3.17 15.21 C 1.90 11.73 2.80 7.82 5.47 5.24 C 8.14 2.66 12.08 1.89 15.52 3.28", 1.0f, false), Part(0.0f, "M 18.58 4.52 L 15.66 -0.0 L 13.34 5.75 Z", 1.0f, false), Part(2.2f, "M 20.83 8.79 C 22.10 12.27 21.20 16.18 18.53 18.76 C 15.86 21.34 11.92 22.11 8.48 20.72", 1.0f, false), Part(0.0f, "M 5.42 19.48 L 8.34 24.0 L 10.66 18.25 Z", 1.0f, false), Part(0.0f, "M 10.8 8.4 L 13.2 8.4 Q 15.6 8.4 15.6 10.8 L 15.6 13.2 Q 15.6 15.6 13.2 15.6 L 10.8 15.6 Q 8.4 15.6 8.4 13.2 L 8.4 10.8 Q 8.4 8.4 10.8 8.4 Z", 1.0f, false)),
                "moon" to listOf(Part(0.0f, "M 11 2.6 C 5.8 3.1 2.6 7.3 2.6 12.3 C 2.6 17.5 6.8 21.6 12 21.6 C 16.4 21.6 20.1 18.6 21.2 14.4 C 19.8 15.2 18.2 15.6 16.6 15.6 C 12 15.6 8.4 12 8.4 7.4 C 8.4 5.6 9.3 3.9 11 2.6 Z", 1.0f, false)),
                "location" to listOf(Part(0.0f, "M 12 2 C 7.6 2 4.5 5.3 4.5 9.6 C 4.5 14.8 10 20.3 12 22 C 14 20.3 19.5 14.8 19.5 9.6 C 19.5 5.3 16.4 2 12 2 Z M 15.00 9.60 C 15.00 11.26 13.66 12.60 12.00 12.60 C 10.34 12.60 9.00 11.26 9.00 9.60 C 9.00 7.94 10.34 6.60 12.00 6.60 C 13.66 6.60 15.00 7.94 15.00 9.60 Z", 1.0f, false)),
                "hotspot" to listOf(Part(2.6f, "M 8.18 10.44 L 5.21 13.41 C 1.68 16.95 7.05 22.32 10.59 18.79 L 13.13 16.24 C 15.11 14.26 14.83 11.72 13.56 10.44", 1.0f, false), Part(2.6f, "M 15.82 13.56 L 18.79 10.59 C 22.32 7.05 16.95 1.68 13.41 5.21 L 10.87 7.76 C 8.89 9.74 9.17 12.28 10.44 13.56", 1.0f, false)),
                "saver" to listOf(Part(2.0f, "M 5 7 L 16 7 Q 19 7 19 10 L 19 14 Q 19 17 16 17 L 5 17 Q 2 17 2 14 L 2 10 Q 2 7 5 7 Z", 1.0f, false), Part(0.0f, "M 6.0 9.4 L 7.199999999999999 9.4 Q 8.6 9.4 8.6 10.8 L 8.6 13.2 Q 8.6 14.6 7.199999999999999 14.6 L 6.0 14.6 Q 4.6 14.6 4.6 13.2 L 4.6 10.8 Q 4.6 9.4 6.0 9.4 Z", 1.0f, false), Part(2.2f, "M 22 10.5 L 22 13.5", 1.0f, false)),
                "dark" to listOf(Part(2.2f, "M 21.00 12.00 C 21.00 16.97 16.97 21.00 12.00 21.00 C 7.03 21.00 3.00 16.97 3.00 12.00 C 3.00 7.03 7.03 3.00 12.00 3.00 C 16.97 3.00 21.00 7.03 21.00 12.00 Z", 1.0f, false), Part(0.0f, "M 12 3 C 16.97 3 21 7.03 21 12 C 21 16.97 16.97 21 12 21 Z", 1.0f, false)),
                "record" to listOf(Part(2.3f, "M 2.8 8 L 2.8 6.4 Q 2.8 2.8 6.4 2.8 L 8 2.8 M 16 2.8 L 17.6 2.8 Q 21.2 2.8 21.2 6.4 L 21.2 8 M 21.2 16 L 21.2 17.6 Q 21.2 21.2 17.6 21.2 L 16 21.2 M 8 21.2 L 6.4 21.2 Q 2.8 21.2 2.8 17.6 L 2.8 16", 1.0f, false), Part(0.0f, "M 17.00 12.00 C 17.00 14.76 14.76 17.00 12.00 17.00 C 9.24 17.00 7.00 14.76 7.00 12.00 C 7.00 9.24 9.24 7.00 12.00 7.00 C 14.76 7.00 17.00 9.24 17.00 12.00 Z", 1.0f, false)),
                "home" to listOf(Part(0.0f, "M 10.6 2.9 Q 12 1.8 13.4 2.9 L 20.3 8.4 Q 21 9 21 10 L 21 19 Q 21 21.5 18.5 21.5 L 5.5 21.5 Q 3 21.5 3 19 L 3 10 Q 3 9 3.7 8.4 Z M 10.8 12.5 L 13.2 12.5 Q 14.7 12.5 14.7 14.0 L 14.7 20.0 Q 14.7 21.5 13.2 21.5 L 10.8 21.5 Q 9.3 21.5 9.3 20.0 L 9.3 14.0 Q 9.3 12.5 10.8 12.5 Z", 1.0f, false)),
                "wallet" to listOf(Part(0.0f, "M 6.3 4 L 17.7 4 Q 21.5 4 21.5 7.8 L 21.5 16.2 Q 21.5 20 17.7 20 L 6.3 20 Q 2.5 20 2.5 16.2 L 2.5 7.8 Q 2.5 4 6.3 4 Z M 5 8 L 19 8 L 19 10 L 5 10 Z M 5 11.8 L 9.5 11.8 Q 15 16 19 12 L 19 13.6 Q 14 18.6 8.6 13.6 L 5 13.6 Z", 1.0f, false)),
                "cast" to listOf(Part(2.2f, "M 3 8 L 3 7 Q 3 4.5 5.5 4.5 L 18.5 4.5 Q 21 4.5 21 7 L 21 17 Q 21 19.5 18.5 19.5 L 14.5 19.5", 1.0f, false), Part(2.2f, "M 3.00 15.80 C 5.21 15.80 7.00 17.59 7.00 19.80", 1.0f, false), Part(2.2f, "M 3.00 11.80 C 7.42 11.80 11.00 15.38 11.00 19.80", 1.0f, false), Part(0.0f, "M 5.00 19.40 C 5.00 20.28 4.28 21.00 3.40 21.00 C 2.52 21.00 1.80 20.28 1.80 19.40 C 1.80 18.52 2.52 17.80 3.40 17.80 C 4.28 17.80 5.00 18.52 5.00 19.40 Z", 1.0f, false)),
                "nfc" to listOf(Part(2.4f, "M 4 16.5 L 4 8 L 10 16 L 10 7.5", 1.0f, false), Part(2.2f, "M 13.20 7.32 C 15.60 9.98 15.60 14.02 13.20 16.68", 1.0f, false), Part(2.2f, "M 16.77 4.10 C 20.81 8.59 20.81 15.41 16.77 19.90", 1.0f, false)),
                "alarm" to listOf(Part(0.0f, "M 20.60 13.40 C 20.60 18.15 16.75 22.00 12.00 22.00 C 7.25 22.00 3.40 18.15 3.40 13.40 C 3.40 8.65 7.25 4.80 12.00 4.80 C 16.75 4.80 20.60 8.65 20.60 13.40 Z M 10.9 8.4 L 13.1 8.4 L 13.1 12.8 L 16.2 14.7 L 15.1 16.5 L 10.9 14 Z", 1.0f, false), Part(2.6f, "M 3 6.2 L 6.4 3 M 21 6.2 L 17.6 3", 1.0f, false)),
                "night" to listOf(Part(0f, "M 9 4 C 5 5 2.5 8.5 2.5 12.5 C 2.5 17.5 6.5 21.5 11.5 21.5 C 15.5 21.5 19 19 20 15.5 C 13 17 7 11 9 4 Z", 1.0f, false), Part(0f, "M 17 2.5 Q 17.6 6.4 21.5 7 Q 17.6 7.6 17 11.5 Q 16.4 7.6 12.5 7 Q 16.4 6.4 17 2.5 Z", 1.0f, false)),
                "invert" to listOf(Part(2.2f, "M 21.00 12.00 C 21.00 16.97 16.97 21.00 12.00 21.00 C 7.03 21.00 3.00 16.97 3.00 12.00 C 3.00 7.03 7.03 3.00 12.00 3.00 C 16.97 3.00 21.00 7.03 21.00 12.00 Z", 1.0f, false), Part(0f, "M 12 6.5 C 15 6.5 17.5 9 17.5 12 C 17.5 15 15 17.5 12 17.5 Z", 1.0f, false)),
                "datasaver" to listOf(Part(2.6f, "M 12 3 C 17 3 21 7 21 12 C 21 17 17 21 12 21 C 7 21 3 17 3 12 C 3 9.5 4 7.3 5.6 5.7", 1.0f, false), Part(2.4f, "M 12 8 L 12 16 M 8 12 L 16 12", 1.0f, false)),
                "qr" to listOf(Part(0f, "M 3 3 L 11 3 L 11 11 L 3 11 Z M 5.5 5.5 L 8.5 5.5 L 8.5 8.5 L 5.5 8.5 Z", 1.0f, false), Part(0f, "M 13 3 L 21 3 L 21 11 L 13 11 Z M 15.5 5.5 L 18.5 5.5 L 18.5 8.5 L 15.5 8.5 Z", 1.0f, false), Part(0f, "M 3 13 L 11 13 L 11 21 L 3 21 Z M 5.5 15.5 L 8.5 15.5 L 8.5 18.5 L 5.5 18.5 Z", 1.0f, false), Part(0f, "M 13 13 L 16.5 13 L 16.5 16.5 L 13 16.5 Z M 17.5 17.5 L 21.0 17.5 L 21.0 21.0 L 17.5 21.0 Z", 1.0f, false)),
                "dac" to listOf(Part(2.4f, "M 3 11.8 L 3 12.2", 1.0f, false), Part(2.4f, "M 7.5 8 L 7.5 16", 1.0f, false), Part(2.4f, "M 12 3 L 12 21", 1.0f, false), Part(2.4f, "M 16.5 7 L 16.5 17", 1.0f, false), Part(2.4f, "M 21 11.8 L 21 12.2", 1.0f, false)),
                "sim" to listOf(Part(2.2f, "M 9.5 3 L 17 3 Q 19 3 19 5 L 19 19 Q 19 21 17 21 L 7 21 Q 5 21 5 19 L 5 8 Z", 1.0f, false), Part(2f, "M 9 14 L 15.5 14 M 13.5 11.5 L 15.8 14 M 15 17 L 8.5 17 M 10.5 19 L 8.2 17", 1.0f, false)),
                "blur" to listOf(Part(0f, "M 4.70 9.00 C 4.70 9.66 4.16 10.20 3.50 10.20 C 2.84 10.20 2.30 9.66 2.30 9.00 C 2.30 8.34 2.84 7.80 3.50 7.80 C 4.16 7.80 4.70 8.34 4.70 9.00 Z", 1.0f, false), Part(0f, "M 4.70 15.00 C 4.70 15.66 4.16 16.20 3.50 16.20 C 2.84 16.20 2.30 15.66 2.30 15.00 C 2.30 14.34 2.84 13.80 3.50 13.80 C 4.16 13.80 4.70 14.34 4.70 15.00 Z", 1.0f, false), Part(0f, "M 10.20 3.50 C 10.20 4.16 9.66 4.70 9.00 4.70 C 8.34 4.70 7.80 4.16 7.80 3.50 C 7.80 2.84 8.34 2.30 9.00 2.30 C 9.66 2.30 10.20 2.84 10.20 3.50 Z", 1.0f, false), Part(0f, "M 11.10 9.00 C 11.10 10.16 10.16 11.10 9.00 11.10 C 7.84 11.10 6.90 10.16 6.90 9.00 C 6.90 7.84 7.84 6.90 9.00 6.90 C 10.16 6.90 11.10 7.84 11.10 9.00 Z", 1.0f, false), Part(0f, "M 11.10 15.00 C 11.10 16.16 10.16 17.10 9.00 17.10 C 7.84 17.10 6.90 16.16 6.90 15.00 C 6.90 13.84 7.84 12.90 9.00 12.90 C 10.16 12.90 11.10 13.84 11.10 15.00 Z", 1.0f, false), Part(0f, "M 10.20 20.50 C 10.20 21.16 9.66 21.70 9.00 21.70 C 8.34 21.70 7.80 21.16 7.80 20.50 C 7.80 19.84 8.34 19.30 9.00 19.30 C 9.66 19.30 10.20 19.84 10.20 20.50 Z", 1.0f, false), Part(0f, "M 16.20 3.50 C 16.20 4.16 15.66 4.70 15.00 4.70 C 14.34 4.70 13.80 4.16 13.80 3.50 C 13.80 2.84 14.34 2.30 15.00 2.30 C 15.66 2.30 16.20 2.84 16.20 3.50 Z", 1.0f, false), Part(0f, "M 17.10 9.00 C 17.10 10.16 16.16 11.10 15.00 11.10 C 13.84 11.10 12.90 10.16 12.90 9.00 C 12.90 7.84 13.84 6.90 15.00 6.90 C 16.16 6.90 17.10 7.84 17.10 9.00 Z", 1.0f, false), Part(0f, "M 17.10 15.00 C 17.10 16.16 16.16 17.10 15.00 17.10 C 13.84 17.10 12.90 16.16 12.90 15.00 C 12.90 13.84 13.84 12.90 15.00 12.90 C 16.16 12.90 17.10 13.84 17.10 15.00 Z", 1.0f, false), Part(0f, "M 16.20 20.50 C 16.20 21.16 15.66 21.70 15.00 21.70 C 14.34 21.70 13.80 21.16 13.80 20.50 C 13.80 19.84 14.34 19.30 15.00 19.30 C 15.66 19.30 16.20 19.84 16.20 20.50 Z", 1.0f, false), Part(0f, "M 21.70 9.00 C 21.70 9.66 21.16 10.20 20.50 10.20 C 19.84 10.20 19.30 9.66 19.30 9.00 C 19.30 8.34 19.84 7.80 20.50 7.80 C 21.16 7.80 21.70 8.34 21.70 9.00 Z", 1.0f, false), Part(0f, "M 21.70 15.00 C 21.70 15.66 21.16 16.20 20.50 16.20 C 19.84 16.20 19.30 15.66 19.30 15.00 C 19.30 14.34 19.84 13.80 20.50 13.80 C 21.16 13.80 21.70 14.34 21.70 15.00 Z", 1.0f, false)),
                "work" to listOf(Part(0f, "M 5 7 L 19 7 Q 22 7 22 10 L 22 18 Q 22 21 19 21 L 5 21 Q 2 21 2 18 L 2 10 Q 2 7 5 7 Z M 10 12.5 L 14 12.5 L 14 15.0 L 10 15.0 Z", 1.0f, false), Part(2f, "M 8.5 6.5 L 8.5 4.5 Q 8.5 3 10 3 L 14 3 Q 15.5 3 15.5 4.5 L 15.5 6.5", 1.0f, false)),
                "onehand" to listOf(Part(2.2f, "M 8 2.5 L 16 2.5 Q 18.5 2.5 18.5 5 L 18.5 19 Q 18.5 21.5 16 21.5 L 8 21.5 Q 5.5 21.5 5.5 19 L 5.5 5 Q 5.5 2.5 8 2.5 Z", 1.0f, false), Part(2.2f, "M 12 7 L 12 15.5 M 9 12.5 L 12 15.5 L 15 12.5", 1.0f, false)),
                "dim" to listOf(Part(0f, "M 16.50 12.00 C 16.50 14.49 14.49 16.50 12.00 16.50 C 9.51 16.50 7.50 14.49 7.50 12.00 C 7.50 9.51 9.51 7.50 12.00 7.50 C 14.49 7.50 16.50 9.51 16.50 12.00 Z", 1.0f, false), Part(0f, "M 13.10 3.00 C 13.10 3.61 12.61 4.10 12.00 4.10 C 11.39 4.10 10.90 3.61 10.90 3.00 C 10.90 2.39 11.39 1.90 12.00 1.90 C 12.61 1.90 13.10 2.39 13.10 3.00 Z", 1.0f, false), Part(0f, "M 19.50 5.60 C 19.50 6.21 19.01 6.70 18.40 6.70 C 17.79 6.70 17.30 6.21 17.30 5.60 C 17.30 4.99 17.79 4.50 18.40 4.50 C 19.01 4.50 19.50 4.99 19.50 5.60 Z", 1.0f, false), Part(0f, "M 22.10 12.00 C 22.10 12.61 21.61 13.10 21.00 13.10 C 20.39 13.10 19.90 12.61 19.90 12.00 C 19.90 11.39 20.39 10.90 21.00 10.90 C 21.61 10.90 22.10 11.39 22.10 12.00 Z", 1.0f, false), Part(0f, "M 19.50 18.40 C 19.50 19.01 19.01 19.50 18.40 19.50 C 17.79 19.50 17.30 19.01 17.30 18.40 C 17.30 17.79 17.79 17.30 18.40 17.30 C 19.01 17.30 19.50 17.79 19.50 18.40 Z", 1.0f, false), Part(0f, "M 13.10 21.00 C 13.10 21.61 12.61 22.10 12.00 22.10 C 11.39 22.10 10.90 21.61 10.90 21.00 C 10.90 20.39 11.39 19.90 12.00 19.90 C 12.61 19.90 13.10 20.39 13.10 21.00 Z", 1.0f, false), Part(0f, "M 6.70 18.40 C 6.70 19.01 6.21 19.50 5.60 19.50 C 4.99 19.50 4.50 19.01 4.50 18.40 C 4.50 17.79 4.99 17.30 5.60 17.30 C 6.21 17.30 6.70 17.79 6.70 18.40 Z", 1.0f, false), Part(0f, "M 4.10 12.00 C 4.10 12.61 3.61 13.10 3.00 13.10 C 2.39 13.10 1.90 12.61 1.90 12.00 C 1.90 11.39 2.39 10.90 3.00 10.90 C 3.61 10.90 4.10 11.39 4.10 12.00 Z", 1.0f, false), Part(0f, "M 6.70 5.60 C 6.70 6.21 6.21 6.70 5.60 6.70 C 4.99 6.70 4.50 6.21 4.50 5.60 C 4.50 4.99 4.99 4.50 5.60 4.50 C 6.21 4.50 6.70 4.99 6.70 5.60 Z", 1.0f, false)),
                "bell" to listOf(Part(0.0f, "M 12 2.4 C 13 2.4 13.7 3.1 13.7 4.1 C 16.8 4.9 18.6 7.6 18.6 11 L 18.6 15 L 20.4 17.2 Q 21 18.6 19.4 18.6 L 4.6 18.6 Q 3 18.6 3.6 17.2 L 5.4 15 L 5.4 11 C 5.4 7.6 7.2 4.9 10.3 4.1 C 10.3 3.1 11 2.4 12 2.4 Z", 1.0f, false), Part(0.0f, "M 9.4 19.8 L 14.6 19.8 C 14.2 22.6 9.8 22.6 9.4 19.8 Z", 1.0f, false)),
                "mic" to listOf(Part(0.0f, "M 12.0 2.5 L 12.0 2.5 Q 15.4 2.5 15.4 5.9 L 15.4 11.1 Q 15.4 14.5 12.0 14.5 L 12.0 14.5 Q 8.6 14.5 8.6 11.1 L 8.6 5.9 Q 8.6 2.5 12.0 2.5 Z", 1.0f, false), Part(2.0f, "M 19.00 11.00 C 19.00 14.87 15.87 18.00 12.00 18.00 C 8.13 18.00 5.00 14.87 5.00 11.00", 1.0f, false), Part(2.0f, "M 12 18.4 L 12 21.4", 1.0f, false)),
                "camera" to listOf(Part(0.0f, "M 8 4.5 L 16 4.5 L 17.6 7 L 19.5 7 Q 22 7 22 9.5 L 22 17.5 Q 22 20 19.5 20 L 4.5 20 Q 2 20 2 17.5 L 2 9.5 Q 2 7 4.5 7 L 6.4 7 Z M 15.80 13.20 C 15.80 15.30 14.10 17.00 12.00 17.00 C 9.90 17.00 8.20 15.30 8.20 13.20 C 8.20 11.10 9.90 9.40 12.00 9.40 C 14.10 9.40 15.80 11.10 15.80 13.20 Z", 1.0f, false))
            )
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow by lazy { BlurMaskFilter(1.5f, BlurMaskFilter.Blur.NORMAL) }
    private val grids = HashMap<String, BooleanArray>()

    /** Where the Toon eyes sit (24 box). */
    private val eyes = mapOf(
        "wifi" to (12f to 12.5f), "data" to (12f to 11f), "bt" to (11.5f to 12f), "torch" to (12f to 11f), "plane" to (12f to 11.5f),
        "rotate" to (12f to 11.5f), "moon" to (8.5f to 14f), "saver" to (12f to 10.5f), "dark" to (12f to 10f), "location" to (12f to 8.5f)
    )

    /** One pass of the plain icon, shifted by (dx, dy). [line] > 0 draws every part as an outline that wide. */
    private fun plain(c: Canvas, parts: List<Part>, on: Boolean, color: Int, dx: Float = 0f, dy: Float = 0f, line: Float = 0f, motion: String? = null, t: Float = 1f) {
        c.save()
        c.translate(dx, dy)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        for ((i, part) in parts.withIndex()) {
            if (part.onOnly && !on) continue
            paint.color = color
            paint.alpha = ((color ushr 24) * part.alpha).toInt()
            paint.style = if (line > 0f || part.width > 0f) Paint.Style.STROKE else Paint.Style.FILL
            paint.strokeWidth = if (line > 0f) line else part.width
            if (motion != null && t < 1f) {
                c.save()
                paint.alpha = (paint.alpha * IconMotion.part(c, motion, i, on, t)).toInt()
                c.drawPath(part.path, paint)
                c.restore()
            } else c.drawPath(part.path, paint)
        }
        c.restore()
    }

    /** The icon sampled down to n x n cells, for Dots and Pixel. Cached. */
    private fun grid(name: String, parts: List<Part>, on: Boolean, n: Int): BooleanArray = grids.getOrPut("$name/$on/$n") {
        val cell = 8
        val bmp = Bitmap.createBitmap(n * cell, n * cell, Bitmap.Config.ARGB_8888)
        val bc = Canvas(bmp)
        bc.scale(n * cell / 24f, n * cell / 24f)
        plain(bc, parts, on, -1)
        val out = BooleanArray(n * n) { i ->
            var sum = 0
            for (y in 0 until cell) for (x in 0 until cell) sum += bmp.getPixel(i % n * cell + x, i / n * cell + y) ushr 24
            sum / (cell * cell) > 85
        }
        bmp.recycle()
        out
    }

    private fun alphaOf(color: Int, of: Int) = (of and 0x00FFFFFF) or (color and 0xFF000000.toInt())

    fun draw(c: Canvas, name: String, on: Boolean, cx: Float, cy: Float, size: Float, color: Int, look: Int = style, t: Float = 1f) {
        val parts = (if (look == SOLID) solid[name] ?: icons[name] else icons[name] ?: solid[name]) ?: return
        c.save()
        c.translate(cx - size / 2f, cy - size / 2f)
        c.scale(size / 24f, size / 24f)
        when (look) {
            TOON -> {
                if (on) plain(c, parts, on, alphaOf(color, 0xFFBE28), 1.3f, 1.5f)
                plain(c, parts, on, color)
                eyes[name]?.let { (ex, ey) -> drawEyes(c, ex, ey, on, color) }
            }
            DOTS, PIXEL -> {
                val n = if (look == DOTS) 13 else 14
                val g = grid(name, parts, on, n)
                val s = 24f / n
                paint.style = Paint.Style.FILL
                paint.color = color
                for (i in g.indices) if (g[i]) {
                    val x = i % n * s
                    val y = i / n * s
                    if (look == DOTS) c.drawCircle(x + s / 2f, y + s / 2f, s * 0.46f, paint)
                    else c.drawRect(x + 0.07f, y + 0.07f, x + s - 0.07f, y + s - 0.07f, paint)
                }
            }
            GLITCH -> {
                plain(c, parts, on, alphaOf(color, 0x00E6FF), -1.2f, -0.5f)
                plain(c, parts, on, alphaOf(color, 0xFF2D8C), 1.2f, 0.6f)
                plain(c, parts, on, color)
            }
            NEON -> {
                // a light icon (dark tile) gets a cyan tube; a dark or coloured one glows in its own colour
                val light = Color.red(color) > 200 && Color.green(color) > 200 && Color.blue(color) > 200
                val tube = if (light) alphaOf(color, 0x3CF0FF) else color
                paint.maskFilter = glow
                plain(c, parts, on, tube, line = 2.4f)
                plain(c, parts, on, tube, line = 1.6f)
                paint.maskFilter = null
                plain(c, parts, on, if (light) alphaOf(color, 0xE1FFFF) else color, line = 1f)
            }
            else -> plain(c, parts, on, color, motion = if (look == SOLID) name else null, t = t)
        }
        c.restore()
    }

    /** Two cartoon eyes: open while the tile is on, asleep while it is off. */
    private fun drawEyes(c: Canvas, ex: Float, ey: Float, on: Boolean, color: Int) {
        val dark = alphaOf(color, 0x191E37)
        for (side in floatArrayOf(-3f, 3f)) {
            val x = ex + side
            paint.style = Paint.Style.FILL; paint.color = alphaOf(color, 0xFFFFFF); c.drawCircle(x, ey, 2.9f, paint)
            paint.style = Paint.Style.STROKE; paint.color = dark; paint.strokeWidth = 0.8f; c.drawCircle(x, ey, 2.9f, paint)
            if (on) { paint.style = Paint.Style.FILL; c.drawCircle(x + 0.5f, ey + 0.3f, 1.35f, paint) }
            else { paint.strokeWidth = 0.9f; c.drawLine(x - 1.6f, ey + 0.4f, x + 1.6f, ey + 0.4f, paint) }
        }
    }
}
