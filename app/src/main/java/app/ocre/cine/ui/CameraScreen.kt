package app.ocre.cine.ui

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ocre.cine.CineViewModel
import app.ocre.cine.Fmt
import app.ocre.cine.Guide
import app.ocre.cine.UiState
import app.ocre.cine.camera.CameraInfo
import app.ocre.cine.camera.CaptureMode
import app.ocre.cine.gl.GlRenderer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ln
import kotlin.math.roundToInt

private enum class Dial { ISO, SHUTTER, WB, FOCUS, EV, IRIS, LENS, NONE }

/** Onde cada coisa fica na tela, em dp. A estrutura é a mesma em todos os temas; muda o estilo. */
private data class Lay(
    val portrait: Boolean, val img: Rect, val w: Float, val h: Float,
    val cutL: Float, val cutT: Float, val cutR: Float, val cutB: Float, val paramsH: Float,
)

private fun fit(area: Rect, aspect: Float): Rect {
    val aw = area.width; val ah = area.height
    if (aw <= 0f || ah <= 0f) return area
    val (w, h) = if (aw / ah > aspect) ah * aspect to ah else aw to aw / aspect
    val l = area.left + (aw - w) / 2; val t = area.top + (ah - h) / 2
    return Rect(l, t, l + w, t + h)
}

private const val PORTRAIT_TOP = 60f
private const val LAND_LEFT = 76f
private const val LAND_RIGHT = 136f

private fun layoutFor(portrait: Boolean, w: Float, h: Float, cl: Float, ct: Float, cr: Float, cb: Float, t: ThemeSpec, aspect: Float): Lay {
    val knobs = t.params == ParamSkin.KNOBS
    val paramsH = if (knobs) (if (portrait) 108f else 92f) else 56f
    val area = when {
        t.overlay -> Rect(0f, 0f, w, h)
        portrait -> {
            val top = ct + PORTRAIT_TOP
            val stack = cb + 12f + 84f + 12f + 38f + 12f + paramsH + 12f
            Rect(12f, top, w - 12f, h - stack)
        }
        else -> Rect(cl + LAND_LEFT, ct + 10f, w - cr - LAND_RIGHT, h - cb - 10f - paramsH - 10f)
    }
    return Lay(portrait, fit(area, aspect), w, h, cl, ct, cr, cb, paramsH)
}

/**
 * Tela da câmera. Em pé: barra no topo, imagem no meio e os controles embaixo, ao alcance do polegar.
 * Deitado: atalhos à esquerda, gravação à direita e a exposição numa faixa sob a imagem.
 * A imagem fica livre: nada é desenhado por cima dela, exceto no tema Noturno, que é um HUD.
 */
@Composable
fun CameraScreen(vm: CineViewModel, pickFolder: () -> Unit) {
    val s by vm.ui.collectAsStateWithLifecycle()
    var dial by remember { mutableStateOf(Dial.NONE) }
    var settings by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableIntStateOf(-1) }
    val density = LocalDensity.current
    val spec = Themes.of(s.visual)

    BoxWithConstraints(Modifier.fillMaxSize().background(spec.bg)) {
        val w = maxWidth.value; val h = maxHeight.value
        val portrait = h > w
        val cut = WindowInsets.displayCutout
        val ld = LocalLayoutDirection.current
        val dd = density.density
        val cl = cut.getLeft(density, ld) / dd; val cr = cut.getRight(density, ld) / dd
        val ct = cut.getTop(density) / dd; val cb = cut.getBottom(density) / dd
        val fa = s.frameSize.width.toFloat() / s.frameSize.height * s.desqueeze
        val aspect = if (s.imagePortrait) 1f / fa else fa
        val lay = layoutFor(portrait, w, h, cl, ct, cr, cb, spec, aspect)
        val imgPx = Rect(lay.img.left * dd, lay.img.top * dd, lay.img.right * dd, lay.img.bottom * dd)

        SideEffect {
            vm.setPreviewFrame(GlRenderer.PreviewFrame(imgPx.left, imgPx.top, imgPx.right, imgPx.bottom,
                spec.frameRadius * dd, spec.bg.toArgb(), spec.blurBg))
        }

        // ao trocar de lente ou modo, fecha o painel: o controle aberto pode não existir na lente nova
        LaunchedEffect(s.camIndex, s.mode) { dial = Dial.NONE }
        var tap by remember { mutableStateOf<Offset?>(null) }
        var tapKey by remember { mutableIntStateOf(0) }
        Preview(vm, s, imgPx) { o, inside ->
            dial = Dial.NONE
            if (inside) { tap = o; tapKey++ }
        }
        Overlays(s, imgPx, spec)
        SwitchCurtain(s, imgPx)

        // o resto troca de tema com uma transição suave; a imagem (acima) não pisca
        val sheet by animateFloatAsState(if (settings) 1f else 0f, Motion.gentle(), label = "sheet")
        Crossfade(s.visual, animationSpec = tween(380), label = "theme") { v ->
            ProvideSpec(Themes.of(v), s.systemAccent) {
                Box(Modifier.fillMaxSize()) {
                    Decor(imgPx)
                    FocusRing(tap, tapKey)
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val k = 1f - 0.06f * sheet; scaleX = k; scaleY = k; alpha = 1f - 0.5f * sheet
                    }) {
                        Chrome(s, vm, lay, dial, { d -> dial = if (dial == d) Dial.NONE else d }) {
                            settingsPage = if (s.mode == CaptureMode.RAW) 2 else -1; settings = true
                        }
                    }
                    Toast(s.message ?: s.busy, Modifier.align(Alignment.TopCenter).padding(top = (lay.cutT + 62).dp))
                }
            }
        }
        // Ajustes sobem como uma folha do iOS 27; a câmera atrás recua um pouco.
        // Ficam fora da troca de tema: mudam de cor sem perder a rolagem.
        ProvideSpec(spec, s.systemAccent) {
            AnimatedVisibility(
                settings,
                enter = slideInVertically(Motion.gentle()) { it } + fadeIn(tween(160)),
                exit = slideOutVertically(spring(dampingRatio = 1f, stiffness = 420f)) { it } + fadeOut(tween(220, 60)),
            ) {
                SettingsPanel(s, vm, pickFolder, settingsPage, { settingsPage = it }) { settings = false }
            }
        }
    }
}

// ------------------------------------------------------------------ monitor

@Composable
private fun <T> rememberUpdated(v: T): MutableState<T> {
    val st = remember { mutableStateOf(v) }
    st.value = v
    return st
}

@Composable
private fun Preview(vm: CineViewModel, s: UiState, img: Rect, onTap: (Offset, Boolean) -> Unit) {
    val info = s.camera
    val r = rememberUpdated(img)
    AndroidView(
        modifier = Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { o ->
                    val rc = r.value
                    val inside = rc.contains(o)
                    onTap(o, inside)
                    if (inside) vm.meterAt((o.x - rc.left) / rc.width, (o.y - rc.top) / rc.height)
                })
            }
            .pointerInput(info?.id) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (vmMode(vm) == CaptureMode.SLOWMO) return@detectTransformGestures
                    val zr = info?.zoomRange ?: return@detectTransformGestures
                    if (zr.upper > zr.lower && zoom != 1f) vm.setCap { it.copy(zoom = (it.zoom * zoom).coerceIn(zr.lower, zr.upper)) }
                }
            },
        factory = { c ->
            SurfaceView(c).apply {
                holder.setFormat(PixelFormat.RGBA_1010102)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {}
                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) = vm.attachPreview(h.surface, w, hh)
                    override fun surfaceDestroyed(h: SurfaceHolder) = vm.attachPreview(null, 0, 0)
                })
            }
        },
    )
}

