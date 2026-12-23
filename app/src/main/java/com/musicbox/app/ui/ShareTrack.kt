package com.musicbox.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.musicbox.app.L
import com.musicbox.app.data.Library
import com.musicbox.app.data.Track

/** Пересилання пісні: у будь-який месенджер іде сам файл mp3. */
object ShareTrack {
    /** Кілька пісень одним повідомленням. */
    fun shareMany(context: Context, list: List<Track>) {
        val tracks = list.filter { it.fileName.isNotEmpty() }
        if (tracks.isEmpty()) return
        if (tracks.size == 1) {
            share(context, tracks[0])
            return
        }
        try {
            val uris = ArrayList<Uri>()
            for (t in tracks) {
                uris.add(
                    if (Library.isUri(t)) Uri.parse(t.fileName)
                    else FileProvider.getUriForFile(context, context.packageName + ".fileprovider", Library.fileOf(t))
                )
            }
            val send = Intent(Intent.ACTION_SEND_MULTIPLE)
            send.type = "audio/*"
            send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            val clip = ClipData.newRawUri("", uris[0])
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            send.clipData = clip
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, null))
        } catch (e: Exception) {
            Toast.makeText(
                context,
                L("Не вдалося надіслати файли", "Couldn't share the files", "Не удалось отправить файлы", "No se pudieron compartir los archivos", "Não foi possível compartilhar os arquivos"),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun share(context: Context, t: Track) {
        try {
            val uri: Uri = if (Library.isUri(t)) {
                Uri.parse(t.fileName)
            } else {
                FileProvider.getUriForFile(context, context.packageName + ".fileprovider", Library.fileOf(t))
            }
            val send = Intent(Intent.ACTION_SEND)
            send.type = "audio/mpeg"
            send.putExtra(Intent.EXTRA_STREAM, uri)
            send.putExtra(Intent.EXTRA_SUBJECT, t.title)
            send.clipData = ClipData.newRawUri(t.title, uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, t.title))
        } catch (e: Exception) {
            Toast.makeText(
                context,
                L("Не вдалося надіслати файл", "Couldn't share the file", "Не удалось отправить файл", "No se pudo compartir el archivo", "Não foi possível compartilhar o arquivo"),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
