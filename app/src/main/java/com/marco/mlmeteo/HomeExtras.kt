package com.marco.mlmeteo

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Condivide il meteo di adesso come testo. */
fun shareWeather(place: Place, f: Forecast, fmt: Fmt) {
    val today = f.days.firstOrNull()
    val text = "${place.name}: ${fmt.temp(f.current.temp)}, ${conditionText(f.current.code, f.current.isDay).lowercase(Locale.ITALY)}. " +
        "Max ${fmt.temp(today?.tMax ?: Double.NaN)}, min ${fmt.temp(today?.tMin ?: Double.NaN)}. (MLMeteo · ${f.sourceName})"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    AppState.app.startActivity(Intent.createChooser(send, "Condividi il meteo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ------------------------------------------------------------------ fasce della giornata

private class PartLook(val colors: List<Color>, val ink: Color)

private fun partLook(kind: PartKind): PartLook = when (kind) {
    PartKind.MORNING -> PartLook(listOf(Color(0xFFBFE3FF), Color(0xFFFFE3A8)), Color(0xFF14284A))
    PartKind.AFTERNOON -> PartLook(listOf(Color(0xFFFFC352), Color(0xFFFF9D3D)), Color(0xFF33190A))
    PartKind.EVENING -> PartLook(listOf(Color(0xFF944870), Color(0xFF47318A)), Color.White)
    PartKind.NIGHT -> PartLook(listOf(Color(0xFF2B3377), Color(0xFF141A45)), Color.White)
}

@Composable
fun DayPartsCard(f: Forecast, fmt: Fmt) {
    val parts = dayParts(f.hours, 3)
    val today = f.localNow.toLocalDate()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { p ->
            val look = partLook(p.kind)
            val dayLight = p.kind == PartKind.MORNING || p.kind == PartKind.AFTERNOON
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Brush.verticalGradient(look.colors)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(p.kind.title.uppercase(Locale.ITALY), color = look.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                // "oggi" fino alle 6 del mattino dopo, poi il nome del giorno
                Text(
                    if (!p.date.isAfter(today)) "oggi" else "domani",
                    color = look.ink.copy(alpha = 0.8f), fontSize = 11.sp,
                )
                Spacer(Modifier.height(8.dp))
                WeatherIcon(p.code, dayLight, 40.dp)
                Text(fmt.temp(p.temp), color = look.ink, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(conditionText(p.code, dayLight), color = look.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                RainBox(p, fmt, look.ink, Color.White.copy(alpha = if (dayLight) 0.45f else 0.18f))
                val tip = clothingFor(p.temp, p.rainy)
                if (AppState.settings.clothingTips && tip.isNotEmpty()) {
                    Text(
                        tip, color = look.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, lineHeight = 14.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = if (dayLight) 0.45f else 0.18f)).padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/** Pioggia della fascia, secondo la scelta fatta nelle unità: probabilità, millimetri o entrambe. */
@Composable
private fun RainBox(p: DayPart, fmt: Fmt, ink: Color, bg: Color) {
    val display = AppState.settings.rainDisplay
    val prob = if (p.prob.ok()) "${p.prob.roundToInt()}%" else null
    val mm = if (p.mm.ok()) fmt.rain(p.mm) else null
    // se la fonte non ha il dato scelto si mostra l'altro
    val lines = when (display) {
        "mm" -> listOfNotNull(mm ?: prob)
        "both" -> listOfNotNull(prob, mm)
        else -> listOfNotNull(prob ?: mm)
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.WaterDrop, contentDescription = "Pioggia", tint = ink, modifier = Modifier.size(14.dp))
        Gap(4)
        Column {
            lines.ifEmpty { listOf("—") }.forEach { Text(it, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
}

// ------------------------------------------------------------------ alba e tramonto tra le ore

/** Alba o tramonto che cadono nell'ora che inizia a [from]. Coppia: (è l'alba, orario). */
fun sunEventsIn(days: List<Day>, from: LocalDateTime): List<Pair<Boolean, LocalDateTime>> {
    val start = from.truncatedTo(ChronoUnit.HOURS)
    val end = start.plusHours(1)
    return days.flatMap { d -> listOfNotNull(d.sunrise?.let { true to it }, d.sunset?.let { false to it }) }
        .filter { !it.second.isBefore(start) && it.second.isBefore(end) }
}

@Composable
fun SunPill(event: Pair<Boolean, LocalDateTime>, fmt: Fmt) {
    val c = LocalAppColors.current
    Column(
        Modifier.width(64.dp).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(fmt.time(event.second), color = c.inkDim, fontSize = 12.sp, maxLines = 1)
        Icon(Icons.Filled.WbTwilight, contentDescription = null, tint = Color(0xFFF08A24), modifier = Modifier.size(32.dp))
        Text(if (event.first) "Alba" else "Tramonto", color = c.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

// ------------------------------------------------------------------ prossimi giorni

/** Fondo e testo della pillola di un giorno, in base al tempo previsto. */
private fun dayColors(code: Int, dark: Boolean): Pair<Color, Color> {
    val (light, night) = when (skyOf(code)) {
        Sky.CLEAR, Sky.PARTLY -> Color(0xFFFFE9AE) to Color(0xFF5A4412)
        Sky.CLOUDY, Sky.FOG -> Color(0xFFDCE1EF) to Color(0xFF353C55)
        Sky.DRIZZLE, Sky.RAIN -> Color(0xFF1F4391) to Color(0xFF1F4391)
        Sky.SNOW -> Color(0xFFD6F2F8) to Color(0xFF1F4B58)
        Sky.STORM -> Color(0xFF4B3585) to Color(0xFF4B3585)
    }
    val bg = if (dark) night else light
    val wet = skyOf(code).let { it == Sky.DRIZZLE || it == Sky.RAIN || it == Sky.STORM }
    return bg to (if (dark || wet) Color.White else Color(0xFF1B1A2E))
}

@Composable
fun DaysCard(place: Place, f: Forecast, fmt: Fmt, count: Int) {
    val c = LocalAppColors.current
    val days = f.days.take(count)
    if (days.isEmpty()) return
    val today = f.localNow.toLocalDate()
    val hourDates = f.hours.map { it.time.toLocalDate() }.toSet()
    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        items(days) { d ->
            val (bg, ink) = dayColors(d.code, c.dark)
            val isToday = d.date == today
            val name = if (isToday) "Oggi" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ITALY).replaceFirstChar { it.uppercase() }.trimEnd('.')
            Column(
                Modifier.width(52.dp).clip(RoundedCornerShape(18.dp)).background(bg)
                    .border(2.dp, if (isToday) c.ink else Color.Transparent, RoundedCornerShape(18.dp))
                    .clickable(enabled = d.date in hourDates) { openHourly(place, d.date, list = true) }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("$name ${d.date.dayOfMonth}", color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                WeatherIcon(d.code, true, 28.dp)
                Text(fmt.temp(d.tMax), color = ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(fmt.temp(d.tMin), color = ink.copy(alpha = 0.85f), fontSize = 12.sp)
                val rain = fmt.rainShort(d.precipProb, d.precipSum)
                Text(rain.substringBefore(" · ").ifEmpty { " " }, color = ink, fontSize = 10.sp, maxLines = 1)
                if (AppState.settings.rainDisplay == "both") Text(rain.substringAfter(" · ", " "), color = ink, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

// ------------------------------------------------------------------ tendenza

@Composable
fun TrendCard(f: Forecast) {
    val c = LocalAppColors.current
    val trend = trendOf(f.days, f.localNow.toLocalDate())
    if (trend == null) {
        // visibile solo in modifica, per poterlo spostare
        CardBox { Text("Tendenza (compare solo quando il tempo sta per cambiare)", color = c.inkDim, fontSize = 14.sp) }
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF1F2B4D)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (trend.warmer == null) Icons.Filled.WaterDrop else Icons.Filled.Thermostat, contentDescription = null, tint = Color(0xFF9CC4FF))
        Gap(14)
        Column(Modifier.weight(1f)) {
            Text(trend.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(trend.detail, color = Color(0xFFCDD5EE), fontSize = 13.sp)
        }
    }
}
