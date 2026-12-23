package com.musicbox.app.data

import com.musicbox.app.net.Entry

/** Допоміжне для аудіокниг: номери частин у назвах, перевірка «повної» книги, пошукові запити (як у боті). */
object BookTools {
    private val PART_BEFORE = Regex(
        "(част[иь]на?|часть|part|ч\\.|глава|розділ|раздел|chapter|\\bch\\.?|№|#)\\s*\\.?\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val PART_AFTER = Regex(
        "(\\d+)\\s*(?:-?я\\s*)?(?:част[иь]на?|часть|part|глава|розділ|chapter)", RegexOption.IGNORE_CASE)
    private val PART_FRAC = Regex("(\\d+)\\s*/\\s*\\d+")
    private val EP_OF = Regex("(\\d{1,3})\\s*(?:з|из|of)\\s*\\d{1,3}", RegexOption.IGNORE_CASE)
    private val EP_LEAD = Regex("^\\W{0,3}(\\d{1,3})\\s*[.)\\-–—:_]")
    private val EP_HASH = Regex("#\\s*(\\d{1,3})\\b")
    private val EP_TRAIL = Regex("(?<![\\d.,:/])(\\d{1,3})\\s*[)\\]]?\\s*$")
    private val DOUBT = Regex(
        "уривок|уривки|фрагмент|скорочен|переказ|огляд|трейлер|ознайомч|семпл|сэмпл|excerpt|abridged|summary|preview|sample|" +
            "trailer|teaser|глав[аи]\\s*\\d|розділ\\s*\\d|раздел\\s*\\d|chapter\\s*\\d",
        RegexOption.IGNORE_CASE,
    )

    /** Номер частини з назви: «частина 3», «3 частина», «Part 3», «3/12»; null, якщо не схоже на частину. */
    fun partNumber(title: String): Int? {
        PART_BEFORE.find(title)?.let { return it.groupValues[2].toIntOrNull() }
        PART_AFTER.find(title)?.let { return it.groupValues[1].toIntOrNull() }
        PART_FRAC.find(title)?.let { return it.groupValues[1].toIntOrNull() }
        return null
    }

    /** Ширший варіант: ще й «14. Назва», «#14», «Назва 14», «14 з 30». */
    fun epNumber(title: String): Int? {
        partNumber(title)?.let { return it }
        val t = title.trim()
        for (rx in listOf(EP_OF, EP_LEAD, EP_HASH, EP_TRAIL)) {
            val m = rx.find(t)
            if (m != null) return m.groupValues[1].toIntOrNull()
        }
        return null
    }

    fun stripPart(title: String): String {
        var t = title
        for (rx in listOf(PART_BEFORE, PART_AFTER, PART_FRAC)) t = rx.replace(t, "")
        t = Regex("[\\(\\[\\{]\\s*[\\)\\]\\}]").replace(t, "")
        return Regex("\\s+").replace(t, " ").trim(' ', '-', '–', '—', '|', ':', ',', '.')
    }

    fun norm(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun overlap(bookTitle: String, videoTitle: String): Double {
        val words = Regex("\\w+").findAll(bookTitle.lowercase()).map { it.value }.filter { it.length > 2 }.toList()
        if (words.isEmpty()) return 0.0
        val vt = videoTitle.lowercase()
        return words.count { vt.contains(it) }.toDouble() / words.size
    }

    /** Повна книга одним відео: від 1,5 год, без номера частини й без слів «уривок», «скорочено», «глава 3» тощо. */
    fun looksFull(e: Entry): Boolean =
        e.durationSec >= 90 * 60 && partNumber(e.title) == null && !DOUBT.containsMatchIn(e.title)

    private val FULL = mapOf(
        "uk" to listOf("повна аудіокнига", "аудіокнига повністю", "вся аудіокнига"),
        "ru" to listOf("полная аудиокнига", "аудиокнига полностью", "вся аудиокнига"),
        "en" to listOf("full audiobook", "complete audiobook", "audiobook full"),
    )

    private fun bookLang(text: String): String {
        val low = text.lowercase()
        if (Regex("[іїєґ]").containsMatchIn(low)) return "uk"
        if (Regex("[ыэъё]").containsMatchIn(low)) return "ru"
        if (Regex("[а-я]").containsMatchIn(low)) return "cyr"
        return "en"
    }

    /** Усі запити містять «аудіокнига»/«audiobook»: спершу «повна…», потім просто, потім на випадок частин. */
    fun queries(author: String, title: String): List<String> {
        val who = (author + " " + title).trim()
        val fulls: List<String>
        val plains: List<String>
        val part: String
        when (bookLang(who)) {
            "cyr" -> {
                val uk = FULL.getValue("uk")
                val ru = FULL.getValue("ru")
                fulls = uk.zip(ru).flatMap { listOf(it.first, it.second) }.take(4)
                plains = listOf("аудіокнига", "аудиокнига")
                part = "частина"
            }
            "uk" -> {
                fulls = FULL.getValue("uk") + FULL.getValue("ru").take(1)
                plains = listOf("аудіокнига")
                part = "частина"
            }
            "ru" -> {
                fulls = FULL.getValue("ru") + FULL.getValue("uk").take(1)
                plains = listOf("аудиокнига")
                part = "часть"
            }
            else -> {
                fulls = FULL.getValue("en")
                plains = listOf("audiobook")
                part = "part"
            }
        }
        val qs = ArrayList<String>()
        for (w in fulls) qs.add("$who $w")
        for (pw in plains) qs.add("$who $pw")
        if (author.isNotEmpty()) qs.add(title + " " + plains[0])
        qs.add(who + " " + plains[0] + " " + part + " 1")
        return qs.filter { it.isNotBlank() }.distinct()
    }
}
