package app.tempo.weather

import app.tempo.weather.data.OpenMeteoClient
import app.tempo.weather.data.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelMergeTest {
    private val place = Place("Santo Antônio da Platina", "PR, BR", -23.29, -50.08)

    @Test
    fun ecmwfConditionWinsAndUvIsFilledFromDefaultModel() {
        val f = { n: String -> javaClass.classLoader!!.getResource("fixtures/$n")!!.readText() }
        val ecmwf = OpenMeteoClient.parseForecast(f("forecast_platina_ecmwf.json"), place, 0L)
        val best = OpenMeteoClient.parseForecast(f("forecast_platina_best.json"), place, 0L)
        // Momento real gravado: garoa observada; ECMWF = garoa, padrão = nublado.
        assertEquals(53, ecmwf.current.weatherCode)
        assertEquals(3, best.current.weatherCode)
        val m = OpenMeteoClient.merge(ecmwf, best)
        assertEquals(53, m.current.weatherCode)
        assertEquals(ecmwf.current.temperature, m.current.temperature, 0.0)
        assertTrue(ecmwf.daily.all { it.uvIndexMax == null })
        assertTrue(m.daily.all { it.uvIndexMax != null })
    }

    @Test
    fun ensembleAveragesNumbersAndTakesMedianCondition() {
        val body = javaClass.classLoader!!.getResource("fixtures/forecast_platina_ensemble.json")!!.readText()
        val snap = OpenMeteoClient.parseForecast(app.tempo.weather.data.ModelBlend.blend(body), place, 0L)
        assertEquals(24, snap.hourly.size)
        assertEquals(6, snap.daily.size)
        assertTrue(snap.daily.all { it.uvIndexMax != null })
        val raw = org.json.JSONObject(body).getJSONObject("daily")
        val maxes = app.tempo.weather.data.ModelBlend.MODELS.map { raw.getJSONArray("temperature_2m_max_$it").getDouble(0) }
        assertEquals(maxes.average(), snap.daily[0].max, 0.001)
        assertEquals(3, app.tempo.weather.data.ModelBlend.median(listOf(3, 3, 61, 2)))
        assertEquals(61, app.tempo.weather.data.ModelBlend.median(listOf(3, 61, 61, 2)))
    }

    @Test
    fun urlSelectsModel() {
        assertTrue(OpenMeteoClient.buildForecastUrl(1.0, 2.0).contains("&models=ecmwf_ifs025,ukmo_seamless,icon_seamless,gfs_seamless"))
        assertTrue(!OpenMeteoClient.buildForecastUrl(1.0, 2.0, null).contains("models="))
    }
}
