package com.marco.mlmeteo

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Cosa mostra la schermata "Ora per ora". */
object HourlyNav {
    var placeId by mutableStateOf("")
    var view by mutableStateOf("sky")
    /** Giorno da cui parte la vista (null = adesso). */
    var date: LocalDate? = null
}

fun openHourly(place: Place, date: LocalDate? = null, list: Boolean = false) {
    HourlyNav.placeId = place.id
    HourlyNav.date = date
    if (list) HourlyNav.view = "list"
    showHourly()
}

internal fun relativeDay(d: LocalDate, today: LocalDate): String = when (d) {
    today -> "Oggi"
    today.plusDays(1) -> "Domani"
    today.plusDays(2) -> "Dopodomani"
    else -> d.format(DateTimeFormatter.ofPattern("EEEE d", Locale.ITALY)).replaceFirstChar { it.uppercase() }
}

/** Contenuto della schermata "Ora per ora": scelta tra Cielo ed Elenco. */
@Composable
fun HourlyContent(f: Forecast?) {
    val c = LocalAppColors.current
    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Segmented(listOf("sky" to "Cielo", "list" to "Elenco"), HourlyNav.view) { HourlyNav.view = it }
    }
    if (f == null || f.hours.isEmpty()) {
        Text("Nessun dato orario disponibile.", color = c.inkDim, modifier = Modifier.padding(20.dp))
        return
    }
    val fmt = Fmt(AppState.settings)
    if (HourlyNav.view == "list") HourList(f, fmt) else SkyView(f, fmt)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HourList(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val today = f.localNow.toLocalDate()
    val byDay = remember(f) { f.hours.groupBy { it.time.toLocalDate() }.toList() }
    // posizione dell'intestazione del giorno richiesto
    val start = remember {
        val i = byDay.indexOfFirst { it.first == HourlyNav.date }
        if (i <= 0) 0 else byDay.take(i).sumOf { it.second.size + 1 }
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        byDay.forEach { (date, list) ->
            stickyHeader {
                val d = f.days.firstOrNull { it.date == date }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(c.accentContainer)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        relativeDay(date, today) + ", " + date.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ITALY)),
                        color = c.onAccentContainer, fontSize = TextSize.m, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    if (d != null) Text("${fmt.temp(d.tMin)} / ${fmt.temp(d.tMax)}", color = c.onAccentContainer, fontSize = TextSize.m, fontWeight = FontWeight.Bold)
                }
            }
            itemsIndexed(list) { i, h ->
                Column(
                    Modifier.fillMaxWidth()
                        .padding(bottom = if (i == list.lastIndex) 12.dp else 1.dp)
                        .clip(if (i == list.lastIndex) RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp) else RoundedCornerShape(0.dp))
                        .background(c.card),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.hourLabel(h.time), color = c.ink, fontSize = TextSize.m, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                        WeatherIcon(h.code, h.isDay, 36.dp)
                        Gap(14)
                        Column(Modifier.weight(1f)) {
                            Text(conditionText(h.code, h.isDay), color = c.ink, fontSize = TextSize.m, fontWeight = FontWeight.Bold)
                            if (h.wind.ok()) Text("${windFeel(h.wind)} · ${fmt.wind(h.wind)}", color = c.inkDim, fontSize = TextSize.s)
                            val rain = fmt.rainShort(h.precipProb, h.precip)
                            if (rain.isNotEmpty()) Text("Pioggia $rain", color = c.inkDim, fontSize = TextSize.s)
                        }
                        Text(fmt.temp(h.temp), color = c.ink, fontSize = TextSize.xl, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 8.dp))
                    }
                    sunEventsIn(f.days, h.time).forEach { (rise, at) ->
                        Row(Modifier.fillMaxWidth().background(c.card2).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.WbTwilight, contentDescription = null, tint = Color(0xFFF08A24), modifier = Modifier.size(22.dp))
                            Gap(12)
                            Text("${if (rise) "Alba" else "Tramonto"} ${fmt.time(at)}", color = c.ink, fontSize = TextSize.s, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
