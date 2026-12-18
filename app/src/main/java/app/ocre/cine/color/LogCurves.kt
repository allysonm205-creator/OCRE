package app.ocre.cine.color

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow

/**
 * Curvas de transferência log e gamuts.
 *
 * Todas as fórmulas vêm das especificações técnicas publicadas pelos próprios fabricantes
 * (white papers públicos) e são as mesmas usadas por DaVinci Resolve, OpenColorIO e colour-science.
 * Entrada = luz de cena linear em "reflectância" (0.18 = cinza médio).
 * Saída = valor de código normalizado (0..1, escala completa de 10 bits / 1023).
 *
 * Os nomes das curvas são usados só para indicar compatibilidade (qual transformação usar no editor);
 * o app não é afiliado a nenhum desses fabricantes.
 */
enum class Gamut(val label: String, val r: DoubleArray, val g: DoubleArray, val b: DoubleArray) {
    REC709("Rec.709", d(0.640, 0.330), d(0.300, 0.600), d(0.150, 0.060)),
    REC2020("Rec.2020", d(0.708, 0.292), d(0.170, 0.797), d(0.131, 0.046)),
    S_GAMUT3("S-Gamut3", d(0.730, 0.280), d(0.140, 0.855), d(0.100, -0.050)),
    S_GAMUT3_CINE("S-Gamut3.Cine", d(0.766, 0.275), d(0.225, 0.800), d(0.089, -0.087)),
    AWG3("ARRI Wide Gamut 3", d(0.6840, 0.3130), d(0.2210, 0.8480), d(0.0861, -0.1020)),
    AWG4("ARRI Wide Gamut 4", d(0.7347, 0.2653), d(0.1424, 0.8576), d(0.0991, -0.0308)),
    V_GAMUT("V-Gamut", d(0.730, 0.280), d(0.165, 0.840), d(0.100, -0.030)),
    CINEMA_GAMUT("Cinema Gamut", d(0.740, 0.270), d(0.170, 1.140), d(0.080, -0.100)),
    RWG("REDWideGamutRGB", d(0.780308, 0.304253), d(0.121595, 1.493994), d(0.095612, -0.084589)),
    BMD_WG5("Blackmagic Wide Gamut", d(0.7177215, 0.3171181), d(0.2280410, 0.8615690), d(0.1005841, -0.0820452)),
    DWG("DaVinci Wide Gamut", d(0.8000, 0.3130), d(0.1682, 0.9877), d(0.0790, -0.1155)),
    D_GAMUT("D-Gamut", d(0.71, 0.31), d(0.21, 0.88), d(0.09, -0.08));

    /** Matriz RGB(deste gamut) -> XYZ, branco D65. */
    fun toXyz(): Array<DoubleArray> = Mat.rgbToXyz(r, g, b, D65)
}

private fun d(x: Double, y: Double) = doubleArrayOf(x, y)
val D65 = doubleArrayOf(0.3127, 0.3290)

enum class LogCurve(val label: String, val short: String, val gamut: Gamut, val note: String) {
    OCRE_LOG("OCRE Log", "OCRE", Gamut.REC2020, "Curva própria do app, otimizada para a faixa do sensor do celular"),
    SLOG3_CINE("S-Log3 / S-Gamut3.Cine", "SL3C", Gamut.S_GAMUT3_CINE, "Padrão Sony"),
    SLOG3("S-Log3 / S-Gamut3", "SL3", Gamut.S_GAMUT3, "Padrão Sony"),
    SLOG2("S-Log2 / S-Gamut", "SL2", Gamut.S_GAMUT3, "Padrão Sony (geração anterior)"),
    LOGC3("LogC3 (EI 800) / AWG3", "LC3", Gamut.AWG3, "Padrão ARRI ALEXA clássico"),
    LOGC4("LogC4 / AWG4", "LC4", Gamut.AWG4, "Padrão ARRI ALEXA 35"),
    VLOG("V-Log / V-Gamut", "VLOG", Gamut.V_GAMUT, "Padrão Panasonic"),
    CLOG3("Canon Log 3 / Cinema Gamut", "CL3", Gamut.CINEMA_GAMUT, "Padrão Canon"),
    FLOG("F-Log / F-Gamut", "FLOG", Gamut.REC2020, "Padrão Fujifilm"),
    FLOG2("F-Log2 / F-Gamut", "FLG2", Gamut.REC2020, "Padrão Fujifilm (mais latitude)"),
    LOG3G10("Log3G10 / REDWideGamutRGB", "L3G10", Gamut.RWG, "Padrão RED IPP2"),
    BMDFILM5("Blackmagic Film Gen 5", "BMD5", Gamut.BMD_WG5, "Padrão Blackmagic"),
    DAVINCI_INT("DaVinci Intermediate / DWG", "DI", Gamut.DWG, "Espaço de trabalho do Resolve"),
    DLOG("D-Log / D-Gamut", "DLOG", Gamut.D_GAMUT, "Padrão DJI"),
    HLG("HLG (HDR nativo)", "HLG", Gamut.REC2020, "Sem log: grava o HLG da câmera, toca como HDR"),
    REC709("Rec.709 padrão", "709", Gamut.REC709, "Sem log: imagem pronta para assistir");

