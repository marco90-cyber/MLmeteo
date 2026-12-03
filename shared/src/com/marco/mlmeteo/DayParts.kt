package com.marco.mlmeteo

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PartKind(val title: String, val from: Int, val to: Int) {
    MORNING("Mattina", 6, 12), AFTERNOON("Pomeriggio", 12, 18), EVENING("Sera", 18, 23), NIGHT("Notte", 23, 6)
}

data class DayPart(
    val kind: PartKind, val date: LocalDate, val temp: Double, val code: Int, val rainy: Boolean,
    /** Probabilità di pioggia più alta della fascia (%) e millimetri totali; NaN se la fonte non li dà. */
    val prob: Double, val mm: Double,
)

fun partKindOf(hour: Int): PartKind = when (hour) {
    in 6..11 -> PartKind.MORNING
    in 12..17 -> PartKind.AFTERNOON
    in 18..22 -> PartKind.EVENING
    else -> PartKind.NIGHT
}

/** La notte dopo mezzanotte appartiene alla sera del giorno prima. */
private fun partDate(t: LocalDateTime): LocalDate = if (t.hour < 6) t.toLocalDate().minusDays(1) else t.toLocalDate()

/** Le prossime [count] fasce della giornata, a partire da quella in corso. */
fun dayParts(hours: List<Hour>, count: Int = 3): List<DayPart> =
    hours.groupBy { partDate(it.time) to partKindOf(it.time.hour) }.entries.take(count).map { (key, list) ->
        val temps = list.map { it.temp }.filter { it.ok() }
        val temp = when {
            temps.isEmpty() -> Double.NaN
            key.second == PartKind.NIGHT -> temps.min()
            key.second == PartKind.EVENING -> temps.average()
            else -> temps.max()
        }
        val wet = list.filter { it.code >= 51 }
        // se piove per almeno un terzo della fascia conta il tempo peggiore, altrimenti il più frequente
        val code = if (wet.size * 3 >= list.size) wet.maxOf { it.code }
            else list.groupingBy { it.code }.eachCount().maxByOrNull { it.value }!!.key
        val prob = list.map { it.precipProb }.filter { it.ok() }.maxOrNull() ?: Double.NaN
        val rain = list.map { it.precip }.filter { it.ok() }
        DayPart(key.second, key.first, temp, code, wet.size * 3 >= list.size, prob, if (rain.isEmpty()) Double.NaN else rain.sum())
    }

/** Cosa mettersi, dalla temperatura in °C. */
fun clothingFor(temp: Double, rainy: Boolean): String {
    if (!temp.ok()) return ""
    val t = temp.roundToInt()
    val c = when {
        t < 3 -> "Piumino"
        t < 10 -> "Cappotto"
        t < 16 -> "Giacca"
        t < 21 -> "Felpa"
        else -> "Maglietta"
    }
    return if (rainy) "$c + ombrello" else c
}

data class Trend(val title: String, val detail: String, val date: LocalDate, val warmer: Boolean?)

private fun weekday(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ITALY)

/** Il primo cambiamento evidente rispetto a oggi e domani; null se non cambia niente di rilevante. */
fun trendOf(days: List<Day>, today: LocalDate): Trend? {
    val next = days.filter { !it.date.isBefore(today) }.take(10)
    if (next.size < 4) return null
    val ref = next.take(2).map { it.tMax }.filter { it.ok() }
    if (ref.isEmpty()) return null
    val base = ref.average()
    val dry = next.take(2).all { !it.precipSum.ok() || it.precipSum < 1.0 }
    for (i in 2 until next.size) {
        val d = next[i]
        val diff = if (d.tMax.ok()) d.tMax - base else 0.0
        val rain = dry && d.precipSum.ok() && d.precipSum >= 2.0
        if (abs(diff) < 4.0 && !rain) continue
        val what = when {
            rain -> "arriva la pioggia"
            diff < 0 -> "arriva il fresco"
            else -> "torna il caldo"
        }
        val detail = if (i >= 4) "È ancora presto per esserne sicuri: ricontrolla ${weekday(next[i - 1].date)} ${next[i - 1].date.dayOfMonth}."
            else "Tienilo presente per i tuoi programmi."
        return Trend("Da ${weekday(d.date)} ${d.date.dayOfMonth}: $what", detail, d.date, if (rain) null else diff > 0)
    }
    return null
}

fun windFeel(kmh: Double): String = when {
    !kmh.ok() -> ""
    kmh < 6 -> "Aria ferma"
    kmh < 12 -> "Un filo d'aria"
    kmh < 20 -> "Brezza"
    kmh < 39 -> "Vento moderato"
    kmh < 62 -> "Vento forte"
    else -> "Burrasca"
}
