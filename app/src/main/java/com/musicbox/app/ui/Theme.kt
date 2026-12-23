package com.musicbox.app.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Колірна схема: фон, картки, колір застосунку (акцент), напис на акценті, приглушений і основний текст. */
data class Palette(
    val bg: Color,
    val card: Color,
    val card2: Color,
    val accent: Color,
    val onAccent: Color,
    val muted: Color,
    val text: Color,
)

/** 6 кольорів з темним відтінком. Перший (фіолетовий) — за замовчуванням. */
val PALETTES = listOf(
    Palette(Color(0xFF14111F), Color(0xFF1F1B30), Color(0xFF2B2543), Color(0xFFA78BFA), Color(0xFF1B1035), Color(0xFF9B95B8), Color(0xFFF3F0FF)),
    Palette(Color(0xFF0E1913), Color(0xFF16261D), Color(0xFF203629), Color(0xFF3FBF7F), Color(0xFF06190F), Color(0xFF8FB09E), Color(0xFFF0FAF4)),
    Palette(Color(0xFF0F1622), Color(0xFF172236), Color(0xFF21314D), Color(0xFF5B9DF5), Color(0xFF071526), Color(0xFF94A7C4), Color(0xFFF0F5FF)),
    Palette(Color(0xFF0D1A1B), Color(0xFF152728), Color(0xFF1F3A3B), Color(0xFF2BB3A3), Color(0xFF031A18), Color(0xFF8DB1AF), Color(0xFFEFFAF9)),
    Palette(Color(0xFF1C1011), Color(0xFF2A1819), Color(0xFF3B2224), Color(0xFFE5484D), Color(0xFFFFFFFF), Color(0xFFB89597), Color(0xFFFFF0F0)),
    Palette(Color(0xFF1A140D), Color(0xFF2A2016), Color(0xFF3B2D1E), Color(0xFFE8A04A), Color(0xFF2A1805), Color(0xFFB8A58F), Color(0xFFFFF6EC)),
    Palette(Color(0xFFFFFFFF), Color(0xFFF1F3F4), Color(0xFFE2E5E9), Color(0xFF1A73E8), Color(0xFFFFFFFF), Color(0xFF5F6368), Color(0xFF202124)),
    Palette(Color(0xFF000000), Color(0xFF121212), Color(0xFF242424), Color(0xFF8AB4F8), Color(0xFF00182E), Color(0xFF9AA0A6), Color(0xFFE8EAED)),
)

/** Яскраві кольори активної пісні: той самий порядок, що й у PALETTES. */
val BRIGHTS = listOf(
    Color(0xFFB14DFF),
    Color(0xFF00E676),
    Color(0xFF2979FF),
    Color(0xFF1DE9B6),
    Color(0xFFE5484D),   // яскраво-червоний — колір активної пісні за замовчуванням
    Color(0xFFFF9100),
)

private class Current {
    val value: Palette get() {
        val base = build(currentIdx.value)
        val k = buttonIdx.value
        if (k !in 0..7) return base   // -1 — колір кнопок як у теми
        val accent = buttonColor(k)
        val on = if (accent.luminance() > 0.35f) Color(0xFF101010) else Color.White
        return base.copy(accent = accent, onAccent = on)
    }
}
private val current = Current()
private val neonOn = mutableStateOf(false)
private val buttonIdx = mutableStateOf(-1)

/** Неонові відтінки кнопок: той самий порядок, що й у PALETTES (6 — білий, 7 — чорний). */
private val NEON_BUTTONS = listOf(
    Color(0xFFBF00FF), Color(0xFF39FF14), Color(0xFF1F75FF), Color(0xFF00FFE1),
    Color(0xFFFF1F1F), Color(0xFFFF8A00), Color.White, Color.Black,
)

/** Колір кружечка кнопок з урахуванням тумблерів «Неон» і «Насичені кольори». */
fun buttonColor(i: Int): Color = when {
    neonOn.value -> NEON_BUTTONS[i]
    i == 6 -> Color.White
    i == 7 -> Color.Black
    else -> paletteAccent(i)
}

fun setNeonTheme(on: Boolean) {
    neonOn.value = on
}

