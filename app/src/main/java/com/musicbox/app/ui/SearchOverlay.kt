package com.musicbox.app.ui

import androidx.compose.material.icons.filled.Collections
import com.musicbox.app.net.Batch
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.musicbox.app.L
import com.musicbox.app.data.Names
import com.musicbox.app.net.BookFinder
import com.musicbox.app.net.DownloadService
import com.musicbox.app.net.Finder
import com.musicbox.app.net.Searcher
import java.io.File

enum class SearchMode { SONG, BOOK }

/**
 * Вікно пошуку: усе, що позаду, затемнюється. По центру — широке заокруглене поле (посилання YouTube або назва)
 * і кнопка лупи тієї ж висоти; під ним фото з галереї та фото з камери; нижче — хрестик.
 * Вибране чи зроблене фото одразу йде в пошук.
 */
@Composable
fun SearchOverlay(mode: SearchMode, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Буфер обміну сам НЕ вставляється: текст з'являється лише після натискання іконки «Вставити» в кінці поля.
    var text by remember { mutableStateOf("") }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    // Усе робиться у фоні: вікно закривається одразу, а пошук видно в списку на головній.
    val many = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            Batch.start(context, uris)
            onClose()
        }
    }

    fun submit() {
        val input = text.trim()
        if (input.isEmpty()) return
        val url = Names.extractUrl(input)
        if (mode == SearchMode.BOOK) {
            if (url != null) Searcher.plan(context, true) { BookFinder.fromLink(url) } else Searcher.plan(context, true) { BookFinder.byText(input) }
        } else if (url != null) {
            val listId = Names.playlistId(url)
            if (listId != null && Names.videoId(url) == null) {
                Searcher.plan(context) { Finder.songPlaylist(listId) }   // плейлист YouTube: усі пісні — в окрему добірку
            } else {
                DownloadService.enqueue(context, url, any = true)   // пряме посилання: качаємо будь-яке відео
            }
        } else {
            Searcher.text(context, input)
        }
        onClose()
    }

    fun photo(uri: Uri) {
        if (mode == SearchMode.BOOK) Searcher.plan(context, true) { BookFinder.byImage(context.applicationContext, uri) } else Searcher.image(context, uri)
        onClose()
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) photo(uri)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok: Boolean ->
        val uri = cameraUri
        if (ok && uri != null) photo(uri)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(CBg)
            .pointerInput(Unit) { detectTapGestures { } }
            .systemBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                        errorIndicatorColor = Color.Transparent,
                        focusedContainerColor = CCard,
                        unfocusedContainerColor = CCard,
                        disabledContainerColor = CCard,
                        focusedTextColor = CText,
                        unfocusedTextColor = CText,
                        cursorColor = CAccent,
                        focusedPlaceholderColor = CMuted,
                        unfocusedPlaceholderColor = CMuted,
                    ),
                    trailingIcon = {
                        IconButton(onClick = {
                            val clip = clipboard.getText()?.text
                            if (!clip.isNullOrBlank()) text = clip.trim()
                        }) {
                            Icon(
                                Icons.Filled.ContentPaste,
                                contentDescription = L("Вставити", "Paste", "Вставить", "Pegar", "Colar"),
                                tint = CAccent,
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                )
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(CAccent)
                        .clickable { submit() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = COnAccent)
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == SearchMode.SONG) BigButton(
                    Icons.Filled.Collections,
                    L("Кілька файлів", "Several files", "Несколько файлов", "Varios archivos", "Vários arquivos"),
                    true,
                    Modifier.weight(1f),
                ) { many.launch("image/*") }
                BigButton(
                    Icons.Filled.Image,
                    L("З галереї", "From gallery", "Из галереи", "De la galería", "Da galeria"),
                    true,
                    Modifier.weight(1f),
                ) { gallery.launch("image/*") }
                BigButton(
                    Icons.Filled.PhotoCamera,
                    L("Зробити фото", "Take a photo", "Сделать фото", "Tomar una foto", "Tirar uma foto"),
                    true,
                    Modifier.weight(1f),
                ) {
                    val dir = File(context.cacheDir, "photos")
                    dir.mkdirs()
                    val file = File(dir, "shot_" + System.currentTimeMillis() + ".jpg")
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                    cameraUri = uri
                    camera.launch(uri)
                }
            }

            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(CCard)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = null, tint = CText)
            }
        }
    }
}

@Composable
private fun BigButton(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(96.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(CCard)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) CAccent else CMuted, modifier = Modifier.size(30.dp))
        Text(label, color = CText, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}
