package app.tempo.weather

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.tempo.weather.data.InmetClient
import app.tempo.weather.data.ModelBlend
import app.tempo.weather.data.OpenMeteoClient
import app.tempo.weather.data.Place
import app.tempo.weather.data.WeatherSnapshot
import app.tempo.weather.ui.DetailSection
import app.tempo.weather.ui.WeatherScreen
import app.tempo.weather.ui.WeatherUi
import app.tempo.weather.ui.sky.SkyKind
import app.tempo.weather.ui.sky.SkyState
import app.tempo.weather.ui.sky.SkyTime
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime

/**
 * Renderiza a tela principal real com dados gravados (Santo Antônio da Platina, 01/12/2026) e
 * salva capturas em build/widget-renders/screen_*.png. As variações de condição existem só no
 * teste, para cobrir todas as cenas atmosféricas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class AtmosphereRenderTest {

    private val place = Place("Santo Antônio da Platina", "PR, BR", -23.2928, -50.0794)
    private val base: WeatherSnapshot by lazy {
        val f = { n: String -> javaClass.classLoader!!.getResource("fixtures/$n")!!.readText() }
        OpenMeteoClient.parseForecast(ModelBlend.blend(f("forecast_platina_ensemble.json")), place, at("10:00").toEpochMilli())
            .copy(airQuality = OpenMeteoClient.parseAirQuality(f("air_platina.json")))
    }

    private fun at(hhmm: String, day: String = "2026-12-01"): Instant =
        java.time.OffsetDateTime.parse("${day}T$hhmm:00-03:00").toInstant()

    private fun scene(code: Int, isDay: Boolean) = base.copy(current = base.current.copy(weatherCode = code, isDay = isDay))

    private fun render(name: String, snap: WeatherSnapshot, now: Instant, advance: Long = 1200,
                       section: DetailSection = DetailSection.TOP) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            WeatherScreen(WeatherUi(snap, false, false, null, now), section, {}, {}, {})
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(advance))
        val root = activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File("build/widget-renders").mkdirs()
        File("build/widget-renders/screen_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
        controller.pause().stop().destroy()
    }

    @Test
    fun skyStateFollowsRealData() {
        assertEquals(SkyKind.RAIN, SkyState.from(scene(63, true), at("14:00")).kind)
        assertEquals(SkyTime.NIGHT, SkyState.from(scene(0, false), at("23:00")).time)
        assertEquals(SkyKind.FOG, SkyState.from(scene(45, true), at("07:00")).kind)
        assertEquals(SkyKind.STORM, SkyState.from(scene(95, false), at("22:00")).kind)
        assertEquals(SkyKind.DRIZZLE, SkyState.from(scene(53, true), at("09:00")).kind)
        // intensidade proporcional: forte > moderada > fraca
        val i = listOf(61, 63, 65).map { SkyState.from(scene(it, true), at("14:00")).intensity }
        assertEquals(i.sorted(), i)
    }

    @Test fun clearDay() = render("clear_day", scene(0, true), at("13:00"))
    @Test fun partlySunset() = render("partly_sunset", scene(2, true), at("18:30"))
    @Test fun cloudyDay() = render("cloudy_day", scene(3, true), at("11:00"))
    @Test fun fogMorning() = render("fog_morning", scene(45, true), at("07:30"))
    @Test fun rainDay() = render("rain_day", scene(63, true), at("15:00"))
    @Test fun heavyRainNight() = render("heavy_rain_night", scene(65, false), at("21:30"))
    @Test fun stormNight() = render("storm_night", scene(95, false), at("22:00"), advance = 0)
    @Test fun clearNight() = render("clear_night", scene(0, false), at("23:30"))
    @Test fun snow() = render("snow", scene(73, true), at("12:00"))

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    fun fullPageWithAlert() {
        val f = { n: String -> javaClass.classLoader!!.getResource("fixtures/$n")!!.readText() }
        val alerts = InmetClient.parse(f("inmet_avisos.json"), place.latitude, place.longitude, LocalDateTime.parse("2026-11-24T03:00"))
            .map {
                // Os alertas são filtrados pelo relógio real: datas relativas a hoje.
                val today = java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo"))
                it.copy(start = "$today 00:00", end = "$today 23:59")
            }
        val snap = scene(61, true).copy(alerts = alerts)
        render("page_top", snap, at("16:00"))
        render("page_alerts", snap, at("16:00"), section = DetailSection.ALERTS)
        render("page_daily", snap, at("16:00"), section = DetailSection.DAILY)
        render("page_modules", snap, at("16:00"), section = DetailSection.DETAILS)
    }
}
