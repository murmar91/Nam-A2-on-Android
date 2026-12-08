package org.nama2.android.ui

import android.content.Context
import android.graphics.Typeface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import org.nama2.android.R
import org.nama2.android.T

/**
 * Le skin dell'app. [dark] decide barre di sistema e schema colori Material; [offered] = si sceglie in Impostazioni ›
 * Aspetto. Minimal (chiara) e Notte (scura) non si scelgono più (§7z29) ma restano nel codice: per riaverle basta
 * togliere `offered = false`. L'ordine non cambia: l'indice è quello salvato nelle impostazioni e nel backup.
 */
enum class Skin(val label: String, val dark: Boolean, val offered: Boolean = true) {
    MINIMAL("Minimal", false, offered = false),
    NIGHT(T.s(R.string.night), true, offered = false),
    CLASSIC_M("Classic M", true),
    CLASSIC_F("Classic F", true);

    /** Skin "da amplificatore": trama, pannello metallico in alto, pedali smaltati, manopole con scala. */
    val classic: Boolean get() = this == CLASSIC_M || this == CLASSIC_F

    companion object {
        /** Le skin che si possono scegliere, nell'ordine dei pulsanti. */
        val choices: List<Skin> get() = entries.filter { it.offered }

        /** Skin dell'indice salvato: un indice sconosciuto o una skin che non si sceglie più diventa Classic M. */
        fun fromId(id: Int): Skin = entries.getOrNull(id)?.takeIf { it.offered } ?: CLASSIC_M
    }
}

/**
 * Token delle skin: stessi nomi per tutte, così i componenti non conoscono la skin.
 * Le ombre sono coppie scura/chiara: in rilievo (raised) o incavate (sunken).
 * I campi `plate*` e `pipe` descrivono il pannello metallico delle skin classiche.
 */
@Immutable
data class NeuTokens(
    val skin: Skin,
    val bg: Color,
    val surface: Color,
    val surfaceVar: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val ink: Color,
    val padTop: Color,
    val padBottom: Color,
    val flash: Color,
    val led: Color,
    val edge: Color,
    val raisedDark: Color,
    val raisedLight: Color,
    val sunkenDark: Color,
    val sunkenLight: Color,
    val plateTop: Color = Color.Unspecified,
    val plateMid: Color = Color.Unspecified,
    val plateBottom: Color = Color.Unspecified,
    val plateInk: Color = Color.Unspecified,
    val pipe: Color = Color.Unspecified,
    /** Colore dei titoli di pagina e di sezione (§7z30): oro in Classic M, alluminio in Classic F. */
    val title: Color = primary,
    /** Nastro della riga di stato del motore (come le etichette di nastro sul palco) e il suo inchiostro. */
    val tape: Color = ink,
    val tapeInk: Color = bg,
) {
    val night: Boolean get() = skin.dark
    val primaryNav: Color get() = primary.copy(alpha = 0.15f)
    val primarySoft: Color get() = primary.copy(alpha = 0.16f)
    val glow: Color get() = flash.copy(alpha = 0.55f)
}

val MinimalTokens = NeuTokens(
    skin = Skin.MINIMAL,
    bg = Color(0xFFE6E9EF), surface = Color(0xFFF1F3F8), surfaceVar = Color(0xFFDDE2EA),
    primary = Color(0xFF12A58A), onPrimary = Color(0xFFFFFFFF), secondary = Color(0xFF6B7A8C), ink = Color(0xFF2B3138),
    padTop = Color(0xFFF9FAFD), padBottom = Color(0xFFEBEEF4), flash = Color(0xFF9FF2DB), led = Color(0xFFD3D9E3),
    edge = Color(0xB3FFFFFF),
    raisedDark = Color(0x80A3B1C6), raisedLight = Color(0xFFFFFFFF),
    sunkenDark = Color(0xA6A3B1C6), sunkenLight = Color(0xFFFFFFFF),
    // titoli in un verde più scuro del primario: sul fondo chiaro il primario non arriva al contrasto 4,5:1
    title = Color(0xFF0B7D69), tape = Color(0xFF2B3138), tapeInk = Color(0xFFF1F3F8),
)

val NightTokens = NeuTokens(
    skin = Skin.NIGHT,
    bg = Color(0xFF14161A), surface = Color(0xFF1B1E24), surfaceVar = Color(0xFF242830),
    primary = Color(0xFF3EE0B9), onPrimary = Color(0xFF00201A), secondary = Color(0xFF8A94A6), ink = Color(0xFFE6E1E5),
    padTop = Color(0xFF292D36), padBottom = Color(0xFF1E2128), flash = Color(0xFF1FD1A5), led = Color(0xFF3B404B),
    edge = Color(0x1AFFFFFF),
    raisedDark = Color(0xE6000000), raisedLight = Color(0x2EFFFFFF),
    sunkenDark = Color(0xCC000000), sunkenLight = Color(0x14FFFFFF),
    title = Color(0xFF3EE0B9), tape = Color(0xFFE6E1E5), tapeInk = Color(0xFF14161A),
)

