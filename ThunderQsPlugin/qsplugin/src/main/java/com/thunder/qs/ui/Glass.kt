package com.thunder.qs.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.consume
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thunder.glass.GlassEngine
import com.thunder.glass.KyantThumb

private class Holder {
    var coords: LayoutCoordinates? = null
    val radii = FloatArray(8)
}

/**
 * Live glass behind this element, drawn by the engine (backdrop blur, refraction, rim). [surface] is the engine's
 * surface name ("tiles", "notifications", "media", ...), [tintKey] its tint setting (percent). The engine says
 * false when glass is off / not ready: [fallback] is drawn instead, so the panel is never see-through-empty.
 */
fun Modifier.glass(
    surface: String,
    radius: Dp,
    tintKey: String?,
    tint: Color,
    fallback: Color,
    frame: () -> Int
): Modifier = composed {
    val view = LocalView.current
    val holder = remember { Holder() }
    this
        .onGloballyPositioned { holder.coords = it }
        .drawBehind {
            frame() // read: a new backdrop frame redraws this
            val c = holder.coords
            val pos = if (c != null && c.isAttached) c.positionInRoot() else Offset.Zero
            val r = radius.toPx()
            java.util.Arrays.fill(holder.radii, r)
            var drawn = false
            drawIntoCanvas { canvas ->
                drawn = GlassEngine.drawRegionAt(
                    view, canvas.nativeCanvas, surface, 0f, 0f, size.width, size.height, holder.radii, pos.x, pos.y
                )
            }
            if (!drawn) drawRoundRect(fallback, size = Size(size.width, size.height), cornerRadius = CornerRadius(r))
            val amount = if (tintKey == null) 0f else GlassEngine.tint(tintKey)
            if (amount > 0f) drawRoundRect(tint.copy(alpha = amount * tint.alpha), cornerRadius = CornerRadius(r))
        }
}

/** Frost saturation of every card (1 = none). */
const val FROST_SATURATION = 1.5f

/**
 * Cheap surface: blurred backdrop + saturation [FROST_SATURATION] + tint. No refraction / rim / shadow passes, so it
 * costs a lot less than [glass]. This is what everything in the panel uses except the few glass spots.
 */
fun Modifier.frost(
    radius: Dp,
    tintKey: String?,
    tint: Color,
    fallback: Color,
    frame: () -> Int,
    blur: Dp = 14.dp
): Modifier = composed {
    val view = LocalView.current
    val holder = remember { Holder() }
    this
        .onGloballyPositioned { holder.coords = it }
        .drawBehind {
            frame()
            val c = holder.coords
            val pos = if (c != null && c.isAttached) c.positionInRoot() else Offset.Zero
            val r = radius.toPx()
            java.util.Arrays.fill(holder.radii, r)
            var drawn = false
            drawIntoCanvas { canvas ->
                drawn = GlassEngine.drawFrost(
                    view, canvas.nativeCanvas, 0f, 0f, size.width, size.height, holder.radii,
                    pos.x, pos.y, blur.toPx(), FROST_SATURATION
                )
            }
            if (!drawn) drawRoundRect(fallback, size = Size(size.width, size.height), cornerRadius = CornerRadius(r))
            val amount = if (tintKey == null) 0f else GlassEngine.tint(tintKey)
            if (amount > 0f) drawRoundRect(tint.copy(alpha = amount * tint.alpha), cornerRadius = CornerRadius(r))
        }
}

/** Glass slider: the engine's lens thumb ([KyantThumb]) over a track. value 0..1. */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    onDone: () -> Unit = {}
) {
    val density = LocalDensity.current.density
    val thumb = remember { KyantThumb() }
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    val inactive = if (isSystemInDarkTheme()) Color(0x5C787880) else Color(0x33787878)
    val surface = if (isSystemInDarkTheme()) Color(0xFF2C2C30) else Color(0xFFF2F2F7)
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(Unit) {
                val inset = thumb.sliderInset(density)
                fun map(x: Float) = ((x - inset) / (size.width - 2f * inset)).coerceIn(0f, 1f)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    onValueChange(map(down.position.x))
                    down.consume()
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            onValueChange(map(change.position.x))
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    pressed = false
                    onDone()
                }
            }
            .drawBehind {
                drawIntoCanvas {
                    thumb.drawSlider(
                        it.nativeCanvas, 0f, size.width, size.height / 2f, value, false, press, 0f, density,
                        accent.toArgb(), inactive.toArgb(), surface.toArgb(), 1f
                    )
                }
            }
    )
}

/** Glass switch (engine lens thumb on a track that blends from grey to [accent]). */
@Composable
fun GlassSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, accent: Color, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val thumb = remember { KyantThumb() }
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    val position by animateFloatAsState(
        if (checked) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow), label = "position"
    )
    val off = if (isSystemInDarkTheme()) Color(0x5C787880) else Color(0x33787878)
    val surface = if (isSystemInDarkTheme()) Color(0xFF2C2C30) else Color(0xFFF2F2F7)
    Box(
        modifier
            .size(56.dp, 32.dp)
            .pointerInput(checked) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onCheckedChange(!checked) }
                )
            }
            .drawBehind {
                val track = lerp(off, accent, position.coerceIn(0f, 1f))
                drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2f))
                drawIntoCanvas {
                    thumb.drawToggle(
                        it.nativeCanvas, 0f, 0f, size.width, size.height, position, press, 0f, density,
                        track.toArgb(), surface.toArgb(), 1f
                    )
                }
            }
    )
}
