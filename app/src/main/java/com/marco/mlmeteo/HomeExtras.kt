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
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlinx.coroutines.delay
import androidx.compose.ui.text.TextStyle as UiTextStyle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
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

// ------------------------------------------------------------------ barra del sole e del meteo di oggi

private fun localTime(f: Forecast): LocalDateTime = f.localNow.plusSeconds((System.currentTimeMillis() - f.fetchedAt) / 1000)

/** Il giorno di oggi per la barra. Null se la fonte non dà alba e tramonto. */
fun timelineDay(f: Forecast, now: LocalDateTime = localTime(f)): Day? =
    f.days.firstOrNull { it.date == now.toLocalDate() }?.takeIf { it.sunrise != null && it.sunset != null }

private fun hourOf(t: LocalDateTime) = t.hour + t.minute / 60f

/** Le condizioni della barra: ognuna ha il suo colore e le ore si fondono una nell'altra. */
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

/** La condizione principale di un'ora (per la legenda). */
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

/** Com'è fatta un'ora: il colore e quanto pesano nuvole, pioggia, temporale e neve nella trama. */
private class BarLook(val color: Color, val cloud: Float, val rain: Float, val storm: Float, val snow: Float)

private fun precipIntensity(code: Int): Float = when (code) {
    51 -> .3f; 53 -> .5f; 55 -> .7f; 56, 57 -> .5f
    61 -> .45f; 63 -> .75f; 65 -> 1f; 66 -> .6f; 67 -> .9f
    80 -> .5f; 81 -> .8f; 82 -> 1f
    71 -> .4f; 73 -> .7f; 75 -> 1f; 77 -> .4f; 85 -> .6f; 86 -> .9f
    95 -> .9f; 96, 99 -> 1f
    else -> .5f
}

private fun mix(a: Color, b: Color, k: Float) = androidx.compose.ui.graphics.lerp(a, b, k.coerceIn(0f, 1f))

/**
 * Il look di un'ora dai dati reali: il codice meteo dà la condizione, la probabilità di pioggia
 * dice quanto è sicura (ore incerte restano a metà tra nuvole e precipitazione) e il codice
 * ne dà l'intensità (più forte = colore più scuro).
 */
private fun barLook(h: Hour?): BarLook {
    if (h == null) return BarLook(BarSky.UNKNOWN.color, 0f, 0f, 0f, 0f)
    val prob = when {
        h.precipProb.ok() -> (h.precipProb / 100.0).toFloat().coerceIn(0f, 1f)
        h.precip.ok() && h.precip >= 0.2 -> 0.8f
        else -> 0.55f
    }
    val pw = 0.3f + 0.7f * prob
    val over = BarSky.OVER.color
    return when (h.code) {
        0 -> BarLook(BarSky.CLEAR.color, 0f, 0f, 0f, 0f)
        1 -> BarLook(BarSky.FEW.color, .25f, 0f, 0f, 0f)
        2 -> BarLook(BarSky.CLOUD.color, .6f, 0f, 0f, 0f)
        3 -> BarLook(over, 1f, 0f, 0f, 0f)
        45, 48 -> BarLook(BarSky.FOG.color, .7f, 0f, 0f, 0f)
        else -> when (skyOf(h.code)) {
            Sky.DRIZZLE, Sky.RAIN -> {
                val inten = precipIntensity(h.code)
                val wet = mix(Color(0xFF87A8E2), Color(0xFF345CBE), inten)
                BarLook(mix(over, wet, pw), 1f, pw * if (skyOf(h.code) == Sky.DRIZZLE) .6f else 1f, 0f, 0f)
            }
            Sky.STORM -> BarLook(mix(over, BarSky.STORM.color, pw), 1f, pw * .6f, pw, 0f)
            Sky.SNOW -> BarLook(mix(over, BarSky.SNOW.color, pw), 1f, 0f, 0f, pw)
            else -> BarLook(over, 1f, 0f, 0f, 0f)
        }
    }
}

