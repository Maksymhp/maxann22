package com.musicbox.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.musicbox.app.data.Library
import com.musicbox.app.data.Settings
import com.musicbox.app.net.Engine
import com.musicbox.app.net.EngineStatus
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Library.init(this)
        Settings.init(this)
        Lang.code = Settings.language
        createChannels()
        // перевірка ключа Gemini й вибір моделей — одразу при старті, як у боті
        thread(name = "gemini-warm") {
            try {
                com.musicbox.app.net.Gemini.warmUp()
            } catch (e: Throwable) {
                // пізніше спробуємо ще раз
            }
        }
        // рушій завантаження (yt-dlp + ffmpeg) розпаковується у фоні
        thread(name = "engine-init") {
            Engine.init(this)
            // YouTube змінюється щодня: свіжий yt-dlp підтягуємо при запуску, не рідше ніж раз на 6 годин
            if (Engine.status.value == EngineStatus.READY &&
                System.currentTimeMillis() - Settings.lastUpdate > 6 * 60 * 60 * 1000L
            ) {
                try {
                    Engine.update(this)
                } catch (e: Throwable) {
                    // немає мережі — спробуємо наступного разу
                }
            }
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_DOWNLOADS, "Downloads", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_RESULTS, "Results", NotificationManager.IMPORTANCE_DEFAULT))
    }

    companion object {
        const val CH_DOWNLOADS = "downloads"
        const val CH_RESULTS = "results"
    }
}
