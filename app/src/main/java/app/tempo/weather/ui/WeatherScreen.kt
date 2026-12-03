package app.tempo.weather.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tempo.weather.R
import app.tempo.weather.data.AirQuality
import app.tempo.weather.data.AlertLevel
import app.tempo.weather.data.DailyForecast
import app.tempo.weather.data.HourlyForecast
import app.tempo.weather.data.WeatherAlert
import app.tempo.weather.data.WeatherCodes
import app.tempo.weather.data.WeatherSnapshot
import app.tempo.weather.data.isActiveNow
import app.tempo.weather.data.isActiveOrUpcoming
import app.tempo.weather.ui.sky.Glass
import app.tempo.weather.ui.sky.SkyScene
import app.tempo.weather.ui.sky.SkyState
import app.tempo.weather.widget.SkyClock
import app.tempo.weather.widget.WidgetRenderer
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

// ---- tipografia e cores da identidade -------------------------------------------------------
private val Ink1 = Color(0xFFFFFFFF)
private val Ink2 = Color(0xE6E9F0FA)
private val Ink3 = Color(0xA6C8D3E6)
private val Ink4 = Color(0x73B4C1D8)
private val Hair = Color(0x1FFFFFFF)
private val PanelShape = RoundedCornerShape(28.dp)

private val Label = TextStyle(color = Ink3, fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Medium)

/** Dados da tela; tudo vem do cache real do app (o mesmo do widget). */
data class WeatherUi(
    val snapshot: WeatherSnapshot?,
    val refreshing: Boolean,
    val offline: Boolean,
    val error: String?,
    val now: Instant,
)

/**
 * Tela principal. A atmosfera animada (SkyScene) é o fundo de toda a experiência; o conteúdo
 * flutua sobre ela em superfícies de vidro fosco que desfocam o próprio céu.
 */
@Composable
fun WeatherScreen(
    ui: WeatherUi,
    section: DetailSection,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onUseLocation: () -> Unit,
) {
    val snap = ui.snapshot
    val sky = remember(snap, ui.now.epochSecond / 60) { snap?.let { SkyState.from(it, ui.now) } ?: SkyState.Placeholder }

    SkyScene(sky) {
        if (snap == null) {
            EmptyState(ui, onRefresh, onSettings, onUseLocation)
            return@SkyScene
        }
        val alerts = snap.alerts.filter { it.isActiveOrUpcoming() }
        // Alerta em vigor de perigo (laranja) ou grande perigo (vermelho) sobe para logo após o destaque.
        val urgent = alerts.filter { it.isActiveNow() && it.level >= AlertLevel.DANGER }
        val others = alerts - urgent.toSet()
        val target = when (section) {
            DetailSection.TOP -> 0
            DetailSection.ALERTS -> if (urgent.isNotEmpty()) 1 else 4
            DetailSection.HOURLY -> 2
            DetailSection.DAILY -> 3
            DetailSection.DETAILS -> 5
        }
        // Já nasce na seção pedida (aberta pelo widget); mudanças posteriores rolam com animação.
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = target)
        val heroHeight = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
        LaunchedEffect(section) {
            if (listState.firstVisibleItemIndex != target) listState.animateScrollToItem(target)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "hero") { Hero(snap, ui, heroHeight, onRefresh, onSettings) }
            item(key = "urgent") { if (urgent.isNotEmpty()) Alerts(urgent, prominent = true) else Spacer(Modifier) }
            item(key = "hourly") { if (snap.hourly.isNotEmpty()) Hourly(snap) else Spacer(Modifier) }
            item(key = "daily") { Daily(snap) }
            item(key = "alerts") { if (others.isNotEmpty()) Alerts(others, prominent = false) else Spacer(Modifier) }
            item(key = "modules") { Modules(snap, ui.now) }
            item(key = "footer") {
                Text(
                    "Previsão: média ECMWF · UKMO · ICON · GFS via Open-Meteo (CC BY 4.0) · Radar: RainViewer · " +
                        "Avisos: INMET · Qualidade do ar: Open-Meteo",
                    color = Ink4, fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier.navigationBarsPadding().padding(horizontal = 24.dp),
                )
            }
        }
    }
}

