package com.musicbox.app.net

import android.content.Context
import android.net.Uri
import com.musicbox.app.data.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Пошук кількох пісень за зображеннями (до 10): власний список, окремий від «останніх трьох». */
object Batch {
    data class Item(
        val id: Long, val name: String, val trackId: String = "", val failed: Boolean = false,
        val ids: List<String> = emptyList(), val dlKey: Long = 0L,
    )

    val items = MutableStateFlow<List<Item>>(emptyList())
    var hidden: Set<String> = emptySet()   // id треків, яких не показуємо в «останніх трьох»
        private set
    private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun prefs() = app?.getSharedPreferences("batch", Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (app != null) return
        app = context.applicationContext
        hidden = prefs()?.getStringSet("hidden", emptySet())?.toSet() ?: emptySet()
        items.value = prefs()?.getString("items", "").orEmpty().lines().mapNotNull { line ->
            val p = line.split("\t", limit = 3)
            if (p.size < 3) null else Item(p[0].toLong(), p[2], p[1], p[1].isEmpty())
        }
    }

    private fun change(f: (List<Item>) -> List<Item>) {
        items.update(f)
        hidden = hidden + items.value.map { it.trackId }.filter { it.isNotEmpty() }
        prefs()?.edit()
            ?.putString("items", items.value.joinToString("\n") { "${it.id}\t${it.trackId}\t${it.name}" })
            ?.putStringSet("hidden", hidden)?.apply()
    }

    private fun set(id: Long, f: (Item) -> Item) = change { l -> l.map { if (it.id == id) f(it) else it } }
    fun remove(id: Long) = change { l -> l.filter { it.id != id } }
    fun clear() = change { emptyList() }

    fun start(context: Context, uris: List<Uri>) {
        load(context)
        val start = System.currentTimeMillis()
        val new = uris.take(10).mapIndexed { i, _ -> Item(start + i, "") }
        change { new }
        scope.launch {
            new.forEachIndexed { i, item ->
                if (items.value.none { it.id == item.id }) return@forEachIndexed
                var result: Finder.Result? = null
                var name = item.name
                for (attempt in 0..1) {
                    try {
                        result = Finder.byImage(context.applicationContext, uris[i])
                        break
                    } catch (e: Exception) {
                        // Finder кладе назву ненайденої пісні в detail
                        val d = (e as? FinderException)?.detail
                        if (d != null && " — " in d) { name = d; break }
                        if (attempt == 0) delay(20_000)   // найчастіше це ліміт Gemini
                    }
                }
                val r = result
                if (r == null || r.ids.isEmpty()) {
                    set(item.id) { it.copy(name = name, failed = true) }
                } else {
                    val url = Searcher.videoUrl(r.ids[0])
                    val key = Downloads.add(url, r.label, DlStatus.WAITING)
                    set(item.id) { it.copy(name = r.label, ids = r.ids.take(2), dlKey = key) }
                    DownloadService.enqueue(context.applicationContext, url, r.ids.drop(1).take(1).map { Searcher.videoUrl(it) }, key)
                }
                delay(4_000)
            }
        }
        scope.launch {
            while (items.value.any { it.trackId.isEmpty() && !it.failed }) {
                delay(700)
                for (x in items.value.filter { it.trackId.isEmpty() && !it.failed && it.dlKey != 0L }) {
                    val track = x.ids.firstNotNullOfOrNull { Library.findByVideo(it) }
                    val d = Downloads.items.value.firstOrNull { it.key == x.dlKey }
                    if (track != null) set(x.id) { it.copy(trackId = track.id) }
                    else if (d == null) remove(x.id)   // скасовано вручну
                    else if (d.status == DlStatus.FAILED) {
                        set(x.id) { it.copy(failed = true) }
                        Downloads.dismiss(x.dlKey)
                    }
                }
            }
        }
    }
}
