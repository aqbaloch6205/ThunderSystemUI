package com.thunder.systemui

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface

/**
 * IMS call icons (VoLTE, VoNR, VoWiFi) in a few looks. The ROM shows one of four icons per technology:
 * [SINGLE] (one SIM phone), [SIM1] / [SIM2] (IMS registered on that SIM only) and [DUAL] (both SIMs). The ROM already
 * picks the right one; this only redraws it. Every glyph is drawn in a 16 unit high box (the stock vector height).
 * VoLTE / HD look = the OEM vectors, so they match the OEM icons exactly.
 */
object ImsArt {
    const val STOCK = 0   // the ROM's own vector
    const val VOLTE = 1   // "VoLTE" letters, small SIM digit box(es) on the right
    const val HD = 2      // "HD" in a rounded box, SIM digit(s) on the right
    const val K4 = 3      // "4K" cut out of a rounded box, SIM digit(s) on the right
    // v66: more looks. Ids are append-only (the setting stores the id).
    const val K2 = 4      // "2K" cut out of a box
    const val K8 = 5      // "8K" cut out of a box
    const val UHD = 6     // "UHD" cut out of a box
    const val FHD = 7     // "FHD" cut out of a box
    const val HDPLUS = 8  // "HD+" cut out of a box
    const val PILL = 9    // VoLTE / VoNR / VoWiFi cut out of a full pill
    const val HD_LINE = 10   // "HD" inside an outlined box
    const val VOLTE_LINE = 11 // VoLTE / VoNR / VoWiFi inside an outlined pill
    const val PLAIN = 12  // bold VoLTE / VoNR / VoWiFi text, no box
    const val CALL_HD = 13 // phone handset + "HD"
    // v66b: the quirky ones
    const val BOLT = 14     // lightning bolt + "HD"
    const val HEART = 15    // heart with "HD" punched out
    const val STAR = 16     // star + "HD"
    const val UNDER = 17    // "HD" with a thick underline
    const val BRACKET = 18  // [HD]
    const val TICKET = 19   // ticket with side notches, "HD" punched out
    const val SPLIT = 20    // filled "Vo" + outlined "LTE"
    const val LIVE = 21     // live dot + VoLTE / VoNR / VoWiFi
    const val BARS = 22     // "HD" + three rising bars
    const val THUNDER = 23  // the Thunder look: pill with a lightning bolt and VoLTE / VoNR / VoWiFi both punched out
    const val count = 24

    const val TECH_LTE = 0
    const val TECH_NR = 1
    const val TECH_WIFI = 2

    const val SINGLE = 0
    const val SIM1 = 1
    const val SIM2 = 2
    const val DUAL = 3

    fun name(style: Int): String = when (style) {
        VOLTE -> "VoLTE"
        HD -> "HD"
        K4 -> "4K"
        K2 -> "2K"
        K8 -> "8K"
        UHD -> "UHD"
        FHD -> "FHD"
        HDPLUS -> "HD+"
        PILL -> "Pill"
        HD_LINE -> "HD Line"
        VOLTE_LINE -> "VoLTE Line"
        PLAIN -> "Plain"
        CALL_HD -> "Call HD"
        BOLT -> "Bolt"
        HEART -> "Heart"
        STAR -> "Star"
        UNDER -> "Underline"
        BRACKET -> "Bracket"
        TICKET -> "Ticket"
        SPLIT -> "Split"
        LIVE -> "Live"
        BARS -> "HD Bars"
        THUNDER -> "Thunder"
        else -> "Stock"
    }

    /** The ROM's icon resources (from the smali ImsIconSet: single, sim1, sim2, dual): tech and kind, null = not an IMS icon. */
    fun classify(res: Int): Pair<Int, Int>? = when (res) {
        0x7f0807fb -> TECH_LTE to SINGLE
        0x7f0807fc -> TECH_LTE to SIM1
        0x7f0807fe -> TECH_LTE to SIM2
        0x7f0807fd -> TECH_LTE to DUAL
        0x7f0807ff -> TECH_NR to SINGLE
        0x7f080800 -> TECH_NR to SIM1
        0x7f080802 -> TECH_NR to SIM2
        0x7f080801 -> TECH_NR to DUAL
        0x7f080803 -> TECH_WIFI to SINGLE
        0x7f080804 -> TECH_WIFI to SIM1
        0x7f080806 -> TECH_WIFI to SIM2
        0x7f080805 -> TECH_WIFI to DUAL
        else -> null
    }