// ================================================================ destaque

@Composable
private fun Hero(snap: WeatherSnapshot, ui: WeatherUi, height: Dp, onRefresh: () -> Unit, onSettings: () -> Unit) {
    val cur = snap.current
    val sky = SkyClock.of(snap, ui.now)
    Column(Modifier.fillMaxWidth().heightIn(min = height).statusBarsPadding().padding(horizontal = 24.dp)) {
        // 1 · localização e atualização
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.gl_pin), null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(snap.place.name, color = Ink1, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val status = when {
                    ui.refreshing -> "Atualizando…"
                    ui.offline -> "Sem conexão · dados de ${hhmm(snap.fetchedAt)}"
                    else -> "Atualizado às ${hhmm(snap.fetchedAt)}"
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(
                        when { ui.refreshing -> Color(0xFF8FC4FF); ui.offline -> Color(0xFFFFC15E); else -> Color(0xFF7CE0B0) },
                    ))
                    Spacer(Modifier.width(6.dp))
                    Text(listOf(snap.place.region, status).filter { it.isNotBlank() }.joinToString("  ·  "),
                        color = Ink3, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            RoundIcon(R.drawable.gl_refresh, "Atualizar", onRefresh, spinning = ui.refreshing)
            Spacer(Modifier.width(10.dp))
            RoundIcon(R.drawable.gl_settings, "Configurações", onSettings)
        }
        Spacer(Modifier.weight(1f, fill = true).heightIn(min = 40.dp))
        // 2 · temperatura (protagonista), com transição suave quando muda
        AnimatedContent(
            targetState = WidgetRenderer.tempText(cur.temperature),
            transitionSpec = { fadeIn(androidx.compose.animation.core.tween(600)) togetherWith fadeOut(androidx.compose.animation.core.tween(400)) },
            label = "temp",
        ) { t ->
            Row(verticalAlignment = Alignment.Top) {
                Text(t, color = Ink1, fontSize = 124.sp, fontWeight = FontWeight.ExtraLight, letterSpacing = (-6).sp,
                    lineHeight = 124.sp)
                Text("°", color = Ink2, fontSize = 56.sp, fontWeight = FontWeight.Light,
                    modifier = Modifier.padding(top = 12.dp).offset(x = (-2).dp))
            }
        }
        // 3 · condição
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            Image(painterResource(WeatherCodes.icon(cur.weatherCode, sky.isDay)), null, Modifier.size(30.dp))
            Spacer(Modifier.width(8.dp))
            Text(WeatherCodes.label(cur.weatherCode, sky.isDay), color = Ink1, fontSize = 21.sp, fontWeight = FontWeight.Normal)
        }
        // 4 · máx/mín  5 · sensação
        snap.today?.let { d ->
            Text(
                "Máx ${WidgetRenderer.deg(d.max)}   Mín ${WidgetRenderer.deg(d.min)}   ·   Sensação ${WidgetRenderer.deg(cur.apparentTemperature)}",
                color = Ink2, fontSize = 14.5.sp, modifier = Modifier.padding(top = 8.dp, bottom = 18.dp),
            )
        }
    }
}

// ================================================================ alertas

@Composable
private fun Alerts(alerts: List<WeatherAlert>, prominent: Boolean) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        alerts.forEach { a ->
            var open by remember { mutableStateOf(false) }
            val color = Color(a.level.color)
            // Destaque proporcional à gravidade: tinta da cor do aviso mais forte quanto mais grave.
            val strength = when (a.level) { AlertLevel.GREAT_DANGER -> 0.34f; AlertLevel.DANGER -> 0.24f; AlertLevel.POTENTIAL -> 0.12f }
            Glass(Modifier.fillMaxWidth().clickable { open = !open }.animateContentSize(), PanelShape,
                tint = color.copy(alpha = if (prominent) strength else strength * 0.6f)) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.gl_alert), null, Modifier.size(18.dp),
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(color))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.title, color = Ink1, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                            Text("${a.level.label} · ${period(a)}${if (a.isActiveNow()) " · em vigor" else ""}",
                                color = Ink2, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                        Text(if (open) "–" else "+", color = Ink2, fontSize = 20.sp)
                    }
                    if (open) {
                        a.risks.forEach { Text(it, color = Ink2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp)) }
                        if (a.instructions.isNotEmpty()) {
                            Text("RECOMENDAÇÕES", style = Label, modifier = Modifier.padding(top = 14.dp))
                            a.instructions.forEach {
                                Text("•  $it", color = Ink2, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                        Text("Fonte: INMET", color = Ink4, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
            }
        }
    }
}