    val isLog get() = this != HLG && this != REC709
    val glId get() = ordinal

    /** Codifica luz linear (reflectância) para o valor de código desta curva. */
    fun encode(x: Double): Double = when (this) {
        OCRE_LOG -> OcreLog.encode(x)
        SLOG3_CINE, SLOG3 -> if (x >= 0.01125) (420.0 + log10((x + 0.01) / (0.18 + 0.01)) * 261.5) / 1023.0
        else (x * (171.2102946929 - 95.0) / 0.01125 + 95.0) / 1023.0
        SLOG2 -> {
            val t = 155.0 * (x / 0.9) / 219.0
            val ire = if (t >= 0) 0.432699 * log10(t + 0.037584) + 0.616596 + 0.03 else t * 3.53881278538813 + 0.030001222851889303
            legalToFull(ire)
        }
        LOGC3 -> if (x > 0.010591) 0.247190 * log10(5.555556 * x + 0.052272) + 0.385537 else 5.367655 * x + 0.092809
        LOGC4 -> LogC4.encode(x)
        VLOG -> if (x < 0.01) 5.6 * x + 0.125 else 0.241514 * log10(x + 0.00873) + 0.598206
        CLOG3 -> {
            val t = x / 0.9
            val ire = when {
                // limites na entrada (±0,014); ±0,097465473 e 0,15277891 são os limites na saída (decodificação)
                t < -0.014 -> -0.36726845 * log10(-14.98325 * t + 1) + 0.12783901
                t <= 0.014 -> 1.9754798 * t + 0.12512219
                else -> 0.36726845 * log10(14.98325 * t + 1) + 0.12240537
            }
            legalToFull(ire)
        }
        FLOG -> if (x >= 0.00089) 0.344676 * log10(0.555556 * x + 0.009468) + 0.790453 else 8.735631 * x + 0.092864
        FLOG2 -> if (x >= 0.000889) 0.245281 * log10(5.555556 * x + 0.064829) + 0.384316 else 8.799461 * x + 0.092864
        LOG3G10 -> {
            val t = x + 0.01
            if (t < 0) t * 15.1927 else 0.224282 * log10(t * 155.975327 + 1.0)
        }
        BMDFILM5 -> if (x < 0.005) 8.283605932402494 * x + 0.09246575342465753
        else 0.08692876065491224 * ln(x + 0.005494072432257808) + 0.5300133392291939
        DAVINCI_INT -> if (x <= 0.00262409) x * 10.44426855 else (log2(x + 0.0075) + 7.0) * 0.07329248
        DLOG -> if (x <= 0.0078) 6.025 * x + 0.0929 else 0.256663 * log10(x * 0.9892 + 0.0108) + 0.584555
        HLG -> Hlg.oetf(x / Hlg.REFL_SCALE)
        REC709 -> rec709Oetf(ToneMap.apply(x))
    }

