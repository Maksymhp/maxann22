package com.musicbox.app.net

import android.content.Context
import com.musicbox.app.L
import com.musicbox.app.data.Names
import com.musicbox.app.data.Settings
import com.musicbox.app.data.VideoMeta
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.yausername.ffmpeg.FFmpeg
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File

enum class EngineStatus { STARTING, READY, FAILED }

data class Found(val id: String, val title: String, val channel: String = "", val durationSec: Long = 0L, val url: String? = null)

/** Відео зі списку (плейлист чи пошук): без повного завантаження метаданих. */
data class Entry(val id: String, val title: String, val channel: String, val durationSec: Long)

class PlaylistInfo(val title: String, val uploader: String, val entries: List<Entry>, val skipped: Int)

private class Cand(val id: String, val title: String, val dur: Long, val channel: String)

/** Повідомляє про відсоток завантаження; метод викликається з Python (ytengine.py). */
class ProgressCallback(private val block: (Int) -> Unit, private val stop: () -> Boolean = { false }) {
    fun onProgress(percent: Int) {
        block(percent)
    }

    /** Python питає: чи скасував користувач завантаження. */
    fun cancelled(): Boolean = stop()
}

/**
 * Обгортка над yt-dlp + ffmpeg, які працюють просто на телефоні.
 * yt-dlp запускається всередині застосунку через Python 3.12 (Chaquopy) — файл app/src/main/python/ytengine.py,
 * де зібрана та сама логіка завантаження, що й у боті.
 */
object Engine {
    val status = MutableStateFlow(EngineStatus.STARTING)
    val version = MutableStateFlow("")

    @Volatile
    var error: String = ""

    @Volatile
    private var booted = false

    private var workDir: String = ""

    /** Дані про знайдені пошуком відео (id -> запис): щоб не робити зайвого запиту перед завантаженням, як і в боті. */
    val hints = java.util.concurrent.ConcurrentHashMap<String, Entry>()

    /** Посилання для не-YouTube кандидатів (SoundCloud): наш id -> url. */
    val urls = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val JUNK = listOf(
        "karaoke", "караоке", "cover", "кавер", "remix", "ремікс", "slowed", "sped up", "speed up", "reverb",
        "nightcore", "8d", "instrumental", "інструментал", "live", "концерт", "tutorial", "reaction", "1 hour",
        "extended", "mashup", "lofi", "lo-fi", "minus", "мінус", "минус",
    )

    /** Свіже посилання на аудіопотік і заголовки для нього. Блокує — лише з фонового потоку. */
    fun stream(url: String): Pair<String, Map<String, String>> {
        val o = JSONObject(py().callAttr("stream", url).toString())
        val h = o.optJSONObject("headers") ?: JSONObject()
        return o.getString("url") to h.keys().asSequence().associateWith { h.getString(it) }
    }

