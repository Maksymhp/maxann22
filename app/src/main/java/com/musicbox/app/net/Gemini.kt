package com.musicbox.app.net

import android.util.Base64
import com.musicbox.app.Config
import com.musicbox.app.L
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Song(
    val artist: String,
    val title: String,
    val truncated: Boolean,
    val alt: String,
    val kind: String,
    val videoTitle: String,
    val channel: String,
)

class GeminiAuthException(message: String) : IOException(message)

/** Розпізнавання пісні за текстом чи фото через Gemini — ті самі підказки й моделі, що й у боті. */
object Gemini {
    private val RETRY = setOf(429, 500, 502, 503, 504)   // тимчасові помилки Google — їх варто повторити
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"

    /** Постійна помилка конкретної моделі (400/404…): повторювати марно. */
    private class Permanent(msg: String) : IOException(msg)

    /** Модель не знає параметр мінімального «думання» — повторимо без нього. */
    private class ThinkingRejected : IOException("thinking")

    @Volatile private var badUntil = 0L            // Google відхилив ключ — до цього часу Gemini не чіпаємо
    @Volatile private var mode = 0                 // 0 — заголовок, 1 — ?key=, 2 — Vertex (ключі формату AQ. іноді працюють лише так)
    @Volatile private var auto: List<String>? = null
    @Volatile private var lastListTry = 0L
    private val thinkBad = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pool = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    /** Новий ключ: забуваємо все, що було запам'ятано про попередній (відхилення, режим, список моделей). */
    @Synchronized
    fun reset() {
        badUntil = 0L
        mode = 0
        auto = null
        lastListTry = 0L
        thinkBad.clear()
    }

    private fun key(): String {
        val value = Config.GEMINI_API_KEY.replace("\\\"", "").replace("'", "").trim()
        if (value.isEmpty()) throw GeminiAuthException(
            "Не задано GitHub Actions secret GEMINI_API_KEY. Додайте новий ключ Google AI Studio в Settings → Secrets and variables → Actions."
        )
        return value
    }

