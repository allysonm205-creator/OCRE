package app.ocre.cine.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Movimento no estilo do iOS 27: tudo anda por molas (nada de curvas lineares), com um pouco de
 * elasticidade ao chegar; seletores escorregam como uma gota de vidro que estica na direção do
 * movimento; números rolam na direção da mudança; o que aparece cresce do ponto de onde veio.
 * Vale para todos os temas: o tema muda a aparência, não o movimento.
 */
object Motion {
    /** Resposta rápida, quase sem sobra: toques, trocas de cor. */
    fun <T> snappy(): androidx.compose.animation.core.FiniteAnimationSpec<T> = spring(dampingRatio = 0.86f, stiffness = 700f)
    /** Padrão: chega com uma leve sobra elástica. */
    fun <T> fluid(): androidx.compose.animation.core.FiniteAnimationSpec<T> = spring(dampingRatio = 0.74f, stiffness = 380f)
    /** Elástico visível: botões soltos, seletores. */
    fun <T> bouncy(): androidx.compose.animation.core.FiniteAnimationSpec<T> = spring(dampingRatio = 0.62f, stiffness = 420f)
    /** Lento e macio: folhas e páginas. */
    fun <T> gentle(): androidx.compose.animation.core.FiniteAnimationSpec<T> = spring(dampingRatio = 0.9f, stiffness = 230f)
    fun <T> colorTween(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(240, easing = FastOutSlowInEasing)
}

/** Toque tátil curto, para cada passo de seleção. */
@Composable
fun rememberTick(): () -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { h.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
}

/** Afunda ao pressionar e volta com elasticidade, como um botão de vidro do iOS 27. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.9f else 1f, if (pressed) Motion.snappy() else Motion.bouncy(), label = "press")
    return this.graphicsLayer { scaleX = s; scaleY = s }
}

/** Entrada com mola: cresce de [from] e sobe [dy], depois de [delayMs]. */
fun Modifier.springIn(delayMs: Int = 0, from: Float = 0.9f, dy: Dp = 0.dp): Modifier = composed {
    val a = remember { Animatable(0f) }
    val dyPx = with(LocalDensity.current) { dy.toPx() }
    LaunchedEffect(Unit) { if (delayMs > 0) delay(delayMs.toLong()); a.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 320f)) }
    graphicsLayer {
        val v = a.value
        alpha = v.coerceIn(0f, 1f)
        val sc = from + (1f - from) * v
        scaleX = sc; scaleY = sc
        translationY = dyPx * (1f - v)
    }
}

private fun numeric(s: String): Double? = Regex("-?[0-9]+([.,][0-9]+)?").find(s.replace("/", " "))?.value?.replace(',', '.')?.toDoubleOrNull()

/** Texto que rola para cima quando o número sobe e para baixo quando desce. */
@Composable
fun RollingText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    AnimatedContent(
        text, modifier,
        transitionSpec = {
            val a = numeric(initialState); val b = numeric(targetState)
            val up = if (a != null && b != null) b >= a else true
            (slideInVertically(Motion.fluid()) { if (up) it else -it } + fadeIn(tween(160))) togetherWith
                (slideOutVertically(Motion.fluid()) { if (up) -it else it } + fadeOut(tween(110))) using SizeTransform(clip = true)
        },
        label = "roll",
    ) { Text(it, style = style, maxLines = 1, softWrap = false) }
}

/**
 * Seletor com uma "lente" que escorrega até a opção escolhida. As duas bordas andam com molas diferentes:
 * a da frente corre, a de trás segue, e a lente estica no caminho e se acomoda ao chegar.
 */
@Composable
fun <T> SlidingSelector(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    enabled: Boolean = true,
    spacing: Dp = 0.dp,
    indicator: @Composable (Modifier) -> Unit,
    item: @Composable (T, Boolean) -> Unit,
) {
    // posições guardadas por opção (não por índice): a lista pode mudar quando a lente muda
    val bounds = remember { mutableStateMapOf<Any?, Rect>() }
    val sel = options.indexOf(selected).coerceAtLeast(0)
    val prev = remember { intArrayOf(sel) }
    val forward = sel >= prev[0]
    val r = bounds[options.getOrNull(sel)]
    val lead = spring<Float>(dampingRatio = 0.7f, stiffness = 640f)
    val trail = spring<Float>(dampingRatio = 0.78f, stiffness = 260f)
    val aStart = remember { Animatable(0f) }; val aEnd = remember { Animatable(0f) }
    val aCross = remember { Animatable(0f) }; val aCrossPos = remember { Animatable(0f) }
    val placed = remember { booleanArrayOf(false) }
    LaunchedEffect(r, forward) {
        val rr = r ?: return@LaunchedEffect
        val ts = if (vertical) rr.top else rr.left; val te = if (vertical) rr.bottom else rr.right
        val tc = if (vertical) rr.width else rr.height; val tp = if (vertical) rr.left else rr.top
        if (!placed[0]) {
            // primeira vez (ou o seletor acabou de aparecer): a lente nasce no lugar, sem voar da borda
            aStart.snapTo(ts); aEnd.snapTo(te); aCross.snapTo(tc); aCrossPos.snapTo(tp); placed[0] = true
        } else coroutineScope {
            launch { aStart.animateTo(ts, if (forward) trail else lead) }
            launch { aEnd.animateTo(te, if (forward) lead else trail) }
            launch { aCross.animateTo(tc, Motion.fluid()) }
            launch { aCrossPos.animateTo(tp, Motion.fluid()) }
        }
        prev[0] = sel
    }
    val start = aStart.value; val end = aEnd.value; val cross = aCross.value; val crossPos = aCrossPos.value
    val d = LocalDensity.current
    val tick = rememberTick()
    Box(modifier) {
        if (r != null && placed[0]) {
            val len = (end - start).coerceAtLeast(0f)
            val m = Modifier
                .offset { if (vertical) IntOffset(crossPos.roundToInt(), start.roundToInt()) else IntOffset(start.roundToInt(), crossPos.roundToInt()) }
                .size(with(d) { (if (vertical) cross else len).toDp() }, with(d) { (if (vertical) len else cross).toDp() })
            indicator(m)
        }
        val content: @Composable () -> Unit = {
            options.forEachIndexed { i, o ->
                Box(
                    Modifier.onGloballyPositioned { bounds[o] = it.boundsInParent() }
                        .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            tick(); onSelect(o)
                        },
                    contentAlignment = Alignment.Center,
                ) { item(o, i == sel) }
            }
        }
        if (vertical) Column(verticalArrangement = Arrangement.spacedBy(spacing), horizontalAlignment = Alignment.CenterHorizontally) { content() }
        else Row(horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}
