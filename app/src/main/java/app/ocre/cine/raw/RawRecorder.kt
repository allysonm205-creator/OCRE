package app.ocre.cine.raw

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.Size
import android.view.Surface
import app.ocre.cine.camera.CameraInfo
import app.ocre.cine.storage.StorageTarget
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

enum class RawCrop(val label: String) {
    OPEN_GATE("Sensor inteiro (open gate)"),
    WIDE("Largura total 16:9"),
    UHD("Recorte 3840×2160"),
    BIN_169("Binning 2×2 16:9"),
    BIN_FULL("Binning 2×2 sensor inteiro");

    companion object {
        /** Só os enquadramentos que fazem sentido para este sensor (sem duplicados nem maiores que ele). */
        fun availableFor(sensor: Size): List<RawCrop> {
            val seen = HashSet<String>()
            return entries.filter { c ->
                if (c == UHD && (sensor.width <= 3840 || sensor.height <= 2160)) return@filter false
                val p = RawPlan(sensor, c, 12, 24)
                seen.add("${p.outW}x${p.outH}x${p.mode}")
            }
        }
        fun coerce(c: RawCrop, sensor: Size) = availableFor(sensor).let { if (c in it) c else it.first() }
    }
}

/** Geometria e taxa de dados de uma configuração RAW. */
data class RawPlan(val sensor: Size, val crop: RawCrop, val bits: Int, val fps: Int) {
    private fun ev(v: Int) = v and 1.inv()
    val outW: Int; val outH: Int; val cropX: Int; val cropY: Int; val mode: Int
    init {
        val w = sensor.width; val h = sensor.height
        when (crop) {
            RawCrop.OPEN_GATE -> { outW = ev(w); outH = ev(h); cropX = 0; cropY = 0 }
            RawCrop.WIDE -> { outW = ev(w); outH = ev(minOf(h, w * 9 / 16)); cropX = 0; cropY = ev((h - outH) / 2) }
            RawCrop.UHD -> { outW = ev(minOf(3840, w)); outH = ev(minOf(2160, h)); cropX = ev((w - outW) / 2); cropY = ev((h - outH) / 2) }
            RawCrop.BIN_FULL -> { outW = (w / 4) * 2; outH = (h / 4) * 2; cropX = ev((w - outW * 2) / 2); cropY = ev((h - outH * 2) / 2) }
            RawCrop.BIN_169 -> { outW = (w / 4) * 2; outH = ev(minOf(h / 2, outW * 9 / 16)); cropX = ev((w - outW * 2) / 2); cropY = ev((h - outH * 2) / 2) }
        }
        val bin = crop == RawCrop.BIN_169 || crop == RawCrop.BIN_FULL
        mode = when { bits == 16 && bin -> 18; bits == 16 -> 16; bin -> 2; else -> 12 }
    }
    val frameBytes: Long get() = outW.toLong() * outH * bits / 8
    val mbPerSec: Double get() = frameBytes * fps / 1e6
    val label get() = "${outW}×${outH} · $bits bits · $fps fps"
}

/**
 * Gravação RAW contínua: cada quadro do sensor vira um DNG (sequência CinemaDNG) + áudio WAV.
 * Fila em memória absorve variações de velocidade do armazenamento; se encher, o quadro é descartado e contado.
 */
class RawRecorder(private val info: CameraInfo, val plan: RawPlan) {
    private val thread = HandlerThread("OcreRaw").apply { start() }
    private val handler = Handler(thread.looper)
    val reader: ImageReader = ImageReader.newInstance(plan.sensor.width, plan.sensor.height, ImageFormat.RAW_SENSOR, 8)
    val surface: Surface get() = reader.surface

    private class Frame(val index: Long, val ts: Long, val buf: ByteBuffer, val size: Int)

