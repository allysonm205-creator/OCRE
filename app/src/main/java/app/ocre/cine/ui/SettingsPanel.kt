package app.ocre.cine.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ocre.cine.CineViewModel
import app.ocre.cine.Fmt
import app.ocre.cine.Guide
import app.ocre.cine.UiState
import app.ocre.cine.VideoCodec
import app.ocre.cine.camera.CaptureMode
import app.ocre.cine.camera.Metering
import app.ocre.cine.color.Gamut
import app.ocre.cine.color.LogCurve
import app.ocre.cine.raw.RawCrop
import app.ocre.cine.raw.RawPlan

private data class Page(val title: String, val icon: ImageVector)

private val pages = listOf(
    Page("Imagem e codec", Icons.Rounded.Movie),
    Page("Controles manuais", Icons.Rounded.Tune),
    Page("RAW", Icons.Rounded.PhotoCamera),
    Page("Monitor", Icons.Rounded.Visibility),
    Page("Áudio", Icons.Rounded.Mic),
    Page("Armazenamento e LUTs", Icons.Rounded.Folder),
    Page("Temas", Icons.Rounded.Palette),
    Page("Sobre o OCRE", Icons.Rounded.Info),
)

/**
 * Ajustes. Deitado: categorias à esquerda e a página à direita. Em pé: a lista de categorias ocupa a tela
 * e cada página entra por cima, deslizando da direita, como uma navegação do iOS 27.
 * [page] = -1 é a lista (em pé) ou a primeira página (deitado).
 */
@Composable
fun SettingsPanel(s: UiState, vm: CineViewModel, pickFolder: () -> Unit, page: Int, onPage: (Int) -> Unit, onClose: () -> Unit) {
    val t = LocalSpec.current
    val bgA by androidx.compose.animation.animateColorAsState(t.bg, Motion.colorTween(), label = "sbg")
    BoxWithConstraints(Modifier.fillMaxSize().background(bgA).consumeTouches()) {
        val wide = maxWidth >= 640.dp
        BackHandler { if (!wide && page >= 0) onPage(-1) else onClose() }
        if (wide) {
            val p = if (page < 0) 0 else page
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(280.dp).fillMaxHeight().padding(start = 12.dp, top = 12.dp, bottom = 12.dp)) {
                    Header("Ajustes", onClose)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Group { pages.forEachIndexed { i, pg -> CategoryRow(pg, i == p) { onPage(i) } } }
                    }
                }
                AnimatedContent(
                    p, Modifier.weight(1f).fillMaxHeight(),
                    transitionSpec = { (fadeIn(tween(200, 40)) + slideInVertically(Motion.fluid()) { it / 12 }) togetherWith fadeOut(tween(110)) },
                    label = "page",
                ) { i -> PageBody(i, s, vm, pickFolder, Modifier.padding(start = 16.dp, end = 24.dp, top = 22.dp, bottom = 32.dp)) }
            }
        } else {
            AnimatedContent(
                page, Modifier.fillMaxSize(),
                transitionSpec = {
                    if (targetState > initialState) (slideInHorizontally(Motion.gentle()) { it } togetherWith slideOutHorizontally(Motion.gentle()) { -it / 3 } + fadeOut(tween(200)))
                    else (slideInHorizontally(Motion.gentle()) { -it / 3 } + fadeIn(tween(200)) togetherWith slideOutHorizontally(Motion.gentle()) { it })
                },
                label = "push",
            ) { i ->
                val cut = WindowInsets.displayCutout.asPaddingValues()
                if (i < 0) Column(Modifier.fillMaxSize().padding(cut).padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Header("Ajustes", onClose)
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                        Group { pages.forEachIndexed { k, pg -> CategoryRow(pg, false) { onPage(k) } } }
                    }
                } else Column(Modifier.fillMaxSize().padding(cut)) {
                    Box(Modifier.padding(start = 12.dp, top = 10.dp)) { Header(null) { onPage(-1) } }
                    PageBody(i, s, vm, pickFolder, Modifier.padding(start = 6.dp, end = 12.dp, bottom = 32.dp))
                }
            }
        }
    }
}

