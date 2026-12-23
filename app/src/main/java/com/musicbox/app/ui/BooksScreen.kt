package com.musicbox.app.ui

import com.musicbox.app.net.DlStatus
import com.musicbox.app.net.Downloads
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicbox.app.L
import com.musicbox.app.data.LK_BOOK
import com.musicbox.app.data.Library

/** «Аудіокниги»: кнопка «Пошук» і книги; кожна книга — окремий плейлист з файлами. */
@Composable
fun BooksScreen(onBack: () -> Unit, onOpen: (String) -> Unit, onSearch: () -> Unit) {
    val lib by Library.state.collectAsState()
    val dl by Downloads.items.collectAsState()
    val books = lib.lists.filter { it.kind == LK_BOOK }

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
            Text(
                Library.booksName(),
                modifier = Modifier.weight(1f),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = CText,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(islandWidth()))   // місце під острівок
        }
        Button(
            onClick = onSearch,
            colors = ButtonDefaults.buttonColors(containerColor = CAccent, contentColor = COnAccent),
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .height(52.dp),
        ) {
            Icon(Icons.Filled.Search, contentDescription = null)
            Text("  " + L("Пошук", "Search", "Поиск", "Buscar", "Pesquisar"), fontSize = 16.sp)
        }
        DownloadRows(dl.filter { it.book && it.status != DlStatus.DONE })
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        ) {
            items(books, key = { it.id }) { b ->
                val parts = lib.tracks.filter { b.trackIds.contains(it.id) }
                val total = parts.sumOf { it.durationMs }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(CCard)
                        .clickable { onOpen(b.id) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CCard2),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.MenuBook, contentDescription = null, tint = CAccent)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(b.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = CText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            b.trackIds.size.toString() + " " + L("файлів", "files", "файлов", "archivos", "arquivos") +
                                (if (total > 0) " · " + fmtHms(total) else ""),
                            color = CMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}