fun setButtonPalette(i: Int) {
    buttonIdx.value = i
}
private val currentIdx = mutableStateOf(0)
private val islandIdx = mutableStateOf(DEFAULT_ACTIVE)   // колір тексту й рамки острівка
private val islandBlack = mutableStateOf(false)            // фон острівка: колір теми або чорний
private val activeIdx = mutableStateOf(-1)   // -1 — яскравий відтінок поточної теми

/** «Насичені кольори»: щільні соковиті фон і картки та чисті кольори без світіння (той самий порядок кольорів). */
val VIVID_PALETTES = listOf(
    Palette(Color(0xFF1A0B3D), Color(0xFF2A1260), Color(0xFF3C1A85), Color(0xFF9D5CFF), Color(0xFFFFFFFF), Color(0xFFB9A3F0), Color(0xFFF6F0FF)),
    Palette(Color(0xFF06241A), Color(0xFF0B3A29), Color(0xFF0F5238), Color(0xFF1FB857), Color(0xFF02210F), Color(0xFF8FDDB5), Color(0xFFEFFFF6)),
    Palette(Color(0xFF08193D), Color(0xFF0E2A63), Color(0xFF143B8A), Color(0xFF3B82F6), Color(0xFFFFFFFF), Color(0xFF9DBDF2), Color(0xFFF0F6FF)),
    Palette(Color(0xFF04262A), Color(0xFF073C42), Color(0xFF0A555D), Color(0xFF0FAE9F), Color(0xFF022120), Color(0xFF8FDDD6), Color(0xFFEFFFFD)),
    Palette(Color(0xFF3A080A), Color(0xFF560C10), Color(0xFF7A1116), Color(0xFFF0282F), Color(0xFFFFFFFF), Color(0xFFF0A0A4), Color(0xFFFFF0F0)),
    Palette(Color(0xFF3A1A04), Color(0xFF582606), Color(0xFF7A3609), Color(0xFFF27A0A), Color(0xFF2E1500), Color(0xFFF0C08A), Color(0xFFFFF7EC)),
    Palette(Color(0xFFFFFFFF), Color(0xFFF1F3F4), Color(0xFFE2E5E9), Color(0xFF1A73E8), Color(0xFFFFFFFF), Color(0xFF5F6368), Color(0xFF202124)),
    Palette(Color(0xFF000000), Color(0xFF121212), Color(0xFF242424), Color(0xFF8AB4F8), Color(0xFF00182E), Color(0xFF9AA0A6), Color(0xFFE8EAED)),
)

/** «Неон»: майже чорний фон і кислотні кольори, що «світяться». Біла тема — білий фон з електричним синім. */
private val NEON_PALETTES = listOf(
    Palette(Color(0xFF07030F), Color(0xFF12081F), Color(0xFF250F40), Color(0xFFBF00FF), Color(0xFFFFFFFF), Color(0xFFD59BFF), Color(0xFFFAF2FF)),
    Palette(Color(0xFF020A02), Color(0xFF071607), Color(0xFF0E2E0B), Color(0xFF39FF14), Color(0xFF031800), Color(0xFFA4EE98), Color(0xFFF3FFF0)),
    Palette(Color(0xFF02060F), Color(0xFF061024), Color(0xFF0B204A), Color(0xFF1F75FF), Color(0xFFFFFFFF), Color(0xFF93BAFF), Color(0xFFF0F6FF)),
    Palette(Color(0xFF010C0B), Color(0xFF041A18), Color(0xFF07352F), Color(0xFF00FFE1), Color(0xFF00201C), Color(0xFF8EEEE0), Color(0xFFEFFFFD)),
    Palette(Color(0xFF0F0202), Color(0xFF1F0606), Color(0xFF400C0C), Color(0xFFFF1F1F), Color(0xFFFFFFFF), Color(0xFFFF9A9A), Color(0xFFFFF0F0)),
    Palette(Color(0xFF0F0700), Color(0xFF1F1002), Color(0xFF402205), Color(0xFFFF8A00), Color(0xFF1F1000), Color(0xFFFFC27A), Color(0xFFFFF7ED)),
    Palette(Color(0xFFFFFFFF), Color(0xFFF2F4FF), Color(0xFFE0E5FF), Color(0xFF0047FF), Color(0xFFFFFFFF), Color(0xFF545A75), Color(0xFF0B0D1A)),
    Palette(Color(0xFF000000), Color(0xFF0B0B0F), Color(0xFF18181F), Color(0xFF00F5FF), Color(0xFF001A1C), Color(0xFF9FB4BC), Color(0xFFF5F5F5)),
)
private val vividOn = mutableStateOf(false)