    /** Порція для «Чартів»: сирі відео (назва й канал як на YouTube) і чи є ще. Блокує — лише з фонового потоку. */
    fun charts(query: String, page: Int): Pair<List<Entry>, Boolean> {
        val o = JSONObject(py().callAttr("charts", query, page).toString())
        val arr = o.optJSONArray("entries") ?: org.json.JSONArray()
        val out = ArrayList<Entry>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val ch = if (!e.isNull("channel")) e.optString("channel") else if (!e.isNull("uploader")) e.optString("uploader") else ""
            out.add(Entry(e.optString("id"), e.optString("title"), ch, e.optLong("duration")))
        }
        return out to o.optBoolean("more")
    }

    private fun py(): PyObject = Python.getInstance().getModule("ytengine")

    /** Запускає Python, розпаковує ffmpeg і підключає yt-dlp (один раз). */
    @Synchronized
    private fun boot(app: Context) {
        if (booted) return
        FFmpeg.getInstance().init(app)
        if (!Python.isStarted()) Python.start(AndroidPlatform(app))
        val ffmpegBin = File(app.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        val ld = File(app.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
        val dir = File(app.filesDir, "ytdlp")
        dir.mkdirs()
        workDir = dir.absolutePath
        version.value = py().callAttr("init", ffmpegBin.absolutePath, ld.absolutePath, workDir).toString()
        booted = true
    }

    /** Перший запуск розпаковує python і ffmpeg — це кілька секунд, тому викликається у фоні. */
    fun init(context: Context) {
        try {
            boot(context.applicationContext)
            status.value = EngineStatus.READY
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
            status.value = EngineStatus.FAILED
        }
    }

    // ---------------------------------------------------------------- оновлення yt-dlp

    /**
     * Оновлює yt-dlp до свіжої версії (YouTube постійно змінюється): завантажується й одразу підключається,
     * перезапускати застосунок не треба.
     */
    fun update(app: Context): String {
        val prev = status.value
        if (prev == EngineStatus.READY) status.value = EngineStatus.STARTING   // на час оновлення нові завантаження чекають
        var ok = false
        try {
            boot(app.applicationContext)
            val result = py().callAttr("update", workDir).toString()
            Settings.lastUpdate = System.currentTimeMillis()
            version.value = py().callAttr("version").toString()
            ok = true
            return result
        } finally {
            status.value = if (ok || prev == EngineStatus.READY) EngineStatus.READY else prev
        }
    }

    /** Одне оновлення «про всяк випадок» при помилці входу; не частіше ніж раз на 30 хвилин. */
    fun tryUpdateOnce(app: Context): Boolean {
        if (System.currentTimeMillis() - Settings.lastUpdate < 30 * 60 * 1000L) return false
        return try {
            update(app)
            true
        } catch (e: Throwable) {
            false
        }
    }

    // ---------------------------------------------------------------- помилки

    fun isAuthError(t: Throwable): Boolean {
        val m = (t.message ?: "").lowercase()
        return "sign in" in m || "not a bot" in m || "confirm you" in m || "login required" in m
    }

    /** Відео справді недоступне (приватне, видалене…) — інші клієнти YouTube не допоможуть. */
    fun isHardError(t: Throwable): Boolean {
        val m = (t.message ?: "").lowercase()
        return "private video" in m || "has been removed" in m || "account associated" in m || "members-only" in m || "live event" in m
    }

    /** Справжня причина (для діагностики: її можна скопіювати дотиком на «Error»). */
    fun detail(t: Throwable): String = (t.message ?: t.toString()).lines().filter { it.isNotBlank() }.takeLast(3).joinToString("\n").take(500)

    /** Для користувача — лише «Error», без жодних пояснень. */
    @Suppress("UNUSED_PARAMETER")
    fun explain(t: Throwable): String = "Error"

    /** Назва й канал відео через oEmbed (звичайний HTTP-запит, без yt-dlp): запасний спосіб, якщо yt-dlp не віддав даних. */
    fun oembed(url: String): Pair<String, String>? {
        return try {
            val u = java.net.URL("https://www.youtube.com/oembed?format=json&url=" + java.net.URLEncoder.encode(url, "UTF-8"))
            val c = u.openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            try {
                if (c.responseCode != 200) return null
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                Pair(o.optString("title"), o.optString("author_name"))
            } finally {
                c.disconnect()
            }
        } catch (e: Throwable) {
            null
        }
    }

    // ---------------------------------------------------------------- запити

    /** Дані про відео без завантаження: назва, виконавець, категорія, тривалість. */
    fun fetchMeta(url: String, hostIsMusic: Boolean): VideoMeta {
        val out = py().callAttr("meta", url).toString()
        val line = out.lines().firstOrNull { it.trim().startsWith("{") }
            ?: throw IllegalStateException(L("YouTube не повернув даних про відео", "YouTube returned no video data", "YouTube не вернул данные о видео", "YouTube no devolvió datos del vídeo", "O YouTube não retornou dados do vídeo"))
        return Names.parseMeta(JSONObject(line), hostIsMusic)
    }

    /**
     * Качає звук і конвертує в mp3. Музика — 256 кбіт/с, розмови (подкасти) — 64 кбіт/с моно.
     * Повертає готовий файл у outDir з назвою <id>.mp3.
     */
    fun downloadMp3(url: String, videoId: String, music: Boolean, outDir: File, cancelled: () -> Boolean = { false }, onProgress: (Int) -> Unit): File {
        val path = py().callAttr("download", url, videoId, music, outDir.absolutePath, ProgressCallback(onProgress, cancelled)).toString()
        val got = File(path)
        if (got.exists() && got.length() > 0) return got
        val expected = File(outDir, "$videoId.mp3")
        if (expected.exists() && expected.length() > 0) return expected
        val alt = outDir.listFiles()?.firstOrNull { it.name.startsWith("$videoId.") && it.name.endsWith(".mp3") && it.length() > 0 }
        return alt ?: throw IllegalStateException("mp3 not created")
    }

    /** Список відео за запитом чи посиланням у вигляді JSON (так само, як віддавав yt-dlp у боті). */
    private fun flat(spec: String): String = py().callAttr("search", spec).toString()

    // ---------------------------------------------------------------- пошук

    private fun parseEntries(arr: org.json.JSONArray?): Pair<List<Entry>, Int> {
        val out = ArrayList<Entry>()
        var skipped = 0
        if (arr == null) return Pair(out, 0)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null) {
                skipped += 1
                continue
            }
            val id = o.optString("id")
            val title = if (o.isNull("title")) "" else o.optString("title")
            if (id.isBlank() || title.startsWith("[") || title.equals("private video", true) || title.equals("deleted video", true)) {
                skipped += 1   // приватне чи видалене відео
                continue
            }
            val ch = if (!o.isNull("channel")) o.optString("channel") else if (!o.isNull("uploader")) o.optString("uploader") else ""
            out.add(Entry(id, title, ch, o.optLong("duration")))
        }
        return Pair(out, skipped)
    }

    /** Плейлист YouTube: назва, автор і всі відео в порядку, який віддав YouTube (до limit штук). */
    fun fetchPlaylist(listId: String, limit: Int): PlaylistInfo {
        val out = py().callAttr("playlist", listId, limit + 1).toString()
        val line = out.lines().firstOrNull { it.trim().startsWith("{") }
            ?: throw IllegalStateException(L("Не вдалося відкрити добірку", "Couldn't open the collection", "Не удалось открыть подборку", "No se pudo abrir la colección", "Não foi possível abrir a coleção"))
        val o = JSONObject(line)
        val (entries, skipped) = parseEntries(o.optJSONArray("entries"))
        val title = if (o.isNull("title")) "" else o.optString("title")
        val up = if (!o.isNull("uploader")) o.optString("uploader") else if (!o.isNull("channel")) o.optString("channel") else ""
        return PlaylistInfo(Names.cleanTitle(title), Names.cleanChannel(up), entries, skipped)
    }

    /** Сирий пошук YouTube (без фільтрації за тривалістю) — для аудіокниг. */
    fun searchEntries(query: String, n: Int): List<Entry> {
        val out = flat("ytsearch$n:$query")
        val line = out.lines().firstOrNull { it.trim().startsWith("{") } ?: return emptyList()
        return parseEntries(JSONObject(line).optJSONArray("entries")).first
    }

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Один пошуковий запит: результати підходящої тривалості, «сміттєві» (ремікс, кавер…) — в кінці, точний збіг — першим. */
    /** Один запит рівно тим текстом, що дано. */
    fun searchRaw(query: String): List<Found> {
        val line = flat("ytsearch10:$query").lines().firstOrNull { it.trim().startsWith("{") } ?: return emptyList()
        val arr = JSONObject(line).optJSONArray("entries") ?: return emptyList()
        val out = ArrayList<Found>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val dur = o.optLong("duration")
            if (id.isBlank() || dur !in 1L..1200L) continue
            val title = if (o.isNull("title")) "" else o.optString("title")
            val ch = if (o.isNull("channel")) (if (o.isNull("uploader")) "" else o.optString("uploader")) else o.optString("channel")
            hints[id] = Entry(id, title, ch, dur)
            out.add(Found(id, title, ch, dur))
        }
        return out
    }

    private fun searchOne(query: String, preferTitle: String?, preferChannel: String?): List<Found> {
        val out = flat("ytsearch8:$query")
        val line = out.lines().firstOrNull { it.trim().startsWith("{") } ?: return emptyList()
        val arr = JSONObject(line).optJSONArray("entries") ?: return emptyList()
        val cands = ArrayList<Cand>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            val title = if (o.isNull("title")) "" else o.optString("title")
            val ch = if (o.isNull("channel")) (if (o.isNull("uploader")) "" else o.optString("uploader")) else o.optString("channel")
            cands.add(Cand(id, title, o.optLong("duration"), ch))
        }
        val q = query.lowercase()
        val want = if (preferTitle.isNullOrBlank()) "" else norm(preferTitle)
        val wantCh = if (preferChannel.isNullOrBlank()) "" else norm(preferChannel)
        val good = cands.filter { c ->
            val limit = if (want.isNotEmpty() && norm(c.title) == want) 20 * 60L else Names.MAX_SONG_SEC
            c.dur in 1L..limit
        }
        val ranked = good.sortedBy { c ->
            val t = c.title.lowercase()
            JUNK.any { w -> t.contains(w) && !q.contains(w) }
        }
        val ordered = if (want.isNotEmpty()) {
            val exact = ranked.filter { norm(it.title) == want }.sortedBy { !(wantCh.isNotEmpty() && norm(it.channel).contains(wantCh)) }
            exact + ranked.filter { norm(it.title) != want }
        } else {
            ranked
        }
        for (c in ordered) hints[c.id] = Entry(c.id, c.title, c.channel, c.dur)
        return ordered.map { Found(it.id, it.title, it.channel, it.dur) }
    }

    /**
     * Кілька запитів по черзі, як у боті («виконавець - назва audio», без «audio», інше написання, точна назва зі скріна).
     * Результати об'єднуються без повторів — до 6 кандидатів; завантаження пробує їх по черзі, доки не вдасться.
     */
    fun searchCandidates(queries: List<String>, preferTitle: String?, preferChannel: String?): List<Found> {
        val result = ArrayList<Found>()
        val seen = HashSet<String>()
        var lastError: Throwable? = null
        for (q in queries) {
            try {
                for (f in searchOne(q, preferTitle, preferChannel)) {
                    if (seen.add(f.id)) result.add(f)
                }
            } catch (e: Throwable) {
                lastError = e   // помилка одного запиту не зупиняє наступні
            }
            if (result.size >= 6) break
        }
        // запасний спосіб, як у боті: SoundCloud (лише треки від 90 с, щоб не потрапити на 30-секундні прев'ю)
        if (result.isEmpty()) {
            for (q in queries) {
                try {
                    result.addAll(searchSoundcloud(q))
                } catch (e: Throwable) {
                    if (lastError == null) lastError = e
                }
                if (result.isNotEmpty()) break
            }
        }
        if (result.isEmpty() && lastError != null) throw lastError
        return result.take(6)
    }

    private fun searchSoundcloud(query: String): List<Found> {
        val out = flat("scsearch5:$query")
        val line = out.lines().firstOrNull { it.trim().startsWith("{") } ?: return emptyList()
        val arr = JSONObject(line).optJSONArray("entries") ?: return emptyList()
        val list = ArrayList<Found>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").ifBlank { o.optString("webpage_url") }
            if (url.isBlank()) continue
            val dur = o.optLong("duration")
            if (dur < 90) continue
            val title = if (o.isNull("title")) "" else o.optString("title")
            val ch = if (o.isNull("uploader")) "" else o.optString("uploader")
            val id = "sc" + Integer.toHexString(url.hashCode())
            urls[id] = url
            hints[id] = Entry(id, title, ch, dur)
            list.add(Found(id, title, ch, dur, url))
        }
        return list
    }

    private fun sameStart(full: String, part: String): Boolean {
        val f = norm(full)
        val p = norm(part)
        return p.isNotEmpty() && f.length > p.length && f.startsWith(p)
    }

    /** Запасний спосіб дописати обрізану назву (як у боті): дивимось назви відео в пошуку YouTube. */
    fun completeFromYoutube(artist: String, partial: String): Pair<String, String>? {
        val out = flat("ytsearch10:" + (artist + " " + partial).trim())
        val line = out.lines().firstOrNull { it.trim().startsWith("{") } ?: return null
        val arr = JSONObject(line).optJSONArray("entries") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = Names.cleanTitle(if (o.isNull("title")) "" else o.optString("title"))
            val parts = title.split(Regex("\\s+[-–—]\\s+"), limit = 2)
            val cands = ArrayList<String>()
            if (parts.size == 2) cands.add(parts[1])
            cands.add(title)
            for (c in cands) if (sameStart(c.trim(), partial)) return Pair(artist, c.trim())
        }
        return null
    }
}
