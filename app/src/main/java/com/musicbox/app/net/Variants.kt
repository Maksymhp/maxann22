package com.musicbox.app.net

import kotlin.math.abs

/** Відбирає до трьох справді різних варіантів пісні; повторні заливки того самого не показуються. */
object Variants {
    /** Ознаки іншої версії: кожна група — окремий вид. */
    private val KINDS = listOf(
        listOf("remix", "ремікс", "ремикс", "mix"),
        listOf("live", "концерт", "concert", "наживо"),
        listOf("cover", "кавер"),
        listOf("karaoke", "караоке", "instrumental", "мінус", "минус", "інструментал"),
        listOf("speed", "sped", "nightcore"),
        listOf("slowed", "reverb"),
        listOf("acoustic", "акустика", "акустична"),
    )

    /** Слова, що не відрізняють одну пісню від іншої. */
    private val NOISE = setOf(
        "official", "video", "audio", "music", "lyric", "lyrics", "clip", "mv", "hd", "hq", "4k", "topic", "vevo",
        "офіційний", "официальный", "кліп", "клип", "відео", "видео", "аудіо", "аудио", "текст", "прем", "єра", "премьера", "version",
    )

    private fun words(s: String): List<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }

    private fun kinds(w: List<String>): Set<Int> = KINDS.indices.filter { i -> KINDS[i].any { it in w } }.toSet()

    /** Чи є в назві чи каналі більшість слів хоч одного з написань (запит, розпізнана назва). */
    private fun matches(f: Found, names: List<String>): Boolean {
        val hay = words(f.title + " " + f.channel)
        val joined = hay.joinToString("")
        return names.any { name ->
            val need = words(name)
            // порівнюємо за початком слова: закінчення в запиті можуть відрізнятися
            val hit = need.count { n -> joined.contains(n) || (n.length > 4 && hay.any { it.startsWith(n.take(n.length - 2)) }) }
            need.isNotEmpty() && hit * 3 >= need.size * 2
        }
    }

    private fun same(a: Found, b: Found): Boolean {
        val wa = words(a.title)
        val wb = words(b.title)
        if (kinds(wa) != kinds(wb)) return false
        val channelA = words(a.channel).filter { it !in NOISE }.toSet()
        val channelB = words(b.channel).filter { it !in NOISE }.toSet()
        val coreA = wa.filter { it !in NOISE && it !in channelA && it !in channelB }.toSet()
        val coreB = wb.filter { it !in NOISE && it !in channelA && it !in channelB }.toSet()
        val similar = coreA.containsAll(coreB) || coreB.containsAll(coreA)
        if (similar && channelA == channelB) return true
        // та сама назва й майже та сама тривалість — перезалив на іншому каналі
        return similar && abs(a.durationSec - b.durationSec) <= 5
    }

    fun pick(found: List<Found>, names: List<String>, max: Int = 3): List<Found> {
        val out = ArrayList<Found>()
        for (f in found) {
            if (!matches(f, names) || out.any { same(it, f) }) continue
            out.add(f)
            if (out.size == max) break
        }
        return out
    }
}
