package app.tempo.weather.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Combinação de modelos (ensemble) para a previsão.
 *
 * Avaliação em Santo Antônio da Platina (PR), 01/10–25/11/2026, previsão de 1 dia contra o ERA5
 * (tools/eval/model_skill.py):
 *   média ECMWF+UKMO+ICON+GFS → erro de temperatura 1,26 °C; acerto de chuva (CSI) 0,42
 *   ECMWF sozinho            → 1,51 °C; 0,35
 *   padrão da Open-Meteo     → 1,60 °C; 0,32
 *
 * Números são a média dos modelos; o código de condição é a mediana (com 4 membros, chuva
 * aparece quando pelo menos 2 modelos a indicam).
 */
object ModelBlend {

    val MODELS = listOf("ecmwf_ifs025", "ukmo_seamless", "icon_seamless", "gfs_seamless")

    /** Reescreve a resposta multi-modelo da Open-Meteo como se fosse de um único modelo. */
    fun blend(body: String): String {
        val root = JSONObject(body)
        val hourly = root.optJSONObject("hourly")?.let { blendSection(it) }
        val daily = root.optJSONObject("daily")?.let { blendSection(it) }
        hourly?.let { root.put("hourly", it) }
        daily?.let { root.put("daily", it) }
        val current = root.optJSONObject("current")
        if (current != null && hourly != null) blendCurrent(current, hourly)
        return root.toString()
    }

    private fun blendSection(sec: JSONObject): JSONObject {
        val out = JSONObject()
        val bases = sec.keys().asSequence().mapNotNull { key ->
            when {
                key == "time" -> null
                MODELS.any { key.endsWith("_$it") } -> MODELS.first { key.endsWith("_$it") }.let { key.removeSuffix("_$it") }
                else -> key
            }
        }.toSet()
        out.put("time", sec.getJSONArray("time"))
        val n = sec.getJSONArray("time").length()
        for (base in bases) {
            val members = MODELS.mapNotNull { sec.optJSONArray("${base}_$it") } +
                listOfNotNull(sec.optJSONArray(base))
            val arr = JSONArray()
            for (i in 0 until n) {
                val vals = members.filter { i < it.length() && !it.isNull(i) }.map { it.get(i) }
                arr.put(
                    when {
                        vals.isEmpty() -> JSONObject.NULL
                        vals.first() is String -> vals.first()               // nascer/pôr do sol
                        base == "weather_code" -> median(vals.map { noHail((it as Number).toInt()) })
                        base == "is_day" -> if (vals.count { (it as Number).toInt() == 1 } * 2 >= vals.size) 1 else 0
                        else -> vals.map { (it as Number).toDouble() }.average()
                    },
                )
            }
            out.put(base, arr)
        }
        return out
    }

    /** "Agora" = média horária dos modelos, interpolada para o horário da observação. */
    private fun blendCurrent(current: JSONObject, hourly: JSONObject) {
        val times = hourly.getJSONArray("time")
        val now = runCatching { LocalDateTime.parse(current.getString("time")) }.getOrNull() ?: return
        var i = -1
        for (k in 0 until times.length()) {
            if (!LocalDateTime.parse(times.getString(k)).isAfter(now)) i = k else break
        }
        if (i < 0) return
        val t0 = LocalDateTime.parse(times.getString(i))
        val f = (ChronoUnit.MINUTES.between(t0, now) / 60.0).coerceIn(0.0, 1.0)
        fun interp(key: String): Double? {
            val a = hourly.optJSONArray(key) ?: return null
            val v0 = a.optDouble(i).takeUnless { a.isNull(i) || it.isNaN() } ?: return null
            val v1 = if (i + 1 < a.length() && !a.isNull(i + 1)) a.optDouble(i + 1) else v0
            return v0 + (v1 - v0) * f
        }
        for (key in listOf("temperature_2m", "apparent_temperature", "relative_humidity_2m", "wind_speed_10m",
            "precipitation_probability", "uv_index")) {
            interp(key)?.let { current.put(key, it) }
        }
        // Condição: a da hora mais próxima.
        hourly.optJSONArray("weather_code")?.let { w ->
            val idx = if (f >= 0.5 && i + 1 < w.length()) i + 1 else i
            if (!w.isNull(idx)) current.put("weather_code", w.getInt(idx))
        }
    }

    /**
     * A Open-Meteo só detecta granizo (96/99) na Europa Central; fora dela o código é um palpite
     * do modelo. Tratamos como trovoada (95) para não anunciar granizo sem base.
     */
    fun noHail(code: Int): Int = if (code == 96 || code == 99) 95 else code

    /** Mediana superior dos códigos WMO (a ordem numérica acompanha a severidade). */
    fun median(codes: List<Int>): Int = codes.sorted()[codes.size / 2]
}