// ================================================================ próximas horas

@Composable
private fun Hourly(snap: WeatherSnapshot) {
    val hours = snap.hourly
    val events = snap.daily.flatMap {
        listOfNotNull(it.sunrise?.let { s -> s to true }, it.sunset?.let { s -> s to false })
    }
    val colW = 60.dp
    Glass(Modifier.fillMaxWidth().padding(horizontal = 16.dp), PanelShape) {
        Column(Modifier.padding(vertical = 18.dp)) {
            Text("PRÓXIMAS 24 HORAS", style = Label, modifier = Modifier.padding(horizontal = 20.dp))
            Box(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
                Column {
                    TempCurve(hours, colW)
                    Row {
                        hours.forEachIndexed { i, h ->
                            val ev = events.firstOrNull { (t, _) -> t.take(13) == h.time.take(13) }
                            HourColumn(i, h, colW, ev)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourColumn(i: Int, h: HourlyForecast, w: Dp, event: Pair<String, Boolean>?) {
    Column(Modifier.width(w), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(WeatherCodes.icon(h.weatherCode, h.isDay)), null, Modifier.size(28.dp))
        // probabilidade de chuva como barra discreta
        val pp = h.precipitationProbability ?: 0
        Box(Modifier.padding(top = 6.dp).size(width = 4.dp, height = 18.dp), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color(0x14FFFFFF)))
            Box(Modifier.fillMaxWidth().fillMaxHeight(pp / 100f).clip(RoundedCornerShape(2.dp)).background(Color(0xFF7FB8FF)))
        }
        Text(if (pp >= 20) "$pp%" else " ", color = Color(0xFF9CCBFF), fontSize = 10.5.sp, modifier = Modifier.padding(top = 2.dp))
        Text(if (i == 0) "Agora" else h.time.substring(11, 13) + "h", color = if (i == 0) Ink1 else Ink3,
            fontSize = 12.sp, fontWeight = if (i == 0) FontWeight.Medium else FontWeight.Normal, modifier = Modifier.padding(top = 4.dp))
        Text(event?.let { (t, up) -> (if (up) "↑ " else "↓ ") + t.substring(11, 16) } ?: " ",
            color = Color(0xFFFFC870), fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Curva das temperaturas com área sombreada e valores sobre cada ponto. */
@Composable
private fun TempCurve(hours: List<HourlyForecast>, colW: Dp) {
    val temps = hours.map { it.temperature }
    val min = temps.min()
    val span = (temps.max() - min).coerceAtLeast(1.0)
    Box(Modifier.width(colW * hours.size).height(78.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = colW.toPx()
            val top = 26.dp.toPx()
            val bottom = size.height - 8.dp.toPx()
            val pts = temps.mapIndexed { i, t -> Offset(w * i + w / 2, (bottom - (t - min) / span * (bottom - top)).toFloat()) }
            val line = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) {
                    val a = pts[i - 1]; val b = pts[i]; val cx = (a.x + b.x) / 2
                    cubicTo(cx, a.y, cx, b.y, b.x, b.y)
                }
            }
            val area = Path().apply { addPath(line); lineTo(pts.last().x, size.height); lineTo(pts[0].x, size.height); close() }
            drawPath(area, Brush.verticalGradient(listOf(Color(0x33FFD08A), Color(0x00FFD08A)), startY = top, endY = size.height))
            drawPath(line, Brush.horizontalGradient(listOf(Color(0xFFFFE0A8), Color(0xFFFFB27A), Color(0xFF9CCBFF))),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(Color.White, 4.dp.toPx(), pts[0])
        }
        Row {
            temps.forEachIndexed { i, t ->
                Box(Modifier.width(colW).fillMaxHeight()) {
                    val frac = ((t - min) / span).toFloat()
                    Text(WidgetRenderer.deg(t), color = if (i == 0) Ink1 else Ink2, fontSize = 13.sp,
                        fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = ((1f - frac) * 30f).dp))
                }
            }
        }
    }
}

// ================================================================ próximos dias

@Composable
private fun Daily(snap: WeatherSnapshot) {
    val days = snap.daily.take(6)
    val lo = days.minOf { it.min }
    val hi = days.maxOf { it.max }
    Glass(Modifier.fillMaxWidth().padding(horizontal = 16.dp), PanelShape) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)) {
            Text("PRÓXIMOS DIAS", style = Label)
            Spacer(Modifier.height(6.dp))
            days.forEachIndexed { i, d ->
                val name = when (i) { 0 -> "Hoje"; 1 -> "Amanhã"; else -> fullDay(d.date) }
                DayRow(name, d, lo, hi, if (i == 0) snap.current.temperature else null)
                if (i < days.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Hair))
            }
        }
    }
}

@Composable
private fun DayRow(name: String, d: DailyForecast, lo: Double, hi: Double, now: Double?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Ink1, fontSize = 15.sp, fontWeight = if (now != null) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.width(76.dp))
        Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) {
            Image(painterResource(WeatherCodes.icon(d.weatherCode, true)), null, Modifier.size(28.dp))
        }
        Text(d.precipitationProbability?.takeIf { it >= 20 }?.let { "$it%" } ?: "", color = Color(0xFF9CCBFF),
            fontSize = 12.sp, modifier = Modifier.width(40.dp))
        Text(WidgetRenderer.deg(d.min), color = Ink3, fontSize = 15.sp, modifier = Modifier.width(36.dp))
        RangeBar(d.min, d.max, lo, hi, now, Modifier.weight(1f).height(6.dp))
        Text(WidgetRenderer.deg(d.max), color = Ink1, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.width(40.dp).padding(start = 8.dp))
    }
}

