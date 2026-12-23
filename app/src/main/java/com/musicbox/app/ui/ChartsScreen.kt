package com.musicbox.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.LIST_CHARTS
import com.musicbox.app.data.Library
import com.musicbox.app.net.ChartSong
import com.musicbox.app.net.Charts
import com.musicbox.app.net.DlStatus
import com.musicbox.app.net.DownloadService
import com.musicbox.app.net.Downloads
import com.musicbox.app.net.Engine
import com.musicbox.app.net.Entry
import com.musicbox.app.net.Searcher
import com.musicbox.app.play.PlayerHub

/** Звичайне завантаження пісні з «Чартів»: у «Вся музика» й угору списку останніх. */
private fun download(context: Context, song: ChartSong) {
    val url = Searcher.videoUrl(song.videoId)
    // підказка «Виконавець - Назва»: служба збереже пісню під тією самою назвою, що видно в списку
    val hintTitle = if (song.artist.isNotBlank()) song.artist + " - " + song.title else song.title
    Engine.hints[song.videoId] = Entry(song.videoId, hintTitle, song.channel, song.durationSec)
    // рядок на головній з'являється одразу, навіть якщо служба ще качає інше
    val key = Downloads.add(url, song.label, DlStatus.WAITING)
    DownloadService.enqueue(context.applicationContext, url, key = key)
}

/**
 * «Чарти»: популярне зараз або пошук YouTube. Пісні грають онлайн у нижньому плеєрі.
 * focus != 0 — відкрито кнопкою «Зараз грає»: список прокручується до пісні, що грає.
 */
@Composable
fun ChartsScreen(focus: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val charts by Charts.state.collectAsState()
    val unavailable by Charts.unavailable.collectAsState()
    val lib by Library.state.collectAsState()
    val dl by Downloads.items.collectAsState()
    val ui by PlayerHub.ui.collectAsState()
    var q by remember { mutableStateOf(Charts.state.value.query) }
    val listState = rememberLazyListState()

    // videoId -> id завантаженої пісні
    val downloaded = remember(lib) {
        lib.tracks.filter { it.videoId != null && it.fileName.isNotEmpty() }.associate { it.videoId to it.id }
    }
    val downloading = remember(dl) {
        dl.filter { it.status != DlStatus.DONE && it.status != DlStatus.FAILED }.map { it.url }.toHashSet()
    }

    fun isCurrent(s: ChartSong): Boolean =
        ui.trackId != null && (ui.trackId == PlayerHub.chartMediaId(s.videoId) || ui.trackId == downloaded[s.videoId])

    fun search(text: String) {
        focusManager.clearFocus()
        Charts.load(text)
    }

    LaunchedEffect(Unit) { Charts.open() }

    // новий запит — список з початку
    var shownGeneration by remember { mutableIntStateOf(Charts.state.value.generation) }
    LaunchedEffect(charts.generation) {
        if (charts.generation != shownGeneration) {
            shownGeneration = charts.generation
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(focus) {
        if (focus != 0L) {
            val idx = charts.songs.indexOfFirst { isCurrent(it) }
            if (idx >= 0) listState.scrollToItem(idx)
        }
    }
    // пісня переключилась — показуємо, яка грає (без анімації)
    LaunchedEffect(ui.trackId) {
        val idx = charts.songs.indexOfFirst { isCurrent(it) }
        if (idx >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
            listState.scrollToItem((idx - 1).coerceAtLeast(0))
        }
    }

    // доскролили майже до кінця — наступна порція
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 0 && last >= info.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, charts.songs.size, charts.loading) {
        if (nearEnd && !charts.loading && !charts.error && !charts.end) Charts.loadMore()
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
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
                    Library.chartsName(),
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

        // світліше за рядки пісень, щоб поле одразу було видно
        val fieldBg = lerp(CCard2, CText, 0.12f)
        TextField(
            value = q,
            onValueChange = { q = it },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            shape = RoundedCornerShape(18.dp),
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = CAccent) },
            trailingIcon = if (q.isEmpty()) null else {
                {
                    IconButton(onClick = {
                        q = ""
                        if (charts.query.isNotEmpty()) search("")
                    }) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = CMuted)
                    }
                }
            },
            placeholder = {
                Text(L("Пісня, виконавець, жанр", "Song, artist, genre", "Песня, исполнитель, жанр", "Canción, artista, género", "Música, artista, gênero"))
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search(q) }),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = fieldBg,
                unfocusedContainerColor = fieldBg,
                focusedTextColor = CText,
                unfocusedTextColor = CText,
                cursorColor = CAccent,
                focusedPlaceholderColor = CText.copy(alpha = 0.7f),
                unfocusedPlaceholderColor = CText.copy(alpha = 0.7f),
            ),
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        ) {
            itemsIndexed(charts.songs, key = { _, s -> s.videoId }, contentType = { _, _ -> 0 }) { index, s ->
                val current = isCurrent(s)
                ChartRow(
                    label = s.label,
                    isCurrent = current,
                    downloaded = s.videoId in downloaded,
                    downloading = Searcher.videoUrl(s.videoId) in downloading,
                    unavailable = s.videoId in unavailable && s.videoId !in downloaded,
                    onClick = {
                        focusManager.clearFocus()
                        if (current && PlayerHub.sourceList == LIST_CHARTS) PlayerHub.togglePlay()
                        else PlayerHub.playCharts(charts.songs, index, charts.generation)
                    },
                    onDownload = { download(context, s) },
                )
            }
            if (charts.loading) {
                item(contentType = 1) {
                    // перше завантаження — напис по центру екрана
                    Box(if (charts.songs.isEmpty()) Modifier.fillParentMaxSize() else Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ChartsNote(L("Завантаження…", "Loading…", "Загрузка…", "Cargando…", "Carregando…"))
                    }
                }
            } else if (charts.error) {
                item(contentType = 2) {
                    ChartsNote(
                        L("Не вдалося отримати список. Торкніться, щоб повторити", "Couldn't get the list. Tap to retry", "Не удалось получить список. Нажмите, чтобы повторить", "No se pudo cargar la lista. Toca para reintentar", "Não foi possível carregar a lista. Toque para tentar de novo"),
                        onClick = { Charts.loadMore() },
                    )
                }
            } else if (charts.songs.isEmpty() && charts.end) {
                item(contentType = 1) { ChartsNote(L("Нічого не знайдено", "Nothing found", "Ничего не найдено", "No se encontró nada", "Nada encontrado")) }
            }
        }
    }
}