    // ---- the OEM vector paths (viewport units, 16 high) ----------------------------------------------------------
    private const val VO = "M4.98 7.42c-0.04 0-0.09-0.01-0.12-0.04-0.04-0.03-0.07-0.06-0.08-0.11L3.24 2.24C3.22 2.18 3.22 2.12 3.25 2.08 3.3 2.03 3.34 2 3.4 2h0.85c0.04 0 0.08 0.02 0.1 0.04 0.04 0.03 0.06 0.06 0.07 0.1l0.82 3.02 0.16 0.6h0.02l0.15-0.6 0.82-3.03c0-0.04 0.02-0.07 0.05-0.1 0.03-0.02 0.07-0.03 0.1-0.03h0.84c0.06 0 0.1 0.02 0.13 0.07 0.04 0.04 0.04 0.1 0.02 0.15L5.96 7.27C5.94 7.32 5.92 7.35 5.88 7.38S5.8 7.42 5.75 7.42H4.98Zm4.33 0.1C8.75 7.52 8.29 7.34 7.94 7 7.6 6.65 7.42 6.19 7.42 5.62V5.29c0-0.58 0.17-1.04 0.52-1.38 0.35-0.35 0.8-0.52 1.37-0.52 0.55 0 1 0.18 1.36 0.52 0.35 0.35 0.53 0.8 0.53 1.38v0.33c0 0.57-0.18 1.03-0.53 1.38-0.35 0.34-0.8 0.52-1.36 0.52Zm0-0.99c0.22 0 0.4-0.08 0.54-0.24 0.14-0.16 0.21-0.37 0.21-0.62V5.24c0-0.25-0.07-0.46-0.2-0.62C9.7 4.46 9.52 4.38 9.3 4.38c-0.23 0-0.41 0.08-0.55 0.24C8.62 4.78 8.55 5 8.55 5.24v0.43c0 0.25 0.07 0.46 0.2 0.62 0.15 0.16 0.33 0.24 0.56 0.24Z"
    private const val LTE = "M3.8 14c-0.06 0-0.1-0.02-0.14-0.06-0.04-0.03-0.06-0.08-0.06-0.13V8.78c0-0.04 0.02-0.08 0.05-0.12 0.03-0.03 0.08-0.05 0.12-0.05h0.81c0.05 0 0.09 0.02 0.12 0.05 0.04 0.04 0.06 0.08 0.06 0.12v4.15h1.72c0.04 0 0.08 0.01 0.1 0.05 0.04 0.03 0.06 0.06 0.06 0.1v0.76c0 0.04-0.02 0.08-0.05 0.12C6.56 13.97 6.52 14 6.48 14H3.79Zm3.91 0.02c-0.04 0-0.08-0.02-0.12-0.05-0.03-0.04-0.05-0.08-0.05-0.13V9.2H8.7v4.65c0 0.05-0.01 0.1-0.05 0.13-0.03 0.03-0.07 0.05-0.12 0.05h-0.8ZM6.47 9.7c-0.04 0-0.08-0.02-0.11-0.05C6.33 9.62 6.3 9.58 6.3 9.54V8.79c0-0.04 0.02-0.08 0.05-0.11 0.03-0.03 0.07-0.05 0.11-0.05h3.29c0.04 0 0.08 0.02 0.11 0.05C9.9 8.7 9.92 8.75 9.92 8.79v0.75c0 0.04-0.02 0.08-0.05 0.11C9.84 9.68 9.8 9.7 9.76 9.7H6.47Zm4.25 4.3c-0.05 0-0.1-0.02-0.13-0.06-0.04-0.03-0.06-0.08-0.06-0.13V8.82c0-0.05 0.02-0.1 0.06-0.13 0.03-0.04 0.08-0.06 0.13-0.06h2.75c0.04 0 0.08 0.02 0.11 0.05 0.03 0.03 0.05 0.07 0.05 0.11v0.75c0 0.04-0.02 0.08-0.05 0.11-0.03 0.03-0.07 0.04-0.11 0.04h-1.8v3.25h1.84c0.05 0 0.09 0.01 0.12 0.04s0.05 0.07 0.05 0.11v0.75c0 0.04-0.02 0.08-0.05 0.12C13.6 13.97 13.56 14 13.5 14h-2.79Zm0.48-2.23V10.8h2.06c0.04 0 0.07 0.01 0.1 0.04s0.04 0.06 0.04 0.1v0.68c0 0.04-0.01 0.08-0.04 0.1-0.03 0.04-0.06 0.05-0.1 0.05H11.2Z"
    /** Box with a "1" cut out, low right (IMS on SIM 1 only). */
    private const val BOX1_LOW = "M18.17 8.58c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.52-0.05 0.1-0.12 0.18-0.22 0.22C18.6 14 18.45 14 18.17 14H15.8c-0.28 0-0.42 0-0.53-0.06-0.1-0.04-0.17-0.12-0.22-0.22C15 13.62 15 13.48 15 13.2V9.94l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.12 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08 0.07-0.02 0.14-0.02 0.28-0.02h1.94Zm-1.13 1.1h-0.02l-1.19 0.87-0.01 0.02v0.03l0.37 0.5 0.02 0.02h0.03l0.52-0.39v2.13c0 0.01 0 0.02 0.02 0.03l0.03 0.01h0.7 0.03l0.01-0.04V9.71 9.7l-0.03-0.02h-0.48Z"
    /** Box with a "2" cut out, low right (IMS on SIM 2 only, and the low box of both). */
    private const val BOX2_LOW = "M18.17 8.58c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.52-0.05 0.1-0.12 0.18-0.22 0.22C18.6 14 18.45 14 18.17 14H15.8c-0.28 0-0.42 0-0.53-0.06-0.1-0.04-0.17-0.12-0.22-0.22C15 13.62 15 13.48 15 13.2V9.94l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.12 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08 0.07-0.02 0.14-0.02 0.28-0.02h1.94ZM16.95 9.6c-0.19 0-0.35 0.03-0.49 0.1-0.13 0.06-0.25 0.15-0.35 0.27-0.1 0.12-0.17 0.25-0.21 0.39l-0.07 0.22 0.02 0.02 0.6 0.15h0.03c0.01 0 0.03-0.03 0.05-0.1l0.08-0.19c0.03-0.05 0.07-0.09 0.12-0.11 0.04-0.03 0.1-0.05 0.18-0.05 0.1 0 0.18 0.03 0.23 0.1 0.05 0.05 0.08 0.13 0.08 0.24 0 0.11-0.05 0.24-0.16 0.38-0.1 0.14-0.23 0.28-0.36 0.42l-0.79 0.84v0.01l-0.01 0.02v0.55l0.01 0.03h0.03 2.14 0.03l0.01-0.03v-0.64l-0.01-0.02-0.03-0.01h-1.12v-0.02l0.55-0.58c0.16-0.17 0.28-0.32 0.37-0.47 0.1-0.15 0.14-0.33 0.14-0.53 0-0.28-0.1-0.52-0.3-0.7-0.18-0.2-0.44-0.29-0.77-0.29Z"
    /** Box with a "1" cut out, high right (the top box of both). */
    private const val BOX1_HIGH = "M18.17 2c0.28 0 0.42 0 0.53 0.05 0.1 0.05 0.17 0.13 0.22 0.22 0.05 0.1 0.05 0.25 0.05 0.53v3.82c0 0.28 0 0.42-0.05 0.53-0.05 0.1-0.12 0.17-0.22 0.22-0.1 0.05-0.25 0.05-0.53 0.05H15.8c-0.28 0-0.42 0-0.53-0.05-0.1-0.05-0.17-0.13-0.22-0.22C15 7.04 15 6.9 15 6.62V3.36l0.01-0.2c0-0.05 0.02-0.09 0.04-0.13l0.12-0.16 0.43-0.56c0.1-0.11 0.13-0.17 0.19-0.21 0.05-0.04 0.1-0.07 0.16-0.08C16.02 2 16.1 2 16.23 2h1.94Zm-1.13 1.1h-0.02l-1.19 0.87-0.01 0.02v0.03l0.37 0.5c0 0.02 0.01 0.02 0.02 0.02h0.03l0.52-0.39v2.13c0 0.01 0 0.02 0.02 0.03l0.03 0.01h0.7 0.03l0.01-0.04V3.13 3.11L17.51 3.1h-0.48Z"
    /** "HD" cut out of a rounded box. */
    private const val HD_BOX = "M12.7 2c1.68 0 2.52 0 3.16 0.33 0.57 0.28 1.03 0.74 1.31 1.3 0.33 0.65 0.33 1.49 0.33 3.17v2.4c0 1.68 0 2.52-0.33 3.16-0.28 0.57-0.74 1.03-1.3 1.31C15.21 14 14.37 14 12.7 14H7.3c-1.68 0-2.52 0-3.16-0.33-0.57-0.28-1.03-0.74-1.31-1.3C2.5 11.71 2.5 10.87 2.5 9.2V6.8c0-1.68 0-2.52 0.33-3.16 0.28-0.57 0.74-1.03 1.3-1.31C4.79 2 5.63 2 7.3 2h5.4ZM5.29 5.4c-0.06 0-0.12 0.02-0.16 0.07C5.1 5.5 5.07 5.57 5.07 5.63v4.75c0 0.06 0.02 0.11 0.06 0.16 0.04 0.04 0.1 0.06 0.16 0.06h1.04c0.06 0 0.11-0.02 0.15-0.06 0.05-0.05 0.07-0.1 0.07-0.16V8.65h1.66v1.73c0 0.06 0.02 0.11 0.06 0.16 0.05 0.04 0.1 0.06 0.16 0.06h1.04c0.06 0 0.12-0.02 0.16-0.06 0.04-0.05 0.07-0.1 0.07-0.16V5.62c0-0.06-0.03-0.11-0.07-0.15C9.59 5.42 9.53 5.4 9.47 5.4H8.43c-0.06 0-0.11 0.02-0.16 0.07-0.04 0.04-0.06 0.1-0.06 0.16v1.64H6.55V5.63c0-0.07-0.02-0.12-0.07-0.16C6.44 5.42 6.38 5.4 6.33 5.4H5.29Zm5.65 0.02c-0.06 0-0.12 0.03-0.17 0.08-0.05 0.04-0.07 0.1-0.07 0.17v4.66c0 0.07 0.02 0.13 0.07 0.18 0.05 0.04 0.1 0.07 0.17 0.07h1.74c0.78 0 1.42-0.24 1.9-0.7 0.5-0.48 0.74-1.1 0.74-1.88 0-0.77-0.25-1.4-0.73-1.86-0.5-0.48-1.13-0.72-1.91-0.72h-1.74Zm1.63 1.37c0.37 0 0.67 0.1 0.9 0.31 0.22 0.22 0.34 0.52 0.34 0.92s-0.12 0.71-0.34 0.93c-0.23 0.22-0.53 0.33-0.9 0.32h-0.39V6.8h0.39Z"
    /** Plain digits of the HD look: "1" high right, "2" low right. */
    private const val DIGIT1 = "M19.71 7L19.68 7l-0.02-0.04V3.72l-0.8 0.59h-0.03L18.8 4.3l-0.48-0.67L18.3 3.6c0-0.02 0-0.03 0.02-0.04l1.65-1.2L20 2.34h0.02 0.63 0.03l0.02 0.04v4.56L20.67 7l-0.04 0.02h-0.92Z"
    private const val DIGIT2 = "M18.51 13.5c-0.01 0-0.03 0-0.04-0.02l-0.02-0.04v-0.72-0.03l0.02-0.01 1.2-1.3c0.18-0.2 0.35-0.4 0.5-0.6 0.14-0.2 0.22-0.4 0.22-0.58 0-0.17-0.04-0.3-0.13-0.4-0.09-0.1-0.21-0.14-0.37-0.14-0.11 0-0.2 0.02-0.28 0.06-0.08 0.05-0.14 0.11-0.2 0.2-0.04 0.08-0.09 0.17-0.12 0.28-0.03 0.1-0.06 0.16-0.07 0.17H19.2l-0.8-0.22s-0.02 0-0.02-0.02l0.08-0.32c0.07-0.2 0.17-0.38 0.3-0.54 0.14-0.17 0.3-0.3 0.5-0.4 0.2-0.09 0.42-0.13 0.69-0.13 0.45 0 0.82 0.13 1.09 0.4 0.27 0.26 0.4 0.6 0.4 1 0 0.3-0.06 0.55-0.19 0.76-0.13 0.22-0.3 0.45-0.55 0.7l-0.87 0.95 0.01 0.03h1.7l0.03 0.01 0.01 0.03v0.83l-0.01 0.04-0.03 0.01H18.5Z"

