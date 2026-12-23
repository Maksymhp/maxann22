plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.chaquo.python")
}

// Із цієї бібліотеки береться лише ffmpeg (перетворення в mp3). Сам yt-dlp тепер працює на Python 3.12 (див. chaquopy нижче).
val ytdlVersion = "0.17.2"
// Ключ береться зі змінної середовища GEMINI_API_KEY (GitHub Actions: Secret або Variable); зайві пробіли й лапки прибираються
val geminiKey = (System.getenv("GEMINI_API_KEY") ?: "").trim().replace("\\", "").replace("\"", "")

android {
    namespace = "com.musicbox.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.musicbox.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "2.1"
        buildConfigField("String", "GEMINI_API_KEY", "\"${geminiKey}\"")
        ndk {
            // лише 64-бітні телефони (майже всі сучасні) — так APK вдвічі менший
            abiFilters += listOf("arm64-v8a")
        }
    }

    // Постійний ключ підпису: нові збірки встановлюються ПОВЕРХ старих, і музика та добірки не зникають.
    signingConfigs {
        create("musicbox") {
            storeFile = file("musicbox.keystore")
            storePassword = "musicbox"
            keyAlias = "musicbox"
            keyPassword = "musicbox"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("musicbox")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("musicbox")
        }
    }

    // Збірка release: без режиму налагодження застосунок працює помітно швидше й плавніше (особливо гортання списків).
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        // потрібно для python/ffmpeg усередині бібліотеки завантаження
        jniLibs {
            useLegacyPackaging = true
            // старий Python 3.8 з бібліотеки більше не використовується — не кладемо його в APK
            excludes += listOf("**/libpython.so", "**/libpython.zip.so")
        }
    }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            // той самий yt-dlp, що й у боті; при запуску застосунок ще й сам підтягує найсвіжішу версію
            install("yt-dlp")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")

    implementation("io.github.junkfood02.youtubedl-android:library:$ytdlVersion")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$ytdlVersion")
}
