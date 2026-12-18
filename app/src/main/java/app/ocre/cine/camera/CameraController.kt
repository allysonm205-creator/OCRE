package app.ocre.cine.camera

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureRequest.Key
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.view.Surface
import app.ocre.cine.color.OcreLog
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.roundToInt

enum class CaptureMode { VIDEO, RAW, SLOWMO }

enum class Metering(val label: String) { AVERAGE("Média"), CENTER("Central"), SPOT("Pontual") }

/**
 * Todos os controles manuais do Camera2. Campos nulos = deixar o padrão do hardware.
 * Nitidez e redução de ruído começam DESLIGADAS.
 */
data class CaptureSettings(
    // exposição
    val autoExposure: Boolean = true,
    val iso: Int = 100,
    val shutterNs: Long = 20_833_333L,
    val evIndex: Int = 0,
    val aeLock: Boolean = false,
    val antibanding: Int = M.CONTROL_AE_ANTIBANDING_MODE_AUTO,
    val metering: Metering = Metering.AVERAGE,
    val postRawBoost: Int? = null,
    val lowLightBoost: Boolean = false,
    val blackLevelLock: Boolean = false,
    // balanço de branco
    val wbAuto: Boolean = true,
    val awbPreset: Int? = null,
    val kelvin: Int = 5600,
    val tint: Int = 0,
    val manualGains: Boolean = false,
    val gainR: Float = 2f, val gainG: Float = 1f, val gainB: Float = 1.6f,
    val awbLock: Boolean = false,
    // foco e lente
    val autoFocus: Boolean = true,
    val afMode: Int = M.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
    val focus: Float = 0f,
    val zoom: Float = 1f,
    val aperture: Float? = null,
    val nd: Float? = null,
    val focal: Float? = null,
    val ois: Boolean = true,
    val eisMode: Int = 0,
    val torch: Boolean = false,
    // processamento (desligados por padrão = imagem mais crua)
    val noiseReduction: Boolean = false,
    val nrQuality: Int = M.NOISE_REDUCTION_MODE_FAST,
    val sharpening: Boolean = false,
    val edgeQuality: Int = M.EDGE_MODE_FAST,
    val hotPixel: Int? = null,
    val shading: Int? = null,
    val aberration: Int? = null,
    val distortion: Int? = null,
    val effect: Int = M.CONTROL_EFFECT_MODE_OFF,
    val fps: Int = 30,
)

data class Readout(
    val iso: Int = 0, val shutterNs: Long = 0, val focusDiopters: Float = 0f,
    val frameDurationNs: Long = 0, val afState: Int = 0, val aperture: Float = 0f, val focal: Float = 0f,
    val gains: RggbChannelVector? = null,
)

class CameraController(private val cm: CameraManager) {
    private val thread = HandlerThread("OcreCam").apply { start() }
    val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    var info: CameraInfo? = null; private set
    private var targets: List<Surface> = emptyList()
    private var mode = CaptureMode.VIDEO
    private var ispCurve = false
    private var settings = CaptureSettings()
    private var meteringPoint: MeteringRectangle? = null

    @Volatile var lastAutoTransform: ColorSpaceTransform? = null; private set
    var onReadout: ((Readout) -> Unit)? = null
    var onResult: ((TotalCaptureResult) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    @SuppressLint("MissingPermission")
    suspend fun open(info: CameraInfo) {
        if (device != null && this.info?.openId == info.openId) { this.info = info; return }
        close()
        this.info = info
        lastAutoTransform = null   // a matriz de cor é de cada lente
        device = suspendCoroutine { cont ->
            var resumed = false
            /** Câmera perdida depois de aberta (outro app a tomou, erro do serviço): esquece o objeto fechado. */
            fun forget(d: CameraDevice) { if (device === d) { session = null; device = null; lastBuilder = null } }
            cm.openCamera(info.openId, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { resumed = true; cont.resume(d) }
                override fun onDisconnected(d: CameraDevice) {
                    d.close(); forget(d)
                    if (!resumed) { resumed = true; cont.resumeWithException(IllegalStateException("Câmera desconectada")) }
                }
                override fun onError(d: CameraDevice, e: Int) {
                    d.close(); forget(d)
                    if (!resumed) { resumed = true; cont.resumeWithException(IllegalStateException("Erro ao abrir câmera ($e)")) }
                    else onError?.invoke("Erro da câmera ($e)")
                }
            })
        }
    }

