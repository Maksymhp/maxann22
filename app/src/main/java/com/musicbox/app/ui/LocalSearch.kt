package com.musicbox.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.KIND_MUSIC
import com.musicbox.app.data.LIST_ALL
import com.musicbox.app.data.Library
import com.musicbox.app.play.PlayerHub

private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

private fun norm(s: String): String = s.lowercase().replace(NON_WORD, " ").trim()

/**
 * Локальний пошук по піснях на телефоні (без інтернету): усе позаду майже чорне, угорі поле вводу,
 * а під ним одразу, щойно вводиш літери, з'являються пісні, що підходять (за назвою чи виконавцем).
 */
@Composable
fun LocalSearch(onClose: () -> Unit) {
    val lib by Library.state.collectAsState()
    val ui by PlayerHub.ui.collectAsState()
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    // для швидкого пошуку один раз готуємо «назва + виконавець» у нормалізованому вигляді
    val index = remember(lib) {
        lib.tracks.filter { it.kind == KIND_MUSIC && it.fileName.isNotEmpty() }.map { it to norm(it.artist + " " + it.title) }
    }
    val results = remember(index, q) {
        val words = norm(q).split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) emptyList() else index.filter { (_, h) -> words.all { h.contains(it) } }.map { it.first }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(CBg)   // суцільний тьмяний фон кольору теми, без прозорості
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
            .statusBarsPadding()
            .imePadding(),
    ) {
        TextField(
            value = q,
            onValueChange = { q = it },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
                .focusRequester(focus),
            shape = RoundedCornerShape(18.dp),
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = CAccent) },
            trailingIcon = {
                IconButton(onClick = { if (q.isEmpty()) onClose() else q = "" }) {
                    Icon(Icons.Filled.Close, contentDescription = null, tint = CMuted)
                }
            },
            placeholder = {
                Text(L("Пошук у моїй музиці", "Search my music", "Поиск в моей музыке", "Buscar en mi música", "Buscar na minha música"))
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = CCard,
                unfocusedContainerColor = CCard,
                focusedTextColor = CText,
                unfocusedTextColor = CText,
                cursorColor = CAccent,
                focusedPlaceholderColor = CMuted,
                unfocusedPlaceholderColor = CMuted,
            ),
        )
        if (q.isNotBlank() && results.isEmpty()) {
            Text(
                L("Нічого не знайдено", "Nothing found", "Ничего не найдено", "No se encontró nada", "Nada encontrado"),
                color = CMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(results, key = { it.id }, contentType = { 0 }) { t ->
                val current = ui.trackId == t.id
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            PlayerHub.playList(results, results.indexOf(t), PlayerHub.ui.value.shuffle, LIST_ALL)
                            onClose()
                        }
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                ) {
                    Text(
                        t.title,
                        color = if (current) CSong else CText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (t.artist.isNotBlank()) {
                        Text(t.artist, color = CMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
