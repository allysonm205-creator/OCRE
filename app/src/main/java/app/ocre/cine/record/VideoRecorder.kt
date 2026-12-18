package app.ocre.cine.record

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.FileDescriptor
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

data class VideoConfig(
    val width: Int, val height: Int, val fps: Int,
    val bitrate: Int, val tenBit: Boolean, val hlgTag: Boolean,
    val audio: Boolean, val audioSource: Int = MediaRecorder.AudioSource.CAMCORDER,
    /** Câmera lenta: reproduzir a este fps (ex.: 120 gravado -> 30 na reprodução). 0 = tempo real. */
    val playbackFps: Int = 0,
    val realtimeClock: Boolean,
    /** Metadado de rotação do MP4 (0/90/180/270): vídeo gravado com o celular em pé abre em pé. */
    val rotationHint: Int = 0,
    /** Usar H.264 em vez de HEVC (mais compatível, até 220 Mb/s no S23, só 8 bits). */
    val preferAvc: Boolean = false,
)

/**
 * HEVC (Main10 quando possível) + AAC num MP4. Entrada de vídeo por superfície (o GL desenha nela).
 */
class VideoRecorder(private val cfg: VideoConfig, private val fd: FileDescriptor) {
    private val video: MediaCodec
    val inputSurface: Surface
    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setOrientationHint(cfg.rotationHint) }
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var vTrack = -1; private var aTrack = -1
    private var muxerStarted = false
    private val lock = Object()
    @Volatile private var running = true
    @Volatile var audioLevelDb: Float = -90f; private set
    @Volatile var bytesWritten = 0L; private set
    @Volatile var firstVideoPtsNs = -1L; private set
    /** Se o codificador falhar no meio da gravação, a mensagem fica aqui (o app não fecha). */
    @Volatile var failure: String? = null; private set
    /** Codec e taxa realmente usados (podem diferir do pedido se o codificador tiver limite). */
    var codecLabel = ""; private set
    private val slowFactor = if (cfg.playbackFps > 0) cfg.fps.toDouble() / cfg.playbackFps else 1.0
    /** Pedido com som, mas o microfone não abriu (sem permissão ou ocupado): o vídeo segue sem áudio. Antes do init. */
    var audioUnavailable = false; private set

    init {
        // Escolhe o codificador: HEVC primeiro (hardware preferido); se nenhum aceitar o formato, H.264.
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        fun pick(mime: String): Pair<MediaCodecInfo, Int>? {
            val cands = list.codecInfos.filter { it.isEncoder && mime in it.supportedTypes.map { t -> t.lowercase() } }
                .sortedBy { if (it.isHardwareAccelerated) 0 else 1 }
            for (ci in cands) {
                val vc = ci.getCapabilitiesForType(mime).videoCapabilities ?: continue
                if (!vc.isSizeSupported(cfg.width, cfg.height)) continue
                if (!vc.areSizeAndRateSupported(cfg.width, cfg.height, cfg.fps.toDouble())) continue
                // 10 bits exige um codificador que declare HEVC Main10 (no S23 pode ser o "...hevc.encoder.hdr")
                if (cfg.tenBit && mime == MediaFormat.MIMETYPE_VIDEO_HEVC &&
                    ci.getCapabilitiesForType(mime).profileLevels.none { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }) continue
                return ci to cfg.bitrate.coerceIn(vc.bitrateRange.lower, vc.bitrateRange.upper)
            }
            return null
        }
        val hevc = if (cfg.preferAvc) null else pick(MediaFormat.MIMETYPE_VIDEO_HEVC)
        val chosen = hevc ?: pick(MediaFormat.MIMETYPE_VIDEO_AVC) ?: error("Nenhum codificador aceita ${cfg.width}×${cfg.height} a ${cfg.fps} fps")
        val mime = if (hevc != null) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val bitrate = chosen.second
        codecLabel = "${if (hevc != null) "HEVC" else "H.264"} ${bitrate / 1_000_000} Mb/s (${chosen.first.name})"
        val fmt = MediaFormat.createVideoFormat(mime, cfg.width, cfg.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // CBR quando houver: no S23 o VBR passou ~20% do pedido (145 com 120 Mb/s) e a estimativa de tempo errava
            val enc = chosen.first.getCapabilitiesForType(mime).encoderCapabilities
            setInteger(MediaFormat.KEY_BITRATE_MODE,
                if (enc?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (cfg.tenBit && hevc != null) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, if (cfg.hlgTag) MediaFormat.COLOR_TRANSFER_HLG else MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            } else {
                if (hevc != null) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            }
            setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            if (cfg.fps > 60) setInteger(MediaFormat.KEY_OPERATING_RATE, cfg.fps)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
        // se algo falhar daqui em diante, nada fica aberto (codificador, superfície, muxer)
        var vc: MediaCodec? = null; var surf: Surface? = null
        try {
            vc = MediaCodec.createByCodecName(chosen.first.name)
            vc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surf = vc.createInputSurface()
            if (cfg.audio && slowFactor == 1.0) setupAudio()
        } catch (e: Exception) {
            runCatching { surf?.release() }; runCatching { vc?.release() }
            releaseAudio(); runCatching { muxer.release() }
            throw e
        }
        video = vc!!; inputSurface = surf!!
    }

    @SuppressLint("MissingPermission")
    private fun setupAudio() {
        val rate = 48000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val ar = runCatching { AudioRecord(cfg.audioSource, rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 4, 32768)) }.getOrNull()
        if (ar == null || ar.state != AudioRecord.STATE_INITIALIZED) {
            ar?.release(); audioUnavailable = true
            Log.w("OcreRec", "microfone indisponível: gravando sem áudio")
            return
        }
        audioRecord = ar
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 320_000)
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
            configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
    }

    private fun releaseAudio() {
        runCatching { audioRecord?.release() }; audioRecord = null
        runCatching { audioCodec?.release() }; audioCodec = null
    }

    private var vThread: Thread? = null
    private var aThread: Thread? = null

    fun start() {
        // áudio primeiro: se o microfone falhar aqui, o vídeo grava sem som em vez de não gravar
        audioCodec?.let { ac ->
            try { ac.start(); audioRecord!!.startRecording() }
            catch (e: Exception) { Log.w("OcreRec", "áudio não iniciou", e); runCatching { ac.stop() }; releaseAudio(); audioUnavailable = true }
        }
        audioCodec?.let { ac -> aThread = thread(name = "OcreAudio") { guarded("áudio") { audioLoop(ac) } } }
        // o microfone do S23 leva ~0,2 s para entregar o 1º som: o vídeo só começa quando ele já está ouvindo,
        // senão o arquivo abre com esse trecho mudo
        if (audioCodec != null) micReady.await(600, java.util.concurrent.TimeUnit.MILLISECONDS)
        video.start()
        vThread = thread(name = "OcreVideoDrain") { guarded("vídeo") { drainVideo() } }
    }
    private val micReady = java.util.concurrent.CountDownLatch(1)

    /** Depois de [stop], os laços de saída desistem de esperar o fim do fluxo neste instante. */
    @Volatile private var stopDeadlineNs = Long.MAX_VALUE

    private inline fun guarded(what: String, block: () -> Unit) {
        try { block() } catch (e: Exception) {
            Log.e("OcreRec", "falha no codificador de $what", e)
            if (failure == null) failure = "codificador de $what parou (${e.message ?: e.javaClass.simpleName})"
            running = false
        }
    }

    private fun nowClockNs() = if (cfg.realtimeClock) SystemClock.elapsedRealtimeNanos() else System.nanoTime()

    private fun audioLoop(ac: MediaCodec) {
        val ar = audioRecord!!
        val info = MediaCodec.BufferInfo()
        val ts = AudioTimestamp()
        var framesRead = 0L
        val tmp = ShortArray(4096)
        val base = if (cfg.realtimeClock) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC
        var lastPts = -1L
        val pending = ArrayDeque<Pair<Long, ShortArray>>()
        while (running) {
            // lê o microfone sempre (o buffer dele não pode encher); só entrega ao AAC o que vem depois do 1º quadro
            val n = ar.read(tmp, 0, tmp.size)
            if (n > 0) {
                micReady.countDown()
                var peak = 0
                for (i in 0 until n) peak = max(peak, abs(tmp[i].toInt()))
                audioLevelDb = if (peak == 0) -90f else (20 * log10(peak / 32768.0)).toFloat()
                val ptsNs = if (ar.getTimestamp(ts, base) == AudioRecord.SUCCESS)
                    ts.nanoTime + (framesRead - ts.framePosition) * 1_000_000_000L / 48000
                else nowClockNs()
                framesRead += n / 2
                // o tempo do 1º quadro só chega quando o codificador o entrega (~0,4 s depois em 4K): até lá o som
                // fica guardado aqui (últimos 2 s) e depois entra no arquivo a partir do instante do 1º quadro
                pending.addLast(ptsNs to tmp.copyOf(n))
                while (pending.size > 1 && pending.last().first - pending.first().first > 2_000_000_000L) pending.removeFirst()
                val v0 = firstVideoPtsNs
                if (v0 >= 0) {
                    while (pending.isNotEmpty()) {
                        val (pNs, pcm) = pending.first()
                        val pts = (pNs - v0) / 1000
                        if (pts < 0 || pts <= lastPts) { pending.removeFirst(); continue }
                        val idx = ac.dequeueInputBuffer(20_000)
                        if (idx < 0) break   // codificador cheio: tenta de novo na próxima volta
                        val buf = ac.getInputBuffer(idx)!!
                        buf.clear()
                        buf.asShortBuffer().put(pcm)
                        ac.queueInputBuffer(idx, 0, pcm.size * 2, pts, 0)
                        lastPts = pts
                        pending.removeFirst()
                    }
                }
            }
            drain(ac, info, false)
        }
        // fim do fluxo: tenta por até meio segundo achar um buffer livre para o EOS
        val until = System.nanoTime() + 500_000_000L
        while (System.nanoTime() < until) {
            val idx = ac.dequeueInputBuffer(20_000)
            if (idx >= 0) { ac.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
            drain(ac, info, false)
        }
        drain(ac, info, true)
    }

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        drain(video, info, true)
    }

    /** Esvazia a saída de um codificador para o muxer. */
    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, untilEos: Boolean) {
        val isVideo = codec === video
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, 10_000)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEos || System.nanoTime() > stopDeadlineNs) return
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> synchronized(lock) {
                    if (isVideo) vTrack = muxer.addTrack(codec.outputFormat) else aTrack = muxer.addTrack(codec.outputFormat)
                    val ready = vTrack >= 0 && (audioCodec == null || aTrack >= 0)
                    if (ready && !muxerStarted) { muxer.start(); muxerStarted = true; lock.notifyAll() }
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0) {
                        // o 1º quadro de vídeo marca o zero do arquivo; o áudio passa a valer a partir dele,
                        // sem esperar o muxer (que só inicia depois que o AAC recebe som de verdade)
                        if (isVideo && firstVideoPtsNs < 0) firstVideoPtsNs = info.presentationTimeUs * 1000
                        synchronized(lock) {
                            while (!muxerStarted && running) lock.wait(100)
                            if (muxerStarted) {
                                if (isVideo) {
                                    val raw = info.presentationTimeUs * 1000
                                    info.presentationTimeUs = ((raw - firstVideoPtsNs) / 1000 * slowFactor).toLong()
                                }
                                muxer.writeSampleData(if (isVideo) vTrack else aTrack, buf, info)
                                bytesWritten += info.size
                            }
                        }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    /** Para a gravação e fecha o arquivo. Bloqueia até terminar. */
    fun stop() {
        runCatching { video.signalEndOfInputStream() }
        stopDeadlineNs = System.nanoTime() + 3_000_000_000L
        running = false
        aThread?.join(4000)
        vThread?.join(4000)
        try {
            synchronized(lock) { if (muxerStarted) muxer.stop() }
        } catch (e: Exception) { Log.e("OcreRec", "muxer.stop", e) }
        runCatching { muxer.release() }
        runCatching { video.stop(); video.release() }
        runCatching { audioRecord?.stop() }; runCatching { audioRecord?.release() }
        runCatching { audioCodec?.stop() }; runCatching { audioCodec?.release() }
        inputSurface.release()
    }
}