    /** Até 700 MB de fila, mas nunca mais que 35% da memória livre do aparelho (o S23 tinha 2,7 GB livres). */
    private val poolCount = run {
        val avail = NativeRaw.memAvailable().takeIf { it > 0 } ?: 1_500_000_000L
        (minOf(700_000_000L, (avail * 0.35).toLong()) / plan.frameBytes).toInt().coerceIn(6, 64)
    }
    private val allBuffers = ArrayList<ByteBuffer>()
    private val pool = ArrayBlockingQueue<ByteBuffer>(poolCount)
    private val queue = LinkedBlockingQueue<Frame>()
    private val results = ConcurrentHashMap<Long, TotalCaptureResult>()
    @Volatile private var lastResult: TotalCaptureResult? = null

    @Volatile var recording = false; private set
    private var clipDir: StorageTarget? = null
    private var clipName = ""
    private var writers = emptyList<Thread>()
    private val frameIdx = AtomicLong(0)
    val written = AtomicLong(0)
    val dropped = AtomicLong(0)
    val bytes = AtomicLong(0)
    private var startNs = 0L
    private var audio: WavRecorder? = null
    private val shift = when {
        info.whiteLevel <= 1023 -> 2
        info.whiteLevel <= 4095 -> 0
        info.whiteLevel <= 16383 -> -2
        else -> -4
    }
    private fun sh12(v: Int) = if (shift >= 0) v shl shift else v shr -shift

    init {
        repeat(poolCount) {
            val b = NativeRaw.alloc(plan.frameBytes) ?: return@repeat
            b.order(ByteOrder.LITTLE_ENDIAN); allBuffers += b; pool.add(b)
        }
        if (allBuffers.size < 4) { allBuffers.forEach { NativeRaw.free(it) }; reader.close(); thread.quitSafely(); error("Memória insuficiente para o RAW") }
        reader.setOnImageAvailableListener({ r -> onImage(r) }, handler)
        Log.i(TAG, "RAW ${plan.label}, fila de ${allBuffers.size} quadros")
    }

    fun onResult(r: TotalCaptureResult) {
        lastResult = r
        if (recording) r.get(CaptureResult.SENSOR_TIMESTAMP)?.let { results[it] = r }
    }

    private fun onImage(r: ImageReader) {
        val img = r.acquireNextImage() ?: return
        try {
            if (!recording) return
            val buf = pool.poll()
            if (buf == null) { dropped.incrementAndGet(); results.remove(img.timestamp); return }
            var queued = false
            try {
                val plane = img.planes[0]
                buf.clear()
                val n = NativeRaw.pack(plane.buffer, plane.rowStride, plan.cropX, plan.cropY, plan.outW, plan.outH, plan.mode, shift, buf)
                if (n > 0) { queue.put(Frame(frameIdx.getAndIncrement(), img.timestamp, buf, n)); queued = true }
                else dropped.incrementAndGet()
            } finally {
                if (!queued) { buf.clear(); pool.offer(buf) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "onImage", e)
        } finally {
            img.close()
        }
    }

    fun start(target: StorageTarget, withAudio: Boolean, displayRotationDeg: Int = 90): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        clipName = "OCRE_RAW_$stamp"
        clipDir = target.mkdir(clipName)
        frameIdx.set(0); written.set(0); dropped.set(0); bytes.set(0); audioFailed = false
        results.clear()
        startNs = System.nanoTime()
        val clip = clipInfo(displayRotationDeg)
        // antes dos gravadores: com a fila vazia e recording = false, eles encerrariam na hora
        recording = true
        writers = List(3) { i -> thread(name = "OcreRawWriter$i") { writeLoop(clip) } }
        if (withAudio) audio = WavRecorder(clipDir!!, "$clipName.wav").also { it.start() }
        return clipName
    }

