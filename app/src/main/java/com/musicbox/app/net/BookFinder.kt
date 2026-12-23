package com.musicbox.app.net

import android.content.Context
import android.net.Uri
import com.musicbox.app.Config
import com.musicbox.app.L
import com.musicbox.app.data.BookTools
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.Names
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Пошук аудіокниги: посилання на плейлист (усі частини по порядку), посилання на відео, назва чи фото.
 * За назвою й фото — суворо: або одне повне відео, або набір частин БЕЗ пропусків (1…N); якщо є сумніви — помилка.
 */
object BookFinder {
    private const val MAX_PARTS = 150

    private fun notFound() = L(
        "Не знайшов відповідну аудіокнигу", "Couldn't find a matching audiobook", "Не нашёл подходящую аудиокнигу",
        "No encontré un audiolibro adecuado", "Não encontrei um audiolivro adequado",
    )

    private fun unsure() = L(
        "Не впевнений, що знайшов книгу повністю, тому нічого не завантажую. Надішліть посилання на добірку або відео.",
        "I'm not sure the whole book was found, so I'm not downloading anything. Send a collection or video link.",
        "Не уверен, что нашёл книгу полностью, поэтому ничего не скачиваю. Отправьте ссылку на подборку или видео.",
        "No estoy seguro de haber encontrado el libro completo, así que no descargo nada. Envía el enlace de una colección o un vídeo.",
        "Não tenho certeza de ter encontrado o livro completo, então não baixo nada. Envie o link de uma coleção ou vídeo.",
    )

    private fun bookName(author: String, title: String) = if (author.isNotEmpty()) "$author — $title" else title

    // ---------------------------------------------------------------- посилання

    fun fromLink(url: String): Plan {
        Finder.waitEngine()
        try {
            val listId = Names.playlistId(url)
            if (listId != null) {
                val pl = Engine.fetchPlaylist(listId, MAX_PARTS)
                if (pl.entries.isEmpty()) throw FinderException(notFound())
                if (pl.entries.size > MAX_PARTS) {
                    throw FinderException(
                        L("У добірці понад $MAX_PARTS відео", "The collection has over $MAX_PARTS videos", "В подборке больше $MAX_PARTS видео",
                            "La colección tiene más de $MAX_PARTS vídeos", "A coleção tem mais de $MAX_PARTS vídeos")
                    )
                }
                val ordered = order(pl.entries, pl.uploader, pl.title)
                var warn = ordered.second
                if (pl.skipped > 0) {
                    val skipped = L(
                        "Недоступних відео пропущено: ${pl.skipped}", "Unavailable videos skipped: ${pl.skipped}",
                        "Недоступных видео пропущено: ${pl.skipped}", "Vídeos no disponibles omitidos: ${pl.skipped}",
                        "Vídeos indisponíveis ignorados: ${pl.skipped}",
                    )
                    warn = if (warn.isEmpty()) skipped else "$warn $skipped"
                }
                return Plan(pl.title.ifEmpty { "Audiobook" }, pl.uploader, LK_BOOK, ordered.first, warn)
            }
            val id = Names.videoId(url)
                ?: throw FinderException(L("Не вдалося розпізнати посилання", "Couldn't recognize the link", "Не удалось распознать ссылку", "No se pudo reconocer el enlace", "Não foi possível reconhecer o link"))
            val meta = Engine.fetchMeta("https://www.youtube.com/watch?v=$id", false)
            val name = if (meta.artist.isNotEmpty()) meta.artist + " — " + meta.title else meta.title
            return Plan(name, meta.artist, LK_BOOK, listOf(Entry(id, meta.title, meta.artist, meta.durationSec)))
        } catch (e: FinderException) {
            throw e
        } catch (e: Throwable) {
            throw FinderException(Engine.explain(e))
        }
    }

    // ---------------------------------------------------------------- порядок частин плейлиста

    /** -> (частини в порядку прослуховування, попередження або порожньо). YouTube міг віддати плейлист «від новіших». */
    private fun order(entries: List<Entry>, author: String, title: String): Pair<List<Entry>, String> {
        if (entries.size < 2) return Pair(entries, "")
        val nums = entries.map { BookTools.epNumber(it.title) }
        if (nums.all { it != null } && nums.toSet().size == nums.size) {
            return Pair(entries.zip(nums).sortedBy { it.second!! }.map { it.first }, "")
        }
        try {
            val order = Gemini.orderParts(Config.GEMINI_API_KEY, author, title, entries)
            if (order != null) {
                val seq = order.mapNotNull { BookTools.epNumber(entries[it].title) }
                if (seq == seq.sorted()) return Pair(order.map { entries[it] }, "")
            }
        } catch (e: Exception) {
            // Gemini недоступний — далі за номерами й напрямком
        }
        val warn = L(
            "Порядок частин не вдалось підтвердити — перевірте, що перша частина дійсно перша.",
            "Couldn't confirm the order of the parts — check that the first part really is first.",
            "Порядок частей не удалось подтвердить — проверьте, что первая часть действительно первая.",
            "No se pudo confirmar el orden de las partes: comprueba que la primera sea realmente la primera.",
            "Não foi possível confirmar a ordem das partes — verifique se a primeira parte é mesmo a primeira.",
        )
        val known = nums.filterNotNull()
        if (known.size >= 2 && known.first() > known.last()) return Pair(entries.reversed(), warn)
        return Pair(entries, warn)
    }

    // ---------------------------------------------------------------- назва й фото