@Composable
private fun Header(title: String?, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        val src = remember { MutableInteractionSource() }
        Box(Modifier.size(44.dp).pressScale(src).clip(CircleShape).clickable(interactionSource = src, indication = null, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Voltar", tint = Ocre.Texto)
        }
        if (title != null) Text(title, style = Ocre.titulo.copy(fontSize = 26.sp), modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun PageBody(p: Int, s: UiState, vm: CineViewModel, pickFolder: () -> Unit, pad: Modifier) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(pad)) {
        Text(pages[p].title, style = Ocre.titulo, modifier = Modifier.padding(start = 8.dp, bottom = 6.dp).springIn(0, from = 0.97f, dy = 6.dp))
        Column(Modifier.widthIn(max = 720.dp)) {
            when (p) {
                0 -> ImagePage(s, vm)
                1 -> ManualPage(s, vm)
                2 -> RawPage(s, vm)
                3 -> MonitorPage(s, vm)
                4 -> AudioPage(s, vm)
                5 -> StoragePage(s, vm, pickFolder)
                6 -> ThemesPage(s, vm)
                else -> AboutPage(s)
            }
        }
    }
}

@Composable
private fun CategoryRow(p: Page, selected: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val bg by animateColorAsState(if (selected) Ocre.CartaoAlto else Color.Transparent, tween(180), label = "cat")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp).clip(RoundedCornerShape(18.dp)).background(bg)
            .clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(accent.copy(alpha = if (selected) 1f else 0.18f)), contentAlignment = Alignment.Center) {
            Icon(p.icon, null, tint = if (selected) Color.Black else accent, modifier = Modifier.size(18.dp))
        }
        Text(p.title, style = Ocre.item.copy(fontSize = 16.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            modifier = Modifier.padding(start = 14.dp))
    }
}

/** Um grupo com título opcional e as linhas separadas por divisores. */
@Composable
private fun Card(title: String? = null, foot: String? = null, rows: List<@Composable () -> Unit>) {
    if (rows.isEmpty()) return
    if (title != null) GroupTitle(title) else VSpace(14)
    Group {
        rows.forEachIndexed { i, r -> if (i > 0) GroupDivider(); r() }
    }
    if (foot != null) FootNote(foot)
}

/** Monta as linhas de um cartão só com o que a câmera suporta. */
private class Rows { val list = mutableListOf<@Composable () -> Unit>(); fun add(r: @Composable () -> Unit) { list += r } }
private fun rows(build: Rows.() -> Unit) = Rows().apply(build).list

// ------------------------------------------------------------------ imagem

@Composable
private fun ImagePage(s: UiState, vm: CineViewModel) {
    val info = s.camera
    val curves = LogCurve.entries.filter { it != LogCurve.HLG || s.tenBitActive }
    Card("Perfil", "Use a transformação da mesma curva no editor (DaVinci CST ou as LUTs exportadas). ${s.activeCurve.note}.", rows {
        add { ChoiceRow("Curva log", curves.map { it to it.label }, s.activeCurve) { vm.setCurve(it) } }
        add { ChoiceRow("Gamut", Gamut.entries.map { it to it.label }, s.gamut) { g -> vm.update(false) { it.copy(gamut = g) } } }
    })
    Card("Codec", codecNote(s), rows {
        add { ChoiceRow("Codec de vídeo", VideoCodec.entries.map { it to it.label }, s.codec) { c -> vm.update { it.copy(codec = c, bitrateMbps = minOf(it.bitrateMbps, c.maxMbps)) } } }
        if (s.hlgAvailable && s.codec == VideoCodec.HEVC) add {
            SwitchRow("10 bits", if (s.tenBit) "Log com 1024 níveis por canal (HLG10 convertido na GPU)" else "8 bits: mesma captura HLG, arquivo com 256 níveis por canal", s.tenBit) { v -> vm.update { it.copy(tenBit = v) } }
        }
        add {
            val rates = listOf(50, 80, 100, 120, 160, 200, 220).filter { it <= s.codec.maxMbps }
            ChoiceRow("Taxa de bits", rates.map { it to "$it Mb/s" }, s.bitrateMbps) { b -> vm.update(false) { it.copy(bitrateMbps = b) } }
        }
    })
    if (info != null) {
        val maxFps = info.videoModes.firstOrNull { it.size == s.videoSize }?.maxFps ?: 30
        Card("Formato", null, rows {
            add { ChoiceRow("Resolução", info.videoModes.map { it.size to "${it.label} · até ${it.maxFps} fps" }, s.videoSize) { sz -> vm.update { st -> st.copy(videoSize = sz, wantSize = sz, fps = minOf(st.wantFps, info.videoModes.first { it.size == sz }.maxFps)) } } }
            add {
                val fpsList = listOf(24, 25, 30, 48, 50, 60).filter { f -> f <= maxFps && info.fpsRanges.any { it.lower <= f && it.upper >= f } }
                ChoiceRow("Quadros por segundo", fpsList.map { it to "$it fps" }, s.fps) { f -> vm.update { it.copy(fps = f, wantFps = f, cap = it.cap.copy(shutterNs = 500_000_000L / f)) } }
            }
        })
        val hs = info.highSpeed.ifEmpty { s.parentCamera?.highSpeed.orEmpty() }
        if (hs.isNotEmpty()) Card("Câmera lenta", "Na alta velocidade o Android usa exposição, foco e balanço automáticos (com compensação EV e travas) e grava em 8 bits, sem log.", rows {
            add { ChoiceRow("Gravar a", hs.map { it to "${it.first.height}p · ${it.second} fps" }, s.slowmo?.takeIf { it in hs } ?: hs.first()) { h -> vm.update(s.mode == CaptureMode.SLOWMO) { it.copy(slowmo = h) } } }
            add { ChoiceRow("Reproduzir a", listOf(24, 30, 60, 0).map { it to if (it == 0) "Tempo real" else "$it fps" }, s.slowmoConform) { f -> vm.update(false) { it.copy(slowmoConform = f) } } }
        })
    }
}