/** Cor da temperatura absoluta: frio azul → ameno → quente laranja (mesma escala em todos os dias). */
private fun tempColor(t: Double): Color = when {
    t < 10 -> Color(0xFF7FB8FF)
    t < 18 -> Color(0xFF9FD7E8)
    t < 24 -> Color(0xFFB8E2A8)
    t < 29 -> Color(0xFFFFD08A)
    t < 33 -> Color(0xFFFFA866)
    else -> Color(0xFFFF7A5C)
}

@Composable
private fun RangeBar(min: Double, max: Double, lo: Double, hi: Double, now: Double?, modifier: Modifier) {
    Canvas(modifier) {
        val span = (hi - lo).coerceAtLeast(1.0)
        val r = size.height / 2
        drawRoundRect(Color(0x1AFFFFFF), cornerRadius = CornerRadius(r))
        val x0 = ((min - lo) / span * size.width).toFloat()
        val x1 = ((max - lo) / span * size.width).toFloat().coerceAtLeast(x0 + size.height)
        drawRoundRect(Brush.horizontalGradient(listOf(tempColor(min), tempColor(max)), startX = x0, endX = x1),
            topLeft = Offset(x0, 0f), size = Size(x1 - x0, size.height), cornerRadius = CornerRadius(r))
        now?.let {
            val x = ((it - lo) / span * size.width).toFloat().coerceIn(x0, x1)
            drawCircle(Color(0xFF0A1222), r * 1.9f, Offset(x, r))
            drawCircle(Color.White, r * 1.2f, Offset(x, r))
        }
    }
}

// ================================================================ módulos

