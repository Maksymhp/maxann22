package com.musicbox.app.net

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.musicbox.app.App
import com.musicbox.app.L
import com.musicbox.app.R
import com.musicbox.app.data.KIND_BOOK
import com.musicbox.app.data.KIND_MUSIC
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.Library
import com.musicbox.app.data.Names
import com.musicbox.app.data.Track
import com.musicbox.app.data.VideoMeta
import com.musicbox.app.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Фонова служба: пісні завантажуються й коли застосунок згорнуто чи закрито.
 * Завдання може мати кілька посилань-кандидатів — вони пробуються по черзі, доки одне не завантажиться.
 * Приймається лише музика (до 10 хв); звичайні відео не качаються.
 */
class DownloadService : Service() {
    private class Task(val urls: List<String>, val plan: Plan?, val listId: String?, val key: Long?, val any: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Task>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)

    @Volatile
    private var lastStartId = 0
    private var worker: Job? = null
    private var doneCounter = 1000
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** Користувач скасував завантаження — не помилка. */
    private class UserCancelled : Exception()

    /** Розділ вимкнений у налаштуваннях — не качаємо й тумблер не чіпаємо. */
    private class SectionOff(message: String) : Exception(message)

    private fun podcastsOff() = L("Подкасти вимкнено", "Podcasts are off", "Подкасты выключены", "Pódcasts desactivados", "Podcasts desativados")

    private fun booksOff() = L("Аудіокниги вимкнено", "Audiobooks are off", "Аудиокниги выключены", "Audiolibros desactivados", "Audiolivros desativados")