private fun codecNote(s: UiState) = when (s.codec) {
    VideoCodec.HEVC -> "HEVC grava log em 10 bits, até 160 Mb/s no S23. Arquivos menores para a mesma qualidade."
    VideoCodec.AVC -> "H.264 abre em qualquer editor e chega a 220 Mb/s no S23, mas só em 8 bits: o log fica com menos níveis de cor."
}

// ------------------------------------------------------------------ manual

private fun modeName(map: Map<Int, String>, m: Int) = map[m] ?: "Modo $m"
private val qualityNames = mapOf(1 to "Rápido", 2 to "Alta qualidade", 3 to "Mínimo", 4 to "ZSL")
private val onOffQuality = mapOf(0 to "Desligado", 1 to "Rápido", 2 to "Alta qualidade")
private val distortionNames = mapOf(0 to "Desligada", 1 to "Rápida", 2 to "Alta qualidade")
private val antibandNames = mapOf(0 to "Desligado", 1 to "50 Hz", 2 to "60 Hz (Brasil)", 3 to "Automático")
private val effectNames = mapOf(0 to "Nenhum", 1 to "Monocromático", 2 to "Negativo", 3 to "Solarizar", 4 to "Sépia", 5 to "Posterizar", 6 to "Quadro branco", 7 to "Quadro negro", 8 to "Água")
private val eisNames = mapOf(0 to "Desligada", 1 to "Ligada (corta a imagem)", 2 to "Só no monitor")