    /** Material "favorite" heart and "star" (Apache 2.0), 24 unit viewport. */
    private const val HEART_D = "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"
    private const val STAR_D = "M12 17.27L18.18 21l-1.64-7.03L22 9.24l-7.19-.61L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21z"

    /** Material "call" handset (Apache 2.0), 24 unit viewport, used by the Call looks. */
    private const val HANDSET = "M6.62 10.79c1.44 2.83 3.76 5.14 6.59 6.59l2.2-2.2c.27-.27.67-.36 1.02-.24 1.12.37 2.33.57 3.57.57.55 0 1 .45 1 1V20c0 .55-.45 1-1 1-9.39 0-17-7.61-17-17 0-.55.45-1 1-1h3.5c.55 0 1 .45 1 1 0 1.25.2 2.45.57 3.57.11.35.03.74-.25 1.02l-2.2 2.2z"

    /**
     * One drawable shape: [path] in viewport units, the visible window starts at [x0] and is [w] wide, always 16 high.
     * [cut] (optional) is punched out of [path] when drawing. It is NOT subtracted with Path.op: op fails on shapes this
     * small and then the box stayed solid (the black "4K" pill of v65). The cut is drawn with CLEAR in a layer instead.
     */
    private class Glyph(val path: Path, val x0: Float, val w: Float, val cut: Path? = null)