/** Marca onde a luz e o foco foram medidos: cresce, encolhe com mola e some. */
@Composable
private fun FocusRing(at: Offset?, key: Int) {
    if (at == null) return
    val accent = LocalAccent.current
    val a = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(key) { a.snapTo(0f); a.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 300f)) }
    LaunchedEffect(key) { fade.snapTo(1f); delay(1100); fade.animateTo(0f, tween(400)) }
    Canvas(Modifier.fillMaxSize()) {
        val r = 34.dp.toPx() * (1.5f - 0.5f * a.value)
        drawRoundRect(accent.copy(alpha = fade.value), Offset(at.x - r, at.y - r), Size(2 * r, 2 * r), CornerRadius(r * 0.35f), style = Stroke(1.5.dp.toPx()))
    }
}

/** Cortina rápida ao trocar de lente ou modo: esconde o salto da reconfiguração. */
@Composable
private fun SwitchCurtain(s: UiState, img: Rect) {
    val key = "${s.camIndex}/${s.mode}"
    val a = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(key) {
        if (first) { first = false; return@LaunchedEffect }
        a.snapTo(0.85f); a.animateTo(0f, tween(450, delayMillis = 250))
    }
    if (a.value > 0f) Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black.copy(alpha = a.value), img.topLeft, img.size) }
}

/** O que vai em volta da imagem: moldura, cantoneiras, textura. Nunca cobre a imagem (só o HUD do Noturno). */
@Composable
private fun Decor(img: Rect) {
    val t = LocalSpec.current
    Canvas(Modifier.fillMaxSize()) {
        val rad = t.frameRadius.dp.toPx()
        val hole = Path().apply { addRoundRect(RoundRect(img, CornerRadius(rad))) }
        when (t.visual) {
            Visual.ANALOGICO -> clipPath(hole, ClipOp.Difference) {
                var y = 0f
                while (y < size.height) { drawLine(Color.White.copy(alpha = 0.018f), Offset(0f, y), Offset(size.width, y), 1f); y += 3f }
                val b = 8.dp.toPx()
                drawRoundRect(Color(0xFF0C0C0D), img.topLeft - Offset(b, b), Size(img.width + 2 * b, img.height + 2 * b), CornerRadius(rad + b))
                drawRoundRect(Color.White.copy(alpha = 0.06f), img.topLeft - Offset(b, b), Size(img.width + 2 * b, img.height + 2 * b), CornerRadius(rad + b), style = Stroke(1f))
            }
            Visual.AURORA -> drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.White.copy(alpha = 0.08f)), img.top, img.bottom),
                img.topLeft, img.size, CornerRadius(rad), style = Stroke(1.dp.toPx()))
            Visual.AMBAR -> drawRoundRect(Color(0x1AFFECD2), img.topLeft, img.size, CornerRadius(rad), style = Stroke(1.dp.toPx()))
            Visual.INSTRUMENTO -> {
                val L = 16.dp.toPx(); val o = 5.dp.toPx(); val sw = 1.5.dp.toPx(); val c = t.text.copy(alpha = 0.7f)
                listOf(Offset(img.left - o, img.top - o) to Offset(1f, 1f), Offset(img.right + o, img.top - o) to Offset(-1f, 1f),
                    Offset(img.left - o, img.bottom + o) to Offset(1f, -1f), Offset(img.right + o, img.bottom + o) to Offset(-1f, -1f)).forEach { (p, d) ->
                    drawLine(c, p, p + Offset(L * d.x, 0f), sw); drawLine(c, p, p + Offset(0f, L * d.y), sw)
                }
            }
            Visual.NOTURNO -> {
                val c = t.accent.copy(alpha = 0.8f); val cx = img.center.x; val cy = img.center.y; val r = 26.dp.toPx(); val L = 9.dp.toPx(); val sw = 1.2.dp.toPx()
                listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f).forEach { (dx, dy) ->
                    val p = Offset(cx + dx * r, cy + dy * r)
                    drawLine(c, p, p - Offset(dx * L, 0f), sw); drawLine(c, p, p - Offset(0f, dy * L), sw)
                }
                drawCircle(c, 1.6.dp.toPx(), img.center)
                drawLine(c.copy(alpha = 0.5f), Offset(cx - r * 3.2f, cy), Offset(cx - r * 1.6f, cy), sw)
                drawLine(c.copy(alpha = 0.5f), Offset(cx + r * 1.6f, cy), Offset(cx + r * 3.2f, cy), sw)
            }
            else -> {}
        }
    }
}

@Composable
private fun Overlays(s: UiState, img: Rect, t: ThemeSpec) {
    val tilt = rememberTilt(s.level, s.displayRotation)
    val recAlpha by animateFloatAsState(if (s.recording) 1f else 0f, tween(250), label = "rec")
    Canvas(Modifier.fillMaxSize()) {
        val rad = t.frameRadius.dp.toPx()
        if (s.grid) for (i in 1..2) {
            val x = img.left + img.width * i / 3; val y = img.top + img.height * i / 3
            drawLine(Color.White.copy(alpha = 0.22f), Offset(x, img.top), Offset(x, img.bottom), 1.2f)
            drawLine(Color.White.copy(alpha = 0.22f), Offset(img.left, y), Offset(img.right, y), 1.2f)
        }
        if (s.guide != Guide.NONE) {
            val r = s.guide.ratio
            val gw: Float; val gh: Float
            if (r > img.width / img.height) { gw = img.width; gh = gw / r } else { gh = img.height; gw = gh * r }
            val tl = Offset(img.left + (img.width - gw) / 2, img.top + (img.height - gh) / 2)
            val shade = Color.Black.copy(alpha = 0.5f)
            clipPath(Path().apply { addRoundRect(RoundRect(img, CornerRadius(rad))) }) {
                drawRect(shade, img.topLeft, Size(img.width, tl.y - img.top))
                drawRect(shade, Offset(img.left, tl.y + gh), Size(img.width, tl.y - img.top))
                drawRect(shade, Offset(img.left, tl.y), Size(tl.x - img.left, gh))
                drawRect(shade, Offset(tl.x + gw, tl.y), Size(tl.x - img.left, gh))
            }
            drawRect(Color.White.copy(alpha = 0.5f), tl, Size(gw, gh), style = Stroke(1.5f))
        }
        if (s.level && abs(tilt) > 0.6f) {
            val c = img.center
            val len = img.width.coerceAtMost(img.height) * 0.16f
            val a = Math.toRadians(tilt.toDouble())
            val dx = (Math.cos(a) * len).toFloat(); val dy = (Math.sin(a) * len).toFloat()
            drawLine(Color.White.copy(alpha = 0.75f), Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), 2.5f)
            drawLine(Color.White.copy(alpha = 0.35f), Offset(c.x - len * 1.25f, c.y), Offset(c.x - len * 1.08f, c.y), 2f)
            drawLine(Color.White.copy(alpha = 0.35f), Offset(c.x + len * 1.08f, c.y), Offset(c.x + len * 1.25f, c.y), 2f)
        }
        if (recAlpha > 0f) {
            val sw = 4.dp.toPx()
            drawRoundRect(t.rec.copy(alpha = recAlpha), img.topLeft + Offset(sw / 2, sw / 2), Size(img.width - sw, img.height - sw),
                CornerRadius((rad - sw / 2).coerceAtLeast(0f)), style = Stroke(sw))
        }
    }
}

