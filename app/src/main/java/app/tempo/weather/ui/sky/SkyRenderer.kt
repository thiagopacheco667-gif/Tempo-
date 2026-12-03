package app.tempo.weather.ui.sky

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/** Nível de detalhe: 2 = completo, 1 = reduzido, 0 = estático (sem animação). */
@JvmInline
value class SkyQuality(val level: Int) {
    val particleFactor get() = when (level) { 2 -> 1f; 1 -> 0.5f; else -> 0.35f }
    val cloudLayers get() = if (level >= 2) 3 else 2
    val backdropBlur get() = level >= 2
}

/**
 * Desenha a atmosfera em camadas. Sem alocação por quadro: partículas são sementes fixas cuja
 * posição é função do tempo; nuvens, névoa, halos e raios são sprites pré-renderizados.
 */
class SkyRenderer(private val density: Density) {

    /** pixels por dp */
    private val dp1 = density.density


    // ---------- sementes (geradas uma vez) ----------
    private val rnd = Random(20261203)
    private val rain = FloatArray(260 * 5) { rnd.nextFloat() }  // x, fase, velocidade, comprimento, plano
    private val snow = FloatArray(180 * 5) { rnd.nextFloat() }  // x, fase, velocidade, tamanho, balanço
    private val stars = FloatArray(110 * 4) { rnd.nextFloat() } // x, y, brilho, frequência
    private val clouds = FloatArray(3 * 5 * 3) { rnd.nextFloat() } // plano × nuvem × (x, y, escala)

    // ---------- sprites (gerados na primeira utilização) ----------
    private val cloudLight by lazy { cloudSprite(dark = false) }
    private val cloudDark by lazy { cloudSprite(dark = true) }
    private val fog by lazy { fogSprite() }
    private val glow by lazy { glowSprite() }
    private val rays by lazy { raysSprite() }
    private val moon by lazy { moonSprite() }

    private val boltPath = Path()
    private var boltKey = -1L

    // Filtros de cor reaproveitados (evita alocar a cada quadro)
    private val tints = HashMap<Long, ColorFilter>()
    private fun tint(c: Color): ColorFilter = tints.getOrPut(c.value.toLong()) { ColorFilter.tint(c, BlendMode.Modulate) }

    private var skyBrush: Brush? = null
    private var skyBrushKey = 0L
    private var skyBrushH = 0f

    /**
     * Desenha a cena em uma área de [w]×[h] (normalmente a tela inteira). Os painéis de vidro
     * chamam com o tamanho da tela e uma translação, para desfocar exatamente o céu por trás deles.
     */
    fun draw(scope: DrawScope, s: SkyState, p: SkyPalette, t: Float, q: SkyQuality,
             w: Float = scope.size.width, h: Float = scope.size.height) = with(scope) {
        // 1) céu
        val key = p.top.value.toLong() xor (p.mid.value.toLong() * 31) xor (p.bottom.value.toLong() * 17)
        if (skyBrush == null || key != skyBrushKey || skyBrushH != h) {
            skyBrush = Brush.verticalGradient(0f to p.top, 0.55f to p.mid, 1f to p.bottom, startY = 0f, endY = h)
            skyBrushKey = key; skyBrushH = h
        }
        drawRect(skyBrush!!, size = Size(w, h))

        // 2) astros
        when {
            s.isNight -> drawNight(s, t, q, w, h)
            s.kind == SkyKind.CLEAR || s.kind == SkyKind.PARTLY || s.time != SkyTime.DAY -> drawSun(s, p, t, w, h)
        }

        // 3) nuvens (de trás para frente)
        drawClouds(s, t, q, w, h)

        // 4) névoa
        if (s.kind == SkyKind.FOG) drawFog(s, t, w, h, layers = if (q.level >= 2) 5 else 3, strength = 1f)
        else if (s.hasRain && s.intensity > 0.6f) drawFog(s, t, w, h, layers = 2, strength = 0.35f)

        // 5) precipitação
        if (s.hasRain) drawRain(s, t, q, w, h)
        if (s.kind == SkyKind.SNOW) drawSnow(s, t, q, w, h)

        // 6) relâmpagos
        if (s.kind == SkyKind.STORM) drawLightning(t, w, h)
    }

    // ---------------------------------------------------------------- astros

