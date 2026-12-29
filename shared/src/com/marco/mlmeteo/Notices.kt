package com.marco.mlmeteo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Testi e orari delle notifiche, comuni ad Android e Windows.

/** Le 4 previsioni del giorno: codice e titolo nelle impostazioni. */
val DigestSlots = listOf(
    "morning" to "Previsione del mattino",
    "afternoon" to "Previsione del pomeriggio",
    "evening" to "Previsione della sera",
    "night" to "Previsione per domani (notte)",
)

fun digestOn(s: Settings, slot: String) = when (slot) {
    "afternoon" -> s.notifAfternoon; "evening" -> s.notifEvening; "night" -> s.notifNight; else -> s.notifMorning
}

fun digestMinutes(s: Settings, slot: String) = when (slot) {
    "afternoon" -> s.afternoonMinutes; "evening" -> s.eveningMinutes; "night" -> s.nightMinutes; else -> s.morningMinutes
}

/** Accende o spegne una previsione del giorno, o ne cambia l'orario. */
fun Settings.withDigest(slot: String, on: Boolean = digestOn(this, slot), minutes: Int = digestMinutes(this, slot)): Settings = when (slot) {
    "afternoon" -> copy(notifAfternoon = on, afternoonMinutes = minutes)
    "evening" -> copy(notifEvening = on, eveningMinutes = minutes)
    "night" -> copy(notifNight = on, nightMinutes = minutes)
    else -> copy(notifMorning = on, morningMinutes = minutes)
}

fun clockText(minutes: Int): String = String.format(Locale.ITALY, "%02d:%02d", minutes / 60, minutes % 60)

/** Silenzio notturno: dalle 22 alle 7 passano solo le allerte rosse. */
fun quietNow(s: Settings): Boolean {
    if (!s.quietNight) return false
    val h = LocalTime.now().hour
    return h >= 22 || h < 7
}

/** Titolo e testo di "Pioggia tra X minuti" (dati ogni 15 minuti); null se non sta per piovere o piove già. */
suspend fun rainSoonText(p: Place): Pair<String, String>? {
    val url = "https://api.open-meteo.com/v1/forecast?latitude=${coord(p.lat)}" +
        "&longitude=${coord(p.lon)}&minutely_15=precipitation&forecast_minutely_15=8&timezone=auto"
    val m = JSONObject(withContext(Dispatchers.IO) { Net.get(url) }).getJSONObject("minutely_15")
    val times = m.getJSONArray("time")
    val pr = m.getJSONArray("precipitation")
    val now = LocalDateTime.now()
    var rainingNow = false
    var startMin = -1
    var amount = 0.0
    for (i in 0 until times.length()) {
        val t = LocalDateTime.parse(times.getString(i))
        val v = if (pr.isNull(i)) 0.0 else pr.getDouble(i)
        val minutes = Duration.between(now, t).toMinutes()
        if (minutes < -15) continue
        if (minutes <= 0 && v >= 0.1) rainingNow = true
        if (minutes in 1..75 && v >= 0.2 && startMin < 0) startMin = minutes.toInt()
        if (minutes in 0..90) amount += v
    }
    if (rainingNow || startMin < 0) return null
    val rounded = ((startMin + 4) / 5 * 5).coerceAtLeast(5)
    return "Pioggia tra circa $rounded minuti" to "${p.name} · circa ${String.format(Locale.ITALY, "%.1f", amount)} mm nella prossima ora e mezza"
}

/**
 * Titolo e testo della previsione del giorno, come:
 * "9° - Pioggia | Massima: 13° - Minima: 6°"
 * "Oggi - Pioggia. Massima 13°. Vento da nord-nordovest a 16 km/h, con raffiche fino a 44 km/h verso le 11:00.
 *  Probabilità di precipitazioni 100%, 2,6mm."
 */
