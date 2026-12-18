package app.ocre.cine.color

import app.ocre.cine.storage.StorageTarget
import android.os.ParcelFileDescriptor
import java.util.Locale

/**
 * Gera LUTs .cube (33³) de conversão "log -> Rec.709" para cada curva, com o mesmo tone map do monitor.
 * Assim o que se vê no "view assist" é exatamente o que a LUT entrega no editor.
 */
object LutExporter {
    fun cube(curve: LogCurve, gamut: Gamut, size: Int = 33): String {
        // tabela inversa (código -> linear) amostrada uma vez, depois interpolada
        val n = 4096
        val inv = DoubleArray(n) { curve.decode(it / (n - 1.0)) }
        fun dec(v: Double): Double {
            val p = (v.coerceIn(0.0, 1.0)) * (n - 1)
            val i = p.toInt().coerceAtMost(n - 2)
            val f = p - i
            return inv[i] * (1 - f) + inv[i + 1] * f
        }
        val m = Mat.convert(gamut, Gamut.REC709)
        val sb = StringBuilder()
        sb.append("TITLE \"OCRE ${curve.label} para Rec.709\"\n")
        sb.append("# Gerado pelo app OCRE. Entrada: ${curve.label} / ${gamut.label}. Saida: Rec.709 (OETF BT.709)\n")
        sb.append("LUT_3D_SIZE $size\n")
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val lin = doubleArrayOf(dec(r / (size - 1.0)), dec(g / (size - 1.0)), dec(b / (size - 1.0)))
            val o = Mat.mulVec(m, lin).map { rec709Oetf(ToneMap.apply(it.coerceAtLeast(0.0))) }
            sb.append(String.format(Locale.US, "%.6f %.6f %.6f\n", o[0], o[1], o[2]))
        }
        return sb.toString()
    }

    /** Escreve todas as LUTs numa pasta "OCRE_LUTs". Retorna quantos arquivos. */
    fun exportAll(target: StorageTarget, onProgress: (Float) -> Unit = {}): Int {
        val dir = target.mkdir("OCRE_LUTs")
        val curves = LogCurve.entries.filter { it.isLog }
        curves.forEachIndexed { i, c ->
            val name = "OCRE_${c.short}_para_Rec709.cube"
            val pfd = dir.create(name, "application/octet-stream")
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { it.write(cube(c, c.gamut).toByteArray()) }
            onProgress((i + 1f) / curves.size)
        }
        return curves.size
    }
}