    /**
     * @param videoSurface câmera lenta gravando: o codificador recebe os quadros direto da câmera. Na alta velocidade
     *   o Android só entrega todos os quadros a uma superfície de vídeo; a do monitor (GL) recebe ~60 por segundo.
     */
    suspend fun startSession(mode: CaptureMode, glSurface: Surface, hlg: Boolean, rawSurface: Surface?, ispLogCurve: Boolean, s: CaptureSettings, videoSurface: Surface? = null) {
        val dev = device ?: error("Câmera fechada")
        val inf = info ?: error("Sem câmera")
        session?.close(); session = null
        // o ponto tocado vale para uma lente e um modo; numa sessão nova volta a medição escolhida nos ajustes
        meteringPoint = null
        this.mode = mode
        this.ispCurve = ispLogCurve && inf.canIspCurve
        this.settings = s
        val phys = inf.parentId?.let { inf.id }
        val outs = mutableListOf(OutputConfiguration(glSurface).apply {
            if (hlg && mode != CaptureMode.SLOWMO) dynamicRangeProfile = DynamicRangeProfiles.HLG10
            phys?.let { setPhysicalCameraId(it) }
        })
        rawSurface?.let { outs += OutputConfiguration(it).apply { phys?.let { p -> setPhysicalCameraId(p) } } }
        videoSurface?.let { outs += OutputConfiguration(it) }
        targets = listOfNotNull(glSurface, rawSurface, videoSurface)
        val type = if (mode == CaptureMode.SLOWMO) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR
        session = suspendCoroutine { cont ->
            dev.createCaptureSession(SessionConfiguration(type, outs, executor, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(cs: CameraCaptureSession) = cont.resume(cs)
                override fun onConfigureFailed(cs: CameraCaptureSession) =
                    cont.resumeWithException(IllegalStateException("O hardware recusou esta combinação (lente/modo/resolução/fps)"))
            }))
        }
        apply(s)
    }

    fun apply(s: CaptureSettings) {
        if (s.metering != settings.metering) meteringPoint = null
        settings = s
        val cs = session ?: return
        val dev = device ?: return
        val inf = info ?: return
        try {
            val phys = inf.parentId?.let { inf.id }
            val b = if (phys != null) dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD, setOf(phys)) else dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            /** Define na requisição e, para lentes físicas, também na lente específica. */
            fun <T> put(k: Key<T>, v: T) { b.set(k, v); if (phys != null) runCatching { b.setPhysicalCameraKey(k, v, phys) } }

            targets.forEach { b.addTarget(it) }
            put(CaptureRequest.CONTROL_MODE, M.CONTROL_MODE_AUTO)
            put(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(s.fps, s.fps))
            if (inf.zoomRange.upper > inf.zoomRange.lower) {
                // alta velocidade: o S23 ignora zoom e recorte (testado na prévia e no arquivo); fica em 1×
                val z = if (mode == CaptureMode.SLOWMO) 1f else s.zoom.coerceIn(inf.zoomRange.lower, inf.zoomRange.upper)
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, z)
            }

            if (mode != CaptureMode.SLOWMO) {
                // ---------- exposição
                val iso = inf.isoRange; val exp = inf.exposureRange
                if (s.autoExposure || !inf.manualSensor || iso == null || exp == null) {
                    val aeMode = when {
                        s.lowLightBoost && inf.lowLightBoost -> 6
                        else -> M.CONTROL_AE_MODE_ON
                    }
                    put(CaptureRequest.CONTROL_AE_MODE, aeMode)
                    var ev = s.evIndex
                    if (ispCurve) ev += (-2.0 / inf.evStep.toDouble()).roundToInt()
                    put(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev.coerceIn(inf.evRange.lower, inf.evRange.upper))
                    if (inf.aeLockAvailable) put(CaptureRequest.CONTROL_AE_LOCK, s.aeLock)
                } else {
                    put(CaptureRequest.CONTROL_AE_MODE, M.CONTROL_AE_MODE_OFF)
                    put(CaptureRequest.SENSOR_SENSITIVITY, s.iso.coerceIn(iso.lower, iso.upper))
                    val frameNs = 1_000_000_000L / s.fps
                    put(CaptureRequest.SENSOR_EXPOSURE_TIME, s.shutterNs.coerceIn(exp.lower, minOf(exp.upper, frameNs)))
                    put(CaptureRequest.SENSOR_FRAME_DURATION, frameNs)
                }
                if (inf.antibandingModes.contains(s.antibanding)) put(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, s.antibanding)
                s.postRawBoost?.let { v -> inf.postRawBoost?.let { put(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, v.coerceIn(it.lower, it.upper)) } }
                if (inf.manualSensor) put(CaptureRequest.BLACK_LEVEL_LOCK, s.blackLevelLock)
                // torch: só faz sentido com AE ligado ou desligado sem flash automático
                if (inf.hasFlash) put(CaptureRequest.FLASH_MODE, if (s.torch) M.FLASH_MODE_TORCH else M.FLASH_MODE_OFF)

                // ---------- balanço de branco
                val tr = lastAutoTransform
                when {
                    s.wbAuto -> {
                        put(CaptureRequest.CONTROL_AWB_MODE, M.CONTROL_AWB_MODE_AUTO)
                        if (inf.awbLockAvailable) put(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)
                    }
                    s.awbPreset != null && inf.awbModes.contains(s.awbPreset) -> put(CaptureRequest.CONTROL_AWB_MODE, s.awbPreset)
                    inf.manualPost && tr != null -> {
                        put(CaptureRequest.CONTROL_AWB_MODE, M.CONTROL_AWB_MODE_OFF)
                        put(CaptureRequest.COLOR_CORRECTION_MODE, M.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                        put(CaptureRequest.COLOR_CORRECTION_TRANSFORM, tr)
                        put(CaptureRequest.COLOR_CORRECTION_GAINS,
                            if (s.manualGains) RggbChannelVector(s.gainR, s.gainG, s.gainG, s.gainB) else WhiteBalance.gains(inf, s.kelvin, s.tint))
                    }
                    else -> put(CaptureRequest.CONTROL_AWB_MODE, nearestPreset(inf, s.kelvin))
                }
                s.aberration?.takeIf { it in inf.aberrationModes }?.let { put(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, it) }
                if (s.effect in inf.effects) put(CaptureRequest.CONTROL_EFFECT_MODE, s.effect)

                // ---------- foco
                if (s.autoFocus && inf.afModes.contains(s.afMode)) {
                    put(CaptureRequest.CONTROL_AF_MODE, s.afMode)
                } else if (inf.hasManualFocus) {
                    put(CaptureRequest.CONTROL_AF_MODE, M.CONTROL_AF_MODE_OFF)
                    put(CaptureRequest.LENS_FOCUS_DISTANCE, s.focus.coerceIn(0f, inf.minFocusDiopters))
                }
                meteringPoint?.let { mp ->
                    if (inf.maxRegionsAf > 0) put(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(mp))
                    if (inf.maxRegionsAe > 0) put(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(mp))
                } ?: meteringRegion(inf, s.metering)?.let { if (inf.maxRegionsAe > 0) put(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it)) }

                // ---------- lente
                s.aperture?.takeIf { inf.apertures.size > 1 }?.let { put(CaptureRequest.LENS_APERTURE, it) }
                s.nd?.takeIf { inf.ndFilters.size > 1 }?.let { put(CaptureRequest.LENS_FILTER_DENSITY, it) }
                s.focal?.takeIf { inf.focalLengths.size > 1 }?.let { put(CaptureRequest.LENS_FOCAL_LENGTH, it) }
                if (inf.hasOis) put(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, if (s.ois) 1 else 0)
                put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, if (s.eisMode in inf.eisModes) s.eisMode else 0)
                s.distortion?.takeIf { it in inf.distortionModes }?.let { put(CaptureRequest.DISTORTION_CORRECTION_MODE, it) }

                // ---------- processamento
                val nr = if (s.noiseReduction) s.nrQuality else M.NOISE_REDUCTION_MODE_OFF
                if (nr in inf.nrModes) put(CaptureRequest.NOISE_REDUCTION_MODE, nr)
                val edge = if (s.sharpening) s.edgeQuality else M.EDGE_MODE_OFF
                if (edge in inf.edgeModes) put(CaptureRequest.EDGE_MODE, edge)
                s.hotPixel?.takeIf { it in inf.hotPixelModes }?.let { put(CaptureRequest.HOT_PIXEL_MODE, it) }
                s.shading?.takeIf { it in inf.shadingModes }?.let { put(CaptureRequest.SHADING_MODE, it) }

                if (ispCurve) {
                    put(CaptureRequest.TONEMAP_MODE, M.TONEMAP_MODE_CONTRAST_CURVE)
                    put(CaptureRequest.TONEMAP_CURVE, ispCurve(minOf(inf.maxCurvePoints, 64)))
                }
            } else {
                // Alta velocidade: o Android só aceita o 3A automático, mas respeita compensação, travas e pontos de medição
                put(CaptureRequest.CONTROL_AE_MODE, M.CONTROL_AE_MODE_ON)
                put(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.evIndex.coerceIn(inf.evRange.lower, inf.evRange.upper))
                if (inf.aeLockAvailable) put(CaptureRequest.CONTROL_AE_LOCK, s.aeLock)
                if (inf.awbLockAvailable) put(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)
                meteringPoint?.let { mp ->
                    if (inf.maxRegionsAf > 0) put(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(mp))
                    if (inf.maxRegionsAe > 0) put(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(mp))
                }
            }

            val cb = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(c: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
                    val pr = phys?.let { res.physicalCameraTotalResults[it] } ?: res
                    if (pr.get(CaptureResult.CONTROL_AWB_MODE) == M.CONTROL_AWB_MODE_AUTO || res.get(CaptureResult.CONTROL_AWB_MODE) == M.CONTROL_AWB_MODE_AUTO)
                        (pr.get(CaptureResult.COLOR_CORRECTION_TRANSFORM) ?: res.get(CaptureResult.COLOR_CORRECTION_TRANSFORM))?.let { lastAutoTransform = it }
                    onResult?.invoke(res)
                    if (res.frameNumber == 30L) Log.i("OcreCam", "sessão $mode: tonemap pedido=${r.get(CaptureRequest.TONEMAP_MODE)} aplicado=${res.get(CaptureResult.TONEMAP_MODE)} " +
                        "ev=${res.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION)} iso=${pr.get(CaptureResult.SENSOR_SENSITIVITY)} nr=${res.get(CaptureResult.NOISE_REDUCTION_MODE)} edge=${res.get(CaptureResult.EDGE_MODE)}")
                    onReadout?.invoke(Readout(
                        iso = pr.get(CaptureResult.SENSOR_SENSITIVITY) ?: res.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
                        shutterNs = pr.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: res.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0,
                        focusDiopters = pr.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f,
                        frameDurationNs = pr.get(CaptureResult.SENSOR_FRAME_DURATION) ?: 0,
                        afState = res.get(CaptureResult.CONTROL_AF_STATE) ?: 0,
                        aperture = pr.get(CaptureResult.LENS_APERTURE) ?: 0f,
                        focal = pr.get(CaptureResult.LENS_FOCAL_LENGTH) ?: 0f,
                        gains = pr.get(CaptureResult.COLOR_CORRECTION_GAINS),
                    ))
                }
            }
            synchronized(this) { lastBuilder = b; lastPhys = phys }
            if (cs is CameraConstrainedHighSpeedCaptureSession) {
                cs.setRepeatingBurst(cs.createHighSpeedRequestList(b.build()), cb, handler)
            } else {
                cs.setRepeatingRequest(b.build(), cb, handler)
            }
        } catch (e: IllegalStateException) {
            // sessão trocada ou fechada enquanto o ajuste era montado: a próxima sessão aplica os ajustes de novo
            Log.w(TAG, "apply numa sessão encerrada", e)
        } catch (e: Exception) {
            Log.e(TAG, "apply", e)
            onError?.invoke(e.message ?: "Falha ao aplicar ajustes")
        }
    }

    /** Requisição completa da sessão atual (exposição, cor, foco, zoom, lente física): base do toque para focar. */
    private var lastBuilder: CaptureRequest.Builder? = null
    private var lastPhys: String? = null

    /** Dispara um ciclo de foco automático único (modo AF "toque"). */
    fun triggerAf() {
        val cs = session ?: return
        // alta velocidade só aceita listas de requisições; o foco por toque lá segue pelas regiões da sessão
        if (cs is CameraConstrainedHighSpeedCaptureSession) return
        runCatching {
            // mesma requisição da sessão (ISO, obturador, cor, zoom...): o quadro do gatilho não pisca na gravação
            val req = synchronized(this) {
                val b = lastBuilder ?: return
                fun <T> put(k: Key<T>, v: T) { b.set(k, v); lastPhys?.let { p -> runCatching { b.setPhysicalCameraKey(k, v, p) } } }
                put(CaptureRequest.CONTROL_AF_TRIGGER, M.CONTROL_AF_TRIGGER_START)
                val r = b.build()
                put(CaptureRequest.CONTROL_AF_TRIGGER, M.CONTROL_AF_TRIGGER_IDLE)
                r
            }
            cs.capture(req, null, handler)
        }
    }

    private fun meteringRegion(inf: CameraInfo, m: Metering): MeteringRectangle? {
        val a = inf.activeArray ?: return null
        val f = when (m) { Metering.AVERAGE -> return null; Metering.CENTER -> 0.5f; Metering.SPOT -> 0.08f }
        val w = (a.width() * f).toInt(); val h = (a.height() * f).toInt()
        return MeteringRectangle((a.width() - w) / 2, (a.height() - h) / 2, w, h, MeteringRectangle.METERING_WEIGHT_MAX)
    }

    fun meterAt(nx: Float, ny: Float) {
        val a = info?.activeArray ?: return
        val w = a.width() / 10; val h = a.height() / 10
        val x = (nx * a.width()).toInt() - w / 2; val y = (ny * a.height()).toInt() - h / 2
        meteringPoint = MeteringRectangle(x.coerceIn(0, a.width() - w), y.coerceIn(0, a.height() - h), w, h, MeteringRectangle.METERING_WEIGHT_MAX - 1)
        apply(settings)
        if (settings.autoFocus && settings.afMode == M.CONTROL_AF_MODE_AUTO) triggerAf()
    }

    /** Para de mandar quadros (antes de soltar a superfície do codificador). */
    fun stopRepeating() { runCatching { session?.stopRepeating(); session?.abortCaptures() } }

    fun clearMetering() { meteringPoint = null; apply(settings) }

    private fun nearestPreset(inf: CameraInfo, k: Int): Int {
        val want = when {
            k < 3300 -> M.CONTROL_AWB_MODE_INCANDESCENT
            k < 4500 -> M.CONTROL_AWB_MODE_FLUORESCENT
            k < 6000 -> M.CONTROL_AWB_MODE_DAYLIGHT
            k < 7000 -> M.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            else -> M.CONTROL_AWB_MODE_SHADE
        }
        return if (want in inf.awbModes) want else M.CONTROL_AWB_MODE_AUTO
    }

    private fun ispCurve(n: Int): TonemapCurve {
        val pts = FloatArray(n * 2)
        for (i in 0 until n) {
            val pin = if (i == 0) 0.0 else Math.pow(2.0, -12.0 * (n - 1 - i) / (n - 2).toDouble())
            val pout = OcreLog.encode(pin * 4.0)
            pts[i * 2] = pin.toFloat().coerceIn(0f, 1f)
            pts[i * 2 + 1] = pout.toFloat().coerceIn(0f, 1f)
        }
        pts[0] = 0f; pts[(n - 1) * 2] = 1f
        return TonemapCurve(pts, pts, pts)
    }

    fun close() {
        try { session?.close() } catch (_: Exception) {}
        session = null; lastBuilder = null
        device?.close(); device = null
    }

    fun release() { close(); thread.quitSafely() }

    companion object { const val TAG = "OcreCam" }
}
