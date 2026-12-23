package com.musicbox.app.data

import android.content.Context
import android.content.ContentValues
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.musicbox.app.L
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Вбудовані добірки: «Вся музика», «Улюблене», «Аудіокниги». Решта — власні. */
const val LIST_ALL = "all"
const val LIST_FAV = "fav"
const val LIST_BOOKS = "books"

const val KIND_MUSIC = "music"
const val KIND_BOOK = "book"
const val KIND_PODCAST = "podcast"
const val LIST_PODCASTS = "podcasts"
const val LIST_CHARTS = "charts"   // онлайн-добірка: її пісні в бібліотеці не зберігаються

/** Тип власної добірки: звичайна, імпорт плейлиста YouTube (пісні лише в ній), книга. */
const val LK_CUSTOM = "custom"
const val LK_IMPORT = "import"
const val LK_BOOK = "book"

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val fileName: String,
    val durationMs: Long,
    val videoId: String?,
    val kind: String,
    val fav: Boolean,
    val addedAt: Long,
    val inAll: Boolean = true,   // false — пісня лише у своєму плейлисті (імпорт) чи книзі, у «Вся музика» її нема
)

data class UserList(val id: String, val name: String, val kind: String, val trackIds: List<String>)

/** Закладка в аудіокнизі: добірка-книга, файл і момент у ньому. */
data class Mark(val id: String, val listId: String, val trackId: String, val positionMs: Long, val createdAt: Long)

data class LibState(
    val tracks: List<Track> = emptyList(),
    val lists: List<UserList> = emptyList(),
    val marks: List<Mark> = emptyList(),
)

/**
 * Уся бібліотека живе на телефоні: mp3-файли — у папці застосунку чи в обраній папці, список і добірки — у library.json.
 * Нічого з цього не залежить від інтернету чи Telegram.
 */
object Library {
    private lateinit var dir: File
    private lateinit var appCtx: Context
    private lateinit var jsonFile: File
    private val _state = MutableStateFlow(LibState())
    val state: StateFlow<LibState> = _state

    val musicDir: File get() = dir

    val rootDir: File get() = File(Environment.getExternalStorageDirectory(), "maxannmusic")
    @Volatile var rooted = false
        private set

    private fun clean(n: String) = n.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().take(100).ifEmpty { "music" }

    /** Переходить у maxannmusic. true — відновлено з копії, треба перечитати налаштування. */
    @Synchronized
    fun useRoot(): Boolean {
        if (rooted) return false
        rootDir.mkdirs()
        if (!rootDir.canWrite()) return false
        val copy = File(rootDir, "backup.json")
        var restored = false
        try {
            if (copy.exists() && _state.value.tracks.isEmpty()) {
                val j = JSONObject(copy.readText())
                jsonFile.writeText(j.getString("library"))
                Settings.importAll(j.getJSONObject("settings"))
                dir = rootDir
                _state.value = load()
                restored = true
            } else {
                if (copy.exists()) copy.copyTo(File(rootDir, "backup_old.json"), true)
                val moved = _state.value.tracks.map { move(it) }
                dir = rootDir
                update { it.copy(tracks = moved) }
            }
        } catch (e: Exception) {
            return false
        }
        rooted = true
        appCtx.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putBoolean("on", true).apply()
        backup()
        return restored
    }

    private fun move(t: Track): Track {
        if (t.fileName.isEmpty()) return t
        return try {
            val list = _state.value.lists.firstOrNull { it.trackIds.contains(t.id) }
            val sub = when {
                t.kind == KIND_BOOK -> "books/" + clean(list?.name ?: t.artist)
                t.kind == KIND_PODCAST -> "podcasts"
                !t.inAll && list?.kind == LK_IMPORT -> clean(list.name)
                else -> "music"
            }
            val name = clean(if (t.artist.isNotEmpty()) t.artist + " - " + t.title else t.title)
            var target = File(rootDir, "$sub/$name.mp3")
            if (target.exists()) target = File(rootDir, "$sub/$name [${t.videoId ?: t.id}].mp3")
            target.parentFile?.mkdirs()
            val input = appCtx.contentResolver.openInputStream(uriOf(t)) ?: return t.copy(fileName = keep(t))
            input.use { i -> target.outputStream().use { o -> i.copyTo(o) } }
            deleteFile(t)
            t.copy(fileName = target.relativeTo(rootDir).path)
        } catch (e: Exception) {
            t.copy(fileName = keep(t))
        }
    }

