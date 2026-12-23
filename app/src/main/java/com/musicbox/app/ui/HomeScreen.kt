package com.musicbox.app.ui

import androidx.compose.material3.AlertDialog
import com.musicbox.app.net.Batch
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Folder
import androidx.compose.ui.graphics.toArgb
import com.musicbox.app.data.KIND_PODCAST
import androidx.compose.material.icons.filled.Mic
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.LIST_ALL
import com.musicbox.app.data.LIST_BOOKS
import com.musicbox.app.data.LIST_CHARTS
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import com.musicbox.app.data.LIST_FAV
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.LibState
import com.musicbox.app.data.Library
import com.musicbox.app.data.Settings
import com.musicbox.app.data.Track
import com.musicbox.app.net.DlItem
import com.musicbox.app.net.DlStatus
import com.musicbox.app.net.Downloads
import com.musicbox.app.net.Engine
import com.musicbox.app.net.EngineStatus
import com.musicbox.app.play.PlayerHub

data class ListInfo(val id: String, val name: String, val count: Int, val kind: String)

fun homeLists(s: LibState, booksOn: Boolean, chartsOn: Boolean): List<ListInfo> {
    val out = ArrayList<ListInfo>()
    out.add(ListInfo(LIST_ALL, Library.allName(), Library.tracksOf(s, LIST_ALL).size, "all"))
    if (chartsOn) out.add(ListInfo(LIST_CHARTS, Library.chartsName(), 0, "charts"))
    out.add(ListInfo(LIST_FAV, Library.favName(), Library.tracksOf(s, LIST_FAV).size, "fav"))
    if (Settings.podcastsEnabled.value) out.add(ListInfo(com.musicbox.app.data.LIST_PODCASTS, Library.podcastsName(), Library.tracksOf(s, com.musicbox.app.data.LIST_PODCASTS).size, "podcasts"))
    if (booksOn) out.add(ListInfo(LIST_BOOKS, Library.booksName(), s.lists.count { it.kind == LK_BOOK }, "books"))
    for (l in s.lists) {
        if (l.kind != LK_BOOK) out.add(ListInfo(l.id, l.name, l.trackIds.size, if (l.kind == com.musicbox.app.data.LK_IMPORT) "import" else "custom"))
    }
    return out
}

