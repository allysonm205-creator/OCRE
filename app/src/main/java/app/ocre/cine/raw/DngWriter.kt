package app.ocre.cine.raw

import android.hardware.camera2.params.ColorSpaceTransform
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Metadados fixos de um clipe CinemaDNG. */
data class DngClipInfo(
    val width: Int, val height: Int, val bits: Int,
    val cfaPattern: ByteArray, val whiteLevel: Int,
    val make: String, val model: String,
    val colorMatrix1: ColorSpaceTransform?, val colorMatrix2: ColorSpaceTransform?,
    val forward1: ColorSpaceTransform?, val forward2: ColorSpaceTransform?,
    val illuminant1: Int, val illuminant2: Int,
    val fps: Int,
    /** Valor TIFF de orientação (1 = normal, 3 = 180°, 6 = 90° horário, 8 = 90° anti-horário). */
    val orientation: Int = 1,
)

/**
 * Escreve o cabeçalho TIFF/DNG (1 quadro = 1 arquivo, padrão CinemaDNG lido por DaVinci Resolve,
 * Premiere com plugin, Lightroom, RawTherapee etc).
 */
object DngWriter {
    private class Entry(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

    private const val BYTE = 1; private const val ASCII = 2; private const val SHORT = 3; private const val LONG = 4
    private const val RATIONAL = 5; private const val SRATIONAL = 10

    fun header(c: DngClipInfo, imageBytes: Int, black: IntArray, neutral: FloatArray, frameIndex: Long): ByteArray {
        val e = ArrayList<Entry>()
        fun shorts(vararg v: Int) = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putShort(it.toShort()) } }.array()
        fun longs(vararg v: Int) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()
        fun ascii(s: String) = (s + "\u0000").toByteArray(Charsets.US_ASCII)
        fun srat(vals: DoubleArray) = ByteBuffer.allocate(vals.size * 8).order(ByteOrder.LITTLE_ENDIAN).apply {
            vals.forEach { putInt((it * 10000).roundToInt()); putInt(10000) }
        }.array()
        fun rat(vals: DoubleArray) = srat(vals)
        fun matrix(m: ColorSpaceTransform) = DoubleArray(9) { i -> m.getElement(i % 3, i / 3).toDouble() }

        e += Entry(254, LONG, 1, longs(0))
        e += Entry(256, LONG, 1, longs(c.width))
        e += Entry(257, LONG, 1, longs(c.height))
        e += Entry(258, SHORT, 1, shorts(c.bits))
        e += Entry(259, SHORT, 1, shorts(1))
        e += Entry(262, SHORT, 1, shorts(32803))
        e += Entry(271, ASCII, ascii(c.make).size, ascii(c.make))
        e += Entry(272, ASCII, ascii(c.model).size, ascii(c.model))
        e += Entry(273, LONG, 1, longs(0)) // offset preenchido abaixo
        e += Entry(274, SHORT, 1, shorts(c.orientation))
        e += Entry(277, SHORT, 1, shorts(1))
        e += Entry(278, LONG, 1, longs(c.height))
        e += Entry(279, LONG, 1, longs(imageBytes))
        e += Entry(284, SHORT, 1, shorts(1))
        e += Entry(305, ASCII, ascii("OCRE").size, ascii("OCRE"))
        e += Entry(33421, SHORT, 2, shorts(2, 2))
        e += Entry(33422, BYTE, 4, c.cfaPattern)
        e += Entry(50706, BYTE, 4, byteArrayOf(1, 4, 0, 0))
        e += Entry(50707, BYTE, 4, byteArrayOf(1, 1, 0, 0))
        val ucm = "${c.make} ${c.model}"
        e += Entry(50708, ASCII, ascii(ucm).size, ascii(ucm))
        e += Entry(50713, SHORT, 2, shorts(2, 2))
        e += Entry(50714, LONG, 4, longs(*black))
        e += Entry(50717, LONG, 1, longs(c.whiteLevel))
        c.colorMatrix1?.let { e += Entry(50721, SRATIONAL, 9, srat(matrix(it))) }
        c.colorMatrix2?.let { e += Entry(50722, SRATIONAL, 9, srat(matrix(it))) }
        e += Entry(50728, RATIONAL, 3, rat(neutral.map { it.toDouble() }.toDoubleArray()))
        e += Entry(50778, SHORT, 1, shorts(c.illuminant1))
        if (c.colorMatrix2 != null) e += Entry(50779, SHORT, 1, shorts(c.illuminant2))
        c.forward1?.let { e += Entry(50964, SRATIONAL, 9, srat(matrix(it))) }
        c.forward2?.let { e += Entry(50965, SRATIONAL, 9, srat(matrix(it))) }
        e += Entry(51043, BYTE, 8, timecode(frameIndex, c.fps))
        e += Entry(51044, SRATIONAL, 1, srat(doubleArrayOf(c.fps.toDouble())))
        e.sortBy { it.tag }

        // Layout: cabeçalho(8) + IFD + dados extras + imagem
        val ifdSize = 2 + e.size * 12 + 4
        var extraOff = 8 + ifdSize
        val extra = ByteArrayOutputStream()
        val offsets = IntArray(e.size)
        e.forEachIndexed { i, en ->
            if (en.data.size > 4) {
                offsets[i] = extraOff + extra.size()
                extra.write(en.data)
                if (extra.size() % 2 == 1) extra.write(0)
            }
        }
        var imageOffset = 8 + ifdSize + extra.size()
        val pad = (16 - imageOffset % 16) % 16
        imageOffset += pad

        val out = ByteBuffer.allocate(imageOffset).order(ByteOrder.LITTLE_ENDIAN)
        out.put('I'.code.toByte()); out.put('I'.code.toByte()); out.putShort(42); out.putInt(8)
        out.putShort(e.size.toShort())
        e.forEachIndexed { i, en ->
            out.putShort(en.tag.toShort()); out.putShort(en.type.toShort()); out.putInt(en.count)
            if (en.tag == 273) out.putInt(imageOffset)
            else if (en.data.size > 4) out.putInt(offsets[i])
            else { val b = ByteArray(4); System.arraycopy(en.data, 0, b, 0, en.data.size); out.put(b) }
        }
        out.putInt(0)
        out.put(extra.toByteArray())
        while (out.position() < imageOffset) out.put(0)
        return out.array()
    }

    private fun bcd(v: Int) = (((v / 10) shl 4) or (v % 10)).toByte()

    private fun timecode(frame: Long, fps: Int): ByteArray {
        val f = (frame % fps).toInt()
        val totalS = frame / fps
        return byteArrayOf(bcd(f), bcd((totalS % 60).toInt()), bcd(((totalS / 60) % 60).toInt()), bcd(((totalS / 3600) % 24).toInt()), 0, 0, 0, 0)
    }

    fun cfaFor(arrangement: Int): ByteArray = when (arrangement) {
        0 -> byteArrayOf(0, 1, 1, 2)
        1 -> byteArrayOf(1, 0, 2, 1)
        2 -> byteArrayOf(1, 2, 0, 1)
        3 -> byteArrayOf(2, 1, 1, 0)
        else -> byteArrayOf(0, 1, 1, 2)
    }
}
