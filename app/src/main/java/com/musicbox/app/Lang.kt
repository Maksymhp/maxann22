package com.musicbox.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Мова інтерфейсу: uk, en, ru, es, pt. Зміна одразу перемальовує весь застосунок. */
object Lang {
    val CODES = listOf("uk", "en", "ru", "es", "pt")
    val NAMES = listOf("Українська", "English", "Русский", "Español", "Português")
    var code by mutableStateOf("uk")
}

/** Переклад «на місці» (як у боті): L(українська, англійська, російська, іспанська, португальська). */
fun L(uk: String, en: String, ru: String, es: String, pt: String): String = when (Lang.code) {
    "en" -> en
    "ru" -> ru
    "es" -> es
    "pt" -> pt
    else -> uk
}
