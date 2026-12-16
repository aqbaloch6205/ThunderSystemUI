package com.thunder.qs.ui

import android.app.Notification
import android.text.format.DateUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.consume
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thunder.glass.GlassEngine
import com.thunder.qs.MediaRepo
import com.thunder.qs.Notif
import com.thunder.qs.NotifRepo
import com.thunder.qs.PanelModel
import com.thunder.qs.QsTile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

interface PanelActions {
    fun collapse()
    fun open(n: Notif)
    fun dismiss(n: Notif)
    fun dismissAll()
    fun setBrightness(value: Float)
    fun setVolume(value: Float)
    fun openSettings()
}

private class Palette(val dark: Boolean, val accent: Color) {
    val text = if (dark) Color.White else Color(0xFF101014)
    val sub = text.copy(alpha = 0.66f)
    val veil = if (dark) Color(0xFF1A1A22) else Color.White
    val fallback = if (dark) Color(0x66202028) else Color(0x99FFFFFF)
}

@Composable
fun PanelUi(model: PanelModel, tiles: List<QsTile>, notifs: NotifRepo, media: MediaRepo, actions: PanelActions) {
    val palette = Palette(isSystemInDarkTheme(), colorResource(android.R.color.system_accent1_500))
    val frame: () -> Int = { model.frame.intValue }
    val density = LocalDensity.current
    val top = with(density) { model.statusBarPx.toDp() }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    val dim = remember(model.expanded) { GlassEngine.tint("background_dim") }

    Box(
        Modifier
            .fillMaxSize()
            // backdrop blur of the whole panel is the window's own (compositor) blur, see PanelController: no capture here
            .drawBehind { drawRect(Color.Black.copy(alpha = (dim * model.fraction).coerceIn(0f, 1f))) }
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = top + 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { Header(model, palette, frame, actions) }
            item { TileGrid(tiles, palette, frame) }
            item { LevelCard(model, palette, frame, actions) }
            if (media.active) item { MediaCard(media, palette, frame) }
            item { NotifHeader(notifs, palette, frame, actions) }
            val groups = notifs.list.toList().groupBy { it.pkg }.entries.toList()
            if (groups.isEmpty()) {
                item { Label("No notifications", 14, palette.sub, modifier = Modifier.padding(vertical = 24.dp)) }
            }
            items(groups, key = { it.key }) { (pkg, group) ->
                val open = pkg in expanded
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val shown = if (open) group else group.take(1)
                    shown.forEach { n ->
                        NotifCard(n, model.locked, palette, frame, actions, if (!open && group.size > 1) group.size - 1 else 0) {
                            if (group.size > 1) expanded = if (open) expanded - pkg else expanded + pkg
                        }
                    }
                }
            }
        }
        // grab handle: swipe up to close (touches on the panel never reach the stock shade)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(40.dp)
                .pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = { if (total < -40f) actions.collapse() },
                        onVerticalDrag = { change, dy -> change.consume(); total += dy }
                    )
                }
                .drawBehind {
                    drawRoundRect(
                        palette.text.copy(alpha = 0.4f), Offset(size.width / 2f - 20.dp.toPx(), size.height - 14.dp.toPx()),
                        Size(40.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx())
                    )
                }
        )
    }
}

@Composable
private fun Label(
    text: String, sp: Int, color: Color, weight: FontWeight = FontWeight.Normal, maxLines: Int = 1, modifier: Modifier = Modifier
) {
    BasicText(
        text, modifier, TextStyle(color = color, fontSize = sp.sp, fontWeight = weight),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun Header(model: PanelModel, p: Palette, frame: () -> Int, actions: PanelActions) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(model.fraction > 0f) {
        while (true) {
            now = System.currentTimeMillis()
            delay(10_000)
        }
    }
    val time = remember(now) { SimpleDateFormat("h:mm", Locale.getDefault()).format(Date(now)) }
    val date = remember(now) {
        DateUtils.formatDateTime(context, now, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(time, 40, p.text, FontWeight.Light)
            Label(date, 14, p.sub)
        }
        Label("${model.battery}%", 14, p.sub)
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .size(44.dp)
                .frost(22.dp, "button_tint", p.veil, p.fallback, frame)
                .pointerInput(Unit) { detectTapGestures(onTap = { actions.openSettings() }) }
                .drawBehind { qsIcon(QsIcon.SETTINGS, p.text, 22.dp.toPx()) }
        )
    }
}

