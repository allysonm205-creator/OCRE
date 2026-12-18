package app.ocre.cine

import android.app.Application
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.ocre.cine.camera.CameraController
import app.ocre.cine.camera.CameraInfo
import app.ocre.cine.camera.VideoMode
import app.ocre.cine.camera.CaptureMode
import app.ocre.cine.camera.CaptureSettings
import app.ocre.cine.camera.Readout
import app.ocre.cine.color.Gamut
import app.ocre.cine.color.LogCurve
import app.ocre.cine.color.LutExporter
import app.ocre.cine.gl.GlRenderer
import app.ocre.cine.gl.InputKind
import app.ocre.cine.gl.RenderParams
import app.ocre.cine.raw.RawCrop
import app.ocre.cine.raw.RawPlan
import app.ocre.cine.raw.RawRecorder
import app.ocre.cine.record.VideoConfig
import app.ocre.cine.record.VideoRecorder
import app.ocre.cine.storage.StorageBenchmark
import app.ocre.cine.storage.StorageTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import android.Manifest
import android.content.pm.PackageManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class VideoCodec(val label: String, val maxMbps: Int) {
    HEVC("HEVC (H.265)", 160), AVC("H.264", 220)
}

enum class Guide(val label: String, val ratio: Float) {
    NONE("Nenhuma", 0f), SCOPE("2.39:1", 2.39f), FLAT("1.85:1", 1.85f), SQUARE("1:1", 1f), VERTICAL("9:16", 9f / 16f), FOUR_FIVE("4:5", 0.8f)
}

data class Scopes(val histogram: FloatArray = FloatArray(64), val waveform: IntArray = IntArray(0), val wfW: Int = 0, val wfH: Int = 0, val clipped: Float = 0f)

data class StorageState(
    val label: String = "",
    val external: Boolean = false,
    /** Pasta escolhida pelo usuário (SAF), interna ou externa: dá para voltar ao padrão (Galeria). */
    val custom: Boolean = false,
    val removable: List<String> = emptyList(),
    val freeBytes: Long = 0,
    val speedMbps: Double? = null,
    val benchmarking: Float? = null,
)