    private fun DrawScope.drawSun(s: SkyState, p: SkyPalette, t: Float, w: Float, h: Float) {
        val prog = s.sunProgress ?: if (s.time == SkyTime.SUNSET) 0.95f else 0.5f
        val cx = w * (0.12f + 0.76f * prog)
        val cy = h * (0.46f - 0.34f * sin(PI.toFloat() * prog))
        val obscured = s.cloudiness.coerceIn(0f, 1f)
        val haloR = w * if (s.time == SkyTime.DAY) 0.55f else 0.75f
        // halo amplo (luz ambiente)
        drawImage(glow, dstOffset = IntOffset((cx - haloR).toInt(), (cy - haloR).toInt()),
            dstSize = IntSize((haloR * 2).toInt(), (haloR * 2).toInt()),
            alpha = (0.85f - obscured * 0.55f).coerceIn(0.15f, 0.85f), colorFilter = tint(p.glow.copy(alpha = 1f)))
        if (obscured > 0.7f) return
        // raios suaves, girando muito devagar
        val rr = w * 0.62f
        rotate(degrees = t * 1.2f, pivot = Offset(cx, cy)) {
            drawImage(rays, dstOffset = IntOffset((cx - rr).toInt(), (cy - rr).toInt()),
                dstSize = IntSize((rr * 2).toInt(), (rr * 2).toInt()),
                alpha = (0.35f - obscured * 0.4f).coerceAtLeast(0f))
        }
        // disco
        val core = w * 0.055f
        drawImage(glow, dstOffset = IntOffset((cx - core * 3).toInt(), (cy - core * 3).toInt()),
            dstSize = IntSize((core * 6).toInt(), (core * 6).toInt()), alpha = 0.9f,
            colorFilter = tint(if (s.time == SkyTime.DAY) Color(0xFFFFF4D6) else Color(0xFFFFB070)))
        drawCircle(if (s.time == SkyTime.DAY) Color(0xFFFFFBEF) else Color(0xFFFFD2A0), core, Offset(cx, cy), alpha = 0.95f)
    }

    private fun DrawScope.drawNight(s: SkyState, t: Float, q: SkyQuality, w: Float, h: Float) {
        val visible = (1f - s.cloudiness * 1.05f).coerceIn(0f, 1f)
        if (visible > 0.02f) {
            val n = (110 * (if (q.level >= 1) 1f else 0.6f)).toInt()
            for (i in 0 until n) {
                val o = i * 4
                val x = stars[o] * w
                val y = stars[o + 1] * h * 0.62f
                val base = 0.25f + stars[o + 2] * 0.65f
                val tw = 0.65f + 0.35f * sin(t * (0.6f + stars[o + 3] * 1.8f) + i)
                val r = (0.6f + stars[o + 2] * 1.1f) * dp1
                drawCircle(Color.White, r, Offset(x, y), alpha = (base * tw * visible).coerceIn(0f, 1f))
            }
        }
        // lua (atrás das nuvens, mais apagada quanto mais nublado)
        val mr = w * 0.085f
        val cx = w * 0.78f
        val cy = h * 0.16f
        val a = (1f - s.cloudiness * 0.75f).coerceIn(0.12f, 1f)
        drawImage(glow, dstOffset = IntOffset((cx - mr * 5).toInt(), (cy - mr * 5).toInt()),
            dstSize = IntSize((mr * 10).toInt(), (mr * 10).toInt()), alpha = 0.35f * a, colorFilter = tint(Color(0xFF9DB7FF)))
        drawImage(moon, dstOffset = IntOffset((cx - mr).toInt(), (cy - mr).toInt()),
            dstSize = IntSize((mr * 2).toInt(), (mr * 2).toInt()), alpha = 0.95f * a)
    }

    // ---------------------------------------------------------------- nuvens

