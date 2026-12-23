package com.musicbox.app.play

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.musicbox.app.R
import android.widget.Toast
import com.musicbox.app.L
import com.musicbox.app.net.Charts

/** Музика грає у фоні, з екрана блокування й зі сповіщення — як у звичайному плеєрі. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    // помилки онлайн-пісень
    private val retried = HashSet<String>()
    private var failures = 0
    private var lastFailure = 0L

    @androidx.annotation.OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(Streams.dataSourceFactory(this)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)   // музика не уривається, коли екран вимкнено
            .build()
        player.addListener(streamListener(player))
        session = MediaSession.Builder(this, player).setBitmapLoader(coverLoader()).build()
    }

    /** Одна картинка для всіх пісень: її бачать шторка й екран блокування замість іконки альбому. */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun coverLoader(): BitmapLoader {
        val cover: ListenableFuture<Bitmap> by lazy {
            Futures.immediateFuture(BitmapFactory.decodeResource(resources, R.drawable.cover_art))
        }
        return object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")
            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = cover
            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = cover
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun streamListener(player: ExoPlayer) = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // для онлайн-пісні не даємо заснути ще й Wi-Fi
            player.setWakeMode(if (Streams.videoIdOf(mediaItem) != null) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_READY) return
            val id = Streams.videoIdOf(player.currentMediaItem) ?: return
            failures = 0
            Charts.unavailable.value = Charts.unavailable.value - id
        }

        override fun onPlayerError(error: PlaybackException) = skipBroken(player, error)
    }

    /**
     * Онлайн-пісня не відтворилась: один раз беремо свіже посилання, інакше пропускаємо її.
     * Помилки локальних файлів обробляються, як і раніше (тобто ніяк тут).
     */
    private fun skipBroken(player: ExoPlayer, error: PlaybackException) {
        val named = Streams.failedId(error)
        val id = named ?: Streams.videoIdOf(player.currentMediaItem) ?: return
        val index = (0 until player.mediaItemCount).firstOrNull { Streams.videoIdOf(player.getMediaItemAt(it)) == id } ?: return

        val now = SystemClock.elapsedRealtime()
        if (now - lastFailure > 60_000L) {
            failures = 0
            retried.clear()
        }
        lastFailure = now
        Streams.forget(id)
        // посилання могло протухнути (а пошук посилання, що вже не вдався, не повторюємо)
        val unavailable = generateSequence(error.cause) { it.cause }.any { it is Streams.Unavailable }
        if (!unavailable && retried.add(id)) {
            player.prepare()
            return
        }

        Charts.unavailable.value = Charts.unavailable.value + id
        failures += 1
        val title = player.getMediaItemAt(index).mediaMetadata.title ?: ""
        Toast.makeText(
            this,
            L("Недоступно онлайн: ", "Not available online: ", "Недоступно онлайн: ", "No disponible en línea: ", "Indisponível online: ") + title,
            Toast.LENGTH_SHORT,
        ).show()

        if (index != player.currentMediaItemIndex) {
            player.removeMediaItem(index)   // зламана наступна: прибираємо, поточна грає далі
            player.prepare()
        } else if (failures < 3 && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
        } else {
            player.pause()   // кілька поспіль (найімовірніше, немає мережі) — не перебираємо весь список
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
