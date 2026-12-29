package com.marco.mlmeteo.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marco.mlmeteo.*
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ elementi comuni

@Composable
fun Card(modifier: Modifier = Modifier, title: String? = null, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Column(modifier.uiCard().then(if (tint != null) Modifier.background(tintBrush(tint, c.dark)) else Modifier).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title, color = c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        content()
    }
}

@Composable
fun Tabs(items: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) {
    val c = LocalAppColors.current
    Row(Modifier.clip(RoundedCornerShape(6.dp)).background(c.card2).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items.forEach { (k, label) ->
            val sel = k == value
            Box(
                Modifier.clip(RoundedCornerShape(5.dp)).background(if (sel) c.card else Color.Transparent)
                    .clickable { onPick(k) }.padding(horizontal = 12.dp, vertical = 5.dp),
            ) { Text(label, color = if (sel) c.ink else c.inkDim, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal) }
        }
    }
}

@Composable
fun PageHeader(title: String, onMenu: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onMenu != null) IconButton(onClick = onMenu) { Icon(Icons.Outlined.Menu, "Menu", tint = c.ink) }
        Text(title, color = c.ink, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        actions()
    }
}

/** Pagina con scorrimento verticale e barra di scorrimento di Windows. */
@Composable
fun ScrollPage(content: @Composable ColumnScope.() -> Unit) {
    val sc = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(sc).padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        VerticalScrollbar(rememberScrollbarAdapter(sc), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
    }
}

// ------------------------------------------------------------------ pagina Meteo

@Composable
fun MeteoPage(width: Dp, onMenu: (() -> Unit)?) {
    val c = LocalAppColors.current
    val s = AppState.settings
    val fmt = Fmt(s)
    val place = AppState.selected()
    Column(Modifier.fillMaxSize()) {
        PageHeader("Meteo", onMenu) {
            if (place != null) PlacePicker(place)
            IconButton(onClick = { AppState.refreshAll(force = true) }) { Icon(Icons.Outlined.Refresh, "Aggiorna", tint = c.ink) }
        }
        if (place == null) {
            ScrollPage {
                Card(Modifier.fillMaxWidth()) {
                    Text("Aggiungi la tua prima località", color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Text("Vai su Località e cerca una città.", color = c.inkDim, fontSize = 14.sp)
                    Text("Apri Località", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable { Nav.page = Page.PLACES })
                }
            }
            return@Column
        }
        LaunchedEffect(place.id) { AppState.refresh(place) }
        val f = AppState.forecasts[place.id]
        if (f == null) {
            ScrollPage {
                Card(Modifier.fillMaxWidth()) {
                    Text(AppState.errors[place.id]?.let { "Errore: $it" } ?: "Scarico le previsioni…", color = c.inkDim, fontSize = 14.sp)
                }
            }
            return@Column
        }
        ScrollPage {
            AppState.alerts[place.id].orEmpty().takeIf { it.isNotEmpty() }?.let { al ->
                val lvl = al.maxOf { it.level }
                val col = alertColor(lvl)
                Row(
                    Modifier.fillMaxWidth().uiCard(col.copy(alpha = 0.18f)).clickable { Nav.page = Page.ALERTS }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.WarningAmber, null, tint = col)
                    Spacer(Modifier.width(10.dp))
                    Text("Allerta ${levelName(lvl)}: ${al.first().title}" + if (al.size > 1) " (+${al.size - 1})" else "", color = c.ink, fontSize = 14.sp)
                }
            }
            AlertsRepo.status[place.id]?.takeIf { it.failed.isNotEmpty() }?.let { st ->
                val col = Color(0xFF9E9E9E)
                Row(
                    Modifier.fillMaxWidth().uiCard(col.copy(alpha = 0.18f)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.WarningAmber, null, tint = col)
                    Spacer(Modifier.width(10.dp))
                    val last = st.lastOkTime()?.let { " Ultimo controllo riuscito alle $it." } ?: ""
                    Text("Allerte forse non aggiornate: ${st.failedText()}$last", color = c.inkDim, fontSize = 13.sp)
                }
            }
            Header(place, f, fmt)
            if (FakeWeather.isFake(place)) FakePanel { AppState.save(); AppState.refresh(place, force = true) }
            Panels(width, place, f, fmt)
            Text("Dati: ${f.sourceName} · Radar: $RADAR_NAME · Aria: Copernicus CAMS · Allerte: Protezione Civile, MeteoAlarm", color = c.inkDim, fontSize = 12.sp)
        }
    }
}