data class UiState(
    val ready: Boolean = false,
    val gpu10: Boolean = true,
    val cameras: List<CameraInfo> = emptyList(),
    val camIndex: Int = 0,
    val mode: CaptureMode = CaptureMode.VIDEO,
    val videoSize: Size = Size(3840, 2160),
    /** Resolução escolhida pelo usuário; cada lente usa a mais próxima que ela suporta. */
    val wantSize: Size = Size(3840, 2160),
    val fps: Int = 30,
    /** Quadros por segundo escolhidos pelo usuário; lentes mais limitadas usam o máximo delas e, ao voltar, a escolha volta. */
    val wantFps: Int = 30,
    val bitrateMbps: Int = 120,
    val tenBit: Boolean = true,
    val codec: VideoCodec = VideoCodec.HEVC,
    val scopesOn: Boolean = false,
    val systemAccent: Boolean = false,
    /** Tema visual escolhido em Ajustes › Temas. */
    val visual: app.ocre.cine.ui.Visual = app.ocre.cine.ui.Visual.INSTRUMENTO,
    val curve: LogCurve = LogCurve.OCRE_LOG,
    val gamut: Gamut = LogCurve.OCRE_LOG.gamut,
    val slowmo: Pair<Size, Int>? = null,
    val slowmoConform: Int = 30,
    val rawCrop: RawCrop = RawCrop.UHD,
    val rawBits: Int = 12,
    val rawFps: Int = 24,
    val cap: CaptureSettings = CaptureSettings(fps = 30),
    val view: Int = 1,
    val zebra: Float = 0f,
    val peaking: Float = 0f,
    val desqueeze: Float = 1f,
    val guide: Guide = Guide.NONE,
    val grid: Boolean = false,
    val level: Boolean = true,
    val audio: Boolean = true,
    val recording: Boolean = false,
    val recSeconds: Double = 0.0,
    val recBytes: Long = 0,
    val rawDropped: Long = 0,
    val rawWritten: Long = 0,
    val rawQueue: Float = 0f,
    val audioDb: Float = -90f,
    val readout: Readout = Readout(),
    val storage: StorageState = StorageState(),
    val thermal: Int = 0,
    val battery: Int = 0,
    val message: String? = null,
    val busy: String? = null,
    /** Rotação da tela (0/90/180/270) e se a imagem aparece em pé no monitor. */
    val displayRotation: Int = 90,
    val imagePortrait: Boolean = false,
    val scopes: Scopes = Scopes(),
) {
    val camera get() = cameras.getOrNull(camIndex)
    val hlgAvailable get() = camera?.hlg10 == true && gpu10
    /** 10 bits de verdade: lente com HLG10, GPU capaz e codec HEVC (o H.264 do S23 é só 8 bits). */
    val tenBitActive get() = tenBit && hlgCapture && codec == VideoCodec.HEVC
    /** Curva aplicada de fato: HLG só existe com captura HLG 10 bits; nas outras lentes vira OCRE Log, e a escolha volta ao retornar. */
    val activeCurve get() = if (curve == LogCurve.HLG && !tenBitActive) LogCurve.OCRE_LOG else curve
    /** Câmera lógica que contém esta lente física (onde ficam a câmera lenta e, às vezes, o RAW). */
    val parentCamera get() = camera?.parentId?.let { p -> cameras.firstOrNull { it.id == p && !it.isPhysical } }
    fun supports(m: CaptureMode, c: CameraInfo? = camera): Boolean = when (m) {
        CaptureMode.VIDEO -> true
        CaptureMode.SLOWMO -> c?.highSpeed?.isNotEmpty() == true
        CaptureMode.RAW -> c?.rawModes?.isNotEmpty() == true
    }
    /** O modo aparece se a lente atual ou a câmera lógica dela o oferecem. */
    fun offers(m: CaptureMode) = supports(m) || supports(m, parentCamera)
    /**
     * A câmera entrega HLG de 10 bits e a GPU faz o log, também quando o arquivo é de 8 bits (H.264).
     * O caminho antigo de 8 bits pedia a curva log ao processador (TONEMAP_CURVE), mas no S23 a Samsung
     * informa que aplicou e não aplica: o vídeo saía quase preto.
     */
    val hlgCapture get() = hlgAvailable && mode == CaptureMode.VIDEO
    /** Prévia usada no modo RAW: o modo de vídeo com a proporção mais próxima do quadro RAW. */
    val rawPreviewSize: Size get() {
        val p = rawPlan ?: return Size(1920, 1080)
        val target = p.outW.toFloat() / p.outH
        return camera?.videoModes?.map { it.size }?.filter { it.width <= 1920 }
            ?.minWithOrNull(compareBy<Size> { kotlin.math.abs(it.width.toFloat() / it.height - target) }.thenByDescending { it.width })
            ?: Size(1920, 1080)
    }
    /** Tamanho do quadro que aparece no monitor (para guias, grade e borda). */
    val frameSize: Size get() = when (mode) {
        CaptureMode.RAW -> rawPreviewSize
        CaptureMode.SLOWMO -> slowmo?.first ?: videoSize
        else -> videoSize
    }
    val rawPlan: RawPlan? get() = camera?.rawModes?.firstOrNull()?.let { RawPlan(it.size, RawCrop.coerce(rawCrop, it.size), rawBits, rawFps) }
}

/**
 * Modo de vídeo de outra lente que mais se parece com o pedido: mesma proporção e o maior tamanho que não passe dele.
 * Sem isso, uma lente sem 3840×2160 (a tele do S23) caía em 3648×2736 (4:3), mais pesado e acima do limite do HEVC 10 bits.
 */
fun pickVideoMode(c: CameraInfo, want: Size): VideoMode {
    c.videoModes.firstOrNull { it.size == want }?.let { return it }
    val ar = want.width.toFloat() / want.height
    val same = c.videoModes.filter { kotlin.math.abs(it.size.width.toFloat() / it.size.height - ar) < 0.03f }
    return same.filter { it.size.width <= want.width }.maxByOrNull { it.size.width * it.size.height }
        ?: same.minByOrNull { it.size.width * it.size.height }
        ?: c.videoModes.filter { it.size.width <= 4096 && it.size.height <= 2176 }.maxByOrNull { it.size.width * it.size.height }
        ?: c.videoModes.first()
}

class CineViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui

    private val camera = CameraController(cm)
    private val renderer = GlRenderer { px, w, h -> onAnalysis(px, w, h) }
    private var target: StorageTarget = StorageTarget.internalDefault(ctx)
    private var rawRec: RawRecorder? = null
    private var videoRec: VideoRecorder? = null
    private var videoPfd: ParcelFileDescriptor? = null
    private var mediaUri: Uri? = null
    private var statsJob: Job? = null
    private var configured: String? = null
    /** Uma coisa por vez na câmera: abrir, reconfigurar, iniciar e parar gravação nunca se sobrepõem. */
    private val camMutex = Mutex()
    private val reconfigQueued = AtomicBoolean(false)
    /** Gravação iniciando ou terminando: toques no botão de gravar são ignorados até acabar. */
    private val recBusy = AtomicBoolean(false)
    @Volatile private var paused = false
    private val prefs = ctx.getSharedPreferences("ocre", Context.MODE_PRIVATE)

    init {
        // a câmera manda 30 leituras por segundo; redesenhar a interface a cada uma custava ~40% de CPU no S23
        var lastReadout = 0L
        camera.onReadout = { r ->
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastReadout >= 250) {
                lastReadout = now; _ui.update { it.copy(readout = r) }
                // ISO 400 = 1; cada dobro acima disso sobe o limite do peaking ~32%
                renderer.noise = if (r.iso > 400) Math.pow(r.iso / 400.0, 0.4).toFloat().coerceAtMost(3f) else 1f
            }
        }
        camera.onResult = { r -> rawRec?.onResult(r) }
        camera.onError = { m -> toast(m) }
        prefs.getString("tree", null)?.let { s ->
            runCatching { target = StorageTarget.fromTree(ctx, Uri.parse(s)) }
        }
        val cams = CameraInfo.all(cm)
        val first = cams.indexOfFirst { it.facingBack }.coerceAtLeast(0)
        val c = cams.getOrNull(first)
        val saved = restore(UiState())
        val v = c?.let { pickVideoMode(it, saved.wantSize) }
        _ui.update {
            saved.copy(cameras = cams, camIndex = first, videoSize = v?.size ?: Size(1920, 1080), gpu10 = renderer.can10Bit,
                fps = minOf(saved.wantFps, v?.maxFps ?: 30),
                slowmo = c?.highSpeed?.let { hs -> hs.firstOrNull { it == saved.slowmo } ?: hs.firstOrNull() })
        }
        refreshStorage()
        pollStatus()
        renderer.onOrientation = { _ui.update { it.copy(imagePortrait = renderer.imagePortrait) } }
    }

    // ---------- preferências: o app abre como foi deixado ----------
    private fun save(s: UiState) = prefs.edit()
        .putString("curve", s.curve.name).putString("gamut", s.gamut.name).putString("codec", s.codec.name)
        .putInt("bitrate", s.bitrateMbps).putBoolean("tenBit", s.tenBit).putInt("wantW", s.wantSize.width).putInt("wantH", s.wantSize.height)
        .putInt("fps", s.wantFps).putString("rawCrop", s.rawCrop.name).putInt("rawBits", s.rawBits).putInt("rawFps", s.rawFps)
        .putInt("view", s.view).putFloat("zebra", s.zebra).putFloat("peaking", s.peaking).putFloat("desqueeze", s.desqueeze)
        .putString("guide", s.guide.name).putBoolean("grid", s.grid).putBoolean("level", s.level).putBoolean("audio", s.audio)
        .putBoolean("scopes", s.scopesOn).putBoolean("accent2", s.systemAccent).putString("visual", s.visual.name).putInt("conform", s.slowmoConform)
        .putString("slowmo", s.slowmo?.let { "${it.first.width}x${it.first.height}x${it.second}" })
        .putBoolean("nr", s.cap.noiseReduction).putBoolean("sharp", s.cap.sharpening)
        .apply()

    private fun restore(d: UiState): UiState {
        val p = prefs
        if (!p.contains("curve")) return d
        fun <E : Enum<E>> en(key: String, all: Array<E>, def: E) = p.getString(key, null)?.let { n -> all.firstOrNull { it.name == n } } ?: def
        return d.copy(
            curve = en("curve", LogCurve.entries.toTypedArray(), d.curve), gamut = en("gamut", Gamut.entries.toTypedArray(), d.gamut),
            codec = en("codec", VideoCodec.entries.toTypedArray(), d.codec), bitrateMbps = p.getInt("bitrate", d.bitrateMbps),
            tenBit = p.getBoolean("tenBit", d.tenBit), wantSize = Size(p.getInt("wantW", 3840), p.getInt("wantH", 2160)),
            wantFps = p.getInt("fps", d.wantFps),
            slowmo = p.getString("slowmo", null)?.split("x")?.takeIf { it.size == 3 }?.let { Size(it[0].toInt(), it[1].toInt()) to it[2].toInt() }, rawCrop = en("rawCrop", RawCrop.entries.toTypedArray(), d.rawCrop),
            rawBits = p.getInt("rawBits", d.rawBits), rawFps = p.getInt("rawFps", d.rawFps),
            view = p.getInt("view", d.view), zebra = p.getFloat("zebra", d.zebra), peaking = p.getFloat("peaking", d.peaking),
            desqueeze = p.getFloat("desqueeze", d.desqueeze), guide = en("guide", Guide.entries.toTypedArray(), d.guide),
            grid = p.getBoolean("grid", d.grid), level = p.getBoolean("level", d.level), audio = p.getBoolean("audio", d.audio),
            scopesOn = p.getBoolean("scopes", d.scopesOn), systemAccent = p.getBoolean("accent2", d.systemAccent),
            visual = en("visual", app.ocre.cine.ui.Visual.entries.toTypedArray(), d.visual),
            slowmoConform = p.getInt("conform", d.slowmoConform),
            cap = d.cap.copy(noiseReduction = p.getBoolean("nr", false), sharpening = p.getBoolean("sharp", false)),
        )
    }

    // ---------- monitor ----------
    private var listeningRotation = false
    fun attachPreview(surface: Surface?, w: Int, h: Int) {
        if (!listeningRotation) { dm.registerDisplayListener(displayListener, android.os.Handler(android.os.Looper.getMainLooper())); listeningRotation = true }
        syncRotation()
        renderer.setPreview(surface, w, h)
        if (surface != null) reconfigure()
    }

    private fun pushRender() {
        val s = _ui.value
        val input = when {
            s.mode == CaptureMode.SLOWMO || s.mode == CaptureMode.RAW -> InputKind.SDR
            s.hlgCapture -> InputKind.HLG10
            else -> InputKind.SDR
        }
        val curve = s.activeCurve
        // câmera lenta: o arquivo sai direto da câmera, em SDR; mostrar log no monitor enganaria
        val view = if (s.mode == CaptureMode.SLOWMO && s.view == 0) 1 else s.view
        renderer.params = RenderParams(curve, s.gamut, input, 1f, view, s.zebra, s.peaking, s.desqueeze, scopes = s.scopesOn)
    }

    /**
     * Pede uma reconfiguração. Pedidos seguidos (onResume, surfaceChanged, troca de lente) viram um só, e ele roda
     * depois do que estiver em andamento, sempre com o estado mais recente.
     */
    fun reconfigure() {
        if (_ui.value.camera == null) return
        if (!reconfigQueued.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            camMutex.withLock {
                reconfigQueued.set(false)
                doReconfigure()
            }
        }
    }

    private suspend fun doReconfigure() {
        val s = _ui.value
        val info = s.camera ?: return
        if (s.recording || paused) return
        run {
            try {
                _ui.update { it.copy(busy = "Configurando câmera…") }
                renderer.sensorOrientation = info.chars.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                camera.open(info)
                rawRec?.release(); rawRec = null
                val surf = renderer.cameraSurface ?: return
                when (s.mode) {
                    CaptureMode.VIDEO -> {
                        val hlg = s.hlgCapture
                        renderer.setBufferSize(s.videoSize.width, s.videoSize.height)
                        pushRender()
                        camera.startSession(CaptureMode.VIDEO, surf, hlg, null, false, s.cap.copy(fps = s.fps))
                    }
                    CaptureMode.RAW -> {
                        val plan = s.rawPlan ?: error("Esta câmera não entrega RAW")
                        val rr = RawRecorder(info, plan); rawRec = rr
                        val pv = s.rawPreviewSize
                        renderer.setBufferSize(pv.width, pv.height)
                        pushRender()
                        // RAW: sem a curva log no processador (e sem o −2 EV que vem com ela): o DNG é exposto pelo sensor, e a prévia é Rec.709 normal
                        camera.startSession(CaptureMode.RAW, surf, false, rr.surface, false, s.cap.copy(fps = plan.fps))
                    }
                    CaptureMode.SLOWMO -> {
                        val (size, fps) = s.slowmo ?: error("Sem câmera lenta nesta lente")
                        renderer.setBufferSize(size.width, size.height)
                        pushRender()
                        camera.startSession(CaptureMode.SLOWMO, surf, false, null, false, s.cap.copy(fps = fps))
                    }
                }
                configured = "${info.id}-${s.mode}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "reconfigure", e)
                toast(e.message ?: "Falha ao configurar")
            } finally {
                _ui.update { it.copy(busy = null) }
            }
        }
    }

    // ---------- ajustes ----------
    /**
     * Ajuste manual de exposição. Saindo do Auto, parte do ISO e do obturador que o Auto estava usando
     * (senão o outro parâmetro volta ao valor antigo e o brilho salta).
     */
    fun setManualExposure(f: (CaptureSettings) -> CaptureSettings) = setCap { c ->
        val r = _ui.value.readout
        val base = if (c.autoExposure) c.copy(
            autoExposure = false,
            iso = if (r.iso > 0) r.iso else c.iso,
            shutterNs = if (r.shutterNs > 0) r.shutterNs else c.shutterNs,
        ) else c
        f(base)
    }

    fun toggleAutoExposure() {
        if (_ui.value.cap.autoExposure) setManualExposure { it } else setCap { it.copy(autoExposure = true) }
    }

    fun setCap(f: (CaptureSettings) -> CaptureSettings) {
        _ui.update { it.copy(cap = f(it.cap)) }; save(_ui.value)
        pushRender()
        val s = _ui.value
        val fps = when (s.mode) { CaptureMode.VIDEO -> s.fps; CaptureMode.RAW -> s.rawFps; CaptureMode.SLOWMO -> s.slowmo?.second ?: 120 }
        camera.apply(s.cap.copy(fps = fps))
    }

    fun update(reconfig: Boolean = true, f: (UiState) -> UiState) {
        if (_ui.value.recording && reconfig) { toast("Pare a gravação para mudar isso"); return }
        _ui.update(f)
        save(_ui.value)
        pushRender()
        if (reconfig) reconfigure()
    }

    /**
     * Troca de lente. As escolhas do usuário (10 bits, curva, fps, câmera lenta) não são apagadas: a lente nova usa
     * o que ela consegue, e ao voltar para uma lente capaz tudo volta como estava.
     * Câmera lenta (e RAW, quando só a lógica tem) existe só na câmera lógica: escolher uma lente física nesses
     * modos vira um zoom equivalente na câmera lógica, e o modo continua.
     */
    fun setCamera(i: Int) = update { switchTo(it, i, it.mode) }

    /** Troca de modo; se a lente física não tem o modo, passa para a câmera lógica com o mesmo enquadramento. */
    fun setMode(m: CaptureMode) {
        val s = _ui.value
        if (s.recording || m == s.mode) return
        // switchTo leva para a câmera lógica com o zoom equivalente à lente física, se preciso
        val lens = s.camera
        update { switchTo(it, it.camIndex, m) }
        if (m == CaptureMode.SLOWMO && lens != null && (lens.isPhysical || s.cap.zoom != 1f) && lensZoomFor(lens, s) != 1f)
            toast("A câmera lenta do S23 só funciona na lente principal, em 1×")
    }

    private fun lensZoomFor(lens: CameraInfo, s: UiState): Float =
        if (lens.isPhysical) s.parentCamera?.let { lensZoom(lens, it) } ?: 1f else s.cap.zoom

    private fun lensZoom(lens: CameraInfo, logical: CameraInfo): Float {
        val r = if (lens.equivFocal > 0 && logical.equivFocal > 0) lens.equivFocal.toFloat() / logical.equivFocal else 1f
        // as lentes do S23 ficam em 0,6× / 1× / 3×: arredonda para o passo mais próximo dos atalhos
        val snapped = listOf(0.6f, 1f, 2f, 3f, 10f).minByOrNull { kotlin.math.abs(it - r) }!!
        return (if (kotlin.math.abs(snapped - r) < 0.15f * r) snapped else r).coerceIn(logical.zoomRange.lower, logical.zoomRange.upper)
    }

    private fun switchTo(st: UiState, i: Int, want: CaptureMode): UiState {
        var idx = i
        var c = st.cameras[idx]
        var zoom = if (c.isLogical) st.cap.zoom.coerceIn(c.zoomRange.lower, c.zoomRange.upper) else 1f
        var mode = want
        if (!st.supports(want, c)) {
            val parent = c.parentId?.let { p -> st.cameras.firstOrNull { it.id == p && !it.isPhysical } }
            if (parent != null && st.supports(want, parent)) {
                zoom = lensZoom(c, parent); idx = st.cameras.indexOf(parent); c = parent
            } else mode = CaptureMode.VIDEO
        }
        // câmera lenta só em 1×: o hardware ignora zoom na alta velocidade
        if (mode == CaptureMode.SLOWMO) zoom = 1f
        val v = pickVideoMode(c, st.wantSize)
        val slow = c.highSpeed.firstOrNull { it == st.slowmo } ?: c.highSpeed.firstOrNull() ?: st.slowmo
        return st.copy(camIndex = idx, mode = mode, videoSize = v.size, slowmo = slow,
            fps = minOf(st.wantFps, v.maxFps), cap = st.cap.copy(zoom = zoom, aperture = null, nd = null, focal = null))
    }

    fun setCurve(c: LogCurve) = update(reconfig = false) { it.copy(curve = c, gamut = c.gamut) }
    /** Quadro da imagem desenhado pela interface do tema (pixels da janela). */
    fun setPreviewFrame(f: app.ocre.cine.gl.GlRenderer.PreviewFrame) { if (renderer.frame != f) renderer.frame = f }

    /** Toque no monitor (0..1 do quadro da imagem) → ponto no sensor, já desfazendo rotação e encaixe. */
    fun meterAt(x: Float, y: Float) { renderer.screenToSensor(x, y)?.let { (sx, sy) -> camera.meterAt(sx, sy) } }

    // ---------- orientação ----------
    // lazy: o init (mais acima no arquivo) já usa estes dois
    private val dm by lazy { ctx.getSystemService(android.hardware.display.DisplayManager::class.java) }
    private fun currentRotationDeg() = (dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: android.view.Surface.ROTATION_90) * 90
    private val displayListener by lazy { object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (id == android.view.Display.DEFAULT_DISPLAY) syncRotation() }
    } }
    private fun syncRotation() {
        val d = currentRotationDeg()
        renderer.displayRotation = d
        _ui.update { it.copy(displayRotation = d, imagePortrait = renderer.imagePortrait) }
    }

    // ---------- gravação ----------
    fun toggleRecord() {
        if (!recBusy.compareAndSet(false, true)) return   // segundo toque enquanto inicia ou termina
        viewModelScope.launch(Dispatchers.IO) {
            try {
                camMutex.withLock {
                    if (_ui.value.recording) stopRecording()
                    else try { startRecording() } catch (e: Exception) { rollbackStart(); throw e }
                }
            } catch (e: Exception) {
                Log.e(TAG, "rec", e); toast("Erro na gravação: ${e.message}"); _ui.update { it.copy(recording = false, busy = null) }
            } finally { recBusy.set(false) }
        }
    }

    /** O início falhou no meio: desfaz tudo para não sobrar codificador aberto nem vídeo pendente na Galeria. */
    private fun rollbackStart() {
        statsJob?.cancel()
        rawRec?.takeIf { it.recording }?.let { runCatching { it.stop() } }
        if (!slowDirect) renderer.setEncoder(null, 0, 0) else camera.stopRepeating()
        videoRec?.let { runCatching { it.stop() } }; videoRec = null
        pendingRec?.let { runCatching { it.stop() } }; pendingRec = null
        runCatching { videoPfd?.close() }; videoPfd = null
        mediaUri?.let { runCatching { ctx.contentResolver.delete(it, null, null) } }; mediaUri = null
        // na câmera lenta a sessão pode ter ficado com o codificador como saída: volta para a sessão do monitor
        val wasSlow = slowDirect || _ui.value.mode == CaptureMode.SLOWMO
        slowDirect = false
        if (wasSlow) reconfigure()
    }
    /** Gravador já criado, antes de virar [videoRec]: o rollback precisa dele para fechar. */
    private var pendingRec: VideoRecorder? = null

    private fun micAllowed() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private var slowDirect = false

    private suspend fun startRecording() {
        val s = _ui.value
        val info = s.camera ?: return
        when (s.mode) {
            CaptureMode.RAW -> {
                val rr = rawRec ?: error("RAW não está pronto")
                if (s.audio && !micAllowed()) toast("Sem permissão de microfone: gravando sem som")
                val free = target.freeBytes()
                if (free in 0 until rr.plan.frameBytes * 48) error("Pouco espaço livre no destino")
                val rot = (ctx.getSystemService(android.content.Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: android.view.Surface.ROTATION_90
                rr.start(target, s.audio && micAllowed(), rot * 90)
            }
            else -> {
                val slow = s.mode == CaptureMode.SLOWMO
                val size = if (slow) s.slowmo!!.first else s.videoSize
                val fps = if (slow) s.slowmo!!.second else s.fps
                val hlgPath = !slow && s.tenBitActive
                val name = "OCRE_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "_${if (slow) "Lento" else s.activeCurve.short}.mp4"
                val pfd = if (target is StorageTarget.Local) {
                    val (uri, p) = StorageTarget.mediaStoreVideo(ctx, name); mediaUri = uri; p
                } else { mediaUri = null; target.create(name, "video/mp4") }
                videoPfd = pfd
                val cfg = VideoConfig(size.width, size.height, fps, minOf(s.bitrateMbps, s.codec.maxMbps) * 1_000_000, tenBit = hlgPath, preferAvc = s.codec == VideoCodec.AVC,
                    hlgTag = s.activeCurve == LogCurve.HLG && hlgPath, audio = s.audio && !slow && micAllowed(),
                    playbackFps = if (slow) s.slowmoConform else 0, realtimeClock = info.timestampRealtime,
                    rotationHint = renderer.orientationHint(currentRotationDeg().also { renderer.recordRotation = it }))
                if (s.audio && !slow && !micAllowed()) toast("Sem permissão de microfone: gravando sem som")
                val rec = if (slow) VideoRecorder(cfg.copy(rotationHint = directHint(info)), pfd.fileDescriptor)
                    else VideoRecorder(cfg, pfd.fileDescriptor)
                pendingRec = rec
                if (slow) {
                    // câmera -> codificador direto, a 240 fps; o monitor continua pelo GL a ~60
                    val surf = renderer.cameraSurface ?: error("Monitor não está pronto")
                    rec.start()
                    camera.startSession(CaptureMode.SLOWMO, surf, false, null, false, s.cap.copy(fps = fps), videoSurface = rec.inputSurface)
                    slowDirect = true
                } else {
                    // codificador iniciado (e microfone já ouvindo) antes de o GL mandar o 1º quadro
                    rec.start()
                    renderer.setEncoder(rec.inputSurface, size.width, size.height, tenBit = hlgPath)
                }
                if (rec.audioUnavailable) toast("Microfone indisponível: gravando sem som")
                videoRec = rec; pendingRec = null
            }
        }
        _ui.update { it.copy(recording = true, recSeconds = 0.0, recBytes = 0, rawDropped = 0, rawWritten = 0) }
        startStats()
    }

    private fun stopRecording(resume: Boolean = true) {
        statsJob?.cancel()
        _ui.update { it.copy(busy = "Finalizando arquivo…") }
        val rr = rawRec?.takeIf { it.recording }
        rr?.stop()
        var empty = false
        videoRec?.let { rec ->
            if (slowDirect) camera.stopRepeating() else renderer.setEncoder(null, 0, 0)
            rec.stop()
            videoPfd?.close(); videoPfd = null
            empty = rec.bytesWritten == 0L
            // gravação que falhou antes do primeiro quadro: não deixa um vídeo de 0 bytes na Galeria
            mediaUri?.let { if (empty) runCatching { ctx.contentResolver.delete(it, null, null) } else StorageTarget.finishMediaStore(ctx, it) }
            mediaUri = null
        }
        videoRec = null
        val s = _ui.value
        val msg = if (empty) "Nada foi gravado: o codificador recusou o formato" else if (s.mode == CaptureMode.RAW) "RAW salvo: ${rr?.written?.get() ?: s.rawWritten} quadros, ${rr?.dropped?.get() ?: s.rawDropped} perdidos${if (rr?.audioFailed == true) " (sem áudio)" else ""}" else if (target is StorageTarget.Local) "Vídeo salvo na Galeria, em Movies/OCRE" else "Vídeo salvo em ${target.label}"
        _ui.update { it.copy(recording = false, busy = null) }
        // a sessão de gravação lenta tinha o codificador como saída: volta para a sessão só com o monitor
        if (slowDirect) { slowDirect = false; if (resume) reconfigure() }
        toast(msg)
        refreshStorage()
    }

    /** Rotação do MP4 quando a câmera escreve direto no codificador (quadro na orientação do sensor). */
    private fun directHint(info: CameraInfo): Int {
        val sensor = info.chars.get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val d = currentRotationDeg()
        return if (info.facingBack) (sensor - d + 360) % 360 else (sensor + d) % 360
    }

    private fun startStats() {
        val t0 = System.nanoTime()
        statsJob = viewModelScope.launch {
            while (isActive) {
                val rr = rawRec
                val vr = videoRec
                vr?.failure?.let { f ->
                    // parar bloqueia (espera o arquivo fechar): nunca na thread principal
                    launch(Dispatchers.IO + NonCancellable) {
                        camMutex.withLock { if (videoRec === vr) runCatching { stopRecording() } }
                        toast("Gravação interrompida: $f. O trecho até aqui foi salvo.")
                    }
                    return@launch
                }
                _ui.update {
                    it.copy(
                        recSeconds = (System.nanoTime() - t0) / 1e9,
                        recBytes = rr?.bytes?.get() ?: vr?.bytesWritten ?: 0,
                        rawDropped = rr?.dropped?.get() ?: 0,
                        rawWritten = rr?.written?.get() ?: 0,
                        rawQueue = rr?.let { r -> r.queueDepth.toFloat() / r.queueCapacity } ?: 0f,
                        audioDb = rr?.audioLevelDb ?: vr?.audioLevelDb ?: -90f,
                    )
                }
                delay(250)
            }
        }
    }

    // ---------- armazenamento ----------
    fun setFolder(tree: Uri?) {
        if (tree == null) {
            target = StorageTarget.internalDefault(ctx)
            prefs.edit().remove("tree").apply()
        } else {
            try {
                ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                target = StorageTarget.fromTree(ctx, tree)
            } catch (e: Exception) {
                Log.e(TAG, "setFolder", e); toast("Não foi possível usar essa pasta: ${e.message}"); return
            }
            prefs.edit().putString("tree", tree.toString()).apply()
        }
        _ui.update { it.copy(storage = it.storage.copy(speedMbps = null)) }
        refreshStorage()
    }

    fun refreshStorage() {
        viewModelScope.launch(Dispatchers.IO) {
            val speed = prefs.getFloat("speed:${target.label}", -1f).takeIf { it > 0 }?.toDouble()
            _ui.update {
                it.copy(storage = it.storage.copy(label = target.label, external = target.external, custom = target is StorageTarget.Saf,
                    removable = StorageTarget.removableVolumes(ctx), freeBytes = target.freeBytes(), speedMbps = speed ?: it.storage.speedMbps))
            }
        }
    }

    private val benchBusy = AtomicBoolean(false)
    private val lutBusy = AtomicBoolean(false)

    fun benchmark() {
        if (_ui.value.recording) return
        if (!benchBusy.compareAndSet(false, true)) return   // um teste por vez (é o mesmo arquivo)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _ui.update { it.copy(storage = it.storage.copy(benchmarking = 0f)) }
                val r = StorageBenchmark.run(target, 1024) { p -> _ui.update { it.copy(storage = it.storage.copy(benchmarking = p)) } }
                prefs.edit().putFloat("speed:${target.label}", r.mbPerSec.toFloat()).apply()
                _ui.update { it.copy(storage = it.storage.copy(benchmarking = null, speedMbps = r.mbPerSec, freeBytes = r.freeBytes)) }
            } catch (e: Exception) {
                _ui.update { it.copy(storage = it.storage.copy(benchmarking = null)) }
                toast("Teste falhou: ${e.message}")
            } finally { benchBusy.set(false) }
        }
    }

    fun exportLuts() {
        if (!lutBusy.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _ui.update { it.copy(busy = "Gerando LUTs…") }
                val n = LutExporter.exportAll(target)
                toast("$n LUTs salvas em ${target.label}/OCRE_LUTs")
            } catch (e: Exception) { toast("Falha: ${e.message}") }
            finally { _ui.update { it.copy(busy = null) }; lutBusy.set(false) }
        }
    }

    // ---------- escopos ----------
    private fun onAnalysis(px: ByteArray, w: Int, h: Int) {
        val hist = FloatArray(64)
        val wfH = 48
        val wf = IntArray(w * wfH)
        var clip = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val r = px[i].toInt() and 255; val g = px[i + 1].toInt() and 255; val b = px[i + 2].toInt() and 255
            val l = (r * 0.2627f + g * 0.678f + b * 0.0593f) / 255f
            hist[(l * 63).toInt().coerceIn(0, 63)] += 1f
            wf[((1f - l) * (wfH - 1)).toInt().coerceIn(0, wfH - 1) * w + x]++
            if (maxOf(r, g, b) >= 250) clip++
        }
        val mx = hist.max().coerceAtLeast(1f)
        for (i in hist.indices) hist[i] /= mx
        _ui.update { it.copy(scopes = Scopes(hist, wf, w, wfH, clip.toFloat() / (w * h))) }
    }

    private fun pollStatus() {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val bm = ctx.getSystemService(BatteryManager::class.java)
        viewModelScope.launch {
            while (isActive) {
                _ui.update { it.copy(thermal = pm.currentThermalStatus, battery = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)) }
                delay(5000)
            }
        }
    }

    fun toast(m: String) {
        _ui.update { it.copy(message = m) }
        viewModelScope.launch { delay(4000); _ui.update { if (it.message == m) it.copy(message = null) else it } }
    }

    /** Fecha a câmera fora da thread principal: terminar um RAW longo pode levar dezenas de segundos. */
    fun onPause() {
        paused = true
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            camMutex.withLock {
                if (_ui.value.recording) runCatching { stopRecording(resume = false) }
                // se o app já voltou (onResume rodou antes), a câmera continua aberta
                if (paused) { camera.close(); configured = null }
            }
        }
    }

    fun onResume(cameraAllowed: Boolean) {
        paused = false
        if (cameraAllowed) reconfigure()
    }

    override fun onCleared() {
        if (listeningRotation) dm.unregisterDisplayListener(displayListener)
        rawRec?.release()
        camera.release()
        renderer.release()
    }

    companion object { const val TAG = "OcreVM" }
}