@Composable
private fun rememberTilt(enabled: Boolean, rotation: Int): Float {
    val ctx = LocalContext.current
    var tilt by remember { mutableFloatStateOf(0f) }
    DisposableEffect(enabled, rotation) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (abs(e.values[2]) > 0.8f * SensorManager.GRAVITY_EARTH) { tilt = 0f; return }
                val deg = Math.toDegrees(atan2(e.values[0].toDouble(), e.values[1].toDouble())).toFloat()
                val upright = when (rotation) { 90 -> 90f; 270 -> -90f; 180 -> 180f; else -> 0f }
                var t = deg - upright; if (t > 180f) t -= 360f; if (t < -180f) t += 360f
                tilt = tilt * 0.85f + t * 0.15f
            }
            override fun onAccuracyChanged(p0: Sensor?, p1: Int) {}
        }
        if (enabled) sm.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
        onDispose { sm.unregisterListener(l) }
    }
    return tilt
}

// ------------------------------------------------------------------ controles

@Composable
private fun Chrome(s: UiState, vm: CineViewModel, lay: Lay, dial: Dial, onDial: (Dial) -> Unit, openSettings: () -> Unit) {
    val icons: @Composable () -> Unit = {
        GlassIcon(Icons.Rounded.Settings, "Ajustes") { openSettings() }
        GlassIcon(
            when (s.view) { 0 -> Icons.Rounded.Contrast; 2 -> Icons.Rounded.Palette; else -> Icons.Rounded.Visibility }, "Modo do monitor",
            active = s.view != 1,
        ) { vm.update(false) { it.copy(view = when (it.view) { 1 -> 0; 0 -> 2; else -> 1 }) } }
    }
    val icons2: @Composable () -> Unit = {
        GlassIcon(if (s.audio) Icons.Rounded.Mic else Icons.Rounded.MicOff, "Áudio", active = !s.audio) {
            // o gravador já em curso não muda: o som vale para a próxima gravação
            if (s.recording) vm.toast("Pare a gravação para ligar ou desligar o som") else vm.update(false) { it.copy(audio = !it.audio) }
        }
        GlassIcon(Icons.Rounded.BarChart, "Forma de onda e histograma", active = s.scopesOn) { vm.update(false) { it.copy(scopesOn = !it.scopesOn) } }
    }
    val scopesAt = Modifier.offset { IntOffset(((lay.img.left + 10) * density).roundToInt(), ((lay.img.top + 10) * density).roundToInt()) }
    val panel: @Composable (Modifier) -> Unit = { m ->
        AnimatedVisibility(
            dial != Dial.NONE, m,
            enter = fadeIn(tween(140)) + scaleIn(Motion.bouncy(), initialScale = 0.86f, transformOrigin = TransformOrigin(0.5f, 1f)) +
                slideInVertically(Motion.fluid()) { it / 4 },
            exit = fadeOut(tween(120)) + scaleOut(tween(160), targetScale = 0.92f, transformOrigin = TransformOrigin(0.5f, 1f)),
        ) {
            var last by remember { mutableStateOf(Dial.ISO) }
            if (dial != Dial.NONE) last = dial
            AnimatedContent(last, transitionSpec = { (fadeIn(tween(160)) + scaleIn(Motion.fluid(), 0.96f)) togetherWith fadeOut(tween(90)) }, label = "dialc") { d ->
                if (d == Dial.LENS) LensPanel(s, vm) else DialPanel(d, s, vm)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (lay.portrait) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = (lay.cutT + 7).dp, start = 14.dp, end = 14.dp).height(46.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.springIn(0), horizontalArrangement = Arrangement.spacedBy(8.dp)) { icons() }
                Box(Modifier.weight(1f).springIn(20), contentAlignment = Alignment.Center) { StatusPill(s, stacked = false) { openSettings() } }
                Row(Modifier.springIn(40), horizontalArrangement = Arrangement.spacedBy(8.dp)) { icons2() }
            }
            ScopesBox(s, scopesAt)
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = (lay.cutB + 12).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                panel(Modifier.padding(bottom = 10.dp))
                Box(Modifier.springIn(60, dy = 16.dp)) { ParamBar(s, dial, onDial, lay.paramsH) }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.height(38.dp).springIn(90, dy = 16.dp), contentAlignment = Alignment.Center) { ModeSelector(s, vm, vertical = false) }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().height(84.dp).springIn(120, dy = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { FlipButton(s, vm) }
                    Shutter(s.recording, s.mode == CaptureMode.RAW) { vm.toggleRecord() }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { LensButton(s, dial == Dial.LENS) { onDial(Dial.LENS) } }
                }
            }
        } else {
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = (lay.cutL + 14).dp).springIn(0),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { icons(); icons2() }
            ScopesBox(s, scopesAt)
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = (lay.cutR + 10).dp).width(116.dp).springIn(60),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ModeSelector(s, vm, vertical = true)
                Shutter(s.recording, s.mode == CaptureMode.RAW) { vm.toggleRecord() }
                FlipButton(s, vm)
            }
            val left = lay.cutL + LAND_LEFT; val right = lay.cutR + LAND_RIGHT
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = left.dp, bottom = (lay.cutB + 10).dp).width((lay.w - left - right).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                panel(Modifier.padding(bottom = 10.dp).widthIn(max = 560.dp))
                Row(Modifier.fillMaxWidth().height(lay.paramsH.dp).springIn(90, dy = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusPill(s, stacked = true) { openSettings() }
                    Box(Modifier.weight(1f)) { ParamBar(s, dial, onDial, lay.paramsH) }
                    LensButton(s, dial == Dial.LENS) { onDial(Dial.LENS) }
                }
            }
        }
    }
}

@Composable
private fun ScopesBox(s: UiState, m: Modifier) {
    AnimatedVisibility(s.scopesOn, m,
        enter = fadeIn(tween(160)) + scaleIn(Motion.bouncy(), initialScale = 0.85f, transformOrigin = TransformOrigin(0f, 0f)),
        exit = fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.9f, transformOrigin = TransformOrigin(0f, 0f))) { ScopesCard(s) }
}

// ------------------------------------------------------------------ status