    /** Rotação para o quadro ficar em pé: sensor ± rotação física do aparelho (mesma regra do JPEG no Camera2). */
    private fun orientationTag(displayRotationDeg: Int): Int {
        // fórmula do Camera2/CameraX: rotação horária que deixa o quadro do sensor em pé.
        // A versão anterior usava a rotação física invertida e marcava os DNGs do S23 girados 180°.
        val sensor = info.chars.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val deg = if (info.facingBack || info.facingExternal) (sensor - displayRotationDeg + 360) % 360 else (sensor + displayRotationDeg) % 360
        return when (deg) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
    }

    private fun clipInfo(displayRotationDeg: Int) = DngClipInfo(
        width = plan.outW, height = plan.outH, bits = if (plan.bits == 16) 16 else 12,
        cfaPattern = DngWriter.cfaFor(info.cfa),
        whiteLevel = if (plan.bits == 16) info.whiteLevel else sh12(info.whiteLevel).coerceAtMost(4095),
        make = Build.MANUFACTURER, model = Build.MODEL,
        colorMatrix1 = info.colorTransform1, colorMatrix2 = info.colorTransform2,
        forward1 = info.forward1, forward2 = info.forward2,
        illuminant1 = info.illuminant1, illuminant2 = info.illuminant2,
        fps = plan.fps,
        orientation = orientationTag(displayRotationDeg),
    )

    private fun writeLoop(clip: DngClipInfo) {
        while (true) {
            val f = queue.poll(200, TimeUnit.MILLISECONDS)
            if (f == null) { if (!recording) return else continue }
            try {
                // espera curta pelo resultado de captura correspondente (nível de preto e balanço deste quadro)
                var res = results.remove(f.ts)
                var waited = 0
                while (res == null && waited < 60) { Thread.sleep(5); waited += 5; res = results.remove(f.ts) }
                res = res ?: lastResult
                // resultados de quadros descartados nunca são lidos: limpa os com mais de 2 s
                results.keys.removeIf { it < f.ts - 2_000_000_000L }
                val black = blackLevels(res)
                val neutral = res?.get(CaptureResult.COLOR_CORRECTION_GAINS)
                    ?.takeIf { it.red > 0f && it.blue > 0f && it.greenEven + it.greenOdd > 0f }?.let {
                    floatArrayOf(1f / it.red, 1f / ((it.greenEven + it.greenOdd) / 2), 1f / it.blue)
                        .let { a -> val g = a[1]; floatArrayOf(a[0] / g, 1f, a[2] / g) }
                } ?: floatArrayOf(0.5f, 1f, 0.5f)
                val header = DngWriter.header(clip, f.size, black, neutral, f.index)
                val name = "%s_%06d.dng".format(clipName, f.index)
                val pfd = clipDir!!.create(name, "image/x-adobe-dng")
                ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel.use { ch ->
                    ch.write(ByteBuffer.wrap(header))
                    f.buf.position(0); f.buf.limit(f.size)
                    while (f.buf.hasRemaining()) ch.write(f.buf)
                }
                written.incrementAndGet()
                bytes.addAndGet(header.size.toLong() + f.size)
            } catch (e: Exception) {
                Log.e(TAG, "falha ao escrever quadro ${f.index}", e)
                dropped.incrementAndGet()
            } finally {
                f.buf.clear()
                pool.offer(f.buf)
            }
        }
    }

