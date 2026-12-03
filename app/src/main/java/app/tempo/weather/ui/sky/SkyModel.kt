package app.tempo.weather.ui.sky

import androidx.compose.ui.graphics.Color
import app.tempo.weather.data.WeatherSnapshot
import app.tempo.weather.widget.SkyClock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Composição visual principal, derivada só do código WMO real (já corrigido pelo radar). */
enum class SkyKind { CLEAR, PARTLY, CLOUDY, FOG, DRIZZLE, RAIN, STORM, SNOW }

/** Momento do dia no fuso da localização. */
enum class SkyTime { DAWN, DAY, SUNSET, NIGHT }

/**
 * Tudo o que a cena precisa saber. [intensity] vai de 0 (nada) a 1 (máximo) e escala a chuva,
 * a neve e a densidade das nuvens; [wind] (0..1) inclina a chuva e acelera as nuvens.
 */
data class SkyState(
    val kind: SkyKind,
    val time: SkyTime,
    val intensity: Float,
    val wind: Float,
    /** 0..1 — posição do sol entre o nascer e o pôr (para luz e arco do sol). */
    val sunProgress: Float?,
) {
    val isNight get() = time == SkyTime.NIGHT
    val hasRain get() = kind == SkyKind.DRIZZLE || kind == SkyKind.RAIN || kind == SkyKind.STORM
    val cloudiness: Float
        get() = when (kind) {
            SkyKind.CLEAR -> 0.08f
            SkyKind.PARTLY -> 0.45f
            SkyKind.CLOUDY -> 0.9f
            SkyKind.FOG -> 0.6f
            SkyKind.DRIZZLE -> 0.85f
            SkyKind.RAIN, SkyKind.SNOW -> 0.95f
            SkyKind.STORM -> 1f
        }

    companion object {
        val Placeholder = SkyState(SkyKind.CLOUDY, SkyTime.NIGHT, 0f, 0.2f, null)

        fun from(snap: WeatherSnapshot, now: Instant = Instant.now()): SkyState {
            val code = snap.current.weatherCode
            val (kind, intensity) = when (code) {
                0 -> SkyKind.CLEAR to 0f
                1 -> SkyKind.CLEAR to 0.15f
                2 -> SkyKind.PARTLY to 0.5f
                3 -> SkyKind.CLOUDY to 0.8f
                45, 48 -> SkyKind.FOG to 0.8f
                51, 56 -> SkyKind.DRIZZLE to 0.25f
                53 -> SkyKind.DRIZZLE to 0.4f
                55, 57 -> SkyKind.DRIZZLE to 0.55f
                61, 80 -> SkyKind.RAIN to 0.4f
                63, 66, 81 -> SkyKind.RAIN to 0.7f
                65, 67, 82 -> SkyKind.RAIN to 1f
                71, 77, 85 -> SkyKind.SNOW to 0.4f
                73 -> SkyKind.SNOW to 0.7f
                75, 86 -> SkyKind.SNOW to 1f
                95 -> SkyKind.STORM to 0.85f
                96, 99 -> SkyKind.STORM to 1f
                else -> SkyKind.CLOUDY to 0.7f
            }
            val sky = SkyClock.of(snap, now)
            val local = LocalDateTime.ofInstant(now, ZoneOffset.ofTotalSeconds(snap.utcOffsetSeconds))
            val today = snap.daily.firstOrNull { it.date == local.toLocalDate().toString() }
            val sunrise = today?.sunrise?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            val sunset = today?.sunset?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
            val progress = if (sunrise != null && sunset != null) {
                val total = ChronoUnit.MINUTES.between(sunrise, sunset).toFloat()
                (ChronoUnit.MINUTES.between(sunrise, local) / total).takeIf { it in 0f..1f }
            } else null
            val time = when {
                !sky.isDay -> SkyTime.NIGHT
                sky.golden && (progress ?: 1f) < 0.5f -> SkyTime.DAWN
                sky.golden -> SkyTime.SUNSET
                else -> SkyTime.DAY
            }
            val wind = (snap.current.windSpeedKmh.toFloat().coerceAtLeast(0f) / 45f).coerceIn(0f, 1f)
            return SkyState(kind, time, intensity, wind, progress)
        }
    }
}

/** Paleta do céu: topo, meio e horizonte. Sempre escura (identidade), com a luz do momento. */
data class SkyPalette(val top: Color, val mid: Color, val bottom: Color, val glow: Color) {
    companion object {
        fun of(s: SkyState): SkyPalette {
            val overcast = s.kind != SkyKind.CLEAR && s.kind != SkyKind.PARTLY
            return when (s.time) {
                SkyTime.NIGHT -> when {
                    s.kind == SkyKind.STORM -> SkyPalette(Color(0xFF07080F), Color(0xFF0E1020), Color(0xFF181A2C), Color(0x339C98FF))
                    overcast -> SkyPalette(Color(0xFF0A0E1A), Color(0xFF121827), Color(0xFF1B2232), Color(0x1A8FA6D6))
                    else -> SkyPalette(Color(0xFF03060F), Color(0xFF0A1330), Color(0xFF16244A), Color(0x268FB2FF))
                }
                SkyTime.SUNSET, SkyTime.DAWN -> when {
                    s.kind == SkyKind.STORM -> SkyPalette(Color(0xFF14141F), Color(0xFF2A2433), Color(0xFF5A3A33), Color(0x55FF8A4C))
                    overcast -> SkyPalette(Color(0xFF1C2131), Color(0xFF3A3546), Color(0xFF6E4A48), Color(0x55FF9A5A))
                    else -> SkyPalette(Color(0xFF13285E), Color(0xFF3B3570), Color(0xFFD9774A), Color(0x99FF9A5A))
                }
                SkyTime.DAY -> when (s.kind) {
                    SkyKind.CLEAR -> SkyPalette(Color(0xFF0E3A82), Color(0xFF2A62B0), Color(0xFF5E92CC), Color(0x88FFE2A8))
                    SkyKind.PARTLY -> SkyPalette(Color(0xFF173E7C), Color(0xFF34609E), Color(0xFF6B8DB8), Color(0x66FFE2A8))
                    SkyKind.FOG -> SkyPalette(Color(0xFF39434F), Color(0xFF59636E), Color(0xFF7A838C), Color(0x22FFFFFF))
                    SkyKind.STORM -> SkyPalette(Color(0xFF151A26), Color(0xFF232B3A), Color(0xFF343C4A), Color(0x1A9C98FF))
                    SkyKind.RAIN, SkyKind.DRIZZLE -> SkyPalette(Color(0xFF1E2836), Color(0xFF34404F), Color(0xFF4C5866), Color(0x14FFFFFF))
                    SkyKind.SNOW -> SkyPalette(Color(0xFF3A4658), Color(0xFF5B6878), Color(0xFF8592A0), Color(0x22FFFFFF))
                    SkyKind.CLOUDY -> SkyPalette(Color(0xFF26324A), Color(0xFF3E4C63), Color(0xFF5D6B80), Color(0x22FFFFFF))
                }
            }
        }
    }
}