    private val cache = HashMap<Int, Glyph>()
    private val parsed = HashMap<String, Path>()
    private val CLEAR = PorterDuffXfermode(PorterDuff.Mode.CLEAR)

    private fun p(d: String): Path = parsed.getOrPut(d) { SvgPath.parse(d) }
    private fun copy(d: String, dx: Float = 0f, dy: Float = 0f): Path = Path(p(d)).also { if (dx != 0f || dy != 0f) it.offset(dx, dy) }

    private fun textPath(text: String, x: Float, baseline: Float, size: Float): Path {
        val t = Paint(Paint.ANTI_ALIAS_FLAG)
        t.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        t.textSize = size
        return Path().also { t.getTextPath(text, 0, text.length, x, baseline, it) }
    }

    private fun bounds(path: Path): RectF = RectF().also { path.computeBounds(it, true) }

    private val bigText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textSize = 100f // outlines are taken big, then scaled down: small text sizes give distorted outlines
    }

    /** [text] as an outline whose capital letters are [capH] units high: left edge at x = 0, middle of the capitals at y = 0. */
    private fun label(text: String, capH: Float): Path {
        val big = Path()
        bigText.getTextPath(text, 0, text.length, 0f, 0f, big)
        val h = Path()
        bigText.getTextPath("H", 0, 1, 0f, 0f, h)
        val hb = bounds(h)
        val b = bounds(big)
        val s = capH / (hb.bottom - hb.top)
        val m = Matrix()
        m.postTranslate(-b.left, -(hb.top + hb.bottom) / 2f)
        m.postScale(s, s)
        big.transform(m)
        return big
    }

    /** The text of a look. The VoLTE looks follow the technology the ROM reports (VoLTE, VoNR, Wi-Fi calling). */
    private fun labelOf(style: Int, tech: Int): String = when (style) {
        K4 -> "4K"
        K2 -> "2K"
        K8 -> "8K"
        UHD -> "UHD"
        FHD -> "FHD"
        HDPLUS -> "HD+"
        HD_LINE, CALL_HD, BOLT, HEART, STAR, UNDER, BRACKET, TICKET, BARS -> "HD"
        else -> when (tech) { // PILL, VOLTE_LINE, PLAIN
            TECH_NR -> "VoNR"
            TECH_WIFI -> "VoWiFi"
            else -> "VoLTE"
        }
    }

    /** The path [d] (a [k]-scaled icon whose point ([cx], [cy]) goes to ([x], [y])), cached source untouched. */
    private fun mapped(d: String, cx: Float, cy: Float, k: Float, x: Float, y: Float): Path {
        val m = Matrix()
        m.postTranslate(-cx, -cy)
        m.postScale(k, k)
        m.postTranslate(x, y)
        return Path(p(d)).also { it.transform(m) }
    }

    /** A rounded box with a hole (outline look): outer clockwise, inner counter clockwise, so the plain fill leaves the ring. */
    private fun ring(l: Float, r: Float, radius: Float, t: Float): Path = Path().also {
        it.addRoundRect(RectF(l, 2f, r, 14f), radius, radius, Path.Direction.CW)
        it.addRoundRect(RectF(l + t, 2f + t, r - t, 14f - t), (radius - t).coerceAtLeast(0f), (radius - t).coerceAtLeast(0f), Path.Direction.CCW)
    }

    private fun build(style: Int, tech: Int, kind: Int): Glyph {
        val out = Path()
        if (style == VOLTE) {
            // letters + SIM box(es)
            out.addPath(p(VO))
            val right: Float
            if (tech == TECH_LTE) {
                out.addPath(p(LTE)); right = 13.5f
            } else {
                val label = if (tech == TECH_NR) "NR" else "WiFi"
                val lp = textPath(label, 3.25f, 14f, 7.6f)
                out.addPath(lp); right = bounds(lp).right
            }
            val dx = right + 1.5f - 15f // the box column starts 1.5 right of the letters (stock: letters end 13.5, box 15)
            when (kind) {
                SIM1 -> out.addPath(copy(BOX1_LOW, dx))
                SIM2 -> out.addPath(copy(BOX2_LOW, dx))
                DUAL -> { out.addPath(copy(BOX2_LOW, dx)); out.addPath(copy(BOX1_HIGH, dx)) }
            }
            val end = if (kind == SINGLE) right + 1f else 19.75f + dx
            return Glyph(out, 2.25f, end - 2.25f)
        }
        if (style == HD) {
            // the OEM "HD" box, the text is already cut out of the vector
            out.addPath(p(HD_BOX))
            return withDigits(out, null, 2.5f, 17.5f, kind)
        }

        // every other look: a label (text) with or without a box, plain SIM digits on the right
        val text = labelOf(style, tech)
        val capH = when { text.length >= 5 -> 4.6f; text.length == 4 -> 5.0f; else -> 5.4f }
        val tp = label(text, capH)
        val tw = bounds(tp).width()
        val left = 2.5f
        var cut: Path? = null
        val right: Float
        when (style) {
            PLAIN -> {
                right = left + tw
                out.addPath(tp, left, 8f)
            }
            CALL_HD -> {
                val k = 0.62f // handset: the 24 unit icon, its drawn part (3..21) becomes about 11 units
                val hs = Path(p(HANDSET))
                val m = Matrix()
                m.postTranslate(-3f, -12f)
                m.postScale(k, k)
                m.postTranslate(left, 8f)
                hs.transform(m)
                out.addPath(hs)
                val tx = left + 18f * k + 1.3f
                out.addPath(tp, tx, 8f)
                right = tx + tw
            }
            HD_LINE, VOLTE_LINE -> {
                val boxW = if (style == HD_LINE) 15f else tw + 7f
                right = left + boxW
                out.addPath(ring(left, right, if (style == HD_LINE) 3.4f else 6f, 1.2f))
                out.addPath(tp, left + (boxW - tw) / 2f, 8f)
            }
            BOLT -> {
                val bolt = Path()
                bolt.moveTo(8.8f, 2f); bolt.lineTo(3.6f, 9f); bolt.lineTo(6.6f, 9f)
                bolt.lineTo(5.6f, 14f); bolt.lineTo(10.8f, 6.6f); bolt.lineTo(7.8f, 6.6f); bolt.close()
                out.addPath(bolt, left - 3.6f, 0f)
                val tx = left + 7.2f + 1.2f
                out.addPath(tp, tx, 8f)
                right = tx + tw
            }
            HEART -> {
                val k = 0.62f
                out.addPath(mapped(HEART_D, 2f, 12f, k, left, 8f))
                val t2 = label("HD", 3.8f)
                val w2 = bounds(t2).width()
                cut = Path().also { it.addPath(t2, left + (20f * k - w2) / 2f, 7.4f) }
                right = left + 20f * k
            }
            STAR -> {
                val k = 0.62f
                out.addPath(mapped(STAR_D, 2f, 11.5f, k, left, 8f))
                val tx = left + 20f * k + 1.2f
                out.addPath(tp, tx, 8f)
                right = tx + tw
            }
            UNDER -> {
                right = left + tw
                out.addPath(tp, left, 6.6f)
                out.addRect(RectF(left, 11.3f, right, 12.9f), Path.Direction.CW)
            }
            BRACKET -> {
                val lx = left
                val tx = lx + 3.8f
                val rx = tx + tw + 0.8f
                out.addRect(RectF(lx, 2.5f, lx + 1.3f, 13.5f), Path.Direction.CW)
                out.addRect(RectF(lx, 2.5f, lx + 3f, 3.8f), Path.Direction.CW)
                out.addRect(RectF(lx, 12.2f, lx + 3f, 13.5f), Path.Direction.CW)
                out.addRect(RectF(rx + 1.7f, 2.5f, rx + 3f, 13.5f), Path.Direction.CW)
                out.addRect(RectF(rx, 2.5f, rx + 3f, 3.8f), Path.Direction.CW)
                out.addRect(RectF(rx, 12.2f, rx + 3f, 13.5f), Path.Direction.CW)
                out.addPath(tp, tx, 8f)
                right = rx + 3f
            }
            TICKET -> {
                val boxW = tw + 9f
                right = left + boxW
                out.addRoundRect(RectF(left, 2f, right, 14f), 2.5f, 2.5f, Path.Direction.CW)
                cut = Path().also {
                    it.addPath(tp, left + (boxW - tw) / 2f, 8f)
                    it.addCircle(left, 8f, 2f, Path.Direction.CW)
                    it.addCircle(right, 8f, 2f, Path.Direction.CW)
                }
            }
            SPLIT -> {
                val tail = when (tech) { TECH_NR -> "NR"; TECH_WIFI -> "WiFi"; else -> "LTE" }
                val ta = label("Vo", 4.6f)
                val tb = label(tail, 4.6f)
                val wa = bounds(ta).width()
                val wb = bounds(tb).width()
                val boxA = wa + 5f
                val boxB = wb + 5f
                out.addRoundRect(RectF(left, 2f, left + boxA, 14f), 3.4f, 3.4f, Path.Direction.CW)
                cut = Path().also { it.addPath(ta, left + 2.5f, 8f) }
                val bl = left + boxA + 0.8f
                right = bl + boxB
                out.addPath(ring(bl, right, 3.4f, 1.2f))
                out.addPath(tb, bl + 2.5f, 8f)
            }
            LIVE -> {
                out.addCircle(left + 1.8f, 8f, 1.7f, Path.Direction.CW)
                out.addPath(tp, left + 5f, 8f)
                right = left + 5f + tw
            }
            BARS -> {
                out.addPath(tp, left, 8f)
                val bx = left + tw + 1.4f
                val hs = floatArrayOf(3f, 5.5f, 8f)
                for (i in 0..2) out.addRect(RectF(bx + i * 2.3f, 13.2f - hs[i], bx + i * 2.3f + 1.4f, 13.2f), Path.Direction.CW)
                right = bx + 2 * 2.3f + 1.4f
            }
            THUNDER -> {
                val bx = left + 2.8f
                val bolt = Path()
                bolt.moveTo(8.6f, 3.4f); bolt.lineTo(4.4f, 8.8f); bolt.lineTo(6.9f, 8.8f)
                bolt.lineTo(6.1f, 12.6f); bolt.lineTo(10.2f, 7f); bolt.lineTo(7.7f, 7f); bolt.close()
                val tx = bx + 5.8f + 1.6f
                val boxW = (tx - left) + tw + 3.2f
                right = left + boxW
                out.addRoundRect(RectF(left, 2f, right, 14f), 6f, 6f, Path.Direction.CW)
                cut = Path().also {
                    it.addPath(bolt, bx - 4.4f, 0f)
                    it.addPath(tp, tx, 8f)
                }
            }
            else -> { // filled box (or pill) with the text punched out
                val boxW = if (style == PILL) tw + 7f else maxOf(15f, tw + 6f)
                right = left + boxW
                val radius = if (style == PILL) 6f else 3.4f
                out.addRoundRect(RectF(left, 2f, right, 14f), radius, radius, Path.Direction.CW)
                cut = Path().also { it.addPath(tp, left + (boxW - tw) / 2f, 8f) }
            }
        }
        return withDigits(out, cut, left, right, kind)
    }

    /** Adds the plain SIM digit(s) 1 unit right of [right] and works out the visible window. */
    private fun withDigits(out: Path, cut: Path?, left: Float, right: Float, kind: Int): Glyph {
        val d2 = bounds(p(DIGIT2))
        val dx = right + 1f - d2.left
        val low = d2.bottom - bounds(p(DIGIT1)).bottom // the "1" moved down to sit where the "2" sits
        when (kind) {
            SIM1 -> out.addPath(copy(DIGIT1, dx, low))
            SIM2 -> out.addPath(copy(DIGIT2, dx))
            DUAL -> { out.addPath(copy(DIGIT1, dx)); out.addPath(copy(DIGIT2, dx)) }
        }
        val x0 = left - 1f
        val end = (if (kind == SINGLE) right else d2.right + dx) + 1f
        return Glyph(out, x0, end - x0, cut)
    }

    private fun glyph(style: Int, tech: Int, kind: Int): Glyph =
        synchronized(cache) { cache.getOrPut(style * 100 + tech * 10 + kind) { build(style, tech, kind) } }

    /** Width / height of the glyph, so a caller can size its box. Stock (0) is drawn as the VoLTE look (page preview only). */
    fun aspect(style: Int, tech: Int, kind: Int): Float = glyph(norm(style), tech, kind).w / 16f

    private fun norm(style: Int) = if (style <= 0 || style >= count) VOLTE else style

    /** Draws the glyph into a box of height [h] (its width is `h * aspect`) with its top left at the canvas origin. */
    fun draw(c: Canvas, style: Int, tech: Int, kind: Int, h: Float, color: Int, paint: Paint) {
        val g = glyph(norm(style), tech, kind)
        val s = h / 16f
        paint.style = Paint.Style.FILL
        paint.color = color
        c.save()
        c.scale(s, s)
        c.translate(-g.x0, 0f)
        val cut = g.cut
        if (cut == null) {
            c.drawPath(g.path, paint)
        } else {
            val layer = c.saveLayer(g.x0 - 1f, -1f, g.x0 + g.w + 1f, 17f, null)
            c.drawPath(g.path, paint)
            val old = paint.xfermode
            paint.xfermode = CLEAR
            c.drawPath(cut, paint)
            paint.xfermode = old
            c.restoreToCount(layer)
        }
        c.restore()
    }
}