    /** Inverso de [encode] (por busca binária: serve para qualquer curva, usado nas LUTs). */
    fun decode(y: Double): Double {
        var lo = -0.1; var hi = 1000.0
        repeat(80) {
            val mid = (lo + hi) / 2
            if (encode(mid) < y) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    companion object {
        fun legalToFull(ire: Double) = (64.0 + ire * 876.0) / 1023.0
    }
}

/** Curva própria: log2 com cinza 18% em ~42% e ~4.4 stops acima do cinza antes de saturar. */
object OcreLog {
    const val A = 0.126; const val B = 0.0285; const val C = 0.705
    fun encode(x: Double) = A * log2(max(x, -B + 1e-6) + B) + C
    fun decode(y: Double) = 2.0.pow((y - C) / A) - B
}

object LogC4 {
    private val a = (2.0.pow(18) - 16) / 117.45
    private val b = (1023.0 - 95.0) / 1023.0
    private val c = 95.0 / 1023.0
    private val s = (7 * ln(2.0) * 2.0.pow(7 - 14 * c / b)) / (a * b)
    private val t = (2.0.pow(14 * (-c / b) + 6) - 64) / a
    fun encode(x: Double) = if (x >= t) (log2(a * x + 64) - 6) / 14 * b + c else (x - t) / s
    val A get() = a; val B get() = b; val C get() = c; val S get() = s; val T get() = t
}

object Hlg {
    const val A = 0.17883277; const val B = 0.28466892; const val C = 0.55991073
    /** HLG 0.38 (cinza de referência BT.2408) -> reflectância 0.18 */
    const val REFL_SCALE = 3.74
    fun oetf(e: Double): Double { val v = max(e, 0.0); return if (v <= 1.0 / 12) kotlin.math.sqrt(3 * v) else A * ln(12 * v - B) + C }
    fun inverse(v: Double): Double = if (v <= 0.5) v * v / 3 else (kotlin.math.exp((v - C) / A) + B) / 12
}

/** Tone map neutro usado tanto na pré-visualização "view assist" quanto nas LUTs exportadas. */
object ToneMap {
    fun apply(x0: Double): Double {
        val x = max(0.0, x0 * 0.8)
        return ((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14)).coerceIn(0.0, 1.0)
    }
}

fun rec709Oetf(l: Double): Double = if (l < 0.018) 4.5 * l else 1.099 * l.pow(0.45) - 0.099

object Mat {
    fun rgbToXyz(r: DoubleArray, g: DoubleArray, b: DoubleArray, w: DoubleArray): Array<DoubleArray> {
        fun xyz(p: DoubleArray) = doubleArrayOf(p[0] / p[1], 1.0, (1 - p[0] - p[1]) / p[1])
        val xr = xyz(r); val xg = xyz(g); val xb = xyz(b); val xw = xyz(w)
        val m = arrayOf(
            doubleArrayOf(xr[0], xg[0], xb[0]),
            doubleArrayOf(xr[1], xg[1], xb[1]),
            doubleArrayOf(xr[2], xg[2], xb[2]),
        )
        val s = mulVec(inv(m), xw)
        return Array(3) { i -> DoubleArray(3) { j -> m[i][j] * s[j] } }
    }

    fun mul(a: Array<DoubleArray>, b: Array<DoubleArray>) =
        Array(3) { i -> DoubleArray(3) { j -> (0..2).sumOf { k -> a[i][k] * b[k][j] } } }

    fun mulVec(a: Array<DoubleArray>, v: DoubleArray) = DoubleArray(3) { i -> (0..2).sumOf { k -> a[i][k] * v[k] } }

    fun inv(m: Array<DoubleArray>): Array<DoubleArray> {
        val a = m[0][0]; val b = m[0][1]; val c = m[0][2]
        val d = m[1][0]; val e = m[1][1]; val f = m[1][2]
        val g = m[2][0]; val h = m[2][1]; val i = m[2][2]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        return arrayOf(
            doubleArrayOf((e * i - f * h) / det, (c * h - b * i) / det, (b * f - c * e) / det),
            doubleArrayOf((f * g - d * i) / det, (a * i - c * g) / det, (c * d - a * f) / det),
            doubleArrayOf((d * h - e * g) / det, (b * g - a * h) / det, (a * e - b * d) / det),
        )
    }

    /** Matriz de conversão entre gamuts (ambos D65). */
    fun convert(from: Gamut, to: Gamut) = mul(inv(to.toXyz()), from.toXyz())

    /** Coluna-maior para glUniformMatrix3fv. */
    fun toGl(m: Array<DoubleArray>) = FloatArray(9) { k -> m[k % 3][k / 3].toFloat() }
}