    private fun DrawScope.drawClouds(s: SkyState, t: Float, q: SkyQuality, w: Float, h: Float) {
        val cover = s.cloudiness
        if (cover < 0.05f) return
        val stratusAlpha = when {
            s.kind == SkyKind.FOG -> 0f
            cover >= 0.85f -> if (s.isNight) 0.35f else 0.55f
            else -> 0f
        }
        val dark = s.kind == SkyKind.STORM || s.kind == SkyKind.RAIN || s.kind == SkyKind.SNOW ||
            (s.kind == SkyKind.DRIZZLE)
        val sprite = if (dark) cloudDark else cloudLight
        val night = s.isNight
        val tone = when {
            night && s.kind == SkyKind.STORM -> Color(0xFF3A3D52)
            night -> Color(0xFF4A5676)
            s.time == SkyTime.SUNSET || s.time == SkyTime.DAWN -> Color(0xFFE9B9A0)
            s.kind == SkyKind.STORM -> Color(0xFF7C8496)
            else -> Color.White
        }
        val filter = tint(tone)
        val isFog = s.kind == SkyKind.FOG
        val perLayer = when {
            isFog -> 1
            cover < 0.3f -> 1
            cover < 0.6f -> 3
            else -> 4
        }
        val layers = if (cover < 0.3f) 1 else q.cloudLayers
        for (L in 0 until layers) {
            // L = 0 fundo (pequeno, lento, apagado) → L = 2 frente (maior, mais rápido, nítido)
            val depth = (L + 1f) / 3f
            val speed = (0.003f + 0.005f * depth) * (1f + s.wind * 2.5f)
            val scale = w * (0.38f + 0.34f * depth)
            val sh = scale * 0.5f
            val alpha = ((0.30f + 0.45f * depth) * (0.45f + cover * 0.55f) * (if (isFog) 0.5f else 1f)).coerceAtMost(0.92f)
            for (k in 0 until perLayer) {
                val o = (L * 5 + k) * 3
                val span = w + scale
                val x = ((clouds[o] + t * speed + k / perLayer.toFloat()) % 1f) * span - scale
                // nuvens ficam no céu, acima do bloco da temperatura
                val y = h * (-0.03f + clouds[o + 1] * (if (cover > 0.75f) 0.22f else 0.18f)) + L * h * 0.035f
                val sc = 0.8f + clouds[o + 2] * 0.4f
                drawImage(sprite, dstOffset = IntOffset(x.toInt(), y.toInt()),
                    dstSize = IntSize((scale * sc).toInt(), (sh * sc).toInt()), alpha = alpha, colorFilter = filter)
            }
        }
        // céu fechado: camada estratiforme alta que se move devagar (sem "buracos" azuis)
        if (stratusAlpha > 0f) {
            for (i in 0 until 2) {
                val bw = w * 2.2f
                val x = -w * 0.6f + sin(t * 0.02f + i * 2f) * w * 0.25f
                drawImage(fog, dstOffset = IntOffset(x.toInt(), (-h * 0.08f + i * h * 0.12f).toInt()),
                    dstSize = IntSize(bw.toInt(), (h * 0.32f).toInt()), alpha = stratusAlpha * (0.8f - i * 0.25f),
                    colorFilter = filter)
            }
        }
    }

    // ---------------------------------------------------------------- névoa

    private fun DrawScope.drawFog(s: SkyState, t: Float, w: Float, h: Float, layers: Int, strength: Float) {
        val tone = if (s.isNight) Color(0xFF8C9AB4) else Color(0xFFE6ECF2)
        val f = tint(tone)
        if (s.kind == SkyKind.FOG) {
            // véu: a neblina "lava" o céu inteiro, mais densa perto do chão
            drawRect(Brush.verticalGradient(0f to tone.copy(alpha = 0.16f * strength), 0.55f to tone.copy(alpha = 0.32f * strength),
                1f to tone.copy(alpha = 0.42f * strength), startY = 0f, endY = h), size = Size(w, h))
        }
        for (i in 0 until layers) {
            val depth = i / (layers - 1f).coerceAtLeast(1f)            // 0 longe/alto → 1 perto/baixo
            val bandW = w * (1.8f + depth * 1.2f)
            val bandH = h * (0.10f + depth * 0.16f)
            val speed = 0.018f + 0.022f * depth
            val drift = sin(t * speed + i * 1.9f) * w * (0.22f + 0.18f * depth) + t * w * 0.004f * (1 + depth)
            val x = ((drift % (w * 0.6f)) - bandW * 0.3f) - w * 0.15f
            val y = h * (0.22f + depth * 0.55f) - bandH / 2
            val breathe = 0.82f + 0.18f * sin(t * 0.09f + i * 2.3f)
            drawImage(fog, dstOffset = IntOffset(x.toInt(), y.toInt()), dstSize = IntSize(bandW.toInt(), bandH.toInt()),
                alpha = ((0.30f + depth * 0.35f) * breathe * strength).coerceAtMost(0.8f), colorFilter = f)
        }
    }

