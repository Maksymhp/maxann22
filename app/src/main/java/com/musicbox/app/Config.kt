package com.musicbox.app

/**
 * ============================================================================
 *  ТОКЕНИ ТА РЕКВІЗИТИ — усе, що може знадобитись замінити, зібрано ТУТ.
 *  Змінили значення → завантажили файл у GitHub → нова збірка з новими даними.
 * ============================================================================
 */
object Config {
    /** Ключ Gemini (розпізнавання пісні за фото й назвою). У VS Code: Ctrl+F → GEMINI_API_KEY. */
    // Ключ передається під час GitHub Actions build через секрет GEMINI_API_KEY.
    // Не зберігайте приватні API-ключі у відкритому вихідному коді.
    // Якщо в налаштуваннях введено власний ключ — використовується він, інакше ключ зі збірки.
    val GEMINI_API_KEY: String
        get() = com.musicbox.app.data.Settings.userGeminiKey.trim().ifEmpty { BuildConfig.GEMINI_API_KEY }

    /** Моделі Gemini: пробуються по черзі, якщо попередня недоступна. */
    val GEMINI_MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite")

    /** Гаманець TON для підтримки проєкту. */
    const val DONATE_WALLET = "UQB14MLQdWoNuN-nTGioOLTxAWZEUwinnGT3laoYFcYA6ckZ"

    /** Кнопки CryptoBot: напис і посилання. */
    val DONATE_CRYPTOBOT = listOf(
        "0.5\$" to "https://t.me/send?start=IVIrohWOtN8e",
        "1\$" to "https://t.me/send?start=IVXU3o8VIeZv",
        "2\$" to "https://t.me/send?start=IVBN8G74NpyI",
        "3\$" to "https://t.me/send?start=IVg81Glba4Eg",
        "5\$" to "https://t.me/send?start=IVEfvrwuOiiY",
        "10\$" to "https://t.me/send?start=IVvgswqlnYjC",
        "15\$" to "https://t.me/send?start=IVmiHWHz8nEW",
        "20\$" to "https://t.me/send?start=IVYi85etN4JF",
    )

    /** Текст подяки (залежить від мови застосунку). */
    fun donateText(): String = L(
        "Застосунок повністю безкоштовний. Якщо він вам корисний, можете підтримати проєкт. Дякую!",
        "The app is completely free. If you find it useful, you can support the project. Thank you!",
        "Приложение полностью бесплатное. Если оно вам полезно, можете поддержать проект. Спасибо!",
        "La aplicación es totalmente gratuita. Si te resulta útil, puedes apoyar el proyecto. ¡Gracias!",
        "O aplicativo é totalmente gratuito. Se for útil para você, pode apoiar o projeto. Obrigado!",
    ) + " \uD83E\uDD8A\u2764\uFE0F"
}
