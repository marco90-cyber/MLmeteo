package com.marco.mlmeteo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * "Meteolandia": località inventata per provare l'app. Compare solo scrivendo il nome nella ricerca;
 * previsione, allerte, aria, pollini, mare e radar sono generati sul telefono, senza rete.
 */
object FakeWeather {
    const val ID = "meteolandia"

    val place = Place(ID, "Meteolandia", "Località di prova · dati finti", 42.0123, 12.9876, cc = "zz")

    fun isFake(p: Place?) = p?.id == ID

    class Scenario(
        val id: String, val label: String, val code: Int, val temp: Double, val mm: Double = 0.0, val prob: Double = 0.0,
        val wind: Double = 8.0, val gust: Double = 15.0, val uv: Double = 3.0, val vis: Double = 25000.0,
        val humidity: Double = 55.0, val pressure: Double = 1018.0,
    )

    val scenarios = listOf(
        Scenario("clear", "Sereno", 0, 22.0, uv = 6.0),
        Scenario("partly", "Poco nuvoloso", 2, 20.0, prob = 5.0, uv = 5.0),
        Scenario("cloudy", "Nuvoloso", 3, 16.0, prob = 15.0, uv = 2.0, humidity = 70.0),
        Scenario("fog", "Nebbia", 45, 8.0, vis = 200.0, wind = 3.0, gust = 6.0, humidity = 98.0, uv = 1.0),
        Scenario("drizzle", "Pioggerella", 53, 13.0, mm = 0.4, prob = 60.0, vis = 8000.0, humidity = 90.0, pressure = 1009.0),
        Scenario("rain", "Pioggia", 63, 12.0, mm = 4.0, prob = 85.0, wind = 18.0, gust = 32.0, vis = 6000.0, humidity = 92.0, pressure = 1002.0),
        Scenario("heavy", "Pioggia forte", 65, 12.0, mm = 24.0, prob = 100.0, wind = 28.0, gust = 52.0, vis = 2000.0, humidity = 96.0, pressure = 994.0),
        Scenario("storm", "Temporale", 95, 19.0, mm = 14.0, prob = 95.0, wind = 35.0, gust = 72.0, vis = 4000.0, humidity = 88.0, pressure = 992.0),
        Scenario("hail", "Grandine", 99, 17.0, mm = 42.0, prob = 100.0, wind = 45.0, gust = 88.0, vis = 1500.0, humidity = 90.0, pressure = 988.0),
        Scenario("snow", "Neve", 73, -1.0, mm = 1.5, prob = 85.0, vis = 2500.0, humidity = 90.0, pressure = 1004.0),
        Scenario("heavysnow", "Neve forte", 75, -5.0, mm = 5.0, prob = 100.0, wind = 30.0, gust = 55.0, vis = 400.0, humidity = 94.0, pressure = 998.0),
        Scenario("hot", "Caldo estremo", 0, 42.0, uv = 11.0, humidity = 22.0),
        Scenario("frost", "Gelo", 0, -16.0, uv = 2.0, humidity = 65.0, pressure = 1036.0),
        Scenario("wind", "Vento forte", 2, 14.0, prob = 10.0, wind = 68.0, gust = 112.0, humidity = 40.0, pressure = 990.0),
    )

    /** Scelta del pannello di prova: "auto" = le condizioni si alternano ogni 3 ore. */
    var scenario by mutableStateOf("auto")
    /** "auto" = ora vera, "day" = come se fosse mezzogiorno, "night" = come se fosse sera tardi. */
    var moment by mutableStateOf("auto")

    private fun fixed() = scenarios.firstOrNull { it.id == scenario }

    private fun now(): LocalDateTime {
        val real = LocalDateTime.now()
        return when (moment) {
            "day" -> real.toLocalDate().atTime(LocalTime.of(12, 0))
            "night" -> real.toLocalDate().atTime(LocalTime.of(23, 0))
            else -> real
        }
    }

    private fun isDay(t: LocalDateTime) = t.hour in 7..16

    private fun at(index: Int) = fixed() ?: scenarios[Math.floorMod(index, scenarios.size)]

    private fun hour(t: LocalDateTime, sc: Scenario): Hour {
        val temp = sc.temp + 3.0 * sin((t.hour - 9) / 24.0 * 2 * PI)
        return Hour(
            time = t, temp = temp, code = sc.code, isDay = isDay(t), precipProb = sc.prob, precip = sc.mm,
            wind = sc.wind, windDir = ((t.hour * 25) % 360).toDouble(), gust = sc.gust, feels = feels(temp, sc),
        )
    }

    private fun feels(temp: Double, sc: Scenario) = temp - sc.wind / 12.0 + if (temp > 30) 4.0 else 0.0