/** Todos os controles manuais do Camera2; cada linha só existe se a lente atual anuncia suporte. */
@Composable
private fun ManualPage(s: UiState, vm: CineViewModel) {
    val info = s.camera ?: return
    val c = s.cap
    Text("Mostrando só o que ${info.label} suporta.", style = Ocre.resumo, modifier = Modifier.padding(start = 8.dp))
    val nr = info.nrModes.filter { it != 0 }
    val edge = info.edgeModes.filter { it != 0 }
    Card("Processamento da Samsung", "Desligados de fábrica: a imagem sai mais crua, com grão natural e sem halos, melhor para tratar no editor.", rows {
        if (nr.isNotEmpty()) add { SwitchRow("Redução de ruído", if (!c.noiseReduction) "Desligada" else if (nr.size > 1) "Ligada" else modeName(qualityNames, c.nrQuality), c.noiseReduction) { on -> vm.setCap { it.copy(noiseReduction = on, nrQuality = if (it.nrQuality in nr) it.nrQuality else nr.first()) } } }
        if (c.noiseReduction && nr.size > 1) add { ChoiceRow("Qualidade da redução de ruído", nr.map { it to modeName(qualityNames, it) }, c.nrQuality) { m -> vm.setCap { it.copy(nrQuality = m) } } }
        if (edge.isNotEmpty()) add { SwitchRow("Nitidez", if (!c.sharpening) "Desligada" else if (edge.size > 1) "Ligada" else modeName(qualityNames, c.edgeQuality), c.sharpening) { on -> vm.setCap { it.copy(sharpening = on, edgeQuality = if (it.edgeQuality in edge) it.edgeQuality else edge.first()) } } }
        if (c.sharpening && edge.size > 1) add { ChoiceRow("Qualidade da nitidez", edge.map { it to modeName(qualityNames, it) }, c.edgeQuality) { m -> vm.setCap { it.copy(edgeQuality = m) } } }
    })
    Card("Correções da lente", null, rows {
        if (info.hotPixelModes.size > 1) add { ChoiceRow("Pixels quentes", info.hotPixelModes.map { it to modeName(onOffQuality, it) }, c.hotPixel ?: info.hotPixelModes.last()) { m -> vm.setCap { it.copy(hotPixel = m) } } }
        if (info.shadingModes.size > 1) add { ChoiceRow("Vinheta (shading)", info.shadingModes.map { it to modeName(onOffQuality, it) }, c.shading ?: info.shadingModes.last()) { m -> vm.setCap { it.copy(shading = m) } } }
        if (info.aberrationModes.size > 1) add { ChoiceRow("Aberração cromática", info.aberrationModes.map { it to modeName(onOffQuality, it) }, c.aberration ?: info.aberrationModes.last()) { m -> vm.setCap { it.copy(aberration = m) } } }
        if (info.distortionModes.size > 1) add { ChoiceRow("Distorção", info.distortionModes.map { it to modeName(distortionNames, it) }, c.distortion ?: info.distortionModes.first()) { m -> vm.setCap { it.copy(distortion = m) } } }
    })
    Card("Exposição", null, rows {
        if (info.antibandingModes.size > 1) add { ChoiceRow("Anticintilação", info.antibandingModes.map { it to modeName(antibandNames, it) }, c.antibanding) { m -> vm.setCap { it.copy(antibanding = m) } } }
        if (info.maxRegionsAe > 0) add { ChoiceRow("Medição de luz", Metering.entries.map { it to it.label }, c.metering) { m -> vm.setCap { it.copy(metering = m) } } }
        info.postRawBoost?.let { r -> add { ChoiceRow("Ganho digital pós-RAW", listOf(100, 150, 200, 400, 800).filter { it in r.lower..r.upper }.map { it to if (it == 100) "Nenhum (100)" else "$it" }, c.postRawBoost ?: 100) { v -> vm.setCap { it.copy(postRawBoost = v) } } } }
        if (info.lowLightBoost) add { SwitchRow("Reforço para pouca luz", null, c.lowLightBoost) { on -> vm.setCap { it.copy(lowLightBoost = on) } } }
        if (info.manualSensor) add { SwitchRow("Travar nível de preto", "Evita que o preto varie durante o plano", c.blackLevelLock) { on -> vm.setCap { it.copy(blackLevelLock = on) } } }
    })
    Card("Cor", null, rows {
        if (info.manualPost) add { SwitchRow("Ganhos RGB manuais", "Substitui o Kelvin pelos ganhos de cada canal do sensor", c.manualGains) { on -> vm.setCap { it.copy(wbAuto = if (on) false else it.wbAuto, awbPreset = null, manualGains = on) } } }
        if (info.manualPost && c.manualGains) {
            add { SliderRow("Vermelho", "%.2f×".format(c.gainR), (c.gainR - 0.5f) / 3.5f) { p -> vm.setCap { it.copy(gainR = 0.5f + p * 3.5f) } } }
            add { SliderRow("Verde", "%.2f×".format(c.gainG), (c.gainG - 0.5f) / 3.5f) { p -> vm.setCap { it.copy(gainG = 0.5f + p * 3.5f) } } }
            add { SliderRow("Azul", "%.2f×".format(c.gainB), (c.gainB - 0.5f) / 3.5f) { p -> vm.setCap { it.copy(gainB = 0.5f + p * 3.5f) } } }
        }
        if (info.effects.size > 1) add { ChoiceRow("Efeito do processador", info.effects.map { it to modeName(effectNames, it) }, c.effect) { m -> vm.setCap { it.copy(effect = m) } } }
    })
    Card("Lente", null, rows {
        if (info.apertures.size > 1) add { ChoiceRow("Abertura", info.apertures.map { it to "f/%.1f".format(it) }, c.aperture ?: info.apertures.first()) { a -> vm.setCap { it.copy(aperture = a) } } }
        if (info.ndFilters.size > 1) add { ChoiceRow("Filtro ND", info.ndFilters.map { it to if (it == 0f) "Sem ND" else "ND %.1f".format(it) }, c.nd ?: 0f) { d -> vm.setCap { it.copy(nd = d) } } }
        if (info.focalLengths.size > 1) add { ChoiceRow("Distância focal", info.focalLengths.map { it to "%.1f mm".format(it) }, c.focal ?: info.focalLengths.first()) { f -> vm.setCap { it.copy(focal = f) } } }
        if (info.zoomRange.upper > info.zoomRange.lower) add {
            val lo = info.zoomRange.lower; val hi = info.zoomRange.upper
            SliderRow("Zoom", "%.1f×".format(c.zoom), ((kotlin.math.ln(c.zoom) - kotlin.math.ln(lo)) / (kotlin.math.ln(hi) - kotlin.math.ln(lo)))) { p ->
                vm.setCap { it.copy(zoom = lo * Math.pow((hi / lo).toDouble(), p.toDouble()).toFloat()) }
            }
        }
        if (info.hasOis) add { SwitchRow("Estabilização óptica (OIS)", null, c.ois) { on -> vm.setCap { it.copy(ois = on) } } }
        if (info.eisModes.size > 1) add { ChoiceRow("Estabilização digital", info.eisModes.map { it to modeName(eisNames, it) }, c.eisMode) { m -> vm.setCap { it.copy(eisMode = m) } } }
        if (info.hasFlash) add { SwitchRow("Lanterna", "Luz contínua durante a gravação", c.torch) { on -> vm.setCap { it.copy(torch = on) } } }
    })
    if (s.mode == CaptureMode.SLOWMO) FootNote("Na câmera lenta o Android usa controles automáticos; estes ajustes valem para Vídeo e RAW.")
}

