package com.musicbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.data.LIST_ALL
import com.musicbox.app.data.Library
import com.musicbox.app.play.PlayerHub
import kotlinx.coroutines.delay

/** Широка смуга перемотування: легко влучити пальцем. Торкнутись — перейти, потягнути — мотати. */
@Composable
fun SeekBar(fraction: Float, onDrag: (Float) -> Unit, onSeek: (Float) -> Unit, big: Boolean = false) {
    val line = if (big) 17.dp else 14.dp
    val knob = if (big) 27.dp else 22.dp
    var widthPx by remember { mutableStateOf(0) }
    var last by remember { mutableStateOf(0f) }
    val f = fraction.coerceIn(0f, 1f)
    val dragCb = rememberUpdatedState(onDrag)
    val seekCb = rememberUpdatedState(onSeek)
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (big) 34.dp else 32.dp)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    if (widthPx > 0) seekCb.value((o.x / widthPx).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        if (widthPx > 0) {
                            last = (o.x / widthPx).coerceIn(0f, 1f)
                            dragCb.value(last)
                        }
                    },
                    onDragEnd = { seekCb.value(last) },
                    onDragCancel = { seekCb.value(last) },
                ) { change, _ ->
                    change.consume()
                    if (widthPx > 0) {
                        last = (change.position.x / widthPx).coerceIn(0f, 1f)
                        dragCb.value(last)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(line)
                .clip(RoundedCornerShape(line / 2))
                .background(CCard2)
        )
        Box(
            Modifier
                .fillMaxWidth(f)
                .height(line)
                .clip(RoundedCornerShape(line / 2))
                .background(CAccent)
        )
        Box(
            Modifier
                .offset { IntOffset((f * widthPx).toInt() - (knob / 2).roundToPx(), 0) }
                .size(knob)
                .clip(CircleShape)
                .background(CText)
        )
    }
}

/**
 * Нижня панель плеєра — завжди на екрані: смуга перемотування й п'ять кнопок:
 * лупа (пошук), назад, грати/пауза, вперед, «Зараз грає» (відкриває добірку з піснею, що грає).
 */
@Composable
fun PlayerBar(onSearch: () -> Unit, onNowPlaying: () -> Unit, onSettings: () -> Unit, onLocalSearch: () -> Unit, onNewList: () -> Unit) {
    val ui by PlayerHub.ui.collectAsState()
    var pos by remember { mutableStateOf(0L) }
    var dur by remember { mutableStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(ui.trackId, ui.playing) {
        while (true) {
            if (drag == null) {
                pos = PlayerHub.position()
                dur = PlayerHub.duration()
            }
            if (!ui.playing) break   // на паузі нічого не оновлюємо
            delay(300)
        }
    }

    val shown = drag ?: if (dur > 0) pos.toFloat() / dur.toFloat() else 0f
    Column(
        Modifier
            .fillMaxWidth()
            .background(CCard)
            .padding(start = 22.dp, end = 22.dp, top = 8.dp)
    ) {
        SeekBar(
            big = true,
            fraction = if (ui.hasTrack) shown else 0f,
            onDrag = { drag = it },
            onSeek = { f ->
                PlayerHub.seekTo((f * dur).toLong())
                pos = (f * dur).toLong()
                drag = null
            },
        )
        Row(Modifier.fillMaxWidth().offset(y = (-5).dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtHms(if (ui.hasTrack) (shown * dur).toLong() else 0L), color = CMuted, fontSize = 12.sp)
            Text(fmtHms(if (ui.hasTrack) dur else 0L), color = CMuted, fontSize = 12.sp)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onSearch, modifier = Modifier.size(46.dp).offset(y = (-6).dp)) {
                Icon(Icons.Filled.TravelExplore, contentDescription = null, tint = CAccent, modifier = Modifier.size(30.dp))
            }
            IconButton(onClick = { PlayerHub.previous() }, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = null, tint = CText, modifier = Modifier.size(40.dp))
            }
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(CAccent)
                    .clickable {
                        if (ui.hasTrack) {
                            PlayerHub.togglePlay()
                        } else {
                            val all = Library.tracksOf(Library.state.value, LIST_ALL)
                            PlayerHub.playList(all, 0, false, LIST_ALL)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = COnAccent,
                    modifier = Modifier.size(40.dp),
                )
            }
            IconButton(onClick = { PlayerHub.next() }, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Filled.SkipNext, contentDescription = null, tint = CText, modifier = Modifier.size(40.dp))
            }
            IconButton(onClick = onNowPlaying, modifier = Modifier.size(46.dp).offset(y = (-6).dp)) {
                Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = if (ui.playing) CAccent else CText, modifier = Modifier.size(30.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = onSettings, modifier = Modifier.size(46.dp)) { Icon(Icons.Filled.Settings, contentDescription = null, tint = CText, modifier = Modifier.size(28.dp)) }
            // лише ширина: квадратні відступи робили ряд вищим за кнопки й лишали порожнечу знизу
            Spacer(Modifier.width(52.dp))
            Spacer(Modifier.width(64.dp))
            IconButton(onClick = onLocalSearch, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Search, contentDescription = null, tint = CText, modifier = Modifier.size(28.dp)) }
            IconButton(onClick = onNewList, modifier = Modifier.size(46.dp)) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null, tint = CText, modifier = Modifier.size(28.dp)) }
        }
    }
}