@Composable
private fun StatusPill(s: UiState, stacked: Boolean, onClick: () -> Unit) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val bg by animateColorAsState(if (s.recording) t.rec.copy(alpha = 0.92f) else t.ctrl, Motion.colorTween(), label = "pill")
    val fg = if (s.recording) Color.White else t.text
    val line1 = when (s.mode) {
        CaptureMode.VIDEO -> if (stacked) "${resLabel(s.videoSize.height)} · ${s.fps} · ${if (s.tenBitActive) "10" else "8"}b"
            else "${resLabel(s.videoSize.height)} · ${s.fps} · ${if (s.tenBitActive) "10" else "8"} bits"
        CaptureMode.RAW -> s.rawPlan?.let { "RAW ${it.outW}×${it.outH} · ${it.fps}" } ?: "RAW"
        CaptureMode.SLOWMO -> s.slowmo?.let { "Lento · ${it.second} fps" } ?: "Câmera lenta"
    }
    val rate = when (s.mode) {
        CaptureMode.RAW -> s.rawPlan?.mbPerSec?.times(1e6)
        else -> minOf(s.bitrateMbps, s.codec.maxMbps) * 1e6 / 8 + 40_000
    } ?: 0.0
    val remain = if (rate > 0) s.storage.freeBytes / rate else 0.0
    val src = remember { MutableInteractionSource() }
    Box(
        Modifier.then(if (stacked) Modifier.widthIn(max = 160.dp) else Modifier)
            .pressScale(src).ctrlSurface(fill = bg).clickable(interactionSource = src, indication = null, enabled = !s.recording, onClick = onClick)
            .animateContentSize(Motion.fluid()).padding(horizontal = 14.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (s.recording) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val a by animateFloatAsState(if (s.recSeconds.toInt() % 2 == 0) 1f else 0.3f, tween(400), label = "dotA")
                Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(Color.White))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Fmt.duration(s.recSeconds), style = Ocre.valor.copy(fontSize = 15.sp, color = fg))
                    val sub = if (s.mode == CaptureMode.RAW) "${s.rawWritten} quadros" + (if (s.rawDropped > 0) " · ${s.rawDropped} perdidos" else "") else Fmt.bytes(s.recBytes)
                    Text(sub, style = Ocre.legenda.copy(color = fg.copy(alpha = 0.85f), fontSize = 10.sp))
                }
            }
        } else {
            Column(horizontalAlignment = if (stacked) Alignment.Start else Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (t.capsLabels) line1.uppercase() else line1, style = Ocre.valor.copy(fontSize = 12.sp, color = fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (s.thermal >= 2) Icon(Icons.Rounded.Thermostat, "Aquecendo", tint = if (s.thermal >= 4) t.rec else Ocre.Aviso, modifier = Modifier.size(14.dp))
                }
                val curve = when (s.mode) { CaptureMode.VIDEO -> s.activeCurve.short; CaptureMode.RAW -> "DNG"; else -> "Rec.709" }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (t.capsLabels) curve.uppercase() else curve, style = Ocre.legenda.copy(color = accent, fontSize = 10.sp), maxLines = 1)
                    if (s.storage.freeBytes >= 0) Text("· " + Fmt.minutes(remain), style = Ocre.legenda.copy(fontSize = 10.sp, color = t.text2), maxLines = 1)
                }
            }
        }
    }
}

private fun resLabel(h: Int) = if (h >= 2160) "4K" else "${h}p"

@Composable
private fun Toast(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    val t = LocalSpec.current
    AnimatedVisibility(
        text != null, modifier,
        enter = fadeIn(tween(160)) + scaleIn(Motion.bouncy(), initialScale = 0.6f, transformOrigin = TransformOrigin(0.5f, 0f)) + slideInVertically(Motion.fluid()) { -it },
        exit = fadeOut(tween(200)) + scaleOut(tween(220), targetScale = 0.7f, transformOrigin = TransformOrigin(0.5f, 0f)),
    ) {
        Text(last, style = Ocre.resumo.copy(color = t.text),
            modifier = Modifier.widthIn(max = 460.dp).ctrlSurface(RoundedCornerShape(22.dp), t.surfaceHi.copy(alpha = 0.97f)).padding(horizontal = 18.dp, vertical = 10.dp))
    }
}

@Composable
private fun ScopesCard(s: UiState) {
    val sc = s.scopes
    val t = LocalSpec.current
    val accent = LocalAccent.current
    Column(Modifier.width(196.dp).ctrlSurface(RoundedCornerShape(if (t.radius >= 999) 18.dp else (t.radius + 2).dp), Color(0xB3000000)).padding(10.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.5f))) {
            if (sc.wfW > 0) {
                val cw = size.width / sc.wfW; val ch = size.height / sc.wfH
                var mx = 1
                for (v in sc.waveform) if (v > mx) mx = v
                for (y in 0 until sc.wfH) for (x in 0 until sc.wfW) {
                    val v = sc.waveform[y * sc.wfW + x]
                    if (v > 0) drawRect(Color.White.copy(alpha = (0.2f + 0.8f * v / mx).coerceAtMost(0.9f)), Offset(x * cw, y * ch), Size(cw + 0.5f, ch + 0.5f))
                }
            }
            listOf(0.1f, 0.5f, 0.9f).forEach { l -> drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, size.height * (1 - l)), Offset(size.width, size.height * (1 - l)), 1f) }
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val bw = size.width / sc.histogram.size
            sc.histogram.forEachIndexed { i, v -> drawRect(Color.White.copy(alpha = 0.7f), Offset(i * bw, size.height * (1 - v)), Size(bw * 0.8f, size.height * v)) }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sc.clipped > 0.01f) Text("%.0f%% estourado".format(sc.clipped * 100), style = Ocre.legenda.copy(color = t.rec))
            else Text("Sem áreas estouradas", style = Ocre.legenda.copy(color = Color.White.copy(alpha = 0.75f)))
            Spacer(Modifier.weight(1f))
            if (s.audio) AudioDots(s.audioDb, accent, t.rec)
        }
    }
}

@Composable
private fun AudioDots(db: Float, accent: Color, rec: Color) {
    val p = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(8) { i ->
            val on = p * 8 > i
            Box(Modifier.size(width = 4.dp, height = 10.dp).clip(RoundedCornerShape(2.dp))
                .background(if (!on) Color.White.copy(alpha = 0.2f) else if (i >= 7) rec else if (i >= 5) Ocre.Aviso else accent))
        }
    }
}

// ------------------------------------------------------------------ modos, gravar, lentes

@Composable
private fun ModeSelector(s: UiState, vm: CineViewModel, vertical: Boolean) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val info = s.camera
    val modes = listOf(CaptureMode.SLOWMO, CaptureMode.VIDEO, CaptureMode.RAW).filter { s.offers(it) }
    fun label(m: CaptureMode) = when (m) { CaptureMode.SLOWMO -> "Lento"; CaptureMode.VIDEO -> "Vídeo"; CaptureMode.RAW -> "RAW" }
    val track: Modifier = when (t.visual) {
        Visual.AURORA -> Modifier.ctrlSurface().padding(3.dp)
        Visual.ANALOGICO -> Modifier.clip(RoundedCornerShape(7.dp)).background(Color(0xFF0F0F10)).border(1.dp, Color.Black, RoundedCornerShape(7.dp)).padding(3.dp)
        else -> Modifier.padding(2.dp)
    }
    SlidingSelector(
        modes, s.mode, { m -> vm.setMode(m) },
        modifier = track, vertical = vertical, enabled = !s.recording,
        spacing = if (t.visual == Visual.AURORA || t.visual == Visual.ANALOGICO) 0.dp else 6.dp,
        indicator = { m ->
            when (t.visual) {
                Visual.AURORA -> Box(m.clip(CircleShape).background(t.sel).border(0.6.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.15f))), CircleShape))
                Visual.ANALOGICO -> Box(m.clip(RoundedCornerShape(5.dp)).background(Brush.verticalGradient(listOf(Color(0xFFD8D6D0), Color(0xFF9E9C96)))))
                Visual.MONOLITO -> Box(m.clip(CircleShape).background(t.text))
                Visual.INSTRUMENTO -> Box(m.border(1.dp, accent, RoundedCornerShape(4.dp)))
                Visual.NOTURNO -> Box(m, contentAlignment = Alignment.BottomCenter) { Box(Modifier.fillMaxWidth(0.7f).height(2.dp).background(accent)) }
                Visual.AMBAR -> Box(m, contentAlignment = Alignment.BottomCenter) { Box(Modifier.padding(bottom = 2.dp).size(5.dp).clip(CircleShape).background(accent)) }
            }
        },
    ) { m, on ->
        val fg by animateColorAsState(
            when {
                !on -> t.text2
                t.visual == Visual.MONOLITO -> t.bg
                t.visual == Visual.ANALOGICO -> Color(0xFF1A1A1C)
                t.visual == Visual.INSTRUMENTO || t.visual == Visual.AMBAR -> accent
                else -> t.text
            }, Motion.colorTween(), label = "modefg",
        )
        val txt = if (t.capsLabels) label(m).uppercase() else label(m)
        Text(txt, style = Ocre.valor.copy(fontSize = 13.sp, color = fg, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
            letterSpacing = if (t.capsLabels) 1.2.sp else 0.sp),
            modifier = Modifier.padding(horizontal = if (vertical) 12.dp else 16.dp, vertical = 7.dp))
    }
}

