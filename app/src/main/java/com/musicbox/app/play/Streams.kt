package com.musicbox.app.play

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import com.musicbox.app.data.Library
import com.musicbox.app.net.Engine
import com.musicbox.app.net.EngineStatus
import com.musicbox.app.net.Searcher
import java.io.FileNotFoundException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Онлайн-пісні в головному плеєрі. У черзі лежить умовна адреса ytstream://VIDEO_ID,
 * а справжнє посилання отримується перед самим відтворенням — тож воно не встигає протухнути.
 */
object Streams {
    private const val SCHEME = "ytstream"

    /** Скільки отримане посилання вважається свіжим для нового запуску пісні. */
    private const val FRESH_MS = 60 * 60 * 1000L

    /** FileNotFoundException — плеєр не повторює такий запит сам, а одразу повідомляє про помилку. */
    class Unavailable(val videoId: String) : FileNotFoundException("stream unavailable: $videoId")

    private class Resolved(val uri: Uri, val headers: Map<String, String>, val local: Boolean, val at: Long = System.currentTimeMillis())

    private val cache = ConcurrentHashMap<String, Resolved>()

    fun uri(videoId: String): Uri = Uri.parse("$SCHEME://$videoId")

    /** videoId, якщо це онлайн-пісня; інакше null. */
    fun videoIdOf(item: MediaItem?): String? {
        val u = item?.localConfiguration?.uri ?: return null
        return if (u.scheme == SCHEME) u.authority else null
    }

    fun forget(videoId: String) {
        cache.remove(videoId)
    }

    /** Локальні файли читаються як і раніше; ytstream:// перетворюється на посилання з заголовками. */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun dataSourceFactory(context: Context): DataSource.Factory {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        return ResolvingDataSource.Factory(
            DefaultDataSource.Factory(context, http),
            ResolvingDataSource.Resolver { spec -> resolve(spec) },
        )
    }

    /** Онлайн-пісня, через яку сталася помилка (це може бути й наступна в черзі); null — невідомо. */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun failedId(error: PlaybackException): String? {
        var c: Throwable? = error.cause
        while (c != null) {
            if (c is Unavailable) return c.videoId
            if (c is HttpDataSource.HttpDataSourceException) {
                val bad = c.dataSpec.uri
                return cache.entries.firstOrNull { it.value.uri == bad }?.key
            }
            c = c.cause
        }
        return null
    }

    /** Викликається у фоновому потоці плеєра, тому тут можна чекати на відповідь. */
    @androidx.annotation.OptIn(UnstableApi::class)
    private fun resolve(spec: DataSpec): DataSpec {
        if (spec.uri.scheme != SCHEME) return spec
        val id = spec.uri.authority ?: throw Unavailable("")
        val r = choose(id, spec.position)
        return spec.buildUpon().setUri(r.uri).setHttpRequestHeaders(r.headers).build()
    }

    private fun choose(id: String, position: Long): Resolved {
        val cached = cache[id]
        // посеред пісні (перемотка) не можна міняти файл: лишаємось на тому самому
        if (position > 0 && cached != null) return cached
        // пісню вже завантажили — граємо файл
        val local = Library.findByVideo(id)
        val r = if (local != null) {
            Resolved(Library.uriOf(local), emptyMap(), true)
        } else if (cached != null && !cached.local && System.currentTimeMillis() - cached.at < FRESH_MS) {
            cached
        } else {
            fetch(id)
        }
        cache[id] = r
        return r
    }

    private fun fetch(id: String): Resolved {
        try {
            var waited = 0
            while (Engine.status.value == EngineStatus.STARTING && waited < 60) {
                Thread.sleep(500)
                waited += 1
            }
            if (Engine.status.value != EngineStatus.READY) throw Unavailable(id)
            val s = Engine.stream(Searcher.videoUrl(id))
            return Resolved(Uri.parse(s.first), s.second, false)
        } catch (e: InterruptedException) {
            throw InterruptedIOException()
        } catch (e: Unavailable) {
            throw e
        } catch (e: Throwable) {
            throw Unavailable(id)
        }
    }
}
