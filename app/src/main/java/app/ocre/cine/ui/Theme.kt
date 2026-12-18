package app.ocre.cine.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/**
 * Cores e estilos de texto do tema atual. Leem o [LocalSpec], por isso só valem dentro de composição:
 * trocar de tema redesenha a tela inteira, Ajustes incluídos.
 */
object Ocre {
    private val t: ThemeSpec @Composable get() = LocalSpec.current

    val Fundo: Color @Composable get() = t.bg
    val Cartao: Color @Composable get() = t.surface
    val CartaoAlto: Color @Composable get() = t.surfaceHi
    val Divisor: Color @Composable get() = t.divider
    val Texto: Color @Composable get() = t.text
    val Texto2: Color @Composable get() = t.text2
    val Vidro: Color @Composable get() = t.ctrl
    val Gravacao: Color @Composable get() = t.rec

    val Verde = Color(0xFF34C77B)
    val Aviso = Color(0xFFFFB340)
    val OcreMarca = Color(0xFFD9902F)

    val titulo: TextStyle @Composable get() = TextStyle(fontFamily = t.bodyFont, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = t.text, lineHeight = 34.sp, letterSpacing = (-0.5).sp)
    val secao: TextStyle @Composable get() = TextStyle(fontFamily = t.bodyFont, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = t.text2)
    val item: TextStyle @Composable get() = TextStyle(fontFamily = t.bodyFont, fontSize = 17.sp, fontWeight = FontWeight.Normal, color = t.text)
    val resumo: TextStyle @Composable get() = TextStyle(fontFamily = t.bodyFont, fontSize = 14.sp, fontWeight = FontWeight.Normal, color = t.text2)
    /** Rótulo pequeno de controle (ISO, Obturador…). */
    val legenda: TextStyle @Composable get() = TextStyle(fontFamily = t.labelFont, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = t.text2,
        letterSpacing = if (t.capsLabels) 0.8.sp else 0.sp)
    /** Valor numérico de controle (800, 1/60…). */
    val valor: TextStyle @Composable get() = TextStyle(fontFamily = t.numFont, fontSize = 16.sp, fontWeight = t.numWeight, color = t.text, fontFeatureSettings = "tnum")
}

/** Cor de destaque atual: a do tema, ou a da paleta do sistema se o usuário pedir. */
val LocalAccent = staticCompositionLocalOf { Themes.INSTRUMENTO.accent }

@Composable
fun OcreTheme(visual: Visual, systemAccent: Boolean = false, content: @Composable () -> Unit) =
    ProvideSpec(Themes.of(visual), systemAccent, content)

@Composable
fun ProvideSpec(spec: ThemeSpec, systemAccent: Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val accent = if (systemAccent && Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(ctx).primary else spec.accent
    val base = if (spec.light) lightColorScheme(primary = accent) else darkColorScheme(primary = accent)
    MaterialTheme(colorScheme = base.copy(background = spec.bg, surface = spec.surface, onSurface = spec.text, onBackground = spec.text, error = spec.rec)) {
        CompositionLocalProvider(LocalSpec provides spec, LocalAccent provides accent, content = content)
    }
}

/** Forma dos controles do tema. */
@Composable
fun ctrlShape(): Shape { val r = LocalSpec.current.radius; return if (r >= 999) CircleShape else RoundedCornerShape(r.dp) }

/**
 * Superfície de um controle no estilo do tema: vidro líquido (brilho de borda), contorno fino,
 * tecla em relevo ou sólido.
 */
@Composable
fun Modifier.ctrlSurface(shape: Shape = ctrlShape(), fill: Color? = null): Modifier {
    val t = LocalSpec.current
    val bg = fill ?: t.ctrl
    return when {
        t.glass -> this.shadow(10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f)).clip(shape).background(bg)
            .border(0.7.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.22f))), shape)
        t.icons == IconSkin.RAISED -> this.shadow(4.dp, shape).clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF2E2E33), bg))).border(1.dp, Color.White.copy(alpha = 0.06f), shape)
        t.ctrlLine.alpha > 0f -> this.clip(shape).background(bg).border(1.dp, t.ctrlLine, shape)
        else -> this.clip(shape).background(bg)
    }
}

/** Botão redondo (ou quadrado, conforme o tema) de ícone. */
@Composable
fun GlassIcon(icon: ImageVector, desc: String, active: Boolean = false, size: Int = 44, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val t = LocalSpec.current
    val accent = LocalAccent.current
    val shape = when (t.icons) { IconSkin.SQUARE, IconSkin.HUD, IconSkin.RAISED -> RoundedCornerShape(if (t.icons == IconSkin.RAISED) 10.dp else 6.dp); else -> CircleShape }
    val fill by animateColorAsState(
        when {
            active && t.icons == IconSkin.OUTLINE -> t.text
            active && t.icons == IconSkin.HUD -> t.sel
            active -> accent
            else -> t.ctrl
        }, Motion.colorTween(), label = "iconbg",
    )
    val fg by animateColorAsState(
        when {
            active && t.icons == IconSkin.OUTLINE -> t.bg
            active && t.icons == IconSkin.HUD -> t.accent
            active -> t.onAccent
            else -> t.text
        }, Motion.colorTween(), label = "iconfg",
    )
    val haptic = rememberTick()
    Box(
        Modifier.size(size.dp).pressScale(src).ctrlSurface(shape, fill)
            .clickable(interactionSource = src, indication = null) { haptic(); onClick() },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = fg, modifier = Modifier.size((size * 0.48f).dp)) }
}

