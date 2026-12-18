package app.ocre.cine.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.ocre.cine.R

/** Os visuais do OCRE. A ordem é a da tela Temas; Instrumento é o padrão. */
enum class Visual(val label: String, val blurb: String) {
    INSTRUMENTO("Instrumento", "Precisão de câmera profissional: grafite, fonte monoespaçada e laranja de sinal"),
    AURORA("Aurora", "Vidro líquido no estilo do iOS 27, com a cena desfocada em volta da imagem"),
    MONOLITO("Monolito", "Claro e editorial, números grandes e contraste forte"),
    NOTURNO("Noturno", "HUD fino desenhado sobre a imagem, como um painel de voo"),
    ANALOGICO("Analógico", "Botões giratórios, chave de modo e botão de gravar com cara de hardware"),
    AMBAR("Âmbar", "Cinema de luxo, preto quente e detalhes em âmbar"),
}

/** Como a faixa de exposição é desenhada. */
enum class ParamSkin { CELLS, SEGMENTED, INVERT, HUD, KNOBS, SERIF }
/** Como o botão de gravar é desenhado. */
enum class ShutterSkin { RING, GLASS, DISC, SEGMENTED, HARDWARE, GLOW }
/** Botões de ícone. */
enum class IconSkin { SQUARE, GLASS, OUTLINE, HUD, RAISED, SOFT }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun vf(res: Int, w: Int) = Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private fun variable(res: Int) = FontFamily(listOf(300, 400, 500, 600, 700).map { vf(res, it) })

object Fonts {
    val inter = variable(R.font.inter)
    val mono = variable(R.font.jetbrains_mono)
    val grotesk = variable(R.font.space_grotesk)
    val fraunces = variable(R.font.fraunces)
    val sora = variable(R.font.sora)
    val chakra = FontFamily(Font(R.font.chakra_petch_regular, FontWeight.Normal), Font(R.font.chakra_petch_semibold, FontWeight.SemiBold),
        Font(R.font.chakra_petch_semibold, FontWeight.Bold), Font(R.font.chakra_petch_regular, FontWeight.Medium))
    val plexMono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal), Font(R.font.plex_mono_medium, FontWeight.Medium),
        Font(R.font.plex_mono_medium, FontWeight.SemiBold), Font(R.font.plex_mono_medium, FontWeight.Bold))
    val plexCond = FontFamily(Font(R.font.plex_condensed_semibold, FontWeight.SemiBold), Font(R.font.plex_condensed_semibold, FontWeight.Bold),
        Font(R.font.plex_condensed_semibold, FontWeight.Medium), Font(R.font.plex_condensed_semibold, FontWeight.Normal))
}

/**
 * Tudo o que muda entre os temas. Cores, fontes, formas e o estilo de cada controle.
 * A estrutura da tela (onde fica cada coisa) é a mesma em todos, para o polegar não precisar reaprender.
 */
data class ThemeSpec(
    val visual: Visual,
    val light: Boolean = false,
    val bg: Color,
    /** Cartões dos Ajustes e superfícies sólidas. */
    val surface: Color,
    val surfaceHi: Color,
    val divider: Color,
    val text: Color,
    val text2: Color,
    val accent: Color,
    val onAccent: Color,
    val rec: Color = Color(0xFFFF453A),
    /** Fundo dos controles (pílulas, botões, faixas). */
    val ctrl: Color,
    /** Contorno fino dos controles (0 = sem). */
    val ctrlLine: Color = Color.Transparent,
    /** Item escolhido dentro de um seletor. */
    val sel: Color,
    val onSel: Color,
    /** Vidro líquido: brilho na borda de cima e contorno de luz. */
    val glass: Boolean = false,
    /** Raio dos controles em dp (999 = cápsula). */
    val radius: Int = 999,
    /** Raio dos cantos da imagem em dp. */
    val frameRadius: Int = 20,
    /** A imagem ocupa a tela toda e os controles ficam por cima (HUD). */
    val overlay: Boolean = false,
    /** Fundo em volta da imagem: a própria cena desfocada. */
    val blurBg: Boolean = false,
    /** Fontes: números (valores), rótulos e texto corrido. */
    val numFont: FontFamily,
    val labelFont: FontFamily,
    val bodyFont: FontFamily,
    val capsLabels: Boolean = false,
    val numWeight: FontWeight = FontWeight.SemiBold,
    val params: ParamSkin,
    val shutter: ShutterSkin,
    val icons: IconSkin,
)

