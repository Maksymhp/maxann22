@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.musicbox.app.ui

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.basicMarquee
import androidx.compose.material.icons.filled.Delete
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.musicbox.app.play.PlayerHub
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.Library
import com.musicbox.app.data.Track
import com.musicbox.app.data.UserList

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun fmtHms(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun pluralTracks(n: Int): String {
    val m100 = n % 100
    val m10 = n % 10
    val slavic = m100 !in 11..14 && m10 in 1..4   // 1, 2–4 (кроме 11–14)
    return L(
        if (m100 in 11..14) "пісень" else when (m10) { 1 -> "пісня"; 2, 3, 4 -> "пісні"; else -> "пісень" },
        if (n == 1) "song" else "songs",
        if (!slavic) "песен" else if (m10 == 1) "песня" else "песни",
        if (n == 1) "canción" else "canciones",
        if (n == 1) "música" else "músicas",
    )
}

fun cancelText() = L("Скасувати", "Cancel", "Отмена", "Cancelar", "Cancelar")
fun closeText() = L("Закрити", "Close", "Закрыть", "Cerrar", "Fechar")
fun deleteText() = L("Видалити", "Delete", "Удалить", "Eliminar", "Excluir")
fun newListText() = L("Нова добірка", "New collection", "Новая подборка", "Nueva colección", "Nova coleção")
fun addToListText() = L("Додати в добірку", "Add to collection", "Добавить в подборку", "Añadir a una colección", "Adicionar à coleção")

/**
 * Рядок пісні. Для плавного гортання він максимально легкий: фон і рамка малюються одним проходом
 * (без обрізання, без зайвих шарів), а меню відкривається лише для вибраного рядка.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onFav: () -> Unit,
    menu: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    selecting: Boolean = false,
    checked: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val bg = if (checked) CAccent.copy(alpha = 0.28f) else if (isCurrent) CSong.copy(alpha = 0.22f) else CCard
    val frame = if (checked) CAccent else if (isCurrent) CSong else Color.Transparent
    val sub = remember(track.artist, track.durationMs) {
        listOf(track.artist, fmtTime(track.durationMs)).filter { it.isNotBlank() }.joinToString(" · ")
    }
    Row(
        modifier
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
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .height(56.dp)
            .padding(start = 14.dp, end = if (track.fileName.isEmpty()) 2.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (track.artist.isNotBlank()) track.artist + " — " + track.title else track.title,
            modifier = Modifier.weight(1f).then(if (track.kind == "book") Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.SemiBold,
            color = if (track.fileName.isEmpty()) CBad else if (isCurrent) CSong else CText,
        )
        if (track.fav && track.fileName.isNotEmpty()) Icon(Icons.Filled.Favorite, contentDescription = null, tint = CHeart, modifier = Modifier.padding(start = 10.dp).size(26.dp))
        if (track.fileName.isEmpty()) IconButton(onClick = onFav) {
            Icon(Icons.Filled.Delete, contentDescription = null, tint = CBad)
        }
    }
}

/** Плавне розкриття: вміст росте по висоті, тож усе під ним зсувається без ривків. */
val ExpandIn: EnterTransition = expandVertically(tween(280)) + fadeIn(tween(280))
val ExpandOut: ExitTransition = shrinkVertically(tween(280)) + fadeOut(tween(180))

/** Одна й та сама легка анімація появи/зникання для всього застосунку (як у пошуку): м'яке проявлення й ледь помітне масштабування. */
val AppEnter: EnterTransition = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.97f)
val AppExit: ExitTransition = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.98f)

/** Затухання вмісту до правого краю: текст «тьмяніє» й зникає. */
fun Modifier.fadeEnd(fade: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = fade.toPx()
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
            blendMode = BlendMode.DstIn,
        )
    }

/**
 * «Острівок»: яскраво-червона таблетка з назвою пісні, що грає. Завжди стоїть на одному місці (по центру між кнопками угорі).
 * Грає — яскраво-червона; пауза — за 5 с повільно тьмяніє до бордового; знову грає — за 2 с повертається.
 */
