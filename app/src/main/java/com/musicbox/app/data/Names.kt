package com.musicbox.app.data

import android.net.Uri
import com.musicbox.app.L
import org.json.JSONObject

/** Дані про відео YouTube, потрібні застосунку. */
data class VideoMeta(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val isMusic: Boolean,
    val isLive: Boolean,
)

/** Розбір посилань YouTube та очищення назв — та сама логіка, що й у боті. */
object Names {
    const val MAX_SONG_SEC = 10 * 60L   // довше за 10 хв — це не пісня, а подкаст/мікс

    private val SERVICE = Regex(
        "\\s*[\\(\\[][^)\\]]*(official|video|audio|lyric|visuali[sz]er|клип|кліп|відео|видео)[^)\\]]*[\\)\\]]",
        RegexOption.IGNORE_CASE,
    )
    private val MUSICISH = Regex(
        "official\\s*(music\\s*)?(video|audio|lyric)|lyric\\s*video|\\(audio\\)|\\[audio\\]|\\bfeat\\.|\\bft\\.|visuali[sz]er|клип|кліп",
        RegexOption.IGNORE_CASE,
    )
    private val CHANNEL_SUFFIX = Regex("\\s*(-\\s*Topic|VEVO|Official(\\s+Channel)?)\\s*$", RegexOption.IGNORE_CASE)
    private val URL = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    private val ID = Regex("[A-Za-z0-9_-]{6,20}")

    fun cleanTitle(t: String): String = SERVICE.replace(t, "").trim()

    fun cleanChannel(c: String): String = CHANNEL_SUFFIX.replace(c, "").trim()

    /** Перше посилання на YouTube у тексті (з кнопки «Поділитись» приходить «Назва https://youtu.be/…»). */
    fun extractUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        for (m in URL.findAll(text)) {
            val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', '»', '”')
            val host = (Uri.parse(url).host ?: "").lowercase().removePrefix("www.").removePrefix("m.")
            if (host == "youtu.be" || host == "youtube.com" || host == "youtube-nocookie.com" || host.endsWith(".youtube.com")) {
                return url
            }
        }
        return null
    }

    /** Ідентифікатор відео з посилання або null. */
    fun videoId(url: String): String? {
        val u = Uri.parse(url)
        val host = (u.host ?: "").lowercase()
        var id: String? = null
        if (host == "youtu.be") {
            id = u.pathSegments.firstOrNull()
        } else {
            id = u.getQueryParameter("v")
            if (id == null) {
                val seg = u.pathSegments
                if (seg.size >= 2 && (seg[0] == "shorts" || seg[0] == "live" || seg[0] == "embed" || seg[0] == "v")) id = seg[1]
            }
        }
        return if (id != null && ID.matches(id)) id else null
    }

    /** Ідентифікатор плейлиста YouTube з посилання (автоматичні «міксі» RD… не рахуються) або null. */
    fun playlistId(url: String): String? {
        val id = Uri.parse(url).getQueryParameter("list") ?: return null
        if (id.startsWith("RD")) return null
        return if (Regex("[A-Za-z0-9_-]{10,60}").matches(id)) id else null
    }

    /** Виконавець і назва з рядка плейлиста (без окремого запиту до YouTube). */
    fun metaFromEntry(rawTitle: String, channel: String): Pair<String, String> {
        val cleaned = cleanTitle(rawTitle)
        val parts = cleaned.split(Regex("\\s+[-–—]\\s+"), limit = 2)
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) return Pair(parts[0].trim(), parts[1].trim())
        return Pair(cleanChannel(channel), cleaned)
    }

    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key).trim()

    /** Розбір JSON від yt-dlp: виконавець, назва, чи це музика. */
    fun parseMeta(info: JSONObject, hostIsMusic: Boolean): VideoMeta {
        val categories = ArrayList<String>()
        val ca = info.optJSONArray("categories")
        if (ca != null) for (i in 0 until ca.length()) categories.add(ca.optString(i))

        var artist = str(info, "artist")
        if (artist.isEmpty()) {
            val aa = info.optJSONArray("artists")
            if (aa != null && aa.length() > 0) {
                val parts = ArrayList<String>()
                for (i in 0 until aa.length()) if (aa.optString(i).isNotBlank()) parts.add(aa.optString(i))
                artist = parts.joinToString(", ")
            }
        }
        var title = str(info, "track")
        val channel = str(info, "channel").ifEmpty { str(info, "uploader") }
        val rawTitle = str(info, "title")
        val cleaned = cleanTitle(rawTitle)

        if (artist.isEmpty() || title.isEmpty()) {
            val parts = cleaned.split(Regex("\\s+[-–—]\\s+"), limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                if (artist.isEmpty()) artist = parts[0].trim()
                if (title.isEmpty()) title = parts[1].trim()
            } else {
                if (artist.isEmpty()) artist = cleanChannel(channel)
                if (title.isEmpty()) title = cleaned
            }
        }

        val isMusic = categories.contains("Music") || hostIsMusic ||
            str(info, "track").isNotEmpty() || str(info, "artist").isNotEmpty() ||
            channel.endsWith(" - Topic") || MUSICISH.containsMatchIn(rawTitle)

        val live = info.optBoolean("is_live") ||
            str(info, "live_status").let { it == "is_live" || it == "is_upcoming" }

        return VideoMeta(
            id = str(info, "id"),
            title = title.ifEmpty { L("Без назви", "Untitled", "Без названия", "Sin título", "Sem título") },
            artist = artist,
            durationSec = info.optLong("duration"),
            isMusic = isMusic,
            isLive = live,
        )
    }
}