    private fun get(url: String, useQuery: Boolean): Pair<Int, String> {
        val c = URL(if (useQuery) "$url&key=${key()}" else url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "GET"
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            if (!useQuery) c.setRequestProperty("x-goog-api-key", key())
            val code = c.responseCode
            val s = if (code in 200..299) c.inputStream else c.errorStream
            return Pair(code, s?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    private fun modelRank(name: String): Triple<Int, Int, Int>? {
        val m = Regex("gemini-(\\d+)(?:\\.(\\d+))?-(?:flash|hydrogen|neon|carbon)(-lite)?").matchEntire(name) ?: return null
        return Triple(m.groupValues[1].toInt(), m.groupValues[2].ifEmpty { "0" }.toInt(), if (m.groupValues[3].isNotEmpty()) 1 else 0)
    }

    /**
     * Як у боті при старті: перевіряє ключ запитом списку моделей (за потреби переходить на ?key=),
     * лишає тільки ті моделі, які цей ключ справді бачить, і за потреби підбирає найновіші flash-lite / flash.
     */
    @Synchronized
    fun warmUp() {
        if (auto != null) return
        val now = System.currentTimeMillis()
        if (now - lastListTry < 60_000) return
        lastListTry = now
        try {
            val url = BASE + "models?pageSize=200"
            var r = get(url, false)
            if (r.first != 200) {
                val r2 = get(url, true)
                if (r2.first == 200) {
                    r = r2
                    mode = 1
                }
            }
            if (r.first != 200) return   // список недоступний — працюємо зі списком моделей з Config
            val available = HashSet<String>()
            val arr = JSONObject(r.second).optJSONArray("models") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name").removePrefix("models/")
                val methods = o.optJSONArray("supportedGenerationMethods")
                var ok = false
                if (methods != null) for (j in 0 until methods.length()) if (methods.optString(j) == "generateContent") ok = true
                if (ok) available.add(name)
            }
            val wanted = ArrayList<String>()
            for (m in Config.GEMINI_MODELS) if (m in available && m !in wanted) wanted.add(m)
            if (wanted.size < 2) {
                val ranked = available.filter { modelRank(it) != null }
                    .sortedWith(compareByDescending<String> { modelRank(it)!!.first }.thenByDescending { modelRank(it)!!.second }.thenByDescending { modelRank(it)!!.third })
                val extra = ranked.filter { it.endsWith("-lite") }.take(2) + ranked.filter { !it.endsWith("-lite") }.take(1)
                for (n in extra) if (n !in wanted) wanted.add(n)
            }
            if (wanted.isNotEmpty()) auto = wanted.take(4)
        } catch (e: Exception) {
            // немає мережі — спробуємо пізніше, а поки що моделі зі списку в Config
        }
    }

    private fun models(): List<String> {
        warmUp()
        return (auto ?: Config.GEMINI_MODELS).distinct()
    }

    /** Для розпізнавання «думання» зайве й додає секунди: просимо мінімум. */
    private fun withThinking(payload: JSONObject, model: String): JSONObject {
        if (model in thinkBad) return payload
        val cfg = when {
            Regex("gemini-2\\.5-flash.*").matches(model) -> JSONObject().put("thinkingBudget", 0)
            model.startsWith("gemini-3") -> JSONObject().put("thinkingLevel", "minimal")
            else -> return payload
        }
        val out = JSONObject(payload.toString())
        val gc = out.optJSONObject("generationConfig") ?: JSONObject()
        gc.put("thinkingConfig", cfg)
        out.put("generationConfig", gc)
        return out
    }

    private fun generate(payload: JSONObject, model: String, attempts: Int, totalMs: Long): String {
        return try {
            raw(withThinking(payload, model).toString().toByteArray(Charsets.UTF_8), model, attempts, totalMs)
        } catch (e: ThinkingRejected) {
            thinkBad.add(model)
            raw(payload.toString().toByteArray(Charsets.UTF_8), model, attempts, totalMs)
        } catch (e: Permanent) {
            if (e.message?.contains("API 400") == true && model !in thinkBad) {
                thinkBad.add(model)
                raw(payload.toString().toByteArray(Charsets.UTF_8), model, attempts, totalMs)
            } else {
                throw e
            }
        }
    }

    private fun authMsg() = L("Ключ Gemini не підходить", "The Gemini key is not valid", "Ключ Gemini не подходит", "La clave de Gemini no es válida", "A chave do Gemini não é válida")

    private fun raw(body: ByteArray, model: String, attempts: Int, totalMs: Long): String {
        if (System.currentTimeMillis() < badUntil) throw GeminiAuthException(authMsg())
        val deadline = System.currentTimeMillis() + totalMs
        var last: IOException = IOException("Gemini")
        for (i in 0 until attempts) {
            try {
                val left = (deadline - System.currentTimeMillis()).coerceAtLeast(3_000L).toInt()
                var r = post(model, body, mode, left)
                if (r.first in listOf(400, 401, 403, 404) && !r.second.lowercase().contains("thinking")) {
                    // інший спосіб передати ключ: ?key= чи Vertex
                    for (m in listOf(0, 1, 2)) {
                        if (m == mode) continue
                        val r2 = post(model, body, m, left)
                        if (r2.first == 200) {
                            mode = m
                            r = r2
                            break
                        }
                    }
                }
                val (code, text) = r
                if (code == 200) return text
                last = IOException("API $code ($model): " + text.take(160))
                if (code == 400 && text.lowercase().contains("thinking")) throw ThinkingRejected()
                if (code == 401 || code == 403 || (code == 400 && text.contains("API key", true))) {
                    badUntil = System.currentTimeMillis() + 30_000L
                    throw GeminiAuthException(authMsg() + ": " + text.take(200))
                }
                if (code !in RETRY) throw Permanent("API $code ($model): " + text.take(160))
            } catch (e: ThinkingRejected) {
                throw e
            } catch (e: GeminiAuthException) {
                throw e
            } catch (e: Permanent) {
                throw e
            } catch (e: IOException) {
                last = e
            }
            if (i < attempts - 1) {
                if (System.currentTimeMillis() > deadline) break
                Thread.sleep(1500L * (i + 1))
            }
        }
        throw last
    }

    private fun post(model: String, body: ByteArray, mode: Int, readMs: Int): Pair<Int, String> {
        val useQuery = mode != 0
        val base = if (mode == 2) "https://aiplatform.googleapis.com/v1/publishers/google/models/$model:generateContent"
        else BASE + "models/$model:generateContent"
        val c = URL(if (useQuery) "$base?key=${key()}" else base).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = readMs
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (!useQuery) c.setRequestProperty("x-goog-api-key", key())
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val s = if (code in 200..299) c.inputStream else c.errorStream
            return Pair(code, s?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    /**
     * Запит до моделей «з упередженням»: стартує перша; якщо за stagger вона не відповіла — паралельно стартує наступна,
     * і береться перша успішна відповідь. Так перевантаження чи повільність однієї моделі не гальмують усе.
     */
    private fun race(payload: JSONObject, attempts: Int, timeoutMs: Long, staggerMs: Long): String {
        val ms = models()
        if (ms.isEmpty()) throw IOException("Gemini")
        val cs = java.util.concurrent.ExecutorCompletionService<String>(pool)
        val futures = ArrayList<java.util.concurrent.Future<String>>()
        var next = 0
        var running = 0
        var last: Throwable? = null
        try {
            while (next < ms.size || running > 0) {
                if (running == 0) {
                    val m = ms[next++]
                    futures.add(cs.submit(java.util.concurrent.Callable<String> { generate(payload, m, attempts, timeoutMs) }))
                    running++
                }
                val f = if (next < ms.size) cs.poll(staggerMs, java.util.concurrent.TimeUnit.MILLISECONDS) else cs.take()
                if (f == null) {   // перша модель надто довго думає — підключаємо наступну
                    val m = ms[next++]
                    futures.add(cs.submit(java.util.concurrent.Callable<String> { generate(payload, m, attempts, timeoutMs) }))
                    running++
                    continue
                }
                running--
                try {
                    return f.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    val c = e.cause ?: e
                    if (c is GeminiAuthException) throw c
                    last = c
                }
            }
        } finally {
            for (f in futures) f.cancel(true)
        }
        throw (last as? IOException) ?: IOException(last?.message ?: "Gemini")
    }

    fun recognizeText(key: String, text: String): Song? {
        val parts = JSONArray().put(JSONObject().put("text", Prompts.TEXT + JSONObject.quote(text.take(200))))
        return parse(call(key, parts, false))
    }

    fun recognizeImage(key: String, jpeg: ByteArray): Song? {
        val parts = JSONArray()
        parts.put(JSONObject().put("text", Prompts.VISION))
        parts.put(
            JSONObject().put(
                "inline_data",
                JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)),
            )
        )
        return parse(call(key, parts, false))
    }

    /**
     * Назва на скріні обрізана: Gemini з пошуком Google знаходить справжню повну назву.
     * Результат приймається, лише якщо починається з того, що було видно (захист від вигадок).
     */
    fun completeTruncated(key: String, artist: String, partial: String): Pair<String, String>? {
        val prompt = "On a screenshot the song name was cut off. " +
            "Artist (as visible): " + (if (artist.isEmpty()) "(unknown)" else artist) + ". " +
            "Visible beginning of the title: " + partial + ". " +
            "Use Google Search to find the REAL song whose title STARTS with this beginning and return its full title " +
            "and artist, exactly as officially written, in the original language. " +
            "Do not invent anything: if you are not sure, return an empty title. " +
            "Reply with JSON only: {\"artist\": \"...\", \"title\": \"...\"}."
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        val song = parse(call(key, parts, true)) ?: return null
        if (song.title.isEmpty()) return null
        if (!norm(song.title).startsWith(norm(partial))) return null
        val newArtist = if (artist.isNotEmpty() && !norm(song.artist).contains(norm(artist))) artist else song.artist.ifEmpty { artist }
        return Pair(newArtist, song.title)
    }

    private fun norm(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun call(@Suppress("UNUSED_PARAMETER") key: String, parts: JSONArray, search: Boolean): String {
        val payload = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        val gen = JSONObject().put("temperature", 0)
        if (search) {
            payload.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        } else {
            gen.put("responseMimeType", "application/json")
        }
        payload.put("generationConfig", gen)
        val body = if (search) {
            val m = models().first()
            generate(payload, m, 2, 25_000)
        } else {
            race(payload, 2, 20_000, 6_000)
        }
        return extractText(body)
    }

    private fun extractText(response: String): String {
        val root = JSONObject(response)
        val cands = root.optJSONArray("candidates") ?: return ""
        if (cands.length() == 0) return ""
        val parts = cands.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key).trim()

    private val ELLIPSIS = Regex("\\s*(\\.{2,}|…)\\s*$")

    private fun parse(text: String): Song? {
        val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        return try {
            val o = JSONObject(m.value)
            val t0 = str(o, "title")
            val a0 = str(o, "artist")
            val t = ELLIPSIS.replace(t0, "").trim()
            val a = ELLIPSIS.replace(a0, "").trim()
            Song(
                artist = a,
                title = t,
                truncated = o.optBoolean("truncated") || t != t0 || a != a0,
                alt = str(o, "alt"),
                kind = str(o, "kind").ifEmpty { "song" },
                videoTitle = str(o, "video_title"),
                channel = str(o, "channel"),
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- аудіокниги

    class BookRec(val author: String, val title: String, val videoTitle: String, val channel: String)

    fun recognizeBookText(key: String, text: String): BookRec? {
        val parts = JSONArray().put(JSONObject().put("text", Prompts.BOOK_TEXT + JSONObject.quote(text)))
        return parseBook(call(key, parts, false))
    }

    fun recognizeBookImage(key: String, jpeg: ByteArray): BookRec? {
        val parts = JSONArray()
        parts.put(JSONObject().put("text", Prompts.BOOK_VISION))
        parts.put(
            JSONObject().put(
                "inline_data",
                JSONObject().put("mime_type", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)),
            )
        )
        return parseBook(call(key, parts, false))
    }

    private fun parseBook(text: String): BookRec? {
        val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        return try {
            val o = JSONObject(m.value)
            BookRec(str(o, "author"), str(o, "title"), str(o, "video_title"), str(o, "channel"))
        } catch (e: Exception) {
            null
        }
    }

    /** Відповідь Gemini «обери книгу»: mode = single | parts | none та номери рядків зі списку кандидатів. */
    class BookChoice(val mode: String, val indices: List<Int>)

    fun chooseBook(key: String, author: String, title: String, cands: List<Entry>): BookChoice? {
        val lines = cands.take(60).withIndex().joinToString("\n") { (i, c) ->
            i.toString() + " | " + c.title.take(90) + " | " + c.channel.take(30) + " | " + hhmm(c.durationSec)
        }
        val prompt = "Find the audiobook of the book \"" + title + "\"" + (if (author.isNotEmpty()) " by $author" else "") +
            " among these YouTube videos (index | title | channel | duration h:mm):\n" + lines + "\n\n" +
            "Reply with JSON only: {\"mode\": \"single\" | \"parts\" | \"none\", \"indices\": [number]}.\n" +
            "\"single\" = ONE video that is the COMPLETE audiobook of exactly this book and this author (a full reading, " +
            "usually longer than an hour); give one index. " +
            "\"parts\" = the book exists only as several consecutive parts/chapters uploaded by the SAME channel; " +
            "give the indices of ALL parts of the whole book, with no gaps. " +
            "\"none\" = no such video, or you are not sure that it contains the whole book. " +
            "Ignore summaries, reviews, trailers, excerpts, samples (уривок, фрагмент, огляд, переказ), " +
            "other books, and videos in a different language than the book. If in doubt, answer none."
        val text = call(key, JSONArray().put(JSONObject().put("text", prompt)), false)
        val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        return try {
            val o = JSONObject(m.value)
            val ia = o.optJSONArray("indices")
            val idx = ArrayList<Int>()
            if (ia != null) for (i in 0 until ia.length()) {
                val v = ia.optInt(i, -1)
                if (v in 0 until minOf(cands.size, 60) && !idx.contains(v)) idx.add(v)
            }
            BookChoice(o.optString("mode", "none"), idx)
        } catch (e: Exception) {
            null
        }
    }

    /** Gemini визначає порядок частин плейлиста за назвами. Повертає перестановку індексів або null. */
    fun orderParts(key: String, author: String, title: String, entries: List<Entry>): List<Int>? {
        val lines = entries.withIndex().joinToString("\n") { (i, c) -> i.toString() + " | " + c.title.take(100) + " | " + hhmm(c.durationSec) }
        val prompt = "These are all videos of ONE YouTube playlist with an audiobook" + (if (title.isNotEmpty()) " \"$title\"" else "") +
            (if (author.isNotEmpty()) " by $author" else "") + ". They are listed in the order YouTube returned them, which may be reversed " +
            "(newest first) or mixed up. Work out the correct LISTENING order, from the very first part (introduction, part 1, " +
            "chapter 1) to the last, using part/chapter numbers and the titles.\n(index | title | duration h:mm):\n" + lines + "\n\n" +
            "Reply with JSON only: {\"order\": [every index exactly once, in listening order], \"confident\": true or false}. " +
            "confident=false if the order cannot be determined reliably."
        val text = call(key, JSONArray().put(JSONObject().put("text", prompt)), false)
        val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        return try {
            val o = JSONObject(m.value)
            if (!o.optBoolean("confident")) return null
            val a = o.optJSONArray("order") ?: return null
            val order = ArrayList<Int>()
            for (i in 0 until a.length()) order.add(a.optInt(i, -1))
            if (order.sorted() != (0 until entries.size).toList()) return null
            order
        } catch (e: Exception) {
            null
        }
    }

    private fun hhmm(sec: Long): String = (sec / 3600).toString() + ":" + (sec % 3600 / 60).toString().padStart(2, '0')
}