@Composable
fun HomeScreen(onOpen: (String) -> Unit, onSettings: () -> Unit, onSearchLocal: () -> Unit) {
    val lib by Library.state.collectAsState()
    val dl by Downloads.items.collectAsState()
    val engine by Engine.status.collectAsState()
    val booksOn by Settings.booksEnabled.collectAsState()
    val chartsOn by Settings.chartsEnabled.collectAsState()
    val clearedAt by Settings.recentClearedAt.collectAsState()
    val ui by PlayerHub.ui.collectAsState()
    val context = LocalContext.current
    val preview = remember { Preview(context) }
    DisposableEffect(preview) {
        onDispose { preview.release() }
    }
    // основний плеєр заграв — маленький плеєр замовкає
    LaunchedEffect(ui.playing) {
        if (ui.playing) preview.pause()
    }

    var showNew by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var pickFor by remember { mutableStateOf<Track?>(null) }
    var newFor by remember { mutableStateOf<Track?>(null) }
    var delFor by remember { mutableStateOf<Track?>(null) }
    var renameFor by remember { mutableStateOf<Track?>(null) }

    remember { Batch.load(context) }
    val batch by Batch.items.collectAsState()
    var pickAll by remember { mutableStateOf<List<String>?>(null) }
    var newAll by remember { mutableStateOf<List<String>?>(null) }
    var delAll by remember { mutableStateOf<List<String>?>(null) }
    val byId = lib.tracks.associateBy { it.id }
    // Чи пісня вже скачана, дивимось прямо в бібліотеку, не чекаючи, поки Batch запише її id.
    val byVideo = lib.tracks.filter { it.videoId != null && it.fileName.isNotEmpty() }.associateBy { it.videoId }
    fun trackOf(x: Batch.Item): Track? =
        if (x.trackId.isNotEmpty()) byId[x.trackId]
        else if (x.failed) null
        else x.ids.firstNotNullOfOrNull { byVideo[it] }
    val batchTracks = batch.mapNotNull { trackOf(it) }.distinctBy { it.id }.sortedByDescending { it.addedAt }
    val batchRows = batch.filter { it.trackId.isEmpty() && trackOf(it) == null }
        .sortedWith(compareBy<Batch.Item> { it.dlKey != 0L }.thenByDescending { it.dlKey }.thenByDescending { it.id })
        .map { x ->
        dl.firstOrNull { it.key == x.dlKey && !x.failed }
            ?: DlItem(x.id, "batch:", x.name, 0, if (x.failed) DlStatus.FAILED else DlStatus.WAITING, at = x.id)
    }
    // дії для всіх — лише коли жодна пісня списку вже не качається (невдалі не чекаємо)
    val batchReady = batchTracks.isNotEmpty() && batch.none { !it.failed && trackOf(it) == null }
    // видалену, улюблену чи перенесену в добірку пісню прибираємо зі списку
    LaunchedEffect(lib, batch) {
        val moved = lib.lists.filter { it.kind == "custom" }.flatMap { it.trackIds }.toSet()
        batch.filter { it.trackId.isNotEmpty() && (byId[it.trackId]?.let { t -> t.fav || t.id in moved } ?: true) }
            .forEach { Batch.remove(it.id) }
    }

    // У блоці історії разом показуємо максимум три позиції: активні/помилкові завантаження
    // та останні успішно збережені треки.
    val pending = dl.filter { d -> !d.book && d.status != DlStatus.DONE && batch.none { it.dlKey == d.key } }
    val latest = remember(lib, clearedAt) { Library.recentTracks(lib, 40).filter { t -> t.addedAt > clearedAt && t.id !in Batch.hidden && batch.none { t.videoId in it.ids } }.take(3) }
    // три місця: спершу те, що ще качається, далі пісні й невдалі спроби — за часом
    val shownTimes = (pending.map { it.at to (if (it.status == DlStatus.FAILED) it.at else Long.MAX_VALUE) } +
        latest.map { it.addedAt to it.addedAt }).sortedByDescending { it.second }.take(3).map { it.first }.toSet()
    val visibleDl = pending.filter { it.at in shownTimes }.sortedByDescending { it.at }
    val recent = latest.filter { it.addedAt in shownTimes }

    // Дотик лише відкриває/ховає дії. Відтворення запускається виключно кнопкою Play.
    fun tapRecent(t: Track) {
        selected = if (selected == t.id) null else t.id
        if (preview.trackId != selected) preview.stop()
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 56.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        ) {
            if (engine == EngineStatus.STARTING) {
                item { StatusLine(L("Готую рушій…", "Preparing the engine…", "Готовлю движок…", "Preparando el motor…", "Preparando o motor…")) }
            }
            if (engine == EngineStatus.FAILED) {
                item {
                    StatusLine("Error", bad = true)
                }
            }
            item { VersionCard(preview) }
            if (batch.isNotEmpty()) {
                item {
                    val ids = batchTracks.map { it.id }
                    RecentSongs(
                        downloads = batchRows,
                        recent = batchTracks,
                        selected = selected,
                        preview = preview,
                        onTap = { index -> tapRecent(batchTracks[index]) },
                        onClear = { Batch.clear(); selected = null; preview.stop() },
                        onRename = { t -> renameFor = t },
                        onShare = { t -> ShareTrack.share(context, t) },
                        onPlaylist = { t -> pickFor = t },
                        onDelete = { t -> delFor = t },
                        // дії з'являються, коли всі пісні списку скачані
                        header = {
                            if (batchReady) {
                                IconButton(onClick = { pickAll = ids }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "Add all", tint = CText) }
                                IconButton(onClick = { ShareTrack.shareMany(context, batchTracks) }) { Icon(Icons.Filled.Share, "Share all", tint = CText) }
                                IconButton(onClick = { delAll = ids }) { Icon(Icons.Filled.Delete, "Delete all", tint = CBad) }
                            }
                        },
                    )
                }
            }
            if (visibleDl.isNotEmpty() || recent.isNotEmpty()) {
                item {
                    RecentSongs(
                        downloads = visibleDl,
                        recent = recent,
                        selected = selected,
                        preview = preview,
                        onTap = { index -> tapRecent(recent[index]) },
                        onClear = {
                            Settings.clearRecent()
                            Downloads.clearFinished()
                            selected = null
                            preview.stop()
                        },
                        onRename = { t -> renameFor = t },
                        onShare = { t -> ShareTrack.share(context, t) },
                        onPlaylist = { t -> pickFor = t },
                        onDelete = { t -> delFor = t },
                    )
                }
            }
            items(homeLists(lib, booksOn, chartsOn), key = { it.id }) { info ->
                ListCard(info) { onOpen(info.id) }
            }
        }
    }

    pickAll?.let { ids ->
        PickListDialog(
            lists = lib.lists.filter { it.kind == "custom" },
            onPick = { list -> ids.forEach { Library.addToList(list, it) }; pickAll = null },
            onNew = { newAll = ids; pickAll = null },
            onDismiss = { pickAll = null },
        )
    }
    newAll?.let { ids ->
        TextDialog(
            title = newListText(),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = "",
            okText = L("Створити", "Create", "Создать", "Crear", "Criar"),
            onDismiss = { newAll = null },
            onOk = { n -> val list = Library.createList(n); ids.forEach { Library.addToList(list, it) }; newAll = null },
        )
    }
    delAll?.let { ids ->
        AlertDialog(
            onDismissRequest = { delAll = null },
            containerColor = CCard,
            title = { Text(L("Видалити всі пісні списку?", "Delete all listed songs?", "Удалить все песни списка?", "¿Eliminar todas las canciones?", "Excluir todas as músicas?"), color = CText) },
            confirmButton = { TextButton(onClick = { preview.stop(); Library.deleteTracks(ids); delAll = null }) { Text(L("Видалити", "Delete", "Удалить", "Eliminar", "Excluir"), color = CBad) } },
            dismissButton = { TextButton(onClick = { delAll = null }) { Text(L("Скасувати", "Cancel", "Отмена", "Cancelar", "Cancelar"), color = CText) } },
        )
    }

    if (showNew) {
        TextDialog(
            title = newListText(),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = "",
            okText = L("Створити", "Create", "Создать", "Crear", "Criar"),
            onDismiss = { showNew = false },
            onOk = { name ->
                Library.createList(name)
                showNew = false
            },
        )
    }
    val pick = pickFor
    if (pick != null) {
        PickListDialog(
            lists = lib.lists.filter { it.kind == "custom" },
            onPick = { id ->
                Library.addToList(id, pick.id)
                pickFor = null
            },
            onNew = {
                newFor = pick
                pickFor = null
            },
            onDismiss = { pickFor = null },
        )
    }
    val nf = newFor
    if (nf != null) {
        TextDialog(
            title = newListText(),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = "",
            okText = L("Створити", "Create", "Создать", "Crear", "Criar"),
            onDismiss = { newFor = null },
            onOk = { n ->
                val id = Library.createList(n)
                Library.addToList(id, nf.id)
                newFor = null
            },
        )
    }
    renameFor?.let { r ->
        TextDialog(
            title = L("Перейменувати", "Rename", "Переименовать", "Renombrar", "Renomear"),
            label = "",
            initial = Library.fullName(r),
            okText = "OK",
            singleLine = false,
            onDismiss = { renameFor = null },
            onOk = { name ->
                if (preview.trackId == r.id) preview.stop()
                Library.renameTrack(r.id, name)
                renameFor = null
            },
        )
    }
    val del = delFor
    if (del != null) {
        DeleteTrackDialog(
            track = del,
            onDismiss = { delFor = null },
            onOk = {
                if (preview.trackId == del.id) preview.stop()
                Library.deleteTrack(del.id)
                delFor = null
                selected = null
            },
        )
    }
}