/** Botão de gravar: o centro vira um quadrado arredondado ao gravar, com mola elástica. */
@Composable
private fun Shutter(recording: Boolean, raw: Boolean, onClick: () -> Unit) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val src = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val pressed by src.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.9f else 1f, if (pressed) Motion.snappy() else Motion.bouncy(), label = "sp")
    val disc = t.shutter == ShutterSkin.DISC
    val cs by animateDpAsState(if (disc) (if (recording) 30.dp else 32.dp) else (if (recording) 28.dp else 58.dp), Motion.bouncy(), label = "cs")
    val cc by animateDpAsState(if (disc) (if (recording) 6.dp else 16.dp) else (if (recording) 8.dp else 29.dp), Motion.bouncy(), label = "cc")
    val core = if (disc) accent else t.rec
    Box(
        Modifier.size(78.dp).graphicsLayer { scaleX = press; scaleY = press }
            .clickable(interactionSource = src, indication = null) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            when (t.shutter) {
                ShutterSkin.RING -> drawCircle(t.text, r - 1.5.dp.toPx(), style = Stroke(2.dp.toPx()))
                ShutterSkin.GLASS -> {
                    drawCircle(accent.copy(alpha = 0.22f), r, style = Stroke(5.dp.toPx()))
                    drawCircle(Color.White.copy(alpha = 0.12f), r - 4.dp.toPx())
                    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.3f))), r - 5.dp.toPx(), style = Stroke(3.dp.toPx()))
                }
                ShutterSkin.DISC -> drawCircle(t.text, r)
                ShutterSkin.SEGMENTED -> {
                    val n = 30; val sw = 4.dp.toPx()
                    for (i in 0 until n) rotate(i * 360f / n) {
                        drawLine(t.accent, Offset(center.x, center.y - r + sw / 2), Offset(center.x, center.y - r + sw * 2.2f), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
                ShutterSkin.HARDWARE -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF4A4A4F), Color(0xFF19191B)), center - Offset(r * 0.2f, r * 0.3f), r * 1.3f), r)
                    drawCircle(Color.White.copy(alpha = 0.08f), r - 1f, style = Stroke(1f))
                }
                ShutterSkin.GLOW -> {
                    drawCircle(accent.copy(alpha = 0.16f), r)
                    drawCircle(accent, r - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                }
            }
        }
        val dome = t.shutter == ShutterSkin.HARDWARE || t.shutter == ShutterSkin.GLASS
        Box(
            Modifier.size(cs).clip(RoundedCornerShape(cc)).background(
                if (dome) Brush.radialGradient(listOf(Color(0xFFFF8A78), core, Color(core.red * 0.6f, core.green * 0.45f, core.blue * 0.45f)))
                else Brush.linearGradient(listOf(core, core)),
            ),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(raw && !recording && !disc, enter = fadeIn(), exit = fadeOut()) {
                Text("RAW", style = Ocre.legenda.copy(color = Color.White, fontWeight = FontWeight.Bold))
            }
        }
    }
}

@Composable
private fun FlipButton(s: UiState, vm: CineViewModel) {
    val info = s.camera
    val hasOtherSide = s.cameras.any { it.facingBack != (info?.facingBack ?: true) }
    // o espaço fica: o botão de gravar não muda de lugar sob o polegar
    val a by animateFloatAsState(if (hasOtherSide && !s.recording) 1f else 0f, tween(200), label = "flip")
    Box(Modifier.size(48.dp).alpha(a)) {
        if (a > 0.5f) GlassIcon(Icons.Rounded.FlipCameraAndroid, "Virar câmera", size = 48) {
            val target = s.cameras.indexOfFirst { it.facingBack != (info?.facingBack ?: true) && !it.isPhysical }
                .takeIf { it >= 0 } ?: s.cameras.indexOfFirst { it.facingBack != (info?.facingBack ?: true) }
            if (target >= 0) vm.setCamera(target)
        }
    }
}

private fun vmMode(vm: CineViewModel) = vm.ui.value.mode

private fun lensLabel(c: CameraInfo): String = when {
    c.isLogical -> "Auto"
    c.equivFocal > 0 -> "${c.equivFocal} mm"
    else -> "cam ${c.id}"
}

private fun fmtZoom(z: Float): String = if (z < 0.95f) "%.1f".format(z).replace('.', ',') else if (abs(z - z.roundToInt()) < 0.05f) "${z.roundToInt()}×" else "%.1f×".format(z).replace('.', ',')

/** Mostra a lente atual; ao tocar, abre o seletor de lentes e zoom. */
@Composable
private fun LensButton(s: UiState, open: Boolean, onClick: () -> Unit) {
    val info = s.camera ?: return
    val t = LocalSpec.current
    val side = s.cameras.filter { it.facingBack == info.facingBack }
    val zr = info.zoomRange
    val hasZoom = info.isLogical && zr.upper > zr.lower
    if (side.size <= 1 && !hasZoom) { Spacer(Modifier.size(48.dp)); return }
    val label = if (hasZoom) fmtZoom(s.cap.zoom) else lensLabel(info)
    val src = remember { MutableInteractionSource() }
    val haptic = rememberTick()
    val bg by animateColorAsState(if (open) t.sel else t.ctrl, Motion.colorTween(), label = "lensbg")
    Box(
        Modifier.height(48.dp).widthIn(min = 48.dp).pressScale(src).ctrlSurface(fill = bg)
            .clickable(interactionSource = src, indication = null) { haptic(); onClick() }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { RollingText(label, Ocre.valor.copy(fontSize = 14.sp, color = if (open) t.onSel else t.text)) }
}

@Composable
private fun PanelBox(content: @Composable ColumnScope.() -> Unit) {
    val t = LocalSpec.current
    val shape = RoundedCornerShape(if (t.radius >= 999) 26.dp else (t.radius + 4).dp)
    val fill = when {
        t.glass -> t.ctrl
        t.light -> t.surface.copy(alpha = 0.96f)
        else -> t.surface.copy(alpha = 0.94f)
    }
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().ctrlSurface(shape, fill).padding(horizontal = 12.dp, vertical = 10.dp), content = content)
}

