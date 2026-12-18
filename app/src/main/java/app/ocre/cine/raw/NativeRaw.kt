package app.ocre.cine.raw

import java.nio.ByteBuffer

object NativeRaw {
    init { System.loadLibrary("ocreraw") }

    /**
     * @param mode 12 = recorte 12 bits, 2 = binning 2x2 em 12 bits, 16 = recorte 16 bits
     * @param shift deslocamento para levar o nível de branco do sensor a 12 bits (0 para sensores de 12 bits)
     * @return bytes escritos em dst
     */
    @JvmStatic external fun pack(src: ByteBuffer, stride: Int, cropX: Int, cropY: Int, outW: Int, outH: Int,
                                 mode: Int, shift: Int, dst: ByteBuffer): Int

    /** Bloco de memória nativa (fora do limite do heap Java); null se faltar memória. Liberar com [free]. */
    @JvmStatic external fun alloc(size: Long): ByteBuffer?
    @JvmStatic external fun free(buf: ByteBuffer)
    /** Handle de um EGLContext criado com EGL_NO_CONFIG_KHR (0 se o driver não aceitar). */
    @JvmStatic external fun eglNoConfigContext(): Long

    /** MemAvailable do sistema, em bytes (0 se não der para ler). */
    fun memAvailable(): Long = runCatching {
        java.io.File("/proc/meminfo").readLines().first { it.startsWith("MemAvailable") }
            .filter { it.isDigit() }.toLong() * 1024
    }.getOrDefault(0L)
}