/** Три останні додані пісні: найновіша — кольором застосунку, решта — білим. Дотик грає пісню й показує кнопки дій; угорі — «Очистити». */
@Composable
private fun RecentSongs(
    downloads: List<DlItem>,
    recent: List<Track>,
    selected: String?,
    preview: Preview,
    onTap: (Int) -> Unit,
    onClear: () -> Unit,
    onRename: (Track) -> Unit,
    onShare: (Track) -> Unit,
    onPlaylist: (Track) -> Unit,
    onDelete: (Track) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(CCard)
            .padding(vertical = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (header != null) {
                header()
                Spacer(Modifier.weight(1f))
            }
            Text(
                L("Очистити", "Clear", "Очистить", "Limpiar", "Limpar"),
                color = CMuted,
                fontSize = 11.sp,
                modifier = Modifier.clickable(onClick = onClear).padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        // список із фото: черга вже впорядкована й уся стоїть над готовими піснями
        if (header != null) DownloadRows(downloads)
        var waiting = if (header != null) emptyList() else downloads.sortedByDescending { it.at }
        for ((index, t) in recent.sortedByDescending { it.addedAt }.withIndex()) {
            val newer = waiting.filter { it.at > t.addedAt }
            if (newer.isNotEmpty()) DownloadRows(newer)
            waiting = waiting - newer.toSet()
            // Колір не залежить від нижнього плеєра: звичайна пісня — колір теми, відкрита (вибрана) — яскравий колір.
            Text(
                if (t.artist.isNotBlank()) t.artist + " — " + t.title else t.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onTap(index) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = if (t.id == selected) CAccent else CText,
                fontWeight = if (index == 0 || t.id == selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AnimatedVisibility(visible = selected == t.id, enter = ExpandIn, exit = ExpandOut) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { onRename(t) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.DriveFileRenameOutline,
                                contentDescription = L("Перейменувати", "Rename", "Переименовать", "Renombrar", "Renomear"),
                                tint = CText,
                            )
                        }
                        IconButton(onClick = { onPlaylist(t) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add to collection", tint = CText)
                        }
                        // Окремий локальний програвач останніх завантажень (по центру), не керує нижнім плеєром.
                        IconButton(
                            onClick = { preview.toggle(t) },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(CCard2),
                        ) {
                            Icon(
                                if (preview.trackId == t.id && preview.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (preview.trackId == t.id && preview.playing) "Pause" else "Play",
                                tint = CAccent,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                        IconButton(onClick = { onShare(t) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Share, contentDescription = "Share", tint = CText)
                        }
                        IconButton(onClick = { onDelete(t) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = CBad)
                        }
                    }
                    if (preview.trackId == t.id) PreviewSeek(preview, t.durationMs)
                }
            }
        }
        if (waiting.isNotEmpty()) DownloadRows(waiting)
    }
}

/** Смуга перемотування маленького плеєра: час оновлюється лише тут, тож решта екрана не перемальовується. */
@Composable
private fun PreviewSeek(preview: Preview, fallbackMs: Long) {
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(fallbackMs) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(preview.playing) {
        while (true) {
            if (drag == null) {
                pos = preview.position()
                dur = preview.duration().takeIf { it > 0 } ?: fallbackMs
            }
            if (!preview.playing) break
            delay(250)
        }
    }
    val shown = drag ?: if (dur > 0) pos.toFloat() / dur.toFloat() else 0f
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        SeekBar(
            fraction = shown,
            onDrag = { drag = it },
            onSeek = { f ->
                val target = (f * dur).toLong()
                preview.seekTo(target)
                pos = target
                drag = null
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtHms((shown * dur).toLong()), color = CMuted, fontSize = 11.sp)
            Text(fmtHms(dur), color = CMuted, fontSize = 11.sp)
        }
    }
}

/** Назва подкасту: синя, а якщо сама тема синя — оранжева. */
private fun podcastColor(): androidx.compose.ui.graphics.Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(CAccent.toArgb(), hsv)
    val blueTheme = hsv[0] in 200f..250f && hsv[1] > 0.3f
    return androidx.compose.ui.graphics.Color(if (blueTheme) 0xFFF28C18 else 0xFF2F80ED)
}

@Composable
private fun StatusLine(text: String, bad: Boolean = false) {
    Text(
        text,
        modifier = Modifier.padding(vertical = 4.dp),
        color = if (bad) CBad else CMuted,
        fontSize = 13.sp,
    )
}

@Composable
private fun ListCard(info: ListInfo, onClick: () -> Unit) {
    val icon = when (info.kind) {
        "all" -> Icons.Filled.MusicNote
        "fav" -> Icons.Filled.Favorite
        "books" -> Icons.Filled.MenuBook
        "charts" -> Icons.AutoMirrored.Filled.TrendingUp
        "podcasts" -> Icons.Filled.Mic
        "import" -> Icons.Filled.Folder
        else -> Icons.AutoMirrored.Filled.QueueMusic
    }
    val unit = if (info.kind == "books") L("книг", "books", "книг", "libros", "livros") else pluralTracks(info.count)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(CCard)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val standard = info.kind == "all" || info.kind == "fav" || info.kind == "books" || info.kind == "podcasts" || info.kind == "charts"
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (standard) CAccent.copy(alpha = 0.5f) else CCard2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (standard) androidx.compose.ui.graphics.lerp(CAccent, androidx.compose.ui.graphics.Color.White, 0.55f) else CAccent,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(info.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (info.kind != "charts") Text(info.count.toString() + " " + unit, color = CMuted, fontSize = 13.sp)
        }
    }
}

