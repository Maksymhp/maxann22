package com.musicbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.net.DownloadService
import com.musicbox.app.net.Searcher

/** З якої секунди слухати варіант, щоб не чекати вступ. */
private const val LISTEN_FROM_MS = 30_000L

/** Посилання на потік живе кілька годин: старіше за це отримуємо заново. */
private const val STREAM_TTL_MS = 30 * 60_000L

/** Три варіанти пісні: послухати з потоку або завантажити вибраний. */
@Composable
fun VersionCard(preview: Preview) {
    val state by Searcher.pick.collectAsState()
    val pick = state ?: return
    val context = LocalContext.current
    fun close() {
        if (pick.options.any { "s:" + it.id == preview.trackId }) preview.stop()
        Searcher.pick.value = null
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(16.dp)).background(CCard).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(L("Оберіть версію", "Choose a version", "Выберите версию", "Elige una versión", "Escolha uma versão"), modifier = Modifier.weight(1f), color = CMuted, fontSize = 13.sp)
            IconButton(onClick = { close() }) { Icon(Icons.Filled.Close, contentDescription = null, tint = CMuted) }
        }
        for (f in pick.options) {
            val id = "s:" + f.id
            val stream = pick.streams[f.id]
            val failed = stream != null && stream.url.isEmpty()
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.title, color = CText, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOf(f.channel, if (f.durationSec > 0) fmtHms(f.durationSec * 1000) else "").filter { it.isNotBlank() }.joinToString(" · "), color = CMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (failed) Text(L("Прослуховування недоступне", "Preview unavailable", "Прослушивание недоступно", "Escucha no disponible", "Prévia indisponível"), color = CBad, fontSize = 12.sp)
                }
                IconButton(
                    enabled = stream != null,
                    onClick = {
                        val s = stream ?: return@IconButton
                        if (failed) {   // повторний дотик — отримати посилання заново
                            Searcher.fetchStream(pick.token, f.id)
                            return@IconButton
                        }
                        if (System.currentTimeMillis() - s.at > STREAM_TTL_MS) {
                            preview.stop()
                            Searcher.fetchStream(pick.token, f.id)
                        } else {
                            val from = if (f.durationSec * 1000 > LISTEN_FROM_MS * 2) LISTEN_FROM_MS else 0L
                            preview.toggleStream(id, s.url, s.headers, from) {
                                Searcher.pick.value = Searcher.pick.value?.let { p -> p.copy(streams = p.streams + (f.id to Searcher.Stream("", emptyMap()))) }
                            }
                        }
                    },
                ) {
                    if (stream == null || (preview.trackId == id && preview.buffering)) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = CText, strokeWidth = 2.dp)
                    } else {
                        Icon(if (preview.trackId == id && preview.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = L("Слухати", "Listen", "Слушать", "Escuchar", "Ouvir"), tint = if (failed) CMuted else CText)
                    }
                }
                IconButton(onClick = {
                    close()
                    DownloadService.enqueue(context, Searcher.videoUrl(f.id))
                }) { Icon(Icons.Filled.Download, contentDescription = L("Завантажити", "Download", "Скачать", "Descargar", "Baixar"), tint = CText) }
            }
        }
    }
}
