package com.marco.mlmeteo

import androidx.compose.foundation.Canvas
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun HomeScreen(onAskGps: () -> Unit) {
    val c = LocalAppColors.current
    val places = AppState.places
    Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        if (places.isEmpty()) {
            EmptyHome(onAskGps)
            return@Column
        }
        val pager = rememberPagerState(initialPage = Nav.page.coerceIn(0, places.size - 1)) { places.size }
        LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { Nav.page = it } }
        TopBar()
        if (places.size > 1) Dots(places.size, pager.currentPage)
        BackHandler(enabled = HomeEdit.editing) { HomeEdit.editing = false }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1, userScrollEnabled = !HomeEdit.editing) { i ->
            places.getOrNull(i)?.let { PlacePage(it) }
        }
    }
}

@Composable
private fun EmptyHome(onAskGps: () -> Unit) {
    val c = LocalAppColors.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WeatherIcon(2, true, 120.dp)
        Spacer(Modifier.height(16.dp))
        Text("Benvenuto in MLMeteo", color = c.ink, fontSize = 24.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(
            if (AppState.gpsStatus.isNotBlank()) AppState.gpsStatus else "Usa la posizione del telefono o aggiungi una città.",
            color = c.inkDim, fontSize = 15.sp, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = {
            if (!AppState.settings.useGps) AppState.update { it.copy(useGps = true) }
            if (AppState.hasLocationPermission(AppState.app)) AppState.locate() else onAskGps()
        }) {
            Icon(Icons.Filled.MyLocation, contentDescription = null)
            Gap(8)
            Text("Usa la mia posizione")
        }
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = { Nav.go(Screen.PLACES) }) { Text("Aggiungi una città") }
    }
}

@Composable
private fun TopBar() {
    val c = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("MLMeteo", color = c.ink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        RoundButton(Icons.Filled.Settings, "Impostazioni") { Nav.go(Screen.SETTINGS) }
    }
}

@Composable
fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(c.card).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = c.ink) }
}

@Composable
private fun Dots(n: Int, sel: Int) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.Center) {
        repeat(n) { i ->
            Box(
                Modifier.padding(horizontal = 3.dp).size(width = if (i == sel) 18.dp else 6.dp, height = 6.dp)
                    .clip(CircleShape).background(if (i == sel) c.accent else c.outline)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlacePage(place: Place) {
    val c = LocalAppColors.current
    // comparsa morbida del contenuto (dissolvenza + leggero scorrimento verso l'alto)
    val appear = remember(place.id) { androidx.compose.animation.core.Animatable(if (AppState.settings.animations == "off") 1f else 0f) }
    LaunchedEffect(place.id) { appear.animateTo(1f, tween(450)) }
    val s = AppState.settings
    val f = AppState.forecasts[place.id]
    val err = AppState.errors[place.id]
    val loading = AppState.loading[place.id] == true
    LaunchedEffect(place.id) { AppState.refreshIfOld(place) }
    PullToRefreshBox(isRefreshing = loading && f != null, onRefresh = { AppState.refresh(place) }, modifier = Modifier.fillMaxSize()) {
        if (f == null) {
            if (err == null || loading) {
                HomeSkeleton()
                return@PullToRefreshBox
            }
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Impossibile scaricare i dati", color = c.ink, fontSize = 18.sp)
                Text(err, color = c.inkDim, fontSize = 14.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { AppState.refresh(place) }) { Text("Riprova") }
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = { Nav.go(Screen.SOURCES) }) { Text("Cambia fonte") }
            }
            return@PullToRefreshBox
        }
        val fmt = Fmt(s)
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        // scorrimento automatico mentre si trascina un pannello vicino ai bordi
        LaunchedEffect(HomeEdit.dragId, place.id) {
            if (HomeEdit.dragId == null || HomeEdit.dragPlace != place.id) return@LaunchedEffect
            val edge = with(density) { 90.dp.toPx() }
            while (HomeEdit.dragId != null) {
                val vp = HomeEdit.viewport
                val y = HomeEdit.finger.y
                val dy = when {
                    y < vp.top + edge -> -((vp.top + edge - y) / edge * 22f).coerceIn(4f, 22f)
                    y > vp.bottom - edge -> ((y - (vp.bottom - edge)) / edge * 22f).coerceIn(4f, 22f)
                    else -> 0f
                }
                if (dy != 0f) { scroll.scrollBy(dy); HomeEdit.retarget() }
                kotlinx.coroutines.delay(16)
            }
        }
        Column(
            Modifier.fillMaxSize().onGloballyPositioned { HomeEdit.viewport = it.boundsInRoot() }
                .graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 28.dp.toPx() }
                .verticalScroll(scroll).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(2.dp))
            if (HomeEdit.editing) EditBar()
            val items = s.orderedItems().filter { s.visible(it) }
                .filter { it != HomeItem.POLLEN || HomeEdit.editing || AppState.pollen[place.id] != null }
                .filter { it != HomeItem.SEA || HomeEdit.editing || AppState.marine[place.id] != null }
                .filter { it != HomeItem.CONFIDENCE || HomeEdit.editing || f.confidence >= 0 }
                .filter { it != HomeItem.TIMELINE || HomeEdit.editing || timelineDay(f) != null }
                .filter { it != HomeItem.TREND || HomeEdit.editing || trendOf(f.days, f.localNow.toLocalDate()) != null }
                .filter { it != HomeItem.ALERTS || HomeEdit.editing || !AppState.alerts[place.id].isNullOrEmpty() || AlertsRepo.status[place.id]?.failed?.isNotEmpty() == true }
            val block: @Composable (HomeItem) -> Unit = { item ->
                when (item) {
                    HomeItem.ALERTS -> AlertsBanner(place)
                    HomeItem.MAIN -> MainCard(place, f, fmt, err)
                    HomeItem.DAYPARTS -> DayPartsCard(f, fmt)
                    HomeItem.TIMELINE -> TimelineCard(place, f, fmt)
                    HomeItem.TREND -> TrendCard(f)
                    HomeItem.SOURCE -> SourceLine(f)
                    HomeItem.HOURS -> HoursCard(place, f, fmt)
                    HomeItem.GRAPH -> GraphCard(f, fmt)
                    HomeItem.RAINCHART -> RainChartCard(f, fmt)
                    HomeItem.DAYS -> DaysCard(place, f, fmt, s.daysCount)
                    HomeItem.RADAR -> RadarPreviewCard(place)
                    HomeItem.SUN -> SunCard(f, fmt)
                    else -> SmallCard(item, place, f, fmt)
                }
            }
            var i = 0
            while (i < items.size) {
                val item = items[i]
                if (item.small) {
                    val next = items.getOrNull(i + 1)?.takeIf { n -> n.small }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f)) { Panel(place.id, item) { block(item) } }
                        Box(Modifier.weight(1f)) { if (next != null) Panel(place.id, next) { block(next) } }
                    }
                    i += if (next != null) 2 else 1
                } else {
                    Panel(place.id, item) { block(item) }
                    i++
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

// ------------------------------------------------------------------ caricamento

/** Segnaposto con la forma della Home mentre arrivano i primi dati (al posto del cerchio che gira). */
@Composable
private fun HomeSkeleton() {
    val c = LocalAppColors.current
    val a by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 0.35f, targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeletonAlpha",
    )
    val col = c.card2.copy(alpha = a)
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(28.dp)).background(col))
        Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(20.dp)).background(col))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(152.dp).clip(RoundedCornerShape(20.dp)).background(col))
            Box(Modifier.weight(1f).height(152.dp).clip(RoundedCornerShape(20.dp)).background(col))
        }
        Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(20.dp)).background(col))
    }
}