/** Pílula de opção (predefinições do painel de ajuste). */
@Composable
fun GlassChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val t = LocalSpec.current
    val bg by animateColorAsState(if (selected) t.sel else t.ctrl, Motion.colorTween(), label = "chipbg")
    val fg by animateColorAsState(if (selected) t.onSel else t.text, Motion.colorTween(), label = "chipfg")
    val haptic = rememberTick()
    Box(
        Modifier.heightIn(min = 36.dp).pressScale(src).ctrlSurface(fill = bg)
            .clickable(interactionSource = src, indication = null) { haptic(); onClick() }.padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (t.capsLabels) text.uppercase() else text, style = Ocre.valor.copy(fontSize = 13.sp, color = fg)) }
}

/** Contorno com brilho de vidro, para cartões grandes (Ajustes no tema Aurora). */
fun Modifier.glassEdge(radius: Float) = this.drawWithContent {
    drawContent()
    drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f))), Offset.Zero, size,
        CornerRadius(radius), style = Stroke(1.5f))
}

// ------------------------------------------------------------------ lista dos Ajustes

@Composable
fun GroupTitle(text: String) {
    val t = LocalSpec.current
    Text(if (t.capsLabels) text.uppercase() else text, style = Ocre.secao.copy(letterSpacing = if (t.capsLabels) 1.sp else 0.sp),
        modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp))
}

/** Cartão arredondado que agrupa linhas, separadas por divisores finos. */
@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    val t = LocalSpec.current
    val r = if (t.radius >= 999) 26.dp else (t.radius + 6).dp
    val shape = RoundedCornerShape(r)
    var m = Modifier.fillMaxWidth().clip(shape).background(t.surface)
    if (t.ctrlLine.alpha > 0f && !t.glass) m = m.border(1.dp, t.divider, shape)
    if (t.glass) m = m.glassEdge(with(LocalDensity.current) { r.toPx() })
    Column(m.padding(vertical = 4.dp), content = content)
}

@Composable
fun GroupDivider() = HorizontalDivider(Modifier.padding(horizontal = 24.dp), thickness = 0.5.dp, color = Ocre.Divisor)

@Composable
fun FootNote(text: String) = Text(text, style = Ocre.resumo.copy(fontSize = 13.sp), modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp))

@Composable
fun NavRow(title: String, value: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val haptic = rememberTick()
    Column(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = enabled) { haptic(); onClick() }.padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = Ocre.item.copy(color = if (enabled) Ocre.Texto else Ocre.Texto2))
        if (value != null) RollingText(value, Ocre.resumo.copy(color = if (enabled) accent else Ocre.Texto2))
    }
}

@Composable
fun SwitchRow(title: String, summary: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val accent = LocalAccent.current
    val t = LocalSpec.current
    val haptic = rememberTick()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = enabled) { haptic(); onChange(!checked) }.padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Ocre.item)
            if (summary != null) Text(summary, style = Ocre.resumo)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onCheckedChange = { haptic(); onChange(it) }, enabled = enabled, colors = SwitchDefaults.colors(
            checkedTrackColor = accent, checkedThumbColor = if (t.light) Color.White else t.bg, uncheckedTrackColor = t.surfaceHi,
            uncheckedThumbColor = t.text2, uncheckedBorderColor = Color.Transparent))
    }
}

@Composable
fun SliderRow(title: String, value: String, fraction: Float, onChange: (Float) -> Unit) {
    val accent = LocalAccent.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Ocre.item, modifier = Modifier.weight(1f))
            RollingText(value, Ocre.resumo.copy(color = accent))
        }
        Slider(fraction.coerceIn(0f, 1f), onChange, colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Ocre.CartaoAlto))
    }
}

@Composable
fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    NavRow(title, options.firstOrNull { it.first == selected }?.second ?: "—", enabled = enabled && options.size > 1) { open = true }
    if (open) ChoiceDialog(title, options, selected, onDismiss = { open = false }) { onSelect(it); open = false }
}

/** Lista de opções num cartão que surge com mola, como um menu do iOS 27. */
@Composable
fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    val accent = LocalAccent.current
    val t = LocalSpec.current
    val haptic = rememberTick()
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.springIn().widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(if (t.radius >= 999) 28.dp else (t.radius + 8).dp))
            .background(t.surfaceHi).then(if (t.glass) Modifier.glassEdge(80f) else Modifier).padding(vertical = 18.dp)) {
            Text(title, style = Ocre.item.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
            val maxList = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 170).coerceIn(120, 520).dp
            Column(Modifier.heightIn(max = maxList).verticalScroll(rememberScrollState())) {
                options.forEach { (v, label) ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { haptic(); onSelect(v) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(v == selected, onClick = { onSelect(v) }, colors = RadioButtonDefaults.colors(selectedColor = accent, unselectedColor = Ocre.Texto2))
                        Text(label, style = Ocre.item, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Text("Cancelar", style = Ocre.item.copy(color = accent, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onDismiss).padding(horizontal = 28.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
fun ActionRow(title: String, summary: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val accent = LocalAccent.current
    val haptic = rememberTick()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled) { haptic(); onClick() }.padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, tint = if (enabled) accent else Ocre.Texto2, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(16.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = Ocre.item.copy(color = if (enabled) accent else Ocre.Texto2))
            if (summary != null) Text(summary, style = Ocre.resumo)
        }
    }
}

@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))
