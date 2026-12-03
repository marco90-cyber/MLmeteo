package com.marco.mlmeteo

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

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
    Nav.go(Screen.HOURLY)
}

private fun relativeDay(d: LocalDate, today: LocalDate): String = when (d) {
    today -> "Oggi"
    today.plusDays(1) -> "Domani"
    today.plusDays(2) -> "Dopodomani"
    else -> d.format(DateTimeFormatter.ofPattern("EEEE d", Locale.ITALY)).replaceFirstChar { it.uppercase() }
}

@Composable
fun HourlyScreen() {
    val c = LocalAppColors.current
    val place = AppState.places.firstOrNull { it.id == HourlyNav.placeId } ?: AppState.places.getOrNull(Nav.page)
    val f = place?.let { AppState.forecasts[it.id] }
    Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ora per ora", color = c.ink, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                if (place != null) Text(place.name, color = c.inkDim, fontSize = 14.sp, maxLines = 1)
            }
            RoundButton(Icons.Filled.Close, "Chiudi") { Nav.back() }
        }
        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Segmented(listOf("sky" to "Cielo", "list" to "Elenco"), HourlyNav.view) { HourlyNav.view = it }
        }
        if (f == null || f.hours.isEmpty()) {
            Text("Nessun dato orario disponibile.", color = c.inkDim, modifier = Modifier.padding(20.dp))
            return@Column
        }
        val fmt = Fmt(AppState.settings)
        if (HourlyNav.view == "list") HourList(f, fmt) else SkyView(f, fmt)
    }
}

/** Il cielo dell'ora scelta: si trascina a destra e sinistra per scorrere il tempo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SkyView(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val hours = f.hours
    val start = remember { hours.indexOfFirst { it.time.toLocalDate() == HourlyNav.date }.coerceAtLeast(0) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val scope = rememberCoroutineScope()
    // l'ora selezionata è quella più vicina al centro della striscia
    val selected by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index ?: start
        }
    }
    val h = hours[selected.coerceIn(0, hours.lastIndex)]
    var playing by remember { mutableStateOf(AppState.settings.animations != "off") }
    val sky = skyOf(h.code)
    val fx = rememberFx(sky, if (playing) "always" else "off", sky to playing)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(relativeDay(h.time.toLocalDate(), f.localNow.toLocalDate()).uppercase(Locale.ITALY), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(fmt.time(h.time), color = c.inkDim, fontSize = 32.sp)
            Gap(14)
            Text(fmt.temp(h.temp), color = c.ink, fontSize = 56.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(conditionText(h.code, h.isDay), color = c.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val details = listOf(
            listOf(windFeel(h.wind), if (h.wind.ok()) fmt.wind(h.wind) else "").filter { it.isNotEmpty() }.joinToString(" "),
            fmt.rainShort(h.precipProb, h.precip).let { if (it.isEmpty()) "" else "pioggia $it" },
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        Text(details.ifEmpty { " " }, color = c.inkDim, fontSize = 14.sp, textAlign = TextAlign.Center)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.card)) {
            Box(
                Modifier.fillMaxWidth().height(300.dp).draggable(
                    rememberDraggableState { d -> state.dispatchRawDelta(-d) },
                    Orientation.Horizontal,
                    onDragStopped = { state.animateScrollToItem(selected) },
                ),
                contentAlignment = Alignment.Center,
            ) {
                WeatherBackdrop(Modifier.matchParentSize(), sky, h.isDay, h.precip, fx, animate = playing)
                WeatherIcon(h.code, h.isDay, 150.dp, phase = fx.phase, amp = if (playing) fx.amp else 0f)
                Box(
                    Modifier.align(Alignment.TopEnd).padding(12.dp).size(48.dp).clip(CircleShape).background(c.accent)
                        .clickable { playing = !playing },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "Ferma" else "Anima", tint = c.bg)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val side = ((maxWidth - 60.dp) / 2).coerceAtLeast(0.dp)
                LazyRow(
                    state = state, flingBehavior = rememberSnapFlingBehavior(state),
                    contentPadding = PaddingValues(horizontal = side), modifier = Modifier.padding(vertical = 10.dp),
                ) {
                    itemsIndexed(hours) { i, x ->
                        val sel = i == selected
                        Column(
                            Modifier.width(60.dp).clip(RoundedCornerShape(20.dp))
                                .background(if (sel) c.accentContainer else Color.Transparent)
                                .clickable { scope.launch { state.animateScrollToItem(i) } }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val ink = if (sel) c.onAccentContainer else c.ink
                            WeatherIcon(x.code, x.isDay, 28.dp)
                            Text(fmt.temp(x.temp), color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(if (i == 0) "Ora" else x.time.format(DateTimeFormatter.ofPattern(if (AppState.settings.clock24) "HH" else "h a", Locale.ITALY)),
                                color = ink, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        Button(onClick = { scope.launch { state.animateScrollToItem(0) } }) { Text("Torna a ora") }
        Text("Trascina il cielo per scorrere le prossime ore", color = c.inkDim, fontSize = 13.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(bottom = 16.dp))
    }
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
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(c.accentContainer)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        relativeDay(date, today) + ", " + date.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ITALY)),
                        color = c.onAccentContainer, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    if (d != null) Text("${fmt.temp(d.tMin)} / ${fmt.temp(d.tMax)}", color = c.onAccentContainer, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
            itemsIndexed(list) { i, h ->
                Column(
                    Modifier.fillMaxWidth()
                        .padding(bottom = if (i == list.lastIndex) 12.dp else 1.dp)
                        .clip(if (i == list.lastIndex) RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp) else RoundedCornerShape(0.dp))
                        .background(c.card),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.hourLabel(h.time), color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(56.dp))
                        WeatherIcon(h.code, h.isDay, 36.dp)
                        Gap(14)
                        Column(Modifier.weight(1f)) {
                            Text(conditionText(h.code, h.isDay), color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            if (h.wind.ok()) Text("${windFeel(h.wind)} · ${fmt.wind(h.wind)}", color = c.inkDim, fontSize = 13.sp)
                            val rain = fmt.rainShort(h.precipProb, h.precip)
                            if (rain.isNotEmpty()) Text("Pioggia $rain", color = c.inkDim, fontSize = 13.sp)
                        }
                        Text(fmt.temp(h.temp), color = c.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 8.dp))
                    }
                    sunEventsIn(f.days, h.time).forEach { (rise, at) ->
                        Row(Modifier.fillMaxWidth().background(c.card2).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.WbTwilight, contentDescription = null, tint = Color(0xFFF08A24), modifier = Modifier.size(22.dp))
                            Gap(12)
                            Text("${if (rise) "Alba" else "Tramonto"} ${fmt.time(at)}", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}
