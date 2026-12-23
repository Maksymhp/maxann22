package com.musicbox.app.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.musicbox.app.L
import com.musicbox.app.data.Names
import com.musicbox.app.net.DownloadService

/**
 * Прозорий екран для кнопки «Поділитись» у YouTube: запускає завантаження й одразу закривається,
 * тож ви залишаєтесь у YouTube.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val url = Names.extractUrl(text)
        if (url == null) {
            Toast.makeText(this, L("Це не посилання YouTube", "This is not a YouTube link", "Это не ссылка YouTube", "No es un enlace de YouTube", "Este não é um link do YouTube"), Toast.LENGTH_SHORT).show()
        } else {
            val listId = Names.playlistId(url)
            if (listId != null && Names.videoId(url) == null) {
                DownloadService.enqueuePlaylistLink(this, listId)   // плейлист: усі пісні — в окрему добірку
            } else {
                DownloadService.enqueue(this, url, any = true)
            }
            Toast.makeText(this, L("Завантаження розпочато", "Download started", "Загрузка начата", "Descarga iniciada", "Download iniciado"), Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