// «Неон» і «Насичені кольори» виключають один одного: поки увімкнений неон, насичені не діють.
private fun build(k: Int): Palette = when {
    neonOn.value -> NEON_PALETTES[k]
    vividOn.value -> VIVID_PALETTES[k]
    else -> PALETTES[k]
}

/** Колір кружечка теми з урахуванням тумблерів «Неон» і «Насичені кольори». */
fun paletteAccent(i: Int): Color = build(i).accent

fun setVivid(on: Boolean) {
    vividOn.value = on
}

fun setPalette(i: Int) {
    val k = i.coerceIn(0, PALETTES.size - 1)
    currentIdx.value = k
}

fun setIslandPalette(i: Int, black: Boolean) {
    islandIdx.value = i.coerceIn(0, BRIGHTS.size - 1)
    islandBlack.value = black
}

val CIsland: Color get() = Color(0xFFFF1F1F)   // завжди неоновий червоний
val CIslandBg: Color get() = if (islandBlack.value) Color.Black else current.value.bg

fun setActivePalette(i: Int) {
    activeIdx.value = i
}

/** Номер яскравого кольору, який зараз діє (вибраний окремо або парний до теми). */
fun effectiveActive(): Int = if (activeIdx.value in BRIGHTS.indices) activeIdx.value else DEFAULT_ACTIVE

const val DEFAULT_ACTIVE = 4

// Імена ті самі, що й були, — тепер вони залежать від обраного кольору й перемальовують екран одразу.
val CBg: Color get() = current.value.bg
val CCard: Color get() = current.value.card
val CCard2: Color get() = current.value.card2
val CAccent: Color get() = current.value.accent
val COnAccent: Color get() = current.value.onAccent
val CMuted: Color get() = current.value.muted
val CText: Color get() = current.value.text
val CSel: Color get() = BRIGHTS[DEFAULT_ACTIVE]   // активна пісня — яскравий колір з налаштувань
/** Активна пісня в списках: колір з третього ряду кружечків; не вибраний — червоний. */
val CSong: Color get() = activeColor(if (activeIdx.value in 0..7) activeIdx.value else DEFAULT_ACTIVE)

private val neonPlaying = mutableStateOf(false)   // тумблер «Неон. Зараз грає»

fun setNeonPlayingTheme(on: Boolean) {
    neonPlaying.value = on
}

/** Колір активної пісні: неоновий або звичайний яскравий (червоний — E5484D). */
fun activeColor(i: Int): Color = when {
    neonPlaying.value -> NEON_BUTTONS[i]
    i == 6 -> Color.White
    i == 7 -> Color.Black
    else -> BRIGHTS[i]
}
val CBad = Color(0xFFF87171)
val CHeart: Color get() = CAccent   // сердечко «Улюблене» — кольором теми
val COk = Color(0xFF4ADE80)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicTheme(content: @Composable () -> Unit) {
    val p = current.value
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let {
            val c = androidx.core.view.WindowCompat.getInsetsController(it, view)
            val light = p.bg == Color.White
            c.isAppearanceLightStatusBars = light
            c.isAppearanceLightNavigationBars = light
        }
    }
    val scheme = remember(p) {
        darkColorScheme(
            primary = p.accent,
            onPrimary = p.onAccent,
            secondary = p.accent,
            background = p.bg,
            onBackground = p.text,
            surface = p.card,
            onSurface = p.text,
            surfaceVariant = p.card2,
            onSurfaceVariant = p.muted,
            error = CBad,
            primaryContainer = p.card2,
            onPrimaryContainer = p.text,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        // без стандартної хвилі при дотику (ripple) — скрізь
        CompositionLocalProvider(
            LocalIndication provides NoIndication,
            LocalRippleConfiguration provides null,
            content = content,
        )
    }
}

private object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun hashCode(): Int = -1
    override fun equals(other: Any?): Boolean = other === this
}
