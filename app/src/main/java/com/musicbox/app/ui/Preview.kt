package com.musicbox.app.ui

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.musicbox.app.data.Library
import com.musicbox.app.data.Track
import com.musicbox.app.play.PlayerHub

/** Маленький плеєр для списку останніх: окремий від нижнього, грає лише поки відкрито рядок пісні. */
@Stable
class Preview(context: Context) {
    private val appCtx = context.applicationContext
    private var player: ExoPlayer? = null
    var trackId by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false)

    var buffering by mutableStateOf(false)
    var onStreamError: (() -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing = isPlaying
        }

        override fun onPlayerError(error: PlaybackException) {
            val report = onStreamError ?: return   // локальні файли — як і раніше
            stop()
            report()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            buffering = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED) playing = false
        }
    }

    private fun get(): ExoPlayer {
        val p = player
        if (p != null) return p
        val n = ExoPlayer.Builder(appCtx)
            .setAudioAttributes(
                AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).setUsage(C.USAGE_MEDIA).build(),
                true,
            )
            .build()
        n.addListener(listener)
        player = n
        return n
    }

    fun toggle(t: Track) {
        onStreamError = null
        val p = get()
        if (trackId == t.id) {
            if (p.isPlaying) {
                p.pause()
            } else {
                if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
                if (PlayerHub.ui.value.playing) PlayerHub.togglePlay()
                p.play()
            }
        } else {
            if (PlayerHub.ui.value.playing) PlayerHub.togglePlay()
            trackId = t.id
            p.setMediaItem(MediaItem.fromUri(Library.uriOf(t)))
            p.prepare()
            p.play()
        }
    }

    /** Потік з інтернету: той самий маленький плеєр, файл не зберігається. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun toggleStream(id: String, url: String, headers: Map<String, String>, startMs: Long, onError: () -> Unit) {
        val p = get()
        if (trackId == id && p.playWhenReady && p.playbackState != Player.STATE_ENDED) {
            p.pause()
            return
        }
        if (PlayerHub.ui.value.playing) PlayerHub.togglePlay()
        if (trackId != id || p.playbackState == Player.STATE_ENDED) {
            trackId = id
            val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
            p.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(MediaItem.fromUri(url)), startMs)
            p.prepare()
        }
        onStreamError = onError
        p.play()
    }

    fun pause() {
        player?.pause()
    }

    fun stop() {
        player?.let {
            it.pause()
            it.clearMediaItems()
        }
        trackId = null
        playing = false
        buffering = false
    }

    fun seekTo(ms: Long) {
        player?.seekTo(ms)
    }

    fun position(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun duration(): Long = player?.duration?.takeIf { it > 0 } ?: 0L

    fun release() {
        player?.release()
        player = null
    }
}

