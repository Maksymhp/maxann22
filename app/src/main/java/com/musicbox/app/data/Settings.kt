package com.musicbox.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/** Налаштування, що зберігаються на телефоні. */
object Settings {
    private lateinit var prefs: SharedPreferences

    /** Чи ввімкнено розділ «Аудіокниги» (тумблер у налаштуваннях). */
    val booksEnabled = MutableStateFlow(false)

    /** Коли натиснули «Очистити» в списку останніх: пісні, додані раніше, у списку не показуються (з бібліотеки не видаляються). */
    val podcastsEnabled = MutableStateFlow(false)

    fun setPodcasts(on: Boolean) {
        prefs.edit().putBoolean("podcasts", on).apply()
        podcastsEnabled.value = on
    }

    /** Чи ввімкнено добірку «Чарти». */
    val chartsEnabled = MutableStateFlow(false)

    fun setCharts(on: Boolean) {
        prefs.edit().putBoolean("charts", on).apply()
        chartsEnabled.value = on
    }

    /** Допомога в пошуку: 0 — завжди питати, 1 — адаптивно, 2 — вимкнено. */
    val searchHelp = MutableStateFlow(2)

    fun setSearchHelp(mode: Int) {
        prefs.edit().putInt("search_help", mode).apply()
        searchHelp.value = mode
    }

    /** Усі налаштування для резервної копії (без доступу до папки: на іншому телефоні він недійсний). */
    fun exportAll(): org.json.JSONObject {
        val o = org.json.JSONObject()
        for ((k, v) in prefs.all) if (v != null && !k.contains("tree", true)) {
            o.put(k, org.json.JSONArray().put(v.javaClass.simpleName).put(v.toString()))
        }
        return o
    }

    fun importAll(o: org.json.JSONObject) {
        val e = prefs.edit()
        for (k in o.keys()) {
            val a = o.getJSONArray(k)
            val v = a.getString(1)
            when (a.getString(0)) {
                "Boolean" -> e.putBoolean(k, v.toBoolean())
                "Integer" -> e.putInt(k, v.toInt())
                "Long" -> e.putLong(k, v.toLong())
                "Float" -> e.putFloat(k, v.toFloat())
                "String" -> e.putString(k, v)
            }
        }
        e.commit()
    }

    val recentClearedAt = MutableStateFlow(0L)

    /** Номер кольору застосунку (0 — фіолетовий, за замовчуванням). */
    val colorIndex = MutableStateFlow(0)

    /** Яскравий колір активної пісні: -1 — парний до кольору теми. */
    val activeIndex = MutableStateFlow(-1)

    /** Колір тексту й рамки острівка (номер яскравого кольору) і чорний фон. */
    val vivid = MutableStateFlow(false)   // тумблер «Яскраві кольори»
    val islandIndex = MutableStateFlow(4)
    val islandBlack = MutableStateFlow(false)

    val neonPlaying = MutableStateFlow(false)

    fun setNeonPlaying(on: Boolean) {
        prefs.edit().putBoolean("neon_playing", on).apply()
        neonPlaying.value = on
        com.musicbox.app.ui.setNeonPlayingTheme(on)
    }

    fun setVivid(on: Boolean) {
        prefs.edit().putBoolean("vivid", on).apply()
        vivid.value = on
        com.musicbox.app.ui.setVivid(on)
    }

    fun setIsland(i: Int) {
        prefs.edit().putInt("island", i).apply()
        islandIndex.value = i
        com.musicbox.app.ui.setIslandPalette(i, islandBlack.value)
    }

    fun setIslandBlack(b: Boolean) {
        prefs.edit().putBoolean("island_black", b).apply()
        islandBlack.value = b
        com.musicbox.app.ui.setIslandPalette(islandIndex.value, b)
    }

