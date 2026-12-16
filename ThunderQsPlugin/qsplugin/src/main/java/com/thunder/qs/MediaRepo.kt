package com.thunder.qs

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Current media session for the media card. Needs SystemUI's MEDIA_CONTENT_CONTROL (it has it). */
class MediaRepo(private val context: Context) {

    var active by mutableStateOf(false)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var art by mutableStateOf<ImageBitmap?>(null)
    var playing by mutableStateOf(false)

    private var manager: MediaSessionManager? = null
    private var controller: MediaController? = null

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = apply(metadata)
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            playing = state?.state == PlaybackState.STATE_PLAYING
        }
        override fun onSessionDestroyed() = pick(null)
    }

    fun start() {
        try {
            val m = context.getSystemService(MediaSessionManager::class.java) ?: return
            manager = m
            m.addOnActiveSessionsChangedListener(sessions, null)
            pick(m.getActiveSessions(null))
        } catch (_: Throwable) {
            active = false
        }
    }

    fun stop() {
        try { manager?.removeOnActiveSessionsChangedListener(sessions) } catch (_: Throwable) {}
        controller?.unregisterCallback(callback)
        controller = null
    }

    fun toggle() {
        val t = controller?.transportControls ?: return
        if (playing) t.pause() else t.play()
    }

    fun next() = controller?.transportControls?.skipToNext()

    fun previous() = controller?.transportControls?.skipToPrevious()

    private fun pick(list: List<MediaController>?) {
        val next = list?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list?.firstOrNull()
        if (next?.sessionToken == controller?.sessionToken && next != null) return
        controller?.unregisterCallback(callback)
        controller = next
        if (next == null) {
            active = false
            return
        }
        next.registerCallback(callback)
        apply(next.metadata)
        playing = next.playbackState?.state == PlaybackState.STATE_PLAYING
    }

    private fun apply(m: MediaMetadata?) {
        active = m != null
        title = m?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        artist = (m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM)).orEmpty()
        art = (m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON))?.asImageBitmap()
    }
}
