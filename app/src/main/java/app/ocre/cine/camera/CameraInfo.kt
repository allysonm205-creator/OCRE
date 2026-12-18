package app.ocre.cine.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.DynamicRangeProfiles
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Tudo que o hardware de uma câmera expõe, lido em tempo de execução (nada fixo no código).
 * Cada controle da interface só aparece se o campo correspondente disser que existe.
 *
 * @param parentId quando não é nulo, esta é uma lente física dentro de uma câmera lógica:
 *   abre-se a câmera [parentId] e o fluxo é direcionado para esta lente.
 */
class CameraInfo(val id: String, val chars: CC, val parentId: String? = null) {
    val openId get() = parentId ?: id
    val isPhysical get() = parentId != null

    val facingBack = chars.get(CC.LENS_FACING) == CC.LENS_FACING_BACK
    val facingExternal = chars.get(CC.LENS_FACING) == CC.LENS_FACING_EXTERNAL
    private val caps = chars.get(CC.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
    val hasRaw = CC.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps
    val manualSensor = CC.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
    val manualPost = CC.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in caps
    val isLogical = CC.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps
    val hlg10: Boolean = CC.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT in caps &&
        (chars.get(CC.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true)
    val hardwareLevel = chars.get(CC.INFO_SUPPORTED_HARDWARE_LEVEL) ?: 0

    // ---- exposição
    val isoRange: Range<Int>? = chars.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)
    val exposureRange: Range<Long>? = chars.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val maxFrameDuration: Long = chars.get(CC.SENSOR_INFO_MAX_FRAME_DURATION) ?: 0
    val evRange: Range<Int> = chars.get(CC.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
    val evStep: Rational = chars.get(CC.CONTROL_AE_COMPENSATION_STEP) ?: Rational(1, 1)
    val aeModes = chars.get(CC.CONTROL_AE_AVAILABLE_MODES)?.toList() ?: listOf(1)
    val antibandingModes = chars.get(CC.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)?.toList() ?: emptyList()
    val aeLockAvailable = chars.get(CC.CONTROL_AE_LOCK_AVAILABLE) == true
    val postRawBoost: Range<Int>? = chars.get(CC.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE)?.takeIf { it.upper > it.lower }
    val lowLightBoost = aeModes.contains(6) // CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY (Android 15)
    val maxRegionsAe = chars.get(CC.CONTROL_MAX_REGIONS_AE) ?: 0
    val maxRegionsAf = chars.get(CC.CONTROL_MAX_REGIONS_AF) ?: 0

    // ---- balanço de branco / cor
    val awbModes = chars.get(CC.CONTROL_AWB_AVAILABLE_MODES)?.toList() ?: listOf(1)
    val awbLockAvailable = chars.get(CC.CONTROL_AWB_LOCK_AVAILABLE) == true
    val aberrationModes = chars.get(CC.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)?.toList() ?: emptyList()
    val effects = chars.get(CC.CONTROL_AVAILABLE_EFFECTS)?.toList() ?: emptyList()

    // ---- foco / lente
    val afModes = chars.get(CC.CONTROL_AF_AVAILABLE_MODES)?.toList() ?: emptyList()
    val minFocusDiopters: Float = chars.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val hyperfocal: Float = chars.get(CC.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f
    val hasManualFocus get() = minFocusDiopters > 0f
    val focalLengths = chars.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList()
    val apertures = chars.get(CC.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList()
    val ndFilters = chars.get(CC.LENS_INFO_AVAILABLE_FILTER_DENSITIES)?.toList() ?: emptyList()
    val oisModes = chars.get(CC.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList() ?: emptyList()
    val hasOis get() = oisModes.contains(1)
    val eisModes = chars.get(CC.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList() ?: emptyList()
    val zoomRange: Range<Float> = chars.get(CC.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 1f)
    val hasFlash = chars.get(CC.FLASH_INFO_AVAILABLE) == true
    val distortionModes = chars.get(CC.DISTORTION_CORRECTION_AVAILABLE_MODES)?.toList() ?: emptyList()

    // ---- processamento
    val nrModes = chars.get(CC.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.toList() ?: emptyList()
    val edgeModes = chars.get(CC.EDGE_AVAILABLE_EDGE_MODES)?.toList() ?: emptyList()
    val hotPixelModes = chars.get(CC.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES)?.toList() ?: emptyList()
    val shadingModes = chars.get(CC.SHADING_AVAILABLE_MODES)?.toList() ?: emptyList()
    val maxCurvePoints = chars.get(CC.TONEMAP_MAX_CURVE_POINTS) ?: 0
    val toneModes = chars.get(CC.TONEMAP_AVAILABLE_TONE_MAP_MODES)?.toList() ?: emptyList()
    val canIspCurve get() = toneModes.contains(0) && maxCurvePoints >= 32

    // ---- sensor
    val whiteLevel = chars.get(CC.SENSOR_INFO_WHITE_LEVEL) ?: 1023
    val cfa = chars.get(CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: 0
    val blackPattern = chars.get(CC.SENSOR_BLACK_LEVEL_PATTERN)
    val colorTransform1: ColorSpaceTransform? = chars.get(CC.SENSOR_COLOR_TRANSFORM1)
    val colorTransform2: ColorSpaceTransform? = chars.get(CC.SENSOR_COLOR_TRANSFORM2)
    val forward1: ColorSpaceTransform? = chars.get(CC.SENSOR_FORWARD_MATRIX1)
    val forward2: ColorSpaceTransform? = chars.get(CC.SENSOR_FORWARD_MATRIX2)
    val illuminant1 = chars.get(CC.SENSOR_REFERENCE_ILLUMINANT1) ?: 21
    val illuminant2 = chars.get(CC.SENSOR_REFERENCE_ILLUMINANT2)?.toInt() ?: 17
    val timestampRealtime = chars.get(CC.SENSOR_INFO_TIMESTAMP_SOURCE) == CC.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    val activeArray: Rect? = chars.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    private val physicalSize = chars.get(CC.SENSOR_INFO_PHYSICAL_SIZE)

    /** Distância focal equivalente em full frame (35 mm). */
    val equivFocal: Int = run {
        val f = focalLengths.firstOrNull() ?: 0f
        val p = physicalSize
        if (f <= 0f || p == null) 0 else (f * 43.27f / hypot(p.width, p.height)).roundToInt()
    }

    private val map = chars.get(CC.SCALER_STREAM_CONFIGURATION_MAP)

    val videoModes: List<VideoMode> = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        .filter { it.width >= 1280 && isVideoAspect(it) }
        .map { s ->
            val minDur = map!!.getOutputMinFrameDuration(SurfaceTexture::class.java, s)
            VideoMode(s, if (minDur > 0) (1e9 / minDur).roundToInt() else 30)
        }
        .sortedByDescending { it.size.width * it.size.height }

    val fpsRanges: List<Range<Int>> = chars.get(CC.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()

    /** Câmera lenta (não disponível para lentes físicas: o Android não permite sessão de alta velocidade nelas). */
    val highSpeed: List<Pair<Size, Int>> = if (parentId != null || map == null) emptyList() else
        map.highSpeedVideoSizes.flatMap { s ->
            map.getHighSpeedVideoFpsRangesFor(s).filter { it.lower == it.upper }.map { s to it.upper }
        }.distinct().sortedWith(compareByDescending<Pair<Size, Int>> { it.second }.thenByDescending { it.first.width })

    val rawModes: List<VideoMode> = if (!hasRaw || map == null) emptyList() else
        (map.getOutputSizes(ImageFormat.RAW_SENSOR) ?: emptyArray()).map { s ->
            val d = map.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, s)
            VideoMode(s, if (d > 0) (1e9 / d).roundToInt() else 30)
        }.sortedByDescending { it.size.width * it.size.height }

    val label: String get() = buildString {
        append(when { facingExternal -> "Externa"; facingBack -> "Traseira"; else -> "Frontal" })
        if (equivFocal > 0) append(" ${equivFocal}mm")
        if (isLogical) append(" (auto)")
    }

    /** Rótulo curto para o trilho lateral (duas linhas). */
    val shortLabel: String get() {
        val top = when { facingExternal -> "EXTERNA"; facingBack -> "TRÁS"; else -> "FRENTE" }
        val bottom = when { isLogical -> "auto"; equivFocal > 0 -> "${equivFocal}mm"; else -> "cam $id" }
        return "$top\n$bottom"
    }

    companion object {
        private fun isVideoAspect(s: Size): Boolean {
            val r = s.width.toFloat() / s.height
            return r in 1.7f..1.8f || r in 2.3f..2.45f || r in 1.3f..1.34f
        }

        /** Todas as câmeras públicas + as lentes físicas escondidas dentro das câmeras lógicas. */
        fun all(cm: CameraManager): List<CameraInfo> {
            val out = mutableListOf<CameraInfo>()
            val seen = mutableSetOf<String>()
            for (id in cm.cameraIdList) {
                val ch = cm.getCameraCharacteristics(id)
                out += CameraInfo(id, ch); seen += id
            }
            for (logical in out.toList().filter { it.isLogical }) {
                for (pid in logical.chars.physicalCameraIds) {
                    if (pid in seen) continue
                    try {
                        out += CameraInfo(pid, cm.getCameraCharacteristics(pid), logical.id); seen += pid
                    } catch (e: Exception) { Log.w("OcreCam", "lente física $pid inacessível", e) }
                }
            }
            return out.filter { it.videoModes.isNotEmpty() }
                .sortedWith(compareBy<CameraInfo>({ !it.facingBack }, { it.isLogical.not() }, { it.equivFocal }))
        }
    }
}

data class VideoMode(val size: Size, val maxFps: Int) {
    val label get() = "${size.width}×${size.height}"
}
