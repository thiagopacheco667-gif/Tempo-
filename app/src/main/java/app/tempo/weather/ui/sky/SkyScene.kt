package app.tempo.weather.ui.sky

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.isActive

/** Estado compartilhado entre o fundo e os painéis de vidro (mesma cena, mesmo relógio). */
class SkyEnvironment(
    val renderer: SkyRenderer,
    val state: State<SkyState>,
    val palette: State<SkyPalette>,
    val time: MutableFloatState,
    val quality: MutableState<SkyQuality>,
    val rootSize: MutableState<Size>,
)

val LocalSky = staticCompositionLocalOf<SkyEnvironment?> { null }

/**
 * Fundo atmosférico animado + provedor da cena para os painéis de vidro.
 *
 * Desempenho:
 * - o tempo é lido só dentro do desenho: cada quadro apenas redesenha, sem recomposição;
 * - o relógio roda apenas com a tela em primeiro plano (RESUMED);
 * - qualidade 2/1/0 escolhida pelo modo de economia de bateria e pela escala de animação do
 *   sistema, e reduzida automaticamente se os quadros ficarem lentos.
 */
@Composable
fun SkyScene(target: SkyState, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val renderer = remember(density) { SkyRenderer(density) }
    val quality = remember { mutableStateOf(initialQuality(context)) }
    val time = remember { mutableFloatStateOf(0f) }
    val rootSize = remember { mutableStateOf(Size.Zero) }
    val stateHolder = remember { mutableStateOf(target) }
    stateHolder.value = target

    // Transição suave das cores quando muda a condição ou o período do dia.
    val goal = SkyPalette.of(target)
    val spec = tween<Color>(1800)
    val top by animateColorAsState(goal.top, spec, label = "top")
    val mid by animateColorAsState(goal.mid, spec, label = "mid")
    val bottom by animateColorAsState(goal.bottom, spec, label = "bottom")
    val glow by animateColorAsState(goal.glow, spec, label = "glow")
    val palette = remember { mutableStateOf(goal) }
    palette.value = SkyPalette(top, mid, bottom, glow)

    // Relógio de animação: só em primeiro plano.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val running = lifecycle.isAtLeast(Lifecycle.State.RESUMED) && quality.value.level > 0
    LaunchedEffect(running, quality.value.level) {
        if (!running) return@LaunchedEffect
        val level = quality.value.level
        var last = 0L
        var frames = 0
        var slow = 0
        var sum = 0L
        var skip = false
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = now - last
                    sum += dt; frames++
                    if (frames == 90) {
                        // média > 24 ms (~40 fps) em duas janelas seguidas → reduz efeitos
                        slow = if (sum / frames > 24_000_000L) slow + 1 else 0
                        if (slow >= 2 && level > 0) quality.value = SkyQuality(level - 1)
                        frames = 0; sum = 0
                    }
                    // nível reduzido: ~30 fps (atualiza o tempo em quadros alternados)
                    skip = level == 1 && !skip
                    if (!skip) time.floatValue = (time.floatValue + dt / 1e9f) % 7200f
                }
                last = now
            }
        }
    }

    val env = remember { SkyEnvironment(renderer, stateHolder, palette, time, quality, rootSize) }
    CompositionLocalProvider(LocalSky provides env) {
        Box(modifier.fillMaxSize().onSizeChanged { rootSize.value = Size(it.width.toFloat(), it.height.toFloat()) }) {
            // Troca de composição (ex.: nublado → chuva) com dissolução entre as cenas.
            Crossfade(targetState = target.kind to target.time, animationSpec = tween(1400), label = "sky") { (kind, tod) ->
                val frozen = remember(kind, tod) { target }
                Canvas(Modifier.fillMaxSize()) {
                    val s = if (frozen.kind == stateHolder.value.kind && frozen.time == stateHolder.value.time) stateHolder.value else frozen
                    renderer.draw(this, s, palette.value, time.floatValue, quality.value)
                }
            }
            // Véu superior discreto: garante leitura da barra de status e do cabeçalho sob nuvens claras.
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x59050A16), 0.16f to Color.Transparent)))
            // Véu inferior: aprofunda o fundo onde ficam os painéis, sem esconder o céu.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color(0xCC03060E)),
                ),
            )
            content()
        }
    }
}

/**
 * Painel de vidro fosco: desenha a própria cena por trás com desfoque real (Android 12+),
 * alinhada à posição do painel na tela. Em aparelhos antigos ou com efeitos reduzidos, usa
 * apenas uma camada translúcida.
 */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    shape: Shape,
    tint: Color = Color(0x2E0A1222),
    content: @Composable BoxScope.() -> Unit,
) {
    val sky = LocalSky.current
    val origin = remember { mutableStateOf(Offset.Zero) }
    val blurPx = with(LocalDensity.current) { 28.dp.toPx() }
    Box(
        modifier
            .clip(shape)
            .onGloballyPositioned { origin.value = it.positionInRoot() },
    ) {
        if (sky != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sky.quality.value.backdropBlur) {
            Canvas(
                Modifier.matchParentSize().graphicsLayer {
                    renderEffect = BlurEffect(blurPx, blurPx, TileMode.Clamp)
                    clip = true
                },
            ) {
                val root = sky.rootSize.value
                if (root.width > 0f) {
                    translate(-origin.value.x, -origin.value.y) {
                        sky.renderer.draw(this, sky.state.value, sky.palette.value, sky.time.floatValue, sky.quality.value,
                            root.width, root.height)
                    }
                }
            }
        }
        Box(
            Modifier.matchParentSize()
                .background(Brush.verticalGradient(listOf(tint.copy(alpha = tint.alpha + 0.06f), tint)))
                .border(1.dp, Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x0DFFFFFF))), shape),
        )
        content()
    }
}

private fun initialQuality(context: Context): SkyQuality {
    val scale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    if (scale == 0f) return SkyQuality(0) // usuário desativou animações no sistema
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    return if (pm?.isPowerSaveMode == true) SkyQuality(1) else SkyQuality(2)
}