// ------------------------------------------------------------------ RAW

@Composable
private fun RawPage(s: UiState, vm: CineViewModel) {
    val info = s.camera
    if (info?.hasRaw != true || info.rawModes.isEmpty()) { FootNote("Esta lente não entrega RAW para apps."); return }
    val sensor = info.rawModes.first()
    val crops = RawCrop.availableFor(sensor.size)
    val crop = RawCrop.coerce(s.rawCrop, sensor.size)
    Card("Gravação", "Sensor de ${sensor.label}, até ${sensor.maxFps} fps. Cada quadro vira um .dng (CinemaDNG) com áudio em .wav ao lado.", rows {
        add { ChoiceRow("Enquadramento", crops.map { it to it.label }, crop) { c -> vm.update { it.copy(rawCrop = c) } } }
        add { ChoiceRow("Bits por pixel", listOf(12 to "12 bits · tudo o que o sensor entrega", 16 to "16 bits · compatibilidade máxima"), s.rawBits) { b -> vm.update { it.copy(rawBits = b) } } }
        add { ChoiceRow("Quadros por segundo", listOf(24, 25, 30).filter { it <= sensor.maxFps }.map { it to "$it fps" }, s.rawFps) { f -> vm.update { it.copy(rawFps = f) } } }
    })
    val st = s.storage
    val speed = st.speedMbps
    GroupTitle(if (st.external) "O que cabe em ${st.label}" else "O que cabe no armazenamento interno")
    Group {
        if (speed == null) {
            ActionRow(if (st.benchmarking != null) "Medindo a velocidade…" else "Medir a velocidade de gravação", "Grava 1 GB de teste e apaga em seguida", Icons.Rounded.Speed, enabled = st.benchmarking == null) { vm.benchmark() }
        } else {
            NavRow("Velocidade sustentada", "%.0f MB/s · %s".format(speed, Fmt.free(st.freeBytes))) { vm.benchmark() }
        }
        AnimatedVisibility(st.benchmarking != null) {
            LinearProgressIndicator(progress = { st.benchmarking ?: 0f }, color = LocalAccent.current, trackColor = Ocre.CartaoAlto,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp))
        }
        crops.forEach { cr ->
            GroupDivider()
            val p = RawPlan(sensor.size, cr, s.rawBits, s.rawFps)
            EstimateRow(p, speed, st.freeBytes, cr == crop) { vm.update { it.copy(rawCrop = cr) } }
        }
    }
    FootNote(buildString {
        append("Valores para ${s.rawBits} bits a ${s.rawFps} fps. \"No limite\" pode perder quadros quando o aparelho esquenta; o contador aparece no topo durante a gravação.")
        if (!st.external) append(if (st.removable.isNotEmpty()) " Há ${st.removable.joinToString()} conectado: escolha uma pasta nele em Armazenamento." else " Nenhum armazenamento externo conectado. O S23 não tem cartão SD: use um SSD ou pendrive USB-C 3.x.")
    })
}

