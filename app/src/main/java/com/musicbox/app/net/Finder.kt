package com.musicbox.app.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.musicbox.app.Config
import com.musicbox.app.L
import com.musicbox.app.data.LK_IMPORT
import java.io.ByteArrayOutputStream

class FinderException(message: String, val detail: String = message) : Exception(message)

/**
 * Пошук пісні за назвою або фото/скріном — та сама логіка, що й у боті:
 * Gemini розпізнає (і за потреби доповнює обрізану назву), далі кілька запитів до YouTube,
 * з яких складається список кандидатів; завантаження пробує їх по черзі.
 */
object Finder {
    class Result(val label: String, val ids: List<String>, val found: List<Found> = emptyList(), val names: List<String> = emptyList())

    private fun audiobookMsg() = L(
        "Аудіокниги поки не підтримуються", "Audiobooks are not supported yet", "Аудиокниги пока не поддерживаются",
        "Los audiolibros aún no son compatibles", "Os audiolivros ainda não são compatíveis",
    )

    val asPodcast: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun waitEngine() {
        var n = 0
        while (Engine.status.value == EngineStatus.STARTING && n < 240) {
            Thread.sleep(500)
            n += 1
        }
        if (Engine.status.value != EngineStatus.READY) {
            throw FinderException(L("Рушій завантаження не готовий: ", "The download engine is not ready: ", "Движок загрузки не готов: ", "El motor de descarga no está listo: ", "O motor de download não está pronto: ") + Engine.error)
        }
    }

    fun byText(text: String): Result {
        waitEngine()
        val raw = text.trim().replace(Regex("\\s+-\\s*|\\s*-\\s+"), " — ")   // дефіс = тире
        // спершу точний текст користувача, без Gemini
        val direct = try { Ranker.rank(Engine.searchRaw(raw), raw) } catch (e: Throwable) { emptyList<Found>() }
        if (direct.isNotEmpty()) return Result(raw, direct.map { it.id }, direct, listOf(raw))
        val key = Config.GEMINI_API_KEY
        var song: Song? = null
        try {
            song = Gemini.recognizeText(key, text.trim())
        } catch (e: Exception) {
            // Gemini недоступний — шукаємо за тим, що написано
        }
        val artist = song?.artist ?: ""
        val title = if (song != null && song.title.isNotEmpty()) song.title else text.trim()
        return find(key, artist, title, song?.alt ?: "", "", "", song?.truncated ?: false)
    }

    fun byImage(context: Context, uri: Uri): Result {
        val key = Config.GEMINI_API_KEY.trim()
        if (key.isEmpty()) throw FinderException(
            "Не налаштовано Gemini API key. Додайте GEMINI_API_KEY у GitHub repository secrets і зберіть APK повторно."
        )
        val jpeg = jpegOf(context, uri) ?: throw FinderException(L("Не вдалося прочитати зображення", "Couldn't read the image", "Не удалось прочитать изображение", "No se pudo leer la imagen", "Não foi possível ler a imagem"))
        val song = try {
            Gemini.recognizeImage(key, jpeg)
        } catch (e: Exception) {
            throw FinderException(e.message ?: "Gemini")
        }
        if (song == null || (song.title.isEmpty() && song.videoTitle.isEmpty())) {
            throw FinderException(L("На зображенні нічого не розпізнано", "Nothing was recognized in the image", "На изображении ничего не распознано", "No se reconoció nada en la imagen", "Nada foi reconhecido na imagem"))
        }
        val title = song.title.ifEmpty { song.videoTitle }
        if (song.kind == "other") {   // не музика — це саме відео, в подкасти
            waitEngine()
            val v = Engine.searchEntries((song.videoTitle.ifEmpty { title } + " " + song.channel).trim(), 1)
            if (v.isNotEmpty()) {
                asPodcast.add(v[0].id)
                return Result(title, listOf(v[0].id))
            }
        }
        return find(key, song.artist, title, song.alt, song.videoTitle, song.channel, song.truncated)
    }

    private fun find(
        key: String,
        artistIn: String,
        titleIn: String,
        alt: String,
        hintTitle: String,
        hintChannel: String,
        truncated: Boolean,
    ): Result {
        var artist = artistIn
        var title = titleIn
        if (truncated && title.isNotEmpty()) {
            var done = false
            try {
                val full = Gemini.completeTruncated(key, artist, title)
                if (full != null) {
                    artist = full.first
                    title = full.second
                    done = true
                }
            } catch (e: Exception) {
                // ШІ не вдалося доповнити — пробуємо через пошук YouTube
            }
            if (!done) {
                try {
                    waitEngine()
                    val full = Engine.completeFromYoutube(artist, title)
                    if (full != null) {
                        artist = full.first
                        title = full.second
                    }
                } catch (e: Throwable) {
                    // шукаємо за видимою частиною
                }
            }
        }
        waitEngine()
        val found = try {
            var r = Ranker.rank(Engine.searchRaw("$artist $title".trim()), title, artist)
            // друге написання (кирилиця/латиниця) — лише якщо перше нічого не дало
            if (r.isEmpty() && alt.isNotEmpty()) r = Ranker.rank(Engine.searchRaw(alt), alt)
            r
        } catch (e: Throwable) {
            throw FinderException("Error", Engine.detail(e))
        }
        if (found.isEmpty()) throw FinderException(L("Не знайшов відповідний трек", "No matching track found", "Не нашёл подходящий трек", "No se encontró una pista adecuada", "Nenhuma faixa correspondente encontrada"), "$artist — $title")
        val label = if (artist.isNotEmpty()) "$artist — $title" else title
        return Result(label, found.map { it.id }, found, listOf(label, title, alt))
    }

    /** Зменшує фото й стискає в JPEG, щоб швидко надіслати в Gemini. */
    fun jpegOf(context: Context, uri: Uri): ByteArray? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        try {
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: Exception) {
            return null
        }
        var sample = 1
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
        }
        for (attempt in 0 until 3) {
            try {
                val opts = BitmapFactory.Options()
                opts.inSampleSize = sample
                val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
                return out.toByteArray()
            } catch (e: OutOfMemoryError) {
                sample *= 2
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    /** Посилання на плейлист YouTube з піснями: усі пісні підуть в окрему добірку з назвою плейлиста. */
    fun songPlaylist(listId: String): Plan {
        waitEngine()
        val pl = try {
            Engine.fetchPlaylist(listId, MAX_PLAYLIST)
        } catch (e: Throwable) {
            throw FinderException("Error", Engine.detail(e))
        }
        if (pl.entries.isEmpty()) {
            throw FinderException(L("Добірка порожня", "The collection is empty", "Подборка пуста", "La colección está vacía", "A coleção está vazia"))
        }
        if (pl.entries.size > MAX_PLAYLIST) {
            throw FinderException(
                L("У добірці понад $MAX_PLAYLIST відео", "The collection has over $MAX_PLAYLIST videos", "В подборке больше $MAX_PLAYLIST видео",
                    "La colección tiene más de $MAX_PLAYLIST vídeos", "A coleção tem mais de $MAX_PLAYLIST vídeos")
            )
        }
        val name = pl.title.ifEmpty { "YouTube" }
        return Plan(name, "", LK_IMPORT, pl.entries)
    }

    const val MAX_PLAYLIST = 300
}