    fun forecast(): Forecast {
        val now = now()
        val start = now.truncatedTo(ChronoUnit.HOURS)
        val today = now.toLocalDate()
        // la condizione cambia ogni 3 ore, partendo da "Sereno" adesso
        val hours = (0 until 96).map { hour(start.plusHours(it.toLong()), at(it / 3)) }
        val past = (0 until start.hour).map { val t = today.atTime(it, 0); hour(t, at(Math.floorDiv(it - start.hour, 3))) }
        val days = (0 until 16).map { i ->
            val d: LocalDate = today.plusDays(i.toLong())
            val sc = at(i)
            Day(
                date = d, code = sc.code, tMax = sc.temp + 3, tMin = sc.temp - 4, precipProb = sc.prob, precipSum = sc.mm * 5,
                sunrise = d.atTime(7, 0), sunset = d.atTime(16, 50), uvMax = sc.uv,
            )
        }
        val sc = at(0)
        val h = hours.first()
        val current = Current(
            temp = h.temp, feels = h.feels, code = sc.code, isDay = isDay(now), humidity = sc.humidity,
            dewPoint = h.temp - (100 - sc.humidity) / 5, windSpeed = sc.wind, windDir = h.windDir, windGusts = sc.gust,
            pressure = sc.pressure, visibility = sc.vis, uv = if (isDay(now)) sc.uv else 0.0, precip = sc.mm,
        )
        return Forecast(current, hours, days, "Meteolandia (dati di prova)", System.currentTimeMillis(), now,
            confidence = 1, spread = 1.8, todayPast = past)
    }

    fun air(): AirQuality = when (scenario) {
        "hot" -> AirQuality(115.0, 55.0, 90.0)
        "fog" -> AirQuality(85.0, 40.0, 60.0)
        "wind", "rain", "heavy" -> AirQuality(12.0, 4.0, 9.0)
        else -> AirQuality(48.0, 18.0, 30.0)
    }

    fun pollen() = Pollen(alder = 4.0, birch = 35.0, grass = 230.0, mugwort = 12.0, olive = 70.0, ragweed = 2.0)

    fun marine(): Marine {
        val sc = fixed()
        val wave = if (sc == null) 1.4 else (sc.wind / 18.0).coerceAtLeast(0.05)
        return Marine(wave, 4.0 + wave, 290.0, if (sc != null && sc.temp < 5) 9.0 else 19.0)
    }

    /** Una allerta per ogni colore, sempre marcata "PROVA". */
    fun alerts(): List<Alert> {
        val now = ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS)
        fun a(level: Int, what: String, kind: String) = Alert(
            id = "prova-$level", source = "PROVA Meteolandia", level = level,
            title = "PROVA · Allerta ${levelName(level)} per $what", area = place.name,
            start = now.plusHours((3 - level) * 3L), end = now.plusHours((3 - level) * 3L + 8),
            detail = "Allerta finta per provare l'app: non è un avviso reale.", kind = kind,
        )
        return listOf(a(3, "vento", "wind"), a(2, "forte pioggia", "rain"), a(1, "temporali", ""))
    }

    private var radarAt = 0L
    private var radarFrames: List<DpcRadar.Frame> = emptyList()

    /** Radar finto: tre celle di pioggia che si muovono verso est attorno a Meteolandia (6 passati + 6 previsti). */
    @Synchronized
    fun radar(): List<DpcRadar.Frame> {
        val step = 10 * 60_000L
        val last = System.currentTimeMillis() / step * step
        if (last == radarAt && radarFrames.isNotEmpty()) return radarFrames
        val w = DpcRadar.W
        val h = DpcRadar.H
        val cx = ((lonToX(place.lon) - lonToX(DpcRadar.WEST)) / (lonToX(DpcRadar.EAST) - lonToX(DpcRadar.WEST)) * w).toInt()
        val cy = ((latToY(place.lat) - latToY(DpcRadar.NORTH)) / (latToY(DpcRadar.SOUTH) - latToY(DpcRadar.NORTH)) * h).toInt()
        // spostamento, raggio (pixel della griglia) e intensità massima in mm/h
        val cells = listOf(Triple(-30 to -5, 45, 60.0), Triple(25 to 30, 60, 8.0), Triple(-75 to 40, 35, 25.0))
        radarFrames = (-6..6).map { k ->
            val q = ByteArray(w * h)
            for ((off, r, peak) in cells) {
                val px = cx + off.first + k * 7
                val py = cy + off.second - k * 2
                for (y in (py - r).coerceAtLeast(0) until (py + r).coerceAtMost(h)) {
                    for (x in (px - r).coerceAtLeast(0) until (px + r).coerceAtMost(w)) {
                        val dx = (x - px).toDouble() / r
                        val dy = (y - py).toDouble() / r * 1.4
                        val ragged = 0.12 * sin(x * 0.35) * sin(y * 0.27)
                        val d = 1 - (dx * dx + dy * dy) + ragged
                        if (d <= 0) continue
                        val v = (ln(1.0 + peak * d * d) / ln(2.0) * 36).roundToInt().coerceIn(0, 254)
                        if (v > (q[y * w + x].toInt() and 0xFF)) q[y * w + x] = v.toByte()
                    }
                }
            }
            DpcRadar.Frame(last + k * step, q, k > 0)
        }
        radarAt = last
        return radarFrames
    }
}
