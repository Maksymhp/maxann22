package com.musicbox.app.ui

import androidx.compose.material.icons.filled.Settings
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Switch
import com.musicbox.app.net.Gemini
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.Config
import com.musicbox.app.L
import com.musicbox.app.Lang
import com.musicbox.app.data.Library
import com.musicbox.app.data.Settings
import com.musicbox.app.net.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Налаштування: кожен пункт — один рядок. Натиснули — відкрився вміст (плавно), натиснули ще раз — згорнувся.
 * Рядок з тумблером: ліворуч назва, праворуч тумблер. «Папка для пісень» — лише назва, дотик відкриває вибір папки.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val version by Engine.version.collectAsState()
    val lib by Library.state.collectAsState()
    val booksOn by Settings.booksEnabled.collectAsState()
    val colorIdx by Settings.colorIndex.collectAsState()
    val activeSetting by Settings.activeIndex.collectAsState()
    val vividOn by Settings.vivid.collectAsState()
    val islandSetting by Settings.islandIndex.collectAsState()
    val islandBlack by Settings.islandBlack.collectAsState()
    val neonOn by Settings.neon.collectAsState()
    val neonPlayingOn by Settings.neonPlaying.collectAsState()
    val buttonIdx by Settings.buttonIndex.collectAsState()
    var keyText by remember { mutableStateOf("") }
    var keyShown by remember { mutableStateOf(Settings.userGeminiKey.isNotEmpty()) }

    var open by remember { mutableStateOf<String?>(null) }
    var folderKey by remember { mutableStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var updateMsg by remember { mutableStateOf("") }

    fun toggle(id: String) {
        open = if (open == id) null else id
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                Settings.treeUri = uri.toString()
                folderKey += 1
            } catch (e: Exception) {
                Toast.makeText(context, "Error", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun runScan() {
        if (scanning) return
        scanning = true
        scope.launch {
            val n = withContext(Dispatchers.IO) {
                try {
                    Library.scanFolder()
                } catch (e: Throwable) {
                    -1
                }
            }
            scanning = false
            Toast.makeText(
                context,
                if (n < 0) "Error" else L("Додано пісень: ", "Songs added: ", "Добавлено песен: ", "Canciones añadidas: ", "Músicas adicionadas: ") + n,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    // Папка не вибрана: пісні лежать у «Музика/maxannmussic» — для їх пошуку після перевстановлення потрібен дозвіл на аудіо.
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { runScan() }

    fun scanClick() {
        if (Settings.treeUri.isEmpty()) {
            val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
            if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
                audioPermission.launch(perm)
                return
            }
        }
        runScan()
    }

    fun showFolder() {
        val uri = Library.folderUri()
        val dir = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(dir)
        } catch (e: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (x: Exception) {
                Toast.makeText(context, "Error", Toast.LENGTH_SHORT).show()
            }
        }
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
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = CText)
            }
            Icon(Icons.Filled.Settings, contentDescription = null, tint = CText, modifier = Modifier.size(28.dp))
            Spacer(Modifier.weight(1f))
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (SHOW_HIDDEN) ExpandRow(L("Мова", "Language", "Язык", "Idioma", "Idioma"), open == "lang", { toggle("lang") }) {
                for ((i, code) in Lang.CODES.withIndex()) {
                    val selected = Lang.code == code
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) CAccent else CCard2)
                            .clickable {
                                Settings.language = code
                                Lang.code = code
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text(
                            Lang.NAMES[i],
                            color = if (selected) COnAccent else CText,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            ExpandRow(L("Колір", "Color", "Цвет", "Color", "Cor"), open == "color", { toggle("color") }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("Насичені кольори", "Vivid colors", "Насыщенные цвета", "Colores intensos", "Cores intensas"), color = if (neonOn) CMuted.copy(alpha = 0.6f) else CText)
                    Spacer(Modifier.weight(1f))
                    Switch(
                        checked = vividOn,
                        onCheckedChange = { Settings.setVivid(it) },
                        enabled = !neonOn,   // з неоном не поєднується: тумблер сірий, положення зберігається
                        colors = SwitchDefaults.colors(
                            disabledCheckedThumbColor = Color(0xFFBDBDBD),
                            disabledCheckedTrackColor = Color(0xFF6E6E6E),
                            disabledCheckedBorderColor = Color(0xFF6E6E6E),
                            disabledUncheckedThumbColor = Color(0xFF8A8A8A),
                            disabledUncheckedTrackColor = Color(0x338A8A8A),
                            disabledUncheckedBorderColor = Color(0xFF8A8A8A),
                            checkedThumbColor = COnAccent,
                            checkedTrackColor = CAccent,
                            uncheckedThumbColor = CMuted,
                            uncheckedTrackColor = CCard2,
                        ),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("Неон", "Neon", "Неон", "Neón", "Neon"), color = CText)
                    Spacer(Modifier.weight(1f))
                    Switch(checked = neonOn, onCheckedChange = { Settings.setNeon(it) }, colors = SwitchDefaults.colors(checkedThumbColor = COnAccent, checkedTrackColor = CAccent, uncheckedThumbColor = CMuted, uncheckedTrackColor = CCard2))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("Неон. Зараз грає", "Neon. Now playing", "Неон. Сейчас играет", "Neón. Sonando ahora", "Neon. Tocando agora"), color = CText, modifier = Modifier.weight(1f))
                    Switch(checked = neonPlayingOn, onCheckedChange = { Settings.setNeonPlaying(it) }, colors = SwitchDefaults.colors(checkedThumbColor = COnAccent, checkedTrackColor = CAccent, uncheckedThumbColor = CMuted, uncheckedTrackColor = CCard2))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("Темний острівок", "Dark island", "Тёмный островок", "Isla oscura", "Ilha escura"), color = CText)
                    Spacer(Modifier.weight(1f))
                    Switch(
                        checked = islandBlack,
                        onCheckedChange = { Settings.setIslandBlack(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = COnAccent,
                            checkedTrackColor = CAccent,
                            uncheckedThumbColor = CMuted,
                            uncheckedTrackColor = CCard2,
                        ),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    for (i in listOf(6, 7, 0, 1, 2, 3, 4, 5)) {
                        val selected = colorIdx == i
                        Box(
                            Modifier.size(if (selected) 32.dp else 27.dp).clip(CircleShape)
                                .background(paletteAccent(i).let { if (i == 6) androidx.compose.ui.graphics.Color.White else if (i == 7) androidx.compose.ui.graphics.Color.Black else it })
                                .border(if (selected) 2.dp else 1.dp, if (selected) CText else CMuted, CircleShape)
                                .clickable { Settings.setColor(i) },
                        )
                    }
                }
                // другий ряд — колір кнопок; повторний дотик повертає колір теми
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    for (i in listOf(6, 7, 0, 1, 2, 3, 4, 5)) {
                        val selected = buttonIdx == i
                        Box(
                            Modifier.size(if (selected) 32.dp else 27.dp).clip(CircleShape)
                                .background(buttonColor(i))
                                .border(if (selected) 2.dp else 1.dp, if (selected) CText else CMuted, CircleShape)
                                .clickable { Settings.setButtonColor(if (selected) -1 else i) },
                        )
                    }
                }
                // третій ряд — колір активної пісні; повторний дотик повертає червоний
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    for (i in listOf(6, 7, 0, 1, 2, 3, 4, 5)) {
                        val selected = activeSetting == i
                        Box(
                            Modifier.size(if (selected) 32.dp else 27.dp).clip(CircleShape)
                                .background(activeColor(i))
                                .border(if (selected) 2.dp else 1.dp, if (selected) CText else CMuted, CircleShape)
                                .clickable { Settings.setActive(if (selected) -1 else i) },
                        )
                    }
                }
            }

            val help by Settings.searchHelp.collectAsState()
            val modes = listOf(
                L("Допомагати", "Help", "Помогать", "Ayudar", "Ajudar"),
                L("Адаптивний", "Adaptive", "Адаптивный", "Adaptable", "Adaptável"),
                L("Вимкнено", "Off", "Выключено", "Desactivado", "Desativado"),
            )
            ExpandRow(L("Допомагати в пошуці", "Search assistance", "Помощь в поиске", "Ayuda de búsqueda", "Ajuda na busca"), open == "help", { toggle("help") }) {
                modes.forEachIndexed { i, name ->
                    val selected = i == help
                    Text(
                        name,
                        color = if (selected) COnAccent else CText,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) CAccent else CCard2)
                            .clickable { Settings.setSearchHelp(i) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }

            val chartsOn by Settings.chartsEnabled.collectAsState()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CCard).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Library.chartsName(), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText)
                Switch(checked = chartsOn, onCheckedChange = { Settings.setCharts(it) }, colors = SwitchDefaults.colors(checkedThumbColor = COnAccent, checkedTrackColor = CAccent, uncheckedThumbColor = CMuted, uncheckedTrackColor = CCard2))
            }

            val podOn by Settings.podcastsEnabled.collectAsState()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CCard).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Library.podcastsName(), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText)
                Switch(checked = podOn, onCheckedChange = { Settings.setPodcasts(it) }, colors = SwitchDefaults.colors(checkedThumbColor = COnAccent, checkedTrackColor = CAccent, uncheckedThumbColor = CMuted, uncheckedTrackColor = CCard2))
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CCard)
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Library.booksName(), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText)
                Switch(
                    checked = booksOn,
                    onCheckedChange = { Settings.setBooks(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = COnAccent,
                        checkedTrackColor = CAccent,
                        uncheckedThumbColor = CMuted,
                        uncheckedTrackColor = CCard2,
                    ),
                )
            }

            val folderName = remember(folderKey) {
                val tree = Settings.treeUri
                if (tree.isEmpty()) L("Пам'ять телефону", "Phone storage", "Память телефона", "Memoria del teléfono", "Memória do telefone") + "/maxannmusic/"
                else try {
                    DocumentFile.fromTreeUri(context, Uri.parse(tree))?.name ?: ""
                } catch (e: Exception) {
                    ""
                }
            }
            ExpandRow(L("Папка для пісень", "Songs folder", "Папка для песен", "Carpeta de canciones", "Pasta das músicas"), open == "folder", { toggle("folder") }, folderName) {
                // без доступу до файлів Android не дає писати в корінь пам'яті
                if (Settings.treeUri.isEmpty() && !Library.rooted) Text(
                    L("Дозволити доступ до файлів", "Allow file access", "Разрешить доступ к файлам", "Permitir acceso a archivos", "Permitir acesso aos arquivos"),
                    color = CAccent,
                    fontSize = 13.sp,
                    modifier = Modifier.clickable { askFileAccess(context) },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { folderPicker.launch(null) },
                    colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
                ) { Text(L("Вибрати", "Choose", "Выбрать", "Elegir", "Escolher")) }
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = { scanClick() },
                    enabled = !scanning,
                    colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
                ) { Text(L("Сканувати", "Scan", "Сканировать", "Escanear", "Escanear")) }
                }
            }

            ExpandRow("Gemini API", open == "gemini", { toggle("gemini") }) {
                TextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    placeholder = {
                        Text(
                            if (keyShown) L("Ключ збережено", "Key saved", "Ключ сохранён", "Clave guardada", "Chave salva")
                            else L("Вставте ключ", "Paste the key", "Вставьте ключ", "Pega la clave", "Cole a chave"),
                        )
                    },
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedContainerColor = CCard2,
                        unfocusedContainerColor = CCard2,
                        focusedTextColor = CText,
                        unfocusedTextColor = CText,
                        cursorColor = CAccent,
                        focusedPlaceholderColor = CMuted,
                        unfocusedPlaceholderColor = CMuted,
                    ),
                )
                Button(
                    onClick = {
                        val k = keyText.trim()
                        Settings.userGeminiKey = k
                        Gemini.reset()
                        keyShown = k.isNotEmpty()
                        keyText = ""
                        Toast.makeText(
                            context,
                            if (k.isEmpty()) L("Повернуто ключ зі збірки", "Back to the built-in key", "Возвращён ключ из сборки", "Se usa la clave de la compilación", "Chave da compilação restaurada")
                            else L("Ключ збережено", "Key saved", "Ключ сохранён", "Clave guardada", "Chave salva"),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
                ) { Text(L("Підтвердити", "Confirm", "Подтвердить", "Confirmar", "Confirmar")) }
            }

            if (SHOW_HIDDEN) ExpandRow(L("Підтримати", "Support", "Поддержать", "Apoyar", "Apoiar"), open == "support", { toggle("support") }) {
                Text(Config.donateText(), color = CMuted, fontSize = 14.sp)
                Text("TON", color = CMuted, fontSize = 13.sp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CCard2)
                        .clickable {
                            clipboard.setText(AnnotatedString(Config.DONATE_WALLET))
                            Toast.makeText(
                                context,
                                L("Скопійовано", "Copied", "Скопировано", "Copiado", "Copiado"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        .padding(12.dp),
                ) {
                    Text(Config.DONATE_WALLET, color = CText, fontSize = 13.sp)
                }
                Text("Crypto Bot", color = CMuted, fontSize = 13.sp)
                for (rowItems in Config.DONATE_CRYPTOBOT.chunked(4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((label, url) in rowItems) {
                            OutlinedButton(
                                onClick = {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    } catch (e: ActivityNotFoundException) {
                                        Toast.makeText(context, "Error", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                contentPadding = PaddingValues(horizontal = 2.dp),
                            ) { Text(label, color = CText, fontSize = 14.sp, maxLines = 1, softWrap = false) }
                        }
                    }
                }
            }

            ExpandRow("yt-dlp", open == "ytdlp", { toggle("ytdlp") }) {
                Text(if (version.isNotEmpty()) version else "—", color = CText)
                Button(
                    enabled = !updating,
                    onClick = {
                        updating = true
                        updateMsg = "…"
                        scope.launch {
                            val msg = withContext(Dispatchers.IO) {
                                try {
                                    Engine.update(context)
                                    L("Оновлено", "Updated", "Обновлено", "Actualizado", "Atualizado")
                                } catch (e: Throwable) {
                                    "Error"
                                }
                            }
                            updateMsg = msg
                            updating = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
                ) { Text(L("Оновити", "Update", "Обновить", "Actualizar", "Atualizar")) }
                if (updateMsg.isNotEmpty()) Text(updateMsg, color = CMuted, fontSize = 13.sp)
            }

            ExpandRow(L("Сховище", "Storage", "Хранилище", "Almacenamiento", "Armazenamiento"), open == "storage", { toggle("storage") }) {
                val bytes = remember(lib) { lib.tracks.sumOf { Library.sizeOf(it) } }
                Text(
                    lib.tracks.size.toString() + " · " + (bytes / (1024 * 1024)) + " " + L("МБ", "MB", "МБ", "MB", "MB"),
                    color = CText,
                )
                Button(
                    onClick = { showFolder() },
                    colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
                ) { Text(L("Показати", "Show", "Показать", "Mostrar", "Mostrar")) }
            }

            Box(
                Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            )
        }
    }
}

private fun askFileAccess(context: android.content.Context) {
    try {
        if (Build.VERSION.SDK_INT >= 30) context.startActivity(
            Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName)),
        ) else (context as? android.app.Activity)?.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 7)
    } catch (e: Exception) {
        Toast.makeText(context, "Error", Toast.LENGTH_SHORT).show()
    }
}

/** Рядок налаштування: назва й стрілка; вміст відкривається під ним плавно. */
private const val SHOW_HIDDEN = false

@Composable
private fun ExpandRow(title: String, expanded: Boolean, onToggle: () -> Unit, subtitle: String = "", content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(CCard)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText)
                if (subtitle.isNotEmpty()) Text(subtitle, color = CMuted, fontSize = 13.sp, maxLines = 1)
            }
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = CMuted, modifier = Modifier.rotate(if (expanded) 180f else 0f))
        }
        AnimatedVisibility(visible = expanded, enter = ExpandIn, exit = ExpandOut) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
            }
        }
    }
}