    // ---------------------------------------------------------------- chuva

    private fun DrawScope.drawRain(s: SkyState, t: Float, q: SkyQuality, w: Float, h: Float) {
        val count = (260 * s.intensity.coerceIn(0.15f, 1f) * q.particleFactor).toInt()
        val drizzle = s.kind == SkyKind.DRIZZLE
        val slant = 0.08f + s.wind * 0.35f // deslocamento horizontal por unidade de queda
        val d = dp1
        val color = if (s.isNight) Color(0xFFAFC3E8) else Color(0xFFEFF5FC)
        val boost = if (s.isNight) 1f else 1.35f
        for (i in 0 until count) {
            val o = i * 5
            val plane = rain[o + 4]                     // 0 = longe, 1 = perto
            val speed = (if (drizzle) 0.35f else 0.85f) + plane * (if (drizzle) 0.25f else 0.9f) + rain[o + 2] * 0.25f
            val len = (if (drizzle) 6f else 14f + 22f * s.intensity) * (0.5f + plane) * d
            val fall = ((rain[o + 1] + t * speed) % 1f) * (h + len * 2) - len
            val x0 = rain[o] * (w + h * slant) - h * slant
            val x = x0 + fall * slant
            drawLine(color, Offset(x, fall), Offset(x - len * slant, fall - len),
                strokeWidth = (0.6f + plane * 1.1f) * d,
                alpha = ((0.10f + plane * 0.32f) * (if (drizzle) 0.8f else 1f) * boost).coerceAtMost(0.7f),
                cap = StrokeCap.Round)
        }
    }

    // ---------------------------------------------------------------- neve

    private fun DrawScope.drawSnow(s: SkyState, t: Float, q: SkyQuality, w: Float, h: Float) {
        val count = (180 * s.intensity.coerceIn(0.2f, 1f) * q.particleFactor).toInt()
        val d = dp1
        for (i in 0 until count) {
            val o = i * 5
            val size = (1.2f + snow[o + 3] * 2.8f) * d
            val speed = 0.03f + snow[o + 2] * 0.05f + snow[o + 3] * 0.03f
            val y = ((snow[o + 1] + t * speed) % 1f) * (h + 20 * d) - 10 * d
            val x = snow[o] * w + sin(t * (0.6f + snow[o + 4]) + i) * 14f * d + s.wind * y * 0.15f
            drawCircle(Color.White, size, Offset(x % (w + 10), y), alpha = 0.45f + snow[o + 3] * 0.45f)
        }
    }

    // ---------------------------------------------------------------- relâmpagos

    /**
     * Um relâmpago a cada 6–14 s (determinístico pelo tempo): clarão duplo breve e um raio fino
     * entre as nuvens. Intensidade contida para não ser exagerado.
     */
    private fun DrawScope.drawLightning(t: Float, w: Float, h: Float) {
        val period = 9f
        val k = floor(t / period).toLong()
        val r = Random(k * 7919 + 13)
        if (r.nextFloat() < 0.3f) return
        val start = r.nextFloat() * (period - 1.5f)
        val dt = t - k * period - start
        if (dt < 0f || dt > 0.9f) return
        val env = (exp(-dt * 9f) + 0.6f * exp(-abs(dt - 0.22f) * 14f)).coerceAtMost(1f)
        drawRect(Color(0xFFDCE4FF), size = Size(w, h), alpha = 0.22f * env)
        if (boltKey != k) {
            boltKey = k
            boltPath.reset()
            var x = w * (0.2f + r.nextFloat() * 0.6f)
            var y = h * 0.05f
            boltPath.moveTo(x, y)
            val end = h * (0.32f + r.nextFloat() * 0.18f)
            while (y < end) {
                x += (r.nextFloat() - 0.5f) * w * 0.06f
                y += h * (0.025f + r.nextFloat() * 0.03f)
                boltPath.lineTo(x, y)
            }
        }
        if (dt < 0.35f) {
            drawPath(boltPath, Color.White, alpha = 0.85f * env, style = Stroke(width = 1.6f * dp1))
            drawPath(boltPath, Color(0xFFB9C4FF), alpha = 0.35f * env, style = Stroke(width = 6f * dp1))
        }
    }