/** Pannelli scelti nelle impostazioni, nell'ordine scelto. Con la finestra larga giorni, radar e tendenza vanno in una colonna a destra. */
@Composable
private fun Panels(width: Dp, place: Place, f: Forecast, fmt: Fmt) {
    val s = AppState.settings
    val items = s.orderedItems().filter { s.visible(it) }.filter {
        when (it) {
            HomeItem.TIMELINE -> timelineDay(f) != null
            HomeItem.TREND -> trendOf(f.days, f.localNow.toLocalDate()) != null
            HomeItem.POLLEN -> AppState.pollen[place.id] != null
            HomeItem.SEA -> AppState.marine[place.id] != null
            HomeItem.CONFIDENCE -> f.confidence >= 0
            HomeItem.ALERTS, HomeItem.MAIN, HomeItem.SOURCE -> false // hanno il loro posto fisso
            else -> true
        }
    }
    val small = items.filter { it.small || it == HomeItem.SUN }
    val side = setOf(HomeItem.TREND, HomeItem.RADAR)
    val gap = Arrangement.spacedBy(12.dp)

    @Composable
    fun big(item: HomeItem) = when (item) {
        HomeItem.DAYPARTS -> DayPartsCard(f, fmt)
        HomeItem.TIMELINE -> TimelineCard(place, f, fmt)
        HomeItem.HOURS -> HoursCard(place, f, fmt)
        HomeItem.TREND -> TrendCard(f)
        HomeItem.GRAPH -> GraphCard(f, fmt)
        HomeItem.RAINCHART -> RainChartCard(f, fmt)
        HomeItem.RADAR -> RadarCard(place)
        else -> {}
    }

    /** I pannelli in ordine; le schede piccole tutte insieme al posto della prima. */
    @Composable
    fun list(which: List<HomeItem>, cols: Int, days: Boolean) = which.forEach { item ->
        if (item in small) {
            if (cols > 0 && item == small.first()) Details(small, place, f, fmt, cols)
        } else {
            big(item)
            if (days && item == HomeItem.HOURS) DaysCard(place, f, fmt)
        }
    }

    @Composable
    fun sideColumn(m: Modifier) = Column(m, verticalArrangement = gap) {
        if (HomeItem.HOURS in items) DaysCard(place, f, fmt)
        items.filter { it in side }.forEach { big(it) }
    }
    val hasSide = HomeItem.HOURS in items || items.any { it in side }
    when {
        width >= 1400.dp -> Row(horizontalArrangement = gap) {
            Column(Modifier.weight(1.4f), verticalArrangement = gap) { list(items.filter { it !in side }, 0, false) }
            if (small.isNotEmpty()) Column(Modifier.weight(1.1f)) { Details(small, place, f, fmt, 2) }
            if (hasSide) sideColumn(Modifier.weight(0.9f))
        }
        width >= 1000.dp && hasSide -> Row(horizontalArrangement = gap) {
            Column(Modifier.weight(1.7f), verticalArrangement = gap) { list(items.filter { it !in side }, 3, false) }
            sideColumn(Modifier.weight(1f))
        }
        else -> list(items, if (width >= 700.dp) 3 else 2, true)
    }
}

@Composable
private fun RadarCard(place: Place) {
    val c = LocalAppColors.current
    Card(Modifier.fillMaxWidth().clickable { Nav.page = Page.RADAR }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardTitle("Radar") }
            Text("Apri ›", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(8.dp))) { RadarPreview(place) }
    }
}

@Composable
private fun PlacePicker(place: Place) {
    val c = LocalAppColors.current
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.uiCard().clickable { open = true }.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(place.name, color = c.ink, fontSize = 14.sp)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.ExpandMore, null, tint = c.inkDim, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            AppState.places.forEach { p ->
                val pf = AppState.forecasts[p.id]
                DropdownMenuItem(
                    text = { Text(p.name + (pf?.let { "  ·  " + Fmt(AppState.settings).temp(it.current.temp) } ?: "")) },
                    onClick = { AppState.selectedId = p.id; AppState.save(); open = false },
                )
            }
            DropdownMenuItem(text = { Text("Gestisci località…") }, onClick = { open = false; Nav.page = Page.PLACES })
        }
    }
}