@Composable
private fun EstimateRow(p: RawPlan, speed: Double?, free: Long, selected: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val need = p.mbPerSec
    val ok = speed != null && speed >= need * 1.15
    val marginal = speed != null && !ok && speed >= need
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${p.crop.label} · ${p.outW}×${p.outH}", style = Ocre.item.copy(fontSize = 16.sp))
            Text("precisa de %.0f MB/s".format(need), style = Ocre.resumo)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(when { speed == null -> "não medido"; ok -> "OK"; marginal -> "No limite"; else -> "Lento demais" },
                style = Ocre.resumo.copy(fontWeight = FontWeight.SemiBold, color = when { speed == null -> Ocre.Texto2; ok -> Ocre.Verde; marginal -> Ocre.Aviso; else -> Ocre.Gravacao }))
            if ((ok || marginal) && free >= 0) Text(Fmt.minutes(free / (need * 1e6)), style = Ocre.resumo)
        }
        Box(Modifier.width(36.dp), contentAlignment = Alignment.CenterEnd) {
            if (selected) Icon(Icons.Rounded.Check, "Selecionado", tint = accent, modifier = Modifier.size(20.dp))
        }
    }
}

// ------------------------------------------------------------------ monitor, áudio, armazenamento, aparência, sobre

@Composable
private fun MonitorPage(s: UiState, vm: CineViewModel) {
    Card("Imagem do monitor", "O arquivo continua em log; isto muda só o que você vê.", rows {
        add { ChoiceRow("Visualização", listOf(1 to "View assist (Rec.709)", 0 to "Log puro", 2 to "Falsa cor por paradas"), s.view) { v -> vm.update(false) { it.copy(view = v) } } }
        add { ChoiceRow("Zebra", listOf(0f to "Desligada", 0.70f to "70%", 0.80f to "80%", 0.90f to "90%", 0.95f to "95%"), s.zebra) { v -> vm.update(false) { it.copy(zebra = v) } } }
        add { ChoiceRow("Focus peaking", listOf(0f to "Desligado", 0.7f to "Baixo", 1f to "Médio", 1.6f to "Alto"), s.peaking) { v -> vm.update(false) { it.copy(peaking = v) } } }
        // (zebra e peaking: medidos na imagem normal; valem também com o monitor em log e na falsa cor)
        add { ChoiceRow("Dessqueeze anamórfico", listOf(1f, 1.33f, 1.5f, 1.8f, 2f).map { it to if (it == 1f) "Desligado" else "%.2f×".format(it) }, s.desqueeze) { v -> vm.update(false) { it.copy(desqueeze = v) } } }
    })
    FootNote("Zebra marca com listras o que passa do nível escolhido na imagem normal (Rec.709), mesmo com o monitor em log. Peaking pinta de vermelho as bordas em foco. Nenhum dos dois vai para o arquivo.")
    if (s.view == 2) FootNote("Falsa cor: verde é o cinza 18%, amarelo e laranja são +2 a +4 paradas, vermelho está estourando, azul e roxo são sombras profundas.")
    Card("Guias", null, rows {
        add { ChoiceRow("Proporção", Guide.entries.map { it to it.label }, s.guide) { g -> vm.update(false) { it.copy(guide = g) } } }
        add { SwitchRow("Grade 3×3", null, s.grid) { on -> vm.update(false) { it.copy(grid = on) } } }
        add { SwitchRow("Nível", "Aparece só quando o aparelho está inclinado", s.level) { on -> vm.update(false) { it.copy(level = on) } } }
        add { SwitchRow("Forma de onda e histograma", null, s.scopesOn) { on -> vm.update(false) { it.copy(scopesOn = on) } } }
    })
}