fun dailyDigest(f: Forecast, s: Settings, slot: String): Pair<String, String>? {
    val fmt = Fmt(s)
    val now = f.localNow
    val today = now.toLocalDate()
    val tomorrow = today.plusDays(1)
    val d0 = f.days.firstOrNull { it.date == today } ?: f.days.firstOrNull() ?: return null
    val d1 = f.days.firstOrNull { it.date == tomorrow }
    // finestra di ore descritta
    val (label, from, to, day) = when (slot) {
        "afternoon" -> Quad("Pomeriggio", today.atTime(13, 0), today.atTime(19, 0), d0)
        "evening" -> Quad("Stasera", today.atTime(18, 0), tomorrow.atTime(0, 0), d0)
        "night" -> Quad("Domani", tomorrow.atTime(6, 0), tomorrow.atTime(23, 0), d1 ?: d0)
        else -> Quad("Oggi", today.atTime(6, 0), tomorrow.atTime(0, 0), d0)
    }
    val hrs = f.hours.filter { !it.time.isBefore(from.coerceAtLeast(now.withMinute(0))) && it.time.isBefore(to) }
        .ifEmpty { f.hours.filter { !it.time.isBefore(from) && it.time.isBefore(to) } }
    val code = if (slot == "morning" || slot == "night" || hrs.isEmpty()) day.code else mainCode(hrs.map { it.code })
    val cond = conditionText(code)
    val title = when (slot) {
        "night" -> "${fmt.temp(f.current.temp)} - ${conditionText(f.current.code, f.current.isDay)} | Domani: Massima ${fmt.temp(day.tMax)} - Minima ${fmt.temp(day.tMin)}"
        else -> "${fmt.temp(f.current.temp)} - ${conditionText(f.current.code, f.current.isDay)} | Massima: ${fmt.temp(d0.tMax)} - Minima: ${fmt.temp(d0.tMin)}"
    }
    val sb = StringBuilder("$label - $cond.")
    when (slot) {
        "morning", "night" -> {
            sb.append(" Massima ${fmt.temp(day.tMax)}")
            if (slot == "night") sb.append(", minima ${fmt.temp(day.tMin)}")
            sb.append(".")
        }
        "afternoon" -> hrs.maxOfOrNull { it.temp }?.let { sb.append(" Massima ${fmt.temp(it)}.") }
        else -> hrs.minOfOrNull { it.temp }?.let { sb.append(" Minima ${fmt.temp(it)}.") }
    }
    // vento: media e direzione prevalente, raffica più forte e quando
    val wind = hrs.filter { it.wind.ok() }
    if (wind.isNotEmpty()) {
        val avg = wind.map { it.wind }.average()
        val dirs = wind.filter { it.windDir.ok() }
        val dir = if (dirs.isEmpty()) Double.NaN else {
            val x = dirs.sumOf { sin(Math.toRadians(it.windDir)) * it.wind }
            val y = dirs.sumOf { cos(Math.toRadians(it.windDir)) * it.wind }
            (Math.toDegrees(atan2(x, y)) + 360) % 360
        }
        sb.append(" Vento")
        if (dir.ok()) sb.append(" da ${windDirLong(dir)}")
        sb.append(" a ${fmt.wind(avg)}")
        val g = hrs.filter { it.gust.ok() }.maxByOrNull { it.gust }
        if (g != null && g.gust >= avg + 10) sb.append(", con raffiche fino a ${fmt.wind(g.gust)} verso le ${fmt.time(g.time)}")
        sb.append(".")
    }
    // pioggia: probabilità massima e millimetri totali
    val prob = if (slot == "morning" || slot == "night") day.precipProb else hrs.maxRainProb() ?: Double.NaN
    val mm = if (slot == "morning" || slot == "night") day.precipSum else hrs.totalRain()
    if (prob.ok() || (mm.ok() && mm >= 0.1)) {
        sb.append(" Probabilità di precipitazioni ${if (prob.ok()) "${prob.roundToInt()}%" else "—"}")
        if (mm.ok() && mm >= 0.1) sb.append(", ${fmt.rain(mm).replace(" mm", "mm")}")
        sb.append(".")
    }
    return title to sb.toString()
}

private data class Quad(val label: String, val from: LocalDateTime, val to: LocalDateTime, val day: Day)

/** Cielo prevalente: il più "importante" che compare in almeno un quarto delle ore, altrimenti il più frequente. */
private fun mainCode(codes: List<Int>): Int {
    val bySky = codes.groupBy { skyOf(it) }
    val order = listOf(Sky.STORM, Sky.SNOW, Sky.RAIN, Sky.DRIZZLE, Sky.FOG)
    for (sky in order) {
        val l = bySky[sky] ?: continue
        if (l.size * 4 >= codes.size) return l.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
    }
    return codes.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 3
}
