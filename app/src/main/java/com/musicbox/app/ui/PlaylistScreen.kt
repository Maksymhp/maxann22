package com.musicbox.app.ui

import com.musicbox.app.net.DlStatus
import com.musicbox.app.net.Downloads
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.RemoveCircleOutline
import com.musicbox.app.data.LIST_PODCASTS
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.width
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.LIST_FAV
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.LK_CUSTOM
import com.musicbox.app.data.Library
import com.musicbox.app.data.Mark
import com.musicbox.app.data.Track
import com.musicbox.app.play.PlayerHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Добірка. Угорі справа: «Az» (сортування за алфавітом / за останніми доданими) — а в книгах закладки.
 * focus != 0 — відкрито кнопкою «Зараз грає»: список прокручується до пісні, що грає.
 */
@Composable
fun PlaylistScreen(listId: String, focus: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val lib by Library.state.collectAsState()
    val ui by PlayerHub.ui.collectAsState()
    val base = remember(lib, listId) { Library.tracksOf(lib, listId) }
    val custom = Library.isCustom(listId)
    val kind = Library.listKind(lib, listId)
    val isBook = kind == LK_BOOK
    val exists = !custom || lib.lists.any { it.id == listId }
    val name = Library.listName(lib, listId)

    var az by rememberSaveable(listId) { mutableStateOf(false) }
    val tracks = remember(base, az, isBook) { if (az && !isBook) base.sortedBy { it.title.lowercase() } else base }
    val playable = tracks.filter { it.fileName.isNotEmpty() }
    val marks = remember(lib, tracks, listId) {
        lib.marks.filter { it.listId == listId }.sortedWith(
            compareBy<Mark>({ m -> tracks.indexOfFirst { it.id == m.trackId } }, { it.positionMs })
        )
    }

    val spoken = isBook || listId == LIST_PODCASTS
    var renameTrack by remember { mutableStateOf<Track?>(null) }
    var menuTrack by remember { mutableStateOf<String?>(null) }
    var listMenu by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf<Track?>(null) }
    var newListFor by remember { mutableStateOf<Track?>(null) }
    var deleteTrack by remember { mutableStateOf<Track?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var deletingList by remember { mutableStateOf(false) }
    var showMarks by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val dl by Downloads.items.collectAsState()

    // вибір кількох пісень: довге утримання одразу вибирає пісню, далі дотики вибирають/знімають
    val scope = rememberCoroutineScope()
    var selecting by remember(listId) { mutableStateOf(false) }
    var picked by remember(listId) { mutableStateOf<Set<String>>(emptySet()) }
    var multi by remember(listId) { mutableStateOf(false) }   // затиснуто другу пісню — дотики вибирають
    val haptic = LocalHapticFeedback.current
    var addMany by remember { mutableStateOf(false) }
    var newListMany by remember { mutableStateOf(false) }
    var deleteMany by remember { mutableStateOf(false) }
    val pickedTracks = tracks.filter { picked.contains(it.id) }
    fun exitSelect() {
        selecting = false
        picked = emptySet()
        multi = false
    }
    BackHandler(enabled = selecting) { exitSelect() }

    // добірку видалили — повертаємось назад
    LaunchedEffect(exists) {
        if (!exists) onBack()
    }
    // відкрито кнопкою «Зараз грає» — показуємо пісню, що грає
    LaunchedEffect(focus) {
        if (focus != 0L) {
            val idx = tracks.indexOfFirst { it.id == ui.trackId }
            if (idx >= 0) listState.scrollToItem(idx)
        }
    }

    // пісня переключилась, а ми в тій самій добірці — показуємо, яка грає (без анімації)
    LaunchedEffect(ui.trackId) {
        val idx = tracks.indexOfFirst { it.id == ui.trackId }
        if (idx >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
            listState.scrollToItem((idx - 1).coerceAtLeast(0))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        AnimatedContent(
            targetState = selecting,
            transitionSpec = { AppEnter togetherWith AppExit },
            label = "selbar",
        ) { sel ->
        Column {
        if (sel) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .height(56.dp)
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { exitSelect() }) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = CText)
                }
                Text(
                    picked.size.toString(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = CText,
                )
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(islandWidth()))
            }
        } else {
        // Шапка: «назад» + назва (тьмяніє біля острівка) + острівок. Острівок притиснутий праворуч до кнопки «нова добірка» — як на головному екрані.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(56.dp)
                .padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = CText)
            }
            Box(
                Modifier
                    .weight(1f)
                    .fadeEnd(28.dp)
            ) {
                Text(
                    name,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = CText,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
            Spacer(Modifier.width(islandWidth()))
        }

        // «Смужка кнопок» — один рядок під назвою добірки: тут стоять усі малі кнопки дій.
        // Нові кнопки додаються в кінець цього рядка (праворуч від крапок).
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isBook) {
                if (marks.isNotEmpty()) {
                    IconButton(onClick = { showMarks = true }) {
                        Icon(Icons.Filled.Bookmarks, contentDescription = null, tint = CText)
                    }
                }
                IconButton(onClick = {
                    val cur = ui.trackId
                    if (cur != null && tracks.any { it.id == cur }) {
                        Library.addMark(listId, cur, PlayerHub.position())
                        Toast.makeText(
                            context,
                            L("Закладку додано", "Bookmark added", "Закладка добавлена", "Marcador añadido", "Marcador adicionado"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            L("Спершу увімкніть цю книгу", "Play this book first", "Сначала включите эту книгу", "Primero reproduce este libro", "Primeiro reproduza este livro"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = null, tint = CText)
                }
            } else {
                // «Перемішати»: мала кнопка; ввімкнена — залита кольором застосунку, вимкнена — з обводкою
                Box(
                    Modifier
                        .size(36.dp)
                        .clickable(enabled = tracks.isNotEmpty() || ui.shuffle) {
                            if (ui.shuffle) {
                                PlayerHub.setShuffle(false)
                            } else {
                                val cur = tracks.indexOfFirst { it.id == ui.trackId }
                                if (ui.hasTrack && cur >= 0 && PlayerHub.sourceList == listId) {
                                    PlayerHub.setShuffle(true)   // пісня грає далі, перемішується лише решта
                                } else if (ui.hasTrack && cur >= 0) {
                                    PlayerHub.playList(playable, playable.indexOfFirst { it.id == ui.trackId }, true, listId, PlayerHub.position())
                                } else {
                                    PlayerHub.playShuffled(playable, listId)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null, tint = if (ui.shuffle) CSel else CText)
                }
                Spacer(Modifier.weight(1f))   // далі — Az і крапки справа
                // «Az»: біла кнопка, ввімкнена — кольору застосунку
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { az = !az },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Aa", color = if (az) CSel else CText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            }
            if (custom) {
                Box {
                    IconButton(onClick = { listMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = null, tint = CText)
                    }
                    DropdownMenu(expanded = listMenu, onDismissRequest = { listMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(L("Перейменувати", "Rename", "Переименовать", "Renombrar", "Renomear")) },
                            onClick = {
                                listMenu = false
                                renaming = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(L("Видалити добірку", "Delete collection", "Удалить подборку", "Eliminar colección", "Excluir coleção")) },
                            onClick = {
                                listMenu = false
                                deletingList = true
                            },
                        )
                    }
                }
            }
        }

        }
        }
        }

        if (isBook) DownloadRows(dl.filter { it.book && it.status != DlStatus.DONE && it.title.startsWith(name) })

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        ) {
            itemsIndexed(tracks, key = { _, t -> t.id }, contentType = { _, _ -> 0 }) { index, t ->
                TrackRow(
                    track = t,
                    isCurrent = ui.trackId == t.id,
                    isPlaying = ui.playing,
                    selecting = selecting,
                    checked = picked.contains(t.id),
                    onLongClick = if (t.fileName.isNotEmpty()) ({
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!selecting) {
                            selecting = true
                            picked = setOf(t.id)
                        } else if (t.id !in picked) {
                            picked = picked + t.id
                            multi = true
                        }
                    }) else null,
                    onClick = {
                        if (selecting && !multi) {
                            exitSelect()
                        } else if (t.fileName.isEmpty()) {
                        } else if (selecting) {
                            picked = if (picked.contains(t.id)) picked - t.id else picked + t.id
                            if (picked.isEmpty()) exitSelect()
                        } else if (ui.trackId == t.id) {
                            PlayerHub.togglePlay()
                        } else {
                            PlayerHub.playList(playable, playable.indexOf(t), ui.shuffle && !isBook, listId)
                        }
                    },
                    onFav = { if (t.fileName.isEmpty()) Library.deleteTrack(t.id) else Library.toggleFav(t.id) },
                    menu = {
                        Box {
                            IconButton(onClick = { menuTrack = t.id }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = null, tint = CMuted)
                            }
                            // меню створюється лише для вибраного рядка — решта рядків легші, гортання плавніше
                            if (menuTrack == t.id) DropdownMenu(expanded = true, onDismissRequest = { menuTrack = null }) {
                                DropdownMenuItem(text = { Text(addToListText()) }, onClick = {
                                    menuTrack = null
                                    addTo = t
                                })
                                // «Видалити з добірки»: лише у вручну створених добірках і в «Улюбленому».
                                // У добірці з імпорту (YouTube) пісня живе лише там — тож лишається тільки «Видалити з пристрою».
                                if (kind == LK_CUSTOM || listId == LIST_FAV) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(L("Видалити з добірки", "Remove from collection", "Удалить из подборки", "Quitar de la colección", "Remover da coleção"))
                                        },
                                        onClick = {
                                            menuTrack = null
                                            if (custom) Library.removeFromList(listId, t.id) else Library.toggleFav(t.id)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(L("Поділитись", "Share", "Поделиться", "Compartir", "Compartilhar")) },
                                    onClick = {
                                        menuTrack = null
                                        ShareTrack.share(context, t)
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            L("Видалити з пристрою", "Delete from device", "Удалить с устройства", "Eliminar del dispositivo", "Excluir do dispositivo"),
                                            color = CBad,
                                        )
                                    },
                                    onClick = {
                                        menuTrack = null
                                        deleteTrack = t
                                    },
                                )
                            }
                        }
                    },
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        if (selecting) Row(Modifier.fillMaxWidth().background(CCard), horizontalArrangement = Arrangement.SpaceEvenly) {
            val any = picked.isNotEmpty()
            if (!spoken) {
                IconButton(enabled = any, onClick = { addMany = true }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = addToListText(), tint = CText) }
                val allFav = any && pickedTracks.all { it.fav }
                IconButton(enabled = any, onClick = {
                    if (listId == LIST_FAV) {
                        Library.setFav(picked, false)
                        exitSelect()
                    } else Library.setFav(picked, !allFav)
                }) {
                    Icon(if (allFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = null, tint = if (allFav) CHeart else CText)
                }
            }
            if (picked.size == 1) IconButton(onClick = { renameTrack = pickedTracks.firstOrNull() }) { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null, tint = CText) }
            if (!spoken && kind == LK_CUSTOM) IconButton(enabled = any, onClick = {
                picked.forEach { Library.removeFromList(listId, it) }
                exitSelect()
            }) { Icon(Icons.Filled.RemoveCircleOutline, contentDescription = null, tint = CText) }
            IconButton(enabled = any, onClick = { ShareTrack.shareMany(context, pickedTracks) }) { Icon(Icons.Filled.Share, contentDescription = null, tint = CText) }
            IconButton(enabled = any, onClick = { deleteMany = true }) { Icon(Icons.Filled.Delete, contentDescription = deleteText(), tint = CBad) }
        }
        renameTrack?.let { r ->
            TextDialog(
                title = L("Перейменувати", "Rename", "Переименовать", "Renombrar", "Renomear"),
                label = "", initial = Library.fullName(r), okText = "OK", singleLine = false,
                onDismiss = { renameTrack = null },
                onOk = { Library.renameTrack(r.id, it); renameTrack = null; exitSelect() },
            )
        }
    }

    if (addMany) {
        PickListDialog(
            lists = lib.lists.filter { it.kind == "custom" },
            onPick = { id ->
                Library.addManyToList(id, picked)
                addMany = false
                exitSelect()
            },
            onNew = {
                addMany = false
                newListMany = true
            },
            onDismiss = { addMany = false },
        )
    }
    if (newListMany) {
        TextDialog(
            title = newListText(),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = "",
            okText = L("Створити", "Create", "Создать", "Crear", "Criar"),
            onDismiss = { newListMany = false },
            onOk = { n ->
                val id = Library.createList(n)
                Library.addManyToList(id, picked)
                newListMany = false
                exitSelect()
            },
        )
    }
    if (deleteMany) {
        ConfirmDialog(
            title = L("Видалити з пристрою?", "Delete from device?", "Удалить с устройства?", "¿Eliminar del dispositivo?", "Excluir do dispositivo?"),
            text = L(
                "Вибрані пісні (" + picked.size + ") зникнуть з усіх добірок, а файли буде видалено з телефона.",
                "The selected songs (" + picked.size + ") will disappear from all collections and the files will be deleted from the phone.",
                "Выбранные песни (" + picked.size + ") исчезнут из всех подборок, а файлы будут удалены с телефона.",
                "Las canciones seleccionadas (" + picked.size + ") desaparecerán de todas las colecciones y los archivos se borrarán del teléfono.",
                "As músicas selecionadas (" + picked.size + ") sairão de todas as coleções e os arquivos serão apagados do telefone.",
            ),
            okText = deleteText(),
            onDismiss = { deleteMany = false },
            onOk = {
                val ids = picked.toList()
                deleteMany = false
                exitSelect()
                scope.launch(Dispatchers.IO) { Library.deleteTracks(ids) }
            },
        )
    }

    val addTrack = addTo
    if (addTrack != null) {
        PickListDialog(
            lists = lib.lists.filter { it.kind == "custom" },
            onPick = { id ->
                Library.addToList(id, addTrack.id)
                addTo = null
            },
            onNew = {
                newListFor = addTrack
                addTo = null
            },
            onDismiss = { addTo = null },
        )
    }
    val newFor = newListFor
    if (newFor != null) {
        TextDialog(
            title = newListText(),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = "",
            okText = L("Створити", "Create", "Создать", "Crear", "Criar"),
            onDismiss = { newListFor = null },
            onOk = { n ->
                val id = Library.createList(n)
                Library.addToList(id, newFor.id)
                newListFor = null
            },
        )
    }
    val delTrack = deleteTrack
    if (delTrack != null) {
        DeleteTrackDialog(
            track = delTrack,
            onDismiss = { deleteTrack = null },
            onOk = {
                Library.deleteTrack(delTrack.id)
                deleteTrack = null
            },
        )
    }
    if (renaming) {
        TextDialog(
            title = L("Перейменувати", "Rename", "Переименовать", "Renombrar", "Renomear"),
            label = L("Назва", "Name", "Название", "Nombre", "Nome"),
            initial = name,
            okText = L("Зберегти", "Save", "Сохранить", "Guardar", "Salvar"),
            onDismiss = { renaming = false },
            onOk = { n ->
                Library.renameList(listId, n)
                renaming = false
            },
        )
    }
    if (deletingList) {
        DeleteListDialog(
            // «без пісень» — лише для добірки, створеної в програмі, всі пісні якої є у «Вся музика»
            withoutOption = kind == LK_CUSTOM && base.all { it.inAll && it.kind == com.musicbox.app.data.KIND_MUSIC },
            isBook = isBook,
            onDismiss = { deletingList = false },
            onWith = {
                deletingList = false
                Library.deleteList(listId, true)
            },
            onWithout = {
                deletingList = false
                Library.deleteList(listId, false)
            },
        )
    }
    if (showMarks) {
        AlertDialog(
            onDismissRequest = { showMarks = false },
            containerColor = CCard,
            title = { Text(L("Закладки", "Bookmarks", "Закладки", "Marcadores", "Marcadores")) },
            text = {
                Column {
                    for (m in marks) {
                        val idx = tracks.indexOfFirst { it.id == m.trackId }
                        if (idx < 0) continue
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    PlayerHub.playList(tracks, idx, false, listId, m.positionMs)
                                    showMarks = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (idx + 1).toString() + ". " + tracks[idx].title,
                                    color = CText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(fmtHms(m.positionMs), color = CAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(onClick = { Library.removeMark(m.id) }) {
                                Icon(Icons.Filled.Close, contentDescription = null, tint = CMuted)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMarks = false }) { Text(closeText()) } },
        )
    }
}