@Composable
fun NowIsland(modifier: Modifier = Modifier, maxWidth: Dp = islandWidth()) {
    val ui by PlayerHub.ui.collectAsState()
    // Зміна пісні: острівок швидко зникає, назва підміняється, поки він невидимий, і так само швидко з'являється вже готовим, на своєму місці (без стрибків і руху).
    var shown by remember { mutableStateOf(ui.title) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(ui.title) {
        if (ui.title != shown) {
            fade.animateTo(0f, tween(100))
            shown = ui.title
            fade.animateTo(1f, tween(100))
        }
    }
    val bg = CIslandBg
    // пауза: 60% яскравості; і згасання, і повернення — однаково, за 2 секунди
    val dim = androidx.compose.ui.graphics.lerp(CIsland, bg, 0.52f)
    val color by animateColorAsState(
        if (ui.playing) CIsland else dim,
        animationSpec = tween(2000, easing = LinearEasing),
        label = "island",
    )
    if (!ui.hasTrack) {
        return   // нічого не грає — острівка (і червоного кружечка) немає
    }
    Box(
        modifier
            .graphicsLayer { alpha = fade.value }
            .widthIn(max = maxWidth)
               // не ширший за максимум, а коротка назва — вужчий острівок (притиснутий праворуч)
            .height(32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.5.dp, color, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            shown,
            modifier = Modifier.padding(horizontal = 12.dp),
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Відступ острівка від правого краю екрана: він стоїть впритул до кнопки «нова добірка» (16 + 56 + 4 dp). */
val IslandEnd = 76.dp

@Composable
fun islandWidth(): Dp = (LocalConfiguration.current.screenWidthDp * 0.46f).coerceAtMost(210f).dp

@Composable
fun TextDialog(
    title: String,
    label: String,
    initial: String,
    okText: String,
    onDismiss: () -> Unit,
    onOk: (String) -> Unit,
    singleLine: Boolean = true,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CCard,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = singleLine,
            )
        },
        confirmButton = {
            TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }) { Text(okText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(cancelText()) } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, okText: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CCard,
        title = { Text(title) },
        text = { Text(text, color = CMuted) },
        confirmButton = { TextButton(onClick = onOk) { Text(okText, color = CBad) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(cancelText()) } },
    )
}

@Composable
fun PickListDialog(lists: List<UserList>, onPick: (String) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CCard,
        title = { Text(addToListText()) },
        text = {
            Column {
                for (l in lists) {
                    Text(
                        l.name,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(l.id) }
                            .padding(vertical = 12.dp),
                        color = CText,
                    )
                }
                Text(
                    "＋ " + newListText(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onNew)
                        .padding(vertical = 12.dp),
                    color = CAccent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(closeText()) } },
    )
}

/** Підтвердження видалення пісні з телефона. */
@Composable
fun DeleteTrackDialog(track: Track, onDismiss: () -> Unit, onOk: () -> Unit) {
    ConfirmDialog(
        title = L("Видалити з пристрою?", "Delete from device?", "Удалить с устройства?", "¿Eliminar del dispositivo?", "Excluir do dispositivo?"),
        text = L(
            "«" + track.title + "» зникне з усіх добірок, а файл буде видалено з телефона.",
            "“" + track.title + "” will disappear from all collections and the file will be deleted from the phone.",
            "«" + track.title + "» исчезнет из всех подборок, а файл будет удалён с телефона.",
            "«" + track.title + "» desaparecerá de todas las colecciones y el archivo se borrará del teléfono.",
            "«" + track.title + "» sairá de todas as coleções e o arquivo será apagado do telefone.",
        ),
        okText = deleteText(),
        onDismiss = onDismiss,
        onOk = onOk,
    )
}

/** Видалення добірки: разом з піснями / без пісень (лише для створеної вручну) / скасувати внизу. */
@Composable
fun DeleteListDialog(withoutOption: Boolean, isBook: Boolean = false, onDismiss: () -> Unit, onWith: () -> Unit, onWithout: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CCard,
        title = { Text(L("Видалити добірку?", "Delete collection?", "Удалить подборку?", "¿Eliminar la colección?", "Excluir a coleção?"), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        text = {
            Column {
                TextButton(onClick = onWith, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (isBook) L("Видалити з аудіо", "Delete with audio", "Удалить с аудио", "Eliminar con audio", "Excluir com áudio")
                        else L("Видалити з піснями", "Delete with songs", "Удалить с песнями", "Eliminar con canciones", "Excluir com músicas"),
                        color = CBad,
                    )
                }
                if (withoutOption) {
                    TextButton(onClick = onWithout, modifier = Modifier.fillMaxWidth()) {
                        Text(L("Видалити без пісень", "Delete without songs", "Удалить без песен", "Eliminar sin canciones", "Excluir sem músicas"))
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(cancelText()) }
            }
        },
        confirmButton = {},
    )
}