/** Minimal SVG path reader (M L H V C S Q T Z, absolute and relative), what the vector paths above use. */
internal object SvgPath {
    private val token = Regex("([MmLlHhVvCcSsQqTtZz])|([-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?)")

    fun parse(d: String): Path {
        val path = Path()
        val t = token.findAll(d).map { it.value }.toList()
        var i = 0
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var lx = 0f; var ly = 0f // last control point (for S / T)
        var prev = ' '
        var cmd = ' '
        fun num(): Float = t[i++].toFloat()
        while (i < t.size) {
            if (t[i][0].isLetter()) cmd = t[i++][0]
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    path.moveTo(x, y); cx = x; cy = y; sx = x; sy = y
                    cmd = if (rel) 'l' else 'L' // further pairs are lines
                    prev = 'M'
                }
                'L' -> { var x = num(); var y = num(); if (rel) { x += cx; y += cy }; path.lineTo(x, y); cx = x; cy = y; prev = 'L' }
                'H' -> { var x = num(); if (rel) x += cx; path.lineTo(x, cy); cx = x; prev = 'H' }
                'V' -> { var y = num(); if (rel) y += cy; path.lineTo(cx, y); cy = y; prev = 'V' }
                'C' -> {
                    var x1 = num(); var y1 = num(); var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    path.cubicTo(x1, y1, x2, y2, x, y); lx = x2; ly = y2; cx = x; cy = y; prev = 'C'
                }
                'S' -> {
                    var x2 = num(); var y2 = num(); var x = num(); var y = num()
                    if (rel) { x2 += cx; y2 += cy; x += cx; y += cy }
                    val x1 = if (prev == 'C') 2 * cx - lx else cx
                    val y1 = if (prev == 'C') 2 * cy - ly else cy
                    path.cubicTo(x1, y1, x2, y2, x, y); lx = x2; ly = y2; cx = x; cy = y; prev = 'C'
                }
                'Q' -> {
                    var x1 = num(); var y1 = num(); var x = num(); var y = num()
                    if (rel) { x1 += cx; y1 += cy; x += cx; y += cy }
                    path.quadTo(x1, y1, x, y); lx = x1; ly = y1; cx = x; cy = y; prev = 'Q'
                }
                'T' -> {
                    var x = num(); var y = num()
                    if (rel) { x += cx; y += cy }
                    val x1 = if (prev == 'Q') 2 * cx - lx else cx
                    val y1 = if (prev == 'Q') 2 * cy - ly else cy
                    path.quadTo(x1, y1, x, y); lx = x1; ly = y1; cx = x; cy = y; prev = 'Q'
                }
                'Z' -> { path.close(); cx = sx; cy = sy; prev = 'Z' }
                else -> return path
            }
        }
        return path
    }
}