/** Такий самий легкий рядок, як TrackRow, але лише «Виконавець — Назва» й кнопка завантаження. */
@Composable
private fun ChartRow(
    label: String,
    isCurrent: Boolean,
    downloaded: Boolean,
    downloading: Boolean,
    unavailable: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    val bg = if (isCurrent) CSong.copy(alpha = 0.22f) else CCard
    val frame = if (isCurrent) CSong else Color.Transparent
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .drawBehind {
                val r = CornerRadius(14.dp.toPx())
                drawRoundRect(bg, cornerRadius = r)
                if (frame != Color.Transparent) {
                    val w = 2.dp.toPx()
                    drawRoundRect(
                        frame,
                        topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w),
                        cornerRadius = r,
                        style = Stroke(w),
                    )
                }
            }
            .clickable(onClick = onClick)
            .height(56.dp)
            .padding(start = 14.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            color = if (unavailable) CBad else if (isCurrent) CSong else CText,
        )
        if (downloaded || downloading) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(
                    if (downloaded) Icons.Filled.DownloadDone else Icons.Filled.HourglassEmpty,
                    contentDescription = if (downloaded) L("Завантажено", "Downloaded", "Загружено", "Descargado", "Baixado")
                    else L("Завантажується", "Downloading", "Загружается", "Descargando", "Baixando"),
                    tint = CAccent,
                    modifier = Modifier.size(26.dp),
                )
            }
        } else {
            IconButton(onClick = onDownload) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = L("Завантажити", "Download", "Скачать", "Descargar", "Baixar"),
                    tint = CAccent,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

@Composable
private fun ChartsNote(text: String, onClick: (() -> Unit)? = null) {
    Text(
        text,
        color = CMuted,
        fontSize = 13.sp,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp, vertical = 12.dp),
    )
}