// ------------------------------------------------------------------ card principali

@Composable
private fun MainCard(place: Place, f: Forecast, fmt: Fmt, err: String?) {
    val c = LocalAppColors.current
    val cur = f.current
    val today = f.days.firstOrNull()
    val mode = AppState.settings.animations
    val sky = skyOf(cur.code)
    var taps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val fx = rememberFx(sky, mode, Triple(f.fetchedAt, cur.code, taps))
    // la temperatura sale fino al valore (apertura e aggiornamenti)
    val tTarget = if (cur.temp.ok()) fmt.tempValue(cur.temp).toFloat() else 0f
    val tAnim = remember { androidx.compose.animation.core.Animatable(tTarget - 8f) }
    LaunchedEffect(tTarget, mode) { if (mode == "off") tAnim.snapTo(tTarget) else tAnim.animateTo(tTarget, tween(900)) }
    // ombra morbida: il testo resta leggibile sopra l'effetto
    val shadow = androidx.compose.ui.graphics.Shadow(
        if (c.dark) Color.Black.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.8f),
        androidx.compose.ui.geometry.Offset(0f, 1.5f), 10f,
    )
    Box(
        Modifier.fillMaxWidth().uiCard()
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { if (mode != "off") taps++ },
    ) {
        WeatherBackdrop(Modifier.matchParentSize(), sky, cur.isDay, cur.precip, fx, animate = mode == "always" || mode == "once")
        // velo leggero dietro al testo
        Box(Modifier.matchParentSize().background(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(Color.Transparent, c.card.copy(alpha = 0.35f), c.card.copy(alpha = 0.15f)),
            ),
        ))
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val textShadow = androidx.compose.ui.text.TextStyle(shadow = shadow)
            // località, ricerca e condivisione
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { Nav.go(Screen.PLACES) }) {
                    Icon(
                        if (place.gps) Icons.Filled.Navigation else Icons.Filled.Place,
                        contentDescription = if (place.gps) "Posizione attuale" else "Località",
                        tint = c.ink, modifier = Modifier.padding(top = 5.dp).size(22.dp),
                    )
                    Gap(6)
                    Column {
                        Text(place.name, color = c.ink, fontSize = 25.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = textShadow)
                        if (place.region.isNotBlank()) Text(place.region, color = c.inkDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Gap(8)
                RoundButton(Icons.Filled.Search, "Cerca località") { Nav.go(Screen.PLACES) }
                Gap(8)
                RoundButton(Icons.Filled.Share, "Condividi") { shareWeather(place, f, fmt) }
            }
            val date = f.localNow.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALY))
            Text(
                "Oggi  $date", color = c.bg, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(c.ink).padding(horizontal = 16.dp, vertical = 7.dp),
            )
            Text("ADESSO · " + conditionText(cur.code, cur.isDay).uppercase(Locale.ITALY), color = c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Bold, style = textShadow)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (cur.temp.ok()) "${tAnim.value.roundToInt()}°" else "—", color = c.ink, fontSize = 96.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 100.sp, style = textShadow)
                Gap(12)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("MAX ${fmt.temp(today?.tMax ?: Double.NaN)}", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("MIN ${fmt.temp(today?.tMin ?: Double.NaN)}", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                WeatherIcon(cur.code, cur.isDay, 96.dp, phase = fx.phase, amp = if (mode == "off") 0f else fx.amp)
            }
            val minutes = ((System.currentTimeMillis() - f.fetchedAt) / 60_000).coerceAtLeast(0)
            val ago = when {
                minutes < 1 -> "aggiornato ora"
                minutes < 60 -> "aggiornato $minutes min fa"
                else -> "aggiornato alle " + fmt.time(java.time.Instant.ofEpochMilli(f.fetchedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime())
            }
            Text("percepita ${fmt.temp(cur.feels)} · $ago" + if (err != null) " · offline" else "", color = c.inkDim, fontSize = 14.sp, style = textShadow)
            val extra = buildList {
                val rain = today?.precipSum ?: Double.NaN
                if (rain.ok() && rain >= 0.1) add("Pioggia oggi ${fmt.rain(rain)}")
                if (cur.windGusts.ok() && cur.windGusts >= 30) add("Raffiche ${fmt.wind(cur.windGusts)}")
            }
            if (extra.isNotEmpty()) Text(extra.joinToString(" · "), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, style = textShadow)
            // la fascia che viene dopo quella in corso
            dayParts(f.hours, 2).getOrNull(1)?.let { next ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card2.copy(alpha = 0.7f)).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WeatherIcon(next.code, next.kind != PartKind.NIGHT && next.kind != PartKind.EVENING, 36.dp)
                    Gap(14)
                    Column(Modifier.weight(1f)) {
                        Text(next.kind.title.uppercase(Locale.ITALY), color = c.inkDim, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(conditionText(next.code, false), color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    val arrow = if (!next.temp.ok() || !cur.temp.ok()) "" else if (next.temp < cur.temp - 0.5) " ↓" else if (next.temp > cur.temp + 0.5) " ↑" else ""
                    Text(fmt.temp(next.temp) + arrow, color = c.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (f.confidence >= 0) {
                    Row(
                        Modifier.clip(RoundedCornerShape(18.dp)).background(c.card2.copy(alpha = 0.7f)).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val dot = when (f.confidence) { 2 -> Color(0xFF2E9E4F); 1 -> Color(0xFFE0A100); else -> Color(0xFFD9453B) }
                        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
                        Gap(8)
                        Text("Affidabilità ${confidenceText(f.confidence).lowercase(Locale.ITALY)}", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "Ora per ora", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(c.card2.copy(alpha = 0.7f))
                        .clickable { openHourly(place) }.padding(horizontal = 18.dp, vertical = 11.dp),
                )
            }
        }
    }
}

@Composable
private fun SourceLine(f: Forecast) {
    val c = LocalAppColors.current
    val radar = RadarSource.byId(AppState.settings.radarId)
    Text(
        "Dati meteo: ${f.sourceName} (via Open-Meteo / api.met.no) · Radar: ${radar.title.substringBefore(" (")} · Aria: Copernicus CAMS",
        color = c.inkDim, fontSize = 12.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().uiCard().clickable { Nav.go(Screen.SOURCES) }.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun CardTitle(text: String) {
    Text(text, color = LocalAppColors.current.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
}

/** Orologio per le icone animate delle ore e dei giorni (secondi). 0 se le animazioni sono spente. */
@Composable
private fun iconClock(): Float {
    if (AppState.settings.animations == "off") return 0f
    val tr = androidx.compose.animation.core.rememberInfiniteTransition(label = "icone")
    val t by tr.animateFloat(
        0f, 3600f,
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(3_600_000, easing = androidx.compose.animation.core.LinearEasing),
        ),
        label = "t",
    )
    return t
}

/** Azzurro dei millimetri di pioggia. */
private val RainBlue = Color(0xFF6CB8FF)

/** Pillola verticale usata da "Prossime ore" e "Prossimi giorni". */
@Composable
private fun ForecastPill(label: String, code: Int, isDay: Boolean, temp: String, prob: Double, mm: Double, first: Boolean, t: Float, fmt: Fmt) {
    val c = LocalAppColors.current
    val on = AppState.settings.animations != "off"
    Column(
        Modifier.width(58.dp).clip(RoundedCornerShape(18.dp))
            .background(if (first) c.accentContainer else Color.Transparent).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = if (first) c.onAccentContainer else c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        WeatherIcon(code, isDay, 32.dp, phase = if (on) t / fxPeriod(skyOf(code)) else 0f, amp = if (on) 1f else 0f)
        Text(temp, color = if (first) c.onAccentContainer else c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(if (prob.ok() && prob >= 1) "${prob.roundToInt()}%" else " ", color = if (first) c.onAccentContainer else c.accent,
            fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        // i mm si vedono sempre quando c'è una probabilità di pioggia (anche 0 mm)
        val showMm = (mm.ok() && mm >= 0.05) || (prob.ok() && prob >= 1)
        Text(if (showMm) fmt.rain(if (mm.ok()) mm else 0.0) else " ", color = RainBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun HoursCard(place: Place, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val t = iconClock()
    var tab by remember { mutableStateOf("temp") }
    val hrs = f.hours.take(24)
    Column(Modifier.fillMaxWidth().uiCard().padding(vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CardTitle("Prossime ore")
            Spacer(Modifier.weight(1f))
            Text(
                "● Radar", color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(c.card2).clickable { Nav.go(Screen.RADAR) }.padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Gap(6)
            Text(
                "Tutte le ore ›", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable { openHourly(place) }.padding(horizontal = 6.dp, vertical = 8.dp),
            )
        }
        // riepilogo che cambia con la scheda
        val head = when (tab) {
            "wind" -> hrs.mapNotNull { h -> h.gust.takeIf { it.ok() } ?: h.wind.takeIf { it.ok() } }.maxOrNull()?.let { "Raffica max ${fmt.wind(it)}" } ?: ""
            "rain" -> "Totale ${fmt.rain(hrs.sumOf { if (it.precip.ok()) it.precip else 0.0 })}"
            else -> ""
        }
        if (head.isNotEmpty()) Text(head, color = c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 18.dp, bottom = 8.dp))
        // schede Temperatura / Vento / Pioggia
        Row(Modifier.padding(start = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("temp" to "Temperatura", "wind" to "Vento", "rain" to "Pioggia").forEach { (k, label) ->
                val sel = k == tab
                Text(
                    label, color = if (sel) c.onAccentContainer else c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (sel) c.accentContainer else c.card2)
                        .clickable { tab = k }.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        ) {
            itemsIndexed(hrs) { i, h ->
                val first = i == 0
                val label = if (first) "Ora" else fmt.hourLabel(h.time)
                when (tab) {
                    "wind" -> WindPill(label, h, first, t + i, fmt)
                    "rain" -> RainPill(label, h, first, fmt)
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ForecastPill(label, h.code, h.isDay, fmt.temp(if (first) f.current.temp else h.temp), h.precipProb, h.precip, first, t, fmt)
                        sunEventsIn(f.days, h.time).forEach { SunPill(it, fmt) }
                    }
                }
            }
        }
    }
}

/** Pillola del vento: freccia della direzione (verso dove soffia), velocità e raffiche. */
@Composable
private fun WindPill(label: String, h: Hour, first: Boolean, t: Float, fmt: Fmt) {
    val c = LocalAppColors.current
    val ink = if (first) c.onAccentContainer else c.ink
    Column(
        Modifier.width(62.dp).clip(RoundedCornerShape(31.dp))
            .background(if (first) c.accentContainer else c.card2).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = if (first) ink else c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            if (h.windDir.ok()) Canvas(Modifier.size(24.dp).rotate((h.windDir + 180).toFloat() + kotlin.math.sin(t * 2) * 3f)) {
                val p = Path().apply {
                    moveTo(size.width / 2, 0f); lineTo(size.width * 0.9f, size.height); lineTo(size.width / 2, size.height * 0.72f)
                    lineTo(size.width * 0.1f, size.height); close()
                }
                drawPath(p, Color(0xFFEF9F27))
            }
        }
        Text(if (h.wind.ok()) fmt.windParts(h.wind).first else "—", color = ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(if (h.windDir.ok()) "da ${windDirText(h.windDir)}" else " ", color = if (first) ink else c.inkDim, fontSize = 11.sp, maxLines = 1)
        Text(if (h.gust.ok()) "raff. ${fmt.windParts(h.gust).first}" else " ", color = if (first) ink else c.inkDim, fontSize = 11.sp, maxLines = 1)
    }
}

/** Pillola della pioggia: probabilità, colonnina che si riempie e millimetri. */
@Composable
private fun RainPill(label: String, h: Hour, first: Boolean, fmt: Fmt) {
    val c = LocalAppColors.current
    val ink = if (first) c.onAccentContainer else c.ink
    val mm = if (h.precip.ok()) h.precip else 0.0
    val fill by androidx.compose.animation.core.animateFloatAsState((mm / 5.0).toFloat().coerceIn(0f, 1f), androidx.compose.animation.core.tween(700), label = "mm")
    Column(
        Modifier.width(62.dp).clip(RoundedCornerShape(31.dp))
            .background(if (first) c.accentContainer else c.card2).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(label, color = if (first) ink else c.inkDim, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(if (h.precipProb.ok()) "${h.precipProb.roundToInt()}%" else "—", color = if (first) ink else c.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.width(12.dp).height(38.dp).clip(RoundedCornerShape(6.dp)).background(c.outline), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height((38 * fill).dp).background(Color(0xFF1E88E5)))
        }
        Text(fmt.rain(mm), color = RainBlue, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun GraphCard(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val hours = f.hours.take(25)
    if (hours.size < 2) return
    val temps = hours.map { fmt.tempValue(it.temp) }
    val lo = temps.filter { it.ok() }.minOrNull() ?: 0.0
    val hi = temps.filter { it.ok() }.maxOrNull() ?: 1.0
    // ora toccata o trascinata (resta fino al prossimo tocco)
    var sel by remember(f.fetchedAt) { mutableStateOf<Int?>(null) }
    val touch = if (HomeEdit.editing) Modifier else Modifier.pointerInput(temps.size) {
        fun idx(x: Float) = (x / size.width * (temps.size - 1)).roundToInt().coerceIn(0, temps.size - 1)
        detectHorizontalDragGestures(onDragStart = { o -> sel = idx(o.x) }) { change, _ ->
            change.consume(); sel = idx(change.position.x)
        }
    }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardTitle("Temperatura nelle prossime 24 ore") }
            val i = sel
            if (i != null) Text("${if (i == 0) "Ora" else fmt.hourLabel(hours[i].time)} · ${fmt.temp(hours[i].temp)}", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            else Text("scorri per i valori", color = c.inkDim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Column(Modifier.height(100.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text("${hi.roundToInt()}°", color = c.inkDim, fontSize = 12.sp)
                Text("${lo.roundToInt()}°", color = c.inkDim, fontSize = 12.sp)
            }
            Gap(8)
            Canvas(Modifier.weight(1f).height(100.dp).then(touch)) {
                val range = (hi - lo).coerceAtLeast(1.0)
                val dx = size.width / (temps.size - 1)
                // punti della curva (un valore mancante ripete l'ultimo valido)
                var last = (lo + hi) / 2
                val pts = temps.mapIndexed { i, t ->
                    if (t.ok()) last = t
                    Offset(i * dx, (size.height - 8.dp.toPx()) * (1 - ((last - lo) / range)).toFloat() + 4.dp.toPx())
                }
                val line = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) {
                        val a = pts[i - 1]; val b = pts[i]
                        val mx = (a.x + b.x) / 2
                        cubicTo(mx, a.y, mx, b.y, b.x, b.y)
                    }
                }
                val area = Path().apply {
                    addPath(line)
                    lineTo(pts.last().x, size.height); lineTo(pts[0].x, size.height); close()
                }
                drawLine(c.outline, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
                drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(c.accent.copy(alpha = 0.30f), Color.Transparent)))
                drawPath(line, c.accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                // adesso
                drawCircle(c.accent.copy(alpha = 0.3f), 8.dp.toPx(), pts[0])
                drawCircle(c.accent, 4.dp.toPx(), pts[0])
                sel?.let { i ->
                    val p = pts[i]
                    drawLine(c.ink.copy(alpha = 0.4f), Offset(p.x, 0f), Offset(p.x, size.height), 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                    drawCircle(c.accent, 7.dp.toPx(), p)
                    drawCircle(Color.White, 3.dp.toPx(), p)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = 30.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0, 6, 12, 18, 24).forEach { idx ->
                Text(if (idx == 0) "Ora" else hours.getOrNull(idx)?.let { fmt.hourLabel(it.time) } ?: "", color = c.inkDim, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RadarPreviewCard(place: Place) {
    val c = LocalAppColors.current
    Column(
        Modifier.fillMaxWidth().uiCard().clickable { Nav.go(Screen.RADAR) },
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Map, contentDescription = null, tint = c.accent)
            Gap(8)
            CardTitle("Radar")
            Spacer(Modifier.weight(1f))
            Text("Apri ›", color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(c.card2).padding(horizontal = 14.dp, vertical = 8.dp))
        }
        Box(Modifier.fillMaxWidth().height(180.dp).padding(start = 12.dp, end = 12.dp, bottom = 12.dp).clip(RoundedCornerShape(18.dp))) {
            RadarPreview(place)
        }
    }
}

// ------------------------------------------------------------------ card piccole

/** Colore di ogni card piccola, riconosciuta dal titolo. */
private fun metricColor(title: String): Color = when {
    title.startsWith("Umid") -> Color(0xFF29A9E0)
    title.startsWith("Vento") -> Color(0xFF2FB59A)
    title.startsWith("Pioggia") -> Color(0xFF3D7BE0)
    title.contains("UV") -> Color(0xFFFF9D2E)
    title.startsWith("Pression") -> Color(0xFF9B6FD6)
    title.startsWith("Visib") -> Color(0xFF8294B8)
    title.contains("aria") -> Color(0xFF55B867)
    title.startsWith("Luna") -> Color(0xFF6672D8)
    title.startsWith("Pollin") -> Color(0xFFA8B83C)
    title.startsWith("Mare") -> Color(0xFF1596B8)
    else -> Color(0xFF6F7FA8)
}

/** Sfumatura leggera dall'alto, sopra il colore della scheda. */
private fun tintBrush(color: Color, dark: Boolean) = androidx.compose.ui.graphics.Brush.verticalGradient(
    listOf(color.copy(alpha = if (dark) 0.34f else 0.28f), color.copy(alpha = 0.06f)),
)

@Composable
private fun Small(title: String, content: @Composable () -> Unit) {
    val c = LocalAppColors.current
    Column(
        Modifier.fillMaxWidth().height(152.dp).uiCard().background(tintBrush(metricColor(title), c.dark)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title.uppercase(Locale.ITALY), color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
private fun Big(text: String, unit: String = "") {
    val c = LocalAppColors.current
    Row(verticalAlignment = Alignment.Bottom) {
        Text(text, color = c.ink, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
        if (unit.isNotBlank()) {
            Gap(6)
            Text(unit, color = c.inkDim, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

@Composable
private fun Sub(text: String) = Text(text, color = LocalAppColors.current.inkDim, fontSize = 13.sp, maxLines = 2)

@Composable
private fun Segments(fraction: Float, color: Color) {
    val c = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(5) { i ->
            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (fraction * 5 > i) color else c.outline))
        }
    }
}

@Composable
private fun SmallCard(item: HomeItem, place: Place, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val cur = f.current
    when (item) {
        HomeItem.HUMIDITY -> Small("Umidità") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Big(if (cur.humidity.ok()) "${cur.humidity.roundToInt()}%" else "—")
                    Sub(when { !cur.humidity.ok() -> ""; cur.humidity < 30 -> "Secca"; cur.humidity < 60 -> "Normale"; cur.humidity < 85 -> "Umida"; else -> "Molto umida" })
                    Sub("Rugiada ${fmt.temp(cur.dewPoint)}")
                }
                HumidityGauge(Modifier.width(18.dp).height(84.dp), ((if (cur.humidity.ok()) cur.humidity else 0.0) / 100.0).toFloat())
            }
        }
        HomeItem.WIND -> Small("Vento") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val (v, u) = fmt.windParts(cur.windSpeed)
                    Big(v, u)
                    Sub(if (cur.windDir.ok()) "Da ${windDirLong(cur.windDir)}" else "")
                    if (cur.windGusts.ok()) Sub("Raffiche ${fmt.wind(cur.windGusts)}")
                }
                WindCompass(Modifier.size(64.dp), cur.windDir, cur.windSpeed)
            }
        }
        HomeItem.RAIN -> Small("Pioggia") {
            val next24 = f.hours.take(24).map { it.precip }.filter { it.ok() }.sum()
            val prob = f.hours.take(24).mapNotNull { h -> h.precipProb.takeIf { it.ok() } }.maxOrNull() ?: Double.NaN
            val now = f.hours.firstOrNull()
            val raining = (cur.precip.ok() && cur.precip > 0.05) || (now != null && now.precip.ok() && now.precip > 0.05)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val (v, u) = fmt.rain(next24).let { r -> r.substringBefore(' ') to r.substringAfter(' ', "") }
                    Big(v, u)
                    Sub("nelle prossime 24 ore")
                    if (prob.ok()) Sub("Probabilità max ${prob.roundToInt()}%")
                }
                RainBeaker(Modifier.width(62.dp).height(88.dp), next24, raining)
            }
        }
        HomeItem.UV -> Small("Indice UV") {
            val uv = if (cur.uv.ok()) cur.uv else f.days.firstOrNull()?.uvMax ?: Double.NaN
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Big(if (uv.ok()) "${uv.roundToInt()}" else "—")
                    Sub(uvText(uv))
                    f.days.firstOrNull()?.uvMax?.takeIf { it.ok() }?.let { Sub("Max oggi ${it.roundToInt()}") }
                }
                VerticalScale(Modifier.width(26.dp).height(84.dp), ((if (uv.ok()) uv else 0.0) / 11.0).toFloat(),
                    listOf(Color(0xFF4CAF50), Color(0xFFFFEB3B), Color(0xFFFF9800), Color(0xFFE53935), Color(0xFF8E24AA)))
            }
        }
        HomeItem.PRESSURE -> Small("Pressione") {
            val (v, u) = fmt.pressure(cur.pressure).let { p -> p.substringBefore(' ') to p.substringAfter(' ', "") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Big(v, u)
                    Sub(when { !cur.pressure.ok() -> ""; cur.pressure < 1000 -> "Bassa"; cur.pressure > 1025 -> "Alta"; else -> "Normale" })
                    Sub("al livello del mare")
                }
                VerticalScale(Modifier.width(26.dp).height(84.dp), (((if (cur.pressure.ok()) cur.pressure else 1013.0) - 970.0) / 70.0).toFloat(),
                    listOf(Color(0xFF5C6BC0), Color(0xFF42A5F5), Color(0xFF66BB6A), Color(0xFFFFCA28), Color(0xFFFF7043)))
            }
        }
        HomeItem.VISIBILITY -> Small("Visibilità") {
            Big(fmt.visibility(cur.visibility))
            Sub(
                when {
                    !cur.visibility.ok() -> ""
                    cur.visibility < 1000 -> "Nebbia fitta"
                    cur.visibility < 5000 -> "Foschia"
                    cur.visibility < 20000 -> "Buona"
                    else -> "Ottima"
                }
            )
        }
        HomeItem.AIR -> Small("Qualità dell'aria") {
            val a = AppState.air[place.id]
            Big(a?.aqi?.takeIf { it.ok() }?.roundToInt()?.toString() ?: "—", aqiText(a?.aqi ?: Double.NaN))
            AqiBar(Modifier.fillMaxWidth().height(14.dp), a?.aqi ?: Double.NaN)
            if (a != null && a.pm25.ok()) Sub("PM2,5 ${a.pm25.roundToInt()} · PM10 ${a.pm10.roundToInt()} µg/m³")
        }
        HomeItem.POLLEN -> Small("Polline") {
            val top = AppState.pollen[place.id]?.top()
            Big(top?.first ?: "—")
            Sub(pollenText(top?.second ?: Double.NaN))
            if (top != null) Sub("${top.second.roundToInt()} granuli/m³")
        }
        HomeItem.SEA -> Small("Mare") {
            val m = AppState.marine[place.id]
            Big(if (m != null && m.waveHeight.ok()) String.format(Locale.ITALY, "%.1f", m.waveHeight) else "—", "m")
            Sub(seaState(m?.waveHeight ?: Double.NaN))
            if (m != null && m.seaTemp.ok()) Sub("Acqua ${fmt.temp(m.seaTemp)}" + if (m.wavePeriod.ok()) " · onda ${m.wavePeriod.roundToInt()} s" else "")
        }
        HomeItem.CONFIDENCE -> Small("Affidabilità") {
            Big(confidenceText(f.confidence))
            Sub(when (f.confidence) {
                2 -> "I modelli concordano nelle prossime 48 ore"
                1 -> "Qualche differenza tra i modelli"
                0 -> "I modelli non concordano: previsione incerta"
                else -> "Disponibile con il Multimodello"
            })
            if (f.spread.ok()) Sub("Scarto medio ${String.format(Locale.ITALY, "%.1f", f.spread)}°")
        }
        HomeItem.MOON -> Small("Luna") {
            val m = moonInfo(f.localNow.toLocalDate())
            Row(verticalAlignment = Alignment.CenterVertically) {
                MoonDrawing(m, 40)
                Gap(10)
                Text(m.name, color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Sub("Illuminata al ${(m.illumination * 100).roundToInt()}%")
        }
        else -> {}
    }
}

@Composable
fun MoonDrawing(m: MoonInfo, sizeDp: Int) {
    val c = LocalAppColors.current
    Canvas(Modifier.size(sizeDp.dp)) {
        val r = size.minDimension / 2
        drawCircle(c.outline, r)
        // parte illuminata: semicerchio + ellisse che cresce o cala
        val lit = Color(0xFFE9E3C8)
        val waxing = m.fraction < 0.5
        val k = cos(2 * PI * m.fraction).toFloat() // 1 = nuova, -1 = piena
        val path = Path().apply {
            val top = Offset(center.x, center.y - r)
            moveTo(top.x, top.y)
            // semicerchio esterno sul lato illuminato
            arcTo(androidx.compose.ui.geometry.Rect(center, r), -90f, if (waxing) 180f else -180f, false)
            // terminatore: ellisse di larghezza r*|k|
            val w = r * k
            val rect = androidx.compose.ui.geometry.Rect(center.x - kotlin.math.abs(w), center.y - r, center.x + kotlin.math.abs(w), center.y + r)
            val sweep = if (waxing) (if (k > 0) -180f else 180f) else (if (k > 0) 180f else -180f)
            arcTo(rect, 90f, sweep, false)
            close()
        }
        drawPath(path, lit)
    }
}

@Composable
private fun SunCard(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val today = f.days.firstOrNull() ?: return
    val sr = today.sunrise
    val ss = today.sunset
    val now = f.localNow.plusSeconds((System.currentTimeMillis() - f.fetchedAt) / 1000)
    val progress = if (sr != null && ss != null) {
        (Duration.between(sr, now).seconds.toFloat() / Duration.between(sr, ss).seconds.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val night = sr != null && ss != null && (now.isAfter(ss) || now.isBefore(sr))
    Column(Modifier.fillMaxWidth().uiCard().background(tintBrush(if (night) Color(0xFF5562C4) else Color(0xFFFFA62E), c.dark)).padding(16.dp)) {
        CardTitle("Sole")
        val nightProgress = if (night && sr != null && ss != null) {
            // dal tramonto all'alba (circa 24 ore - durata del giorno)
            val dayLen = Duration.between(sr, ss).seconds.toFloat()
            val nightLen = (24 * 3600f - dayLen).coerceAtLeast(1f)
            val since = if (now.isAfter(ss)) Duration.between(ss, now).seconds.toFloat() else (nightLen - Duration.between(now, sr).seconds.toFloat())
            (since / nightLen).coerceIn(0f, 1f)
        } else 0f
        val grow = rememberGrow(if (night) nightProgress else progress)
        val t = gaugeClock()
        Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 6.dp)) {
            val w = size.width
            val h = size.height
            val base = h * 0.66f
            val left = w * 0.08f
            val right = w * 0.92f
            fun bez(p0: Offset, p1: Offset, p2: Offset, p3: Offset, tt: Float): Offset {
                val u = 1 - tt
                return p0 * (u * u * u) + p1 * (3 * u * u * tt) + p2 * (3 * u * tt * tt) + p3 * (tt * tt * tt)
            }
            val d0 = Offset(left, base); val d3 = Offset(right, base)
            val d1 = Offset(left + (right - left) * 0.2f, -base * 0.25f); val d2 = Offset(right - (right - left) * 0.2f, -base * 0.25f)
            val n1 = Offset(left + (right - left) * 0.2f, h + (h - base) * 0.35f); val n2 = Offset(right - (right - left) * 0.2f, h + (h - base) * 0.35f)
            val dayArc = Path().apply { moveTo(d0.x, d0.y); cubicTo(d1.x, d1.y, d2.x, d2.y, d3.x, d3.y) }
            val nightArc = Path().apply { moveTo(d3.x, d3.y); cubicTo(n2.x, n2.y, n1.x, n1.y, d0.x, d0.y) }
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 12f))
            drawPath(dayArc, c.inkDim.copy(alpha = if (night) 0.35f else 0.6f), style = Stroke(2.dp.toPx(), pathEffect = dash))
            drawPath(nightArc, c.inkDim.copy(alpha = if (night) 0.6f else 0.3f), style = Stroke(2.dp.toPx(), pathEffect = dash))
            drawLine(c.outline, Offset(0f, base), Offset(w, base), 2.dp.toPx())
            if (!night) {
                val pos = bez(d0, d1, d2, d3, grow)
                val pulse = 1f + 0.12f * kotlin.math.sin(t * 2f)
                drawCircle(Color(0xFFFFC64A).copy(alpha = 0.25f), 14.dp.toPx() * pulse, pos)
                drawCircle(Color(0xFFFFC64A), 8.dp.toPx(), pos)
            } else {
                // di notte la luna percorre l'arco sotto l'orizzonte, dal tramonto (destra) all'alba (sinistra)
                val pos = bez(d3, n2, n1, d0, grow)
                drawCircle(Color(0xFFE9E3C8).copy(alpha = 0.2f + 0.08f * kotlin.math.sin(t * 1.5f)), 13.dp.toPx(), pos)
                drawCircle(Color(0xFFE9E3C8), 7.dp.toPx(), pos)
                drawCircle(c.card, 6.dp.toPx(), pos + Offset(3.5f.dp.toPx(), -2.5f.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Alba ${fmt.time(sr)}", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("Tramonto ${fmt.time(ss)}", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}


// ------------------------------------------------------------------ modifica della Home (come i widget del launcher)

/** Stato della modifica: tieni premuto un pannello per spostarlo o toglierlo. */
object HomeEdit {
    var editing by mutableStateOf(false)
    var dragId by mutableStateOf<String?>(null)
    var dragPlace by mutableStateOf("")
    /** Posizione del dito (coordinate dello schermo) e punto in cui si è preso il pannello. */
    var finger by mutableStateOf(Offset.Zero)
    var grab = Offset.Zero
    var viewport = androidx.compose.ui.geometry.Rect.Zero
    /** Posizione di ogni pannello, chiave "località|elemento". */
    val bounds = androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>()
    private var lastMove = 0L

    /** Se il dito è sopra un altro pannello, il pannello trascinato prende il suo posto. */
    fun retarget() {
        val id = dragId ?: return
        if (System.currentTimeMillis() - lastMove < 220) return
        val prefix = "$dragPlace|"
        val target = bounds.entries.firstOrNull { (k, r) -> k.startsWith(prefix) && k != prefix + id && r.contains(finger) }
            ?.key?.removePrefix(prefix) ?: return
        val st = AppState.settings
        val vis = st.orderedItems().filter { st.visible(it) }.map { it.id }.toMutableList()
        val from = vis.indexOf(id)
        val to = vis.indexOf(target)
        if (from < 0 || to < 0 || from == to) return
        vis.removeAt(from)
        vis.add(to, id)
        val rest = st.orderedItems().map { it.id }.filter { it !in vis }
        AppState.update { it.copy(homeOrder = vis + rest) }
        lastMove = System.currentTimeMillis()
    }

    fun hide(id: String) = AppState.update { it.copy(hidden = it.hidden + id) }
    fun show(id: String) = AppState.update { it.copy(hidden = it.hidden - id) }
}

@Composable
private fun EditBar() {
    val c = LocalAppColors.current
    val s = AppState.settings
    var adding by remember { mutableStateOf(false) }
    val hidden = s.orderedItems().filter { !s.visible(it) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.accentContainer).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Modifica Home", color = c.onAccentContainer, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text("Tieni premuto un pannello e portalo dove vuoi · − per toglierlo", color = c.onAccentContainer, fontSize = 12.sp)
        }
        if (hidden.isNotEmpty()) {
            androidx.compose.material3.TextButton(onClick = { adding = true }) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = c.onAccentContainer)
                Text(" Aggiungi", color = c.onAccentContainer)
            }
        }
        Button(onClick = { HomeEdit.editing = false }) { Text("Fine") }
    }
    if (adding) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Aggiungi alla Home") },
            text = {
                Column {
                    hidden.forEach { h ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { HomeEdit.show(h.id); adding = false }
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = c.accent)
                            Gap(12)
                            Text(h.title, color = c.ink, fontSize = 16.sp)
                        }
                    }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { adding = false }) { Text("Chiudi") } },
        )
    }
}

/** Un pannello della Home: tieni premuto per entrare in modifica e trascinarlo dove vuoi. */
@Composable
private fun Panel(placeId: String, item: HomeItem, content: @Composable () -> Unit) {
    val c = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val key = "$placeId|${item.id}"
    val dragging = HomeEdit.dragId == item.id && HomeEdit.dragPlace == placeId
    val editing = HomeEdit.editing
    val wobble = rememberInfiniteTransition(label = "wobble")
    val angle by wobble.animateFloat(
        initialValue = -0.5f, targetValue = 0.5f,
        animationSpec = infiniteRepeatable(tween(160 + (item.ordinal % 3) * 20), RepeatMode.Reverse),
        label = "angle",
    )
    Box(
        Modifier
            .onGloballyPositioned { HomeEdit.bounds[key] = it.boundsInRoot() }
            .zIndex(if (dragging) 10f else 0f)
            .graphicsLayer {
                if (dragging) {
                    val b = HomeEdit.bounds[key] ?: androidx.compose.ui.geometry.Rect.Zero
                    translationX = HomeEdit.finger.x - HomeEdit.grab.x - b.left
                    translationY = HomeEdit.finger.y - HomeEdit.grab.y - b.top
                    shadowElevation = 28f
                    shape = RoundedCornerShape(24.dp)
                    clip = false
                } else if (editing) {
                    rotationZ = angle * (if (item.ordinal % 2 == 0) 1f else -1f)
                }
            }
            .pointerInput(key) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val b = HomeEdit.bounds[key] ?: androidx.compose.ui.geometry.Rect.Zero
                        HomeEdit.editing = true
                        HomeEdit.grab = off
                        HomeEdit.finger = Offset(b.left + off.x, b.top + off.y)
                        HomeEdit.dragPlace = placeId
                        HomeEdit.dragId = item.id
                    },
                    onDragEnd = { HomeEdit.dragId = null },
                    onDragCancel = { HomeEdit.dragId = null },
                ) { change, amount ->
                    change.consume()
                    HomeEdit.finger += amount
                    HomeEdit.retarget()
                }
            }
    ) {
        content()
        if (editing) {
            // in modifica i pannelli non rispondono ai tocchi: si possono solo spostare o togliere
            Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } })
            if (!dragging) {
                if (item.locked) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(6.dp).size(28.dp).clip(CircleShape).background(c.card2),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Lock, contentDescription = "Sempre visibile", tint = c.inkDim, modifier = Modifier.size(16.dp)) }
                } else {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(6.dp).size(32.dp).clip(CircleShape).background(Color(0xFFE53935))
                            .clickable { HomeEdit.hide(item.id) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Remove, contentDescription = "Togli ${item.title}", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ allerte e grafico pioggia

@Composable
private fun AlertsBanner(place: Place) {
    val c = LocalAppColors.current
    val list = AppState.alerts[place.id].orEmpty()
    var open by remember { mutableStateOf(false) }
    val st = AlertsRepo.status[place.id]
    val failed = st?.failed.orEmpty()
    if (list.isEmpty()) {
        if (failed.isNotEmpty()) {
            // nessuna allerta mostrata, ma il controllo non è riuscito: non deve sembrare "tutto tranquillo"
            AlertsWarning(failed, st?.lastOkAt ?: 0L, empty = true)
        } else {
            // visibile solo in modifica, per poterlo spostare
            CardBox { Text("Allerte meteo (compare solo quando ce ne sono)", color = c.inkDim, fontSize = 14.sp) }
        }
        return
    }
    val top = list.first()
    val (bg, fg) = alertColors(top.level, c.dark)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(bg).clickable { open = true }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(alertIcon(top), contentDescription = null, tint = fg)
        Gap(12)
        Column(Modifier.weight(1f)) {
            Text(top.title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            val whenTxt = alertWhen(top)
            Text("${top.source} · $whenTxt" + if (list.size > 1) " · altre ${list.size - 1}" else "", color = fg, fontSize = 13.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = fg)
    }
    if (failed.isNotEmpty()) {
        AlertsWarning(failed, st?.lastOkAt ?: 0L, empty = false)
    }
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Allerte per ${place.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    list.forEach { a ->
                        val (b2, f2) = alertColors(a.level, c.dark)
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(b2).padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(alertIcon(a), contentDescription = null, tint = f2, modifier = Modifier.size(20.dp))
                                Gap(8)
                                Text(a.title, color = f2, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                            Text("${a.area} · ${alertWhen(a)}", color = f2, fontSize = 13.sp)
                            Text(a.detail + "\nFonte: ${a.source}", color = f2, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { open = false }) { Text("Chiudi") } },
        )
    }
}

/** Avviso: una o più fonti di allerta non hanno risposto, quindi le allerte potrebbero non essere aggiornate. */
@Composable
private fun AlertsWarning(failed: List<String>, lastOkAt: Long, empty: Boolean) {
    val c = LocalAppColors.current
    val last = if (lastOkAt > 0) {
        val t = java.time.Instant.ofEpochMilli(lastOkAt).atZone(java.time.ZoneId.systemDefault())
        " Ultimo controllo riuscito alle " + t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) + "."
    } else " Nessun controllo riuscito finora."
    val who = failed.joinToString(" e ")
    val msg = (if (empty) "Allerte non verificate: $who non risponde." else "Allerte forse non aggiornate: $who non risponde.") + last
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = "Attenzione", tint = c.inkDim, modifier = Modifier.size(20.dp))
            Gap(10)
            Text(msg, color = c.inkDim, fontSize = 13.sp)
        }
    }
}

private fun alertIcon(a: Alert) = when (a.kind) {
    "wind" -> Icons.Filled.Air
    "rain" -> Icons.Filled.Thunderstorm
    else -> Icons.Filled.Warning
}

private fun alertColors(level: Int, dark: Boolean): Pair<Color, Color> = when (level) {
    3 -> (if (dark) Color(0xFF5C1414) else Color(0xFFFFDAD6)) to (if (dark) Color(0xFFFFB4AB) else Color(0xFF690005))
    2 -> (if (dark) Color(0xFF4A2800) else Color(0xFFFFDCC2)) to (if (dark) Color(0xFFFFB77C) else Color(0xFF552100))
    else -> (if (dark) Color(0xFF3B2E0C) else Color(0xFFFFF0B3)) to (if (dark) Color(0xFFFFDB8F) else Color(0xFF3D2E00))
}

private fun alertWhen(a: Alert): String {
    val f = java.time.format.DateTimeFormatter.ofPattern("EEE d", Locale.ITALY)
    val today = java.time.LocalDate.now()
    val d = a.start?.toLocalDate()
    return when {
        d == null || !d.isAfter(today) -> "oggi" + (a.end?.let { " fino alle " + it.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) } ?: "")
        d == today.plusDays(1) -> "domani"
        else -> a.start?.format(f) ?: ""
    }
}

@Composable
private fun RainChartCard(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val hours = f.hours.take(24)
    if (hours.size < 2) return
    val maxMm = (hours.maxOf { if (it.precip.ok()) it.precip else 0.0 }).coerceAtLeast(2.0)
    val total = hours.sumOf { if (it.precip.ok()) it.precip else 0.0 }
    val hasProb = hours.any { it.precipProb.ok() }
    val maxProb = hours.mapNotNull { h -> h.precipProb.takeIf { it.ok() } }.maxOrNull()
    val probCol = Color(0xFF64B5F6)
    val mmCol = Color(0xFF1E88E5)
    var sel by remember(f.fetchedAt) { mutableStateOf<Int?>(null) }
    val touch = if (HomeEdit.editing) Modifier else Modifier.pointerInput(hours.size) {
        fun idx(x: Float) = (x / size.width * hours.size).toInt().coerceIn(0, hours.size - 1)
        detectHorizontalDragGestures(onDragStart = { o -> sel = idx(o.x) }) { change, _ ->
            change.consume(); sel = idx(change.position.x)
        }
    }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardTitle("Pioggia nelle prossime 24 ore") }
            val i = sel
            if (i != null) {
                val h = hours[i]
                Text("${if (i == 0) "Ora" else fmt.hourLabel(h.time)} · ${fmt.rain(if (h.precip.ok()) h.precip else 0.0)}", color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (h.precipProb.ok()) {
                    Text(" · ", color = c.inkDim, fontSize = 14.sp)
                    Text("${h.precipProb.roundToInt()}%", color = probCol, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(fmt.rain(total), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (maxProb != null) {
                    Text(" · ", color = c.inkDim, fontSize = 14.sp)
                    Text("${maxProb.roundToInt()}%", color = probCol, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row {
            // scala dei mm a sinistra
            Column(Modifier.height(110.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(fmt.rain(maxMm), color = mmCol, fontSize = 11.sp)
                Text(fmt.rain(maxMm / 2), color = mmCol, fontSize = 11.sp)
                Text("0", color = mmCol, fontSize = 11.sp)
            }
            Gap(6)
            Canvas(Modifier.weight(1f).height(110.dp).then(touch)) {
                val n = hours.size
                val slot = size.width / n
                val bw = slot * 0.55f
                sel?.let { i -> drawRect(c.ink.copy(alpha = 0.08f), Offset(i * slot, 0f), Size(slot, size.height)) }
                // righe guida 0 / 50 / 100
                for (f in listOf(0f, 0.5f, 1f)) {
                    drawLine(c.outline.copy(alpha = if (f == 1f) 1f else 0.5f), Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx())
                }
                // probabilità: area azzurra piena
                if (hasProb) {
                    val line = Path(); val area = Path()
                    hours.forEachIndexed { i, h ->
                        val pr = if (h.precipProb.ok()) h.precipProb else 0.0
                        val x = i * slot + slot / 2
                        val y = (size.height * (1 - pr / 100.0)).toFloat()
                        if (i == 0) { line.moveTo(x, y); area.moveTo(x, size.height); area.lineTo(x, y) } else { line.lineTo(x, y); area.lineTo(x, y) }
                        if (i == n - 1) { area.lineTo(x, size.height); area.close() }
                    }
                    drawPath(area, probCol.copy(alpha = 0.35f))
                    drawPath(line, probCol, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                }
                // millimetri: barre
                hours.forEachIndexed { i, h ->
                    val v = if (h.precip.ok()) h.precip else 0.0
                    if (v > 0.0) {
                        val bh = (v / maxMm * size.height).toFloat().coerceAtLeast(2.dp.toPx())
                        drawRoundRect(
                            mmCol, topLeft = Offset(i * slot + (slot - bw) / 2, size.height - bh),
                            size = Size(bw, bh), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                        )
                    }
                }
            }
            if (hasProb) {
                Gap(6)
                // scala della probabilità a destra
                Column(Modifier.height(110.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                    Text("100%", color = probCol, fontSize = 11.sp)
                    Text("50%", color = probCol, fontSize = 11.sp)
                    Text("0%", color = probCol, fontSize = 11.sp)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = 34.dp, end = if (hasProb) 34.dp else 0.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0, 6, 12, 18, 23).forEach { idx ->
                Text(if (idx == 0) "Ora" else hours.getOrNull(idx)?.let { fmt.hourLabel(it.time) } ?: "", color = c.inkDim, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(mmCol))
            Gap(6); Text("Millimetri", color = c.inkDim, fontSize = 11.sp)
            if (hasProb) {
                Gap(14)
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(probCol.copy(alpha = 0.6f)))
                Gap(6); Text("Probabilità", color = c.inkDim, fontSize = 11.sp)
            }
        }
    }
}
