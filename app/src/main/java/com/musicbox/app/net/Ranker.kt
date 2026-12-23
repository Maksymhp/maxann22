package com.musicbox.app.net

/** Локальне ранжування результатів YouTube без ШІ. */
object Ranker {
    private val JUNK = listOf("live", "remix", "cover", "karaoke", "slowed", "speed", "reverb", "nightcore", "кавер", "караоке", "минус", "ремикс", "концерт")

    fun words(s: String): List<String> =
        s.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun has(hay: List<String>, w: String) = hay.any { it == w || (w.length >= 4 && it.startsWith(w)) }

    /** Лишає тільки відео з усіма словами [title] і хоча б одним словом [artist]; найкращі — першими. */
    fun rank(list: List<Found>, title: String, artist: String = ""): List<Found> {
        val need = words(title)
        val who = words(artist)
        val asked = need + who
        return list.filter { f ->
            val hay = words(f.title + " " + f.channel)
            need.all { has(hay, it) } && (who.isEmpty() || who.any { has(hay, it) })
        }.sortedByDescending { f ->
            val t = words(f.title)
            val ch = f.channel.lowercase()
            var score = 0
            if (ch.endsWith("- topic") || "vevo" in ch || "official" in ch) score += 3
            if (f.durationSec in 120L..480L) score += 2
            if (JUNK.any { it in t && it !in asked }) score -= 6
            score - minOf(t.count { it !in asked }, 4)   // «ДДТ - Она» вище за довгі назви з тими ж словами
        }.distinctBy { words(it.title) to it.durationSec / 5 }
    }
}
