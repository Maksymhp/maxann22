package com.musicbox.app.play

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.musicbox.app.data.LIST_ALL
import com.musicbox.app.data.LIST_CHARTS
import com.musicbox.app.net.ChartSong
import com.musicbox.app.data.Library
import com.musicbox.app.data.Track
import kotlinx.coroutines.flow.MutableStateFlow

data class PlayerUi(
    val hasTrack: Boolean = false,
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
)

/** Керування відтворенням з інтерфейсу. Усі виклики — з головного потоку. */
object PlayerHub {
    private var controller: MediaController? = null
    private var onReady: (() -> Unit)? = null
    val ui = MutableStateFlow(PlayerUi())

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = refresh()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()
        override fun onPlaybackStateChanged(playbackState: Int) = refresh()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = refresh()
        override fun onRepeatModeChanged(repeatMode: Int) = refresh()
    }

    fun connect(context: Context) {
        if (controller != null) return
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val c = future.get()
                controller = c
                c.addListener(listener)
                refresh()
                onReady?.invoke()
                onReady = null
            } catch (e: Exception) {
                // служба відтворення ще не готова — наступна спроба при наступному запуску
            }
        }, ContextCompat.getMainExecutor(app))
    }

    /** Без адреси обкладинки плеєр не запитує картинку; саму картинку дає PlaybackService. */
    private val coverUri = android.net.Uri.parse("android.resource://com.musicbox.app/" + com.musicbox.app.R.drawable.cover_art)

    private fun item(t: Track): MediaItem =
        MediaItem.Builder()
            .setMediaId(t.id)
            .setUri(Library.uriOf(t))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.artist)
                    .setArtworkUri(coverUri)
                    .build()
            )
            .build()

    /** З якої добірки зараз грає черга (для кнопки «Зараз грає»). */
    @Volatile
    var sourceList: String = LIST_ALL

    /** Грає список, починаючи з пісні startIndex (і позиції startPositionMs); shuffle — чи ввімкнено перемішування. */
    fun playList(tracks: List<Track>, startIndex: Int, shuffle: Boolean, listId: String = LIST_ALL, startPositionMs: Long = 0L) {
        if (tracks.isEmpty()) return
        val start = startIndex.coerceIn(0, tracks.size - 1)
        sourceList = listId
        val action: () -> Unit = {
            val c = controller
            if (c != null) {
                c.setMediaItems(tracks.map { item(it) }, start, startPositionMs)
                c.shuffleModeEnabled = shuffle
                c.prepare()
                c.play()
            }
        }
        if (controller == null) onReady = action else action()
    }

    /** Яке покоління списку «Чартів» зараз у черзі. */
    private var chartsGeneration = 0

    /** Завантажена пісня грає з файлу, решта — онлайн. */
    private fun chartItem(s: ChartSong): MediaItem {
        val local = Library.findByVideo(s.videoId)
        if (local != null) return item(local)
        return MediaItem.Builder()
            .setMediaId(chartMediaId(s.videoId))
            .setUri(Streams.uri(s.videoId))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(s.title)
                    .setArtist(s.artist)
                    .setArtworkUri(coverUri)
                    .build()
            )
            .build()
    }

    fun chartMediaId(videoId: String): String = "yt:$videoId"

    /** Черга — весь показаний список «Чартів», починаючи з вибраної пісні. */
    fun playCharts(songs: List<ChartSong>, startIndex: Int, generation: Int) {
        if (songs.isEmpty()) return
        val start = startIndex.coerceIn(0, songs.size - 1)
        sourceList = LIST_CHARTS
        chartsGeneration = generation
        val action: () -> Unit = {
            val c = controller
            if (c != null) {
                c.setMediaItems(songs.map { chartItem(it) }, start, 0L)
                c.shuffleModeEnabled = false
                c.prepare()
                c.play()
            }
        }
        if (controller == null) onReady = action else action()
    }

    /** Довантажилась наступна порція: дописуємо її в чергу, якщо грає той самий список. */
    fun appendCharts(songs: List<ChartSong>, generation: Int) {
        val c = controller ?: return
        if (sourceList != LIST_CHARTS || chartsGeneration != generation || c.mediaItemCount == 0) return
        c.addMediaItems(songs.map { chartItem(it) })
    }

    /** «Перемішати»: випадкова пісня зі списку, далі — випадковий порядок. */
    fun playShuffled(tracks: List<Track>, listId: String = LIST_ALL) {
        if (tracks.isEmpty()) return
        playList(tracks, (0 until tracks.size).random(), true, listId)
    }

    fun setShuffle(on: Boolean) {
        controller?.shuffleModeEnabled = on
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            resumeAfterError(c)
            c.play()
        }
    }

    /** Після помилки (наприклад, онлайн без мережі) плеєр зупинений — його треба підготувати знову. */
    private fun resumeAfterError(c: MediaController) {
        if (c.playbackState == Player.STATE_IDLE && c.mediaItemCount > 0) c.prepare()
    }

    fun next() {
        val c = controller ?: return
        if (c.hasNextMediaItem()) c.seekToNextMediaItem()
        else if (c.mediaItemCount > 0) c.seekTo(c.currentTimeline.getFirstWindowIndex(c.shuffleModeEnabled), 0L)
        resumeAfterError(c)
    }

    private var lastPrevTap = 0L

    /** «Назад»: пісня грає довше 30 секунд — на початок; до 30 секунд — попередня пісня. */
    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 30_000L || c.mediaItemCount == 0) {
            c.seekTo(0)
        } else if (!c.hasPreviousMediaItem()) {
            c.seekTo(c.currentTimeline.getLastWindowIndex(c.shuffleModeEnabled), 0L)
        } else {
            c.seekToPreviousMediaItem()
        }
        resumeAfterError(c)
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
    }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun position(): Long = controller?.currentPosition ?: 0L

    fun duration(): Long {
        val d = controller?.duration ?: 0L
        return if (d > 0) d else 0L
    }

    private fun refresh() {
        val c = controller ?: return
        val m = c.currentMediaItem
        ui.value = PlayerUi(
            hasTrack = m != null,
            trackId = m?.mediaId,
            title = m?.mediaMetadata?.title?.toString() ?: "",
            artist = m?.mediaMetadata?.artist?.toString() ?: "",
            playing = c.isPlaying,
            shuffle = c.shuffleModeEnabled,
            repeat = c.repeatMode,
        )
    }
}
