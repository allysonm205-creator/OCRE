package app.ocre.cine.camera

import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import app.ocre.cine.color.Mat

/**
 * Balanço de branco em Kelvin real, calculado a partir das matrizes de calibração do próprio sensor
 * (o mesmo método do padrão DNG), em vez de presets fixos.
 */
object WhiteBalance {
    fun cctToXy(t0: Double): DoubleArray {
        val t = t0.coerceIn(1667.0, 25000.0)
        val x = if (t <= 4000) -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
        else -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        val y = when {
            t <= 2222 -> -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
            t <= 4000 -> -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }
        return doubleArrayOf(x, y)
    }

    fun illuminantCct(code: Int): Double = when (code) {
        17 -> 2856.0; 18 -> 4874.0; 19 -> 6774.0; 20 -> 5503.0; 21 -> 6504.0; 22 -> 7504.0; 23 -> 5003.0
        24 -> 3200.0; 1, 4, 9 -> 5500.0; 2 -> 4200.0; 3 -> 2850.0; 10 -> 6500.0; 11 -> 7500.0
        12 -> 6430.0; 13 -> 5000.0; 14 -> 4150.0; 15 -> 3525.0
        else -> 5000.0
    }

    private fun toMat(c: ColorSpaceTransform) = Array(3) { r -> DoubleArray(3) { col -> c.getElement(col, r).toDouble() } }

    fun gains(info: CameraInfo, kelvin: Int, tint: Int): RggbChannelVector {
        val cm1 = info.colorTransform1; val cm2 = info.colorTransform2
        if (cm1 == null) return fallback(kelvin, tint)
        val t1 = illuminantCct(info.illuminant1); val t2 = illuminantCct(info.illuminant2)
        val m = if (cm2 == null) toMat(cm1) else {
            val den = 1.0 / t1 - 1.0 / t2
            val w = if (kotlin.math.abs(den) < 1e-12) 1.0 else ((1.0 / kelvin - 1.0 / t2) / den).coerceIn(0.0, 1.0)
            val a = toMat(cm1); val b = toMat(cm2)
            Array(3) { i -> DoubleArray(3) { j -> a[i][j] * w + b[i][j] * (1 - w) } }
        }
        val xy = cctToXy(kelvin.toDouble())
        val xyz = doubleArrayOf(xy[0] / xy[1], 1.0, (1 - xy[0] - xy[1]) / xy[1])
        val n = Mat.mulVec(m, xyz)
        // matriz estranha (resposta nula ou negativa num canal): usa a aproximação sem perfil em vez de NaN/infinito
        if (n.any { !it.isFinite() || it <= 0.0 }) return fallback(kelvin, tint)
        var r = n[1] / n[0]; var b = n[1] / n[2]; var g = 1.0 - tint / 100.0
        val mn = minOf(r, g, b); r /= mn; g /= mn; b /= mn
        return RggbChannelVector(r.toFloat(), g.toFloat(), g.toFloat(), b.toFloat())
    }

    private fun fallback(k: Int, tint: Int): RggbChannelVector {
        val f = (k - 5500) / 3000f
        return RggbChannelVector((2.0f - f).coerceAtLeast(1f), 1f - tint / 100f, 1f - tint / 100f, (1.6f + f).coerceAtLeast(1f))
    }
}
