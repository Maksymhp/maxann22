package com.musicbox.app.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.musicbox.app.data.LIST_BOOKS
import com.musicbox.app.data.LIST_CHARTS
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.Library
import com.musicbox.app.play.PlayerHub

sealed interface Screen {
    object Home : Screen
    data class Playlist(val id: String, val focus: Long = 0L) : Screen
    object Books : Screen
    data class Charts(val focus: Long = 0L) : Screen
    object Settings : Screen
}

class MainActivity : ComponentActivity() {
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onResume() {
        super.onResume()
        val granted = if (Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val asked = getSharedPreferences("root", MODE_PRIVATE)
        if (granted && !Library.rooted) {
            kotlin.concurrent.thread {
                if (Library.useRoot()) runOnUiThread {
                    com.musicbox.app.data.Settings.init(applicationContext)
                    recreate()
                }
            }
        } else if (!granted && !asked.getBoolean("asked", false)) {
            asked.edit().putBoolean("asked", true).apply()
            if (Build.VERSION.SDK_INT >= 30) startActivity(
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:$packageName")),
            ) else requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 7)
        }
    }

    override fun onStop() {
        super.onStop()
        kotlin.concurrent.thread { Library.backup() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        PlayerHub.connect(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MusicTheme {
                AppRoot()
            }
        }
    }
}

@Composable
fun AppRoot() {
    var stack by remember { mutableStateOf<List<Screen>>(listOf(Screen.Home)) }
    var searchMode by remember { mutableStateOf<SearchMode?>(null) }
    var localSearch by remember { mutableStateOf(false) }
    var lastMode by remember { mutableStateOf(SearchMode.SONG) }
    LaunchedEffect(searchMode) {
        searchMode?.let { lastMode = it }
    }

    BackHandler(enabled = stack.size > 1) {
        stack = stack.dropLast(1)
    }
    BackHandler(enabled = searchMode != null) {
        searchMode = null
    }
    BackHandler(enabled = localSearch) {
        localSearch = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(CBg)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                // екрани міняються миттєво, без анімацій
                AnimatedContent(
                    targetState = stack.last(),
                    transitionSpec = { AppEnter togetherWith AppExit },   // та сама легка анімація, що й у пошуку
                    label = "screen",
                ) { s ->
                    when (s) {
                    is Screen.Home -> HomeScreen(
                        onOpen = { id ->
                            stack = stack + when (id) {
                                LIST_BOOKS -> Screen.Books
                                LIST_CHARTS -> Screen.Charts()
                                else -> Screen.Playlist(id)
                            }
                        },
                        onSettings = { stack = stack + Screen.Settings },
                        onSearchLocal = { localSearch = true },
                    )
                    is Screen.Playlist -> PlaylistScreen(listId = s.id, focus = s.focus, onBack = { stack = stack.dropLast(1) })
                    is Screen.Books -> BooksScreen(
                        onBack = { stack = stack.dropLast(1) },
                        onOpen = { id -> stack = stack + Screen.Playlist(id) },
                        onSearch = { searchMode = SearchMode.BOOK },
                    )
                    is Screen.Charts -> ChartsScreen(focus = s.focus, onBack = { stack = stack.dropLast(1) })
                    is Screen.Settings -> SettingsScreen(onBack = { stack = stack.dropLast(1) })
                    }
                }
            }
            var newList by remember { mutableStateOf(false) }
            if (newList) {
                TextDialog(
                    title = newListText(),
                    label = com.musicbox.app.L("Назва", "Name", "Название", "Nombre", "Nome"),
                    initial = "",
                    okText = com.musicbox.app.L("Створити", "Create", "Создать", "Crear", "Criar"),
                    onDismiss = { newList = false },
                    onOk = { Library.createList(it); newList = false },
                )
            }
            PlayerBar(
                onSettings = { if (stack.last() != Screen.Settings) stack = stack + Screen.Settings },
                onLocalSearch = { localSearch = true },
                onNewList = { newList = true },
                onSearch = { searchMode = SearchMode.SONG },
                onNowPlaying = {
                    // відкриваємо добірку, з якої грає пісня (або «Вся музика»), і показуємо пісню на екрані
                    val lib = Library.state.value
                    val id = Library.listFor(lib, PlayerHub.ui.value.trackId, PlayerHub.sourceList)
                    val now = System.currentTimeMillis()
                    stack = if (PlayerHub.sourceList == LIST_CHARTS && PlayerHub.ui.value.hasTrack) {
                        listOf(Screen.Home, Screen.Charts(now))
                    } else if (Library.listKind(lib, id) == LK_BOOK) {
                        listOf(Screen.Home, Screen.Books, Screen.Playlist(id, now))
                    } else {
                        listOf(Screen.Home, Screen.Playlist(id, now))
                    }
                },
            )
            Spacer(Modifier.navigationBarsPadding())
        }
        Box(
            Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, end = 16.dp).height(56.dp),
            contentAlignment = Alignment.CenterEnd,
        ) { NowIsland() }
        // дуже легка поява й зникання пошуку (лише плавність, без зайвого)
        AnimatedVisibility(
            visible = searchMode != null,
            enter = AppEnter,
            exit = AppExit,
        ) {
            SearchOverlay(mode = searchMode ?: lastMode, onClose = { searchMode = null })
        }
        AnimatedVisibility(
            visible = localSearch,
            enter = AppEnter,
            exit = AppExit,
        ) {
            LocalSearch(onClose = { localSearch = false })
        }
    }
}