private fun smooth01(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/** Il look a un'ora qualsiasi (0..24): morbido tra il centro di un'ora e quello dell'altra. */
private fun lookAt(looks: List<BarLook>, hour: Float): BarLook {
    val f = hour - 0.5f
    val i = kotlin.math.floor(f).toInt()
    val k = smooth01(f - i)
    val a = looks[i.coerceIn(0, 23)]
    val b = looks[(i + 1).coerceIn(0, 23)]
    fun m(x: Float, y: Float) = x + (y - x) * k
    return BarLook(mix(a.color, b.color, k), m(a.cloud, b.cloud), m(a.rain, b.rain), m(a.storm, b.storm), m(a.snow, b.snow))
}

/** Colori della barra da 0 a 24: sfumati, senza stacchi tra un'ora e l'altra. */
private fun barStops(looks: List<BarLook>): List<Pair<Float, Color>> =
    (0..96).map { val hr = it / 4f; hr / 24f to lookAt(looks, hr).color }

/** La striscia sotto la barra: notte blu, giorno arancio, con il passaggio ad alba e tramonto. */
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
fun TimelineCard(place: Place, f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    // il segno "Ora" segue l'orologio della località anche a schermata ferma
    val now by produceState(localTime(f), f) {
        while (true) {
            value = localTime(f)
            delay(30_000)
        }
    }
    val day = timelineDay(f, now) ?: return
    val sunrise = day.sunrise ?: return
    val sunset = day.sunset ?: return
    val byHour = remember(f, day.date) {
        (f.todayPast + f.hours).filter { it.time.toLocalDate() == day.date }.associateBy { it.time.hour }
    }
    val looks = remember(f, day.date) { (0..23).map { barLook(byHour[it]) } }
    // meteo di adesso: quello attuale se è fresco, altrimenti quello dell'ora
    val fresh = System.currentTimeMillis() - f.fetchedAt < 3_600_000
    val nowHour = byHour[now.hour]
    val temp = if (fresh) f.current.temp else nowHour?.temp ?: Double.NaN
    val code = if (fresh) f.current.code else nowHour?.code
    val isDay = !now.isBefore(sunrise) && now.isBefore(sunset)

    val view = remember(place.id) { BarZoom() }
    val measurer = rememberTextMeasurer()
    val zoomTouch = if (HomeEdit.editing) Modifier else Modifier.pointerInput(view) {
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
            Text("Oggi, ora per ora", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            if (view.zoom > 1.01f) {
                Text(
                    "Tutto il giorno", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { view.reset() }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        val nowText = listOfNotNull(
            code?.let { conditionText(it, isDay).lowercase(Locale.ITALY) },
            if (temp.ok()) fmt.temp(temp) else null,
        ).joinToString(", ")
        Text(
            "Alle ${fmt.time(now)}" + if (nowText.isEmpty()) "" else ": $nowText",
            color = c.inkDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(122.dp).then(zoomTouch)) {
            val w = size.width
            val span = view.span
            val start = view.start
            fun x(hour: Float) = (hour - start) / span * w
            fun style(color: Color, size: Int, weight: FontWeight = FontWeight.Bold) =
                UiTextStyle(color = color, fontSize = size.sp, fontWeight = weight)
            fun layout(text: String, st: UiTextStyle) = measurer.measure(AnnotatedString(text), st, maxLines = 1, softWrap = false)

            val barTop = 28.dp.toPx()
            val barH = 34.dp.toPx()
            val barMid = barTop + barH / 2
            val rise = hourOf(sunrise)
            val set = hourOf(sunset)
            val stops = barStops(looks)
            val stripTop = barTop + barH + 4.dp.toPx()
            val stripH = 12.dp.toPx()

            clipRect(0f, 0f, w, size.height) {
                val brush = Brush.horizontalGradient(*stops.toTypedArray(), startX = x(0f), endX = x(24f))
                val barSize = Size(x(24f) - x(0f), barH)
                drawRoundRect(brush, Offset(x(0f), barTop), barSize, CornerRadius(barH / 2))
                // trama leggera: nuvole, righe di pioggia, fiocchi; ancorata alle ore, così segue lo zoom
                val bar = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(x(0f), barTop, x(24f), barTop + barH, CornerRadius(barH / 2)))
                }
                clipPath(bar) {
                    for (i in 0 until 60) {
                        val hr = i * 0.4f
                        val px = x(hr)
                        if (px < -20f || px > w + 20f) continue
                        val lk = lookAt(looks, hr + 0.2f)
                        if (lk.cloud > .15f) {
                            drawCircle(Color.White.copy(alpha = 0.16f * lk.cloud.coerceAtMost(1f)), (6 + (i * 37) % 9).dp.toPx(), Offset(px, barTop + (8 + (i * 53) % 18).dp.toPx()))
                        }
                        val wet = (lk.rain + lk.storm).coerceAtMost(1f)
                        if (wet > .15f) {
                            val y0 = barTop + ((i * 29) % 14).dp.toPx()
                            drawLine(Color(0xFFEBF4FF).copy(alpha = 0.55f * wet), Offset(px + 3.dp.toPx(), y0), Offset(px, y0 + 9.dp.toPx()), 1.1f.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                        if (lk.snow > .15f) {
                            drawCircle(Color.White.copy(alpha = 0.9f * lk.snow.coerceAtMost(1f)), 1.6f.dp.toPx(), Offset(px, barTop + (6 + (i * 41) % 22).dp.toPx()))
                        }
                        if (lk.storm > .2f) {
                            drawRect(Color(0xFF140A32).copy(alpha = 0.12f * lk.storm), Offset(px, barTop + barH * .55f), Size(7.dp.toPx(), barH * .45f))
                        }
                    }
                    drawRect(
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.Transparent, Color.Black.copy(alpha = 0.10f)), barTop, barTop + barH),
                        Offset(x(0f), barTop), barSize,
                    )
                }
                drawRoundRect(c.outline, Offset(x(0f), barTop), barSize, CornerRadius(barH / 2), style = Stroke(1.dp.toPx()))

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
                drawCircle(Color.White, 3.5f.dp.toPx(), Offset(x((rise + set) / 2), stripMid))

                // ingrandendo compaiono le temperature ora per ora
                if (view.zoom >= 2.5f) {
                    for (i in 0..23) {
                        val h = byHour[i] ?: continue
                        if (!h.temp.ok()) continue
                        val back = barLook(h).color
                        val label = layout(fmt.temp(h.temp), style(if (back.luminance() < 0.35f) Color.White else Color(0xFF1B1A2E), 11))
                        drawText(label, topLeft = Offset(x(i.toFloat()) - label.size.width / 2f, barMid - label.size.height / 2f))
                    }
                }

                // alba e tramonto: tacca sulla barra, icona e orario sotto
                fun sunMark(cx: Float, base: Float, up: Boolean) {
                    val orange = Color(0xFFF08A24)
                    drawArc(orange, 180f, 180f, true, Offset(cx - 4.dp.toPx(), base - 4.dp.toPx()), Size(8.dp.toPx(), 8.dp.toPx()))
                    drawLine(orange, Offset(cx - 7.dp.toPx(), base + 1.5f.dp.toPx()), Offset(cx + 7.dp.toPx(), base + 1.5f.dp.toPx()), 1.5f.dp.toPx())
                    val tip = base - (if (up) 10 else 6).dp.toPx()
                    val wing = tip + (if (up) 3 else -3).dp.toPx()
                    drawLine(orange, Offset(cx, base - 10.dp.toPx()), Offset(cx, base - 6.dp.toPx()), 1.5f.dp.toPx())
                    drawLine(orange, Offset(cx - 3.dp.toPx(), wing), Offset(cx, tip), 1.5f.dp.toPx())
                    drawLine(orange, Offset(cx + 3.dp.toPx(), wing), Offset(cx, tip), 1.5f.dp.toPx())
                }
                listOf(Triple(rise, sunrise, true), Triple(set, sunset, false)).forEach { (hour, time, up) ->
                    val px = x(hour)
                    if (px < 0f || px > w) return@forEach
                    drawLine(Color(0xFFF08A24), Offset(px, stripTop - 2.dp.toPx()), Offset(px, stripTop + stripH + 3.dp.toPx()), 2.dp.toPx())
                    val label = layout(fmt.time(time), style(c.ink, 11))
                    val total = 18.dp.toPx() + label.size.width
                    val left = (px - total / 2).coerceIn(0f, w - total)
                    val mid = stripTop + stripH + 13.dp.toPx()
                    sunMark(left + 7.dp.toPx(), mid + 3.dp.toPx(), up)
                    drawText(label, topLeft = Offset(left + 18.dp.toPx(), mid - label.size.height / 2f))
                }

                // adesso
                val nx = x(hourOf(now))
                if (nx in 0f..w) {
                    val mark = Color(0xFFF26A1B)
                    val label = layout(if (temp.ok()) "Ora · ${fmt.temp(temp)}" else "Ora", style(Color.White, 11))
                    val pillW = label.size.width + 16.dp.toPx()
                    val pillH = label.size.height + 6.dp.toPx()
                    val pillX = (nx - pillW / 2).coerceIn(0f, w - pillW)
                    drawLine(mark, Offset(nx, pillH / 2), Offset(nx, stripTop + stripH), 2.dp.toPx())
                    drawRoundRect(mark, Offset(pillX, 0f), Size(pillW, pillH), CornerRadius(pillH / 2))
                    drawText(label, topLeft = Offset(pillX + 8.dp.toPx(), 3.dp.toPx()))
                    drawCircle(Color.White, 6.dp.toPx(), Offset(nx, barTop))
                    drawCircle(mark, 4.dp.toPx(), Offset(nx, barTop))
                }

                // ore: più fitte ingrandendo
                val step = if (view.zoom >= 4f) 1 else if (view.zoom >= 2f) 3 else 6
                for (hour in 0..24 step step) {
                    val px = x(hour.toFloat())
                    if (px < -1f || px > w + 1f) continue
                    val label = layout("$hour", style(c.inkDim, 11, FontWeight.Medium))
                    drawText(label, topLeft = Offset((px - label.size.width / 2f).coerceIn(0f, w - label.size.width), stripTop + stripH + 24.dp.toPx()))
                }
            }
        }
        // legenda
        val shown = (0..23).map { barSky(byHour[it]) }.toSet()
        val keys = BarSky.values().filter { it in shown }.map { it.label to it.color }
            .plus(listOf("Giorno" to DayStrip, "Notte" to NightStrip))
        keys.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                row.forEach { (name, color) ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(color).border(1.dp, c.outline, RoundedCornerShape(5.dp)))
                        Gap(5)
                        Text(name, color = c.inkDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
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
        Modifier.width(PILL_W).clip(RoundedCornerShape(18.dp)).background(bg)
            .border(2.dp, if (first) c.ink else Color.Transparent, RoundedCornerShape(18.dp))
            .padding(vertical = 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { graphic() }
        Box(contentAlignment = Alignment.Center) {
            Text(" ", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            FitText(value, ink, valueSize, FontWeight.ExtraBold)
        }
        FitText(line1, ink.copy(alpha = 0.85f), 12, FontWeight.Normal)
        FitText(line2, ink, 10, FontWeight.Normal)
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

@Composable
fun DaysCard(place: Place, f: Forecast, fmt: Fmt, count: Int) {
    val c = LocalAppColors.current
    val days = f.days.take(count)
    if (days.isEmpty()) return
    val today = f.localNow.toLocalDate()
    val hourDates = f.hours.map { it.time.toLocalDate() }.toSet()
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
    ) {
        items(days) { d ->
            val (bg, ink) = dayColors(d.code, c.dark)
            val isToday = d.date == today
            val name = if (isToday) "Oggi" else d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ITALY).replaceFirstChar { it.uppercase() }.trimEnd('.')
            Column(
                Modifier.width(PILL_W).clip(RoundedCornerShape(18.dp)).background(bg)
                    .border(2.dp, if (isToday) c.ink else Color.Transparent, RoundedCornerShape(18.dp))
                    .clickable(enabled = d.date in hourDates) { openHourly(place, d.date, list = true) }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("$name ${d.date.dayOfMonth}", color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                WeatherIcon(d.code, true, 28.dp, accent = pillAccent(ink), onLight = isLightPill(bg))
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