    /** Файл не перенісся: лишаємо посилання на старе місце. */
    private fun keep(t: Track): String = if (isUri(t)) t.fileName else File(dir, t.fileName).relativeTo(rootDir).path

    @Synchronized
    fun backup() {
        if (!rooted) return
        try {
            val j = JSONObject().put("library", jsonFile.readText()).put("settings", Settings.exportAll())
            File(rootDir, "backup.json").writeText(j.toString())
        } catch (e: Exception) {
        }
    }

    fun bump(id: String) = update { s -> s.copy(tracks = s.tracks.map { if (it.id == id) it.copy(addedAt = System.currentTimeMillis()) else it }) }

    /** Кожна підпапка maxannmusic — добірка; такі пісні не йдуть у «Вся музика». */
    private fun scanRoot(): Int {
        val known = _state.value.tracks.map { it.fileName }.toHashSet()
        var count = 0
        for (f in rootDir.walkTopDown()) {
            if (!f.isFile || f.name.startsWith(".") || AUDIO_EXT.none { f.name.lowercase().endsWith(it) }) continue
            val path = f.relativeTo(rootDir).path
            val parts = path.split("/")
            if (parts.size < 2 || path in known) continue
            val top = parts[0]
            val base = f.nameWithoutExtension.replace(ID_SUFFIX, "")
            val kind = if (top == "books") KIND_BOOK else if (top == "podcasts") KIND_PODCAST else KIND_MUSIC
            val t = Track(
                id = newId(), title = base.substringAfter(" - ").trim(),
                artist = if (" - " in base) base.substringBefore(" - ").trim() else "",
                fileName = path, durationMs = readDuration(Uri.fromFile(f)),
                videoId = ID_SUFFIX.find(f.nameWithoutExtension)?.groupValues?.get(1),
                kind = kind, fav = false, addedAt = f.lastModified(), inAll = top == "music",
            )
            addTrack(t)
            count++
            val listKind = if (top == "books") LK_BOOK else if (top == "music" || top == "podcasts") null else LK_IMPORT
            if (listKind != null) {
                val name = if (top == "books" && parts.size > 2) parts[1] else top
                val listId = findList(listKind, name) ?: createList(name, listKind)
                update { s -> s.copy(lists = s.lists.map { if (it.id == listId) it.copy(trackIds = it.trackIds + t.id) else it }) }
            }
        }
        return count
    }

    @Synchronized
    fun init(context: Context) {
        val app = context.applicationContext
        appCtx = app
        dir = app.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(app.filesDir, "music")
        dir.mkdirs()
        jsonFile = File(app.filesDir, "library.json")
        if (app.getSharedPreferences("root", Context.MODE_PRIVATE).getBoolean("on", false) && rootDir.canWrite()) {
            dir = rootDir
            rooted = true
        }
        _state.value = load()
    }

    fun fileOf(t: Track): File = File(dir, t.fileName)

    /** Файл у вибраній користувачем папці зберігається як посилання content://, у папці застосунку — як ім'я файлу. */
    fun isUri(t: Track): Boolean = t.fileName.startsWith("content://")

    fun uriOf(t: Track): Uri = if (isUri(t)) Uri.parse(t.fileName) else Uri.fromFile(File(dir, t.fileName))