    fun byText(text: String): Plan {
        val key = Config.GEMINI_API_KEY
        var rec: Gemini.BookRec? = null
        try {
            rec = Gemini.recognizeBookText(key, text.trim())
        } catch (e: Exception) {
            // шукаємо за тим, що написано
        }
        val author = rec?.author ?: ""
        val title = if (rec != null && rec.title.isNotEmpty()) rec.title else text.trim()
        return search(key, author, title, "", "")
    }

    fun byImage(context: Context, uri: Uri): Plan {
        val key = Config.GEMINI_API_KEY
        val jpeg = Finder.jpegOf(context, uri)
            ?: throw FinderException(L("Не вдалося прочитати зображення", "Couldn't read the image", "Не удалось прочитать изображение", "No se pudo leer la imagen", "Não foi possível ler a imagem"))
        val rec = try {
            Gemini.recognizeBookImage(key, jpeg)
        } catch (e: Exception) {
            throw FinderException(e.message ?: "Gemini")
        }
        if (rec == null || (rec.title.isEmpty() && rec.videoTitle.isEmpty())) {
            throw FinderException(L("На зображенні нічого не розпізнано", "Nothing was recognized in the image", "На изображении ничего не распознано", "No se reconoció nada en la imagen", "Nada foi reconhecido na imagem"))
        }
        return search(key, rec.author, rec.title.ifEmpty { rec.videoTitle }, rec.videoTitle, rec.channel)
    }

    private fun search(key: String, author: String, title: String, hintTitle: String, hintChannel: String): Plan {
        Finder.waitEngine()
        try {
            // 1) на скріні було конкретне відео: якщо воно — повна книга, беремо його
            var seed: Entry? = null
            if (hintTitle.isNotEmpty()) {
                val found = Engine.searchEntries((hintTitle + " " + hintChannel).trim(), 6)
                val want = BookTools.norm(hintTitle)
                seed = found.firstOrNull { BookTools.norm(it.title) == want }
                if (seed != null && BookTools.looksFull(seed)) return single(seed, author, title)
            }
            // 2) кандидати за кількома запитами одночасно
            val cands = collect(BookTools.queries(author, title), seed)
            if (cands.isEmpty()) throw FinderException(notFound())
            // 3) Gemini вибирає повну книгу; усе перевіряється ще раз
            val choice = try {
                Gemini.chooseBook(key, author, title, cands)
            } catch (e: Exception) {
                null
            }
            return pick(choice, cands, author, title) ?: throw FinderException(unsure())
        } catch (e: FinderException) {
            throw e
        } catch (e: Throwable) {
            throw FinderException(Engine.explain(e))
        }
    }

    private fun collect(queries: List<String>, seed: Entry?): List<Entry> {
        val pool = Executors.newFixedThreadPool(4)
        val results = try {
            pool.invokeAll(queries.take(8).map { q ->
                Callable {
                    try {
                        Engine.searchEntries(q, 10)
                    } catch (e: Throwable) {
                        emptyList<Entry>()
                    }
                }
            }).map { it.get() }
        } finally {
            pool.shutdown()
        }
        val out = ArrayList<Entry>()
        val seen = HashSet<String>()
        if (seed != null && seen.add(seed.id)) out.add(seed)
        for (list in results) for (e in list) if (seen.add(e.id)) out.add(e)
        return out.take(70)
    }

    private fun single(e: Entry, author: String, title: String): Plan =
        Plan(bookName(author, title), author, LK_BOOK, listOf(e))

    private fun pick(choice: Gemini.BookChoice?, cands: List<Entry>, author: String, title: String): Plan? {
        if (choice != null && choice.mode == "single" && choice.indices.isNotEmpty()) {
            val e = cands[choice.indices[0]]
            return if (BookTools.looksFull(e)) single(e, author, title) else null
        }
        if (choice != null && choice.mode == "parts" && choice.indices.size >= 2) {
            return partsPlan(choice.indices.map { cands[it] }, cands, author, title)
        }
        if (choice == null) {   // Gemini недоступний: лише дуже певне одне повне відео
            val best = cands.filter { BookTools.looksFull(it) && BookTools.overlap(title, it.title) >= 0.8 }
                .maxByOrNull { it.durationSec }
            if (best != null) return single(best, author, title)
        }
        return null
    }

    /** Частини одного каналу: докладає пропущені «сусідні» частини й перевіряє нумерацію 1…N без пропусків. */
    private fun partsPlan(picked: List<Entry>, cands: List<Entry>, author: String, title: String): Plan? {
        val ch = picked.first().channel
        val base = picked.filter { it.channel == ch }
        if (base.size < 2) return null
        val stems = base.map { BookTools.norm(BookTools.stripPart(it.title)) }.toSet()
        val have = base.map { it.id }.toMutableSet()
        val all = base.toMutableList()
        for (c in cands) {
            if (c.id in have || c.channel != ch || c.durationSec < 300) continue
            if (BookTools.partNumber(c.title) == null) continue
            if (BookTools.norm(BookTools.stripPart(c.title)) in stems) {
                all.add(c)
                have.add(c.id)
            }
        }
        val numbered = all.map { Pair(BookTools.partNumber(it.title), it) }
        if (numbered.any { it.first == null }) return null
        val byNum = numbered.groupBy { it.first!! }
        val nums = byNum.keys.sorted()
        if (nums.size < 2 || nums.first() != 1 || nums.last() != nums.size) return null   // є пропуски — не ризикуємо
        val ordered = nums.map { byNum.getValue(it).first().second }
        if (ordered.sumOf { it.durationSec } < 90 * 60) return null
        return Plan(bookName(author, title), author, LK_BOOK, ordered)
    }
}