@Composable
private fun AudioPage(s: UiState, vm: CineViewModel) {
    Card(null, "Vídeo: AAC 320 kb/s, 48 kHz, estéreo. RAW: WAV sem compressão. Microfones USB-C entram sozinhos ao conectar. A câmera lenta grava sem som.", rows {
        add { SwitchRow("Gravar áudio", null, s.audio) { on -> vm.update(false) { it.copy(audio = on) } } }
    })
}

@Composable
private fun StoragePage(s: UiState, vm: CineViewModel, pickFolder: () -> Unit) {
    val st = s.storage
    Card("Destino", "Vídeos no interno vão para a Galeria, em Movies/OCRE. Para SSD ou pendrive USB-C, escolha uma pasta nele.", rows {
        add { NavRow(st.label, "${Fmt.free(st.freeBytes)}${st.speedMbps?.let { " · %.0f MB/s medidos".format(it) } ?: ""}") { vm.refreshStorage() } }
        if (st.removable.isNotEmpty()) add { NavRow("Conectado agora", st.removable.joinToString()) { pickFolder() } }
        add { ActionRow("Escolher pasta", "No interno ou num armazenamento USB", Icons.Rounded.Folder) { pickFolder() } }
        if (st.custom) add { ActionRow("Voltar para a pasta padrão (Galeria)") { vm.setFolder(null) } }
        add { ActionRow(if (st.benchmarking != null) "Medindo…" else "Medir velocidade", null, Icons.Rounded.Speed, enabled = st.benchmarking == null) { vm.benchmark() } }
    })
    Card("LUTs", "Um .cube 33³ de cada curva para Rec.709, idêntico ao view assist. Funciona no DaVinci, Premiere, Final Cut, CapCut e LumaFusion.", rows {
        add { ActionRow("Exportar todas as LUTs", "Para a pasta de destino", Icons.Rounded.Upload) { vm.exportLuts() } }
    })
}

/** Escolha do tema: cada cartão é uma miniatura desenhada com o próprio tema. */
@Composable
private fun ThemesPage(s: UiState, vm: CineViewModel) {
    FootNote("O tema muda cores, fontes, formas e o estilo de cada controle. Os controles ficam sempre no mesmo lugar, e a gravação não é afetada.")
    VSpace(12)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth >= 520.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Visual.entries.chunked(cols).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEachIndexed { c, v ->
                        Box(Modifier.weight(1f).springIn((r * cols + c) * 45, from = 0.92f, dy = 10.dp)) {
                            ThemeCard(v, s.visual == v) { if (s.visual != v) vm.update(false) { it.copy(visual = v) } }
                        }
                    }
                    if (row.size < cols) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    Card("Cor de destaque", "A cor da paleta do One UI (Papel de parede e estilo) substitui a do tema nos destaques.", rows {
        add { SwitchRow("Usar a cor do sistema", if (s.systemAccent) "Destaques na cor da sua paleta" else "Destaques na cor do tema", s.systemAccent) { on -> vm.update(false) { it.copy(systemAccent = on) } } }
    })
}