    fun sizeOf(t: Track): Long {
        return try {
            if (isUri(t)) {
                var size = 0L
                appCtx.contentResolver.query(Uri.parse(t.fileName), arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) size = c.getLong(0)
                }
                size
            } else {
                File(dir, t.fileName).length()
            }
        } catch (e: Exception) {
            0L
        }
    }

    private fun deleteFile(t: Track) {
        if (t.fileName.isEmpty()) return
        try {
            if (isUri(t)) {
                val uri = Uri.parse(t.fileName)
                if (uri.authority == MediaStore.AUTHORITY) appCtx.contentResolver.delete(uri, null, null)
                else DocumentFile.fromSingleUri(appCtx, uri)?.delete()
            } else {
                File(dir, t.fileName).delete()
            }
        } catch (e: Exception) {
        }
    }

    /** Чи файл пісні ще існує (для посилань content://: «ні» лише коли це точно так — файл видалили чи доступ зник). */
    private fun fileExists(fileName: String): Boolean {
        if (!fileName.startsWith("content://")) return File(dir, fileName).exists()
        return try {
            appCtx.contentResolver.openFileDescriptor(Uri.parse(fileName), "r")?.use { true } ?: false
        } catch (e: java.io.FileNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        } catch (e: Exception) {
            true
        }
    }

    /** Типова папка для пісень: «Музика/maxannmussic» у пам'яті телефона (створюється сама, дозволів не треба). */
    const val DEFAULT_FOLDER = "maxannmussic"

    private fun saveToDefaultFolder(file: File, baseName: String, sub: String? = null): String? {
        return try {
            val resolver = appCtx.contentResolver
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues()
                values.put(MediaStore.Audio.Media.DISPLAY_NAME, "$baseName.mp3")
                values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                values.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + DEFAULT_FOLDER + (if (sub.isNullOrBlank()) "" else "/$sub"))
                values.put(MediaStore.Audio.Media.IS_PENDING, 1)
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
                try {
                    val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("no stream")
                    out.use { o -> file.inputStream().use { it.copyTo(o) } }
                    val done = ContentValues()
                    done.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(uri, done, null, null)
                } catch (e: Exception) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (x: Exception) {
                    }
                    return null
                }
                file.delete()
                uri.toString()
            } else {
                null   // Android 8–9: без дозволу на пам'ять — лишаємо в папці застосунку
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Переносить готовий mp3 у папку, яку обрав користувач. Повертає посилання на новий файл
     * або null (папку не обрано / запис не вдався — тоді файл лишається в папці застосунку).
     */
    fun moveToChosenFolder(file: File, baseName: String, videoId: String?, sub: String? = null): String? {
        if (rooted && Settings.treeUri.isEmpty()) {
            val folder = File(dir, sub ?: "music").apply { mkdirs() }
            var target = File(folder, "$baseName.mp3")
            if (target.exists()) target = File(folder, "$baseName [${videoId ?: newId()}].mp3")
            return if (file.renameTo(target)) target.relativeTo(dir).path else null
        }
        val tree = Settings.treeUri
        if (tree.isNotEmpty()) {
            try {
                val root = DocumentFile.fromTreeUri(appCtx, Uri.parse(tree))
                if (root != null && root.canWrite()) {
                    // підпапка добірки (наприклад «Назва добірки» чи «books/Відьмак») створюється в папці музики
                    var target: DocumentFile = root
                    if (!sub.isNullOrBlank()) {
                        for (part in sub.split("/")) {
                            if (part.isBlank()) continue
                            val existing = target.findFile(part)
                            target = if (existing != null && existing.isDirectory) existing
                            else target.createDirectory(part) ?: throw java.io.IOException("no dir")
                        }
                    }
                    var name = baseName
                    if (target.findFile("$name.mp3") != null) name = baseName + " [" + (videoId ?: newId()) + "]"
                    val doc = target.createFile("audio/mpeg", "$name.mp3")
                    val out = if (doc != null) appCtx.contentResolver.openOutputStream(doc.uri) else null
                    if (doc != null && out != null) {
                        out.use { o -> file.inputStream().use { it.copyTo(o) } }
                        file.delete()
                        return doc.uri.toString()
                    }
                }
            } catch (e: SecurityException) {
                // Доступ до старої SAF-папки відкликано Android: забуваємо URI й переходимо до MediaStore.
                Settings.treeUri = ""
            } catch (e: Exception) {
                // Тимчасова помилка вибраної папки — використовуємо типову папку MediaStore.
            }
        }
        return saveToDefaultFolder(file, baseName, sub)
    }

    /** Дає файлу в папці застосунку гарну назву «Виконавець - Назва.mp3» (її бачать, коли пісню пересилають). */
    fun niceName(file: File, baseName: String, videoId: String?): String {
        val folder = file.parentFile ?: dir
        var target = File(folder, "$baseName.mp3")
        if (target.exists() && target.absolutePath != file.absolutePath) {
            target = File(folder, baseName + " [" + (videoId ?: newId()) + "].mp3")
        }
        return (if (file.renameTo(target)) target else file).relativeTo(dir).path
    }

    // ---------------------------------------------------------------- читання

    fun allName() = L("Вся музика", "All music", "Вся музыка", "Toda la música", "Toda a música")
    fun favName() = L("Улюблене", "Favorites", "Избранное", "Favoritas", "Favoritas")
    fun booksName() = L("Аудіокниги", "Audiobooks", "Аудиокниги", "Audiolibros", "Audiolivros")

    fun chartsName() = L("Чарти", "Charts", "Чарты", "Listas de éxitos", "Paradas")

    /** Пісні добірки в порядку за замовчуванням: за останніми доданими (імпорт і книги — як у плейлисті). */
    fun tracksOf(s: LibState, listId: String): List<Track> = when (listId) {
        LIST_ALL -> s.tracks.filter { it.kind == KIND_MUSIC && it.inAll }.sortedByDescending { it.addedAt }
        LIST_FAV -> s.tracks.filter { it.fav && it.kind == KIND_MUSIC }.sortedByDescending { it.addedAt }
        LIST_PODCASTS -> s.tracks.filter { it.kind == KIND_PODCAST }.sortedByDescending { it.addedAt }
        else -> {
            val list = s.lists.firstOrNull { it.id == listId }
            if (list == null) {
                emptyList()
            } else {
                val byId = s.tracks.associateBy { it.id }
                val ordered = list.trackIds.mapNotNull { byId[it] }
                if (list.kind == LK_CUSTOM) ordered.reversed() else ordered
            }
        }
    }

    /** Три останні додані пісні (без книг і без пісень з імпортованих плейлистів). */
    fun recentTracks(s: LibState, n: Int): List<Track> =
        s.tracks.filter { (it.inAll || it.kind == KIND_PODCAST) && it.kind != KIND_BOOK && it.fileName.isNotEmpty() }.sortedByDescending { it.addedAt }.take(n)

    fun listName(s: LibState, listId: String): String = when (listId) {
        LIST_ALL -> allName()
        LIST_FAV -> favName()
        LIST_BOOKS -> booksName()
        LIST_PODCASTS -> podcastsName()
        else -> s.lists.firstOrNull { it.id == listId }?.name ?: ""
    }

    fun isCustom(listId: String): Boolean = listId != LIST_PODCASTS &&
        listId != LIST_ALL && listId != LIST_FAV && listId != LIST_BOOKS

    fun listKind(s: LibState, listId: String): String = s.lists.firstOrNull { it.id == listId }?.kind ?: ""

    fun findByVideo(videoId: String): Track? = _state.value.tracks.firstOrNull { it.videoId == videoId && it.fileName.isNotEmpty() }

    fun findList(kind: String, name: String): String? =
        _state.value.lists.firstOrNull { it.kind == kind && it.name == name }?.id

    /** Добірка, з якої «грає» пісня: вказана (якщо пісня в ній є), інакше перша власна, де вона лежить, інакше «Вся музика». */
    fun listFor(s: LibState, trackId: String?, preferred: String): String {
        if (trackId == null) return LIST_ALL
        if (tracksOf(s, preferred).any { it.id == trackId }) return preferred
        val own = s.lists.firstOrNull { it.trackIds.contains(trackId) }
        if (own != null) return own.id
        val t = s.tracks.firstOrNull { it.id == trackId }
        return LIST_ALL
    }

    fun readDuration(uri: Uri): Long {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(appCtx, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }


    // ---------------------------------------------------------------- сканування папки

    private val AUDIO_EXT = listOf(".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma")
    private val ID_SUFFIX = Regex("\\s\\[([A-Za-z0-9_-]{11})]$")

    private class Found(val uri: Uri, val name: String, val modified: Long)

    /** Додає у «Вся музика» всі пісні з папки, яких ще немає в бібліотеці. Повертає, скільки додано. Викликати не з головного потоку. */
    fun scanFolder(): Int {
        if (rooted) return scanRoot()
        val found = ArrayList<Found>()
        val tree = Settings.treeUri
        try {
            if (tree.isNotEmpty()) {
                val treeUri = Uri.parse(tree)
                collectTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri), found, 0)
            } else if (Build.VERSION.SDK_INT >= 29) {
                collectDefaultFolder(found)
            }
        } catch (e: Exception) {
        }
        val known = HashSet<String>()
        val knownVideo = HashSet<String>()
        for (t in _state.value.tracks) {
            known.add(t.fileName)
            known.add(docKey(t.fileName))
            t.videoId?.let { knownVideo.add(it) }
        }
        val added = ArrayList<Track>()
        for (f in found) {
            val str = f.uri.toString()
            if (known.contains(str) || known.contains(docKey(str))) continue
            var base = f.name.substringBeforeLast('.')
            var vid: String? = null
            val m = ID_SUFFIX.find(base)
            if (m != null) {
                vid = m.groupValues[1]
                base = base.removeSuffix(m.value)
            }
            if (vid != null && knownVideo.contains(vid)) continue
            var artist = ""
            var title = base.trim()
            val dash = base.indexOf(" - ")
            if (dash > 0) {
                artist = base.substring(0, dash).trim()
                title = base.substring(dash + 3).trim()
            }
            val meta = readTags(f.uri)
            if (dash <= 0) {
                if (meta.second.isNotBlank()) artist = meta.second
                if (meta.first.isNotBlank()) title = meta.first
            }
            if (title.isEmpty()) title = base
            known.add(str)
            added.add(
                Track(
                    id = newId(),
                    title = title,
                    artist = artist,
                    fileName = str,
                    durationMs = meta.third,
                    videoId = vid,
                    kind = KIND_MUSIC,
                    fav = false,
                    addedAt = if (f.modified > 0) f.modified else System.currentTimeMillis(),
                )
            )
        }
        addTracks(added)
        return added.size
    }

    private fun docKey(fileName: String): String = try {
        if (fileName.startsWith("content://") && DocumentsContract.isDocumentUri(appCtx, Uri.parse(fileName))) {
            "doc:" + DocumentsContract.getDocumentId(Uri.parse(fileName))
        } else {
            fileName
        }
    } catch (e: Exception) {
        fileName
    }

    private fun collectTree(tree: Uri, parentId: String, out: MutableList<Found>, depth: Int) {
        if (depth > 8) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val dirs = ArrayList<String>()
        appCtx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    dirs.add(id)
                } else if (mime.startsWith("audio/") || AUDIO_EXT.any { name.lowercase().endsWith(it) }) {
                    out.add(Found(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, if (c.isNull(3)) 0L else c.getLong(3)))
                }
            }
        }
        for (d in dirs) collectTree(tree, d, out, depth + 1)
    }

    private fun collectDefaultFolder(out: MutableList<Found>) {
        val cols = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val sel = MediaStore.Audio.Media.RELATIVE_PATH + " LIKE ?"
        val args = arrayOf(Environment.DIRECTORY_MUSIC + "/" + DEFAULT_FOLDER + "%")
        appCtx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, sel, args, null)?.use { c ->
            while (c.moveToNext()) {
                val uri = android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                out.add(Found(uri, c.getString(1) ?: continue, c.getLong(2) * 1000L))
            }
        }
    }

    /** (назва, виконавець, тривалість) з тегів файлу. */
    private fun readTags(uri: Uri): Triple<String, String, Long> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(appCtx, uri)
            Triple(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: "",
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "",
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
            )
        } catch (e: Exception) {
            Triple("", "", 0L)
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }

    /** Адреса папки з піснями: вибрана користувачем або «Музика/maxannmussic». */
    fun folderUri(): Uri {
        val tree = Settings.treeUri
        return if (tree.isNotEmpty()) {
            val t = Uri.parse(tree)
            DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t))
        } else {
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + if (rooted) "maxannmusic" else Environment.DIRECTORY_MUSIC + "/" + DEFAULT_FOLDER)
        }
    }

    // ---------------------------------------------------------------- зміни

    fun newId(): String = UUID.randomUUID().toString().take(10)

    fun addTrack(t: Track) = update { s -> s.copy(tracks = s.tracks + t) }

    fun podcastsName() = L("Подкасти", "Podcasts", "Подкасты", "Pódcast", "Podcasts")

    /** Назва так, як її видно в списку: «Виконавець — Назва». */
    fun fullName(t: Track): String = if (t.artist.isNotBlank()) t.artist + " — " + t.title else t.title

    /**
     * Нова повна назва («Виконавець — Назва» або лише назва); файл перейменовується, якщо система дозволяє.
     * Те, що до першого тире з пробілами, стає виконавцем.
     */
    fun renameTrack(id: String, name: String) {
        val t = _state.value.tracks.firstOrNull { it.id == id } ?: return
        val full = name.replace('\n', ' ').trim()
        if (full.isEmpty() || full == fullName(t)) return
        val dash = listOf(" — ", " - ", " – ").firstOrNull { full.contains(it) }
        val artist = if (dash != null) full.substringBefore(dash).trim() else ""
        val title = if (dash != null) full.substringAfter(dash).trim() else full
        var file = t.fileName
        val base = (if (artist.isNotEmpty()) "$artist - $title" else title)
            .replace(Regex("[\\\\/:*?\"<>|]"), "").trim().take(120)
        if (base.isNotEmpty() && com.musicbox.app.play.PlayerHub.ui.value.trackId != id) try {
            if (!isUri(t)) file = niceName(File(dir, file), base, null)
            else if (Uri.parse(file).authority != MediaStore.AUTHORITY)
                file = DocumentsContract.renameDocument(appCtx.contentResolver, Uri.parse(file), "$base.mp3")?.toString() ?: file
        } catch (e: Exception) {
        }
        update { s -> s.copy(tracks = s.tracks.map { if (it.id == id) it.copy(artist = artist, title = title, fileName = file) else it }) }
    }

    fun toggleFav(trackId: String) = update { s ->
        s.copy(tracks = s.tracks.map { if (it.id == trackId) it.copy(fav = !it.fav) else it })
    }

    fun deleteTrack(trackId: String) {
        val t = _state.value.tracks.firstOrNull { it.id == trackId } ?: return
        deleteFile(t)
        update { s ->
            s.copy(
                tracks = s.tracks.filter { it.id != trackId },
                lists = s.lists.map { it.copy(trackIds = it.trackIds.filter { id -> id != trackId }) },
                marks = s.marks.filter { it.trackId != trackId },
            )
        }
    }

    /** Видаляє кілька пісень разом (файли теж): один запис у library.json замість багатьох. Краще викликати не з головного потоку. */
    fun deleteTracks(ids: Collection<String>) {
        val set = ids.toSet()
        for (t in _state.value.tracks) if (set.contains(t.id)) deleteFile(t)
        update { s ->
            s.copy(
                tracks = s.tracks.filter { !set.contains(it.id) },
                lists = s.lists.map { it.copy(trackIds = it.trackIds.filter { id -> !set.contains(id) }) },
                marks = s.marks.filter { !set.contains(it.trackId) },
            )
        }
    }

    fun setFav(ids: Collection<String>, fav: Boolean) {
        val set = ids.toSet()
        update { s -> s.copy(tracks = s.tracks.map { if (set.contains(it.id)) it.copy(fav = fav) else it }) }
    }

    /** Кілька пісень в одну добірку (так само, як addToList: зі старих власних добірок вони зникають). */
    fun addManyToList(listId: String, ids: Collection<String>) {
        val set = ids.toSet()
        update { s ->
            s.copy(lists = s.lists.map {
                if (it.id == listId) it.copy(trackIds = it.trackIds + ids.filter { id -> !it.trackIds.contains(id) })
                else it.copy(trackIds = it.trackIds.filter { id -> !set.contains(id) })
            })
        }
    }

    fun createList(name: String, kind: String = LK_CUSTOM): String {
        val id = newId()
        update { s -> s.copy(lists = s.lists + UserList(id, name.trim(), kind, emptyList())) }
        return id
    }

    fun renameList(listId: String, name: String) = update { s ->
        s.copy(lists = s.lists.map { if (it.id == listId) it.copy(name = name.trim()) else it })
    }

    /**
     * Видаляє добірку. withTracks=true — разом з піснями (файли теж). Інакше пісні лишаються: у «Вся музика»
     * (пісні з імпортованого плейлиста там з'являються після видалення добірки).
     */
    fun deleteList(listId: String, withTracks: Boolean) {
        val l = _state.value.lists.firstOrNull { it.id == listId } ?: return
        if (withTracks) {
            val folders = if (l.kind == LK_IMPORT || l.kind == LK_BOOK) foldersOf(l) else emptySet()
            // улюблені пісні, яких нема у «Вся музика», лишаються в «Улюбленому» червоними (без файлу)
            val ghosts = _state.value.tracks.filter { it.id in l.trackIds && it.fav && !it.inAll && it.kind == KIND_MUSIC }
            val ghostIds = ghosts.map { it.id }.toSet()
            deleteTracks(l.trackIds.filter { it !in ghostIds })
            ghosts.forEach { deleteFile(it) }
            update { s -> s.copy(tracks = s.tracks.map { if (it.id in ghostIds) it.copy(fileName = "") else it }) }
            folders.forEach { deleteFolder(it) }
        } else if (l.kind == LK_IMPORT) {
            update { s -> s.copy(tracks = s.tracks.map { if (l.trackIds.contains(it.id)) it.copy(inAll = true) else it }) }
        }
        update { s ->
            s.copy(lists = s.lists.filter { it.id != listId }, marks = s.marks.filter { it.listId != listId })
        }
    }

    /** Власні папки добірки відносно папки музики: «Назва» або «books/Назва». Спільні папки не чіпаємо. */
    private fun foldersOf(l: UserList): Set<String> = _state.value.tracks.filter { it.id in l.trackIds && it.fileName.isNotEmpty() }.mapNotNull { t ->
        val path = try {
            if (!isUri(t)) t.fileName
            else Settings.treeUri.takeIf { it.isNotEmpty() }?.let {
                val root = DocumentsContract.getTreeDocumentId(Uri.parse(it))
                val doc = DocumentsContract.getDocumentId(Uri.parse(t.fileName))
                if (doc.startsWith("$root/")) doc.removePrefix("$root/") else null
            }
        } catch (e: Exception) {
            null
        } ?: return@mapNotNull null
        val parts = path.split("/")
        when {
            parts.size < 2 || parts[0] in setOf("music", "podcasts", "..", "") -> null
            parts[0] == "books" -> if (parts.size > 2) "books/" + parts[1] else null
            else -> parts[0]
        }
    }.toSet()

    /** Видаляє папку, лише якщо в ній не лишилося жодного аудіофайлу (пісню могли перенести в іншу добірку). */
    private fun deleteFolder(path: String) {
        fun audio(name: String) = AUDIO_EXT.any { name.lowercase().endsWith(it) }
        try {
            if (Settings.treeUri.isEmpty()) {
                val f = File(dir, path)
                if (f.isDirectory && f.walkTopDown().none { it.isFile && audio(it.name) }) f.deleteRecursively()
            } else {
                var d = DocumentFile.fromTreeUri(appCtx, Uri.parse(Settings.treeUri)) ?: return
                for (part in path.split("/")) d = d.findFile(part) ?: return
                fun hasAudio(x: DocumentFile): Boolean = x.listFiles().any { if (it.isDirectory) hasAudio(it) else audio(it.name ?: "") }
                if (d.isDirectory && !hasAudio(d)) d.delete()
            }
        } catch (e: Exception) {
        }
    }

    /** Пісня може бути лише в одній власній добірці (окрім «Вся музика»): при додаванні в нову вона зникає зі старої. */
    fun addToList(listId: String, trackId: String) = update { s ->
        s.copy(lists = s.lists.map {
            if (it.id == listId) {
                if (it.trackIds.contains(trackId)) it else it.copy(trackIds = it.trackIds + trackId)
            } else {
                it.copy(trackIds = it.trackIds.filter { id -> id != trackId })
            }
        })
    }

    /** Задає повний порядок добірки (для імпорту плейлиста й книг: порядок = послідовність частин). */
    fun setListTracks(listId: String, ids: List<String>) = update { s ->
        s.copy(lists = s.lists.map {
            if (it.id == listId) it.copy(trackIds = ids) else it.copy(trackIds = it.trackIds.filter { x -> !ids.contains(x) })
        })
    }

    fun removeFromList(listId: String, trackId: String) = update { s ->
        s.copy(
            lists = s.lists.map {
                if (it.id == listId) it.copy(trackIds = it.trackIds.filter { id -> id != trackId }) else it
            },
            // пісня, яку прибрали з власної добірки, повертається у «Вся музика» (а не зникає)
            tracks = s.tracks.map { if (it.id == trackId && it.kind == KIND_MUSIC && !it.inAll) it.copy(inAll = true) else it },
        )
    }

    fun addTracks(list: List<Track>) {
        if (list.isEmpty()) return
        update { s -> s.copy(tracks = s.tracks + list) }
    }

    fun addMark(listId: String, trackId: String, positionMs: Long) = update { s ->
        s.copy(marks = s.marks + Mark(newId(), listId, trackId, positionMs, System.currentTimeMillis()))
    }

    fun removeMark(markId: String) = update { s -> s.copy(marks = s.marks.filter { it.id != markId }) }

    // ---------------------------------------------------------------- збереження

    @Synchronized
    private fun update(block: (LibState) -> LibState) {
        val next = block(_state.value)
        _state.value = next
        save(next)
    }

    private fun load(): LibState {
        return try {
            if (!jsonFile.exists()) return LibState()
            val root = JSONObject(jsonFile.readText())
            val tracks = ArrayList<Track>()
            val ta = root.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until ta.length()) {
                val o = ta.getJSONObject(i)
                val track = Track(
                    id = o.getString("id"),
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    fileName = o.getString("file"),
                    durationMs = o.optLong("dur"),
                    videoId = if (o.isNull("vid")) null else o.optString("vid"),
                    kind = o.optString("kind", KIND_MUSIC).let { k -> if (k == KIND_BOOK || k == KIND_PODCAST) k else KIND_MUSIC },
                    fav = o.optBoolean("fav"),
                    addedAt = o.optLong("added"),
                    inAll = o.optBoolean("all", true),
                )
                if (track.fileName.isEmpty() || fileExists(track.fileName)) tracks.add(track)
            }
            val lists = ArrayList<UserList>()
            val la = root.optJSONArray("lists") ?: JSONArray()
            for (i in 0 until la.length()) {
                val o = la.getJSONObject(i)
                val ids = ArrayList<String>()
                val ia = o.optJSONArray("tracks") ?: JSONArray()
                for (j in 0 until ia.length()) ids.add(ia.getString(j))
                lists.add(UserList(o.getString("id"), o.optString("name"), o.optString("kind", LK_CUSTOM), ids))
            }
            val marks = ArrayList<Mark>()
            val ma = root.optJSONArray("marks") ?: JSONArray()
            for (i in 0 until ma.length()) {
                val o = ma.getJSONObject(i)
                marks.add(Mark(o.getString("id"), o.getString("list"), o.getString("track"), o.optLong("pos"), o.optLong("at")))
            }
            LibState(tracks, lists, marks)
        } catch (e: Exception) {
            LibState()
        }
    }

    private fun save(s: LibState) {
        try {
            val root = JSONObject()
            val ta = JSONArray()
            for (t in s.tracks) {
                val o = JSONObject()
                o.put("id", t.id)
                o.put("title", t.title)
                o.put("artist", t.artist)
                o.put("file", t.fileName)
                o.put("dur", t.durationMs)
                o.put("vid", t.videoId ?: JSONObject.NULL)
                o.put("kind", t.kind)
                o.put("fav", t.fav)
                o.put("added", t.addedAt)
                o.put("all", t.inAll)
                ta.put(o)
            }
            root.put("tracks", ta)
            val la = JSONArray()
            for (l in s.lists) {
                val o = JSONObject()
                o.put("id", l.id)
                o.put("name", l.name)
                o.put("kind", l.kind)
                val ia = JSONArray()
                for (id in l.trackIds) ia.put(id)
                o.put("tracks", ia)
                la.put(o)
            }
            root.put("lists", la)
            val ma = JSONArray()
            for (m in s.marks) {
                val o = JSONObject()
                o.put("id", m.id)
                o.put("list", m.listId)
                o.put("track", m.trackId)
                o.put("pos", m.positionMs)
                o.put("at", m.createdAt)
                ma.put(o)
            }
            root.put("marks", ma)
            val tmp = File(jsonFile.parentFile, "library.json.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(jsonFile)) {
                jsonFile.writeText(root.toString())
                tmp.delete()
            }
            backup()
        } catch (e: Exception) {
        }
    }
}