@Composable
private fun LensPanel(s: UiState, vm: CineViewModel) {
    val info = s.camera ?: return
    val t = LocalSpec.current
    val side = s.cameras.withIndex().filter { it.value.facingBack == info.facingBack }
    val zr = info.zoomRange
    val zooms = if (info.isLogical && zr.upper > zr.lower) listOf(zr.lower, 1f, 2f, 3f, 10f).distinct().filter { it in zr.lower..zr.upper } else emptyList()
    PanelBox {
        Text(if (t.capsLabels) "LENTE" else "Lente", style = Ocre.legenda, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        if (s.mode == CaptureMode.SLOWMO) {
            Text("Na câmera lenta o S23 só grava pela lente principal, em 1×. Volte para Vídeo para usar as outras lentes e o zoom.",
                style = Ocre.resumo, modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp))
            return@PanelBox
        }
        if (side.size > 1) Pills(side.map { it.index }, s.camIndex, { i -> lensLabel(s.cameras[i]) }) { i ->
            if (!s.recording || i == s.camIndex) vm.setCamera(i)
        }
        if (zooms.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(if (t.capsLabels) "ZOOM" else "Zoom", style = Ocre.legenda, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            val cur = zooms.minByOrNull { abs(it - s.cap.zoom) } ?: 1f
            Pills(zooms, cur, { fmtZoom(it) }) { z -> vm.setCap { it.copy(zoom = z) } }
        }
    }
}

/** Fileira de opções com a lente deslizante do tema. */
@Composable
private fun <T> Pills(options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    val t = LocalSpec.current
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        SlidingSelector(options, selected, onPick, spacing = 4.dp,
            indicator = { m -> Box(m.ctrlSurface(fill = t.sel)) }) { o, on ->
            Text(label(o), style = Ocre.valor.copy(fontSize = 14.sp, color = if (on) t.onSel else t.text),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp))
        }
    }
}

// ------------------------------------------------------------------ exposição

private data class PItem(val dial: Dial, val caption: String, val short: String, val value: String, val auto: Boolean, val enabled: Boolean, val frac: Float)

private fun frac(v: Double, lo: Double, hi: Double) = if (hi > lo) ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) else 0.5f
private fun lfrac(v: Double, lo: Double, hi: Double) = if (hi > lo && lo > 0 && v > 0) frac(ln(v), ln(lo), ln(hi)) else 0.5f

private fun paramItems(s: UiState): List<PItem> {
    val info = s.camera ?: return emptyList()
    val c = s.cap; val r = s.readout
    val slow = s.mode == CaptureMode.SLOWMO
    val manualAllowed = !slow
    val manualExp = manualAllowed && info.manualSensor && info.isoRange != null && info.exposureRange != null
    val out = mutableListOf<PItem>()
    val ir = info.isoRange; val er = info.exposureRange
    val iso = if (c.autoExposure) r.iso else c.iso
    val sh = if (c.autoExposure) r.shutterNs else c.shutterNs
    if (manualExp || r.iso > 0 || slow) {
        out += PItem(Dial.ISO, "ISO", "ISO", if (iso > 0) iso.toString() else "Auto", slow || c.autoExposure, manualExp, lfrac(iso.toDouble(), (ir?.lower ?: 50).toDouble(), (ir?.upper ?: 3200).toDouble()))
        out += PItem(Dial.SHUTTER, "Obturador", "Obt.", if (sh > 0) Fmt.shutter(sh) else "Auto", slow || c.autoExposure, manualExp,
            1f - lfrac(sh.toDouble(), (er?.lower ?: 100_000L).toDouble(), (er?.upper ?: 40_000_000L).toDouble()))
    }
    if (manualAllowed && (info.manualPost || info.awbModes.any { it in awbPresetNames.keys })) {
        val wb = when { c.wbAuto -> "AWB"; c.awbPreset != null -> awbShort[c.awbPreset] ?: "Pré"; c.manualGains -> "RGB"; else -> "${c.kelvin}K" }
        out += PItem(Dial.WB, "Balanço", "WB", wb, c.wbAuto, true, frac(c.kelvin.toDouble(), 2000.0, 10000.0))
    }
    if (manualAllowed && (info.hasManualFocus || info.afModes.size > 1)) {
        val fd = if (c.autoFocus) r.focusDiopters else c.focus
        out += PItem(Dial.FOCUS, "Foco", "Foco", if (c.autoFocus) "AF" else if (fd <= 0.01f) "∞" else Fmt.distance(1f / fd), c.autoFocus, true,
            frac(fd.toDouble(), 0.0, info.minFocusDiopters.toDouble().coerceAtLeast(0.1)))
    }
    if (info.evRange.upper > info.evRange.lower)
        out += PItem(Dial.EV, "EV", "EV", "%+.1f".format(c.evIndex * info.evStep.toFloat()).replace('.', ','), false, slow || c.autoExposure || !manualExp,
            frac(c.evIndex.toDouble(), info.evRange.lower.toDouble(), info.evRange.upper.toDouble()))
    val ap = c.aperture ?: r.aperture.takeIf { it > 0 } ?: info.apertures.firstOrNull() ?: 0f
    if (ap > 0) out += PItem(Dial.IRIS, "Íris", "Íris", "f/%.1f".format(ap).replace('.', ','), false, false, 0.5f)
    return out
}

@Composable
private fun ParamBar(s: UiState, dial: Dial, onDial: (Dial) -> Unit, height: Float) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val items = paramItems(s)
    if (items.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pad = if (t.params == ParamSkin.SEGMENTED) 4f else 0f
        val itemW = ((maxWidth.value - pad * 2) / items.size).coerceAtMost(104f)
        val short = itemW < 78f
        val dials = items.map { it.dial }
        val sel = if (dial in dials) dial else dials.first()
        val showInd by animateFloatAsState(if (dial in dials) 1f else 0f, Motion.snappy(), label = "ind")
        val pick: (Dial) -> Unit = { d -> if (items.first { it.dial == d }.enabled) onDial(d) }

        if (t.params == ParamSkin.KNOBS) {
            Row(Modifier.fillMaxWidth().height(height.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                items.forEach { p -> Knob(p, p.dial == dial, itemW, height, short) { pick(p.dial) } }
            }
            return@BoxWithConstraints
        }

        val track = when (t.params) {
            ParamSkin.SEGMENTED -> Modifier.ctrlSurface().padding(pad.dp)
            ParamSkin.CELLS -> Modifier.clip(RoundedCornerShape(6.dp)).background(t.ctrl).border(1.dp, t.ctrlLine, RoundedCornerShape(6.dp))
            ParamSkin.INVERT -> Modifier.drawBehind { drawLine(t.text, Offset(0f, 0f), Offset(size.width, 0f), 3f) }
            ParamSkin.HUD -> Modifier.clip(RoundedCornerShape(4.dp)).background(t.ctrl)
            else -> Modifier
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SlidingSelector(
                dials, sel, pick, modifier = track,
                indicator = { m ->
                    val im = m.alpha(showInd)
                    when (t.params) {
                        ParamSkin.SEGMENTED -> Box(im.clip(CircleShape).background(t.sel)
                            .border(0.6.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.12f))), CircleShape))
                        ParamSkin.CELLS -> Box(im.background(t.sel))
                        ParamSkin.INVERT -> Box(im.background(t.text))
                        ParamSkin.HUD -> Box(im, contentAlignment = Alignment.BottomCenter) { Box(Modifier.fillMaxWidth(0.6f).height(2.dp).background(accent)) }
                        else -> Box(im, contentAlignment = Alignment.BottomCenter) { Box(Modifier.padding(bottom = 3.dp).size(4.dp).clip(CircleShape).background(accent)) }
                    }
                },
            ) { d, on ->
                ParamCell(items.first { it.dial == d }, on && dial == d, itemW, height, short)
            }
        }
    }
}