    /** Власний ключ Gemini, введений в налаштуваннях; порожньо — ключ із збірки (GitHub secret). */
    var userGeminiKey: String
        get() = if (::prefs.isInitialized) prefs.getString("gemini_key", "") ?: "" else ""
        set(v) {
            prefs.edit().putString("gemini_key", v).apply()
        }

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        podcastsEnabled.value = prefs.getBoolean("podcasts", false)
        chartsEnabled.value = prefs.getBoolean("charts", false)
        searchHelp.value = prefs.getInt("search_help", if (prefs.getBoolean("choose_version", false)) 0 else 2)
        booksEnabled.value = prefs.getBoolean("books", false)
        colorIndex.value = prefs.getInt("color", 0)
        recentClearedAt.value = prefs.getLong("recent_cleared", 0L)
        neonPlaying.value = prefs.getBoolean("neon_playing", false)
        com.musicbox.app.ui.setNeonPlayingTheme(neonPlaying.value)
        vivid.value = prefs.getBoolean("vivid", false)
        com.musicbox.app.ui.setVivid(vivid.value)
        com.musicbox.app.ui.setPalette(colorIndex.value)
        // раніше «Неон» був кружечком кольору №8
        if (colorIndex.value == 8) {
            prefs.edit().putInt("color", 0).putBoolean("neon", true).apply()
            colorIndex.value = 0
            com.musicbox.app.ui.setPalette(0)
        }
        neon.value = prefs.getBoolean("neon", false)
        com.musicbox.app.ui.setNeonTheme(neon.value)
        buttonIndex.value = prefs.getInt("button_color", -1)
        com.musicbox.app.ui.setButtonPalette(buttonIndex.value)
        activeIndex.value = prefs.getInt("active", -1)
        com.musicbox.app.ui.setActivePalette(activeIndex.value)
        islandIndex.value = prefs.getInt("island", 4)
        islandBlack.value = prefs.getBoolean("island_black", false)
        com.musicbox.app.ui.setIslandPalette(islandIndex.value, islandBlack.value)
    }

    fun setActive(i: Int) {
        prefs.edit().putInt("active", i).apply()
        activeIndex.value = i
        com.musicbox.app.ui.setActivePalette(i)
    }

    fun clearRecent() {
        val now = System.currentTimeMillis()
        prefs.edit().putLong("recent_cleared", now).apply()
        recentClearedAt.value = now
    }

    /** Тумблер «Неон» і колір кнопок (-1 — як у теми). */
    val neon = MutableStateFlow(false)
    val buttonIndex = MutableStateFlow(-1)

    fun setNeon(on: Boolean) {
        prefs.edit().putBoolean("neon", on).apply()
        neon.value = on
        com.musicbox.app.ui.setNeonTheme(on)
    }

    fun setButtonColor(i: Int) {
        prefs.edit().putInt("button_color", i).apply()
        buttonIndex.value = i
        com.musicbox.app.ui.setButtonPalette(i)
    }

    fun setColor(i: Int) {
        prefs.edit().putInt("color", i).apply()
        colorIndex.value = i
        com.musicbox.app.ui.setPalette(i)
    }

    fun setBooks(on: Boolean) {
        prefs.edit().putBoolean("books", on).apply()
        booksEnabled.value = on
    }

    /** Папка для пісень (дерево SAF); порожньо — папка застосунку. */
    var treeUri: String
        get() = prefs.getString("tree", "") ?: ""
        set(v) {
            prefs.edit().putString("tree", v).apply()
        }

    /** Мова інтерфейсу: uk, en, ru, es, pt. */
    var language: String
        get() = java.util.Locale.getDefault().language.let { if (it in listOf("uk", "en", "ru", "es", "pt")) it else "en" }
        set(v) {
            prefs.edit().putString("lang", v).apply()
        }

    var lastUpdate: Long
        get() = prefs.getLong("ytdlp_update", 0L)
        set(v) {
            prefs.edit().putLong("ytdlp_update", v).apply()
        }
}