    // ---------------------------------------------------------------- sprites

    private fun sprite(w: Int, h: Int, block: DrawScope.() -> Unit): ImageBitmap {
        val bmp = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bmp), Size(w.toFloat(), h.toFloat()), block)
        return bmp
    }

    /**
     * Cúmulo: muitos "puffs" com núcleo quase opaco e borda macia (a soma dá forma definida),
     * base sombreada e topo levemente iluminado, para volume sem aparência de borrão.
     */
    private fun cloudSprite(dark: Boolean): ImageBitmap = sprite(512, 256) {
        val r = Random(if (dark) 7 else 3)
        repeat(26) {
            val u = r.nextFloat()
            val cx = 70f + u * 372f
            val crown = 1f - abs(u - 0.5f) * 2f // mais alto no meio
            val cy = 170f - crown * 70f + (r.nextFloat() - 0.5f) * 30f
            val rad = 26f + crown * 40f + r.nextFloat() * 22f
            drawCircle(Brush.radialGradient(
                0f to Color.White, 0.62f to Color.White.copy(alpha = 0.92f), 1f to Color.Transparent,
                center = Offset(cx, cy), radius = rad), rad, Offset(cx, cy))
        }
        // base achatada e sombreada (volume)
        drawRect(Brush.verticalGradient(0.35f to Color.Transparent, 0.95f to Color.Black.copy(alpha = if (dark) 0.42f else 0.22f)),
            blendMode = BlendMode.SrcAtop)
        // topo iluminado
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.25f), 0.45f to Color.Transparent),
            blendMode = BlendMode.SrcAtop)
    }

    /** Névoa: degradê radial redondo; esticado no desenho vira uma faixa elíptica sem borda dura. */
    private fun fogSprite(): ImageBitmap = sprite(256, 256) {
        drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.85f), 0.45f to Color.White.copy(alpha = 0.5f),
            0.75f to Color.White.copy(alpha = 0.15f), 1f to Color.Transparent), 128f, Offset(128f, 128f))
    }

    private fun glowSprite(): ImageBitmap = sprite(256, 256) {
        drawCircle(Brush.radialGradient(0f to Color.White, 0.25f to Color.White.copy(alpha = 0.55f),
            0.6f to Color.White.copy(alpha = 0.12f), 1f to Color.Transparent), 128f, Offset(128f, 128f))
    }

    /** Raios solares: cunhas longas e muito translúcidas que se dissolvem na distância. */
    private fun raysSprite(): ImageBitmap = sprite(512, 512) {
        val c = Offset(256f, 256f)
        val path = Path()
        for (i in 0 until 14) {
            val a = (i / 14f) * 2 * PI.toFloat() + (if (i % 2 == 0) 0f else 0.11f)
            val spread = if (i % 3 == 0) 0.05f else 0.03f
            path.reset()
            path.moveTo(c.x, c.y)
            path.lineTo(c.x + 256f * kotlin.math.cos(a - spread), c.y + 256f * sin(a - spread))
            path.lineTo(c.x + 256f * kotlin.math.cos(a + spread), c.y + 256f * sin(a + spread))
            path.close()
            drawPath(path, Brush.radialGradient(0f to Color(0xFFFFF3D0).copy(alpha = 0.55f), 1f to Color.Transparent,
                center = c, radius = 256f))
        }
    }

    private fun moonSprite(): ImageBitmap = sprite(128, 128) {
        drawCircle(Brush.radialGradient(0f to Color(0xFFFFFFFF), 0.6f to Color(0xFFE3E9F7), 1f to Color(0xFFB4C0DC),
            center = Offset(52f, 50f), radius = 80f), 62f, Offset(64f, 64f))
        listOf(Triple(80f, 54f, 10f), Triple(50f, 82f, 8f), Triple(74f, 86f, 5f), Triple(44f, 46f, 6f)).forEach { (x, y, r) ->
            drawCircle(Color(0xFF8E9BBA), r, Offset(x, y), alpha = 0.22f)
        }
    }
}