/** Смуга завантаження без «крапки» в кінці (власна, а не стандартна). */
@Composable
private fun ProgressLine(percent: Int, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = CAccent) {
    Box(
        modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(CCard2),
    ) {
        Box(
            Modifier
                .fillMaxWidth(percent.coerceIn(0, 100) / 100f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color),
        )
    }
}

/** Завантаження й пошук — угорі спільного списку з останніми піснями. */
@Composable
fun DownloadRows(items: List<DlItem>) {
    val clipboard = LocalClipboardManager.current
    if (items.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (d in items) {
            Row(verticalAlignment = Alignment.CenterVertically) {
            if (d.status == DlStatus.WAITING || d.status == DlStatus.FETCHING || d.status == DlStatus.DOWNLOADING) {
                Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = CText, modifier = Modifier.padding(end = 8.dp).size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                val failed = d.status == DlStatus.FAILED
                // помилка — назва червоним (без напису); дотик копіює справжню причину
                Text(
                    d.title.ifEmpty { if (failed) L("Не знайдено", "Not found", "Не найдено", "No encontrado", "Não encontrado") else "" },
                    color = if (failed) CBad else CText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (failed) Modifier.clickable {
                        if (d.detail.isNotEmpty()) clipboard.setText(AnnotatedString(d.detail))
                    } else Modifier,
                )
                when (d.status) {
                    DlStatus.FAILED -> {
                    }
                    DlStatus.DONE -> {
                        if (d.message.isNotEmpty()) Text(d.message, color = CMuted, fontSize = 13.sp)
                    }
                    DlStatus.DOWNLOADING -> {
                        ProgressLine(d.percent, Modifier.padding(top = 6.dp), if (d.podcast) podcastColor() else CAccent)
                    }
                    else -> {
                    }
                }
            }
            // скасувати завантаження (поки воно в черзі чи триває)
            if (((d.book || d.url == "batch:") && d.status == DlStatus.FAILED) || d.status == DlStatus.WAITING || d.status == DlStatus.FETCHING || d.status == DlStatus.DOWNLOADING) {
                IconButton(onClick = { if (d.url == "batch:") Batch.remove(d.key) else if (d.status == DlStatus.FAILED) Downloads.dismiss(d.key) else Downloads.cancel(d.key) }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = L("Скасувати завантаження", "Cancel download", "Отменить загрузку", "Cancelar descarga", "Cancelar download"),
                        tint = CText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            }
        }
    }
}