/** Um único painel com grade 2×3 separada por linhas finas (em vez de seis cartões soltos). */
@Composable
private fun Modules(snap: WeatherSnapshot, now: Instant) {
    val cur = snap.current
    val sky = SkyClock.of(snap, now)
    val uv = cur.uvIndex ?: if (sky.isDay) snap.today?.uvIndexMax else 0.0
    Glass(Modifier.fillMaxWidth().padding(horizontal = 16.dp), PanelShape) {
        Column {
            ModuleRow(
                { UvModule(uv, snap.today?.uvIndexMax) },
                { HumidityModule(cur.humidity, cur.temperature) },
            )
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(Hair))
            ModuleRow(
                { WindModule(cur.windSpeedKmh, cur.windDirection) },
                { AirModule(snap.airQuality) },
            )
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(Hair))
            ModuleRow(
                { SunModule(snap, now) },
                { RainModule(cur.precipitationProbability, snap.today?.precipitationProbability, cur.apparentTemperature, cur.temperature) },
            )
        }
    }
}

@Composable
private fun ModuleRow(left: @Composable () -> Unit, right: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(172.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight().padding(18.dp)) { left() }
        Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 18.dp).background(Hair))
        Box(Modifier.weight(1f).fillMaxHeight().padding(18.dp)) { right() }
    }
}