object Themes {
    val INSTRUMENTO = ThemeSpec(
        Visual.INSTRUMENTO, bg = Color(0xFF111213), surface = Color(0xFF1A1C1D), surfaceHi = Color(0xFF26282A), divider = Color(0xFF2E3032),
        text = Color(0xFFE9EAEA), text2 = Color(0xFF8D9092), accent = Color(0xFFFF6A2B), onAccent = Color(0xFF111213), rec = Color(0xFFF2432B),
        ctrl = Color(0xCC111213), ctrlLine = Color(0xFF2E3032), sel = Color(0x26FF6A2B), onSel = Color(0xFFFF6A2B),
        radius = 6, frameRadius = 6, numFont = Fonts.mono, labelFont = Fonts.mono, bodyFont = Fonts.inter, capsLabels = true,
        numWeight = FontWeight.Medium, params = ParamSkin.CELLS, shutter = ShutterSkin.RING, icons = IconSkin.SQUARE,
    )
    val AURORA = ThemeSpec(
        Visual.AURORA, bg = Color(0xFF0A0910), surface = Color(0xFF1B1924), surfaceHi = Color(0xFF2A2735), divider = Color(0x24FFFFFF),
        text = Color(0xFFFFFFFF), text2 = Color(0xB3FFFFFF), accent = Color(0xFFC9B8FF), onAccent = Color(0xFF14121F), rec = Color(0xFFFF3B4F),
        ctrl = Color(0x57282434), ctrlLine = Color(0x52FFFFFF), sel = Color(0x3DFFFFFF), onSel = Color.White, glass = true,
        radius = 999, frameRadius = 26, blurBg = true, numFont = Fonts.inter, labelFont = Fonts.inter, bodyFont = Fonts.inter,
        params = ParamSkin.SEGMENTED, shutter = ShutterSkin.GLASS, icons = IconSkin.GLASS,
    )
    val MONOLITO = ThemeSpec(
        Visual.MONOLITO, light = true, bg = Color(0xFFECEAE4), surface = Color(0xFFF7F6F2), surfaceHi = Color(0xFFE1DED6), divider = Color(0xFFCFCCC4),
        text = Color(0xFF121212), text2 = Color(0xFF6B6862), accent = Color(0xFFF0442E), onAccent = Color.White, rec = Color(0xFFF0442E),
        ctrl = Color(0x00FFFFFF), ctrlLine = Color(0xFF121212), sel = Color(0xFF121212), onSel = Color(0xFFECEAE4),
        radius = 999, frameRadius = 22, numFont = Fonts.grotesk, labelFont = Fonts.grotesk, bodyFont = Fonts.grotesk, capsLabels = true,
        numWeight = FontWeight.Medium, params = ParamSkin.INVERT, shutter = ShutterSkin.DISC, icons = IconSkin.OUTLINE,
    )
    val NOTURNO = ThemeSpec(
        Visual.NOTURNO, bg = Color(0xFF04080B), surface = Color(0xFF0B1418), surfaceHi = Color(0xFF13222A), divider = Color(0x407CF3FF),
        text = Color(0xFF7CF3FF), text2 = Color(0xA67CF3FF), accent = Color(0xFF7CF3FF), onAccent = Color(0xFF04080B), rec = Color(0xFFFF4F5E),
        ctrl = Color(0x8C04080B), ctrlLine = Color(0x667CF3FF), sel = Color(0x267CF3FF), onSel = Color(0xFF7CF3FF),
        radius = 4, frameRadius = 0, overlay = true, numFont = Fonts.chakra, labelFont = Fonts.chakra, bodyFont = Fonts.chakra, capsLabels = true,
        params = ParamSkin.HUD, shutter = ShutterSkin.SEGMENTED, icons = IconSkin.HUD,
    )
    val ANALOGICO = ThemeSpec(
        Visual.ANALOGICO, bg = Color(0xFF1A1A1C), surface = Color(0xFF222225), surfaceHi = Color(0xFF2C2C30), divider = Color(0xFF34343A),
        text = Color(0xFFF2F0EA), text2 = Color(0xFF8C8A84), accent = Color(0xFFFFB547), onAccent = Color(0xFF1A1A1C), rec = Color(0xFFD2321F),
        ctrl = Color(0xFF242427), ctrlLine = Color(0x14FFFFFF), sel = Color(0xFF0F0F10), onSel = Color(0xFFFFB547),
        radius = 6, frameRadius = 12, numFont = Fonts.plexMono, labelFont = Fonts.plexCond, bodyFont = Fonts.plexCond, capsLabels = true,
        numWeight = FontWeight.Medium, params = ParamSkin.KNOBS, shutter = ShutterSkin.HARDWARE, icons = IconSkin.RAISED,
    )
    val AMBAR = ThemeSpec(
        Visual.AMBAR, bg = Color(0xFF0B0A09), surface = Color(0xFF17140F), surfaceHi = Color(0xFF241F18), divider = Color(0x26FFECD2),
        text = Color(0xFFF4EDE3), text2 = Color(0xFFA89A89), accent = Color(0xFFE8A54B), onAccent = Color(0xFF1A130B), rec = Color(0xFFE4483F),
        ctrl = Color(0x80141210), ctrlLine = Color(0x1AFFECD2), sel = Color(0xFFE8A54B), onSel = Color(0xFF1A130B),
        radius = 999, frameRadius = 28, numFont = Fonts.fraunces, labelFont = Fonts.inter, bodyFont = Fonts.inter, capsLabels = true,
        numWeight = FontWeight.Light, params = ParamSkin.SERIF, shutter = ShutterSkin.GLOW, icons = IconSkin.SOFT,
    )

    fun of(v: Visual) = when (v) {
        Visual.INSTRUMENTO -> INSTRUMENTO; Visual.AURORA -> AURORA; Visual.MONOLITO -> MONOLITO
        Visual.NOTURNO -> NOTURNO; Visual.ANALOGICO -> ANALOGICO; Visual.AMBAR -> AMBAR
    }
}

val LocalSpec = staticCompositionLocalOf { Themes.INSTRUMENTO }