@Composable
private fun ThemeCard(v: Visual, selected: Boolean, onClick: () -> Unit) {
    val outer = LocalAccent.current
    val src = remember { MutableInteractionSource() }
    val tick = rememberTick()
    val ring by animateFloatAsState(if (selected) 1f else 0f, Motion.bouncy(), label = "ring")
    ProvideSpec(Themes.of(v), false) {
        val t = LocalSpec.current
        Column(
            Modifier.fillMaxWidth().pressScale(src).clip(RoundedCornerShape(22.dp))
                .border((1 + 2 * ring).dp, if (selected) outer else t.divider, RoundedCornerShape(22.dp))
                .clickable(interactionSource = src, indication = null) { tick(); onClick() },
        ) {
            ThemeMini(t)
            Row(Modifier.fillMaxWidth().background(t.surface).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(v.label + if (v == Visual.INSTRUMENTO) " · padrão" else "", style = Ocre.item.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
                    Text(v.blurb, style = Ocre.resumo.copy(fontSize = 12.sp), maxLines = 2)
                }
                Box(Modifier.size(26.dp).graphicsLayer { scaleX = ring; scaleY = ring; alpha = ring }.clip(CircleShape).background(outer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Miniatura do tema: fundo, quadro da imagem, faixa de exposição e botão de gravar, com as fontes e cores dele. */
@Composable
private fun ThemeMini(t: ThemeSpec) {
    val accent = LocalAccent.current
    Box(Modifier.fillMaxWidth().height(118.dp).background(t.bg)) {
        val img = Brush.linearGradient(listOf(Color(0xFF8A4A22), Color(0xFF3A2216), Color(0xFFB9B4AC)))
        if (t.overlay) Box(Modifier.matchParentSize().background(img))
        if (t.blurBg) Box(Modifier.matchParentSize().background(Brush.radialGradient(listOf(Color(0xFF5A3420), t.bg))))
        Row(Modifier.matchParentSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape((t.frameRadius / 2).dp)).then(if (t.overlay) Modifier else Modifier.background(img))) {
                if (t.overlay) Box(Modifier.align(Alignment.Center).size(22.dp).border(1.dp, t.accent, RoundedCornerShape(2.dp)))
            }
            Column(Modifier.width(92.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                Row(Modifier.ctrlSurface().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(if (t.capsLabels) "ISO" else "ISO", style = Ocre.legenda.copy(fontSize = 8.sp))
                    Spacer(Modifier.width(4.dp))
                    Text("800", style = Ocre.valor.copy(fontSize = 12.sp, color = accent))
                }
                Text(if (t.capsLabels) "S-LOG3" else "S-Log3", style = Ocre.valor.copy(fontSize = 11.sp, color = t.text2))
                Box(Modifier.size(34.dp).clip(CircleShape).background(if (t.shutter == ShutterSkin.DISC) t.text else Color.Transparent)
                    .border(2.dp, if (t.shutter == ShutterSkin.DISC) Color.Transparent else if (t.shutter == ShutterSkin.GLOW) accent else t.text, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(if (t.shutter == ShutterSkin.DISC) 12.dp else 24.dp).clip(CircleShape).background(if (t.shutter == ShutterSkin.DISC) accent else t.rec))
                }
            }
        }
    }
}

@Composable
private fun AboutPage(s: UiState) {
    FootNote("Cada lente abaixo foi lida do hardware agora; o app só mostra os controles que ela aceita.")
    s.cameras.forEach { c ->
        Card(c.label, null, rows {
            add {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    c.isoRange?.let { Text("ISO ${it.lower}–${it.upper}", style = Ocre.resumo) }
                    c.exposureRange?.let { Text("Obturador ${Fmt.shutter(it.lower)} a ${Fmt.shutter(it.upper)}", style = Ocre.resumo) }
                    Text("10 bits: ${if (c.hlg10) "sim" else "não"} · RAW: ${c.rawModes.firstOrNull()?.let { "${it.label} até ${it.maxFps} fps" } ?: "não"} · controle manual: ${if (c.manualSensor) "sim" else "não"}", style = Ocre.resumo)
                    Text("Vídeo: " + c.videoModes.take(4).joinToString { "${it.label}@${it.maxFps}" }, style = Ocre.resumo)
                    if (c.highSpeed.isNotEmpty()) Text("Câmera lenta: " + c.highSpeed.joinToString { "${it.first.height}p${it.second}" }, style = Ocre.resumo)
                }
            }
        })
    }
    FootNote("S-Log2/3 (Sony), LogC3/LogC4 (ARRI), V-Log (Panasonic), Canon Log 3 (Canon), F-Log/F-Log2 (Fujifilm), Log3G10 (RED), Film Gen 5 e DaVinci Intermediate (Blackmagic) e D-Log (DJI) são marcas dos respectivos fabricantes. O OCRE implementa as fórmulas publicadas para compatibilidade e não é afiliado a eles.")
}

/**
 * Fundo opaco dos Ajustes como alvo de toque: o Compose entrega o evento só ao irmão de cima que tem pointerInput,
 * então a câmera (irmã de baixo) não recebe toque nem pinça. Não consome nada: a rolagem das páginas continua
 * funcionando (consumir aqui cancelava o arraste delas).
 */
private fun Modifier.consumeTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}
