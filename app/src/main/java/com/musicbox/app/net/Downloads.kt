package com.musicbox.app.net

import com.musicbox.app.L
import kotlinx.coroutines.flow.MutableStateFlow

enum class DlStatus { WAITING, FETCHING, DOWNLOADING, DONE, FAILED }

data class DlItem(
    val key: Long,
    val url: String,
    val title: String,
    val percent: Int,
    val status: DlStatus,
    val message: String = "",
    val detail: String = "",
    val at: Long = System.currentTimeMillis(),
    val book: Boolean = false,
    val podcast: Boolean = false,
)

/** Стан завантажень для екрана (що качається, що готове, що не вдалось). */
object Downloads {
    val items = MutableStateFlow<List<DlItem>>(emptyList())
    private var counter = 0L

    @Synchronized
    fun add(url: String): Long {
        counter += 1
        val key = counter
        items.value = items.value + DlItem(key, url, "…", 0, DlStatus.WAITING)
        return key
    }

    @Synchronized
    fun update(key: Long, block: (DlItem) -> DlItem) {
        items.value = items.value.map { if (it.key == key) block(it) else it }
    }

    @Synchronized
    fun add(url: String, title: String, status: DlStatus, book: Boolean = false): Long {
        counter += 1
        val key = counter
        items.value = items.value + DlItem(key, url, title, 0, status, book = book)
        return key
    }

    private val cancelled = HashSet<Long>()

    /** Скасувати завантаження: рядок зникає, а служба зупиняє роботу над ним. */
    @Synchronized
    fun cancel(key: Long) {
        cancelled.add(key)
        items.value = items.value.filter { it.key != key }
    }

    @Synchronized
    fun isCancelled(key: Long): Boolean = cancelled.contains(key)

    @Synchronized
    fun dismiss(key: Long) {
        items.value = items.value.filter { it.key != key }
    }

    @Synchronized
    fun clearFinished() {
        items.value = items.value.filter { it.status != DlStatus.DONE && it.status != DlStatus.FAILED }
    }
}