@Composable
private fun ModuleHead(title: String, value: String, sub: String?) {
    Text(title, style = Label)
    Text(value, color = Ink1, fontSize = 26.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    sub?.let { Text(it, color = Ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Escala horizontal com degradê e marcador (UV, IQA, umidade). */
@Composable
private fun Scale(fraction: Float, colors: List<Color>, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(14.dp)) {
        val h = 5.dp.toPx()
        val y = (size.height - h) / 2
        drawRoundRect(Brush.horizontalGradient(colors), topLeft = Offset(0f, y), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2))
        val x = (fraction.coerceIn(0f, 1f) * size.width).coerceIn(h, size.width - h)
        drawCircle(Color(0xFF0A1222), 7.dp.toPx(), Offset(x, size.height / 2))
        drawCircle(Color.White, 5.dp.toPx(), Offset(x, size.height / 2))
    }
}

private val UvColors = listOf(Color(0xFF7CE0A0), Color(0xFFF5D76E), Color(0xFFFF9442), Color(0xFFFF5A52), Color(0xFFC28CFF))

@Composable
private fun UvModule(uv: Double?, maxToday: Double?) {
    Column {
        ModuleHead("ÍNDICE UV", uv?.roundToInt()?.toString() ?: "--", uv?.let { WeatherCodes.uvLabel(it) })
        Spacer(Modifier.weight(1f))
        Scale(((uv ?: 0.0) / 11.0).toFloat(), UvColors)
        maxToday?.let { Text("Pico hoje: ${it.roundToInt()}", color = Ink3, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

@Composable
private fun HumidityModule(rh: Int, temp: Double) {
    // Ponto de orvalho calculado pela fórmula de Magnus a partir de temperatura e umidade reais.
    val dew = if (rh > 0) {
        val a = 17.62; val b = 243.12
        val g = ln(rh / 100.0) + a * temp / (b + temp)
        b * g / (a - g)
    } else null
    Column {
        ModuleHead("UMIDADE", if (rh >= 0) "$rh%" else "--", dew?.let { "Orvalho ${WidgetRenderer.deg(it)}" })
        Spacer(Modifier.weight(1f))
        Scale(rh.coerceAtLeast(0) / 100f, listOf(Color(0xFFFFD08A), Color(0xFF8FC4FF), Color(0xFF3D7BFF)))
        Text(
            when { rh < 30 -> "Ar seco"; rh < 60 -> "Confortável"; rh < 80 -> "Úmido"; else -> "Muito úmido" },
            color = Ink3, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun WindModule(speed: Double, dir: Int?) {
    Row {
        Column(Modifier.weight(1f)) {
            ModuleHead("VENTO", "${speed.roundToInt()}", "km/h")
            Spacer(Modifier.weight(1f))
            Text(dir?.let { "Do ${directionName(it)}" } ?: "", color = Ink3, fontSize = 12.sp)
            Text(beaufort(speed), color = Ink3, fontSize = 12.sp)
        }
        Compass(dir, Modifier.size(76.dp).align(Alignment.CenterVertically))
    }
}

@Composable
private fun Compass(dir: Int?, modifier: Modifier) {
    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2 - 2.dp.toPx()
        drawCircle(Color(0x14FFFFFF), r, c)
        for (i in 0 until 36) {
            val a = (i * 10f - 90f) * PI.toFloat() / 180f
            val inner = if (i % 9 == 0) r - 8.dp.toPx() else r - 4.dp.toPx()
            drawLine(Color(if (i % 9 == 0) 0x99FFFFFF else 0x40FFFFFF), Offset(c.x + inner * cos(a), c.y + inner * sin(a)),
                Offset(c.x + r * cos(a), c.y + r * sin(a)), strokeWidth = 1.dp.toPx())
        }
        if (dir != null) {
            // a seta aponta para onde o vento vai (origem + 180°)
            val a = ((dir + 180f) - 90f) * PI.toFloat() / 180f
            val tip = Offset(c.x + (r - 10.dp.toPx()) * cos(a), c.y + (r - 10.dp.toPx()) * sin(a))
            val tail = Offset(c.x - (r - 14.dp.toPx()) * cos(a), c.y - (r - 14.dp.toPx()) * sin(a))
            drawLine(Color(0x80FFFFFF), tail, c, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color.White, c, tip, strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
            val side = 6.dp.toPx()
            val back = Offset(tip.x - side * 1.6f * cos(a), tip.y - side * 1.6f * sin(a))
            val p = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(back.x + side * sin(a), back.y - side * cos(a))
                lineTo(back.x - side * sin(a), back.y + side * cos(a))
                close()
            }
            drawPath(p, Color.White)
        }
    }
}

@Composable
private fun AirModule(aq: AirQuality?) {
    Column {
        ModuleHead("QUALIDADE DO AR", aq?.usAqi?.toString() ?: "--", aq?.category ?: "Indisponível")
        Spacer(Modifier.weight(1f))
        if (aq != null) {
            Scale(aq.usAqi / 300f, listOf(Color(0xFF7CE0A0), Color(0xFFF5D76E), Color(0xFFFF9442), Color(0xFFFF5A52), Color(0xFFC28CFF)))
            Text(listOfNotNull(aq.pm25?.let { "PM2,5 ${it.roundToInt()}" }, aq.pm10?.let { "PM10 ${it.roundToInt()}" })
                .joinToString(" · ") + " µg/m³", color = Ink3, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Arco do sol: posição real entre o nascer e o pôr de hoje. */
@Composable
private fun SunModule(snap: WeatherSnapshot, now: Instant) {
    val today = snap.today
    val sunrise = today?.sunrise?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
    val sunset = today?.sunset?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
    val progress = SkyState.from(snap, now).sunProgress
    Column {
        Text("SOL", style = Label)
        Canvas(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
            val w = size.width
            val h = size.height
            val base = h - 4.dp.toPx()
            val arcH = h - 12.dp.toPx()
            val path = Path().apply {
                moveTo(0f, base)
                cubicTo(w * 0.2f, base - arcH * 1.33f, w * 0.8f, base - arcH * 1.33f, w, base)
            }
            drawPath(path, Color(0x40FFFFFF), style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))))
            drawLine(Color(0x26FFFFFF), Offset(0f, base), Offset(w, base), strokeWidth = 1.dp.toPx())
            progress?.let { p ->
                // ponto na curva de Bézier para t = p
                val t = p
                val x = 3 * (1 - t) * (1 - t) * t * w * 0.2f + 3 * (1 - t) * t * t * w * 0.8f + t * t * t * w
                val y = (1 - t) * (1 - t) * (1 - t) * base + 3 * (1 - t) * (1 - t) * t * (base - arcH * 1.33f) +
                    3 * (1 - t) * t * t * (base - arcH * 1.33f) + t * t * t * base
                drawCircle(Color(0x55FFD08A), 12.dp.toPx(), Offset(x, y))
                drawCircle(Color(0xFFFFE3A8), 6.dp.toPx(), Offset(x, y))
            }
        }
        Row {
            Text(sunrise?.let { "↑ " + it.toLocalTime().toString().take(5) } ?: "", color = Ink2, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(sunset?.let { "↓ " + it.toLocalTime().toString().take(5) } ?: "", color = Ink2, fontSize = 13.sp)
        }
    }
}

@Composable
private fun RainModule(nowPct: Int?, todayPct: Int?, feels: Double, temp: Double) {
    Column {
        ModuleHead("CHUVA", nowPct?.let { "$it%" } ?: "--", "Probabilidade agora")
        Spacer(Modifier.weight(1f))
        todayPct?.let { Text("Máxima hoje: $it%", color = Ink2, fontSize = 13.sp) }
        val diff = feels - temp
        Text(
            when {
                diff >= 2 -> "Sensação ${WidgetRenderer.deg(feels)}: mais quente pela umidade"
                diff <= -2 -> "Sensação ${WidgetRenderer.deg(feels)}: mais frio pelo vento"
                else -> "Sensação ${WidgetRenderer.deg(feels)}: próxima da real"
            },
            color = Ink3, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

// ================================================================ estado vazio

@Composable
private fun EmptyState(ui: WeatherUi, onRefresh: () -> Unit, onSettings: () -> Unit, onUseLocation: () -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Tempo", color = Ink1, fontSize = 40.sp, fontWeight = FontWeight.ExtraLight)
        Text(
            when {
                ui.refreshing -> "Carregando previsão…"
                ui.error != null -> ui.error
                else -> "Para começar, use sua localização ou escolha uma cidade."
            },
            color = Ink2, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp),
        )
        if (ui.refreshing) {
            CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = Color.White)
        } else {
            Glass(Modifier.fillMaxWidth().clickable(onClick = onUseLocation), RoundedCornerShape(20.dp)) {
                Text("Usar minha localização", color = Ink1, fontSize = 15.sp, modifier = Modifier.padding(18.dp).align(Alignment.Center))
            }
            Spacer(Modifier.height(10.dp))
            Glass(Modifier.fillMaxWidth().clickable(onClick = onSettings), RoundedCornerShape(20.dp)) {
                Text("Escolher cidade", color = Ink1, fontSize = 15.sp, modifier = Modifier.padding(18.dp).align(Alignment.Center))
            }
            Text("Tentar novamente", color = Ink3, fontSize = 13.sp, modifier = Modifier.padding(top = 18.dp).clickable(onClick = onRefresh))
        }
    }
}

// ================================================================ utilitários

@Composable
private fun RoundIcon(@DrawableRes icon: Int, cd: String, onClick: () -> Unit, spinning: Boolean = false) {
    Glass(Modifier.size(42.dp).clickable(onClick = onClick), CircleShape) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (spinning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
            else Image(painterResource(icon), cd, Modifier.size(18.dp))
        }
    }
}

private val DAYS = arrayOf("Segunda", "Terça", "Quarta", "Quinta", "Sexta", "Sábado", "Domingo")
private fun fullDay(iso: String) = runCatching { DAYS[java.time.LocalDate.parse(iso).dayOfWeek.value - 1] }.getOrDefault("--")

private fun directionName(deg: Int): String = when (WidgetRenderer.compass(deg)) {
    "N" -> "norte"; "NE" -> "nordeste"; "L" -> "leste"; "SE" -> "sudeste"
    "S" -> "sul"; "SO" -> "sudoeste"; "O" -> "oeste"; else -> "noroeste"
}

/** Descrição pela escala de Beaufort (velocidade média real). */
private fun beaufort(kmh: Double): String = when {
    kmh < 2 -> "Calmo"; kmh < 12 -> "Brisa leve"; kmh < 20 -> "Brisa fraca"; kmh < 29 -> "Brisa moderada"
    kmh < 39 -> "Brisa forte"; kmh < 50 -> "Vento forte"; kmh < 62 -> "Ventania"; else -> "Vendaval"
}

private fun hhmm(epoch: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(Instant.ofEpochMilli(epoch))

private fun period(a: WeatherAlert): String {
    val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    val out = DateTimeFormatter.ofPattern("dd/MM HH:mm")
    val s = runCatching { LocalDateTime.parse(a.start, f).format(out) }.getOrDefault(a.start)
    val e = runCatching { LocalDateTime.parse(a.end, f).format(out) }.getOrDefault(a.end)
    return "$s até $e"
}