@Composable
private fun ParamCell(p: PItem, active: Boolean, w: Float, h: Float, short: Boolean) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val cap = (if (short) p.short else p.caption).let { if (t.capsLabels) it.uppercase() else it }
    val capColor by animateColorAsState(if (active && t.params != ParamSkin.SEGMENTED) accent else t.text2, Motion.colorTween(), label = "cap")
    val valColor by animateColorAsState(
        when {
            !p.enabled -> t.text2
            active && t.params == ParamSkin.INVERT -> t.bg
            active && (t.params == ParamSkin.CELLS || t.params == ParamSkin.SERIF) -> accent
            else -> t.text
        }, Motion.colorTween(), label = "val",
    )
    val valSize = when (t.params) { ParamSkin.INVERT -> if (short) 17.sp else 22.sp; ParamSkin.SERIF -> if (short) 18.sp else 23.sp; else -> if (short) 13.sp else 15.sp }
    val left = t.params == ParamSkin.INVERT || t.params == ParamSkin.CELLS
    Column(
        Modifier.width(w.dp).height((h - if (t.params == ParamSkin.SEGMENTED) 8 else 0).dp).padding(horizontal = 2.dp),
        horizontalAlignment = if (left) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val inner = if (left) Modifier.padding(start = if (short) 5.dp else 8.dp) else Modifier
        Row(inner, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(cap, style = Ocre.legenda.copy(fontSize = 9.sp, color = capColor, letterSpacing = if (short) 0.4.sp else Ocre.legenda.letterSpacing), maxLines = 1, softWrap = false)
            if (p.auto) Box(Modifier.requiredSize(4.dp).clip(CircleShape).background(accent.copy(alpha = 0.9f)))
        }
        Box(inner) { RollingText(p.value, Ocre.valor.copy(fontSize = valSize, color = valColor)) }
    }
}