    /** Процесор не засинає, поки йде завантаження: працює й при вимкненому екрані та згорнутому застосунку. */
    private fun holdWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(android.os.PowerManager::class.java)
            val wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "maxann:download")
            wl.setReferenceCounted(false)
            wl.acquire(3 * 60 * 60 * 1000L)
            wakeLock = wl
        } catch (e: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Exception) {
        }
        wakeLock = null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        holdWakeLock()
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildOngoing(L("Завантаження…", "Downloading…", "Загрузка…", "Descargando…", "Baixando…"), -1),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        val urls = ArrayList<String>()
        val first = intent?.getStringExtra(EXTRA_URL)
        if (first != null) urls.add(first)
        val alts = intent?.getStringArrayListExtra(EXTRA_ALT)
        if (alts != null) urls.addAll(alts)
        var plan: Plan? = null
        val planJson = intent?.getStringExtra(EXTRA_PLAN)
        if (planJson != null) {
            try {
                plan = Plan.fromJson(planJson)
            } catch (e: Exception) {
                plan = null
            }
        }
        val listId = intent?.getStringExtra(EXTRA_LIST)
        val reuse = intent?.getLongExtra(EXTRA_KEY, -1L) ?: -1L
        val any = intent?.getBooleanExtra(EXTRA_ANY, false) == true
        if (urls.isNotEmpty() || plan != null || listId != null) {
            pending.incrementAndGet()
            queue.trySend(Task(urls, plan, listId, if (reuse >= 0) reuse else null, any))
        }
        if (worker == null) {
            worker = scope.launch {
                for (task in queue) {
                    try {
                        process(task)
                    } finally {
                        if (pending.decrementAndGet() <= 0) stopSelf(lastStartId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private suspend fun process(task: Task) {
        var plan = task.plan
        val lid = task.listId
        if (plan == null && lid != null) {   // посилання на плейлист з «Поділитись»: список відео беремо вже тут, у службі
            try {
                plan = Finder.songPlaylist(lid)
            } catch (e: Throwable) {
                val k = Downloads.add("YouTube")
                Downloads.update(k) { it.copy(status = DlStatus.FAILED, message = "Error", detail = Engine.detail(e)) }
                return
            }
        }
        if (plan != null) {
            processPlan(plan)
            return
        }
        val key = task.key ?: Downloads.add(task.urls.first())
        if (Downloads.isCancelled(key)) return
        var last: Throwable? = null
        for ((n, url) in task.urls.withIndex()) {
            val tries = if (n == 0) 3 else 1   // потрібну пісню пробуємо тричі, перш ніж брати запасну
            for (t in 1..tries) {
                try {
                    attempt(key, url, task.any)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UserCancelled) {
                    return
                } catch (e: SectionOff) {
                    Downloads.update(key) { it.copy(status = DlStatus.FAILED, title = e.message ?: "", message = "Error", detail = e.message ?: "") }
                    result(e.message ?: "")
                    return
                } catch (e: Throwable) {
                    if (Downloads.isCancelled(key)) return
                    last = e
                    Downloads.update(key) { it.copy(status = DlStatus.WAITING, percent = 0) }
                    if (Engine.isHardError(e)) break
                    if (t < tries) delay(1500L * t)
                }
            }
        }
        val err = last ?: IllegalStateException("Error")
        Downloads.update(key) { it.copy(status = DlStatus.FAILED, message = "Error", detail = Engine.detail(err)) }
        result("Error")
    }

    /** Одна спроба: кидає виняток, якщо не вдалося (тоді пробується наступний кандидат). */
    private suspend fun attempt(key: Long, url: String, any: Boolean = false) {
        val isYt = Names.extractUrl(url) != null
        val id: String
        val canonical: String
        if (isYt) {
            id = Names.videoId(url) ?: throw IllegalArgumentException("Bad link")
            canonical = "https://www.youtube.com/watch?v=$id"
        } else {
            id = Engine.urls.entries.firstOrNull { it.value == url }?.key ?: ("sc" + Integer.toHexString(url.hashCode()))
            canonical = url
        }
        if (Downloads.isCancelled(key)) throw UserCancelled()
        val existing = Library.findByVideo(id)
        if (existing != null) {
            Library.bump(existing.id)
            Downloads.update(key) { it.copy(title = existing.title, percent = 100, status = DlStatus.DONE, message = "") }
            return
        }

        // рушій розпаковується при першому запуску чи оновлюється — трохи чекаємо
        awaitEngine()

        Downloads.update(key) { it.copy(status = DlStatus.FETCHING) }
        val hostMusic = url.contains("music.youtube.com")
        val hint = Engine.hints[id]
        val meta: VideoMeta = if (hint != null) {
            // відео знайдено пошуком: назва, канал і тривалість уже відомі — зайвого запиту до YouTube не робимо (як у боті)
            val m = Names.metaFromEntry(hint.title, hint.channel)
            VideoMeta(id, m.second, m.first, hint.durationSec, true, false)
        } else {
            try {
                Engine.fetchMeta(canonical, hostMusic)
            } catch (e: Throwable) {
                // не вдалося отримати дані — це не привід не качати: беремо назву з oEmbed, а далі просто завантажуємо
                val o = Engine.oembed(canonical)
                val m = Names.metaFromEntry(o?.first ?: id, o?.second ?: "")
                VideoMeta(id, m.second, m.first, 0L, true, false)
            }
        }
        if (meta.isLive) throw IllegalStateException("live")

        // Пошук качає лише музику до 10 хв; пряме посилання чи «Поділитись» — будь-яке відео будь-якої довжини.
        val pod = !meta.isMusic || meta.durationSec > Names.MAX_SONG_SEC || id in Finder.asPodcast
        val song = meta.durationSec <= 30 * 60L   // дуже довгі відео — стиснутий звук (інакше файл величезний)
        val shownTitle = if (meta.artist.isNotEmpty()) meta.artist + " — " + meta.title else meta.title
        if (pod && !com.musicbox.app.data.Settings.podcastsEnabled.value) throw SectionOff(podcastsOff() + ": " + shownTitle)
        Downloads.update(key) { it.copy(status = DlStatus.DOWNLOADING, title = shownTitle, percent = 0, podcast = pod) }
        ongoing(shownTitle, 0)

        var lastShown = -10
        val temp = downloadMp3Safe(canonical, id, song, key) { pct ->
            val p = pct.coerceIn(0, 100)
            Downloads.update(key) { it.copy(percent = p) }
            if (p - lastShown >= 4) {
                lastShown = p
                ongoing(shownTitle, p)
            }
        }
        if (Downloads.isCancelled(key)) {
            temp.delete()
            throw UserCancelled()
        }

        val stored = store(temp, meta.artist, meta.title, id, if (pod) "podcasts" else null)
        val track = Track(
            id = Library.newId(),
            title = meta.title,
            artist = meta.artist,
            fileName = stored.first,
            durationMs = stored.second,
            videoId = id,
            kind = if (pod) com.musicbox.app.data.KIND_PODCAST else KIND_MUSIC,
            fav = false,
            addedAt = System.currentTimeMillis(),
            inAll = !pod,
        )
        Library.addTrack(track)
        Downloads.update(key) { it.copy(percent = 100, status = DlStatus.DONE, message = "") }
        result(L("Додано: ", "Added: ", "Добавлено: ", "Añadido: ", "Adicionado: ") + shownTitle)
    }

    private suspend fun awaitEngine() {
        var waited = 0
        while (Engine.status.value == EngineStatus.STARTING && waited < 180) {
            delay(500)
            waited += 1
        }
        if (Engine.status.value != EngineStatus.READY) {
            throw IllegalStateException(L("Рушій завантаження не запустився: ", "The download engine failed to start: ", "Движок загрузки не запустился: ", "El motor de descarga no se inició: ", "O motor de download não iniciou: ") + Engine.error)
        }
    }

    private fun downloadMp3Safe(url: String, id: String, music: Boolean, key: Long, onProgress: (Int) -> Unit): File {
        val stop = { Downloads.isCancelled(key) }
        return try {
            Engine.downloadMp3(url, id, music, Library.musicDir, stop, onProgress)
        } catch (e: Throwable) {
            if (!stop() && Engine.isAuthError(e) && Engine.tryUpdateOnce(applicationContext)) {
                Engine.downloadMp3(url, id, music, Library.musicDir, stop, onProgress)
            } else {
                throw e
            }
        }
    }

    /** Готовий mp3 -> у вибрану папку або в папку застосунку під гарною назвою; повертає (ім'я/посилання, тривалість). */
    private fun store(temp: File, artist: String, title: String, id: String, sub: String? = null): Pair<String, Long> {
        val duration = Library.readDuration(Uri.fromFile(temp))
        val base = safeName(if (artist.isNotEmpty()) "$artist - $title" else title)
        val moved = Library.moveToChosenFolder(temp, base, id, sub)
        return Pair(moved ?: Library.niceName(temp, base, id), duration)
    }

    /** Імпорт плейлиста YouTube чи аудіокнига: файли качаються по черзі й лягають у добірку в порядку списку. */
    private suspend fun processPlan(plan: Plan) {
        val book = plan.kind == LK_BOOK
        if (book && !com.musicbox.app.data.Settings.booksEnabled.value) {
            Downloads.add("", booksOff() + ": " + plan.name, DlStatus.FAILED)
            result(booksOff())
            return
        }
        val key = Downloads.add("", plan.name, DlStatus.WAITING, book)
        // файли добірки лягають у власну папку: «Назва добірки/», а книги — «books/Назва книги/»
        val sub = if (book) "books/" + safeName(plan.name) else safeName(plan.name)
        var cancelledPlan = false
        var lastError: Throwable? = null
        var failedAt = -1
        var failedCount = 0
        try {
            awaitEngine()
            val listId = Library.findList(plan.kind, plan.name) ?: Library.createList(plan.name, plan.kind)
            val total = plan.entries.size
            val ordered = ArrayList<String>()
            for ((i, e) in plan.entries.withIndex()) {
                if (Downloads.isCancelled(key)) {
                    cancelledPlan = true
                    break
                }
                val label = plan.name + " (" + (i + 1) + "/" + total + ")"
                Downloads.update(key) { it.copy(status = DlStatus.DOWNLOADING, title = label, percent = i * 100 / total) }
                ongoing(label, i * 100 / total)
                if (!book && e.durationSec > Names.MAX_SONG_SEC) {
                    if (com.musicbox.app.data.Settings.podcastsEnabled.value) enqueue(applicationContext, "https://www.youtube.com/watch?v=" + e.id)   // у подкасти
                    continue
                }   // не музика (довге відео) — пропускаємо
                Library.state.value.tracks.filter { it.videoId == e.id && it.fileName.isEmpty() }.forEach { Library.deleteTrack(it.id) }
                val existing = Library.findByVideo(e.id)
                if (existing != null) {   // уже скачано раніше — просто ставимо на своє місце
                    ordered.add(if (book) ordered.size else 0, existing.id)
                    Library.setListTracks(listId, ordered)
                    continue
                }
                var done = false
                for (attempt in 1..2) {
                    try {
                        val canonical = "https://www.youtube.com/watch?v=" + e.id
                        val artist: String
                        val title: String
                        if (book) {
                            artist = if (plan.author.isNotEmpty()) plan.author else Names.cleanChannel(e.channel)
                            title = Names.cleanTitle(e.title)
                        } else {
                            val m = Names.metaFromEntry(e.title, e.channel)
                            artist = m.first
                            title = m.second
                        }
                        val speech = book
                        val temp = downloadMp3Safe(canonical, e.id, !speech, key) { pct ->
                            val p = (i * 100 + pct.coerceIn(0, 100)) / total
                            Downloads.update(key) { it.copy(percent = p) }
                        }
                        if (Downloads.isCancelled(key)) {
                            temp.delete()
                            cancelledPlan = true
                            break
                        }
                        val stored = store(temp, artist, title, e.id, sub)
                        val track = Track(
                            id = Library.newId(),
                            title = title,
                            artist = artist,
                            fileName = stored.first,
                            durationMs = stored.second,
                            videoId = e.id,
                            kind = if (book) KIND_BOOK else KIND_MUSIC,
                            fav = false,
                            addedAt = System.currentTimeMillis(),
                            inAll = false,
                        )
                        Library.addTrack(track)
                        ordered.add(if (book) ordered.size else 0, track.id)
                        Library.setListTracks(listId, ordered)
                        done = true
                        break
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        if (Downloads.isCancelled(key)) {
                            cancelledPlan = true
                            break
                        }
                        lastError = t
                        delay(1500)
                    }
                }
                if (cancelledPlan) break
                if (!done) {
                    failedCount += 1
                    if (failedAt < 0) failedAt = i + 1
                    if (!book) {   // незавантажена пісня лишається в добірці червоною
                        val m = Names.metaFromEntry(e.title, e.channel)
                        val bad = Track(id = Library.newId(), title = m.second, artist = m.first, fileName = "", durationMs = 0L,
                            videoId = e.id, kind = KIND_MUSIC, fav = false, addedAt = System.currentTimeMillis(), inAll = false)
                        Library.addTrack(bad)
                        ordered.add(0, bad.id)
                        Library.setListTracks(listId, ordered)
                    }
                    if (book) break   // книга: зупиняємось, щоб не було «дірки» (повторне надсилання докачає решту)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            lastError = t
            failedCount = maxOf(failedCount, 1)
        }
        if (cancelledPlan) {
            Downloads.dismiss(key)
            return
        }
        if (failedCount == 0) {
            Downloads.update(key) { it.copy(percent = 100, status = DlStatus.DONE, message = plan.warn) }
            result(plan.name)
        } else {
            val det = (lastError?.let { Engine.detail(it) } ?: "") + (if (failedAt > 0) " [part $failedAt, failed $failedCount]" else "")
            Downloads.update(key) { it.copy(status = DlStatus.FAILED, message = "Error", detail = det) }
            result("Error")
        }
    }

    private fun safeName(s: String): String {
        val cleaned = s.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().take(120)
        return cleaned.ifEmpty { "track" }
    }

    // ---------------------------------------------------------------- сповіщення

    private fun contentIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun buildOngoing(text: String, percent: Int): Notification {
        val b = NotificationCompat.Builder(this, App.CH_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle("Maxann")
            .setContentText(text)
            .setContentIntent(contentIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (percent in 0..100) b.setProgress(100, percent, false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private fun ongoing(text: String, percent: Int) {
        try {
            NotificationManagerCompat.from(this).notify(NOTIF_ID, buildOngoing(text, percent))
        } catch (e: SecurityException) {
            // немає дозволу на сповіщення — завантаження все одно триває
        }
    }

    private fun result(text: String) {
        try {
            val n = NotificationCompat.Builder(this, App.CH_RESULTS)
                .setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle("Maxann")
                .setContentText(text)
                .setContentIntent(contentIntent())
                .setAutoCancel(true)
                .build()
            doneCounter += 1
            NotificationManagerCompat.from(this).notify(doneCounter, n)
        } catch (e: SecurityException) {
            // без дозволу сповіщення не показуємо
        }
    }

    companion object {
        private const val NOTIF_ID = 77
        private const val EXTRA_URL = "url"
        private const val EXTRA_ALT = "alts"
        private const val EXTRA_PLAN = "plan"
        private const val EXTRA_LIST = "list"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_ANY = "any"

        fun enqueue(context: Context, url: String, alts: List<String> = emptyList(), key: Long? = null, any: Boolean = false) {
            val i = Intent(context, DownloadService::class.java).putExtra(EXTRA_URL, url).putExtra(EXTRA_ANY, any)
            if (key != null) i.putExtra(EXTRA_KEY, key)
            if (alts.isNotEmpty()) i.putStringArrayListExtra(EXTRA_ALT, ArrayList(alts))
            ContextCompat.startForegroundService(context, i)
        }

        /** Посилання на плейлист пісень: службa сама отримає список і завантажить усе в окрему добірку. */
        fun enqueuePlaylistLink(context: Context, listId: String) {
            val i = Intent(context, DownloadService::class.java).putExtra(EXTRA_LIST, listId)
            ContextCompat.startForegroundService(context, i)
        }

        /** Імпорт плейлиста чи аудіокнига. */
        fun enqueuePlan(context: Context, plan: Plan) {
            val i = Intent(context, DownloadService::class.java).putExtra(EXTRA_PLAN, plan.toJson())
            ContextCompat.startForegroundService(context, i)
        }

        /** Список кандидатів за ідентифікаторами відео (першим пробується перший). */
        fun enqueueIds(context: Context, ids: List<String>, key: Long? = null) {
            if (ids.isEmpty()) return
            val urls = ids.map { Engine.urls[it] ?: ("https://www.youtube.com/watch?v=$it") }
            enqueue(context, urls.first(), urls.drop(1), key)
        }
    }
}
