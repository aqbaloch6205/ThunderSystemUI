package com.thunder.qs

import android.app.PendingIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

/** What the Compose UI reads. Written on the main thread only. */
class PanelModel {
    var fraction by mutableFloatStateOf(0f)
    var expanded by mutableStateOf(false)
    var tracking by mutableStateOf(false)
    var qsFraction by mutableFloatStateOf(0f)
    var locked by mutableStateOf(false)
    var brightness by mutableFloatStateOf(0.5f)
    var volume by mutableFloatStateOf(0.5f)
    var battery by mutableIntStateOf(0)
    var statusBarPx by mutableIntStateOf(0)

    /** Bumped on every new backdrop frame so glass draw modifiers run again. */
    val frame = mutableIntStateOf(0)
}

class Notif(
    val key: String,
    val pkg: String,
    val appName: String,
    val title: String,
    val text: String,
    val whenMs: Long,
    val icon: ImageBitmap?,
    val color: Int,
    val intent: PendingIntent?,
    val autoCancel: Boolean,
    val clearable: Boolean,
    val ongoing: Boolean,
    val visibility: Int,
    val rank: Int
)
