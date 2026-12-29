package com.marco.mlmeteo

import java.time.LocalDate

/** Avvisi con la soglia scelta dall'utente. Le soglie sono sempre in °C, km/h o indice, qualunque sia l'unità mostrata. */
enum class PersonalRule(val id: String, val title: String, val info: String, val default: Int, val range: IntRange, val step: Int) {
    FROST("frost", "Gelo", "Quando la temperatura scende alla soglia o sotto", 0, -20..10, 1),
    HEAT("heat", "Caldo", "Quando la temperatura arriva alla soglia", 33, 20..45, 1),
    GUST("gust", "Raffiche di vento", "Quando le raffiche arrivano alla soglia", 50, 20..120, 5),
    UV("uv", "Raggi UV", "Quando l'indice UV del giorno arriva alla soglia", 7, 2..11, 1),
    AIR("air", "Aria cattiva", "Quando l'indice europeo dell'aria arriva alla soglia", 80, 20..150, 10);

    fun thresholdText(v: Int, fmt: Fmt): String = when (this) {
        FROST, HEAT -> fmt.temp(v.toDouble())
        GUST -> fmt.wind(v.toDouble())
        UV, AIR -> "$v"
    }
}

data class RuleState(val on: Boolean, val threshold: Int)

fun Settings.rule(r: PersonalRule): RuleState = personal[r.id] ?: RuleState(false, r.default)

fun Settings.withRule(r: PersonalRule, on: Boolean = rule(r).on, threshold: Int = rule(r).threshold): Settings =
    copy(personal = personal + (r.id to RuleState(on, threshold.coerceIn(r.range))))

/** Formato salvato: "frost:1:0,gust:0:50". */
fun personalToText(p: Map<String, RuleState>): String = p.entries.joinToString(",") { (id, r) -> "$id:${if (r.on) 1 else 0}:${r.threshold}" }

fun personalFromText(text: String): Map<String, RuleState> = text.split(',').mapNotNull { part ->
    val f = part.split(':')
    val rule = PersonalRule.entries.firstOrNull { it.id == f[0] } ?: return@mapNotNull null
    val v = f.getOrNull(2)?.toIntOrNull() ?: return@mapNotNull null
    rule.id to RuleState(f[1] == "1", v.coerceIn(rule.range))
}.toMap()

/** Un avviso da mandare. [key] è uguale per lo stesso avviso nello stesso giorno: serve a non ripeterlo. */
class PersonalNotice(val rule: PersonalRule, val key: String, val title: String, val text: String)

/** Controlla la soglia di [r] nelle prossime 24 ore; null se non viene raggiunta (o mancano i dati). */
fun personalNotice(r: PersonalRule, f: Forecast, air: AirQuality?, s: Settings): PersonalNotice? {
    val limit = s.rule(r).threshold
    val fmt = Fmt(s)
    val now = f.nowThere()
    val today = now.toLocalDate()
    fun notice(day: LocalDate, title: String, text: String) =
        PersonalNotice(r, "${r.id}-$limit-$day", title, "$text La tua soglia è ${r.thresholdText(limit, fmt)}.")

    /** Prima ora oltre la soglia e ora peggiore del periodo. */
    fun hourly(value: (Hour) -> Double, over: (Double) -> Boolean, worst: (List<Hour>) -> Hour, text: (Hour) -> String): PersonalNotice? {
        val hours = f.hours.filter { it.time.isAfter(now.minusHours(1)) && it.time.isBefore(now.plusHours(24)) && value(it).ok() }
        val hit = hours.filter { over(value(it)) }
        val first = hit.firstOrNull() ?: return null
        val peak = worst(hit)
        val start = if (!first.time.isAfter(now)) "Già adesso" else "Dalle ${fmt.hourLabel(first.time)}" + if (first.time.toLocalDate() != today) " di domani" else ""
        val top = if (peak.time == first.time) "" else ", ${if (r == PersonalRule.FROST) "la minima" else "il picco"} verso le ${fmt.hourLabel(peak.time)}" + if (peak.time.toLocalDate() != first.time.toLocalDate()) " di domani" else ""
        return notice(first.time.toLocalDate(), text(peak), "$start$top.")
    }
    return when (r) {
        PersonalRule.FROST -> hourly({ it.temp }, { it <= limit }, { l -> l.minBy { it.temp } }) { "Gelo: fino a ${fmt.temp(it.temp)}" }
        PersonalRule.HEAT -> hourly({ it.temp }, { it >= limit }, { l -> l.maxBy { it.temp } }) { "Caldo: fino a ${fmt.temp(it.temp)}" }
        PersonalRule.GUST -> hourly({ it.gust }, { it >= limit }, { l -> l.maxBy { it.gust } }) { "Raffiche fino a ${fmt.wind(it.gust)}" }
        PersonalRule.UV -> {
            // dopo le 15 il sole forte di oggi è passato: si guarda domani
            val day = if (now.hour < 15) today else today.plusDays(1)
            val uv = f.days.firstOrNull { it.date == day }?.uvMax ?: Double.NaN
            if (!uv.ok() || uv < limit) null
            else notice(day, "Indice UV ${uvText(uv).lowercase()}", "Fino a ${String.format(java.util.Locale.ITALY, "%.0f", uv)} ${if (day == today) "oggi" else "domani"}.")
        }
        PersonalRule.AIR -> {
            val aqi = air?.aqi ?: Double.NaN
            if (!aqi.ok() || aqi < limit) null else notice(today, "Qualità dell'aria ${aqiText(aqi).lowercase()}", "Indice ${aqi.toInt()} adesso.")
        }
    }
}

/** Avvisi accesi che scattano, esclusi quelli già mandati ([sent] = chiavi). */
fun personalNotices(f: Forecast, air: AirQuality?, s: Settings, sent: Collection<String>): List<PersonalNotice> =
    PersonalRule.entries.filter { s.rule(it).on }.mapNotNull { personalNotice(it, f, air, s) }.filter { it.key !in sent }