/** Classic M: tolex nero, oro Plexi, crema invecchiata, spie rosse a gioiello (Marshall × Motown). */
val ClassicMTokens = NeuTokens(
    skin = Skin.CLASSIC_M,
    bg = Color(0xFF15120D), surface = Color(0xFF1F1A12), surfaceVar = Color(0xFF2A241A),
    primary = Color(0xFFCAA24F), onPrimary = Color(0xFF15110A), secondary = Color(0xFFCDBF9D), ink = Color(0xFFEFE3C4),
    padTop = Color(0xFF2E281F), padBottom = Color(0xFF1A1611), flash = Color(0xFFE0443A), led = Color(0xFF3A1A17),
    edge = Color(0xFF3B3427),
    raisedDark = Color(0xE6000000), raisedLight = Color(0x14FFE9B0),
    sunkenDark = Color(0xCC000000), sunkenLight = Color(0x10FFFFFF),
    plateTop = Color(0xFFE3C47A), plateMid = Color(0xFFCBA44F), plateBottom = Color(0xFFB48C3C),
    plateInk = Color(0xFF15110A), pipe = Color(0xFFF3ECD8),
    // titoli nell'oro dei pedali e delle manopole; stato su nastro crema
    title = Color(0xFFCAA24F), tape = Color(0xFFEFE3C4), tapeInk = Color(0xFF15110A),
)

/** Classic F: tela a griglia nera, alluminio spazzolato, bianco stampa, spia rossa (Fender). */
val ClassicFTokens = NeuTokens(
    skin = Skin.CLASSIC_F,
    bg = Color(0xFF0B0B0C), surface = Color(0xFF161718), surfaceVar = Color(0xFF202223),
    primary = Color(0xFFF0F1EF), onPrimary = Color(0xFF0E0E0F), secondary = Color(0xFFC4C7C5), ink = Color(0xFFECEDEB),
    padTop = Color(0xFF303233), padBottom = Color(0xFF171819), flash = Color(0xFFE03A2D), led = Color(0xFF3B1A17),
    edge = Color(0xFF4A4C4C),
    raisedDark = Color(0xE6000000), raisedLight = Color(0x14FFFFFF),
    sunkenDark = Color(0xD9000000), sunkenLight = Color(0x10FFFFFF),
    plateTop = Color(0xFFDFE1E0), plateMid = Color(0xFFBCBFBD), plateBottom = Color(0xFFA4A7A6),
    plateInk = Color(0xFF0E0E0F), pipe = Color(0xFF9A9D9C),
    // titoli nel grigio dell'alluminio spazzolato della targa; stato su nastro alluminio chiaro
    title = Color(0xFFBCBFBD), tape = Color(0xFFDFE1E0), tapeInk = Color(0xFF0E0E0F),
)

fun tokensFor(skin: Skin): NeuTokens = when (skin) {
    Skin.MINIMAL -> MinimalTokens
    Skin.NIGHT -> NightTokens
    Skin.CLASSIC_M -> ClassicMTokens
    Skin.CLASSIC_F -> ClassicFTokens
}

val LocalNeu = staticCompositionLocalOf { MinimalTokens }

/**
 * Tipografia «Palco» (DECISIONI §7z30), la stessa in tutte le skin: fra Classic M e Classic F cambiano i colori.
 * - [sans]: Atkinson Hyperlegible Next, testi e valori (lettere disegnate per non confondersi: si legge anche al buio);
 * - [condensed]: Big Shoulders a corpo ottico 14, etichette piccole (manopole, meter, CPU, navigazione, stato);
 * - [heading]: Big Shoulders a corpo ottico 36, sottotitoli, nomi dei pedali e dei preset;
 * - [display]: Big Shoulders a corpo ottico 72, titoli delle sezioni e delle schede;
 * - [stencil]: Big Shoulders Stencil a corpo ottico 72, titoli delle pagine e dei dialoghi.
 * Sono font variabili in assets/fonts, scaricati da scripts/fetch_fonts.sh (la CI lo esegue prima della build). Se un
 * file manca si usa il font di sistema più vicino (lo stencil diventa Big Shoulders pieno), senza errori.
 */
object NeuFonts {
    const val SANS_FILE = "AtkinsonHyperlegibleNext-Variable.ttf"
    const val SHOULDERS_FILE = "BigShoulders-Variable.ttf"
    const val STENCIL_FILE = "BigShouldersStencil-Variable.ttf"