/** Formatação de valores para a interface. */
object Fmt {
    fun shutter(ns: Long): String = if (ns <= 0) "—" else if (ns >= 500_000_000) "%.1fs".format(ns / 1e9) else "1/${(1e9 / ns).toInt()}"
    fun angle(ns: Long, fps: Int) = "${(ns * fps * 360 / 1e9).toInt()}°"
    /** "12 GB livres", ou aviso quando o destino não informa o espaço. */
    fun free(b: Long): String = if (b < 0) "espaço livre desconhecido" else "${bytes(b)} livres"
    fun bytes(b: Long): String = when {
        b >= 1L shl 40 -> "%.2f TB".format(b / 1099511627776.0)
        b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
        else -> "%.0f MB".format(b / 1048576.0)
    }
    fun duration(sec: Double): String {
        val s = sec.toLong()
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }
    /** Distância em metros, no formato brasileiro. */
    fun distance(m: Float): String = when {
        m >= 10f -> "%.0f m".format(m)
        m >= 1f -> "%.1f m".format(m).replace('.', ',')
        else -> "%.0f cm".format(m * 100)
    }
    fun minutes(sec: Double) = when {
        sec.isInfinite() || sec > 359_999 -> "∞"
        sec >= 3600 -> "%.1f h".format(sec / 3600)
        else -> "%.0f min".format(sec / 60)
    }
}
