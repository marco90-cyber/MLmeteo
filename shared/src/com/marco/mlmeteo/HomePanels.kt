package com.marco.mlmeteo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle as UiTextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Pannelli della Home comuni ad Android e Windows. */

@Composable
fun CardTitle(text: String) {
    Text(text, color = LocalAppColors.current.ink, fontSize = TextSize.l, fontWeight = FontWeight.ExtraBold)
}

/** Il meteo di adesso come testo, da condividere o copiare. */
fun shareText(place: Place, f: Forecast, fmt: Fmt): String {
    val today = f.days.firstOrNull()
    return "${place.name}: ${fmt.temp(f.current.temp)}, ${conditionText(f.current.code, f.current.isDay).lowercase(Locale.ITALY)}. " +
        "Max ${fmt.temp(today?.tMax ?: Double.NaN)}, min ${fmt.temp(today?.tMin ?: Double.NaN)}. (MLMeteo · ${f.sourceName})"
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
                Modifier.weight(1f).clip(Round.l).background(Brush.verticalGradient(look.colors)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                FitText(p.kind.title.uppercase(Locale.ITALY), look.ink, 12, FontWeight.Bold)
                // "oggi" fino alle 6 del mattino dopo, poi il nome del giorno
                Text(
                    if (!p.date.isAfter(today)) "oggi" else "domani",
                    color = look.ink.copy(alpha = 0.8f), fontSize = TextSize.xs,
                )
                Spacer(Modifier.height(8.dp))
                WeatherIcon(p.code, dayLight, 40.dp)
                Text(fmt.temp(p.temp), color = look.ink, fontSize = TextSize.xxl, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(conditionText(p.code, dayLight), color = look.ink, fontSize = TextSize.xs, fontWeight = FontWeight.Bold,
                    maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                RainBox(p, fmt, look.ink, Color.White.copy(alpha = if (dayLight) 0.45f else 0.18f))
                val tip = clothingFor(p.temp, p.rainy)
                if (AppState.settings.clothingTips && tip.isNotEmpty()) {
                    Text(
                        tip, color = look.ink, fontSize = TextSize.xs, fontWeight = FontWeight.Bold, maxLines = 2, minLines = 2, lineHeight = 14.sp,
                        modifier = Modifier.fillMaxWidth().clip(Round.s)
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
        Modifier.fillMaxWidth().clip(Round.s).background(bg).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.WaterDrop, contentDescription = "Pioggia", tint = ink, modifier = Modifier.size(14.dp))
        Gap(4)
        Column {
            lines.ifEmpty { listOf("—") }.forEach { Text(it, color = ink, fontSize = TextSize.xs, fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
}

// ------------------------------------------------------------------ barra del sole e del meteo di oggi

/** Il giorno di oggi per la barra. Null se la fonte non dà alba e tramonto. */
fun timelineDay(f: Forecast, now: LocalDateTime = f.nowThere()): Day? =
    f.days.firstOrNull { it.date == now.toLocalDate() }?.takeIf { it.sunrise != null && it.sunset != null }

private fun hourOf(t: LocalDateTime) = t.hour + t.minute / 60f

/** Le condizioni dei gradini: ognuna ha il suo colore. */
private enum class BarSky(val label: String, val color: Color) {
    CLEAR("Sereno", Color(0xFFFFD763)),
    FEW("Poco nuvoloso", Color(0xFF9CCBF5)),
    CLOUD("Nuvoloso", Color(0xFFBECBDE)),
    OVER("Coperto", Color(0xFF8492AA)),
    FOG("Nebbia", Color(0xFFCCD1D9)),
    RAIN("Pioggia", Color(0xFF4F7FD0)),
    STORM("Temporale", Color(0xFF6848B0)),
    SNOW("Neve", Color(0xFFE2F4FB)),
    UNKNOWN("Senza dati", Color(0xFF9A9A9A)),
}

private val NightStrip = Color(0xFF26306B)
private val DayStrip = Color(0xFFFFB84D)

/** La condizione principale di un'ora. */
private fun barSky(h: Hour?): BarSky = if (h == null) BarSky.UNKNOWN else when (h.code) {
    0 -> BarSky.CLEAR
    1 -> BarSky.FEW
    2 -> BarSky.CLOUD
    45, 48 -> BarSky.FOG
    else -> when (skyOf(h.code)) {
        Sky.DRIZZLE, Sky.RAIN -> BarSky.RAIN
        Sky.STORM -> BarSky.STORM
        Sky.SNOW -> BarSky.SNOW
        else -> BarSky.OVER
    }
}

/** Un gradino: la condizione e le ore di fila in cui c'è. */
private class SkyStep(val sky: BarSky, val spans: List<IntRange>)

/**
 * Un gradino per ogni condizione del giorno, dai dati orari. L'ordine segue il momento del tratto
 * più lungo di ciascuna, così scendendo si va avanti nella giornata, a scala.
 */
private fun barSteps(byHour: Map<Int, Hour>): List<SkyStep> {
    val skies = (0..23).map { barSky(byHour[it]) }
    val runs = mutableListOf<Pair<BarSky, IntRange>>()
    var from = 0
    for (h in 1..24) {
        if (h == 24 || skies[h] != skies[from]) {
            runs.add(skies[from] to (from until h))
            from = h
        }
    }
    return runs.groupBy({ it.first }, { it.second })
        .map { (sky, spans) -> SkyStep(sky, spans) }
        .sortedBy { step -> step.spans.maxByOrNull { it.last - it.first }!!.let { it.first + it.last } }
}

/** La striscia sopra i gradini: notte blu, giorno arancio, con il passaggio ad alba e tramonto. */
private fun lightStops(rise: Float, set: Float): List<Pair<Float, Color>> {
    var last = 0f
    return listOf(
        0f to NightStrip, rise - 0.4f to NightStrip, rise + 0.4f to DayStrip,
        set - 0.4f to DayStrip, set + 0.4f to NightStrip, 24f to NightStrip,
    ).map { (hour, color) ->
        last = maxOf(last, (hour / 24f).coerceIn(0f, 1f))
        last to color
    }
}

/** Ingrandimento della barra: [start] è l'ora sul bordo sinistro. */
private class BarZoom {
    var zoom by mutableStateOf(1f)
    var start by mutableStateOf(0f)
    val span get() = 24f / zoom

    /** [at] e [pan] sono frazioni della larghezza della barra. */
    fun move(at: Float, factor: Float, pan: Float) {
        val anchor = start + at * span
        zoom = (zoom * factor).coerceIn(1f, 6f)
        start = (anchor - (at + pan) * span).coerceIn(0f, 24f - span)
    }

    fun reset() { zoom = 1f; start = 0f }
}

@Composable
fun TimelineCard(place: Place, f: Forecast, fmt: Fmt, interactive: Boolean = true) {
    val c = LocalAppColors.current
    // il segno "Ora" segue l'orologio della località anche a schermata ferma
    val now by produceState(f.nowThere(), f) {
        while (true) {
            value = f.nowThere()
            delay(30_000)
        }
    }
    val day = timelineDay(f, now) ?: return
    val sunrise = day.sunrise ?: return
    val sunset = day.sunset ?: return
    val byHour = remember(f, day.date) {
        (f.todayPast + f.hours).filter { it.time.toLocalDate() == day.date }.associateBy { it.time.hour }
    }
    val steps = remember(f, day.date) { barSteps(byHour) }
    // meteo di adesso: quello attuale se è fresco, altrimenti quello dell'ora
    val fresh = System.currentTimeMillis() - f.fetchedAt < 3_600_000
    val nowHour = byHour[now.hour]
    val temp = if (fresh) f.current.temp else nowHour?.temp ?: Double.NaN
    val code = if (fresh) f.current.code else nowHour?.code
    val isDay = !now.isBefore(sunrise) && now.isBefore(sunset)

    val view = remember(place.id) { BarZoom() }
    val measurer = rememberTextMeasurer()
    val zoomTouch = if (!interactive) Modifier else Modifier.pointerInput(view) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var dx = 0f
            var dy = 0f
            var panning = false
            var pinched = false
            do {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } >= 2) {
                    // due dita: ingrandisce attorno al punto toccato
                    pinched = true
                    val centre = event.calculateCentroid(useCurrent = false)
                    if (centre != Offset.Unspecified) view.move(centre.x / size.width, event.calculateZoom(), event.calculatePan().x / size.width)
                    event.changes.forEach { it.consume() }
                } else if (pinched) {
                    event.changes.forEach { it.consume() }
                } else if (view.zoom > 1f) {
                    // un dito, solo se ingrandita: scorre le ore (in verticale resta lo scorrimento della Home)
                    val d = event.calculatePan()
                    dx += d.x
                    dy += d.y
                    if (!panning && abs(dx) > slop && abs(dx) > abs(dy)) panning = true
                    if (panning) {
                        view.move(0f, 1f, d.x / size.width)
                        event.changes.forEach { it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
        }
    }

    Column(
        Modifier.fillMaxWidth().uiCard().clickable { openHourly(place) }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Oggi, ora per ora", color = c.ink, fontSize = TextSize.l, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            if (view.zoom > 1.01f) {
                Text(
                    "Tutto il giorno", color = c.accent, fontSize = TextSize.xs, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(Round.s).clickable { view.reset() }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        val nowText = listOfNotNull(
            code?.let { conditionText(it, isDay).lowercase(Locale.ITALY) },
            if (temp.ok()) fmt.temp(temp) else null,
        ).joinToString(", ")
        Text(
            "Alle ${fmt.time(now)}" + if (nowText.isEmpty()) "" else ": $nowText",
            color = c.inkDim, fontSize = TextSize.xs, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val chartH = (96 + steps.size * 28).dp
        Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(chartH).then(zoomTouch)) {
            val w = size.width
            val span = view.span
            val start = view.start
            fun x(hour: Float) = (hour - start) / span * w
            fun style(color: Color, size: Int, weight: FontWeight = FontWeight.Bold) =
                UiTextStyle(color = color, fontSize = size.sp, fontWeight = weight)
            fun layout(text: String, st: UiTextStyle) = measurer.measure(AnnotatedString(text), st, maxLines = 1, softWrap = false)

            val rise = hourOf(sunrise)
            val set = hourOf(sunset)
            val periodTop = 22.dp.toPx()
            val stripTop = 38.dp.toPx()
            val stripH = 18.dp.toPx()
            val stepsTop = stripTop + stripH + 6.dp.toPx()
            val stepH = 24.dp.toPx()
            val stepGap = 4.dp.toPx()
            val axisTop = stepsTop + steps.size * (stepH + stepGap) + 2.dp.toPx()

            clipRect(0f, 0f, w, size.height) {
                // momenti della giornata e linee di separazione
                listOf("Notte" to 0, "Mattina" to 6, "Pomeriggio" to 12, "Sera" to 18).forEach { (name, from) ->
                    val label = layout(name, style(c.inkDim, 10, FontWeight.Medium))
                    drawText(label, topLeft = Offset(x(from + 3f) - label.size.width / 2f, periodTop))
                }
                listOf(6, 12, 18).forEach { hour ->
                    val px = x(hour.toFloat())
                    drawLine(c.inkDim.copy(alpha = 0.18f), Offset(px, periodTop), Offset(px, axisTop), 1.dp.toPx())
                }

                // striscia di luce: dove è notte e dove è giorno
                drawRoundRect(
                    Brush.horizontalGradient(*lightStops(rise, set).toTypedArray(), startX = x(0f), endX = x(24f)),
                    Offset(x(0f), stripTop), Size(x(24f) - x(0f), stripH), CornerRadius(stripH / 2),
                )
                val stripMid = stripTop + stripH / 2
                fun moon(hour: Float) {
                    val cx = x(hour)
                    drawCircle(Color(0xFFF3ECC8), 4.dp.toPx(), Offset(cx, stripMid))
                    drawCircle(NightStrip, 3.5f.dp.toPx(), Offset(cx + 2.dp.toPx(), stripMid - 1.5f.dp.toPx()))
                }
                if (rise > 2f) moon(rise / 2)
                if (set < 22f) moon((set + 24f) / 2)
                // alba e tramonto: tacca e orario dentro la striscia, dalla parte del giorno
                val onDay = Color(0xFF412402)
                val riseText = layout("↑ ${fmt.time(sunrise)}", style(onDay, 10))
                val setText = layout("${fmt.time(sunset)} ↓", style(onDay, 10))
                drawText(riseText, topLeft = Offset(x(rise) + 5.dp.toPx(), stripMid - riseText.size.height / 2f))
                drawText(setText, topLeft = Offset(x(set) - 5.dp.toPx() - setText.size.width, stripMid - setText.size.height / 2f))
                listOf(rise, set).forEach { hour ->
                    drawLine(Color(0xFFF08A24), Offset(x(hour), stripTop - 2.dp.toPx()), Offset(x(hour), stripTop + stripH + 2.dp.toPx()), 2.dp.toPx())
                }

                // i gradini: una riga per condizione, con il nome dentro (o accanto se non ci sta)
                steps.forEachIndexed { row, step ->
                    val top = stepsTop + row * (stepH + stepGap)
                    val fill = androidx.compose.ui.graphics.lerp(step.sky.color, c.accent, 0.15f)
                    val inside = if (fill.luminance() < 0.35f) Color.White else Color(0xFF1B1A2E)
                    val name = layout(step.sky.label, style(inside, 11))
                    var written = false
                    step.spans.forEach { r ->
                        val left = x(r.first.toFloat()) + 1.dp.toPx()
                        val right = x(r.last + 1f) - 1.dp.toPx()
                        drawRoundRect(fill, Offset(left, top), Size(right - left, stepH), CornerRadius(8.dp.toPx()))
                        // il nome resta in vista anche se il tratto esce dai bordi ingrandendo
                        val from = left.coerceAtLeast(0f)
                        if (right.coerceAtMost(w) - from >= name.size.width + 12.dp.toPx()) {
                            drawText(name, topLeft = Offset(from + 6.dp.toPx(), top + (stepH - name.size.height) / 2f))
                            written = true
                        }
                    }
                    if (!written) {
                        val r = step.spans.maxByOrNull { it.last - it.first }!!
                        val outside = layout(step.sky.label, style(c.ink, 11))
                        val after = x(r.last + 1f) + 5.dp.toPx()
                        val before = x(r.first.toFloat()) - 5.dp.toPx() - outside.size.width
                        val tx = if (after + outside.size.width <= w) after else before
                        drawText(outside, topLeft = Offset(tx, top + (stepH - outside.size.height) / 2f))
                    }
                }

                // adesso
                val nx = x(hourOf(now))
                if (nx in 0f..w) {
                    val mark = Color(0xFFF26A1B)
                    val label = layout(if (temp.ok()) "Ora · ${fmt.temp(temp)}" else "Ora", style(Color.White, 11))
                    val pillW = label.size.width + 16.dp.toPx()
                    val pillH = label.size.height + 6.dp.toPx()
                    val pillX = (nx - pillW / 2).coerceIn(0f, w - pillW)
                    drawLine(mark, Offset(nx, pillH / 2), Offset(nx, axisTop), 2.dp.toPx())
                    drawRoundRect(mark, Offset(pillX, 0f), Size(pillW, pillH), CornerRadius(pillH / 2))
                    drawText(label, topLeft = Offset(pillX + 8.dp.toPx(), 3.dp.toPx()))
                    drawCircle(Color.White, 6.dp.toPx(), Offset(nx, stripMid))
                    drawCircle(mark, 4.dp.toPx(), Offset(nx, stripMid))
                }

                // ore (più fitte ingrandendo) e, da vicino, anche le temperature
                val every = if (view.zoom >= 4f) 1 else if (view.zoom >= 2f) 3 else 6
                for (hour in 0..24 step every) {
                    val px = x(hour.toFloat())
                    if (px < -1f || px > w + 1f) continue
                    val label = layout("$hour", style(c.inkDim, 11, FontWeight.Medium))
                    drawText(label, topLeft = Offset((px - label.size.width / 2f).coerceIn(0f, w - label.size.width), axisTop))
                }
                if (view.zoom >= 2.5f) {
                    for (i in 0..23) {
                        val h = byHour[i] ?: continue
                        if (!h.temp.ok()) continue
                        val label = layout(fmt.temp(h.temp), style(c.ink, 11))
                        drawText(label, topLeft = Offset(x(i.toFloat()) - label.size.width / 2f, axisTop + 15.dp.toPx()))
                    }
                }
            }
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

/** Accento delle icone meteo sulle capsule con fondo scuro (testo bianco): gocce e luna restano visibili. */
fun pillAccent(ink: Color): Color? = if (ink == Color.White) Color(0xFFA9CCFF) else null

/**
 * Capsula di "Prossime ore", uguale in tutte le schede e con la stessa grafica dei giorni: fondo col colore del tempo,
 * ora, grafica, valore grande e due righe di dettaglio. [code] null = fondo neutro (alba e tramonto).
 * Il valore ha sempre l'altezza di un numero da 18 sp, così tutte le capsule sono alte uguali.
 */
@Composable
fun HourPill(
    label: String, value: String, line1: String, line2: String, first: Boolean,
    code: Int?, isDay: Boolean = true, valueSize: Int = 18, graphic: @Composable () -> Unit,
) {
    val c = LocalAppColors.current
    val (bg, ink) = if (code != null) dayColors(code, c.dark, isDay) else c.card2 to c.ink
    Column(
        Modifier.width(PILL_W).clip(Round.m).background(bg)
            .border(2.dp, if (first) c.ink else Color.Transparent, Round.m)
            .padding(vertical = 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = ink, fontSize = TextSize.xs, fontWeight = FontWeight.Bold, maxLines = 1)
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { graphic() }
        Box(contentAlignment = Alignment.Center) {
            Text(" ", fontSize = TextSize.l, fontWeight = FontWeight.ExtraBold)
            FitText(value, ink, valueSize, FontWeight.ExtraBold)
        }
        FitText(line1, ink.copy(alpha = 0.85f), 12, FontWeight.Normal)
        FitText(line2, ink, 12, FontWeight.Normal)
    }
}

/** Larghezza delle capsule di ore e giorni. */
val PILL_W = 56.dp

/** Testo su una riga che rimpicciolisce da solo se non sta nella capsula (es. "percepita", "Tramonto"). */
@Composable
fun FitText(text: String, color: Color, size: Int, weight: FontWeight) {
    var sp by remember(text, size) { mutableStateOf(size.toFloat()) }
    Text(
        text, color = color, fontSize = sp.sp, fontWeight = weight, maxLines = 1, softWrap = false,
        onTextLayout = { if (it.hasVisualOverflow && sp > 7f) sp -= 0.5f },
    )
}

/** Capsula chiara: le icone si scuriscono per restare leggibili. */
fun isLightPill(bg: Color) = bg.luminance() > 0.5f

@Composable
fun SunPill(event: Pair<Boolean, LocalDateTime>, fmt: Fmt) {
    HourPill(
        fmt.time(event.second), if (event.first) "Alba" else "Tramonto", " ", " ", false,
        code = null, valueSize = 10,
    ) { Icon(Icons.Filled.WbTwilight, contentDescription = null, tint = Color(0xFFF08A24), modifier = Modifier.size(28.dp)) }
}

// ------------------------------------------------------------------ prossimi giorni

/** Fondo e testo della pillola di un giorno, in base al tempo previsto. */
fun dayColors(code: Int, dark: Boolean, isDay: Boolean = true): Pair<Color, Color> {
    // di notte il sereno non è giallo
    if (!isDay && skyOf(code).let { it == Sky.CLEAR || it == Sky.PARTLY }) return Color(0xFF131C42) to Color.White
    val (light, night) = when (skyOf(code)) {
        Sky.CLEAR, Sky.PARTLY -> Color(0xFFFFE9AE) to Color(0xFF5A4412)
        Sky.CLOUDY -> Color(0xFFC6CFE4) to Color(0xFF353C55)
        Sky.FOG -> Color(0xFFD2D6E0) to Color(0xFF353C55)
        Sky.DRIZZLE, Sky.RAIN -> Color(0xFF1F4391) to Color(0xFF1F4391)
        Sky.SNOW -> Color(0xFFC3E6F0) to Color(0xFF1F4B58)
        Sky.STORM -> Color(0xFF4B3585) to Color(0xFF4B3585)
    }
    val bg = if (dark) night else light
    val wet = skyOf(code).let { it == Sky.DRIZZLE || it == Sky.RAIN || it == Sky.STORM }
    return bg to (if (dark || wet) Color.White else Color(0xFF1B1A2E))
}

// ------------------------------------------------------------------ prossime ore

/** Capsula di un'ora per la scheda scelta: "temp", "wind" o "rain". [i] = posizione (0 = adesso). */
@Composable
fun HourCell(tab: String, h: Hour, i: Int, f: Forecast, t: Float, fmt: Fmt) {
    val first = i == 0
    val label = if (first) "Ora" else fmt.hourLabel(h.time)
    when (tab) {
        "wind" -> WindPill(label, h, first, t + i, fmt)
        "rain" -> RainPill(label, h, first, t, fmt)
        else -> TempPill(label, h, if (first) f.current.temp else h.temp, if (first) f.current.feels else h.feels, first, t, fmt)
    }
}

/** Riepilogo delle ore secondo la scheda scelta. */
fun hoursSummary(tab: String, hrs: List<Hour>, fmt: Fmt): String = when (tab) {
    "wind" -> hrs.mapNotNull { h -> h.gust.takeIf { it.ok() } ?: h.wind.takeIf { it.ok() } }.maxOrNull()?.let { "Raffica max ${fmt.wind(it)}" }
    "rain" -> "Totale ${fmt.rain(hrs.totalRain())}"
    else -> hrs.map { it.temp }.filter { it.ok() }.takeIf { it.isNotEmpty() }?.let { "Min ${fmt.temp(it.min())} · Max ${fmt.temp(it.max())}" }
} ?: " "

/** Pillola di Temperatura: icona del meteo, gradi e percepita. */
@Composable
private fun TempPill(label: String, h: Hour, temp: Double, feels: Double, first: Boolean, t: Float, fmt: Fmt) {
    HourPill(
        label, fmt.temp(temp), if (feels.ok()) fmt.temp(feels) else " ", if (feels.ok()) "percepita" else " ", first,
        code = h.code, isDay = h.isDay,
    ) { HourIcon(h, t) }
}

/** Pillola della pioggia: icona del meteo, probabilità e millimetri. */
@Composable
private fun RainPill(label: String, h: Hour, first: Boolean, t: Float, fmt: Fmt) {
    HourPill(
        label, if (h.precipProb.ok()) "${h.precipProb.roundToInt()}%" else "—",
        fmt.rain(h.precip.orZero()), " ", first,
        code = h.code, isDay = h.isDay,
    ) { HourIcon(h, t) }
}

@Composable
private fun HourIcon(h: Hour, t: Float) {
    val on = AppState.settings.animations != "off"
    val (bg, ink) = dayColors(h.code, LocalAppColors.current.dark, h.isDay)
    WeatherIcon(h.code, h.isDay, 28.dp, phase = if (on) t / fxPeriod(skyOf(h.code)) else 0f, amp = if (on) 1f else 0f,
        accent = pillAccent(ink), onLight = isLightPill(bg))
}

/** Pillola del vento: freccia della direzione (verso dove soffia), velocità, direzione e raffiche. */
@Composable
private fun WindPill(label: String, h: Hour, first: Boolean, t: Float, fmt: Fmt) {
    HourPill(
        label, if (h.wind.ok()) fmt.windParts(h.wind).first else "—",
        if (h.windDir.ok()) "da ${windDirText(h.windDir)}" else " ",
        if (h.gust.ok()) "raff. ${fmt.windParts(h.gust).first}" else " ", first,
        code = h.code, isDay = h.isDay,
    ) {
        if (h.windDir.ok()) WindArrow(Modifier.size(22.dp), h.windDir, t)
    }
}

// ------------------------------------------------------------------ grafici

/** Sceglie un punto di un grafico: trascinando il dito, o passando sopra col mouse. [onPick] riceve la frazione della larghezza. */
private fun Modifier.pickX(count: Int, onPick: (Float) -> Unit): Modifier = this
    .pointerInput(count) {
        detectHorizontalDragGestures(onDragStart = { o -> onPick(o.x / size.width) }) { change, _ ->
            change.consume(); onPick(change.position.x / size.width)
        }
    }
    .pointerInput(count, "mouse") {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                val p = e.changes.first()
                if (e.type == PointerEventType.Move && p.type == PointerType.Mouse && !p.pressed) onPick(p.position.x / size.width)
            }
        }
    }

@Composable
fun GraphCard(f: Forecast, fmt: Fmt, interactive: Boolean = true) {
    val c = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val hours = f.hours.take(25)
    if (hours.size < 2) return
    val temps = hours.map { fmt.tempValue(it.temp) }
    val lo = temps.filter { it.ok() }.minOrNull() ?: 0.0
    val hi = temps.filter { it.ok() }.maxOrNull() ?: 1.0
    // ora toccata o trascinata (resta fino al prossimo tocco)
    var sel by remember(f.fetchedAt) { mutableStateOf<Int?>(null) }
    val touch = if (interactive) Modifier.pickX(temps.size) { x ->
        val i = (x * (temps.size - 1)).roundToInt().coerceIn(0, temps.size - 1)
        if (i != sel) { sel = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    } else Modifier
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardTitle("Temperatura nelle prossime 24 ore") }
            val i = sel
            if (i != null) Text("${if (i == 0) "Ora" else fmt.hourLabel(hours[i].time)} · ${fmt.temp(hours[i].temp)}", color = c.ink, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
            else Text("scorri per i valori", color = c.inkDim, fontSize = TextSize.xs)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Column(Modifier.height(100.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text("${hi.roundToInt()}°", color = c.inkDim, fontSize = TextSize.xs)
                Text("${lo.roundToInt()}°", color = c.inkDim, fontSize = TextSize.xs)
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
                Text(if (idx == 0) "Ora" else hours.getOrNull(idx)?.let { fmt.hourLabel(it.time) } ?: "", color = c.inkDim, fontSize = TextSize.xs)
            }
        }
    }
}

@Composable
fun RainChartCard(f: Forecast, fmt: Fmt, interactive: Boolean = true) {
    val c = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val hours = f.hours.take(24)
    if (hours.size < 2) return
    val maxMm = hours.rainScale()
    val total = hours.totalRain()
    val hasProb = hours.any { it.precipProb.ok() }
    val maxProb = hours.maxRainProb()
    val probCol = Color(0xFF64B5F6)
    val mmCol = Color(0xFF1E88E5)
    var sel by remember(f.fetchedAt) { mutableStateOf<Int?>(null) }
    val touch = if (interactive) Modifier.pickX(hours.size) { x ->
        val i = (x * hours.size).toInt().coerceIn(0, hours.size - 1)
        if (i != sel) { sel = i; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    } else Modifier
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardTitle("Pioggia nelle prossime 24 ore") }
            val i = sel
            if (i != null) {
                val h = hours[i]
                Text("${if (i == 0) "Ora" else fmt.hourLabel(h.time)} · ${fmt.rain(h.precip.orZero())}", color = c.ink, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
                if (h.precipProb.ok()) {
                    Text(" · ", color = c.inkDim, fontSize = TextSize.s)
                    Text("${h.precipProb.roundToInt()}%", color = probCol, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(fmt.rain(total), color = c.ink, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
                if (maxProb != null) {
                    Text(" · ", color = c.inkDim, fontSize = TextSize.s)
                    Text("${maxProb.roundToInt()}%", color = probCol, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row {
            // scala dei mm a sinistra
            Column(Modifier.height(110.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(fmt.rain(maxMm), color = mmCol, fontSize = TextSize.xs)
                Text(fmt.rain(maxMm / 2), color = mmCol, fontSize = TextSize.xs)
                Text("0", color = mmCol, fontSize = TextSize.xs)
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
                        val pr = h.precipProb.orZero()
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
                    val v = h.precip.orZero()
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
                    Text("100%", color = probCol, fontSize = TextSize.xs)
                    Text("50%", color = probCol, fontSize = TextSize.xs)
                    Text("0%", color = probCol, fontSize = TextSize.xs)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = 34.dp, end = if (hasProb) 34.dp else 0.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0, 6, 12, 18, 23).forEach { idx ->
                Text(if (idx == 0) "Ora" else hours.getOrNull(idx)?.let { fmt.hourLabel(it.time) } ?: "", color = c.inkDim, fontSize = TextSize.xs)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(Round.xs).background(mmCol))
            Gap(6); Text("Millimetri", color = c.inkDim, fontSize = TextSize.xs)
            if (hasProb) {
                Gap(14)
                Box(Modifier.size(10.dp).clip(Round.xs).background(probCol.copy(alpha = 0.6f)))
                Gap(6); Text("Probabilità", color = c.inkDim, fontSize = TextSize.xs)
            }
        }
    }
}

// ------------------------------------------------------------------ colori delle card piccole

/** Colore di ogni card piccola, riconosciuta dal titolo. */
fun metricColor(title: String): Color = when {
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
fun tintBrush(color: Color, dark: Boolean) = Brush.verticalGradient(
    listOf(color.copy(alpha = if (dark) 0.34f else 0.28f), color.copy(alpha = 0.06f)),
)

// ------------------------------------------------------------------ tendenza

@Composable
fun TrendCard(f: Forecast) {
    val c = LocalAppColors.current
    val trend = trendOf(f.days, f.localNow.toLocalDate())
    if (trend == null) {
        // visibile solo in modifica, per poterlo spostare
        CardBox { Text("Tendenza (compare solo quando il tempo sta per cambiare)", color = c.inkDim, fontSize = TextSize.s) }
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(Round.l).background(Color(0xFF1F2B4D)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (trend.warmer == null) Icons.Filled.WaterDrop else Icons.Filled.Thermostat, contentDescription = null, tint = Color(0xFF9CC4FF))
        Gap(14)
        Column(Modifier.weight(1f)) {
            Text(trend.title, color = Color.White, fontSize = TextSize.m, fontWeight = FontWeight.Bold)
            Text(trend.detail, color = Color(0xFFCDD5EE), fontSize = TextSize.s)
        }
    }
}

// ------------------------------------------------------------------ Meteolandia

/** Selettore della località di prova: fissa una condizione (e giorno o notte) per tutta l'app. */
@Composable
fun FakePanel(onChange: () -> Unit) {
    val c = LocalAppColors.current
    @Composable
    fun Chips(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (id, label) ->
                val sel = id == selected
                Text(
                    label, color = if (sel) c.onAccentContainer else c.inkDim, fontSize = TextSize.s, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(Round.m).background(if (sel) c.accentContainer else c.card2)
                        .clickable { onPick(id) }.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
    Column(Modifier.fillMaxWidth().uiCard().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("PROVA · scegli il meteo", color = c.ink, fontSize = TextSize.m, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 16.dp))
        Chips(listOf("auto" to "Sequenza") + FakeWeather.scenarios.map { it.id to it.label }, FakeWeather.scenario) { FakeWeather.scenario = it; onChange() }
        Chips(listOf("auto" to "Ora vera", "day" to "Giorno", "night" to "Notte"), FakeWeather.moment) { FakeWeather.moment = it; onChange() }
    }
}