    private fun blackLevels(res: TotalCaptureResult?): IntArray {
        val dyn = res?.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL)
        fun sh(v: Int) = if (plan.bits == 16) v else sh12(v)
        if (dyn != null && dyn.size >= 4) return IntArray(4) { sh(dyn[it].toInt()) }
        val p = info.blackPattern ?: return IntArray(4) { sh(64) }
        return intArrayOf(p.getOffsetForIndex(0, 0), p.getOffsetForIndex(1, 0), p.getOffsetForIndex(0, 1), p.getOffsetForIndex(1, 1)).map { sh(it) }.toIntArray()
    }

    val queueDepth get() = queue.size
    val queueCapacity get() = poolCount
    val elapsedSec get() = if (startNs == 0L) 0.0 else (System.nanoTime() - startNs) / 1e9
    val audioLevelDb get() = audio?.levelDb ?: -90f
    /** O WAV desta gravação falhou (microfone negado ou ocupado). */
    @Volatile var audioFailed = false; private set

    /** Para de aceitar quadros e espera a fila ir toda para o disco. Bloqueia: chamar fora da thread principal. */
    fun stop() {
        recording = false
        // sem limite curto: um SSD lento pode levar bem mais de 15 s para esvaziar centenas de MB
        writers.forEach { it.join(120_000) }
        audio?.let { it.stop(); audioFailed = it.failed }; audio = null
    }

    fun release() {
        if (recording) stop()
        reader.setOnImageAvailableListener(null, null)
        // fecha o leitor na própria thread dele, depois de qualquer onImage em andamento
        handler.post { runCatching { reader.close() } }
        thread.quitSafely()
        thread.join(3_000)
        // só devolve a memória nativa quando ninguém mais pode tocar nela; se algo travou, prefere vazar a travar o app
        if (thread.isAlive || writers.any { it.isAlive }) { Log.e(TAG, "RAW: threads ainda ativas, memória não liberada"); return }
        pool.clear(); allBuffers.forEach { NativeRaw.free(it) }; allBuffers.clear()
    }

    companion object { const val TAG = "OcreRaw" }
}

/** Áudio sem compressão (WAV 48 kHz 16 bits estéreo) para acompanhar a sequência RAW. */
class WavRecorder(private val dir: StorageTarget, private val name: String) {
    @Volatile var levelDb = -90f; private set
    @Volatile private var running = true
    private var t: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        t = thread(name = "OcreWav") { try { record() } catch (e: Exception) { Log.e(RawRecorder.TAG, "WAV", e); failed = true } }
    }
    /** O áudio falhou (microfone negado ou ocupado, destino sem acesso): o RAW continua, só sem som. */
    @Volatile var failed = false; private set

    @SuppressLint("MissingPermission")
    private fun record() {
            val rate = 48000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val ar = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
            if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); error("microfone indisponível") }
            val pfd = try { dir.create(name, "audio/wav") } catch (e: Exception) { ar.release(); throw e }
            ParcelFileDescriptor.AutoCloseOutputStream(pfd).channel.use { ch ->
                // provisório "tamanho desconhecido" (0xFFFFFFFF, como em WAV de streaming), trocado pelo real no fim
                ch.write(ByteBuffer.wrap(header(0xFFFFFFFFL - 36)))
                val buf = ByteBuffer.allocateDirect(8192).order(ByteOrder.LITTLE_ENDIAN)
                var total = 0L
                ar.startRecording()
                while (running) {
                    buf.clear()
                    val n = ar.read(buf, buf.capacity())
                    if (n > 0) {
                        var peak = 0
                        for (i in 0 until n / 2) peak = maxOf(peak, kotlin.math.abs(buf.getShort(i * 2).toInt()))
                        levelDb = if (peak == 0) -90f else (20 * kotlin.math.log10(peak / 32768.0)).toFloat()
                        buf.limit(n); buf.position(0)
                        while (buf.hasRemaining()) ch.write(buf)
                        total += n
                    }
                }
                ar.stop(); ar.release()
                // cabeçalho com o tamanho real; destinos que não deixam voltar ao início ficam com o provisório
                try { ch.position(0); ch.write(ByteBuffer.wrap(header(total))) }
                catch (e: Exception) { Log.w(RawRecorder.TAG, "WAV: cabeçalho final não gravado", e) }
            }
    }

    private fun header(dataLen: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt((36 + dataLen).toInt()); put("WAVE".toByteArray())
        put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(48000); putInt(48000 * 4); putShort(4); putShort(16)
        put("data".toByteArray()); putInt(dataLen.toInt())
    }.array()

    fun stop() { running = false; t?.join(3000) }
}
