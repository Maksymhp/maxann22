package com.musicbox.app.net

import com.musicbox.app.data.Names
import com.musicbox.app.play.PlayerHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Пісня зі списку «Чарти». У бібліотеку не записується, доки користувач її не завантажить. */
data class ChartSong(
    val videoId: String,
    val artist: String,
    val title: String,
    val channel: String,
    val durationSec: Long,
) {
    val label: String get() = if (artist.isNotBlank()) "$artist — $title" else title
}

data class ChartsState(
    val query: String = "",
    val songs: List<ChartSong> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false,
    val end: Boolean = false,
    val generation: Int = 0,   // новий запит — нове покоління списку
)

/** Список «Чартів»: живе, поки живе застосунок, тож після повернення на екран не вантажиться заново. */
object Charts {
    /** Скільки пісень додається за один раз. Джерела й межі тривалості — у ytengine.py. */
    const val PAGE_SIZE = 20

    /** Скільки разів поспіль можна звернутись до джерела, щоб набрати порцію. */
    private const val MAX_CALLS = 4

    val state = MutableStateFlow(ChartsState())

    /** videoId пісень, які не вдалося відтворити онлайн (рядок стає червоним). */
    val unavailable = MutableStateFlow<Set<String>>(emptySet())

    /** Стан одного запиту: що вже отримано, але ще не показано, і що вже було (для повторів). */
    private class Session(val query: String) {
        var page = 0
        var more = true
        val pool = ArrayDeque<ChartSong>()
        private val ids = HashSet<String>()
        private val names = HashMap<String, MutableList<Long>>()

        fun accept(entries: List<Entry>) {
            for (e in entries) {
                if (!ids.add(e.id)) continue
                val song = parse(e)
                val key = (song.artist + " " + song.title).lowercase().replace(NON_WORD, " ").trim()
                val durations = names.getOrPut(key) { ArrayList() }
                if (durations.any { kotlin.math.abs(it - e.durationSec) <= 5 }) continue   // та сама пісня з іншого відео
                durations.add(e.durationSec)
                pool.addLast(song)
            }
        }
    }

    // усі зміни стану — на головному потоці, у фоні лише запит до yt-dlp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session = Session("")
    private var job: Job? = null
    private var started = false

    /** Перше відкриття екрана. */
    fun open() {
        if (!started) load("")
    }

    /** Новий запит; порожній — стрічка популярного. */
    fun load(query: String) {
        started = true
        job?.cancel()
        job = null
        session = Session(query.trim())
        state.value = ChartsState(query = session.query, generation = state.value.generation + 1)
        unavailable.value = emptySet()
        loadMore()
    }

    fun loadMore() {
        if (job?.isActive == true || state.value.end) return
        val s = session
        val generation = state.value.generation
        state.update { it.copy(loading = true, error = false) }
        job = scope.launch {
            var failed = false
            try {
                var calls = 0
                while (s.pool.size < PAGE_SIZE && s.more && calls < MAX_CALLS) {
                    awaitEngine()
                    val page = s.page
                    val result = withContext(Dispatchers.IO) { Engine.charts(s.query, page) }
                    s.page = page + 1
                    s.more = result.second
                    s.accept(result.first)
                    calls += 1
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed = true
            }
            val next = ArrayList<ChartSong>()
            while (next.size < PAGE_SIZE && s.pool.isNotEmpty()) next.add(s.pool.removeFirst())
            state.update {
                it.copy(
                    songs = it.songs + next,
                    loading = false,
                    error = failed && next.isEmpty(),
                    end = !s.more && s.pool.isEmpty(),
                )
            }
            if (next.isNotEmpty()) PlayerHub.appendCharts(next, generation)
        }
    }

    private suspend fun awaitEngine() {
        var waited = 0
        while (Engine.status.value == EngineStatus.STARTING && waited < 180) {
            delay(500)
            waited += 1
        }
        if (Engine.status.value != EngineStatus.READY) throw IllegalStateException("engine")
    }

    // ---------------------------------------------------------------- «Виконавець — Назва»

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

    /** Службові дужки: (Official Video), [Lyrics], (Прем'єра кліпу), [4K]… */
    private val BRACKETS = Regex(
        "\\s*[\\(\\[【][^\\(\\)\\[\\]【】]*(official|video|audio|lyric|visuali[sz]er|премʼєра|прем'єра|прем’єра|премьера|кліп|клип|відео|видео|текст|(?<!\\p{L})(mv|m/v|hd|hq|4k)(?!\\p{L}))[^\\(\\)\\[\\]【】]*[\\)\\]】]",
        RegexOption.IGNORE_CASE,
    )

    /** Хвіст після «|»: «| Official Music Video», «| Прем'єра 2026». */
    private val TAIL = Regex("\\s*\\|[^|]*(official|lyric|audio|video|прем|премьер|кліп|клип)[^|]*$", RegexOption.IGNORE_CASE)
    private val BARE = Regex("\\s+official\\s+(music\\s+|lyric\\s+)?(video|audio)\\s*$", RegexOption.IGNORE_CASE)
    private val HASHTAG = Regex("\\s+#[\\p{L}\\p{N}_]+")

    private fun clean(raw: String): String {
        var t = BRACKETS.replace(raw, "")
        t = TAIL.replace(t, "")
        t = BARE.replace(t, "")
        t = HASHTAG.replace(t, "")
        return Names.cleanTitle(t).trim().ifEmpty { raw.trim() }
    }

    private fun parse(e: Entry): ChartSong {
        val title = clean(e.title)
        // канал «Виконавець - Topic»: назва відео — це лише назва пісні
        val m = if (e.channel.trim().endsWith("- Topic", ignoreCase = true)) Names.cleanChannel(e.channel) to title
        else Names.metaFromEntry(title, e.channel)
        return ChartSong(e.id, m.first, m.second, e.channel, e.durationSec)
    }
}