    private val systemCondensed = FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

    var sans: FontFamily = FontFamily.SansSerif
        private set
    var condensed: FontFamily = systemCondensed
        private set
    var heading: FontFamily = systemCondensed
        private set
    var display: FontFamily = systemCondensed
        private set
    var stencil: FontFamily = systemCondensed
        private set
    private var loaded = false

    /** [skin] non cambia i font: resta nella firma perché il tema lo chiama a ogni cambio di skin. */
    @Suppress("UNUSED_PARAMETER")
    fun load(context: Context, skin: Skin) {
        if (loaded) return
        loaded = true
        val am = context.assets
        val present = runCatching { am.list("fonts")?.toSet() }.getOrNull() ?: emptySet()
        // un file variabile, un'istanza per ogni peso; [opsz] = corpo ottico (Big Shoulders va da 10 a 72)
        fun variable(file: String, weights: List<FontWeight>, opsz: Float? = null): FontFamily? {
            if (file !in present) return null
            return FontFamily(
                weights.map { w ->
                    val settings = if (opsz == null) FontVariation.Settings(FontVariation.weight(w.weight))
                    else FontVariation.Settings(FontVariation.weight(w.weight), FontVariation.Setting("opsz", opsz))
                    Font("fonts/$file", am, w, variationSettings = settings)
                }
            )
        }
        sans = variable(
            SANS_FILE, listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold),
        ) ?: FontFamily.SansSerif
        condensed = variable(SHOULDERS_FILE, listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold), 14f)
            ?: systemCondensed
        heading = variable(SHOULDERS_FILE, listOf(FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold), 36f) ?: systemCondensed
        display = variable(SHOULDERS_FILE, listOf(FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black), 72f) ?: systemCondensed
        stencil = variable(STENCIL_FILE, listOf(FontWeight.ExtraBold, FontWeight.Black), 72f) ?: display
    }
}

/** Applica la skin e allinea i colori Material (dialoghi, menu, snackbar) ai token. */
@Composable
fun NeuTheme(skin: Skin, content: @Composable () -> Unit) {
    val t = tokensFor(skin)
    val scheme = if (skin.dark) {
        darkColorScheme(
            primary = t.primary, onPrimary = t.onPrimary, secondary = t.secondary,
            background = t.bg, onBackground = t.ink, surface = t.surface, onSurface = t.ink,
            surfaceVariant = t.surfaceVar, onSurfaceVariant = t.secondary,
            surfaceContainer = t.surface, surfaceContainerHigh = t.surfaceVar,
        )
    } else {
        lightColorScheme(
            primary = t.primary, onPrimary = t.onPrimary, secondary = t.secondary,
            background = t.bg, onBackground = t.ink, surface = t.surface, onSurface = t.ink,
            surfaceVariant = t.surfaceVar, onSurfaceVariant = t.secondary,
            surfaceContainer = t.surface, surfaceContainerHigh = t.surfaceVar,
        )
    }
    NeuFonts.load(LocalContext.current, skin)
    val base = Typography()
    // cifre tabellari anche nei testi Material (dialoghi, menu): un numero che cambia non sposta le cifre accanto
    fun TextStyle.neu() = copy(fontFamily = NeuFonts.sans, fontFeatureSettings = TABULAR)
    val typography = Typography(
        displayLarge = base.displayLarge.neu(), displayMedium = base.displayMedium.neu(),
        displaySmall = base.displaySmall.neu(), headlineLarge = base.headlineLarge.neu(),
        headlineMedium = base.headlineMedium.neu(), headlineSmall = base.headlineSmall.neu(),
        titleLarge = base.titleLarge.neu(), titleMedium = base.titleMedium.neu(),
        titleSmall = base.titleSmall.neu(), bodyLarge = base.bodyLarge.neu(),
        bodyMedium = base.bodyMedium.neu(), bodySmall = base.bodySmall.neu(),
        labelLarge = base.labelLarge.neu(), labelMedium = base.labelMedium.neu(),
        labelSmall = base.labelSmall.neu(),
    )
    // celle fisse per le cifre dei font senza cifre tabellari (si rimisurano a ogni cambio di skin, cioè di font)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cells = remember(measurer, density, skin) { DigitCells(measurer, density) }
    CompositionLocalProvider(LocalNeu provides t, LocalDigitCells provides cells) {
        MaterialTheme(colorScheme = scheme, typography = typography) {
            androidx.compose.material3.ProvideTextStyle(TextStyle(fontFamily = NeuFonts.sans, fontFeatureSettings = TABULAR), content)
        }
    }
}