/** Botão giratório do tema Analógico: a marca gira com o valor. */
@Composable
private fun Knob(p: PItem, active: Boolean, w: Float, h: Float, short: Boolean, onClick: () -> Unit) {
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val size = (h - 40f).coerceAtMost(w - 8f).coerceAtLeast(36f)
    val rot by animateFloatAsState(-135f + 270f * p.frac, Motion.fluid(), label = "knob")
    val glow by animateFloatAsState(if (active) 1f else 0f, Motion.snappy(), label = "glow")
    val src = remember { MutableInteractionSource() }
    val tick = rememberTick()
    Column(
        Modifier.width(w.dp).pressScale(src).clickable(interactionSource = src, indication = null, enabled = p.enabled) { tick(); onClick() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Canvas(Modifier.size(size.dp)) {
            val r = this.size.minDimension / 2
            if (glow > 0f) drawCircle(accent.copy(alpha = 0.35f * glow), r, style = Stroke(3.dp.toPx()))
            val n = 36
            for (i in 0 until n) rotate(i * 360f / n) { drawLine(Color(0xFF3B3B40), Offset(center.x, center.y - r + 3.dp.toPx()), Offset(center.x, center.y - r * 0.78f), 2.5f) }
            drawCircle(Brush.radialGradient(listOf(Color(0xFF4C4C52), Color(0xFF1D1D20)), center - Offset(r * 0.3f, r * 0.45f), r), r * 0.76f)
            drawCircle(Color.White.copy(alpha = 0.10f), r * 0.76f, style = Stroke(1f))
            rotate(rot) { drawLine(if (p.enabled) accent else t.text2, Offset(center.x, center.y - r * 0.68f), Offset(center.x, center.y - r * 0.38f), 2.dp.toPx(), StrokeCap.Round) }
        }
        RollingText(p.value, Ocre.valor.copy(fontSize = if (short) 13.sp else 15.sp, color = if (active) accent else t.text))
        Text((if (short) p.short else p.caption).uppercase(), style = Ocre.legenda.copy(fontSize = 9.sp, letterSpacing = 1.5.sp), maxLines = 1)
    }
}

/** Painel que aparece acima da faixa: atalhos em cima e a régua de rolagem embaixo. */
@Composable
private fun DialPanel(d: Dial, s: UiState, vm: CineViewModel) {
    val info = s.camera ?: return
    val c = s.cap
    val fps = if (s.mode == CaptureMode.RAW) s.rawFps else s.fps
    PanelBox {
        when (d) {
            Dial.ISO -> {
                val ir = info.isoRange ?: return@PanelBox
                val stops = isoStops(ir.lower, ir.upper)
                Chips {
                    ZebraChip(s, vm)
                    GlassChip("Auto", c.autoExposure) { vm.toggleAutoExposure() }
                }
                val cur = if (c.autoExposure) s.readout.iso else c.iso
                Ruler(stops.map { it.toString() }, stops.indexOfNearest(cur)) { i -> vm.setManualExposure { it.copy(iso = stops[i]) } }
            }
            Dial.SHUTTER -> {
                val er = info.exposureRange ?: return@PanelBox
                val opts = shutterOptions(fps).filter { it in er.lower..er.upper }
                Chips {
                    GlassChip("Auto", c.autoExposure) { vm.toggleAutoExposure() }
                    GlassChip("180°", !c.autoExposure && abs(c.shutterNs - 500_000_000L / fps) < 200_000) { vm.setManualExposure { it.copy(shutterNs = 500_000_000L / fps) } }
                    if (!c.autoExposure) Text(Fmt.angle(c.shutterNs, fps), style = Ocre.legenda, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
                }
                val cur = if (c.autoExposure) s.readout.shutterNs else c.shutterNs
                Ruler(opts.map { Fmt.shutter(it) }, opts.indexOfNearestL(cur)) { i -> vm.setManualExposure { it.copy(shutterNs = opts[i]) } }
            }
            Dial.WB -> {
                Chips {
                    GlassChip("Auto", c.wbAuto) { vm.setCap { it.copy(wbAuto = true, awbPreset = null, manualGains = false) } }
                    if (info.manualPost) listOf(3200 to "Tungstênio", 5600 to "Sol", 6500 to "Nublado").forEach { (k, n) ->
                        GlassChip(n, !c.wbAuto && c.awbPreset == null && !c.manualGains && c.kelvin == k) { vm.setCap { it.copy(wbAuto = false, awbPreset = null, manualGains = false, kelvin = k) } }
                    } else awbPresetNames.filter { it.key in info.awbModes }.forEach { (m, n) ->
                        GlassChip(n, !c.wbAuto && c.awbPreset == m) { vm.setCap { it.copy(wbAuto = false, awbPreset = m) } }
                    }
                }
                if (info.manualPost) {
                    val ks = (2000..10000 step 100).toList()
                    Ruler(ks.map { "${it}K" }, ks.indexOfNearest(c.kelvin), labelEvery = 10) { i ->
                        vm.setCap { it.copy(wbAuto = false, awbPreset = null, manualGains = false, kelvin = ks[i]) }
                    }
                }
            }
            Dial.FOCUS -> {
                Chips {
                    // ferramentas do monitor primeiro: assim não ficam escondidas no fim da fileira
                    GlassChip("Peaking", s.peaking > 0) { vm.update(false) { it.copy(peaking = if (it.peaking > 0) 0f else 1f) } }
                    afModeNames.filter { it.key in info.afModes && it.key != 0 }.forEach { (m, n) ->
                        GlassChip(n, c.autoFocus && c.afMode == m) { vm.setCap { it.copy(autoFocus = true, afMode = m) } }
                    }
                    if (info.hasManualFocus && info.hyperfocal > 0) GlassChip("Hiperfocal", false) { vm.setCap { it.copy(autoFocus = false, focus = info.hyperfocal) } }
                }
                if (info.hasManualFocus) {
                    val n = 80
                    val steps = (0..n).map { info.minFocusDiopters * it / n }
                    val cur = if (c.autoFocus) s.readout.focusDiopters else c.focus
                    Ruler(steps.map { if (it <= 0.001f) "∞" else Fmt.distance(1f / it) }, steps.indexOfNearestF(cur), labelEvery = 10) { i ->
                        vm.setCap { it.copy(autoFocus = false, focus = steps[i]) }
                    }
                }
            }
            Dial.EV -> {
                val lo = info.evRange.lower; val hi = info.evRange.upper
                Chips {
                    ZebraChip(s, vm)
                    if (info.aeLockAvailable) GlassChip(if (c.aeLock) "Exposição travada" else "Travar exposição", c.aeLock) { vm.setCap { it.copy(aeLock = !it.aeLock) } }
                    if (info.awbLockAvailable) GlassChip(if (c.awbLock) "Balanço travado" else "Travar balanço", c.awbLock) { vm.setCap { it.copy(awbLock = !it.awbLock) } }
                }
                val vals = (lo..hi).toList()
                Ruler(vals.map { "%+.1f".format(it * info.evStep.toFloat()).replace('.', ',') }, vals.indexOf(c.evIndex).coerceAtLeast(0), labelEvery = 3) { i ->
                    vm.setCap { it.copy(evIndex = vals[i]) }
                }
            }
            else -> {}
        }
    }
}

/** Liga a zebra no último nível usado (90% na primeira vez). */
@Composable
private fun ZebraChip(s: UiState, vm: CineViewModel) {
    GlassChip(if (s.zebra > 0) "Zebra ${(s.zebra * 100).roundToInt()}%" else "Zebra", s.zebra > 0) { vm.update(false) { it.copy(zebra = if (it.zebra > 0) 0f else 0.9f) } }
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/**
 * Régua de rolagem: arraste para os lados, as marcas passam sob a agulha, cada passo dá um toque
 * tátil e, ao soltar, a régua segue um pouco na direção do gesto e assenta com mola.
 */
@Composable
private fun Ruler(labels: List<String>, index: Int, labelEvery: Int = 3, onIndex: (Int) -> Unit) {
    if (labels.isEmpty()) return
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val stepPx = with(LocalDensity.current) { 16.dp.toPx() }
    val pos = remember { Animatable(index.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(index) { if (!dragging && abs(pos.value - index) > 0.01f && !pos.isRunning) pos.animateTo(index.toFloat(), Motion.fluid()) }
    val shown = pos.value.roundToInt().coerceIn(0, labels.lastIndex)
    // o gesto vive mais que uma recomposição: sempre chama a versão atual do callback
    val onIndexNow by rememberUpdatedState(onIndex)
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        RollingText(labels[shown], Ocre.valor.copy(fontSize = 18.sp, color = accent))
        Canvas(
            Modifier.fillMaxWidth().height(34.dp).clipToBounds().pointerInput(labels.size) {
                var last = shown
                var vel = 0f
                var drag = 0f   // posição do arraste somada aqui, na hora: vários eventos num quadro não se perdem
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; drag = pos.value; last = drag.roundToInt(); vel = 0f },
                    onDragEnd = {
                        dragging = false
                        val target = (drag + vel * 6f).roundToInt().coerceIn(0, labels.lastIndex)
                        scope.launch {
                            pos.animateTo(target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 260f)) {
                                val i = value.roundToInt().coerceIn(0, labels.lastIndex)
                                if (i != last) { last = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onIndexNow(i) }
                            }
                        }
                    },
                    onDragCancel = { dragging = false },
                ) { _, dx ->
                    vel = vel * 0.6f + (-dx / stepPx) * 0.4f
                    drag = (drag - dx / stepPx).coerceIn(0f, labels.lastIndex.toFloat())
                    val v = drag
                    scope.launch { pos.snapTo(v) }
                    val i = v.roundToInt()
                    if (i != last) { last = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onIndexNow(i) }
                }
            },
        ) {
            val cx = size.width / 2
            val first = (pos.value - cx / stepPx).toInt() - 1
            val lastI = (pos.value + cx / stepPx).toInt() + 1
            for (i in first.coerceAtLeast(0)..lastI.coerceAtMost(labels.lastIndex)) {
                val x = cx + (i - pos.value) * stepPx
                val major = i % labelEvery == 0
                val fade = (1f - abs(x - cx) / cx).coerceIn(0f, 1f)
                val hh = if (major) size.height * 0.55f else size.height * 0.3f
                drawLine(t.text.copy(alpha = 0.2f + 0.6f * fade), Offset(x, size.height - hh), Offset(x, size.height), if (major) 2.5f else 1.5f)
            }
            drawLine(accent, Offset(cx, 0f), Offset(cx, size.height), 4f, StrokeCap.Round)
        }
    }
}

private fun List<Int>.indexOfNearest(v: Int) = indices.minByOrNull { abs(this[it] - v) } ?: 0
private fun List<Long>.indexOfNearestL(v: Long) = indices.minByOrNull { abs(this[it] - v) } ?: 0
private fun List<Float>.indexOfNearestF(v: Float) = indices.minByOrNull { abs(this[it] - v) } ?: 0

private fun isoStops(lo: Int, hi: Int): List<Int> =
    listOf(25, 32, 40, 50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800)
        .filter { it in lo..hi }

private fun shutterOptions(fps: Int): List<Long> =
    listOf(24, 25, 30, 40, 48, 50, 60, 80, 96, 100, 120, 125, 160, 180, 200, 240, 250, 320, 360, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000)
        .filter { it >= fps }.map { 1_000_000_000L / it }

val awbPresetNames = linkedMapOf(
    2 to "Incandescente", 3 to "Fluorescente", 4 to "Fluor. quente", 5 to "Luz do dia",
    6 to "Nublado", 7 to "Crepúsculo", 8 to "Sombra",
)
private val awbShort = mapOf(2 to "Incand.", 3 to "Fluor.", 4 to "Fluor. q.", 5 to "Dia", 6 to "Nublado", 7 to "Crepúsc.", 8 to "Sombra")
val afModeNames = linkedMapOf(
    3 to "AF contínuo", 4 to "AF rápido", 1 to "AF por toque", 2 to "Macro", 5 to "EDOF",
)
