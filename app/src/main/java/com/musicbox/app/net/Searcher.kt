package com.musicbox.app.net

import android.content.Context
import android.net.Uri
import com.musicbox.app.L
import com.musicbox.app.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Пошук у фоні: вікно пошуку одразу закривається, а в списку на головній з'являється рядок «Шукаю…»,
 * який потім перетворюється на завантаження пісні (чи на «Error»).
 */
object Searcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun searching() = L("Шукаю…", "Searching…", "Ищу…", "Buscando…", "Procurando…")

    private fun notFound() = L("Не знайдено", "Not found", "Не найдено", "No encontrado", "Não encontrado")

    /** Помилка показується лише червоною назвою (без напису): для пошуку це запит, а якщо його нема — «Не знайдено». */
    private fun fail(key: Long, e: Throwable, title: String? = null) {
        val d = (e as? FinderException)?.detail ?: Engine.detail(e)
        Downloads.update(key) {
            val t = title ?: if (it.title == searching()) notFound() else it.title
            it.copy(status = DlStatus.FAILED, message = "Error", detail = d, title = t)
        }
    }

    private fun songs(context: Context, queryTitle: String? = null, build: () -> Finder.Result) {
        val app = context.applicationContext
        val key = Downloads.add("", searching(), DlStatus.FETCHING)
        scope.launch {
            try {
                val r = build()
                DownloadService.enqueueIds(app, r.ids, key)
            } catch (e: Throwable) {
                fail(key, e, queryTitle)
            }
        }
    }

    /** Посилання на потік; порожній url — отримати не вдалося. */
    class Stream(val url: String, val headers: Map<String, String>, val at: Long = System.currentTimeMillis())

    /** Картка вибору версії: варіанти й посилання, що вже отримані. */
    data class Pick(val token: Long, val options: List<Found>, val streams: Map<String, Stream> = emptyMap())

    val pick = MutableStateFlow<Pick?>(null)

    fun videoUrl(id: String): String = Engine.urls[id] ?: "https://www.youtube.com/watch?v=$id"

    fun fetchStream(token: Long, id: String) {
        pick.update { p -> if (p?.token == token) p.copy(streams = p.streams - id) else p }
        scope.launch {
            var s = Stream("", emptyMap())
            for (t in 1..3) {
                try {
                    val r = Engine.stream(videoUrl(id))
                    s = Stream(r.first, r.second)
                    break
                } catch (e: Throwable) {
                    delay(1000L * t)
                }
            }
            pick.update { p -> if (p?.token == token) p.copy(streams = p.streams + (id to s)) else p }
        }
    }

    /** Чи перший варіант очевидно той самий: офіційний канал, усі слова запиту, схожа тривалість в інших. */
    private fun sure(query: String, found: List<Found>): Boolean {
        val first = found.firstOrNull() ?: return false
        val all = (first.title + " " + first.channel).lowercase()
        val asked = query.lowercase()
        val junk = listOf("remix", "live", "cover", "karaoke", "ремікс", "кавер", "концерт", "speed", "slowed")
        return listOf("topic", "official", "vevo").any { first.channel.lowercase().contains(it) } &&
            asked.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.all { all.contains(it) } &&
            junk.none { all.contains(it) && !asked.contains(it) } &&
            found.drop(1).any { kotlin.math.abs(it.durationSec - first.durationSec) <= 7 }
    }

    fun text(context: Context, text: String) {
        if (Settings.searchHelp.value == 2) {
            songs(context, text) { Finder.byText(text) }
            return
        }
        val key = Downloads.add("", searching(), DlStatus.FETCHING)
        scope.launch {
            try {
                val r = Finder.byText(text)
                val found = Variants.pick(r.found, listOf(text) + r.names).take(3)
                if (Downloads.isCancelled(key)) return@launch
                Downloads.dismiss(key)
                if (Settings.searchHelp.value == 1 && sure(text, r.found)) {
                    DownloadService.enqueue(context.applicationContext, videoUrl(found[0].id))
                    return@launch
                }
                if (found.isEmpty()) {
                    val missing = Downloads.add("", searching(), DlStatus.FETCHING)
                    fail(missing, FinderException(notFound()), notFound() + ": " + text)
                    return@launch
                }
                pick.value = Pick(key, found)
                found.forEach { fetchStream(key, it.id) }
            } catch (e: Throwable) {
                // «Error» — збій рушія чи мережі; інше повідомлення Finder — пісні справді немає
                val missing = e is FinderException && e.message != "Error" && Engine.status.value == EngineStatus.READY
                fail(key, e, if (missing) notFound() + ": " + text else text)
            }
        }
    }

    fun image(context: Context, uri: Uri) {
        val app = context.applicationContext
        songs(context) { Finder.byImage(app, uri) }
    }

    /** Плейлист YouTube, книга тощо: спершу збирається план, далі його завантаження веде служба. */
    fun plan(context: Context, book: Boolean = false, build: () -> Plan) {
        val app = context.applicationContext
        val key = Downloads.add("", searching(), DlStatus.FETCHING, book)
        scope.launch {
            try {
                val plan = build()
                DownloadService.enqueuePlan(app, plan)
                Downloads.dismiss(key)
            } catch (e: Throwable) {
                fail(key, e)
            }
        }
    }
}
