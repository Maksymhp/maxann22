plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // Python 3.12 усередині застосунку: на ньому працює свіжий yt-dlp (як у боті)
    id("com.chaquo.python") version "17.2.0" apply false
}