@Composable
private fun TileGrid(tiles: List<QsTile>, p: Palette, frame: () -> Int) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tile -> Tile(tile, p, frame, Modifier.weight(1f)) }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(tile: QsTile, p: Palette, frame: () -> Int, modifier: Modifier) {
    val on = tile.active
    val ink = if (on) Color.White else p.text
    Column(
        modifier
            .height(86.dp)
            .frost(26.dp, if (on) "active_tile_tint" else "tile_tint", if (on) p.accent else p.veil, if (on) p.accent.copy(alpha = 0.7f) else p.fallback, frame)
            .pointerInput(tile) { detectTapGestures(onTap = { tile.click() }, onLongPress = { tile.longClick() }) }
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(28.dp).drawBehind { qsIcon(tile.icon, ink, 26.dp.toPx()) })
        Spacer(Modifier.height(6.dp))
        Label(tile.label, 11, ink, FontWeight.Medium)
        tile.sub?.let { Label(it, 10, ink.copy(alpha = 0.75f)) }
    }
}

@Composable
private fun LevelCard(model: PanelModel, p: Palette, frame: () -> Int, actions: PanelActions) {
    Column(
        Modifier
            .fillMaxWidth()
            .frost(26.dp, "brightness_tint", p.veil, p.fallback, frame)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).drawBehind { qsIcon(QsIcon.BRIGHT, p.sub, 22.dp.toPx()) })
            Spacer(Modifier.width(8.dp))
            GlassSlider(model.brightness, actions::setBrightness, p.accent)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).drawBehind { qsIcon(QsIcon.VOLUME, p.sub, 22.dp.toPx()) })
            Spacer(Modifier.width(8.dp))
            GlassSlider(model.volume, actions::setVolume, p.accent)
        }
    }
}

@Composable
private fun MediaCard(media: MediaRepo, p: Palette, frame: () -> Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .glass("media", 26.dp, "media_tint", p.veil, p.fallback, frame) // glass spot 1
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val art = media.art
        if (art != null) {
            Image(art, null, Modifier.size(56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Label(media.title.ifEmpty { "Playing" }, 15, p.text, FontWeight.SemiBold)
            Label(media.artist, 13, p.sub)
        }
        MediaButton(QsIcon.PREVIOUS, p) { media.previous() }
        MediaButton(if (media.playing) QsIcon.PAUSE else QsIcon.PLAY, p) { media.toggle() }
        MediaButton(QsIcon.NEXT, p) { media.next() }
    }
}

@Composable
private fun MediaButton(icon: QsIcon, p: Palette, onClick: () -> Unit) {
    Box(
        Modifier
            .size(42.dp)
            .pointerInput(icon) { detectTapGestures(onTap = { onClick() }) }
            .drawBehind { qsIcon(icon, p.text, 24.dp.toPx()) }
    )
}

@Composable
private fun NotifHeader(notifs: NotifRepo, p: Palette, frame: () -> Int, actions: PanelActions) {
    val anyClearable = notifs.list.any { it.clearable }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("Notifications", 16, p.text, FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (anyClearable) {
            Box(
                Modifier
                    .frost(16.dp, "button_tint", p.veil, p.fallback, frame)
                    .pointerInput(Unit) { detectTapGestures(onTap = { actions.dismissAll() }) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) { Label("Clear all", 13, p.text, FontWeight.Medium) }
        }
    }
}

@Composable
private fun NotifCard(
    n: Notif, locked: Boolean, p: Palette, frame: () -> Int, actions: PanelActions, more: Int, onGroupTap: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val offset = remember(n.key) { Animatable(0f) }
    val hidden = locked && n.visibility != Notification.VISIBILITY_PUBLIC
    val ago = remember(n.whenMs) {
        DateUtils.getRelativeTimeSpanString(n.whenMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    }
    val tint = if (n.color != 0) Color(n.color) else p.sub
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationX = offset.value
                alpha = (1f - abs(offset.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
            }
            .frost(24.dp, "notification_tint", p.veil, p.fallback, frame)
            .pointerInput(n.key) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (n.clearable && abs(offset.value) > size.width * 0.35f) {
                                offset.animateTo(if (offset.value > 0) size.width.toFloat() else -size.width.toFloat())
                                actions.dismiss(n)
                            } else offset.animateTo(0f)
                        }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        scope.launch { offset.snapTo(offset.value + dx) }
                    }
                )
            }
            .pointerInput(n.key, more) {
                detectTapGestures(onTap = { if (more > 0) onGroupTap() else actions.open(n) }, onLongPress = { onGroupTap() })
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            n.icon?.let { Image(it, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(tint)) }
            Spacer(Modifier.width(6.dp))
            Label(n.appName, 12, p.sub, FontWeight.Medium, modifier = Modifier.weight(1f))
            Label(ago, 12, p.sub)
        }
        if (hidden) {
            Label("Content hidden", 14, p.sub)
        } else {
            if (n.title.isNotEmpty()) Label(n.title, 15, p.text, FontWeight.SemiBold)
            if (n.text.isNotEmpty()) Label(n.text, 14, p.text.copy(alpha = 0.85f), maxLines = 3)
        }
        if (more > 0) Label("+$more more", 12, p.accent)
    }
}