/** Intestazione grande, senza scheda: icona animata, condizione, temperatura; a destra località e dettagli. */
@Composable
private fun Header(place: Place, f: Forecast, fmt: Fmt) {
    val scene = sceneOf(f.current)
    val colors = skyInk(scene, LocalAppColors.current)
    androidx.compose.runtime.CompositionLocalProvider(LocalAppColors provides colors) {
        HeaderContent(place, f, fmt, scene)
    }
}

@Composable
private fun HeaderContent(place: Place, f: Forecast, fmt: Fmt, scene: Scene) {
    val c = LocalAppColors.current
    val cur = f.current
    val today = f.days.firstOrNull()
    val mode = AppState.settings.animations
    val sky = skyOf(cur.code)
    var taps by remember { mutableStateOf(0) }
    val fx = rememberFx(sky, mode, Triple(f.fetchedAt, cur.code, taps))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { taps++ }) {
        WeatherBackdrop(Modifier.matchParentSize(), scene, fx)
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            WeatherIcon(cur.code, cur.isDay, 120.dp, phase = fx.phase, amp = if (mode == "off") 0f else fx.amp)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(conditionText(cur.code, cur.isDay), color = c.ink, fontSize = 22.sp)
                Text(fmt.temp(cur.temp), color = c.ink, fontSize = 72.sp, fontWeight = FontWeight.SemiBold, lineHeight = 76.sp)
                val extra = buildList {
                    val rain = today?.precipSum ?: Double.NaN
                    if (rain.ok() && rain >= 0.1) add("Pioggia oggi ${fmt.rain(rain)}")
                    if (cur.windGusts.ok() && cur.windGusts >= 30) add("Raffiche ${fmt.wind(cur.windGusts)}")
                }
                if (extra.isNotEmpty()) Text(extra.joinToString(" · "), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(place.name, color = c.ink, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                Text("Percepita ${fmt.temp(cur.feels)}", color = c.ink, fontSize = 15.sp)
                Text("Max ${fmt.temp(today?.tMax ?: Double.NaN)} · Min ${fmt.temp(today?.tMin ?: Double.NaN)}", color = c.inkDim, fontSize = 14.sp)
                Text("${f.sourceName} · agg. ${fmt.time(localDateTime(f.fetchedAt))}" + if (AppState.errors[place.id] != null) " · offline" else "", color = c.inkDim, fontSize = 12.sp)
                // la fascia che viene dopo quella in corso
                dayParts(f.hours, 2).getOrNull(1)?.let { next ->
                    Text("${next.kind.title}: ${conditionText(next.code, false).lowercase()}, ${fmt.temp(next.temp)}", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                if (f.confidence >= 0) Text("Affidabilità ${confidenceText(f.confidence).lowercase()}", color = c.inkDim, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    var copied by remember { mutableStateOf(false) }
                    LaunchedEffect(copied) { if (copied) { delay(2000); copied = false } }
                    HeaderButton(if (copied) "Copiato" else "Copia") { copyText(shareText(place, f, fmt)); copied = true }
                    HeaderButton("Ora per ora") { openHourly(place) }
                }
            }
        }
    }
}

@Composable
private fun HeaderButton(text: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Text(text, color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(c.card2.copy(alpha = 0.7f)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}

fun copyText(text: String) {
    try {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    } catch (e: Exception) { Log.w("Appunti: ${e.message}") }
}

// ------------------------------------------------------------------ ore con le schede

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HoursCard(place: Place, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    var tab by remember { mutableStateOf("temp") }
    val hrs = f.hours.take(24)
    val t = gaugeClock()
    Card(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tabs(listOf("temp" to "Temperatura", "wind" to "Vento", "rain" to "Pioggia"), tab) { tab = it }
            Spacer(Modifier.weight(1f))
            Text(hoursSummary(tab, hrs, fmt), color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(12.dp))
            Text("Tutte le ore ›", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { openHourly(place) })
        }
        val hs = rememberScrollState()
        val scope = rememberCoroutineScope()
        Row(verticalAlignment = Alignment.CenterVertically) {
        ScrollArrow(true, hs.value > 0) { scope.launch { hs.animateScrollBy(-400f) } }
        // rotellina del mouse (su e giù) e trascinamento: scorrono le ore in orizzontale
        Row(
            Modifier.weight(1f)
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val d = e.changes.first().scrollDelta
                    scope.launch { hs.scrollBy((d.y + d.x) * 80f) }
                    e.changes.forEach { it.consume() }
                }
                .draggable(rememberDraggableState { delta -> scope.launch { hs.scrollBy(-delta) } }, Orientation.Horizontal)
                .horizontalScroll(hs),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            hrs.forEachIndexed { i, h ->
                HourCell(tab, h, i, f, t, fmt)
                sunEventsIn(f.days, h.time).forEach { SunPill(it, fmt) }
            }
        }
        ScrollArrow(false, hs.value < hs.maxValue) { scope.launch { hs.animateScrollBy(400f) } }
        }
        HorizontalScrollbar(rememberScrollbarAdapter(hs), Modifier.fillMaxWidth().padding(horizontal = 36.dp))
    }
}

@Composable
private fun ScrollArrow(left: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(32.dp)) {
        Icon(if (left) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, if (left) "Ore precedenti" else "Ore successive",
            tint = if (enabled) c.ink else c.outline)
    }
}

// ------------------------------------------------------------------ colonna Domani / 10 giorni

@Composable
private fun DaysCard(place: Place, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val t = gaugeClock()
    val anim = AppState.settings.animations != "off"
    Card(Modifier.fillMaxWidth()) {
        Text("Prossimi ${AppState.settings.daysCount} giorni", color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        val days = f.days.take(AppState.settings.daysCount)
        val lo = days.minOfOrNull { it.tMin } ?: 0.0
        val hi = days.maxOfOrNull { it.tMax } ?: 1.0
        val today = f.localNow.toLocalDate()
        val hourDates = f.hours.map { it.time.toLocalDate() }.toSet()
        days.forEach { d ->
            // colore del tempo previsto; i giorni con le ore aprono l'elenco
            val (bg, ink) = dayColors(d.code, c.dark)
            Row(Modifier.fillMaxWidth().uiCard(bg).clickable(enabled = d.date in hourDates) { openHourly(place, d.date, list = true) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (d.date == today) "Oggi" else shortDay(d.date),
                    color = ink, fontSize = 14.sp, modifier = Modifier.width(52.dp),
                )
                WeatherIcon(d.code, true, 30.dp, phase = t / fxPeriod(skyOf(d.code)), amp = if (anim) 1f else 0f, accent = pillAccent(ink), onLight = isLightPill(bg))
                Column(Modifier.width(56.dp).padding(start = 6.dp)) {
                    fmt.rainShort(d.precipProb, d.precipSum).split(" · ").filter { it.isNotEmpty() }.forEach { Text(it, color = ink, fontSize = 11.sp, maxLines = 1) }
                }
                Text(fmt.temp(d.tMin), color = ink.copy(alpha = 0.85f), fontSize = 13.sp)
                Canvas(Modifier.weight(1f).height(6.dp).padding(horizontal = 6.dp)) {
                    val span = (hi - lo).coerceAtLeast(1.0)
                    drawRoundRect(ink.copy(alpha = 0.2f), cornerRadius = CornerRadius(3f * density))
                    val x0 = ((d.tMin - lo) / span * size.width).toFloat(); val x1 = ((d.tMax - lo) / span * size.width).toFloat()
                    drawRoundRect(ink.copy(alpha = 0.75f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(size.height), size.height), CornerRadius(3f * density))
                }
                Text(fmt.temp(d.tMax), color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ------------------------------------------------------------------ schede dei dettagli (indicatori animati condivisi con Android)

@Composable
private fun Details(items: List<HomeItem>, place: Place, f: Forecast, fmt: Fmt, cols: Int) {
    val air = AppState.air[place.id]
    val cur = f.current
    val next24 = f.hours.take(24).totalRain()
    val maxProb = f.hours.take(24).maxRainProb()
    val uv = if (cur.uv.ok()) cur.uv else f.days.firstOrNull()?.uvMax ?: Double.NaN
    val all: Map<HomeItem, @Composable (Modifier) -> Unit> = mapOf(
        HomeItem.WIND to { m -> Detail(m, "Vento", fmt.windParts(cur.windSpeed).let { "${it.first} ${it.second}" }, if (cur.windDir.ok()) "Da ${windDirLong(cur.windDir)}" else "",
            if (cur.windGusts.ok()) "Raffiche ${fmt.wind(cur.windGusts)}" else "") { WindCompass(Modifier.size(70.dp), cur.windDir, cur.windSpeed) } },
        HomeItem.HUMIDITY to { m -> Detail(m, "Umidità", if (cur.humidity.ok()) "${cur.humidity.roundToInt()}%" else "—",
            humidityText(cur.humidity),
            "Rugiada ${fmt.temp(cur.dewPoint)}") { HumidityGauge(Modifier.width(18.dp).height(84.dp), (cur.humidity.orZero() / 100).toFloat()) } },
        HomeItem.RAIN to { m -> Detail(m, "Pioggia", fmt.rain(next24), "prossime 24 ore", maxProb?.let { "Probabilità max ${it.roundToInt()}%" } ?: "") {
            RainBeaker(Modifier.width(64.dp).height(88.dp), next24, cur.precip.ok() && cur.precip > 0.05) } },
        HomeItem.PRESSURE to { m -> Detail(m, "Pressione", fmt.pressure(cur.pressure),
            pressureText(cur.pressure), "al livello del mare") {
            VerticalScale(Modifier.width(26.dp).height(84.dp), (((if (cur.pressure.ok()) cur.pressure else 1013.0) - 970) / 70).toFloat(),
                listOf(Color(0xFF5C6BC0), Color(0xFF42A5F5), Color(0xFF66BB6A), Color(0xFFFFCA28), Color(0xFFFF7043))) } },
        HomeItem.UV to { m -> Detail(m, "Indice UV", if (uv.ok()) "${uv.roundToInt()}" else "—", uvText(uv), f.days.firstOrNull()?.uvMax?.takeIf { it.ok() }?.let { "Max oggi ${it.roundToInt()}" } ?: "") {
            VerticalScale(Modifier.width(26.dp).height(84.dp), (uv.orZero() / 11).toFloat(),
                listOf(Color(0xFF4CAF50), Color(0xFFFFEB3B), Color(0xFFFF9800), Color(0xFFE53935), Color(0xFF8E24AA))) } },
        HomeItem.AIR to { m -> Card(m.height(150.dp), "Qualità dell'aria", metricColor("Qualità dell'aria")) {
            val c = LocalAppColors.current
            Text("${air?.aqi?.takeIf { it.ok() }?.roundToInt() ?: "—"}  ${aqiText(air?.aqi ?: Double.NaN)}", color = c.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            AqiBar(Modifier.fillMaxWidth().height(14.dp), air?.aqi ?: Double.NaN)
            if (air != null && air.pm25.ok()) Text("PM2,5 ${air.pm25.roundToInt()} · PM10 ${air.pm10.roundToInt()} µg/m³", color = c.inkDim, fontSize = 12.sp)
        } },
        HomeItem.SUN to { m -> SunCard(m, f, fmt) },
        HomeItem.VISIBILITY to { m -> Detail(m, "Visibilità", fmt.visibility(cur.visibility),
            visibilityText(cur.visibility), "") { VisibilityGauge(Modifier.width(54.dp).height(84.dp), cur.visibility) } },
        HomeItem.MOON to { m -> MoonCard(m, f) },
        HomeItem.POLLEN to { m ->
            val top = AppState.pollen[place.id]?.top()
            Detail(m, "Polline", top?.first ?: "—", pollenText(top?.second ?: Double.NaN), top?.let { "${it.second.roundToInt()} granuli/m³" } ?: "") { PollenGauge(Modifier.width(54.dp).height(84.dp), top?.second ?: Double.NaN) }
        },
        HomeItem.SEA to { m ->
            val sea = AppState.marine[place.id]
            val h = sea?.waveHeight ?: Double.NaN
            Detail(m, "Mare", if (h.ok()) String.format(Locale.ITALY, "%.1f m", h) else "—", seaState(h),
                if (sea != null && sea.seaTemp.ok()) "Acqua ${fmt.temp(sea.seaTemp)}" + (if (sea.wavePeriod.ok()) " · onda ${sea.wavePeriod.roundToInt()} s" else "") else "") { SeaGauge(Modifier.width(54.dp).height(84.dp), h) }
        },
        HomeItem.CONFIDENCE to { m ->
            Detail(m, "Affidabilità", confidenceText(f.confidence),
                confidenceDetail(f.confidence),
                if (f.spread.ok()) "Scarto medio ${String.format(Locale.ITALY, "%.1f", f.spread)}°" else "") { ConfidenceGauge(Modifier.width(54.dp).height(84.dp), f.confidence) }
        },
    )
    val cards = items.mapNotNull { all[it] }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { card -> card(Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Detail(m: Modifier, title: String, big: String, sub1: String, sub2: String, gauge: @Composable () -> Unit) {
    val c = LocalAppColors.current
    Card(m.height(150.dp), title, metricColor(title)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(big, color = c.ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                if (sub1.isNotBlank()) Text(sub1, color = c.inkDim, fontSize = 13.sp)
                if (sub2.isNotBlank()) Text(sub2, color = c.inkDim, fontSize = 12.sp)
            }
            gauge()
        }
    }
}

@Composable
private fun SunCard(m: Modifier, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val today = f.days.firstOrNull()
    val sr = today?.sunrise; val ss = today?.sunset
    val sun = sunPosition(sr, ss, f.nowThere())
    val night = sun.night
    val g = rememberGrow(sun.progress)
    val t = gaugeClock()
    Card(m.height(150.dp), "Alba e tramonto", if (night) Color(0xFF5562C4) else Color(0xFFFFA62E)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("↑ ${fmt.time(sr)}", color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("↓ ${fmt.time(ss)}", color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Canvas(Modifier.width(110.dp).height(84.dp)) {
                val w = size.width; val h = size.height; val base = h * 0.6f; val r = w * 0.42f
                val cx = w / 2
                drawLine(c.outline, Offset(0f, base), Offset(w, base), 1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                drawArc(c.inkDim.copy(alpha = 0.6f), 180f, 180f, false, Offset(cx - r, base - r), Size(2 * r, 2 * r), style = Stroke(1.5f * density))
                drawArc(c.inkDim.copy(alpha = 0.35f), 0f, 180f, false, Offset(cx - r, base - r * 0.55f), Size(2 * r, r * 1.1f),
                    style = Stroke(1.5f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 5f))))
                if (!night) {
                    val a = Math.PI * (1 - g)
                    val p = Offset(cx + r * kotlin.math.cos(a).toFloat(), base - r * kotlin.math.sin(a).toFloat())
                    drawCircle(Color(0xFFFFC64A).copy(alpha = 0.25f), (11 + kotlin.math.sin(t * 2f) * 1.5f) * density, p)
                    drawCircle(Color(0xFFFFC64A), 7 * density, p)
                } else {
                    val a = Math.PI * g
                    val p = Offset(cx + r * kotlin.math.cos(a).toFloat(), base + r * 0.55f * kotlin.math.sin(a).toFloat())
                    drawCircle(Color(0xFFE9E3C8), 6 * density, p)
                    drawCircle(c.card, 5 * density, p + Offset(3 * density, -2 * density))
                }
            }
        }
    }
}

@Composable
private fun MoonCard(m: Modifier, f: Forecast) {
    val c = LocalAppColors.current
    val mi = moonInfo(f.localNow.toLocalDate())
    Card(m.height(150.dp), "Luna", metricColor("Luna")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(mi.name, color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Illuminata al ${(mi.illumination * 100).roundToInt()}%", color = c.inkDim, fontSize = 13.sp)
            }
            MoonDrawing(mi, Modifier.size(56.dp))
        }
    }
}

// ------------------------------------------------------------------ pagina "Ora per ora"

@Composable
fun HourlyPage() {
    val c = LocalAppColors.current
    val place = AppState.places.firstOrNull { it.id == HourlyNav.placeId } ?: AppState.selected()
    Column(Modifier.fillMaxSize()) {
        PageHeader(if (place != null) "Ora per ora · ${place.name}" else "Ora per ora") {
            Text("Torna al meteo", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable { Nav.page = Page.METEO }.padding(8.dp))
        }
        HourlyContent(place?.let { AppState.forecasts[it.id] })
    }
}
